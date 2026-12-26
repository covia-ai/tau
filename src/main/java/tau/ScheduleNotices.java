package tau;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import covia.api.Fields;
import covia.grid.Job;
import covia.grid.Status;
import covia.venue.Engine;

/**
 * The Inbox notice for a scheduled run that did not finish: a run one of the
 * owner's schedules started, kept in their job history, that failed, was
 * refused or ran out of time. It names the schedule and opens the job
 * (docs/INBOX.md, "A scheduled run that failed").
 *
 * <p>A schedule has one notice. While the owner has not read it, later
 * failures of the same schedule raise nothing more, so a repeating schedule
 * that keeps failing tells once and the notice opens the first run that went
 * wrong; once it is read, the next failure is news again. What the plan
 * stopped is left to the plan's own notice, which tells of it once a day.
 */
public final class ScheduleNotices {

	private static final Logger log = LoggerFactory.getLogger(ScheduleNotices.class);

	/** The title says no more than this, since a desktop alert carries it and the computer may keep it. */
	static final String FAILED = "A scheduled task failed";
	static final String TIMED_OUT = "A scheduled task ran out of time";
	static final String ACTION = "Open the job";

	/** Raising a notice is a venue transaction, and the listener runs inside a job's own update. */
	private static final Executor OFF_THREAD = work -> Thread.ofVirtual().start(work);

	private final Engine engine;
	private final Supplier<String> owner;
	private final Supplier<List<Schedule.Event>> pending;
	private final Predicate<Job> toldElsewhere;
	/** For each schedule told of since Tau started, the place its notice opens. */
	private final Map<String, String> told = new ConcurrentHashMap<>();

	/**
	 * {@code owner} gives the DID whose schedules these are, or null while
	 * there is none. {@code pending} gives their pending events, which hold a
	 * schedule's own name. {@code toldElsewhere} says whether another notice
	 * tells the owner of a job's failure, as the plan's does.
	 */
	public ScheduleNotices(Engine engine, Supplier<String> owner, Supplier<List<Schedule.Event>> pending,
			Predicate<Job> toldElsewhere) {
		this.engine = engine;
		this.owner = owner;
		this.pending = pending;
		this.toldElsewhere = toldElsewhere;
	}

	/**
	 * For {@code JobManager}'s update listener: every job's change, most of
	 * them not a schedule's. Completes true when it raised a notice.
	 */
	public CompletableFuture<Boolean> updated(Job job) {
		if (job == null || !endedBadly(job.getStatus()) || job.getData().get(Fields.SCHEDULE) == null) {
			return CompletableFuture.completedFuture(false);
		}
		return failed(job);
	}

	private static boolean endedBadly(AString status) {
		return Status.FAILED.equals(status) || Status.REJECTED.equals(status) || Status.TIMEOUT.equals(status);
	}

	/**
	 * Looks at a job that ended badly; completes true when it raised a notice.
	 * One that no schedule started, that is not the owner's or their agents',
	 * or that has no record to open is left alone.
	 */
	CompletableFuture<Boolean> failed(Job job) {
		String did = owner.get();
		AMap<AString, ACell> record = job.getData();
		String schedule = Ids.text(record.get(Fields.SCHEDULE));
		String caller = (job.getCaller() == null) ? null : job.getCaller().toString();
		if (did == null || schedule == null || !job.isRecorded() || !endedBadly(job.getStatus())
			|| caller == null || !(caller.equals(did) || caller.startsWith(did + ":"))
			|| toldElsewhere.test(job)) {
			return CompletableFuture.completedFuture(false);
		}
		return CompletableFuture.supplyAsync(() -> raise(did, schedule, JobList.project(job.getID(), record, did)), OFF_THREAD);
	}

	private synchronized boolean raise(String did, String schedule, JobList.Job job) {
		String place = "jobs/" + job.id();
		String last = told.get(schedule);
		if (place.equals(last) || (last != null && unread(did, last))) return false;
		boolean timedOut = job.timedOut();
		String error = firstLine(job.error());
		String text = "\"" + name(schedule, job) + "\" " + (timedOut ? "ran out of time" : "did not finish")
			+ ((error == null) ? "." : ": " + error);
		try {
			boolean raised = Notifications.raise(engine, did, new Notifications.Raise(Notifications.Kind.NEWS,
				"schedule:" + schedule, timedOut ? TIMED_OUT : FAILED, text)
				.with(Notifications.PLACE, place).with(Notifications.ACTION, ACTION));
			if (raised) {
				told.put(schedule, place);
				log.info("Told the owner that a run of schedule {} did not finish", schedule);
			}
			return raised;
		} catch (RuntimeException e) {
			log.warn("Couldn't leave the notice of a scheduled run that failed: {}", e.getClass().getSimpleName());
			return false;
		}
	}

	/** Whether the notice that opens {@code place} is still in the Inbox, unread. */
	private boolean unread(String did, String place) {
		for (Notifications.Notice n : new Notifications.Source(engine, did, did).project().notices()) {
			if (place.equals(n.place()) && n.unread()) return true;
		}
		return false;
	}

	/** The schedule's own name while it is pending, else what the run was for. */
	private String name(String schedule, JobList.Job job) {
		try {
			String title = Schedule.titleOf(pending.get(), schedule);
			if (title != null && !title.isBlank()) return title;
		} catch (RuntimeException e) {
			log.debug("Couldn't list the schedule to name a failed run: {}", e.toString());
		}
		return job.title();
	}

	private static String firstLine(String error) {
		if (error == null || error.isBlank()) return null;
		String line = error.strip();
		int nl = line.indexOf('\n');
		return (nl < 0) ? line : line.substring(0, nl).strip();
	}
}
