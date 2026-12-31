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
import java.util.Objects;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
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
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import com.formdev.flatlaf.util.UIScale;

import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.util.JSON;
import covia.venue.Jobs;
import tau.JobList;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.Density;
import tau.ui.components.EntityLink;
import tau.ui.components.Labels;
import tau.ui.components.ScreenBar;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.jobs.JobStatus;
import tau.ui.orbit.HourStrip;
import tau.ui.shell.Keys;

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
	public static final int MAX_ROWS = 500;
	private static final String[] COLUMNS = { "Time", "Started by", "Agent", "What", "Status" };
	private static final String[] LEFT_COLUMNS = { "Time", "Agent", "Destination", "Kind" };
	/** The filter's name, on its button and in the words above the table. */
	public static final String LEFT_FILTER = "Left this computer";
	static final String NOTHING_LEFT = "Nothing has left this computer in this period.";
	/** Said until the first answer, so nothing is claimed before the records have been read. */
	static final String READING_LEFT = "Reading what has left this computer…";
	static final String LEFT_UNREAD = "Couldn't read what left just now. Nothing was changed; it reads again on the next update.";

	public interface Host {
		void openInJobs(String jobId);

		void copy(String text);

		/**
		 * Every step that sent something off this computer, read off the event
		 * thread ({@link tau.Departures}); none by default.
		 */
		default java.util.concurrent.CompletableFuture<List<tau.Departures.Step>> departures() {
			return java.util.concurrent.CompletableFuture.completedFuture(List.of());
		}

		/** Where the screen remembers whether its hour strip was left open; nothing by default. */
		default tau.ui.components.Reveal.Memory memory() {
			return tau.ui.components.Reveal.Memory.NONE;
		}
	}

	/**
	 * One row of the record.
	 *
	 * @param what      what it ran, by the name Jobs gives it
	 * @param operation the operation's own reference, or null when that is all {@code what} says
	 */
	public record Row(String id, long time, String startedBy, String agent, String what, String operation, String status,
			String json) {
		public Row(String id, long time, String startedBy, String agent, String what, String status, String json) {
			this(id, time, startedBy, agent, what, null, status, json);
		}
	}

	private final Host host;
	private final Model model = new Model();
	private final LeftModel leftModel = new LeftModel();
	private final JTable table = new JTable(model) {
		/** The operation's own reference over the name it is shown by, for whoever needs to look it up. */
		@Override
		public String getToolTipText(java.awt.event.MouseEvent e) {
			int r = rowAtPoint(e.getPoint()), c = columnAtPoint(e.getPoint());
			if (getModel() == model && r >= 0 && c == 3) return model.rows.get(convertRowIndexToModel(r)).operation();
			return super.getToolTipText(e);
		}
	};
	/** Shows only the steps that sent something off this computer. */
	private final javax.swing.JToggleButton left = Buttons.filter(LEFT_FILTER, false);
	private final JLabel about = Labels.small(ABOUT);
	/** Every step read that left, before the chosen hour narrows them. */
	private List<tau.Departures.Step> allLeft = List.of();
	private int leftGeneration;
	/** Whether the steps that left have been read since this principal's Record opened, and whether the last read failed. */
	private boolean leftRead, leftUnread;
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
		ScreenBar header = new ScreenBar();
		header.action(verify);
		header.action(export);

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
				if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
				int r = table.rowAtPoint(e.getPoint());
				if (r < 0) return;
				openRow(r);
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
				if (r < 0) return;
				table.setRowSelectionInterval(r, r);
				menuAt(r).show(table, e.getX(), e.getY());
			}
		});
		table.getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke("ENTER"), "open");
		table.getActionMap().put("open", new AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				if (table.getSelectedRow() >= 0) openRow(table.getSelectedRow());
			}
		});
		Keys.onMenu(table, () -> {
			int r = table.getSelectedRow();
			if (r < 0) return;
			java.awt.Rectangle at = table.getCellRect(r, 0, true);
			menuAt(r).show(table, at.x + 16, at.y + at.height);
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
		left.setIcon(tau.ui.components.Lucide.icon("globe", 14, Theme::muted));
		left.setIconTextGap(6);
		left.setToolTipText("Show only the steps that sent something off this computer: model calls, web and API calls, "
			+ "tool servers, Claude Code, remote agents, and messages");
		left.addActionListener(e -> leftChanged());
		JPanel leftHolder = new JPanel(new BorderLayout());
		leftHolder.setOpaque(false);
		leftHolder.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 0));
		leftHolder.add(left, BorderLayout.CENTER);
		byHourRow.add(leftHolder);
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
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) shown();
		});
		setRows(List.of());
	}

	/** The Record came on screen. Not every step that left is one of the watched jobs, so they are read again. */
	void shown() {
		if (left.isSelected()) readLeft();
	}

	/** {@code owner}'s jobs, watched while the Record is on screen; null to show none. */
	public void setJobs(Jobs jobs, String owner) {
		clear();
		if (jobs == null) return;
		this.jobs = jobs;
		this.owner = owner;
		watch = Watcher.watch(this, jobs, this::rebuild);
	}

	/** ABOUT for every job; the filter's own words while it is on. */
	private static final String ABOUT = "Every job run for you on this computer, newest first: when, who started it, "
		+ "which agent ran it, what it ran, and how it ended.";
	private static final String ABOUT_LEFT = "Every step that sent something off this computer, newest first, and where "
		+ "it went: web and API calls by host only, model calls by provider and model.";

	/** The filter turned on or off: the table changes columns, and the steps are read afresh. */
	private void leftChanged() {
		boolean on = left.isSelected();
		table.setModel(on ? leftModel : model);
		if (on) {
			// Where a step went is the column to read: it gets the room, the time and kind what they need.
			int[] widths = { 150, 120, 380, 150 };
			for (int c = 0; c < widths.length; c++) table.getColumnModel().getColumn(c).setPreferredWidth(UIScale.scale(widths[c]));
		}
		about.setText(on ? ABOUT_LEFT : ABOUT);
		if (on) readLeft();
		applyHour();
	}

	/** Reads the steps that left, off the event thread, keeping only the latest answer. */
	private void readLeft() {
		int gen = ++leftGeneration;
		host.departures().whenComplete((steps, failure) -> SwingUtilities.invokeLater(() -> {
			if (gen != leftGeneration) return;
			if (failure != null) {
				leftUnread = true;
				applyHour();
				return;
			}
			setLeft(steps);
		}));
	}

	/** Replace the steps that left: for the reader, and for tests. The chosen hour, if any, still narrows them. */
	public void setLeft(List<tau.Departures.Step> steps) {
		allLeft = List.copyOf(steps);
		leftRead = true;
		leftUnread = false;
		applyHour();
	}

	/** Shows only what left this computer, or every entry again: for the filter's button, and tests. */
	public void showLeft(boolean on) {
		if (left.isSelected() != on) left.setSelected(on);
		leftChanged();
	}

	/** Whether the filter is on. */
	public boolean showingLeft() {
		return left.isSelected();
	}

	public void clear() {
		if (watch != null) watch.close();
		watch = null;
		jobs = null;
		owner = null;
		generation++;
		// The filtered table has a separate read that can complete after a principal switch.
		leftGeneration++;
		allLeft = List.of();
		leftRead = false;
		leftUnread = false;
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
						JobList.onScreen(j.name()), Objects.equals(j.name(), j.operation()) ? null : j.operation(),
						j.status() != null ? j.status() : "", json(j.record())));
				}
				return out;
			}

			@Override
			protected void done() {
				if (gen != generation) return;
				// New jobs may mean new steps that left: read them again while the filter is on.
				if (left.isSelected()) readLeft();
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
		return j.startedBy().label;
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
		List<tau.Departures.Step> leftShown = allLeft;
		if (h >= 0) {
			LocalDate day = LocalDate.now(clock);
			ZoneId zone = clock.getZone();
			leftShown = allLeft.stream().filter(r -> HourStrip.hourOf(r.time(), day, zone) == h).toList();
		}
		leftModel.rows = leftShown;
		leftModel.fireTableDataChanged();
		table.setRowHeight(UIScale.scale(Density.compact() ? 24 : 30));
		showingBar.setVisible(h >= 0);
		showing.setText(h >= 0 ? "Showing " + HourStrip.span(h) + " only ·" : " ");
		if (left.isSelected()) {
			state.setText(leftUnread ? LEFT_UNREAD : !leftRead ? READING_LEFT : leftShown.isEmpty() ? NOTHING_LEFT
				: leftShown.size() + (leftShown.size() == 1 ? " step" : " steps") + " left this computer"
					+ (h >= 0 ? " from " + HourStrip.span(h) : "") + " · read from the venue's records on this computer");
		} else if (all.isEmpty()) state.setText("Nothing recorded yet. Every job your agents run appears here.");
		else if (h >= 0) state.setText(shown.size() + (shown.size() == 1 ? " entry" : " entries") + " from " + HourStrip.span(h)
			+ " of " + all.size() + " · recorded on this computer");
		else state.setText(all.size() + (all.size() == 1 ? " entry" : " entries")
			+ (all.size() >= MAX_ROWS ? " (the newest " + MAX_ROWS + ")" : "") + " · recorded on this computer");
		revalidate();
	}

	/** Entries that ended badly notch the hour strip: failed, cancelled, or refused. */
	static boolean failed(String status) {
		return switch (status == null ? "" : status) {
			case "FAILED", "CANCELLED", "REJECTED" -> true;
			default -> false;
		};
	}

	/** The rows the table shows, and the rows Export writes. */
	public List<Row> rows() {
		return model.rows;
	}

	/** The steps that left the table shows while the filter is on, and the ones Export then writes. */
	public List<tau.Departures.Step> leftRows() {
		return leftModel.rows;
	}

	/** The words under the table, for tests. */
	String stateText() {
		return state.getText();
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

	/** Opens the job of the row at {@code r} in the table, if it has one. */
	private void openRow(int r) {
		int index = table.convertRowIndexToModel(r);
		String id = left.isSelected() ? leftModel.rows.get(index).jobId() : model.rows.get(index).id();
		if (id != null) host.openInJobs(id);
	}

	/** The menu of the row at {@code r} in the table. */
	private JPopupMenu menuAt(int r) {
		int index = table.convertRowIndexToModel(r);
		return left.isSelected() ? menuFor(leftModel.rows.get(index)) : menuFor(model.rows.get(index));
	}

	/** A step's actions: open its job, if it has one, and copy it. Nothing that changes the record. */
	JPopupMenu menuFor(tau.Departures.Step step) {
		JPopupMenu menu = new JPopupMenu();
		if (step.jobId() != null) menu.add(EntityLink.job(step.jobId(), host::openInJobs).menuItem());
		JMenuItem json = new JMenuItem("Copy as JSON");
		json.addActionListener(e -> host.copy(step.json()));
		menu.add(json);
		return menu;
	}

	/** A row's actions: open, inspect, copy. Nothing that changes the record. */
	JPopupMenu menuFor(Row row) {
		JPopupMenu menu = new JPopupMenu();
		menu.add(EntityLink.job(row.id(), host::openInJobs).menuItem());
		JMenuItem id = new JMenuItem("Copy id");
		id.addActionListener(e -> host.copy(row.id()));
		menu.add(id);
		JMenuItem json = new JMenuItem("Copy as JSON");
		json.addActionListener(e -> host.copy(row.json()));
		menu.add(json);
		return menu;
	}

	/** Saves the rows shown as a JSON array, to a file the person chooses: the steps that left, while the filter is on. */
	private void export() {
		boolean leftOnly = left.isSelected();
		JFileChooser chooser = new JFileChooser();
		chooser.setSelectedFile(new java.io.File(leftOnly ? "tau-left-this-computer.json" : "tau-record.json"));
		if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
		java.nio.file.Path file = chooser.getSelectedFile().toPath();
		List<String> entries = leftOnly ? leftModel.rows.stream().map(tau.Departures.Step::json).toList()
			: model.rows.stream().map(Row::json).toList();
		// Writing waits on the disk: off the event thread, the note posted back to it.
		Thread.ofVirtual().start(() -> writeJson(file, entries, msg -> SwingUtilities.invokeLater(() -> state.setText(msg))));
	}

	static void write(java.nio.file.Path file, List<Row> rows, Consumer<String> note) {
		writeJson(file, rows.stream().map(Row::json).toList(), note);
	}

	/** The steps that left as Export writes them: each one's derived fields, the destination among them. */
	static void writeLeft(java.nio.file.Path file, List<tau.Departures.Step> steps, Consumer<String> note) {
		writeJson(file, steps.stream().map(tau.Departures.Step::json).toList(), note);
	}

	private static void writeJson(java.nio.file.Path file, List<String> rows, Consumer<String> note) {
		StringBuilder sb = new StringBuilder("[\n");
		for (int i = 0; i < rows.size(); i++) {
			sb.append("  ").append(rows.get(i));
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
				default -> JobStatus.text(row.status());
			};
		}
	}

	private static final class LeftModel extends AbstractTableModel {
		List<tau.Departures.Step> rows = List.of();

		@Override
		public int getRowCount() {
			return rows.size();
		}

		@Override
		public int getColumnCount() {
			return LEFT_COLUMNS.length;
		}

		@Override
		public String getColumnName(int c) {
			return LEFT_COLUMNS[c];
		}

		@Override
		public Object getValueAt(int r, int c) {
			tau.Departures.Step step = rows.get(r);
			return switch (c) {
				case 0 -> new SimpleDateFormat("d MMM, HH:mm:ss").format(new Date(step.time()));
				case 1 -> "You".equals(step.agent()) ? step.agent() : agentShown(step.agent());
				case 2 -> step.destination();
				default -> step.kind().label;
			};
		}
	}

	/** The agent as the sidebar names it ("Scout"); the row and its export keep the logged id. */
	static String agentShown(String id) {
		return (id == null || id.isEmpty()) ? "" : tau.ui.orbit.Orbit.agentName(id);
	}

	/** Times and what ran in mono; the rest plain on the card colour. */
	private static final class Cell extends DefaultTableCellRenderer {
		private final JobStatus status = new JobStatus(null);

		@Override
		public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int r,
				int c) {
			super.getTableCellRendererComponent(t, value, selected, focus, r, c);
			setBorder(BorderFactory.createEmptyBorder(0, 10, 0, 10));
			if (t.getModel() instanceof Model jobs && c == 4) {
				status.setStatus(jobs.rows.get(t.convertRowIndexToModel(r)).status());
				status.setBorder(getBorder());
				status.setOpaque(true);
				status.setBackground(selected ? t.getSelectionBackground() : Theme.card());
				return status;
			}
			// Times and what ran in mono; a step that left reads in plain words.
			boolean leftRows = t.getModel() instanceof LeftModel;
			if (c == 0 || (c == 3 && !leftRows)) Styles.classes(this, Styles.MONOSPACED);
			else Styles.classes(this);
			if (!selected) setBackground(Theme.card());
			setForeground(Theme.foreground());
			return this;
		}
	}
}
