package tau.ui.jobs;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import tau.JobList;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.DetailRows;
import tau.ui.components.Disclosure;
import tau.ui.components.EmptyState;
import tau.ui.components.EntityLink;
import tau.ui.components.Labels;
import tau.ui.components.OperationRef;
import tau.ui.components.Section;
import tau.ui.components.SelectableText;
import tau.ui.components.StatTile;
import tau.ui.components.Styles;
import tau.ui.components.Times;
import tau.ui.components.Tone;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.api.Fields;
import covia.venue.JobRecord;
import net.miginfocom.swing.MigLayout;

/**
 * Everything about one job: its status and the actions it allows, then its
 * times, who started it, what it ran, the agent and conversation, the job it
 * ran inside, its tokens, and its input, output, error and history in full,
 * each copyable.
 *
 * <p>It wraps the job's {@link JobRecord}, Covia's lattice component for it,
 * and watches it while on screen ({@link Watcher}): whenever the record
 * changes it lays itself out again. A record that goes leaves it as it was.
 */
@SuppressWarnings("serial")
final class JobDetail extends JPanel implements AutoCloseable {

	/** What the detail asks of the Jobs screen. */
	interface Actions {
		void control(JobList.Job job, JobsScreen.Control control);

		/** Opens job {@code id}, the one this one ran inside. */
		void openJob(String id);

		/** The record has been read, or changed: {@code job} is what it now says. */
		void shown(JobList.Job job);
	}

	private final Blob id;
	private final String owner;
	private final JobsScreen.Host host;
	private final Actions actions;
	private final Watcher.Watch<ACell> watch;
	private final JLabel running = Labels.small(" ");
	private JobList.Job job;
	/** The schedule whose title was last asked for, whether an answer came, and the answer. */
	private String scheduleAsked, scheduleTitle;
	private boolean scheduleAnswered, closed;

	/**
	 * @param record the job's lattice component
	 * @param id     the job's id
	 * @param owner  the principal whose job it is
	 */
	JobDetail(JobRecord record, Blob id, String owner, JobsScreen.Host host, Actions actions) {
		super(new MigLayout("insets 20 28 24 28, fillx, wrap 1, gapy 12", "[grow,fill]", ""));
		this.id = id;
		this.owner = owner;
		this.host = host;
		this.actions = actions;
		setOpaque(false);
		watch = Watcher.watch(this, record, this::render, this::gone);
	}

	/**
	 * How the schedule that started the job reads: its title once the host
	 * has found it among the pending events, its id until then, and the id
	 * with a note when it is not there, as after a one-off has run. Asks the
	 * host once for each schedule.
	 */
	private String scheduleShown(String schedule) {
		if (!schedule.equals(scheduleAsked)) {
			scheduleAsked = schedule;
			scheduleAnswered = false;
			scheduleTitle = null;
			host.scheduleTitle(schedule, title -> {
				if (closed || !schedule.equals(scheduleAsked)) return;
				scheduleAnswered = true;
				scheduleTitle = title;
				// The record has not changed, so the watch would not draw it again.
				if (job != null) render(job.record());
			});
		}
		if (scheduleTitle != null) return tau.ui.Problems.clean(scheduleTitle);
		return scheduleAnswered ? schedule + "  (not among your pending schedules)" : schedule;
	}

	/** Reads the record now, as after an action on the job. */
	void refresh() {
		watch.refresh();
	}

	@Override
	public void close() {
		closed = true;
		watch.close();
	}

	/** The job as last read, or null before the first read. */
	JobList.Job job() {
		return job;
	}

	/** What a job's detail shows when there is no such job. */
	static JComponent notFound() {
		return new EmptyState("search-x", Tone.MUTED, "Job not found",
			"It isn't among your jobs, or its record has been removed.");
	}

	/** The record has no value: it was removed while on view, or was never there. Says so in place of the job. */
	private void gone() {
		removeAll();
		job = null;
		add(notFound(), "span, growx");
		revalidate();
		repaint();
	}

	/** Shows the record {@code value}. Package-visible for tests, whose views are never on screen. */
	void render(ACell value) {
		AMap<AString, ACell> record = RT.ensureMap(value);
		if (record == null) return; // not a job record: keep what is shown
		removeAll();
		job = JobList.project(id, record, owner);
		lay(job);
		actions.shown(job);
		revalidate();
		repaint();
	}

	private void lay(JobList.Job job) {
		// The title and how it stands, with what can be done about it.
		JLabel title = Labels.title(job.title());
		add(title, "span, wmin 0");
		JPanel standing = new JPanel(new MigLayout("insets 0, gap 10", "", ""));
		standing.setOpaque(false);
		standing.add(new JobStatus(job.status()));
		standing.add(running);
		if (job.canPause()) standing.add(Buttons.withIcon(Buttons.action("Pause"), "circle-pause",
			() -> actions.control(job, JobsScreen.Control.PAUSE)));
		if (job.canResume()) standing.add(Buttons.withIcon(Buttons.action("Resume"), "play",
			() -> actions.control(job, JobsScreen.Control.RESUME)));
		if (job.canMessage()) standing.add(Buttons.withIcon(Buttons.action("Send a message…"), "message-square-text",
			() -> actions.control(job, JobsScreen.Control.MESSAGE)));
		if (job.canCancel()) standing.add(Buttons.withIcon(Buttons.danger("Cancel…"), "circle-x",
			() -> actions.control(job, JobsScreen.Control.CANCEL)));
		add(standing, "span");

		// How it went, who for, and when: what is worth seeing before any line is read.
		String who = JobLooks.startedBy(job);
		String agent = agentShown(job);
		add(StatTile.row(
			new StatTile(JobLooks.icon(job.status()), JobLooks.tone(job.status()), "How it went", JobLooks.status(job.status()),
				(job.error() != null) ? "It reported an error" : job.finished() ? "It has ended" : "It has not ended"),
			new StatTile("user-round", Tone.MUTED, "Started by", who, (agent == null) ? "No agent ran it" : agent.equals(who) ? "One of your agents" : "Run by " + agent),
			new StatTile("clock", Tone.MUTED, "Started", job.created() > 0 ? Times.exact(job.created()) : "Not recorded",
				(job.finished() && job.updated() > 0) ? "Finished " + Times.exact(job.updated())
					: job.finished() ? "It has ended" : "Still open")));

		Section ran = new Section("What ran", "The operation, what it was asked, and whom it ran for.", -1);
		JPanel facts = grid();
		ran.row(facts);
		add(ran);
		DetailRows rows = new DetailRows(facts);
		OperationRef operation = operation(job);
		rows.copyable("Operation", operation.shown(), operation.recorded());
		// What it was handed, with anything shaped like a key masked.
		if (job.purpose() != null && !job.purpose().equals(job.title())) {
			rows.copyable("Request", tau.ui.Problems.clean(job.purpose()));
		}
		rows.copyable("Started", job.created() > 0 ? Times.exact(job.created()) : null);
		if (job.waiting()) {
			// What it waits for, in its own words, and how to answer from here.
			if (job.question() != null) rows.copyable(job.needsLeave() ? SAYS : ASKS, job.question());
			rows.copyable("What next", whatNext(job));
		}
		// How far a message to an agent elsewhere got, when the failure says: whether sending again is safe.
		String after = job.sentToAgentHere() ? tau.ui.Problems.afterAgentFailure(tau.FailureCode.of(job.record())) : null;
		if (after != null && job.error() != null && !job.waiting()) rows.copyable("What next", after);
		if (job.finished() && job.updated() > 0) rows.copyable("Finished", Times.exact(job.updated()));
		else if (job.updated() > 0) rows.copyable("Last update", Times.exact(job.updated()));
		rows.copyable("Started by", JobLooks.startedBy(job) + (job.caller() != null ? "  (" + job.caller() + ")" : ""));
		String schedule = job.schedule();
		if (schedule != null) {
			rows.copyable("Schedule", scheduleShown(schedule), schedule);
			rows.link("Change schedule", EntityLink.schedule(host::openSchedule));
		}
		// The agent as the sidebar names it ("Scout"); Copy keeps the logged id.
		rows.copyable("Agent", agentShown(job), job.agent());
		host.conversation(job).ifPresent(link -> rows.link("Conversation", link));
		host.room(job).ifPresent(link -> rows.link("Room", link));
		if (job.parent() != null) rows.reference("Ran inside", EntityLink.job(job.parent(), actions::openJob));
		if (job.tokens() > 0) rows.copyable("Tokens", String.format("%,d", job.tokens()));

		// What came of it: the error where there was one, and what it gave back.
		ACell output = job.record().get(Fields.OUTPUT);
		if (job.error() != null || output != null) {
			Section produced = new Section("What it produced", "What the job gave back, as the venue recorded it.", -1);
			JPanel results = grid();
			produced.row(results);
			if (job.error() != null) {
				results.add(Labels.small("Error"), "aligny top");
				results.add(new SelectableText(job.error()).tone(Styles.ERROR), "growx, wmin 0");
			}
			json(new DetailRows(results), "Output", output);
			if (partHidden(output)) results.add(new SelectableText(SOME_HIDDEN).tone(Styles.MUTED), "skip 1, growx, wmin 0");
			add(produced);
		}

		// The record as it is kept: long, and for the few times it is wanted, so it is folded.
		JPanel raw = grid();
		DetailRows kept = new DetailRows(raw);
		kept.code("Job ID", job.id());
		ACell input = job.record().get(Fields.INPUT);
		json(kept, "Input", input);
		if (partHidden(input)) raw.add(new SelectableText(SOME_HIDDEN).tone(Styles.MUTED), "skip 1, growx, wmin 0");
		json(kept, "History", job.record().get(Fields.HISTORY));
		Section record = new Section("Record", "The job's id, what it was handed, and each step the venue logged.", -1);
		Disclosure fold = new Disclosure(Labels.small("Show the record"), raw).compact();
		fold.setName("job-record");
		// Open stays open while the record is read again under it.
		fold.setExpanded(recordOpen);
		fold.onToggle(() -> recordOpen = fold.isExpanded());
		record.row(fold);
		add(record);
		tick(System.currentTimeMillis());
	}

	/** The row that holds what a waiting job asks. */
	static final String ASKS = "It asks";
	/** The same row for a job that waits for leave, which says where to give it. */
	static final String SAYS = "It says";
	/** How a job that asked in words is answered. */
	static final String ANSWER = "It is waiting on you. Send a message to answer it, or cancel it.";
	/** A question put to the Inbox is answered there. */
	static final String IN_INBOX = "It is waiting on you. Answer it in the Inbox.";
	/** A job that waits for leave to go on. */
	static final String LEAVE = "It needs you to sign in or give permission where it says. It may then go on by itself.";
	/** A waiting job that says nothing about what it waits for. */
	static final String WAITS = "It is waiting for an answer.";

	/** What the owner can do about a waiting job, by what it waits for. */
	static String whatNext(JobList.Job job) {
		if (job.inboxQuestion()) return IN_INBOX;
		if (job.needsLeave()) return LEAVE;
		return (job.question() != null || job.agentTask()) ? ANSWER : WAITS;
	}

	private boolean recordOpen;

	/** Label and value side by side, one fact to a line. */
	private static JPanel grid() {
		JPanel p = new JPanel(new MigLayout("insets 0, fillx, wrap 2, gapy 8", "[]16[grow,fill]", ""));
		p.setOpaque(false);
		return p;
	}

	/** Time since creation includes time queued, paused or waiting for an answer. */
	void tick(long now) {
		if (job == null) return;
		running.setText(job.created() <= 0 ? " " : (job.finished() ? "Took " : "Elapsed time ") + Times.elapsed(job.elapsed(now)));
	}

	static OperationRef operation(JobList.Job job) {
		return new OperationRef(job.name(), job.operation());
	}

	/** The job's agent as the sidebar names it ("Scout"), or null when no agent ran it. */
	static String agentShown(JobList.Job job) {
		return tau.ui.orbit.Orbit.agentName(job.agent());
	}

	/** In place of an input or output hidden whole. */
	static final String ALL_HIDDEN = "Not kept in this record, because it may hold a secret";
	/** Under an input and output with a hidden value among others. */
	static final String SOME_HIDDEN = "HIDDEN stands for a secret, or what may hold one. The job had the real value; this record doesn't keep it.";

	/** Whether {@code value} is shown with a hidden value among others, which the page then explains. */
	private static boolean partHidden(ACell value) {
		return !Fields.HIDDEN.equals(value) && tau.Schedule.hides(value);
	}

	private static void json(DetailRows rows, String label, ACell value) {
		if (value == null) return;
		if (Fields.HIDDEN.equals(value)) rows.text(label, ALL_HIDDEN);
		else rows.code(label, JSON.toStringPretty(value));
	}
}
