package tau.ui.jobs;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;

import tau.JobList;
import tau.ui.orbit.JobLanes;
import tau.ui.orbit.Orbit;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.Clipboard;
import tau.ui.components.Dialogs;
import tau.ui.components.EmptyState;
import tau.ui.components.EntityLink;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.Scrolls;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Times;
import tau.ui.components.Tone;
import tau.ui.nav.NavPage;
import tau.ui.nav.Navigator;
import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Index;
import covia.venue.Jobs;
import net.miginfocom.swing.MigLayout;

/**
 * The acting principal's jobs: everything that ran or is running on their
 * behalf, newest first, filtered by how it stands, who started it and when.
 *
 * <p>The list is a {@link JList} over a {@link JobListModel}, so only the rows
 * on screen are ever projected from the lattice, however long the history. A
 * row's job is selected by click or keys; the bar below the list, the
 * right-click menu and the detail act on it — pause, resume, cancel, send it a
 * message, open the agent conversation it worked in. Double-click or Enter
 * opens the detail, a place of its own by the job's id, which Back and the
 * breadcrumbs of the screen it sits in lead out of ({@link NavPage}).
 *
 * <p>The app hands it the principal's {@link Jobs}, Covia's lattice component
 * for their job index ({@link #setJobs}). The list watches it while on screen
 * ({@link Watcher}); filtering runs off the event thread and the selection
 * follows its job by id. The detail wraps and watches the job's own
 * {@code JobRecord}.
 */
@SuppressWarnings("serial")
public final class JobsScreen extends JPanel implements NavPage {

	/** What can be done to a job. */
	public enum Control {
		PAUSE, RESUME, CANCEL, MESSAGE
	}

	/** How an action went: a note, and whether it is an error. Called on the event thread. */
	public interface Result {
		void done(String note, boolean error);
	}

	/** What the screen asks of the app. Each answers on the event thread. */
	public interface Host {
		/** Does {@code control} to {@code job}, with {@code message} for {@link Control#MESSAGE}. */
		void control(JobList.Job job, Control control, String message, Result done);

		/** Opens agent {@code agentId}'s conversation {@code sessionId} in the chat. */
		void openConversation(String agentId, String sessionId);

		/** Opens a room on the Rooms screen, for a job that waits on one. */
		default void openRoom(String name) {
		}

		/** Opens Settings → Schedule, for a job a schedule started. */
		default void openSchedule() {
		}

		default Optional<EntityLink> conversation(JobList.Job job) {
			return EntityLink.conversation(job.agent(), job.session(), this::openConversation);
		}

		/**
		 * Finds what the acting principal calls pending scheduled event
		 * {@code scheduleId}, and answers later on the event thread: null when
		 * it is not among their pending events. Never answers by default.
		 */
		default void scheduleTitle(String scheduleId, java.util.function.Consumer<String> found) {
		}

		default Optional<EntityLink> room(JobList.Job job) {
			return Optional.ofNullable(tau.rooms.Rooms.waitRoom(job.record())).map(name -> EntityLink.room(name, this::openRoom));
		}

		/** Where the screen remembers whether its timeline was left open; nothing by default. */
		default tau.ui.components.Reveal.Memory memory() {
			return tau.ui.components.Reveal.Memory.NONE;
		}
	}

	private static final String LIST = "list", DETAIL = "detail";
	private static final Object ANYONE = "Anyone";
	private static final Object ALL_STATUSES = "All statuses";

	private final Host host;
	private final CardLayout cards = new CardLayout();
	private final JPanel deck = new JPanel(cards);
	/** How the last action went, above the page; hidden while there is nothing to say. */
	private final JLabel note = Labels.small(" ");

	private final JComboBox<Object> status = new JComboBox<>();
	private final JComboBox<Object> starter = new JComboBox<>();
	private final JComboBox<JobList.Range> range = new JComboBox<>(JobList.Range.values());
	private final JLabel count = Labels.small(" ");

	private final JobListModel model = new JobListModel();
	private final JList<JobList.Job> list = new JList<>(model);
	private final JobRenderer renderer = new JobRenderer();
	private final JPanel listHolder = new JPanel(new BorderLayout());
	private final JScrollPane scroll = new JScrollPane(list);
	private final EmptyState empty = new EmptyState("list-checks", Tone.MUTED, "No jobs",
		"Nothing matches the time range and filters above.");

	private final JButton openButton = Buttons.withIcon(Buttons.action("Details"), "panel-right-open", this::openSelected);
	private final JButton pauseButton = Buttons.withIcon(Buttons.action("Pause"), "circle-pause", () -> controlSelected(Control.PAUSE));
	private final JButton resumeButton = Buttons.withIcon(Buttons.action("Resume"), "play", () -> controlSelected(Control.RESUME));
	private final JButton messageButton = Buttons.withIcon(Buttons.action("Message…"), "message-square-text",
		() -> controlSelected(Control.MESSAGE));
	private final JButton cancelButton = Buttons.withIcon(Buttons.danger("Cancel…"), "circle-x", () -> controlSelected(Control.CANCEL));

	private final JPanel detailHolder = new JPanel(new BorderLayout());
	private JobDetail detail;
	/** The job in the detail, by id; null while the list is on view. */
	private String openId;
	/** Its name as last told to the window's breadcrumbs. */
	private String named;

	/** The lanes over the list: the jobs in a window of time, by agent. */
	private final JobLanes lanes = new JobLanes();
	private final JPanel lanesBody = new JPanel(new BorderLayout());
	private final JPanel spans = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 2, 0));
	/** The quiet row that shows or hides the lanes: closed until opened, and remembered. */
	private final tau.ui.components.Reveal timeline = new tau.ui.components.Reveal("timeline", lanesBody);
	private long lanesGeneration;
	/** Set while the lanes select a row, so the row does not mark the bar back. */
	private boolean selectingFromLanes;

	private final JComponent listPage;

	private Jobs jobs;
	private Watcher.Watch<Index<Blob, ACell>> listWatch;
	/** The job index as the list last read it. */
	private Index<Blob, ACell> index;
	private String owner;
	private long generation;

	public JobsScreen(Host host) {
		super(new BorderLayout());
		this.host = host;
		setOpaque(false);

		note.setBorder(javax.swing.BorderFactory.createEmptyBorder(12, 28, 2, 28));
		note.setHorizontalAlignment(javax.swing.SwingConstants.TRAILING);
		note.setVisible(false);
		add(note, BorderLayout.NORTH);

		deck.setOpaque(false);
		listPage = listPage();
		deck.add(listPage, LIST);
		detailHolder.setOpaque(false);
		deck.add(detailHolder, DETAIL);
		add(deck, BorderLayout.CENTER);
		showList();

		// Times on screen ("for 3 minutes") stay current while it is showing.
		Timer tick = new Timer(1000, e -> {
			long now = System.currentTimeMillis();
			renderer.now(now);
			list.repaint();
			if (timeline.isOpen()) lanes.repaint();
			if (detail != null) detail.tick(now);
		});
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) == 0) return;
			if (isShowing()) tick.start();
			else tick.stop();
		});
	}

	// ------------------------------------------------------------------
	// What the app tells it
	// ------------------------------------------------------------------

	/** {@code owner}'s jobs, watched while the list is on screen; null to show none. */
	public void setJobs(Jobs jobs, String owner) {
		clear();
		if (jobs == null) return;
		this.jobs = jobs;
		this.owner = owner;
		listWatch = Watcher.watch(listPage, jobs, value -> {
			index = value;
			refilter();
		});
	}

	/** Drops everything shown and stops watching, as when the principal changes or the app locks. */
	public void clear() {
		if (listWatch != null) listWatch.close();
		listWatch = null;
		jobs = null;
		index = null;
		owner = null;
		generation++;
		lanesGeneration++;
		model.setView(null);
		lanes.setModel(JobLanes.Model.EMPTY);
		showList();
		setNote(" ", false);
		Navigator.closed(this);
	}

	/** Job {@code id}'s detail, from the list or a link, or the list for null. */
	@Override
	public void open(String id) {
		openId = (id != null && id.startsWith("0x")) ? id.substring(2) : id; // one address, however the link writes it
		if (id == null) showList();
		else showDetail();
		Navigator.moved(this);
	}

	@Override
	public String at() {
		return openId;
	}

	/** A job by its title, as the list and its detail show it. */
	@Override
	public String name(String id) {
		JobList.Job job = (detail != null && id.equals(openId)) ? detail.job() : null;
		if (job == null) job = jobAt(id);
		return (job == null) ? "Job" : job.title();
	}

	// ------------------------------------------------------------------
	// The list page
	// ------------------------------------------------------------------

	private JComponent listPage() {
		JPanel page = new JPanel(new BorderLayout());
		page.setOpaque(false);

		JPanel filters = new JPanel(new MigLayout("insets 12 28 10 28, gap 6, fillx", "[]push[][]8[]", ""));
		filters.setOpaque(false);
		status.addItem(ALL_STATUSES);
		for (JobList.Group g : JobList.Group.values()) status.addItem(g);
		status.setRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
				return super.getListCellRendererComponent(l, v instanceof JobList.Group g ? g.label : v, i, s, f);
			}
		});
		status.setToolTipText("How they stand");
		status.getAccessibleContext().setAccessibleName("Status");
		starter.getAccessibleContext().setAccessibleName("Started by");
		range.getAccessibleContext().setAccessibleName("Time range");
		list.getAccessibleContext().setAccessibleName("Jobs");
		status.addActionListener(e -> refilter());
		filters.add(status);
		starter.addItem(ANYONE);
		for (JobList.Starter s : JobList.Starter.values()) starter.addItem(s);
		starter.setRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
				return super.getListCellRendererComponent(l, v instanceof JobList.Starter st ? st.label : v, i, s, f);
			}
		});
		starter.setToolTipText("What started them. A schedule's runs count as the schedule's, whoever made it.");
		starter.addActionListener(e -> refilter());
		range.setRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean s, boolean f) {
				return super.getListCellRendererComponent(l, v instanceof JobList.Range r ? r.label : v, i, s, f);
			}
		});
		range.setSelectedItem(JobList.Range.WEEK);
		range.addActionListener(e -> refilter());
		filters.add(Labels.small("Started by"));
		filters.add(starter);
		filters.add(range);
		JPanel north = new JPanel(new BorderLayout());
		north.setOpaque(false);
		north.add(filters, BorderLayout.NORTH);
		north.add(lanesPanel(), BorderLayout.CENTER);
		page.add(north, BorderLayout.NORTH);

		configure(list, renderer);
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.setBackground(Theme.panel());
		list.addListSelectionListener(e -> {
			if (e.getValueIsAdjusting()) return;
			syncButtons();
			if (!selectingFromLanes) lanes.setMarked(selectedId());
		});
		list.addMouseListener(new MouseAdapter() {
			@Override
			public void mousePressed(MouseEvent e) {
				popup(e);
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				popup(e);
			}

			@Override
			public void mouseClicked(MouseEvent e) {
				if (e.getClickCount() != 2 || !SwingUtilities.isLeftMouseButton(e)) return;
				int row = rowAt(e);
				if (row >= 0) open(model.getElementAt(row).id());
			}

			private void popup(MouseEvent e) {
				if (!e.isPopupTrigger()) return;
				int row = rowAt(e);
				if (row < 0) return;
				list.setSelectedIndex(row);
				menu(model.getElementAt(row)).show(list, e.getX(), e.getY());
			}
		});
		list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open");
		list.getActionMap().put("open", new AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				openSelected();
			}
		});
		tau.ui.shell.Keys.onMenu(list, () -> {
			JobList.Job job = selected();
			java.awt.Rectangle at = (job == null) ? null : list.getCellBounds(list.getSelectedIndex(), list.getSelectedIndex());
			if (at != null) menu(job).show(list, at.x + 16, at.y + at.height);
		});
		scroll.setBorder(tau.ui.components.Borders.hairlineTop());
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		listHolder.setOpaque(false);
		listHolder.add(scroll, BorderLayout.CENTER);
		page.add(listHolder, BorderLayout.CENTER);

		JPanel bar = new JPanel(new MigLayout("insets 8 28 12 28, gap 6, fillx", "[]push[][][][][]", ""));
		bar.setOpaque(false);
		bar.add(count);
		bar.add(openButton);
		bar.add(pauseButton);
		bar.add(resumeButton);
		bar.add(messageButton);
		bar.add(cancelButton);
		page.add(bar, BorderLayout.SOUTH);
		syncButtons();
		return page;
	}

	/**
	 * Sets {@code list} to paint with {@code renderer} at a fixed cell size, so
	 * it asks its model only for the rows on screen. With either size left to
	 * measure, Swing's list renders every row once to find the tallest or
	 * widest. A vertical list draws each row across its whole width whatever
	 * the fixed width says, and tracks its viewport's width.
	 */
	static void configure(JList<JobList.Job> list, JobRenderer renderer) {
		list.setCellRenderer(renderer);
		list.setFixedCellHeight(renderer.getPreferredSize().height);
		list.setFixedCellWidth(1);
	}

	private int rowAt(MouseEvent e) {
		int row = list.locationToIndex(e.getPoint());
		return (row >= 0 && list.getCellBounds(row, row).contains(e.getPoint())) ? row : -1;
	}

	/** The filter the controls describe. */
	JobList.Filter filter() {
		Object how = status.getSelectedItem();
		Object who = starter.getSelectedItem();
		return JobList.Filter.of((how instanceof JobList.Group g) ? g : null, (who instanceof JobList.Starter s) ? s : null,
			(JobList.Range) range.getSelectedItem());
	}

	/** Recomputes the rows off the event thread, keeping the selected job selected. */
	private void refilter() {
		long run = ++generation;
		Index<Blob, ACell> jobs = index;
		String who = owner;
		if (jobs == null || who == null) {
			model.setView(null);
			showEmpty(true);
			return;
		}
		reloadLanes();
		JobList.Filter f = filter();
		String selected = selectedId();
		long now = System.currentTimeMillis();
		long midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
		new SwingWorker<JobList.View, Void>() {
			@Override
			protected JobList.View doInBackground() {
				return JobList.view(jobs, who, f, now, midnight);
			}

			@Override
			protected void done() {
				if (run != generation) return;
				JobList.View view;
				try {
					view = get();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				} catch (ExecutionException e) {
					setNote("Couldn't filter your jobs: " + tau.ui.Problems.describe(e).line(), true);
					return;
				}
				renderer.now(System.currentTimeMillis());
				model.setView(view);
				int row = (selected != null) ? view.rowOf(selected) : -1;
				if (row >= 0) list.setSelectedIndex(row);
				else list.clearSelection();
				lanes.setMarked(selectedId());
				count.setText(view.size() == view.total() ? Times.plural(view.total(), "job")
					: String.format("%,d of %s", view.size(), Times.plural(view.total(), "job")));
				showEmpty(view.size() == 0);
				syncButtons();
			}
		}.execute();
	}

	/** The lanes, their window's buttons, and the row that shows or hides them. */
	private JComponent lanesPanel() {
		JPanel panel = new JPanel(new BorderLayout());
		panel.setOpaque(false);
		JPanel head = new JPanel(new BorderLayout());
		head.setOpaque(false);
		head.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 24, 4, 28));
		timeline.setToolTipText("The jobs in a window of time, by agent");
		timeline.onChange(this::lanesChanged);
		head.add(timeline, BorderLayout.WEST);
		spans.setOpaque(false);
		javax.swing.ButtonGroup group = new javax.swing.ButtonGroup();
		for (JobLanes.Span s : JobLanes.Span.values()) {
			JToggleButton b = Buttons.filter(s.label, s == lanes.span());
			b.setToolTipText(switch (s) {
				case FIT -> "Fit the jobs shown";
				case HOUR -> "The last hour";
				case TWO_HOURS -> "The last two hours";
				case TODAY -> "Since midnight";
			});
			b.addActionListener(e -> {
				lanes.setSpan(s);
				reloadLanes();
			});
			group.add(b);
			spans.add(b);
		}
		head.add(spans, BorderLayout.EAST);
		panel.add(head, BorderLayout.NORTH);

		JScrollPane scroller = new JScrollPane(lanes, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER) {
			@Override
			public java.awt.Dimension getPreferredSize() {
				java.awt.Dimension d = super.getPreferredSize();
				int most = com.formdev.flatlaf.util.UIScale.scale(LANES_TALL);
				return new java.awt.Dimension(d.width, Math.min(d.height, most));
			}
		};
		scroller.setBorder(javax.swing.BorderFactory.createEmptyBorder(0, 12, 6, 12));
		scroller.setOpaque(false);
		scroller.getViewport().setOpaque(false);
		scroller.getVerticalScrollBar().setUnitIncrement(16);
		lanesBody.setOpaque(false);
		lanesBody.add(scroller, BorderLayout.CENTER);
		panel.add(timeline.body(), BorderLayout.CENTER);

		lanes.onSelect(this::selectFromLanes);
		lanes.onOpen(bar -> open(bar.id()));
		spans.setVisible(false);
		timeline.remembered(host.memory(), "jobs.timeline");
		return panel;
	}

	/** The lanes' most height before they scroll: the time row and three and a half lanes. */
	static final int LANES_TALL = 22 + 64 * 3 + 32;

	/** The lanes opened or closed: the window's buttons show only with them, and they read again on opening. */
	private void lanesChanged(boolean shown) {
		spans.setVisible(shown);
		if (shown) reloadLanes();
		revalidate();
		repaint();
	}

	/** Shows {@code jobs} as {@code who}'s without watching anything, for tests. */
	void showIndex(Index<Blob, ACell> jobs, String who) {
		index = jobs;
		owner = who;
		refilter();
	}

	/** How the last action went, for tests. */
	String noteText() {
		return note.getText();
	}

	/** Whether the lanes show, for tests. */
	boolean lanesShown() {
		return timeline.isOpen();
	}

	/** Whether the lanes' window buttons show, for tests. */
	boolean spansShown() {
		return spans.isVisible();
	}

	/** The row that shows or hides the lanes, for tests and captures. */
	public tau.ui.components.Reveal timeline() {
		return timeline;
	}

	JobLanes lanes() {
		return lanes;
	}

	JList<JobList.Job> jobList() {
		return list;
	}

	/** A bar chosen in the lanes: its row is selected, or, when the list's filters leave it out, the note says so. */
	void selectFromLanes(JobLanes.Bar bar) {
		JobList.View view = model.view();
		int row = (view == null) ? -1 : view.rowOf(bar.id());
		selectingFromLanes = true;
		try {
			if (row >= 0) {
				list.setSelectedIndex(row);
				list.ensureIndexIsVisible(row);
			} else {
				list.clearSelection();
				setNote("That job isn't in the list with these filters. Press Enter or double-click it to open it.", false);
			}
		} finally {
			selectingFromLanes = false;
		}
		syncButtons();
	}

	/** Reads the lanes again off the event thread: the newest jobs that touch the window, under the list's filters. */
	private void reloadLanes() {
		long run = ++lanesGeneration;
		Index<Blob, ACell> jobs = index;
		String who = owner;
		if (jobs == null || who == null) {
			lanes.setModel(JobLanes.Model.EMPTY);
			return;
		}
		if (!timeline.isOpen()) return;
		JobList.Filter f = filter();
		JobLanes.Span span = lanes.span();
		long now = System.currentTimeMillis();
		long midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
		List<String> order = Orbit.agentKeys();
		String main = Orbit.mainKey();
		new SwingWorker<JobLanes.Model, Void>() {
			@Override
			protected JobLanes.Model doInBackground() {
				return laneModel(jobs, who, f, span, now, midnight, order, main);
			}

			@Override
			protected void done() {
				if (run != lanesGeneration) return;
				try {
					lanes.setModel(get());
					lanes.setMarked(selectedId());
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				} catch (ExecutionException e) {
					setNote("Couldn't read the lanes: " + tau.ui.Problems.describe(e).line(), true);
				}
			}
		}.execute();
	}

	/** The most jobs the lanes read: the newest, so a busy window keeps its own. */
	static final int LANES_MOST = 2000;

	/**
	 * The lanes for {@code owner}'s jobs in {@code index}: the newest
	 * {@link #LANES_MOST} jobs that the list's filter admits and that touch
	 * the window, one lane per agent in the sidebar's order (others after,
	 * by name), then yours, then everyone else's.
	 */
	static JobLanes.Model laneModel(Index<Blob, ACell> index, String owner, JobList.Filter f, JobLanes.Span span, long now,
			long midnight, List<String> order, String mainKey) {
		long from = span.from(now, midnight);
		long since = switch (f.range()) {
			case TODAY -> midnight;
			case WEEK -> now - 7 * Times.DAY;
			case ALL -> 0;
		};
		List<JobLanes.Bar> bars = new ArrayList<>();
		java.util.Map<String, JobLanes.Lane> found = new java.util.HashMap<>();
		for (JobList.Job j : JobList.from(index, owner, 0, java.util.Set.of(), null, LANES_MOST)) {
			if (!f.groups().isEmpty() && !f.groups().contains(j.group())) continue;
			if (f.starter() != null && j.startedBy() != f.starter()) continue;
			if (j.created() <= 0 || j.created() < since) continue;
			long end = j.finished() ? (j.updated() > 0 ? j.updated() : j.created()) : 0;
			if (end > 0 && end < from) continue;
			JobLanes.Lane lane;
			if (j.agent() != null && j.starter() != JobList.Starter.OTHERS) {
				String key = owner + "/g/" + j.agent();
				lane = new JobLanes.Lane(key, Orbit.nameOf(key, j.agent()),
					key.equals(mainKey) ? JobLanes.Who.MAIN : JobLanes.Who.AGENT, key);
			} else if (j.starter() == JobList.Starter.OTHERS) {
				lane = new JobLanes.Lane("others", "Others", JobLanes.Who.OTHERS, null);
			} else {
				lane = new JobLanes.Lane("you", "You", JobLanes.Who.YOU, null);
			}
			found.putIfAbsent(lane.key(), lane);
			JobLanes.Mark mark = mark(j);
			String refused = (mark == JobLanes.Mark.REFUSED) ? refusedAbility(j) : null;
			bars.add(new JobLanes.Bar(j.id(), lane.key(), j.created(), end, mark, refused, j.title(), JobStatus.text(j.status())));
		}
		List<JobLanes.Lane> lanes = new ArrayList<>();
		for (String key : order) if (found.containsKey(key)) lanes.add(found.remove(key));
		JobLanes.Lane you = found.remove("you"), others = found.remove("others");
		List<JobLanes.Lane> rest = new ArrayList<>(found.values());
		rest.sort(java.util.Comparator.comparing((JobLanes.Lane l) -> l.name().toLowerCase(java.util.Locale.ROOT))
			.thenComparing(JobLanes.Lane::key));
		lanes.addAll(rest);
		if (you != null) lanes.add(you);
		if (others != null) lanes.add(others);
		return new JobLanes.Model(lanes, bars);
	}

	/** A job's mark in the lanes, and on the Agents map: a failure that was a refusal shows as refused. */
	public static JobLanes.Mark mark(JobList.Job j) {
		String s = j.status();
		if (s == null) return JobLanes.Mark.OTHER;
		return switch (s) {
			case "PENDING" -> JobLanes.Mark.QUEUED;
			case "STARTED" -> JobLanes.Mark.RUNNING;
			case "PAUSED" -> JobLanes.Mark.PAUSED;
			case "INPUT_REQUIRED", "AUTH_REQUIRED" -> JobLanes.Mark.WAITING;
			case "COMPLETE" -> JobLanes.Mark.COMPLETED;
			case "FAILED" -> (refusal(j) != null) ? JobLanes.Mark.REFUSED : JobLanes.Mark.FAILED;
			case "REJECTED" -> JobLanes.Mark.REFUSED;
			case "CANCELLED" -> JobLanes.Mark.CANCELLED;
			default -> JobLanes.Mark.OTHER;
		};
	}

	/** The permission a refused job was refused, as its record names it, or null. */
	public static String refusedAbility(JobList.Job j) {
		tau.ui.Problems.Problem p = refusal(j);
		return (p != null) ? p.ability() : null;
	}

	/** A job's failure when it was a refusal, else null. */
	private static tau.ui.Problems.Problem refusal(JobList.Job j) {
		if (j.error() == null) return null;
		tau.ui.Problems.Problem p = tau.ui.Problems.classify(j.error(), tau.FailureCode.of(j.record()));
		return (p.kind() == tau.ui.Problems.Kind.REFUSED) ? p : null;
	}

	private void showEmpty(boolean none) {
		listHolder.removeAll();
		listHolder.add(none ? empty : scroll, BorderLayout.CENTER);
		listHolder.revalidate();
		listHolder.repaint();
	}

	private JobList.Job selected() {
		int row = list.getSelectedIndex();
		return (row >= 0 && row < model.getSize()) ? model.getElementAt(row) : null;
	}

	private String selectedId() {
		JobList.Job job = selected();
		return (job != null) ? job.id() : null;
	}

	private void syncButtons() {
		JobList.Job job = selected();
		openButton.setEnabled(job != null);
		openButton.setToolTipText(job == null ? "Select a job first" : "Open its details");
		pauseButton.setVisible(job == null || !job.canResume());
		pauseButton.setEnabled(job != null && job.canPause());
		pauseButton.setToolTipText(why(job, Control.PAUSE));
		resumeButton.setVisible(job != null && job.canResume());
		resumeButton.setToolTipText(why(job, Control.RESUME));
		messageButton.setEnabled(job != null && job.canMessage());
		messageButton.setToolTipText(why(job, Control.MESSAGE));
		cancelButton.setEnabled(job != null && job.canCancel());
		cancelButton.setToolTipText(why(job, Control.CANCEL));
	}

	/** A job's right-click menu: everything the bar and the detail do, and the values worth copying. */
	JPopupMenu menu(JobList.Job job) {
		JPopupMenu m = new JPopupMenu();
		item(m, "Details", "panel-right-open", () -> open(job.id()));
		host.conversation(job).ifPresent(link -> m.add(link.menuItem()));
		host.room(job).ifPresent(link -> m.add(link.menuItem()));
		m.addSeparator();
		if (job.canPause()) item(m, "Pause", "circle-pause", () -> control(job, Control.PAUSE));
		if (job.canResume()) item(m, "Resume", "play", () -> control(job, Control.RESUME));
		if (job.canMessage()) item(m, "Send a message…", "message-square-text", () -> control(job, Control.MESSAGE));
		if (job.canCancel()) item(m, "Cancel…", "circle-x", () -> control(job, Control.CANCEL));
		m.addSeparator();
		item(m, "Copy job ID", "copy", () -> Clipboard.copy(job.id(), list));
		JobDetail.operation(job).addCopyTo(m, list);
		if (job.error() != null) item(m, "Copy error", null, () -> Clipboard.copy(job.error(), list));
		return m;
	}

	private static JMenuItem item(JPopupMenu m, String text, String icon, Runnable action) {
		JMenuItem i = new JMenuItem(text, icon == null ? null : Lucide.icon(icon, 14, Theme::muted));
		i.addActionListener(e -> action.run());
		m.add(i);
		return i;
	}

	/** Why a bar button is unavailable, for its tooltip; null while it is available. */
	static String why(JobList.Job job, Control control) {
		if (job == null) return "Select a job first";
		return switch (control) {
			case PAUSE -> job.canPause() ? null : "Only a running or queued job can be paused";
			case RESUME -> job.canResume() ? null : "Only a paused job can be resumed";
			case MESSAGE -> job.canMessage() ? null
				: job.inboxQuestion() && !job.finished() ? "It is answered in the Inbox"
				: "Only a job that is still going can be sent a message";
			case CANCEL -> job.canCancel() ? null : "It has already finished";
		};
	}

	private void openSelected() {
		JobList.Job job = selected();
		if (job != null) open(job.id());
	}

	private void controlSelected(Control control) {
		JobList.Job job = selected();
		if (job != null) control(job, control);
	}

	// ------------------------------------------------------------------
	// Acting on a job
	// ------------------------------------------------------------------

	private void control(JobList.Job job, Control control) {
		String message = null;
		switch (control) {
			case CANCEL -> {
				if (!Dialogs.choose(this, "Cancel job", "Stop \"" + job.title() + "\"? Anything it has already done stays done.",
					"Cancel job", "Keep running")) return;
			}
			case MESSAGE -> {
				message = Dialogs.prompt(this, "Send a message",
					"Message for \"" + job.title() + "\". Answer a question it asked, or give the agent running it an instruction:", "");
				if (message == null || message.isBlank()) return;
			}
			default -> {
			}
		}
		setNote(switch (control) {
			case PAUSE -> "Pausing…";
			case RESUME -> "Resuming…";
			case CANCEL -> "Cancelling…";
			case MESSAGE -> "Sending…";
		}, false);
		host.control(job, control, message, (text, error) -> {
			setNote(text, error);
			if (listWatch != null) listWatch.refresh();
			if (detail != null) detail.refresh();
		});
	}

	private void setNote(String text, boolean error) {
		note.setText(text);
		Styles.classes(note, Styles.SMALL, error ? Styles.ERROR : Styles.MUTED);
		note.setVisible(text != null && !text.isBlank());
	}

	// ------------------------------------------------------------------
	// The list and the detail
	// ------------------------------------------------------------------

	private void showList() {
		openId = null;
		if (detail != null) detail.close();
		detail = null;
		detailHolder.removeAll();
		cards.show(deck, LIST);
		list.requestFocusInWindow();
	}

	private void showDetail() {
		String id = openId;
		// The list reads only while it is on screen, so a job opened from elsewhere may be newer than its index.
		Index<Blob, ACell> latest = (jobs == null) ? null : Watcher.valueOf(jobs);
		if (latest != null) index = latest;
		if (detail != null) detail.close();
		detail = null;
		named = name(id);
		detailHolder.removeAll();
		// Not found is decided here, from the jobs the list read: a job that goes
		// once its detail is open leaves the detail as it was.
		Blob key = (jobs != null && jobAt(id) != null) ? Blob.fromHex(id) : null;
		if (key == null) {
			detailHolder.add(JobDetail.notFound(), BorderLayout.CENTER);
		} else {
			detail = new JobDetail(jobs.at(key), key, owner, host, new JobDetail.Actions() {
				@Override
				public void control(JobList.Job j, Control c) {
					JobsScreen.this.control(j, c);
				}

				@Override
				public void openJob(String parent) {
					open(parent);
				}

				@Override
				public void shown(JobList.Job job) {
					if (job.title().equals(named)) return;
					named = job.title();
					Navigator.settled(JobsScreen.this);
				}
			});
			detailHolder.add(Scrolls.vertical(detail), BorderLayout.CENTER);
		}
		detailHolder.revalidate();
		detailHolder.repaint();
		cards.show(deck, DETAIL);
	}

	/** Job {@code id} as the jobs were last read, or null. */
	private JobList.Job jobAt(String id) {
		return (owner == null) ? null : JobList.find(index, owner, id);
	}
}
