package tau.plan;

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
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

	private volatile Phase phase;
	private volatile PlanStatus status;
	private volatile PlanClient.Started waiting;
	private volatile boolean offline;
	private volatile String notice;
	private ScheduledExecutorService poller;
	private ScheduledFuture<?> polling;

	public PlanState(PlanSettings settings, PlanClient client, Keys keys, Cache cache) {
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
		if (!enabled() || phase != Phase.LINKED) return;
		String key = keys.read();
		if (key == null) {
			relink();
			return;
		}
		try {
			accept(client.status(key));
		} catch (PlanClient.Failure f) {
			failed(f);
		}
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
		if (poller == null) {
			poller = Executors.newSingleThreadScheduledExecutor(r -> {
				Thread t = new Thread(r, "plan-link");
				t.setDaemon(true);
				return t;
			});
		}
		Instant until = Instant.now().plusSeconds(15 * 60);
		polling = poller.scheduleWithFixedDelay(() -> {
			if (pollOnce()) stopPolling();
			else if (Instant.now().isAfter(until)) stopWaiting();
		}, 3, 3, TimeUnit.SECONDS);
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
		try {
			client.unlink();
		} finally {
			keys.delete();
			cache.set(CACHE_LINKED, "false");
			cache.set(CACHE_STATUS, "");
			status = null;
			phase = Phase.FREE;
			changed();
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

	/** Replaces the plan key with a fresh one; the old one stops at once. */
	public void rotate() throws PlanClient.Failure {
		withKey(k -> {
			String fresh = client.rotate(k);
			// The service has already retired the old key: this computer needs linking again.
			if (fresh == null || !keys.store(fresh)) {
				throw new PlanClient.Failure(401, PlanRefusal.KEY_INVALID, "Could not keep the new key");
			}
			changed();
		});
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
			failed(f);
			throw f;
		}
	}

	private void linked(String planKey, PlanStatus plan) {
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
		phase = Phase.LINKED;
		if (plan != null) accept(plan);
		else changed();
	}

	private void accept(PlanStatus s) {
		status = s;
		offline = false;
		cache.set(CACHE_STATUS, s.raw());
		changed();
	}

	private void failed(PlanClient.Failure f) {
		// Only a refused key is a stopped link: a refused signature is this computer's clock.
		if (f.status == 401 && !"plan_signature_invalid".equals(f.code)) {
			relink();
		} else {
			// Out of reach, busy, or a fault: the status shown is the cached one.
			offline = f.unreachable() || f.status == 429 || f.status >= 500;
			changed();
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
