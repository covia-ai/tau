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
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.MapEntry;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.adapter.AAdapter;
import covia.api.Fields;
import covia.grid.Attribution;
import covia.grid.Job;
import covia.grid.Status;
import covia.venue.Engine;
import covia.venue.RequestContext;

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
 *
 * <p>A run in flight when Tau closes ends with nobody listening: closing
 * cancels it, and after a crash the next start fails it before this is
 * attached. {@link #lookBack} finds those once the venue is open again.
 */
public final class ScheduleNotices {

	private static final Logger log = LoggerFactory.getLogger(ScheduleNotices.class);

	/** The title says no more than this, since a desktop alert carries it and the computer may keep it. */
	static final String FAILED = "A scheduled task failed";
	static final String TIMED_OUT = "A scheduled task ran out of time";
	static final String CUT_OFF = "A scheduled task was stopped";
	static final String ACTION = "Open the job";

	/** How many of the owner's latest jobs {@link #lookBack} reads: a run in flight at the last close is among them. */
	static final int LOOK_BACK = 2_000;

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
		if (did == null || schedule == null || !job.isRecorded() || !endedBadly(job.getStatus())
			|| !mine(did, job.getCaller()) || toldElsewhere.test(job)) {
			return CompletableFuture.completedFuture(false);
		}
		return CompletableFuture.supplyAsync(() -> raise(did, schedule, JobList.project(job.getID(), record, did), false), OFF_THREAD);
	}

	/** Whether {@code caller}, who started a job, is the owner or one of their agents. */
	private static boolean mine(String did, AString caller) {
		String c = text(caller);
		return c != null && (c.equals(did) || c.startsWith(did + ":"));
	}

	/**
	 * For a venue just opened, at {@code opened}: looks once at the owner's
	 * latest jobs for scheduled runs that ended with nobody listening, and
	 * completes with how many notices it raised.
	 *
	 * <ul>
	 * <li>A run the last close cut off: cancelled as the venue shut down, or
	 *     failed by this start's recovery after a crash. Nothing is stored to
	 *     say when the last close was, so it is taken to be after the last of
	 *     the owner's jobs created before {@code opened}: a run interrupted
	 *     earlier than that belongs to an older close. A run whose notice is
	 *     still in the Inbox, read or not, is not told again.</li>
	 * <li>A run of this start that failed before the listener was attached,
	 *     as one that came due while Tau was closed may.</li>
	 * </ul>
	 */
	public CompletableFuture<Integer> lookBack(long opened) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return lookedBack(opened);
			} catch (RuntimeException e) {
				log.warn("Couldn't look for scheduled runs that ended while nobody listened: {}", e.toString());
				return 0;
			}
		}, OFF_THREAD);
	}

	private int lookedBack(long opened) {
		String did = owner.get();
		if (did == null) return 0;
		AString account = Strings.create(did);
		Index<Blob, ACell> index = engine.getVenueState().users().at(account).jobs().getAll();
		long end = index.count();
		long lastBefore = -1; // when the last job before this start was created
		int raised = 0;
		for (long p = end - 1; p >= Math.max(0, end - LOOK_BACK); p--) {
			MapEntry<Blob, ACell> entry = index.entryAt(p);
			AMap<AString, ACell> record = RT.ensureMap(entry.getValue());
			if (record == null) continue;
			JobList.Job job = JobList.project(entry.getKey(), record, did);
			boolean earlier = job.created() < opened;
			if (earlier && lastBefore < 0) lastBefore = job.created();
			String schedule = Ids.text(record.get(Fields.SCHEDULE));
			if (schedule == null || !mine(did, Attribution.caller(record, account))) continue; // a record names its caller only when it is not the account
			if (earlier) {
				if (cutOff(record) && job.updated() >= lastBefore && raise(did, schedule, job, true)) raised++;
			} else if (endedBadly(RT.ensureString(record.get(Fields.STATUS))) && !toldElsewhere(did, entry.getKey())
					&& raise(did, schedule, job, false)) {
				raised++;
			}
		}
		return raised;
	}

	/** Whether the venue's closing ended the run of {@code record}: cancelled on the way down, or found unfinished on the way up. */
	private static boolean cutOff(AMap<AString, ACell> record) {
		AString status = RT.ensureString(record.get(Fields.STATUS));
		String error = text(record.get(Fields.ERROR));
		if (Status.CANCELLED.equals(status)) return AAdapter.VENUE_SHUT_DOWN.equals(error);
		return Status.FAILED.equals(status)
			&& (AAdapter.RESTARTED_BEFORE_START.equals(error) || AAdapter.RESTARTED_DURING_EXECUTION.equals(error));
	}

	/** As the listener asks of the job it is handed, for one read back from the owner's history. */
	private boolean toldElsewhere(String did, Blob id) {
		Job job = engine.jobs().getJob(id, RequestContext.of(Strings.create(did)));
		return job != null && toldElsewhere.test(job);
	}

	private synchronized boolean raise(String did, String schedule, JobList.Job job, boolean cutOff) {
		String place = "jobs/" + job.id();
		String last = told.get(schedule);
		if (place.equals(last) || (last != null && unread(did, last))) return false;
		if (cutOff && (last != null || noticeAt(did, place, false))) {
			// One look tells of a schedule once, by its latest run: an earlier run the same close stopped adds nothing,
			// whether that latest run was told just now or by an earlier start.
			told.putIfAbsent(schedule, place);
			return false;
		}
		boolean timedOut = job.timedOut();
		String error = firstLine(job.error());
		String title = cutOff ? CUT_OFF : timedOut ? TIMED_OUT : FAILED;
		String text = "\"" + name(schedule, job) + "\" " + (cutOff ? "was running when Tau closed, and was stopped."
			: (timedOut ? "ran out of time" : "did not finish") + ((error == null) ? "." : ": " + error));
		try {
			boolean raised = Notifications.raise(engine, did, new Notifications.Raise(Notifications.Kind.NEWS,
				"schedule:" + schedule, title, text)
				.with(Notifications.PLACE, place).with(Notifications.ACTION, ACTION));
			if (raised) {
				told.put(schedule, place);
				log.info("Told the owner that a run of schedule {} {}", schedule, cutOff ? "was cut off" : "did not finish");
			}
			return raised;
		} catch (RuntimeException e) {
			log.warn("Couldn't leave the notice of a scheduled run that failed: {}", e.getClass().getSimpleName());
			return false;
		}
	}

	/** Whether the notice that opens {@code place} is still in the Inbox, unread. */
	private boolean unread(String did, String place) {
		return noticeAt(did, place, true);
	}

	/** Whether a notice that opens {@code place} is in the Inbox: any, or only one unread. */
	private boolean noticeAt(String did, String place, boolean unreadOnly) {
		for (Notifications.Notice n : new Notifications.Source(engine, did, did).project().notices()) {
			if (place.equals(n.place()) && (n.unread() || !unreadOnly)) return true;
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

	private static String text(ACell cell) {
		return (cell == null) ? null : cell.toString();
	}

	private static String firstLine(String error) {
		if (error == null || error.isBlank()) return null;
		String line = error.strip();
		int nl = line.indexOf('\n');
		return (nl < 0) ? line : line.substring(0, nl).strip();
	}
}
