package tau.ui.jobs;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import tau.JobList;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.DetailRows;
import tau.ui.components.EmptyState;
import tau.ui.components.EntityLink;
import tau.ui.components.Labels;
import tau.ui.components.OperationRef;
import tau.ui.components.SelectableText;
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

	/**
	 * @param record the job's lattice component
	 * @param id     the job's id
	 * @param owner  the principal whose job it is
	 */
	JobDetail(JobRecord record, Blob id, String owner, JobsScreen.Host host, Actions actions) {
		super(new MigLayout("insets 20 28 24 28, fillx, wrap 2, gapy 8", "[]16[grow,fill]", ""));
		this.id = id;
		this.owner = owner;
		this.host = host;
		this.actions = actions;
		setOpaque(false);
		watch = Watcher.watch(this, record, this::render, this::gone);
	}

	/** Reads the record now, as after an action on the job. */
	void refresh() {
		watch.refresh();
	}

	@Override
	public void close() {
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
		add(standing, "span, gapbottom 8");

		DetailRows rows = new DetailRows(this);
		OperationRef operation = operation(job);
		rows.copyable("Operation", operation.shown(), operation.recorded());
		// What it was handed, with anything shaped like a key masked.
		if (job.purpose() != null && !job.purpose().equals(job.title())) {
			rows.copyable("Request", tau.ui.Problems.clean(job.purpose()));
		}
		rows.copyable("Started", job.created() > 0 ? Times.exact(job.created()) : null);
		if (job.timedOut()) {
			rows.copyable("Timed out", job.updated() > 0 ? Times.exact(job.updated()) : null);
			// What the runtime does next, and nothing it does not: no resume, no retry.
			rows.copyable("What next", "It ran out of time and won't go on by itself. It can't be resumed or retried. "
				+ "Cancel it to close it.");
		} else if (job.finished() && job.updated() > 0) rows.copyable("Finished", Times.exact(job.updated()));
		else if (job.updated() > 0) rows.copyable("Last update", Times.exact(job.updated()));
		rows.copyable("Started by", JobLooks.startedBy(job) + (job.caller() != null ? "  (" + job.caller() + ")" : ""));
		// The agent as the sidebar names it ("Scout"); Copy keeps the logged id.
		rows.copyable("Agent", agentShown(job), job.agent());
		host.conversation(job).ifPresent(link -> rows.link("Conversation", link));
		host.room(job).ifPresent(link -> rows.link("Room", link));
		if (job.parent() != null) rows.reference("Ran inside", EntityLink.job(job.parent(), actions::openJob));
		if (job.tokens() > 0) rows.copyable("Tokens", String.format("%,d", job.tokens()));
		rows.code("Job ID", job.id());
		json(rows, "Input", job.record().get(Fields.INPUT));
		json(rows, "Output", job.record().get(Fields.OUTPUT));
		if (partHidden(job.record().get(Fields.INPUT)) || partHidden(job.record().get(Fields.OUTPUT))) {
			add(new SelectableText(SOME_HIDDEN).tone(Styles.MUTED), "skip 1, growx, wmin 0");
		}
		if (job.error() != null) {
			add(Labels.small("Error"), "aligny top");
			add(new SelectableText(job.error()).tone(Styles.ERROR), "growx, wmin 0");
		}
		json(rows, "History", job.record().get(Fields.HISTORY));
		tick(System.currentTimeMillis());
	}

	/** Time since creation includes time queued, paused or waiting for an answer. */
	void tick(long now) {
		if (job == null) return;
		running.setText(job.created() <= 0 ? " " : (job.ended() ? "Took " : "Elapsed time ") + Times.elapsed(job.elapsed(now)));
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
