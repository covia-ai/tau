package tau.plan;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.Strings;
import covia.grid.Job;
import covia.grid.Status;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * The owner hears once a day when the plan refuses work that runs without
 * them: a scheduled task, or an agent working on its own. On the first such
 * refusal of a UTC day (the day the plan's daily limit keeps) the owner's
 * Inbox gets one note in the chat card's words, and one notification. A
 * refusal the chat has just shown as a card is already in front of the
 * owner, so it leaves no note. Only the owner's own work counts: the owner
 * and their agents ({@code <owner>:g:<id>}), never the venue's helpers.
 */
public final class PlanNotices {

	private static final Logger log = LoggerFactory.getLogger(PlanNotices.class);

	public static final String TITLE = "Scheduled tasks stopped";

	static final String OP_HITL_REQUEST = "v/ops/hitl/request";
	static final String ASK = "plan-note";
	static final String SEEN = "seen";
	/** A note stands for the day it is about, then expires. */
	static final long EXPIRES_SECONDS = 24L * 3600;
	/** How near a chat card must be to a failure to have shown it. */
	static final long CARD_WINDOW_SECONDS = 30;
	/** How long after a failure Tau waits for the chat to show its card. */
	static final long DEFAULT_DELAY_MILLIS = 5_000;

	/** The refusals that stop work until something changes; busy, a fault, or Covia's own account pass. */
	static final java.util.Set<String> LASTING = java.util.Set.of(PlanRefusal.LIMIT, PlanRefusal.DAILY_LIMIT,
		PlanRefusal.MODEL_NOT_INCLUDED, PlanRefusal.INACTIVE, PlanRefusal.PAUSED, PlanRefusal.STOPPED,
		PlanRefusal.NOT_FOUND, PlanRefusal.NOT_LINKED);

	private final Engine engine;
	private final Supplier<String> owner;
	private final Supplier<PlanStatus> status;
	private final Consumer<String> notify;
	private final Supplier<Instant> now;
	private final Executor later;
	private volatile Instant cardShown = Instant.EPOCH;
	private volatile Supplier<String> replaceToken = () -> null;
	private LocalDate noted;

	public PlanNotices(Engine engine, Supplier<String> owner, Supplier<PlanStatus> status, Consumer<String> notify,
			Supplier<Instant> now, long delayMillis) {
		this.engine = engine;
		this.owner = owner;
		this.status = status;
		this.notify = notify;
		this.now = now;
		this.later = CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS);
	}

	/** With the real clock and wait. */
	public PlanNotices(Engine engine, Supplier<String> owner, Supplier<PlanStatus> status, Consumer<String> notify) {
		this(engine, owner, status, notify, Instant::now, DEFAULT_DELAY_MILLIS);
	}

	/**
	 * What runs, off the caller's thread, when the service refuses the token on
	 * one of the owner's jobs: replacing it ({@link PlanState#tokenRefused}). It
	 * returns the code of a refusal that stands, or null.
	 */
	public void onTokenRefused(Supplier<String> replace) {
		this.replaceToken = replace;
	}

	/** The chat has shown a plan card just now. */
	public void shownInChat() {
		cardShown = now.get();
	}

	/** For {@code JobManager}'s update listener: every job's change, most of them not ours. */
	public void updated(Job job) {
		if (job != null && Status.FAILED.equals(job.getStatus())) failed(job);
	}

	/**
	 * Looks at a failed job; completes true when it raised the day's note.
	 * A job that is not the owner's, or not the plan's refusal, is left alone.
	 */
	public CompletableFuture<Boolean> failed(Job job) {
		String did = owner.get();
		String caller = (job.getCaller() == null) ? null : job.getCaller().toString();
		if (did == null || caller == null || !(caller.equals(did) || caller.startsWith(did + ":"))) {
			return CompletableFuture.completedFuture(false);
		}
		String code = PlanRefusal.classify(job.getErrorMessage(), false);
		Instant at = now.get();
		if (PlanRefusal.isToken(code)) {
			// Usually passing: the token is replaced now, the next call goes through, and there is no note.
			return CompletableFuture.supplyAsync(replaceToken).thenCompose(stands -> stands == null
				? CompletableFuture.completedFuture(false)
				: CompletableFuture.supplyAsync(() -> raise(did, stands, at), later));
		}
		if (code == null || !LASTING.contains(code)) return CompletableFuture.completedFuture(false);
		return CompletableFuture.supplyAsync(() -> raise(did, code, at), later);
	}

	private boolean raise(String did, String code, Instant at) {
		if (Math.abs(cardShown.getEpochSecond() - at.getEpochSecond()) <= CARD_WINDOW_SECONDS) return false;
		LocalDate day = at.atZone(ZoneOffset.UTC).toLocalDate();
		synchronized (this) {
			if (day.equals(noted)) return false;
			noted = day;
		}
		PlanStatus s = status.get();
		PlanRefusal.Context c = PlanRefusal.Context.of(null, s == null ? null : s.resetsAt(),
			s == null ? null : s.pausedReason(), java.time.ZoneId.systemDefault());
		if (s != null) c = c.dailyLimitPercent(s.dailyLimitPercent()).stopped(s.serviceStopped()).named(s.planName());
		PlanRefusal card = PlanRefusal.of(code, c);
		String words = card.text();
		ACell request = Hitl.request(TITLE)
			.description("Work that runs without you was stopped by your plan. " + words)
			.ask(Hitl.choice(ASK, "Tau tells you this once a day.").option(SEEN, "Got it"))
			.timeout(EXPIRES_SECONDS).build();
		try {
			engine.jobs().invokeOperation(OP_HITL_REQUEST, request, RequestContext.of(Strings.create(did)));
			notify.accept(TITLE + ". " + words);
			log.info("Noted in the Inbox that the plan stopped work that runs without the owner ({})", code);
			return true;
		} catch (RuntimeException e) {
			synchronized (this) {
				if (day.equals(noted)) noted = null;
			}
			log.warn("Couldn't leave the plan's note in the Inbox: {}", e.getClass().getSimpleName());
			return false;
		}
	}
}
