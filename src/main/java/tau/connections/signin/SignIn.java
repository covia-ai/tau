package tau.connections.signin;

import java.awt.Desktop;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.connections.signin.SignInException.Failure;

/**
 * <b>Sign in to this server or platform, then keep its bearer secret fresh.</b>
 * The one seam the MCP servers tab and the Platforms tab call for anything
 * that needs a browser sign-in rather than a pasted token.
 *
 * <p>{@link #start} runs the standard desktop sign-in: it finds where to sign
 * in from the server itself ({@link Discovery}), registers Tau as a client
 * where the provider allows it or uses the client the owner gave, opens the
 * system browser on the provider's page with a PKCE challenge and a random
 * state, and takes the one callback on a loopback address ({@link Loopback}).
 * It trades the code for tokens over Tau's own HTTP, never as a venue job.
 * The refresh token, the client and the addresses are sealed together beside
 * the MCP servers' tokens ({@link Secrets}, {@link Sealed}), out of the
 * owner's secret store; the access token goes into each of
 * the caller's bearer secrets, which is the only thing the caller's record
 * of the server names. No agent is granted either: Tau's own MCP servers
 * operations read the bearer secret as the owner on every call
 * ({@link SignedInServers}).</p>
 *
 * <p>While a connection is signed in, Tau refreshes its token a little before
 * it expires (with jitter), after the computer wakes from sleep, and at once
 * when the caller reports a 401 ({@link #unauthorised}). A rotated refresh
 * token is sealed before the new access token is written. A refresh the
 * provider refuses (the sign-in revoked or expired, the client rejected)
 * moves the connection to {@link State#NEEDS_SIGN_IN} and tells every
 * {@link Listener}; a refresh that couldn't reach the provider is retried.
 * {@link #disconnect} revokes at the provider when it offers revocation, and
 * deletes the bearer secrets and the sealed record.</p>
 *
 * <p>Nothing here logs a token, a code, a client secret, or an address with
 * a query.</p>
 */
public final class SignIn implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(SignIn.class);

	/** How long the browser has to come back. */
	static final Duration BROWSER_TIMEOUT = Duration.ofMinutes(5);
	/** The least lead before expiry a refresh is made with, and the most. */
	static final long MIN_LEAD = 60_000, MAX_LEAD = 300_000;
	/** The most jitter added to the lead, so many connections don't refresh together. */
	static final long JITTER = 30_000;
	/** A 401 reported this soon after a refresh is taken as the same one, not a reason to refresh again. */
	static final long RECENT = 15_000;
	/** How often the wake check looks, and how far the wall clock must outrun the monotonic one to count as a sleep. */
	static final long WAKE_TICK = 30_000, WAKE_GAP = 60_000;
	/** First retry after a refresh that couldn't reach the provider, doubling to the last. */
	static final long RETRY_FIRST = 30_000, RETRY_LAST = 15 * 60_000;

	/** A client the owner gave: its id, and its secret where the provider issues one (Google does, to desktop clients). */
	public record ClientConfig(String id, String secret) {
		public ClientConfig {
			Objects.requireNonNull(id, "id");
		}

		@Override
		public String toString() {
			return "ClientConfig[" + id + (secret == null ? "" : ", secret") + "]";
		}
	}

	/**
	 * What to sign in to.
	 *
	 * @param id a short name for the connection, stable across sign-ins ({@code notion}, {@code google})
	 * @param provider the provider's name as the owner knows it, for the screen ("Notion", "Google")
	 * @param resourceUrl the server's https address, for example its MCP endpoint
	 * @param bearerSecrets the secret names the access token is kept in; the caller's, such as {@code MCP_NOTION}
	 * @param scopes the scopes to ask for; empty to ask for none and take the server's default
	 * @param client the owner's client, or null to register Tau where the provider allows it
	 * @param issuer the authorisation server, when it is known and the server offers no metadata to find it; else null
	 * @param sendResource whether to name the server as the token's audience (RFC 8707), as the MCP spec asks
	 * @param extra further parameters for the provider's sign-in page, such as Google's {@code access_type=offline}
	 */
	public record Request(String id, String provider, String resourceUrl, List<String> bearerSecrets, List<String> scopes,
			ClientConfig client, String issuer, boolean sendResource, Map<String, String> extra) {
		public Request {
			Objects.requireNonNull(id, "id");
			Objects.requireNonNull(provider, "provider");
			Objects.requireNonNull(resourceUrl, "resourceUrl");
			if (!id.matches("[a-z0-9][a-z0-9_-]{0,40}")) throw new IllegalArgumentException("id: lower-case letters and digits");
			if (bearerSecrets == null || bearerSecrets.isEmpty()) throw new IllegalArgumentException("bearerSecrets");
			for (String s : bearerSecrets) {
				if (!s.matches("[A-Za-z0-9_.-]{1,64}") || s.startsWith(Sealed.PREFIX)) throw new IllegalArgumentException("bearer secret name");
			}
			bearerSecrets = List.copyOf(bearerSecrets);
			scopes = (scopes == null) ? List.of() : List.copyOf(scopes);
			extra = (extra == null) ? Map.of() : Map.copyOf(extra);
		}

		/** A generic MCP server: found from its own metadata, Tau registered where allowed, the audience named. */
		public static Request mcp(String id, String provider, String resourceUrl, String bearerSecret) {
			return new Request(id, provider, resourceUrl, List.of(bearerSecret), List.of(), null, null, true, Map.of());
		}
	}

	/** Where a sign-in under way has got to. */
	public enum Phase {
		/** Asking the server where to sign in. */
		FINDING,
		/** The provider's page is open (or its address shown); waiting for the browser to come back. */
		IN_BROWSER,
		/** The browser came back; trading the code for tokens. */
		FINISHING
	}

	/**
	 * A sign-in's progress: its phase, and in the browser phase the address of
	 * the provider's page and whether Tau could open it (when it couldn't,
	 * the screen shows the address to copy).
	 */
	public record Progress(Phase phase, URI page, boolean opened) {
	}

	/** Where a connection stands. */
	public enum State {
		NOT_CONNECTED, CONNECTED, NEEDS_SIGN_IN
	}

	/**
	 * A connection as the screen shows it: never a token. {@code expiresAt} is
	 * the current access token's expiry when the provider said, which Tau
	 * renews on its own; {@code failure} is why it needs a sign-in.
	 */
	public record Status(String id, String provider, State state, Long expiresAt, Failure failure, List<String> bearerSecrets,
			String resourceUrl, long signedInAt) {

		static Status none(String id) {
			return new Status(id, null, State.NOT_CONNECTED, null, null, List.of(), null, 0);
		}

		/** One sentence for the card. */
		public String words() {
			String name = (provider == null) ? "The provider" : provider;
			return switch (state) {
				case NOT_CONNECTED -> "Not signed in.";
				case CONNECTED -> "Signed in. Tau renews access on its own, so there is nothing to do.";
				case NEEDS_SIGN_IN -> SignInException.words(failure == null ? Failure.SIGNED_OUT : failure, name);
			};
		}
	}

	/** Told whenever a connection's state changes, on a background thread. */
	public interface Listener {
		void changed(Status status);
	}

	/** Opens the provider's page; false when it couldn't, so the screen shows the address instead. */
	public interface Browser {
		boolean open(URI page);

		/** The system browser through {@link Desktop}, where there is one. */
		Browser SYSTEM = page -> {
			try {
				if (!java.awt.GraphicsEnvironment.isHeadless() && Desktop.isDesktopSupported()
					&& Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
					Desktop.getDesktop().browse(page);
					return true;
				}
			} catch (Exception e) {
				log.info("Couldn't open the browser for a sign-in; showing the address instead");
			}
			return false;
		};
	}

	/** A sign-in under way: its outcome, and how to stop it. */
	public static final class Attempt {
		private final CompletableFuture<Status> result = new CompletableFuture<>();
		private final CompletableFuture<Void> finished = new CompletableFuture<>();
		private volatile Loopback loopback;
		private volatile boolean cancelled;
		private boolean kept; // guarded by this: the tokens are being kept, too late to cancel

		/** Completes with the connected status, or fails with a {@link SignInException}. */
		public CompletableFuture<Status> result() {
			return result;
		}

		/**
		 * Stops the sign-in: the listener closes and the result fails as
		 * cancelled, and nothing is kept. Once the tokens are being kept it
		 * is too late, and the sign-in completes.
		 */
		public void cancel() {
			synchronized (this) {
				if (kept) return;
				cancelled = true;
			}
			Loopback l = loopback;
			if (l != null) l.fail(Failure.CANCELLED);
			result.completeExceptionally(new SignInException(Failure.CANCELLED));
		}

		/** Takes the sign-in past cancelling, so its tokens can be kept; false when it was cancelled first. */
		private synchronized boolean keep() {
			if (cancelled) return false;
			kept = true;
			return true;
		}

		/** The loopback listener, once open: for tests. */
		Loopback loopback() {
			return loopback;
		}

		/** Completes once the sign-in's own thread has stopped, whatever the outcome: for tests. */
		CompletableFuture<Void> finished() {
			return finished;
		}
	}

	/** Runs a task after a delay; returns how to cancel it. Tests drive their own. */
	interface Scheduler {
		Runnable schedule(Runnable task, long delayMillis);
	}

	private final Secrets secrets;
	private final Browser browser;
	private final OAuthHttp http;
	private final OAuthClient oauth;
	private final LongSupplier wall;
	private final LongSupplier mono;
	private final Scheduler scheduler;
	private final ScheduledExecutorService executor;
	private final List<Listener> listeners = new CopyOnWriteArrayList<>();
	private final Map<String, Runnable> pending = new ConcurrentHashMap<>();
	private final Map<String, Object> locks = new ConcurrentHashMap<>();
	private final Map<String, Long> lastRefresh = new ConcurrentHashMap<>();
	private final Map<String, Integer> retries = new ConcurrentHashMap<>();
	private volatile long lastWall, lastMono;
	private volatile Duration browserTimeout = BROWSER_TIMEOUT;

	/**
	 * The app's: the owner's {@code secrets}, the system browser, strict https
	 * to addresses {@code engine}'s guard passes, a daemon scheduler and a wake check.
	 */
	public SignIn(Secrets secrets, covia.venue.Engine engine) {
		this(secrets, Browser.SYSTEM, OAuthHttp.strict(engine), System::currentTimeMillis, () -> System.nanoTime() / 1_000_000, null);
	}

	SignIn(Secrets secrets, Browser browser, OAuthHttp http, LongSupplier wall, LongSupplier mono, Scheduler scheduler) {
		this.secrets = Objects.requireNonNull(secrets);
		this.browser = Objects.requireNonNull(browser);
		this.http = http;
		this.oauth = new OAuthClient(http, wall);
		this.wall = wall;
		this.mono = mono;
		if (scheduler == null) {
			executor = Executors.newSingleThreadScheduledExecutor(r -> {
				Thread t = new Thread(r, "tau-signin-keeper");
				t.setDaemon(true);
				return t;
			});
			this.scheduler = (task, delay) -> {
				var f = executor.schedule(() -> Thread.ofVirtual().start(task), Math.max(0, delay), TimeUnit.MILLISECONDS);
				return () -> f.cancel(false);
			};
			executor.scheduleWithFixedDelay(this::checkWake, WAKE_TICK, WAKE_TICK, TimeUnit.MILLISECONDS);
		} else {
			executor = null;
			this.scheduler = scheduler;
		}
		lastWall = wall.getAsLong();
		lastMono = mono.getAsLong();
	}

	public void addListener(Listener l) {
		listeners.add(l);
	}

	public void removeListener(Listener l) {
		listeners.remove(l);
	}

	void browserTimeout(Duration d) {
		browserTimeout = d;
	}

	// ------------------------------------------------------------------
	// Signing in
	// ------------------------------------------------------------------

	/**
	 * Starts signing in for {@code req}, reporting each phase to
	 * {@code progress} (on a background thread). The sign-in runs on a
	 * thread of its own; the attempt's result completes when it is done.
	 */
	public Attempt start(Request req, Consumer<Progress> progress) {
		Attempt attempt = new Attempt();
		Thread.ofVirtual().name("tau-signin-" + req.id()).start(() -> {
			try {
				Status s = signIn(req, progress == null ? p -> {
				} : progress, attempt);
				attempt.result.complete(s);
			} catch (SignInException e) {
				attempt.result.completeExceptionally(e);
			} catch (RuntimeException e) {
				log.warn("A sign-in to {} stopped: {}", req.provider(), e.getClass().getSimpleName());
				attempt.result.completeExceptionally(new SignInException(Failure.PROVIDER_ERROR));
			} finally {
				attempt.finished.complete(null);
			}
		});
		return attempt;
	}

	private Status signIn(Request req, Consumer<Progress> progress, Attempt attempt) throws SignInException {
		progress.accept(new Progress(Phase.FINDING, null, false));
		Discovery.AuthServer as = (req.issuer() != null)
			? Discovery.authServer(http, req.issuer(), List.of(), Discovery.trim(OAuthHttp.https(req.resourceUrl()).toString()))
			: Discovery.forResource(http, req.resourceUrl());
		if (attempt.cancelled) throw new SignInException(Failure.CANCELLED);
		if (req.client() == null && !as.registers()) throw new SignInException(Failure.NEEDS_CLIENT);

		Sealed before = read(req.id());
		// A registration the provider has since refused is not used again: sign in again registers afresh.
		boolean reuse = req.client() == null && before != null && before.registered() && as.issuer().equals(before.issuer())
			&& !Failure.CLIENT_REJECTED.name().equals(before.failure());
		Pkce pkce = Pkce.create();
		Loopback loopback;
		try {
			loopback = Loopback.open(pkce.state(), reuse ? before.redirectPort() : 0, browserTimeout);
		} catch (java.io.IOException e) {
			throw new SignInException(Failure.PROVIDER_ERROR, "no loopback port");
		}
		attempt.loopback = loopback;
		try {
			if (attempt.cancelled) throw new SignInException(Failure.CANCELLED);
			String redirect = loopback.redirectUri();
			OAuthClient.Client client;
			boolean registered;
			if (req.client() != null) {
				client = configured(req.client(), as);
				registered = false;
			} else if (reuse && before.redirectPort() == loopback.port()) {
				client = new OAuthClient.Client(before.clientId(), before.clientSecret(), before.authMethod());
				registered = true;
			} else {
				client = oauth.register(as, redirect);
				registered = true;
			}
			List<String> scopes = req.scopes().isEmpty() ? as.defaultScopes() : req.scopes();
			URI page = OAuthClient.authorizeUrl(as, client, redirect, pkce, scopes, req.sendResource(), req.extra());
			boolean opened = browser.open(page);
			progress.accept(new Progress(Phase.IN_BROWSER, page, opened));
			String code = await(loopback);
			progress.accept(new Progress(Phase.FINISHING, null, opened));
			if (attempt.cancelled) throw new SignInException(Failure.CANCELLED);
			String resource = req.sendResource() ? as.resource() : null;
			OAuthClient.TokenSet t = oauth.exchange(as.tokenEndpoint(), client, code, pkce.verifier(), redirect, resource);
			if (!attempt.keep()) {
				// Cancelled while the code was traded: nothing is kept. On a first sign-in what came back is given up
				// at the provider; signing in again, it is only dropped, since at a provider where one revoke ends the
				// whole grant it could take the connection that still works with it (as SignedInServers' clean-up).
				if (before == null && as.revocationEndpoint() != null) {
					if (t.refresh() != null) oauth.revoke(as.revocationEndpoint(), client, t.refresh(), "refresh_token");
					else oauth.revoke(as.revocationEndpoint(), client, t.access(), "access_token");
				}
				throw new SignInException(Failure.CANCELLED);
			}
			Sealed sealed = new Sealed(req.id(), req.provider(), req.resourceUrl(), as.issuer(),
				as.authorizationEndpoint().toString(), as.tokenEndpoint().toString(),
				(as.revocationEndpoint() == null) ? null : as.revocationEndpoint().toString(), client.id(), client.secret(),
				client.authMethod(), loopback.port(), req.sendResource(), resource, scopes, req.bearerSecrets(),
				t.refresh(), t.expiresAt(), Sealed.Status.CONNECTED, null, wall.getAsLong(), registered);
			synchronized (lock(req.id())) {
				// A bearer secret the earlier sign-in kept and this one doesn't is left to nobody.
				if (before != null) for (String b : before.bearerSecrets()) if (!req.bearerSecrets().contains(b)) secrets.delete(b);
				store(sealed, t.access());
				lastRefresh.put(req.id(), mono.getAsLong());
				retries.remove(req.id());
			}
			schedule(sealed);
			log.info("Signed in to {} ({})", req.provider(), req.id());
			Status s = status(sealed);
			tell(s);
			return s;
		} finally {
			loopback.close();
		}
	}

	private static String await(Loopback loopback) throws SignInException {
		try {
			return loopback.code().get();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SignInException(Failure.CANCELLED);
		} catch (java.util.concurrent.ExecutionException e) {
			if (e.getCause() instanceof SignInException s) throw s;
			throw new SignInException(Failure.PROVIDER_ERROR);
		}
	}

	/** The owner's client, proving itself the way the server prefers. */
	static OAuthClient.Client configured(ClientConfig c, Discovery.AuthServer as) {
		if (c.secret() == null || c.secret().isBlank()) return new OAuthClient.Client(c.id(), null, "none");
		String method = as.authMethods().contains("client_secret_post") ? "client_secret_post" : "client_secret_basic";
		return new OAuthClient.Client(c.id(), c.secret(), method);
	}

	/** Seals {@code s} first, then writes {@code access} into each bearer secret. */
	private void store(Sealed s, String access) throws SignInException {
		if (!secrets.put(Sealed.secretName(s.id()), s.toJson())) throw new SignInException(Failure.PROVIDER_ERROR, "store");
		for (String b : s.bearerSecrets()) {
			if (!secrets.put(b, access)) throw new SignInException(Failure.PROVIDER_ERROR, "store");
		}
	}

	// ------------------------------------------------------------------
	// Keeping it fresh
	// ------------------------------------------------------------------

	/** Schedules every signed-in connection's next refresh: at launch, once the owner's store is open. */
	public void resume() {
		for (Status s : all()) {
			Sealed sealed = read(s.id());
			if (sealed != null && sealed.status() == Sealed.Status.CONNECTED) schedule(sealed);
		}
	}

	/**
	 * The caller saw a 401 from {@code id}'s server: refresh now, unless a
	 * refresh has just been made (the 401 was for the token it replaced).
	 */
	public CompletableFuture<Status> unauthorised(String id) {
		Long last = lastRefresh.get(id);
		if (last != null && mono.getAsLong() - last < RECENT) return CompletableFuture.completedFuture(status(id));
		return refreshAsync(id);
	}

	/** Refreshes {@code id}'s token now, off the caller's thread. */
	public CompletableFuture<Status> refreshAsync(String id) {
		CompletableFuture<Status> f = new CompletableFuture<>();
		Thread.ofVirtual().start(() -> f.complete(refresh(id)));
		return f;
	}

	/** Checks for a sleep: the wall clock having moved much further than the monotonic one since the last look. */
	void checkWake() {
		long w = wall.getAsLong(), m = mono.getAsLong();
		long slept = (w - lastWall) - (m - lastMono);
		lastWall = w;
		lastMono = m;
		if (slept > WAKE_GAP) wake();
	}

	/** After a sleep: refresh every connection whose token is due or past due, and reschedule the rest. */
	public void wake() {
		long now = wall.getAsLong();
		for (Status s : all()) {
			Sealed sealed = read(s.id());
			if (sealed == null || sealed.status() != Sealed.Status.CONNECTED) continue;
			if (sealed.expiresAt() != null && sealed.expiresAt() - lead(sealed) <= now) refreshAsync(sealed.id());
			else schedule(sealed);
		}
	}

	/**
	 * Refreshes {@code id}'s token, one refresh at a time per connection.
	 * Blocks for the round trip. Returns where it stands afterwards.
	 */
	Status refresh(String id) {
		Sealed after;
		synchronized (lock(id)) {
			Sealed s = read(id);
			if (s == null) return Status.none(id);
			if (s.status() != Sealed.Status.CONNECTED) return status(s);
			if (s.refreshToken() == null) {
				after = s.needingSignIn(Failure.SIGNED_OUT.name());
				secrets.put(Sealed.secretName(id), after.toJson());
			} else {
				try {
					OAuthClient.TokenSet t = oauth.refresh(OAuthHttp.https(s.tokenEndpoint()),
						new OAuthClient.Client(s.clientId(), s.clientSecret(), s.authMethod()), s.refreshToken(), s.resource());
					after = s.withTokens(t.refresh(), t.expiresAt());
					store(after, t.access());
					lastRefresh.put(id, mono.getAsLong());
					retries.remove(id);
				} catch (SignInException e) {
					if (!e.needsSignIn()) {
						int n = retries.merge(id, 1, Integer::sum);
						long delay = Math.min(RETRY_LAST, RETRY_FIRST << Math.min(n - 1, 10));
						log.info("Couldn't refresh {} ({}); trying again in {} s", s.provider(), e.failure(), delay / 1000);
						cancelPending(id);
						pending.put(id, scheduler.schedule(() -> refresh(id), delay));
						return status(s);
					}
					after = s.needingSignIn(e.failure().name());
					secrets.put(Sealed.secretName(id), after.toJson());
					log.info("{} needs signing in again ({})", s.provider(), e.failure());
				}
			}
		}
		if (after.status() == Sealed.Status.CONNECTED) schedule(after);
		else cancelPending(id);
		Status st = status(after);
		tell(st);
		return st;
	}

	/** The lead before expiry {@code s} refreshes with: a tenth of the time it has left, kept between one and five minutes. */
	long lead(Sealed s) {
		if (s.expiresAt() == null) return MIN_LEAD;
		return Math.max(MIN_LEAD, Math.min(MAX_LEAD, (s.expiresAt() - wall.getAsLong()) / 10));
	}

	/** Schedules {@code s}'s next refresh, replacing any already scheduled; none when its expiry is unknown. */
	void schedule(Sealed s) {
		cancelPending(s.id());
		if (s.expiresAt() == null) return;
		long jitter = ThreadLocalRandom.current().nextLong(JITTER + 1);
		long delay = s.expiresAt() - lead(s) - jitter - wall.getAsLong();
		pending.put(s.id(), scheduler.schedule(() -> refresh(s.id()), Math.max(0, delay)));
	}

	private void cancelPending(String id) {
		Runnable cancel = pending.remove(id);
		if (cancel != null) cancel.run();
	}

	// ------------------------------------------------------------------
	// Reading and removing
	// ------------------------------------------------------------------

	/** Where {@code id} stands. */
	public Status status(String id) {
		Sealed s = read(id);
		return (s == null) ? Status.none(id) : status(s);
	}

	/**
	 * The owner's own client for {@code id} (Google's, say), to sign in again
	 * with; null when Tau registered itself or there is no sign-in. Never on
	 * screen: the secret goes straight back into a sign-in.
	 */
	public ClientConfig ownClient(String id) {
		Sealed s = read(id);
		return (s == null || s.registered()) ? null : new ClientConfig(s.clientId(), s.clientSecret());
	}

	/** The scopes {@code id} was signed in with; empty when there is no sign-in. */
	public List<String> scopes(String id) {
		Sealed s = read(id);
		return (s == null || s.scopes() == null) ? List.of() : List.copyOf(s.scopes());
	}

	/** The connection whose access token is kept in {@code bearerSecret}, or null. */
	public String connectionFor(String bearerSecret) {
		for (Status s : all()) if (s.bearerSecrets().contains(bearerSecret)) return s.id();
		return null;
	}

	/** Every signed-in connection, in the order the store lists them. */
	public List<Status> all() {
		List<Status> out = new ArrayList<>();
		for (String n : secrets.names()) {
			if (!n.startsWith(Sealed.PREFIX)) continue;
			Sealed s = Sealed.fromJson(secrets.get(n));
			if (s != null && Sealed.secretName(s.id()).equals(n)) out.add(status(s));
		}
		return out;
	}

	/**
	 * Signs {@code id} out: revokes its refresh token (else its access token)
	 * at the provider when it offers revocation, then deletes its bearer
	 * secrets and its sealed record. True when there was something to remove.
	 */
	public boolean disconnect(String id) {
		Sealed s;
		synchronized (lock(id)) {
			s = read(id);
			if (s == null) return false;
			cancelPending(id);
			OAuthClient.Client client = new OAuthClient.Client(s.clientId(), s.clientSecret(), s.authMethod());
			URI revoke = null;
			try {
				revoke = (s.revocationEndpoint() == null) ? null : OAuthHttp.https(s.revocationEndpoint());
			} catch (SignInException e) {
				revoke = null;
			}
			if (revoke != null) {
				boolean done = (s.refreshToken() != null) && oauth.revoke(revoke, client, s.refreshToken(), "refresh_token");
				if (!done && !s.bearerSecrets().isEmpty()) {
					oauth.revoke(revoke, client, secrets.get(s.bearerSecrets().get(0)), "access_token");
				}
			}
			for (String b : s.bearerSecrets()) secrets.delete(b);
			secrets.delete(Sealed.secretName(id));
			lastRefresh.remove(id);
			retries.remove(id);
		}
		log.info("Signed out of {} ({})", s.provider(), id);
		tell(Status.none(id));
		return true;
	}

	Sealed read(String id) {
		return Sealed.fromJson(secrets.get(Sealed.secretName(id)));
	}

	private Status status(Sealed s) {
		State st = (s.status() == Sealed.Status.CONNECTED) ? State.CONNECTED : State.NEEDS_SIGN_IN;
		Failure f = null;
		if (s.failure() != null) {
			try {
				f = Failure.valueOf(s.failure());
			} catch (IllegalArgumentException e) {
				f = Failure.SIGNED_OUT;
			}
		}
		return new Status(s.id(), s.provider(), st, s.expiresAt(), f, s.bearerSecrets(), s.resourceUrl(), s.signedInAt());
	}

	private Object lock(String id) {
		return locks.computeIfAbsent(id, k -> new Object());
	}

	private void tell(Status s) {
		for (Listener l : listeners) {
			try {
				l.changed(s);
			} catch (RuntimeException e) {
				log.warn("A sign-in listener failed: {}", e.getClass().getSimpleName());
			}
		}
	}

	@Override
	public void close() {
		for (String id : List.copyOf(pending.keySet())) cancelPending(id);
		if (executor != null) executor.shutdownNow();
	}
}
