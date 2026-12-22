package tau.plan;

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
 * show it. The last status is cached for display so the screen opens at once
 * and offline. The cache is never trusted: every limit is the service's. With
 * the plan off, or nothing linked, this makes no calls.
 * <p>
 * Included models sign in with an identity token Tau writes itself ({@link
 * PlanTokens}), kept in the venue's encrypted secrets ({@link #TOKEN_SECRET})
 * and good for model calls alone. Tau writes the next one before it runs out
 * ({@link #renewIfDue}), with no network call. The owner chooses how long each
 * lasts, up to a day ({@link #setTokenHours}).
 */
public final class PlanState {

	/** The service's answer to a sign-up from a Tau whose plan has not ended. */
	static final String ALREADY_ACTIVE = "plan_already_active";
	/** The secret the token for model calls is stored under; the model route reads it as {@code s/TAU_PLAN_TOKEN}. */
	public static final String TOKEN_SECRET = "TAU_PLAN_TOKEN";

	/** The line once Tau stops waiting for a sign-up with no plan found: it never claims what was charged. */
	public static final String STOPPED_WAITING = "Tau stopped waiting for your sign-up. If you paid, choose I already "
		+ "have a plan to finish linking. If you didn't pay, nothing was charged.";

	/** The line when the service knows no plan for the identity this computer was linked as. */
	public static final String NO_PLAN = "The plan service has no plan for this identity, so included models are off here.";

	static final String CACHE_LINKED = "plan.linked";
	static final String CACHE_STATUS = "plan.status";
	/** How many hours a token for model calls lasts, as the owner chose. */
	static final String CACHE_HOURS = "plan.tokenHours";
	/** How many seconds the service's clock is ahead of this computer's, once a refusal has shown they differ. */
	static final String CACHE_CLOCK = "plan.clockAhead";

	/** The longest a token for model calls lasts, and the default: the service takes none longer than a day. */
	public static final int MAX_HOURS = 24;
	/** How often Tau looks whether the token is due to be replaced: soon after a sleep, too. */
	static final Duration CHECK_EVERY = Duration.ofMinutes(1);
	/** How often an open Settings → Plan reads the plan again ({@link #watch}). */
	static final Duration WATCH_EVERY = Duration.ofSeconds(10);
	/** What the screen shows. */
	public enum Phase {
		/** No plan on this computer. */
		FREE,
		/** A sign-up is open in the browser: the code and fingerprint are shown while Tau waits. */
		WAITING,
		/** A plan is linked; {@link #status()} says how it stands. */
		LINKED
	}

	/** The token for model calls, in the venue's encrypted secrets. */
	public interface TokenStore {
		String read();

		boolean store(String token);

		void delete();
	}

	/** Small display state kept between runs (Tau's prefs). */
	public interface Cache {
		String get(String key);

		void set(String key, String value);
	}

	private final PlanSettings settings;
	private final PlanClient client;
	private final PlanTokens tokens;
	private final TokenStore store;
	private final Cache cache;
	/** Held while the token is replaced or deleted, so none is stored after an unlink. */
	private final Object replacing = new Object();
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

	private volatile Phase phase;
	private volatile PlanStatus status;
	private volatile PlanClient.Started waiting;
	private volatile boolean offline;
	private volatile boolean signInRefused;
	/** When the service last accepted a token that replaced a refused one. */
	private Instant acceptedAt = Instant.EPOCH;
	private volatile String notice;
	private ScheduledExecutorService poller;
	private ScheduledFuture<?> polling;
	private ScheduledFuture<?> renewing;
	private ScheduledFuture<?> watching;

	public PlanState(PlanSettings settings, PlanClient client, TokenStore store, Cache cache) {
		this.settings = settings;
		this.client = client;
		this.tokens = client.tokens();
		this.store = store;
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
		tokens.ahead(Duration.ofSeconds(number(CACHE_CLOCK, 0)));
		phase = linked ? Phase.LINKED : Phase.FREE;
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

	/** Whether the service refused this computer's token, and a new one too: its sign-in is wrong, not its plan. */
	public boolean signInRefused() {
		return signInRefused;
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
		try {
			accept(client.status(), quiet);
		} catch (PlanClient.Failure f) {
			failed(f, quiet);
		}
	}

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
				if (l.plan() != null) linked(l.plan());
				else restore();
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

	/** The one thread the sign-up poll, the token check, and the watch run on. */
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

	/** "I already have a plan": links the plan this identity has. An ended one is no plan to link. */
	public void restore() throws PlanClient.Failure {
		requireEnabled();
		PlanStatus s = client.status();
		if (s.state() == PlanStatus.State.ENDED) {
			throw new PlanClient.Failure(404, PlanRefusal.NOT_FOUND, "The plan for this identity has ended");
		}
		linked(s);
	}

	/** Unlinks this computer: the token is deleted here. The service keeps none, so it is told nothing. */
	public void unlink() {
		requireEnabled();
		forget(null);
	}

	private void forget(String message) {
		synchronized (replacing) {
			store.delete();
			cache.set(CACHE_LINKED, "false");
			cache.set(CACHE_STATUS, "");
			status = null;
			signInRefused = false;
			offline = false;
			notice = message;
			phase = Phase.FREE;
		}
		changed();
	}

	/** Lowers today's limit (25, 50, 75, or 100 % of the default), or raises it back. */
	public void setDailyLimit(int percent) throws PlanClient.Failure {
		manage(() -> client.settings(percent, null));
	}

	public void setBackgroundAllowed(boolean allowed) throws PlanClient.Failure {
		manage(() -> client.settings(null, allowed));
	}

	/** How many hours each token for model calls lasts. */
	public int tokenHours() {
		return (int) Math.clamp(number(CACHE_HOURS, MAX_HOURS), 1, MAX_HOURS);
	}

	/**
	 * Sets how many hours each token for model calls lasts, 1 to {@link
	 * #MAX_HOURS}, and writes one that does. A token written before keeps the
	 * end it was given, wherever a copy of it is.
	 */
	public void setTokenHours(int hours) {
		cache.set(CACHE_HOURS, String.valueOf(Math.clamp(hours, 1, MAX_HOURS)));
		replaceToken();
		changed();
	}

	private Duration lifetime() {
		return Duration.ofHours(tokenHours());
	}

	/** Writes a new token for model calls while a plan is linked, with no network call. True when it was kept. */
	private boolean replaceToken() {
		synchronized (replacing) {
			return enabled() && phase == Phase.LINKED && store.store(tokens.write(PlanTokens.MODEL_USE, lifetime()));
		}
	}

	/**
	 * Replaces the token for model calls when there is none, or less than a
	 * quarter of its lifetime is left. Makes no network call, and does nothing
	 * while the plan is off or nothing is linked. True when a new one was kept.
	 */
	public boolean renewIfDue() {
		synchronized (replacing) {
			if (!enabled() || phase != Phase.LINKED) return false;
			PlanTokens.Span s = tokens.span(store.read(), PlanTokens.MODEL_USE);
			return (s == null || s.ending(tokens.now())) && replaceToken();
		}
	}

	/** Looks at the token now and every minute ({@link #renewIfDue}), until {@link #stopRenewing}. */
	public synchronized void startRenewing() {
		if (renewing != null || !enabled()) return;
		renewing = scheduler().scheduleWithFixedDelay(() -> {
			try {
				renewIfDue();
			} catch (RuntimeException e) {
				// A fault in one look must not end the rest.
			}
		}, 0, CHECK_EVERY.toMillis(), TimeUnit.MILLISECONDS);
	}

	public synchronized void stopRenewing() {
		if (renewing != null) renewing.cancel(false);
		renewing = null;
	}

	/**
	 * Replaces the token after the service refused it on a model call: it
	 * expired while the computer slept, say, or this computer's clock is wrong.
	 * The new one is tried at the service before it is kept, so Tau learns from
	 * a refusal how to write one that is accepted. Calls refused together
	 * replace it once.
	 *
	 * @return null when the message can be sent again, or the service could not
	 *         say; otherwise the code of the refusal that stands
	 */
	public String tokenRefused() {
		synchronized (replacing) {
			if (!enabled() || phase != Phase.LINKED) return PlanRefusal.NOT_LINKED;
			if (tokens.now().isBefore(acceptedAt.plus(CHECK_EVERY))) return null;
			String fresh;
			try {
				fresh = client.acceptedModelToken(lifetime());
			} catch (PlanClient.Failure f) {
				failed(f);
				return f.tokenRefused() ? PlanRefusal.SIGN_IN_REFUSED : notFound(f) ? PlanRefusal.NOT_FOUND : null;
			}
			rememberClock();
			signInRefused = false;
			// Not kept (the store said why in the log): the next refusal tries again.
			if (store.store(fresh)) acceptedAt = tokens.now();
		}
		changed();
		return null;
	}

	/** Keeps the difference between the clocks for the next start. True when it is not the one kept before. */
	private boolean rememberClock() {
		long ahead = tokens.ahead().toSeconds();
		if (Math.abs(ahead - number(CACHE_CLOCK, 0)) < 5) return false;
		cache.set(CACHE_CLOCK, String.valueOf(ahead));
		return true;
	}

	private long number(String key, long otherwise) {
		String v = cache.get(key);
		if (v == null || v.isBlank()) return otherwise;
		try {
			return Long.parseLong(v.trim());
		} catch (NumberFormatException e) {
			return otherwise;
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

	private interface Managed {
		PlanStatus run() throws PlanClient.Failure;
	}

	private void manage(Managed call) throws PlanClient.Failure {
		requireEnabled();
		try {
			accept(call.run());
		} catch (PlanClient.Failure f) {
			failed(f);
			throw f;
		}
	}

	private void linked(PlanStatus plan) {
		stopPolling();
		waiting = null;
		synchronized (replacing) {
			phase = Phase.LINKED;
			if (!replaceToken()) {
				notice = "Tau found your plan, but could not store its sign-in. Use I already have a plan to try again.";
				phase = Phase.FREE;
			} else {
				notice = null;
				cache.set(CACHE_LINKED, "true");
			}
		}
		if (phase == Phase.LINKED) accept(plan);
		else changed();
	}

	private void accept(PlanStatus s) {
		accept(s, false);
	}

	private void accept(PlanStatus s, boolean quiet) {
		boolean same = quiet && !offline && !signInRefused && status != null && status.shown().equals(s.shown());
		status = s;
		offline = false;
		signInRefused = false;
		cache.set(CACHE_STATUS, s.raw());
		// The call has just shown that the clocks differ: the token for model calls was written by the wrong one.
		if (rememberClock()) replaceToken();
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
		if (phase == Phase.LINKED && notFound(f)) {
			forget(NO_PLAN);
			return;
		}
		boolean wasOffline = offline;
		boolean wasRefused = signInRefused;
		if (f.tokenRefused()) signInRefused = true;
		// Out of reach, busy, or a fault: the status shown is the cached one.
		else offline = f.unreachable() || f.status == 429 || f.status >= 500;
		if (!quiet || offline != wasOffline || signInRefused != wasRefused) changed();
	}

	private static boolean notFound(PlanClient.Failure f) {
		return f.status == 404 && PlanRefusal.NOT_FOUND.equals(f.code);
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
