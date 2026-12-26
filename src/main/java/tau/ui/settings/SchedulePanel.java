package tau.ui.settings;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.Timer;

import com.formdev.flatlaf.FlatClientProperties;

import tau.JobList;
import tau.Schedule;
import tau.ui.components.Badge;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Chip;
import tau.ui.components.Clipboard;
import tau.ui.components.DetailRows;
import tau.ui.components.Dialogs;
import tau.ui.components.EmptyState;
import tau.ui.components.EntityLink;
import tau.ui.components.Fields;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.OperationRef;
import tau.ui.components.SelectableText;
import tau.ui.components.StatTile;
import tau.ui.components.StatusLabel;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Theme;
import tau.ui.components.Times;
import tau.ui.components.Tone;
import tau.ui.jobs.JobStatus;
import tau.ui.shell.Keys;
import convex.core.data.ACell;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Schedule</b> settings page: what is set to run on its own for the
 * acting principal — reminders, routines and check-ins scheduled by the owner,
 * the assistant or any other agent — soonest first. A summary strip says
 * what is next, how much repeats and how the last runs went; below it one
 * card per event shows when it runs next (counting down live), how often, and
 * how its last run went, with <em>Run now</em>, <em>Cancel</em> and a fold-out
 * of the details, its input among them. A run that fired but never started
 * says so; one still going says for how long, and whether that is too long is
 * the owner's call. The conversation an agent's run worked in opens from its
 * card. Reading is a read ({@link Schedule}); the two buttons are
 * actions, each confirmed first.
 */
@SuppressWarnings("serial")
public final class SchedulePanel extends SettingsPage {

	/** What the page asks of the app. Each answers on the event thread. */
	public interface Host {
		/** Read this principal's schedule, returning the events or a failure. */
		void refresh(BiConsumer<List<Schedule.Event>, String> done);

		/**
		 * A value that differs whenever the schedule, or how a run of it went, may have: the page reads
		 * again when it changes. Null for nothing to follow. Asked for on the watcher's thread, so it must
		 * only read.
		 */
		default convex.core.data.ACell changes() {
			return null;
		}

		/** Fire the event now; {@code done} gets a note and whether it is an error. */
		void runNow(Schedule.Event event, Result done);

		/** Cancel the event; {@code done} gets a note and whether it is an error. */
		void cancel(Schedule.Event event, Result done);

		/**
		 * Schedule {@code operation} with an already-checked {@code input} (null:
		 * none) to run first in {@code afterMillis}, then every
		 * {@code everyMillis} (0: once); {@code done} as above.
		 */
		void schedule(String operation, ACell input, long afterMillis, long everyMillis, boolean track, Result done);

		/** Open the conversation {@code sessionId} of agent {@code agentId}, as the chat shows it. */
		void openConversation(String agentId, String sessionId);

		void openInJobs(String jobId);
	}

	/** How an action went: a note for the action bar, and whether it is an error. */
	public interface Result {
		void done(String note, boolean error);
	}

	private static final long SECOND = Times.SECOND, MINUTE = Times.MINUTE, HOUR = Times.HOUR, DAY = Times.DAY;
	/** How often the countdowns are redrawn while the page is on screen. */
	private static final int TICK_MS = 15_000;

	private final Host host;
	private final JPanel summary = new JPanel(new MigLayout("insets 0, fillx, gap 10", "[grow,fill,sg s][grow,fill,sg s][grow,fill,sg s]", ""));
	private final JPanel list = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 8", "[grow,fill]", ""));
	private final Timer ticker;
	private final List<Row> rows = new ArrayList<>();
	/** Handles whose details are open, kept across refreshes. */
	private final Set<String> expanded = new HashSet<>();
	private final JLabel count = Labels.small(" ");
	private final JButton refreshButton = Buttons.icon(Lucide.icon("refresh-cw", 16, Theme::muted),
		"Read the schedule again");
	private List<Schedule.Event> events = List.of();
	private boolean refreshPending;
	/** Invalidates reads and action results when the acting principal changes. */
	private long generation;
	/** How the last Run now or Cancel went, kept over the refresh it triggers. */
	private String actionNote;
	private boolean actionError;

	public SchedulePanel(Host host) {
		super("New…");
		this.host = host;
		summary.setOpaque(false);
		list.setOpaque(false);
		refreshButton.addActionListener(e -> refresh());
		JPanel top = new JPanel(new MigLayout("insets 0, fillx", "[grow][]", ""));
		top.setOpaque(false);
		top.add(count, "growx");
		top.add(refreshButton);
		addSpan(top, "gapbottom 6");
		addSpan(summary, "gapbottom 16");
		addSpan(list);
		primary.setIcon(Lucide.icon("plus", 14, () -> primary.getForeground()));
		primary.setToolTipText("Schedule an operation to run later, once, or repeatedly");
		onPrimary(() -> newEvent(Draft.EMPTY, null, Fault.NONE));

		// Countdowns move on their own while the page is showing, and an event
		// that has come due is read again so it moves to its next slot.
		ticker = new Timer(TICK_MS, e -> tick());
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
			if (isShowing()) ticker.start();
			else ticker.stop();
		});
	}

	/**
	 * Shows the schedule as read: {@code events} soonest first, or the
	 * {@code error} that stopped the read — the page then says so rather than
	 * claiming nothing is scheduled.
	 */
	private void show(List<Schedule.Event> events, String error) {
		refreshPending = false;
		failed = error != null;
		refreshButton.setEnabled(true);
		this.events = (events == null) ? List.of() : List.copyOf(events);
		rows.clear();
		summary.removeAll();
		list.removeAll();
		if (error != null) {
			list.add(new EmptyState("circle-alert", Tone.ERROR, "Couldn't read the schedule",
				"Try again with the refresh button. If it keeps failing, the log has the details."));
			setNote(error, true);
		} else if (this.events.isEmpty()) {
			list.add(new EmptyState("calendar-clock", Tone.ACCENT, "Nothing is scheduled",
				"Ask your assistant to remind you of something or to check in regularly, or schedule an "
					+ "operation yourself with New."));
			if (!following) clearNote();
		} else {
			long now = System.currentTimeMillis();
			buildSummary(now);
			expanded.retainAll(this.events.stream().map(Schedule.Event::handle).toList());
			for (Schedule.Event e : this.events) {
				Row row = new Row(e);
				rows.add(row);
				list.add(row.card);
			}
			tick(now);
			if (!following) clearNote();
		}
		count.setText(this.events.isEmpty() || error != null ? " "
			: this.events.size() == 1 ? "1 scheduled" : this.events.size() + " scheduled");
		if (error == null && actionNote != null) setNote(actionNote, actionError);
		actionNote = null;
		revalidate();
		repaint();
	}

	/** Drops what was shown when the user logs out or switches. */
	public void clear() {
		// Nothing is followed once its reader has gone: the next bind starts again.
		if (watch != null) watch.close();
		watch = null;
		aloud = false;
		again = false;
		afresh = false;
		failed = false;
		acting = 0;
		generation++;
		refreshPending = false;
		refreshButton.setEnabled(true);
		primary.setEnabled(true);
		actionNote = null;
		count.setText(" ");
		events = List.of();
		rows.clear();
		expanded.clear();
		summary.removeAll();
		list.removeAll();
		clearNote();
		revalidate();
		repaint();
	}

	/** The watch that reads the schedule again when it, or the outcome of a run, may have changed. */
	private tau.ui.binding.Watcher.Watch<?> watch;
	/**
	 * Whether the read in flight was asked for aloud; whether a change asked for another while it ran; and
	 * whether a refresh did, whose reading must be a fresh one.
	 */
	private boolean aloud, again, afresh;
	/** Whether the reading being shown came of following: it leaves the note on the page alone. */
	private boolean following;
	/** Whether the page shows that the schedule could not be read. */
	private boolean failed;
	/** How many of the page's own actions are in flight: their rows are not replaced under them. */
	private int acting;

	/**
	 * Reads the schedule and follows it while the page shows: an event an
	 * agent queued or cancelled, and how each run went, appear without the
	 * refresh button. The events are still read through the host, as the
	 * acting principal may see them.
	 */
	public void bind() {
		if (watch != null) watch.close();
		watch = tau.ui.binding.Watcher.watch(list, host::changes, value -> follow());
		refresh();
	}

	/** Reads the schedule again, saying so: on the way in, on the refresh button and after an action. */
	public void refresh() {
		refreshButton.setEnabled(false);
		setNote("Reading the schedule…", false);
		if (refreshPending) {
			// The read in flight may have begun before what this one is for: it is dropped and read afresh.
			aloud = true;
			afresh = true;
			return;
		}
		read(true);
	}

	/**
	 * Reads again in silence, because something the page follows changed. Only
	 * a reading that differs changes the page, and then only the rows that
	 * differ; one that fails leaves the page as it is. While an action of the
	 * page's own is being asked about or is in flight nothing is read this
	 * way: the action reads when it ends.
	 */
	void follow() {
		if (acting > 0) return;
		if (refreshPending) {
			again = true;
			return;
		}
		read(false);
	}

	private void read(boolean saying) {
		long binding = generation;
		refreshPending = true;
		aloud = saying;
		host.refresh((read, error) -> {
			if (binding != generation) return;
			boolean said = aloud, more = again, fresh = afresh;
			aloud = false;
			again = false;
			afresh = false;
			if (fresh) {
				// A refresh was asked for while it ran: this reading may be from before what the asking was
				// for, so the next one is the one shown, with the note of the action that asked.
				read(true);
				return;
			}
			if (said) {
				show(read, error);
			} else {
				refreshPending = false;
				quietly(read, error);
			}
			if (more) follow();
		});
	}

	private void quietly(List<Schedule.Event> read, String error) {
		if (error != null || read == null || acting > 0) return;
		if (failed || !handles(read).equals(handles(events))) {
			following = !failed; // the note of a reading that failed goes with it; any other stays
			try {
				show(read, null);
			} finally {
				following = false;
			}
			return;
		}
		if (read.equals(events)) return;
		// The same events, some of them changed: only those rows are made again, where they were.
		for (int i = 0; i < read.size(); i++) {
			if (read.get(i).equals(events.get(i))) continue;
			Row row = new Row(read.get(i));
			rows.set(i, row);
			list.remove(i);
			list.add(row.card, i);
		}
		events = List.copyOf(read);
		long now = System.currentTimeMillis();
		summary.removeAll();
		buildSummary(now);
		tick(now);
		revalidate();
		repaint();
	}

	/** The rows' cards in order: for tests, to tell a row made again from one left alone. */
	List<java.awt.Component> cards() {
		return rows.stream().<java.awt.Component>map(r -> r.card).toList();
	}

	/** Whether the page says the schedule could not be read: for tests. */
	boolean showsFailure() {
		return failed;
	}

	/** The {@code i}th row: for tests. */
	Row rowAt(int i) {
		return rows.get(i);
	}

	private static List<String> handles(List<Schedule.Event> events) {
		return events.stream().map(Schedule.Event::handle).toList();
	}

	private void tick() {
		long now = System.currentTimeMillis();
		// Something has come due: it has fired (or is firing) and moved on.
		for (Schedule.Event e : events) {
			if (e.nextAt() <= now - 2 * SECOND) {
				follow();
				break;
			}
		}
		tick(now);
	}

	private void tick(long now) {
		for (Row r : rows) r.update(now);
	}

	// ------------------------------------------------------------------
	// Summary strip
	// ------------------------------------------------------------------

	private void buildSummary(long now) {
		Schedule.Event next = events.get(0);
		long repeating = events.stream().filter(Schedule.Event::recurring).count();
		long failed = events.stream().filter(Schedule.Event::failed).count();
		long waiting = events.stream().filter(e -> JobList.Group.of(e.lastStatus()) == JobList.Group.WAITING).count();
		Schedule.Event longest = events.stream().filter(Schedule.Event::running)
			.min(java.util.Comparator.comparingLong(Schedule.Event::lastFiredAt)).orElse(null);

		summary.add(new StatTile("clock", Tone.ACCENT, "Next up", Times.relative(next.nextAt(), now), next.title()));
		summary.add(new StatTile("repeat", Tone.ACCENT, "Scheduled", Times.plural(events.size(), "event"),
			repeating == 0 ? "None repeat" : repeating == events.size() ? "All repeat" : repeating + " repeat"));
		if (failed > 0) {
			summary.add(new StatTile("circle-alert", Tone.ERROR, "Last runs", failed + " failed", "Open one for the error"));
		} else if (waiting > 0) {
			summary.add(new StatTile("circle-pause", Tone.WARNING, "Last runs", waiting + " waiting for you",
				"Answer in your Inbox"));
		} else if (longest != null) {
			long running = events.stream().filter(Schedule.Event::running).count();
			summary.add(new StatTile("loader-circle", Tone.ACCENT, "Last runs", running + " running",
				(running == 1 ? "For " : "The longest for ") + Times.elapsed(now - longest.lastFiredAt())));
		} else {
			summary.add(new StatTile("circle-check", Tone.SUCCESS, "Last runs", "No failures", "Of those tracked"));
		}
	}

	// ------------------------------------------------------------------
	// One event
	// ------------------------------------------------------------------

	final class Row {
		private final long binding = generation;
		private final EntityLink lastJob;
		private final OperationRef operation;
		private final Optional<EntityLink> conversation;
		final Schedule.Event event;
		final Card card = new Card(14);
		final JLabel next = Styles.classes(new JLabel(), Styles.STRONG);
		final JLabel nextAt = Labels.small("");
		final JLabel lastWhen = Labels.small("");
		final JLabel outcome;
		final JButton run = Buttons.icon(Lucide.icon("play", 16, Theme::muted), "Run now");
		final JButton cancel = Buttons.icon(Lucide.icon("trash-2", 16, Theme::muted), "Remove from schedule…");
		final JButton fold = Buttons.icon(null, null);
		final JPanel details;

		Row(Schedule.Event e) {
			this.event = e;
			operation = new OperationRef(e.label(), e.operation());
			lastJob = e.lastJob() == null || e.lastJob().isBlank() ? null : EntityLink.job(e.lastJob(), host::openInJobs);
			conversation = EntityLink.conversation(e.lastAgent(), e.lastSession(), host::openConversation);
			card.setLayout(new MigLayout("insets 12 14 12 10, fillx, hidemode 3, gapy 0",
				"[]14[grow,fill,180:]16[140!]12[150!]8[]2[]2[]", "[]"));

			// What it is: the kind as a badge, the name, how often, the reference.
			card.add(new Badge(e.recurring() ? "repeat" : "calendar-clock", Tone.ACCENT, 30), "aligny top");
			JPanel what = column();
			JLabel name = Labels.lead(e.title());
			name.setToolTipText((e.purpose() != null) ? e.label() + " · " + e.operation() : e.operation());
			what.add(name, "wmin 0");
			JPanel chips = new JPanel(new MigLayout("insets 0, gap 6", "", ""));
			chips.setOpaque(false);
			chips.add(e.recurring() ? new Chip(every(e.everyMillis()), "repeat", Tone.ACCENT)
				: new Chip("Once", "calendar-clock", Tone.ACCENT));
			what.add(chips, "wmin 0, gaptop 4");
			card.add(what, "wmin 0, aligny top");

			// When it runs next, counting down.
			JPanel when = column();
			JPanel nextLine = new JPanel(new MigLayout("insets 0, gap 6", "", ""));
			nextLine.setOpaque(false);
			nextLine.add(new JLabel(Lucide.icon("clock", 14, Theme::muted)));
			nextLine.add(next);
			when.add(Labels.small("Next run"));
			when.add(nextLine, "gaptop 2");
			when.add(nextAt, "gaptop 1");
			card.add(when, "aligny top");

			// How the last run went.
			JPanel last = column();
			last.add(Labels.small("Last run"));
			outcome = lastOutcome(e);
			last.add(outcome, "gaptop 2");
			last.add(lastWhen, "gaptop 1");
			card.add(last, "aligny top");

			run.addActionListener(a -> onRun());
			cancel.addActionListener(a -> onCancel());
			fold.addActionListener(a -> toggle());
			// The card's own menu, from whichever of its buttons has the keyboard.
			for (JButton b : List.of(run, cancel, fold)) Keys.onMenu(b, () -> menu().show(b, 0, b.getHeight()));
			card.add(run, "aligny center");
			card.add(cancel, "aligny center");
			card.add(fold, "aligny center, wrap");

			details = details(this);
			card.add(details, "span, growx, wmin 0, gaptop 12");
			setExpanded(expanded.contains(e.handle()));

			// A hover outline; a click anywhere outside the buttons folds the details,
			// and a right-click opens the card's menu.
			MouseAdapter hover = new MouseAdapter() {
				@Override
				public void mouseEntered(MouseEvent m) {
					card.outline(() -> Theme.fade(Theme.accent(), 0.45f));
				}

				@Override
				public void mouseExited(MouseEvent m) {
					if (!card.contains(javax.swing.SwingUtilities.convertPoint(m.getComponent(), m.getPoint(), card))) {
						card.outline((Color) null);
					}
				}

				@Override
				public void mousePressed(MouseEvent m) {
					if (m.isPopupTrigger()) popup(m);
				}

				@Override
				public void mouseReleased(MouseEvent m) {
					if (m.isPopupTrigger()) popup(m);
				}

				@Override
				public void mouseClicked(MouseEvent m) {
					if (javax.swing.SwingUtilities.isLeftMouseButton(m)) toggle();
				}

				private void popup(MouseEvent m) {
					menu().show(m.getComponent(), m.getX(), m.getY());
				}
			};
			listen(card, hover);
			card.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
		}

		void update(long now) {
			long d = event.nextAt() - now;
			next.setText(d <= 0 ? "Due now" : Times.relative(event.nextAt(), now));
			if (d < HOUR) Styles.classes(next, Styles.STRONG, Styles.ACCENT);
			else Styles.classes(next, Styles.STRONG);
			nextAt.setText(Times.absolute(event.nextAt()));
			nextAt.setToolTipText(Times.exact(event.nextAt()));
			lastWhen.setText(event.lastFiredAt() > 0 ? Times.relative(event.lastFiredAt(), now) : " ");
			if (event.running()) outcome.setText(JobStatus.text(event.lastStatus()) + " for " + Times.elapsed(now - event.lastFiredAt()));
			lastWhen.setToolTipText(event.lastFiredAt() > 0 ? Times.exact(event.lastFiredAt()) : null);
		}

		void toggle() {
			setExpanded(!details.isVisible());
		}

		void setExpanded(boolean on) {
			details.setVisible(on);
			if (on) expanded.add(event.handle());
			else expanded.remove(event.handle());
			fold.setIcon(Lucide.icon(on ? "chevron-down" : "chevron-right", 16, Theme::muted));
			fold.setToolTipText(on ? "Hide the details" : "Show the details");
			card.revalidate();
			card.repaint();
		}

		void onRun() {
			String also = event.recurring()
				? "It stays scheduled and runs again " + Times.relative(event.nextAt(), System.currentTimeMillis()).toLowerCase(java.util.Locale.ROOT) + "."
				: "It runs once now and will not run again later.";
			if (!asked(() -> Dialogs.confirm(SchedulePanel.this, "Run now", "Run \"" + event.title() + "\" now? " + also))) return;
			busy(true, "Running " + event.title() + "…");
			host.runNow(event, this::finished);
		}

		void onCancel() {
			String what = event.recurring() ? "It won't run again." : "It won't run.";
			if (!asked(() -> Dialogs.choose(SchedulePanel.this, "Remove from schedule",
				"Remove \"" + event.title() + "\"? " + what, "Remove", "Keep"))) return;
			busy(true, "Removing " + event.title() + "…");
			host.cancel(event, this::finished);
		}

		void finished(String note, boolean error) {
			if (binding != generation) return;
			busy(false, null);
			actionNote = note;
			actionError = error;
			refresh();
		}

		/** The card's right-click menu: everything its buttons do, and the values worth copying. */
		JPopupMenu menu() {
			JPopupMenu m = new JPopupMenu();
			item(m, "Run now", "play", this::onRun).setEnabled(run.isEnabled());
			item(m, details.isVisible() ? "Hide details" : "Show details", null, this::toggle);
			if (lastJob != null) m.add(lastJob.menuItem());
			conversation.ifPresent(link -> m.add(link.menuItem()));
			item(m, "New from this…", "plus", () -> newLike(event))
				.setToolTipText("A new event with this one's operation, input, and timing");
			m.addSeparator();
			operation.addCopyTo(m, card);
			item(m, "Copy handle", null, () -> Clipboard.copy(event.handle(), card));
			if (lastJob != null) item(m, "Copy last job id", null, () -> Clipboard.copy(event.lastJob(), card));
			if (event.lastError() != null) item(m, "Copy error", null, () -> Clipboard.copy(event.lastError(), card));
			m.addSeparator();
			item(m, "Remove from schedule…", "trash-2", this::onCancel).setEnabled(cancel.isEnabled());
			return m;
		}

		/**
		 * The owner's answer to a question about this row. While it is open the row is not made again under
		 * it, and what changed meanwhile is read when it is turned down.
		 */
		private boolean asked(java.util.function.BooleanSupplier question) {
			acting++;
			boolean yes;
			try {
				yes = question.getAsBoolean();
			} finally {
				acting = Math.max(0, acting - 1);
			}
			if (!yes) follow();
			return yes;
		}

		void busy(boolean on, String note) {
			acting = Math.max(0, acting + (on ? 1 : -1));
			run.setEnabled(!on);
			cancel.setEnabled(!on);
			run.setIcon(Lucide.icon(on ? "loader-circle" : "play", 16, Theme::muted));
			if (note != null) setNote(note, false);
		}
	}

	private static JMenuItem item(JPopupMenu m, String text, String icon, Runnable action) {
		JMenuItem i = new JMenuItem(text, icon == null ? null : Lucide.icon(icon, 14, Theme::muted));
		i.addActionListener(e -> action.run());
		m.add(i);
		return i;
	}

	/**
	 * Hands {@code listener} to {@code c} and everything inside it except
	 * buttons, which act for themselves, and the details, whose text is for
	 * selecting — so a click or right-click anywhere else on a card reaches it.
	 */
	private static void listen(java.awt.Component c, MouseAdapter listener) {
		if (c instanceof javax.swing.AbstractButton || "details".equals(c.getName())) return;
		c.addMouseListener(listener);
		if (c instanceof java.awt.Container k) {
			for (java.awt.Component child : k.getComponents()) listen(child, listener);
		}
	}

	// ------------------------------------------------------------------
	// New event
	// ------------------------------------------------------------------

	private enum Unit {
		MINUTES("minutes", MINUTE), HOURS("hours", HOUR), DAYS("days", DAY);

		final String label;
		final long millis;

		Unit(String label, long millis) {
			this.label = label;
			this.millis = millis;
		}

		@Override
		public String toString() {
			return label;
		}

		/** The largest unit that divides {@code ms} exactly, with the amount in it. */
		static Object[] of(long ms) {
			for (Unit u : new Unit[] { DAYS, HOURS, MINUTES }) {
				if (ms >= u.millis && ms % u.millis == 0) return new Object[] { (int) (ms / u.millis), u };
			}
			return new Object[] { (int) Math.max(1, ms / MINUTE), MINUTES };
		}
	}

	/** Which of the New dialog's fields a refusal was about, so it reopens with that one outlined. */
	private enum Fault {
		NONE, OPERATION, INPUT
	}

	/** What the New dialog holds, so it can reopen as it was after a refusal. */
	private record Draft(String operation, String input, int firstAmount, Unit firstUnit, boolean repeat,
			int everyAmount, Unit everyUnit, boolean track) {

		static final Draft EMPTY = new Draft("", "", 1, Unit.HOURS, false, 1, Unit.DAYS, true);

		/** A new event shaped like {@code e}: its operation, input, repeat and tracking. */
		static Draft like(Schedule.Event e) {
			Object[] every = Unit.of(e.recurring() ? e.everyMillis() : DAY);
			Object[] first = Unit.of(e.recurring() ? e.everyMillis() : HOUR);
			return new Draft(e.operation() != null ? e.operation() : "", inputText(e.input()), (Integer) first[0],
				(Unit) first[1], e.recurring(), (Integer) every[0], (Unit) every[1], e.tracked());
		}
	}

	/** Opens the New dialog on an event like {@code e}, asking for any value the venue hides, which can't be copied. */
	private void newLike(Schedule.Event e) {
		boolean hidden = Schedule.hides(e.input());
		newEvent(Draft.like(e), hidden ? RETYPE : null, hidden ? Fault.INPUT : Fault.NONE);
	}

	private static final String RETYPE = "Part of this event's input is hidden, because it is or may be secret. "
		+ "Type it again where it says HIDDEN.";

	/** Opens the New dialog on {@code draft}, with {@code error} from a previous attempt shown above it. */
	private void newEvent(Draft draft, String error, Fault fault) {
		NewForm f = new NewForm(draft, error, fault);
		if (!Dialogs.form(this, "Schedule an operation", f.panel)) return;
		Draft typed = f.read();
		if (typed.operation().isEmpty()) {
			newEvent(typed, "Choose an operation to run.", Fault.OPERATION);
			return;
		}
		ACell parsed;
		try {
			parsed = Schedule.parseInput(typed.input());
		} catch (IllegalArgumentException x) {
			newEvent(typed, x.getMessage(), Fault.INPUT);
			return;
		}
		if (Schedule.hides(parsed)) {
			newEvent(typed, RETYPE, Fault.INPUT);
			return;
		}
		long after = typed.firstAmount() * typed.firstUnit().millis;
		long every = typed.repeat() ? typed.everyAmount() * typed.everyUnit().millis : 0;
		primary.setEnabled(false);
		setNote("Scheduling " + typed.operation() + "…", false);
		long binding = generation;
		acting++; // nothing is read under it: its own read follows
		host.schedule(typed.operation(), parsed, after, every, typed.track(), (note, failed) -> {
			if (binding != generation) return;
			acting = Math.max(0, acting - 1);
			primary.setEnabled(true);
			if (failed) {
				clearNote();
				newEvent(typed, note, Fault.NONE);
				return;
			}
			actionNote = note;
			actionError = false;
			refresh();
		});
	}

	/** The New dialog's form, filled from a {@link Draft} and read back into one. */
	static final class NewForm {
		final JPanel panel = new JPanel(new MigLayout("insets 4 0 0 0, wrap 2, gapy 8", "[]14[grow,fill]", ""));
		private final JTextField operation;
		private final TextArea input = new TextArea(5, 30).placeholder("{ … }  optional, JSON5");
		private final JSpinner firstAmount;
		private final JComboBox<Unit> firstUnit = new JComboBox<>(Unit.values());
		private final JCheckBox repeat;
		private final JSpinner everyAmount;
		private final JComboBox<Unit> everyUnit = new JComboBox<>(Unit.values());
		private final JCheckBox track;

		NewForm(Draft draft, String error, Fault fault) {
			operation = new JTextField(draft.operation(), 30);
			operation.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "v/ops/…");
			operation.setToolTipText("The operation to run, by reference: v/ops/agent/trigger, v/ops/http/get, …");
			Styles.classes(operation, Styles.MONOSPACED);
			input.setText(draft.input());
			Styles.classes(input, Styles.MONOSPACED);
			input.setToolTipText("What the operation is given each time it runs, as a JSON object");
			JScrollPane inputScroll = new JScrollPane(input);

			firstAmount = spinner(draft.firstAmount());
			firstUnit.setSelectedItem(draft.firstUnit());
			repeat = new JCheckBox("Every", draft.repeat());
			repeat.setOpaque(false);
			everyAmount = spinner(draft.everyAmount());
			everyUnit.setSelectedItem(draft.everyUnit());
			Runnable sync = () -> {
				everyAmount.setEnabled(repeat.isSelected());
				everyUnit.setEnabled(repeat.isSelected());
			};
			repeat.addActionListener(e -> sync.run());
			sync.run();
			track = new JCheckBox("Keep each run in my job history", draft.track());
			track.setOpaque(false);
			track.setToolTipText("Kept runs show how they went here; untracked ones leave no record");

			if (error != null) {
				panel.add(new SelectableText(error).tone(Styles.ERROR), "span 2, growx, wmin 0, wmax 460, gapbottom 4");
			}
			panel.add(Labels.muted("Operation"));
			panel.add(operation, "growx");
			panel.add(Labels.muted("Input"), "aligny top, gaptop 4");
			panel.add(inputScroll, "growx, h 96!");
			panel.add(Labels.muted("First run"));
			panel.add(row(Labels.text("In"), firstAmount, firstUnit));
			panel.add(Labels.muted("Repeats"));
			panel.add(row(repeat, everyAmount, everyUnit));
			panel.add(new JLabel());
			panel.add(track);
			if (fault == Fault.OPERATION) Fields.flag(operation);
			else if (fault == Fault.INPUT) Fields.flag(inputScroll, input);
		}

		Draft read() {
			return new Draft(operation.getText().trim(), input.getText(), (Integer) firstAmount.getValue(),
				(Unit) firstUnit.getSelectedItem(), repeat.isSelected(), (Integer) everyAmount.getValue(),
				(Unit) everyUnit.getSelectedItem(), track.isSelected());
		}
	}

	private static JSpinner spinner(int value) {
		JSpinner s = new JSpinner(new SpinnerNumberModel(Math.max(1, value), 1, 9999, 1));
		s.setPreferredSize(new Dimension(76, s.getPreferredSize().height));
		return s;
	}

	private static JPanel row(JComponent... parts) {
		JPanel p = new JPanel(new MigLayout("insets 0, gap 8", "", ""));
		p.setOpaque(false);
		for (JComponent c : parts) p.add(c);
		return p;
	}

	private static JPanel details(Row row) {
		Schedule.Event e = row.event;
		JPanel d = new JPanel(new MigLayout("insets 12 52 2 0, fillx, wrap 2, gapy 6", "[]16[grow,fill]", ""));
		d.setName("details");
		d.setOpaque(false);
		d.setBorder(tau.ui.components.Borders.hairlineTop());
		DetailRows fields = new DetailRows(d);
		fields.copyable("Operation", row.operation.shown(), row.operation.path());
		fields.text("Repeats", e.recurring() ? every(e.everyMillis()) + ", on a fixed grid. Missed runs are skipped"
			: "No, it runs once");
		fields.text("Next run", Times.exact(e.nextAt()));
		fields.text("Last run", e.lastFiredAt() > 0 ? Times.exact(e.lastFiredAt()) : "Not yet");
		fields.text("History", e.tracked() ? "Each run is kept in your job history"
			: "Runs aren't kept, so how they went isn't known");
		String input = inputText(e.input());
		if (!input.isEmpty()) fields.code("Input", input);
		if (row.lastJob != null) fields.reference("Last job", row.lastJob);
		row.conversation.ifPresent(link -> fields.link("Conversation", link));
		if (e.lastError() != null) {
			d.add(Labels.small("Error"), "aligny top");
			SelectableText err = new SelectableText(e.lastError()).tone(Styles.ERROR);
			d.add(err, "growx, wmin 0");
		}
		fields.code("Handle", e.handle());
		return d;
	}

	private static JLabel lastOutcome(Schedule.Event e) {
		if (e.lastFiredAt() <= 0) return outcome("hourglass", Tone.MUTED, "Not run yet", null);
		if (e.couldNotStart()) {
			return outcome("circle-alert", Tone.ERROR, "Couldn't start",
				"It fired but never started, so it left no record; check its operation and input");
		}
		String s = e.lastStatus();
		if (s == null) {
			return e.tracked() ? outcome("history", Tone.MUTED, "Ran", null)
				: outcome("history", Tone.MUTED, "Ran", "Runs aren't kept, so how it went isn't known");
		}
		JobStatus status = new JobStatus(s);
		if (JobList.Group.of(s) == JobList.Group.WAITING) status.setToolTipText("Answer the question in your Inbox");
		else if (e.lastError() != null) status.setToolTipText(e.lastError());
		return status;
	}

	private static JLabel outcome(String icon, Tone tone, String text, String tooltip) {
		JLabel l = new StatusLabel(text, icon, tone);
		l.setToolTipText(tooltip);
		return l;
	}

	// ------------------------------------------------------------------
	// Small pieces
	// ------------------------------------------------------------------

	private static JPanel column() {
		JPanel p = new JPanel(new MigLayout("insets 0, wrap 1, gapy 0", "[grow,fill]", ""));
		p.setOpaque(false);
		return p;
	}

	/** "Every 15 minutes", "Every hour", "Every 2 days": an interval in its largest exact unit. */
	static String every(long millis) {
		if (millis % DAY == 0) return everyUnit(millis / DAY, "day");
		if (millis % HOUR == 0) return everyUnit(millis / HOUR, "hour");
		if (millis % MINUTE == 0) return everyUnit(millis / MINUTE, "minute");
		return everyUnit(Math.max(1, millis / SECOND), "second");
	}

	private static String everyUnit(long n, String unit) {
		return (n == 1) ? "Every " + unit : "Every " + n + " " + unit + "s";
	}

	/** An event's input as the New dialog and the details show it: pretty JSON, or nothing. */
	static String inputText(ACell input) {
		return (input == null) ? "" : convex.core.util.JSON.toStringPretty(input);
	}
}
