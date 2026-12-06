package tau.ui.record;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import com.formdev.flatlaf.util.UIScale;

import convex.core.data.ACell;
import convex.core.util.JSON;

import tau.JobList;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.Density;
import tau.ui.components.Labels;
import tau.ui.components.ScreenHeader;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.orbit.HourStrip;
import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Index;
import covia.venue.Jobs;

/**
 * The Record: every job run for you on this computer, newest first, each row
 * ordered, timestamped, and attributed (who started it, which agent ran it,
 * what it ran, how it ended). Read-only by design: rows can be opened in
 * Jobs, copied, and exported, never edited, deleted, or undone. Signing is
 * shown as coming, since the venue does not sign these entries yet. Above
 * the table, today's entries by hour: choosing an hour shows only its rows,
 * and Export then writes those rows.
 *
 * <p>Dumb: the window hands it the jobs to watch and opens a job in Jobs.
 */
@SuppressWarnings("serial")
public final class RecordScreen extends JPanel {

	/** The most rows shown; Export writes the same rows. */
	static final int MAX_ROWS = 500;
	private static final String[] COLUMNS = { "Time", "Started by", "Agent", "What", "Status" };

	public interface Host {
		void openInJobs(String jobId);

		void copy(String text);

		/** Where the screen remembers whether its hour strip was left open; nothing by default. */
		default tau.ui.components.Reveal.Memory memory() {
			return tau.ui.components.Reveal.Memory.NONE;
		}
	}

	/** One row of the record. */
	public record Row(String id, long time, String startedBy, String agent, String what, String status, String json) {
	}

	private final Host host;
	private final Model model = new Model();
	private final JTable table = new JTable(model);
	private final JLabel state = Labels.small(" ");
	private final HourStrip hours = new HourStrip();
	/** The quiet row that shows or hides the hour strip: closed until opened, and remembered. */
	private final tau.ui.components.Reveal byHour;
	private final JLabel showing = Labels.small(" ");
	private final JPanel showingBar = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 0));
	/** Every row read, before the chosen hour narrows them. */
	private List<Row> all = List.of();
	private Clock clock = Clock.systemDefaultZone();
	private Watcher.Watch<?> watch;
	private Jobs jobs;
	private String owner;
	private int generation;

	public RecordScreen(Host host) {
		super(new BorderLayout());
		this.host = host;

		JButton verify = Buttons.secondary("Verify signatures");
		verify.setEnabled(false);
		verify.setToolTipText("Coming: entries are ordered, timestamped, and attributed today; signing them is not in this version yet");
		JButton export = Buttons.secondary("Export…");
		export.setToolTipText("Save these entries as a JSON file");
		export.addActionListener(e -> export());
		ScreenHeader header = new ScreenHeader("Record");
		header.action(verify);
		header.action(export);

		JLabel about = Labels.small("Every job run for you on this computer, newest first: when, who started it, "
			+ "which agent ran it, what it ran, and how it ended.");
		Styles.classes(about, Styles.SMALL, Styles.MUTED);
		about.setBorder(BorderFactory.createEmptyBorder(8, 20, 8, 20));

		table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		table.setShowVerticalLines(false);
		table.setFillsViewportHeight(true);
		table.getTableHeader().setReorderingAllowed(false);
		table.setDefaultRenderer(Object.class, new Cell());
		table.getAccessibleContext().setAccessibleName("Record");
		table.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				if (e.getClickCount() == 2 && selected() != null) host.openInJobs(selected().id());
			}

			@Override
			public void mousePressed(MouseEvent e) {
				popup(e);
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				popup(e);
			}

			private void popup(MouseEvent e) {
				if (!e.isPopupTrigger()) return;
				int r = table.rowAtPoint(e.getPoint());
				if (r >= 0) table.setRowSelectionInterval(r, r);
				Row row = selected();
				if (row != null) menuFor(row).show(table, e.getX(), e.getY());
			}
		});

		hours.onSelect(h -> applyHour());
		JButton clearHour = Buttons.small("Clear");
		clearHour.setToolTipText("Show every entry again");
		clearHour.addActionListener(e -> hours.choose(-1));
		Styles.classes(showing, Styles.SMALL);
		showingBar.setOpaque(false);
		showingBar.setBorder(BorderFactory.createEmptyBorder(0, 12, 6, 20));
		showingBar.add(showing);
		showingBar.add(clearHour);
		showingBar.setVisible(false);
		JPanel top = new JPanel();
		top.setLayout(new javax.swing.BoxLayout(top, javax.swing.BoxLayout.Y_AXIS));
		top.setOpaque(false);
		// The strip draws to its own edges: the gap under it is its holder's.
		JPanel strip = new JPanel(new BorderLayout());
		strip.setOpaque(false);
		strip.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
		strip.add(hours, BorderLayout.CENTER);
		strip.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, UIScale.scale(HourStrip.HEIGHT + 8)));
		byHour = new tau.ui.components.Reveal("activity by hour", strip);
		byHour.setToolTipText("Today's entries by hour: choose an hour to show only its entries");
		// Closing the strip shows every entry again, so no hidden hour narrows the list.
		byHour.onChange(open -> {
			if (!open) hours.choose(-1);
		});
		byHour.remembered(host.memory(), "record.hours");
		JPanel byHourRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
		byHourRow.setOpaque(false);
		byHourRow.setBorder(BorderFactory.createEmptyBorder(0, 16, 4, 20));
		byHourRow.add(byHour);
		byHourRow.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, byHourRow.getPreferredSize().height));
		for (JComponent c : new JComponent[] { about, byHourRow, byHour.body(), showingBar }) {
			c.setAlignmentX(LEFT_ALIGNMENT);
			top.add(c);
		}

		JPanel body = new JPanel(new BorderLayout());
		body.setOpaque(false);
		body.add(top, BorderLayout.NORTH);
		JScrollPane scroll = new JScrollPane(table);
		scroll.setBorder(BorderFactory.createEmptyBorder(0, 20, 0, 20));
		body.add(scroll, BorderLayout.CENTER);
		state.setBorder(BorderFactory.createEmptyBorder(8, 20, 12, 20));
		Styles.classes(state, Styles.SMALL, Styles.MUTED);
		body.add(state, BorderLayout.SOUTH);
		add(header, BorderLayout.NORTH);
		add(body, BorderLayout.CENTER);
		setRows(List.of());
	}

	/** {@code owner}'s jobs, watched while the Record is on screen; null to show none. */
	public void setJobs(Jobs jobs, String owner) {
		clear();
		if (jobs == null) return;
		this.jobs = jobs;
		this.owner = owner;
		watch = Watcher.watch(this, jobs, value -> rebuild((Index<Blob, ACell>) value));
	}

	public void clear() {
		if (watch != null) watch.close();
		watch = null;
		jobs = null;
		owner = null;
		generation++;
		setRows(List.of());
	}

	private void rebuild(Index<Blob, ACell> index) {
		if (index == null) return;
		int gen = ++generation;
		String who = owner;
		long now = System.currentTimeMillis();
		long midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
		new SwingWorker<List<Row>, Void>() {
			@Override
			protected List<Row> doInBackground() {
				JobList.View v = JobList.view(index, who, JobList.Filter.ALL, now, midnight);
				List<Row> out = new ArrayList<>();
				for (int i = 0; i < v.size() && out.size() < MAX_ROWS; i++) {
					JobList.Job j = v.job(i);
					if (j == null) continue;
					out.add(new Row(j.id(), j.created(), startedBy(j), j.agent() != null ? j.agent() : "",
						j.operation() != null ? j.operation() : j.title(), j.status() != null ? j.status() : "",
						json(j.record())));
				}
				return out;
			}

			@Override
			protected void done() {
				if (gen != generation) return;
				try {
					setRows(get());
				} catch (Exception e) {
					state.setText("Couldn't read the record just now. Nothing was changed; it reads again on the next update.");
				}
			}
		}.execute();
	}

	/** A job's record as JSON, for Copy as JSON and Export: never Convex's printed form, which JSON readers refuse. */
	static String json(ACell record) {
		return (record != null) ? JSON.toString(record) : "{}";
	}

	private static String startedBy(JobList.Job j) {
		if (j.starter() == null) return j.caller() != null ? j.caller() : "";
		return j.starter().label;
	}

	/** Replace the rows read: for the watcher, and for tests. The chosen hour, if any, still narrows them. */
	public void setRows(List<Row> rows) {
		all = List.copyOf(rows);
		hours.setModel(HourStrip.Model.of(all, Row::time, r -> failed(r.status()), LocalDate.now(clock), clock.getZone()));
		applyHour();
	}

	/** What the table shows: every row read, or only the chosen hour's. */
	private void applyHour() {
		int h = hours.selected();
		List<Row> shown = all;
		if (h >= 0) {
			LocalDate day = LocalDate.now(clock);
			ZoneId zone = clock.getZone();
			shown = all.stream().filter(r -> HourStrip.hourOf(r.time(), day, zone) == h).toList();
		}
		model.rows = shown;
		model.fireTableDataChanged();
		table.setRowHeight(UIScale.scale(Density.compact() ? 24 : 30));
		showingBar.setVisible(h >= 0);
		showing.setText(h >= 0 ? "Showing " + HourStrip.span(h) + " only ·" : " ");
		if (all.isEmpty()) state.setText("Nothing recorded yet. Every job your agents run appears here.");
		else if (h >= 0) state.setText(shown.size() + (shown.size() == 1 ? " entry" : " entries") + " from " + HourStrip.span(h)
			+ " of " + all.size() + " · recorded on this computer");
		else state.setText(all.size() + (all.size() == 1 ? " entry" : " entries")
			+ (all.size() >= MAX_ROWS ? " (the newest " + MAX_ROWS + ")" : "") + " · recorded on this computer");
		revalidate();
	}

	/** Entries that ended badly notch the hour strip: failed, timed out, cancelled, or refused. */
	static boolean failed(String status) {
		return switch (status == null ? "" : status) {
			case "FAILED", "TIMEOUT", "CANCELLED", "REJECTED" -> true;
			default -> false;
		};
	}

	/** The rows the table shows, and the rows Export writes. */
	public List<Row> rows() {
		return model.rows;
	}

	/** The table, for tests. */
	JTable table() {
		return table;
	}

	/** The row that shows or hides the hour strip, for tests and captures. */
	public tau.ui.components.Reveal byHour() {
		return byHour;
	}

	/** The hour strip above the table. */
	public HourStrip hours() {
		return hours;
	}

	/** The words above the table while an hour is chosen. */
	String showingText() {
		return showingBar.isVisible() ? showing.getText() : "";
	}

	/** The clock that says which day is today, and in which zone: for tests. */
	void setClock(Clock clock) {
		this.clock = clock;
		setRows(all);
	}

	private Row selected() {
		int r = table.getSelectedRow();
		return (r < 0) ? null : model.rows.get(table.convertRowIndexToModel(r));
	}

	/** A row's actions: open, inspect, copy. Nothing that changes the record. */
	JPopupMenu menuFor(Row row) {
		JPopupMenu menu = new JPopupMenu();
		JMenuItem open = new JMenuItem("Open in Jobs");
		open.addActionListener(e -> host.openInJobs(row.id()));
		menu.add(open);
		JMenuItem id = new JMenuItem("Copy id");
		id.addActionListener(e -> host.copy(row.id()));
		menu.add(id);
		JMenuItem json = new JMenuItem("Copy as JSON");
		json.addActionListener(e -> host.copy(row.json()));
		menu.add(json);
		return menu;
	}

	/** Saves the rows shown as a JSON array, to a file the person chooses. */
	private void export() {
		JFileChooser chooser = new JFileChooser();
		chooser.setSelectedFile(new java.io.File("tau-record.json"));
		if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
		java.nio.file.Path file = chooser.getSelectedFile().toPath();
		List<Row> rows = model.rows;
		// Writing waits on the disk: off the event thread, the note posted back to it.
		Thread.ofVirtual().start(() -> write(file, rows, msg -> SwingUtilities.invokeLater(() -> state.setText(msg))));
	}

	static void write(java.nio.file.Path file, List<Row> rows, Consumer<String> note) {
		StringBuilder sb = new StringBuilder("[\n");
		for (int i = 0; i < rows.size(); i++) {
			sb.append("  ").append(rows.get(i).json());
			if (i < rows.size() - 1) sb.append(',');
			sb.append('\n');
		}
		sb.append("]\n");
		try {
			Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
			note.accept("Exported " + rows.size() + (rows.size() == 1 ? " entry" : " entries") + " to " + file.getFileName());
		} catch (java.io.IOException e) {
			note.accept("Couldn't write " + file.getFileName() + ". Nothing was exported. " + tau.ui.Problems.fileLine(e));
		}
	}

	private static final class Model extends AbstractTableModel {
		List<Row> rows = List.of();

		@Override
		public int getRowCount() {
			return rows.size();
		}

		@Override
		public int getColumnCount() {
			return COLUMNS.length;
		}

		@Override
		public String getColumnName(int c) {
			return COLUMNS[c];
		}

		@Override
		public Object getValueAt(int r, int c) {
			Row row = rows.get(r);
			return switch (c) {
				case 0 -> new SimpleDateFormat("d MMM, HH:mm:ss").format(new Date(row.time()));
				case 1 -> row.startedBy();
				case 2 -> agentShown(row.agent());
				case 3 -> row.what();
				default -> statusWord(row.status());
			};
		}
	}

	/** The agent as the sidebar names it ("Scout"); the row and its export keep the logged id. */
	static String agentShown(String id) {
		return (id == null || id.isEmpty()) ? "" : tau.ui.orbit.Orbit.agentName(id);
	}

	/** A job's status in plain words. */
	static String statusWord(String status) {
		return switch (status == null ? "" : status) {
			case "COMPLETE" -> "Completed";
			case "FAILED" -> "Failed";
			case "TIMEOUT" -> "Timed out";
			case "CANCELLED" -> "Cancelled";
			case "STARTED", "PENDING" -> "Running";
			case "PAUSED" -> "Paused";
			case "INPUT_REQUIRED", "AUTH_REQUIRED" -> "Waiting on you";
			default -> status;
		};
	}

	/** Times and what ran in mono; the rest plain on the card colour. */
	private static final class Cell extends DefaultTableCellRenderer {
		@Override
		public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int r,
				int c) {
			super.getTableCellRendererComponent(t, value, selected, focus, r, c);
			setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
			if (c == 0 || c == 3) Styles.classes(this, Styles.MONOSPACED);
			else Styles.classes(this);
			if (!selected) setBackground(Theme.card());
			setForeground(Theme.foreground());
			return this;
		}
	}
}
