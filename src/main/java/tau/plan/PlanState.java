package tau.plan;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Where this Home's plan stands, as Settings → Plan, the picker, and the chat
 * show it. The plan key lives only in the venue's encrypted secrets
 * ({@link #KEY_SECRET}); the last status is cached for display so the screen
 * opens at once and offline. The cache is never trusted: every limit is the
 * service's, and a cache that says linked with no key behind it shows the
 * relink state. With the plan off, or nothing linked, this makes no calls.
 * <p>
 * The key is replaced about every 20 hours ({@link #rotateIfDue}), so a copy taken off
 * this computer stops working within a day. A rotation never strands the
 * computer: the service keeps the old key working for a few minutes after it
 * hands over the new one, and a key that stopped before a new one was kept is
 * replaced by restoring, which the Home's signature alone allows
 * (docs/SECURITY.md, "Runtime secret handling").
 */
public final class PlanState {

	/** The secret the plan key is stored under; the model route reads it as {@code s/TAU_PLAN_KEY}. */
	/** The service's answer to a sign-up from a Tau whose plan has not ended. */
	static final String ALREADY_ACTIVE = "plan_already_active";
	public static final String KEY_SECRET = "TAU_PLAN_KEY";

	/** The line once Tau stops waiting for a sign-up with no plan found: it never claims what was charged. */
	public static final String STOPPED_WAITING = "Tau stopped waiting for your sign-up. If you paid, choose I already "
		+ "have a plan to finish linking. If you didn't pay, nothing was charged.";

	static final String CACHE_LINKED = "plan.linked";
	static final String CACHE_STATUS = "plan.status";
	/** When the key was last replaced (an ISO instant), so a rotation is due a day later across restarts. */
	static final String CACHE_ROTATED = "plan.keyRotated";
	/**
	 * When Tau asked for a new key (an ISO instant), until one is stored here:
	 * the key here may be about to stop. Empty or "false" when no rotation is under way.
	 */
	static final String CACHE_ROTATING = "plan.keyRotating";

	/** How long a plan key lasts before Tau replaces it. */
	public static final Duration ROTATE_EVERY = Duration.ofHours(20);
	/** How often Tau looks whether a rotation is due, or one is still to finish. */
	static final Duration CHECK_EVERY = Duration.ofHours(1);
	/** How often an open Settings → Plan reads the plan again ({@link #watch}). */
	static final Duration WATCH_EVERY = Duration.ofSeconds(10);
	/** How soon Tau tries again while an unfinished rotation's old key is in its overlap. */
	static final Duration RETRY_SOON = Duration.ofMinutes(1);
	/** How long Tau counts on the old key after asking for a new one: the service's overlap is five minutes. */
	static final Duration OVERLAP = Duration.ofMinutes(5);

	/** What the screen shows. */
	public enum Phase {
		/** No plan on this computer. */
		FREE,
		/** A sign-up is open in the browser: the code and fingerprint are shown while Tau waits. */
		WAITING,
		/** A plan is linked; {@link #status()} says how it stands. */
		LINKED,
		/** This computer's link stopped working (key revoked, rotated away, or missing). */
		RELINK
	}

	/** The plan key in the venue's encrypted secrets. */
	public interface Keys {
		String read();

		boolean store(String planKey);

		void delete();
	}

	/** Small display state kept between runs (Tau's prefs). */
	public interface Cache {
		String get(String key);

		void set(String key, String value);
	}

	private final PlanSettings settings;
	private final PlanClient client;
	private final Keys keys;
	private final Cache cache;
	private final Clock clock;
	/** Held for a whole rotation, so the daily one and Rotate now never cross. */
	private final Object rotation = new Object();
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

	private volatile Phase phase;
	private volatile PlanStatus status;
	private volatile PlanClient.Started waiting;
	private volatile boolean offline;
	private volatile String notice;
	private ScheduledExecutorService poller;
	private ScheduledFuture<?> polling;
	private ScheduledFuture<?> rotating;
	private ScheduledFuture<?> watching;

	public PlanState(PlanSettings settings, PlanClient client, Keys keys, Cache cache) {
		this(settings, client, keys, cache, Clock.systemUTC());
	}

	/** With a clock of its own: for tests. */
	PlanState(PlanSettings settings, PlanClient client, Keys keys, Cache cache, Clock clock) {
		this.clock = clock;
		this.settings = settings;
		this.client = client;
		this.keys = keys;
		this.cache = cache;
		boolean linked = settings.enabled() && "true".equals(cache.get(CACHE_LINKED));
		String cached = linked ? cache.get(CACHE_STATUS) : null;
		if (cached != null && !cached.isBlank()) {
			try {
				status = PlanStatus.parse(cached);
			} catch (Exception e) {
				status = null;
			}
		}
		phase = linked ? (keys.read() == null ? Phase.RELINK : Phase.LINKED) : Phase.FREE;
	}

	public PlanSettings settings() {
		return settings;
	}

	public boolean enabled() {
		return settings.enabled();
	}

	public Phase phase() {
		return phase;
	}

	/** The last status the service gave, or null. */
	public PlanStatus status() {
		return status;
	}

	/** The open sign-up, while {@link Phase#WAITING}. */
	public PlanClient.Started waiting() {
		return waiting;
	}

	/** Whether the last call could not reach the service (the cached status is shown). */
	public boolean offline() {
		return offline;
	}

	/** A one-line message for the screen after something ended (a sign-up that expired), or null. */
	public String notice() {
		return notice;
	}

	/** Whether included models can be offered in the picker now. */
	public boolean includedUsable() {
		PlanStatus s = status;
		return enabled() && phase == Phase.LINKED && s != null && s.usable();
	}

	public void addListener(Runnable r) {
		listeners.add(r);
	}

	public void removeListener(Runnable r) {
		listeners.remove(r);
	}

	/** Fetches the status when a plan is linked; nothing at all otherwise. */
	public void refresh() {
		refresh(false);
	}

	/**
	 * {@link #refresh()}; with {@code quiet}, listeners hear of a read only
	 * when it changes what the screens show, so a timed read that finds the
	 * plan as it was redraws nothing.
	 */
	private void refresh(boolean quiet) {
		if (!enabled() || phase != Phase.LINKED) return;
		String key = keys.read();
		if (key == null) {
			relink();
			return;
		}
		try {
			accept(client.status(key), quiet);
		} catch (PlanClient.Failure f) {
			String now;
			try {
				now = recovered(key, f);
			} catch (PlanClient.Failure g) {
				return; // a restore that could not finish: shown offline, tried again
			}
			if (now == null) {
				failed(f, quiet);
				return;
			}
			try {
				accept(client.status(now), quiet);
			} catch (PlanClient.Failure again) {
				failed(again, quiet);
			}
		}
	}

	/**
	 * A key to try again with when {@code f} refused {@code sent}: the one a
	 * rotation stored meanwhile, or, while a rotation is unfinished (its new
	 * key never kept, the old one past its overlap), a restored one. Null when
	 * the refusal stands.
	 */
	private String recovered(String sent, PlanClient.Failure f) throws PlanClient.Failure {
		if (!keyRefused(f)) return null;
		synchronized (rotation) {
			String now = keys.read();
			if (now != null && !now.equals(sent)) return now;
			if (rotatingSince() == null) return null;
			try {
				restore();
			} catch (PlanClient.Failure g) {
				// No plan to restore: the refusal stands. Out of reach or at fault: still linked, tried again.
				if (g.status == 404) return null;
				failed(g);
				throw g;
			} catch (RuntimeException e) {
				return null;
			}
			now = keys.read();
			return (now == null || now.equals(sent)) ? null : now;
		}
	}

	/** When the rotation under way asked for its key, or null when none is under way. */
	private Instant rotatingSince() {
		String v = cache.get(CACHE_ROTATING);
		if (v == null || v.isBlank() || v.equals("false")) return null;
		try {
			return Instant.parse(v);
		} catch (RuntimeException e) {
			return Instant.EPOCH; // an older mark ("true"): under way, since an unknown time
		}
	}

	private static boolean keyRefused(PlanClient.Failure f) {
		return f.status == 401 && PlanRefusal.KEY_INVALID.equals(f.code);
	}

	/** Starts a sign-up: returns the page to open in the browser. */
	/**
	 * Starts a sign-up and returns the checkout to open, or null when this Tau
	 * already has a plan: then the plan is restored instead and nothing is opened.
	 */
	public PlanClient.Started startLink() throws PlanClient.Failure {
		requireEnabled();
		PlanClient.Started s;
		try {
			s = client.start();
		} catch (PlanClient.Failure f) {
			if (!ALREADY_ACTIVE.equals(f.code)) throw f;
			restore();
			return null;
		}
		waiting = s;
		notice = null;
		phase = Phase.WAITING;
		changed();
		return s;
	}

	/** One check on the open sign-up; true once it has finished (paid, expired, or unknown). */
	public boolean checkLink() throws PlanClient.Failure {
		PlanClient.Started s = waiting;
		if (s == null) return true;
		PlanClient.Link l = client.linkStatus(s.code());
		switch (l.state() == null ? "" : l.state()) {
			case "pending":
				return false;
			case "active":
				if (l.planKey() != null) {
					linked(l.planKey(), l.plan());
				} else {
					restore();
				}
				return true;
			case "expired":
				stopWaiting();
				return true;
			default:
				cancelLink(null);
				return true;
		}
	}

	/**
	 * Stops waiting for the open sign-up. Tau's own wait says nothing about what
	 * was charged (a checkout can be paid after it, or while Tau could not ask),
	 * so it looks once for a plan this identity has; with none, it goes back to
	 * free saying how to finish linking if the owner did pay.
	 */
	public void stopWaiting() {
		stopPolling();
		if (phase != Phase.WAITING) return;
		try {
			restore();
		} catch (PlanClient.Failure | RuntimeException e) {
			cancelLink(STOPPED_WAITING);
		}
	}

	/**
	 * One poll of the open sign-up; true once it has finished. A poll that fails
	 * keeps waiting, marked offline when the service could not be reached.
	 */
	public boolean pollOnce() {
		try {
			boolean done = checkLink();
			if (offline) {
				offline = false;
				changed();
			}
			return done;
		} catch (PlanClient.Failure f) {
			offline = f.unreachable();
			changed();
			return false;
		}
	}

	/** Checks the open sign-up every three seconds for up to fifteen minutes, then stops waiting. */
	public synchronized void pollLink() {
		stopPolling();
		Instant until = Instant.now().plusSeconds(15 * 60);
		polling = scheduler().scheduleWithFixedDelay(() -> {
			if (pollOnce()) stopPolling();
			else if (Instant.now().isAfter(until)) stopWaiting();
		}, 3, 3, TimeUnit.SECONDS);
	}

	/**
	 * Reads the plan now and then every ten seconds, until {@link #unwatch}:
	 * for while Settings → Plan is on screen, so a change made in the browser
	 * (a cancel, a card fixed) shows by itself. Each read is {@link #refresh},
	 * so nothing is called while the plan is off or nothing is linked.
	 */
	public void watch() {
		watch(WATCH_EVERY);
	}

	/** {@link #watch()} at another pace: for tests. */
	synchronized void watch(Duration every) {
		if (watching != null || !enabled()) return;
		watching = scheduler().scheduleWithFixedDelay(() -> {
			try {
				refresh(true);
			} catch (RuntimeException e) {
				// An unexpected fault in one read must not end the watch.
			}
		}, 0, every.toMillis(), TimeUnit.MILLISECONDS);
	}

	public synchronized void unwatch() {
		if (watching != null) watching.cancel(false);
		watching = null;
	}

	/** Whether the plan is being read again on a timer ({@link #watch}). */
	public synchronized boolean watching() {
		return watching != null;
	}

	/** The one thread the sign-up poll, the rotation check, and the watch run on. */
	private synchronized ScheduledExecutorService scheduler() {
		if (poller == null) {
			poller = Executors.newSingleThreadScheduledExecutor(r -> {
				Thread t = new Thread(r, "plan-link");
				t.setDaemon(true);
				return t;
			});
		}
		return poller;
	}

	public synchronized void stopPolling() {
		if (polling != null) polling.cancel(false);
		polling = null;
	}

	/** Leaves the open sign-up: back to free. */
	public void cancelLink(String message) {
		stopPolling();
		waiting = null;
		notice = message;
		if (phase == Phase.WAITING) phase = Phase.FREE;
		changed();
	}

	/** "I already have a plan": a fresh key for this identity's plan. */
	public void restore() throws PlanClient.Failure {
		requireEnabled();
		PlanClient.Link l = client.restore();
		if (l.planKey() == null) throw new PlanClient.Failure(404, "plan_not_found", "No plan for this identity");
		linked(l.planKey(), l.plan());
	}

	/** Unlinks this computer: the key is revoked at the service and deleted here. */
	public void unlink() throws PlanClient.Failure {
		requireEnabled();
		// Never beside a rotation, which could otherwise store a key after this deletes it.
		synchronized (rotation) {
			try {
				client.unlink();
			} finally {
				keys.delete();
				cache.set(CACHE_LINKED, "false");
				cache.set(CACHE_STATUS, "");
				cache.set(CACHE_ROTATING, "false");
				status = null;
				phase = Phase.FREE;
				changed();
			}
		}
	}

	/** Lowers today's limit (25, 50, 75, or 100 % of the default), or raises it back. */
	public void setDailyLimit(int percent) throws PlanClient.Failure {
		withKey(k -> accept(client.settings(k, percent, null)));
	}

	public void setBackgroundAllowed(boolean allowed) throws PlanClient.Failure {
		withKey(k -> accept(client.settings(k, null, allowed)));
	}

	/** The plan key as the folded details show it: {@code tpk_…} and its last four characters, or null. */
	public String keyHint() {
		String k = enabled() ? keys.read() : null;
		return (k == null || k.length() < 8) ? null : "tpk_…" + k.substring(k.length() - 4);
	}

	/**
	 * Replaces the plan key now (Rotate now). The old key keeps working for a
	 * few minutes, so a rotation that fails part way leaves this computer
	 * linked. Throws {@link IllegalStateException} when the new key could not
	 * be stored here.
	 */
	public void rotate() throws PlanClient.Failure {
		requireEnabled();
		if (phase != Phase.LINKED) throw new IllegalStateException("No plan linked");
		rotateKey(true);
	}

	/**
	 * Renews the plan key after the service refused it as out of date
	 * ({@code plan_key_expired}: the computer slept past its renewal, so the
	 * timed check has not run yet). The key can still be rotated, since the
	 * rotation is signed with this Home's key. Several calls refused together
	 * renew once: a key replaced within the last minute is left as it is.
	 * True when a new key was kept.
	 */
	public boolean renewExpired() {
		// Under the rotation's lock, so a refusal that arrives while another renews finds the key it kept.
		synchronized (rotation) {
			if (!enabled() || phase != Phase.LINKED) return false;
			String at = cache.get(CACHE_ROTATED);
			try {
				if (at != null && !at.isBlank() && clock.instant().isBefore(Instant.parse(at).plus(RETRY_SOON))) return false;
			} catch (RuntimeException e) {
				// an unreadable mark: renew
			}
			try {
				return rotateKey(true);
			} catch (PlanClient.Failure | RuntimeException e) {
				return false;
			}
		}
	}

	/**
	 * Replaces the plan key when the last one is 20 hours old, or when a rotation
	 * never kept its key. True when a new key was kept.
	 * No call at all while the plan is off or nothing is linked; a failure
	 * keeps the key in use and is tried again at the next check.
	 */
	public boolean rotateIfDue() {
		if (!enabled() || phase != Phase.LINKED) return false;
		try {
			return rotateKey(false);
		} catch (PlanClient.Failure | RuntimeException e) {
			return false;
		}
	}

	/**
	 * Checks for a due rotation every hour, starting a minute from now, until
	 * {@link #stopRotating}; every minute instead while an unfinished
	 * rotation's old key is still in its overlap ({@link #nextCheck}).
	 */
	public synchronized void startRotating() {
		if (rotating != null || !enabled()) return;
		rotating = scheduler().schedule(this::check, RETRY_SOON.toSeconds(), TimeUnit.SECONDS);
	}

	public synchronized void stopRotating() {
		if (rotating != null) rotating.cancel(false);
		rotating = null;
	}

	private void check() {
		rotateIfDue();
		synchronized (this) {
			if (rotating != null) rotating = scheduler().schedule(this::check, nextCheck().toSeconds(), TimeUnit.SECONDS);
		}
	}

	/**
	 * How long until the next check: a minute while a rotation is unfinished
	 * and its old key is still in the overlap, so the next try comes while
	 * that key works; an hour otherwise.
	 */
	Duration nextCheck() {
		Instant since = rotatingSince();
		return (since != null && clock.instant().isBefore(since.plus(OVERLAP))) ? RETRY_SOON : CHECK_EVERY;
	}

	private boolean rotateKey(boolean force) throws PlanClient.Failure {
		synchronized (rotation) {
			if (!enabled() || phase != Phase.LINKED) return false;
			String key = keys.read();
			if (key == null) {
				relink();
				return false;
			}
			// A rotation that never kept its key is tried again at once, a day old or not.
			Instant since = rotatingSince();
			if (!force && since == null && !due()) return false;
			// An ended plan's key reads only its status: it is not replaced on a timer.
			PlanStatus s = status;
			if (!force && s != null && s.state() == PlanStatus.State.ENDED) return false;
			// The first ask of a rotation marks when; a try again within the overlap keeps the mark, so it is counted from it.
			if (since == null || !clock.instant().isBefore(since.plus(OVERLAP))) {
				cache.set(CACHE_ROTATING, clock.instant().toString());
			}
			String fresh;
			try {
				fresh = askForKey(key);
			} catch (PlanClient.Failure f) {
				if (!keyRefused(f)) {
					// A refusal leaves the key here as it was; only a lost answer may have left a rotation under way.
					if (!f.unreachable() && f.status < 500 && f.status != 429) cache.set(CACHE_ROTATING, "false");
					failed(f);
					throw f;
				}
				// The key here stopped before a new one was kept (its overlap passed): restoring links afresh.
				try {
					restore();
				} catch (PlanClient.Failure g) {
					failed(g);
					if (g.status == 404) relink();
					throw g;
				}
				return phase == Phase.LINKED;
			}
			if (fresh == null || fresh.isBlank()) throw new IllegalStateException("The plan service gave no key");
			if (!keys.store(fresh)) {
				// The old key keeps working for a few minutes; the next check rotates again or restores.
				throw new IllegalStateException("Could not keep the new plan key");
			}
			cache.set(CACHE_ROTATED, clock.instant().toString());
			cache.set(CACHE_ROTATING, "false");
			changed();
			return true;
		}
	}

	/**
	 * A new key for {@code key}. An answer that never arrived is asked for again
	 * once, at once, with the same key: the service then drops the key it gave
	 * in the lost answer, and the one here keeps its overlap.
	 */
	private String askForKey(String key) throws PlanClient.Failure {
		try {
			return client.rotate(key);
		} catch (PlanClient.Failure f) {
			if (!f.unreachable()) throw f;
			return client.rotate(key);
		}
	}

	/** Whether the key is a day old, or its age was never recorded (a key linked before rotation began). */
	private boolean due() {
		String at = cache.get(CACHE_ROTATED);
		if (at == null || at.isBlank()) return true;
		try {
			return !clock.instant().isBefore(Instant.parse(at).plus(ROTATE_EVERY));
		} catch (RuntimeException e) {
			return true;
		}
	}

	/** The payment provider's billing page for card, invoices, and cancelling. */
	public String billingUrl() throws PlanClient.Failure {
		requireEnabled();
		return client.portal();
	}

	/** The plan's account page in the browser. */
	public String accountUrl() throws PlanClient.Failure {
		requireEnabled();
		return client.accountLink();
	}

	private interface KeyCall {
		void run(String key) throws PlanClient.Failure;
	}

	private void withKey(KeyCall call) throws PlanClient.Failure {
		requireEnabled();
		String key = keys.read();
		if (key == null) {
			relink();
			throw new PlanClient.Failure(401, PlanRefusal.KEY_INVALID, "No plan key on this computer");
		}
		try {
			call.run(key);
		} catch (PlanClient.Failure f) {
			String now = recovered(key, f);
			if (now == null) {
				failed(f);
				throw f;
			}
			try {
				call.run(now);
			} catch (PlanClient.Failure again) {
				failed(again);
				throw again;
			}
		}
	}

	private void linked(String planKey, PlanStatus plan) {
		synchronized (rotation) {
			linkedLocked(planKey, plan);
		}
	}

	private void linkedLocked(String planKey, PlanStatus plan) {
		if (!keys.store(planKey)) {
			notice = "The plan is paid, but Tau could not store its key. Use I already have a plan.";
			phase = Phase.FREE;
			changed();
			return;
		}
		stopPolling();
		waiting = null;
		notice = null;
		cache.set(CACHE_LINKED, "true");
		// A key just handed over is a fresh one: the next rotation is a day from now.
		cache.set(CACHE_ROTATED, clock.instant().toString());
		cache.set(CACHE_ROTATING, "false");
		phase = Phase.LINKED;
		if (plan != null) accept(plan);
		else changed();
	}

	private void accept(PlanStatus s) {
		accept(s, false);
	}

	private void accept(PlanStatus s, boolean quiet) {
		boolean same = quiet && !offline && status != null && status.shown().equals(s.shown());
		status = s;
		offline = false;
		cache.set(CACHE_STATUS, s.raw());
		if (!same) changed();
	}

	private void failed(PlanClient.Failure f) {
		failed(f, false);
	}

	/**
	 * {@link #failed(PlanClient.Failure)}; with {@code quiet}, listeners hear of
	 * a failed read only when it changes what the screens show, so a timed read
	 * that finds the service still out of reach redraws nothing.
	 */
	private void failed(PlanClient.Failure f, boolean quiet) {
		// Only a refused key is a stopped link: a refused signature is this computer's clock.
		if (f.status == 401 && !"plan_signature_invalid".equals(f.code)) {
			relink();
		} else {
			// Out of reach, busy, or a fault: the status shown is the cached one.
			boolean was = offline;
			offline = f.unreachable() || f.status == 429 || f.status >= 500;
			if (!quiet || offline != was) changed();
		}
	}

	private void relink() {
		phase = Phase.RELINK;
		changed();
	}

	private void requireEnabled() {
		if (!enabled()) throw new IllegalStateException("The plan is off");
	}

	private void changed() {
		for (Runnable r : listeners) {
			try {
				r.run();
			} catch (RuntimeException e) {
				// a listener's fault is its own
			}
		}
	}
}
