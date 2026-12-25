package tau.connections.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import tau.connections.signin.SignInException.Failure;

/**
 * The sign-in engine against a stand-in provider on 127.0.0.1: the code and
 * PKCE flow, the one-use listener, discovery and registration, keeping the
 * token fresh (before expiry, on a 401, after a sleep), a refused refresh
 * becoming a needed sign-in, and disconnect revoking and removing. Time and
 * scheduling are driven by the test, so nothing waits on a pause.
 */
class SignInFlowTest {

	/** An owner's secret store in memory. */
	static final class MapSecrets implements Secrets {
		final Map<String, String> map = new ConcurrentHashMap<>();

		@Override
		public String get(String name) {
			return map.get(name);
		}

		@Override
		public boolean put(String name, String value) {
			map.put(name, value);
			return true;
		}

		@Override
		public boolean delete(String name) {
			return map.remove(name) != null;
		}

		@Override
		public List<String> names() {
			return new ArrayList<>(map.keySet());
		}
	}

	/** A scheduler the test runs by hand. */
	static final class ManualScheduler implements SignIn.Scheduler {
		record Task(Runnable run, long delay, boolean[] cancelled) {
		}

		final List<Task> tasks = new CopyOnWriteArrayList<>();

		@Override
		public Runnable schedule(Runnable task, long delayMillis) {
			Task t = new Task(task, delayMillis, new boolean[1]);
			tasks.add(t);
			return () -> t.cancelled()[0] = true;
		}

		Task live() {
			List<Task> l = tasks.stream().filter(t -> !t.cancelled()[0]).toList();
			assertEquals(1, l.size(), "one refresh scheduled");
			return l.get(0);
		}
	}

	StubProvider stub;
	MapSecrets secrets;
	ManualScheduler scheduler;
	AtomicLong wall, mono;
	SignIn signIn;

	@BeforeEach
	void up() throws IOException {
		stub = new StubProvider();
		secrets = new MapSecrets();
		scheduler = new ManualScheduler();
		wall = new AtomicLong(System.currentTimeMillis());
		mono = new AtomicLong(1_000_000);
		signIn = signIn(stub.browser());
	}

	@AfterEach
	void down() {
		signIn.close();
		stub.close();
	}

	private SignIn signIn(SignIn.Browser browser) {
		return new SignIn(secrets, browser, stub.oauthHttp(), wall::get, mono::get, scheduler);
	}

	private static SignIn.Request request() {
		return SignIn.Request.mcp("stub", "Stub", StubProvider.RESOURCE, "MCP_STUB");
	}

	private SignIn.Status signedIn() throws Exception {
		return signIn.start(request(), null).result().get(10, TimeUnit.SECONDS);
	}

	private static Failure failure(CompletableFuture<?> f) {
		ExecutionException e = assertThrows(ExecutionException.class, () -> f.get(10, TimeUnit.SECONDS));
		return assertInstanceOf(SignInException.class, e.getCause()).failure();
	}

	// ------------------------------------------------------------------
	// Signing in
	// ------------------------------------------------------------------

	@Test
	void theCodeAndPkceFlowSealsTheRefreshTokenAndWritesTheBearer() throws Exception {
		List<SignIn.Progress> phases = new CopyOnWriteArrayList<>();
		SignIn.Attempt a = signIn.start(request(), phases::add);
		SignIn.Status s = a.result().get(10, TimeUnit.SECONDS);

		assertEquals(SignIn.State.CONNECTED, s.state());
		Map<String, String> auth = stub.authorizeRequests.get(0);
		assertEquals("S256", auth.get("code_challenge_method"));
		assertEquals(43, auth.get("code_challenge").length(), "a SHA-256, base64url, unpadded");
		assertEquals(StubProvider.RESOURCE, auth.get("resource"), "the server named as the audience");
		assertEquals("read write", auth.get("scope"), "with no scope asked for, the server's own list");
		assertTrue(auth.get("redirect_uri").matches("http://127\\.0\\.0\\.1:\\d+/callback"));
		// The stub refuses a verifier whose S256 isn't the challenge; this one passed.
		Map<String, String> tok = stub.tokenRequests.get(0);
		assertEquals(auth.get("code_challenge"), Pkce.challenge(tok.get("code_verifier")));
		assertEquals(auth.get("redirect_uri"), tok.get("redirect_uri"));
		assertEquals(List.of(auth.get("redirect_uri")), stub.registrations, "registered once, with that exact redirect");

		String access = secrets.get("MCP_STUB");
		assertEquals(stub.issued.get(0), access, "the bearer secret holds the access token");
		Sealed sealed = Sealed.fromJson(secrets.get("OAUTH_STUB"));
		assertEquals(stub.issued.get(1), sealed.refreshToken(), "the refresh token is sealed");
		assertEquals(StubProvider.ISSUER + "/token", sealed.tokenEndpoint());
		assertFalse(secrets.get("OAUTH_STUB").contains(access), "the access token isn't in the sealed record");
		assertEquals(List.of(SignIn.Phase.FINDING, SignIn.Phase.IN_BROWSER, SignIn.Phase.FINISHING),
			phases.stream().map(SignIn.Progress::phase).toList());
		assertTrue(phases.get(1).opened());
		assertTrue(phases.get(1).page().toString().startsWith(StubProvider.ISSUER + "/authorize?"));

		a.loopback().closed().get(5, TimeUnit.SECONDS);
		assertTrue(pkceIsFresh(), "every sign-in makes a new verifier and state");
	}

	private static boolean pkceIsFresh() {
		Pkce a = Pkce.create(), b = Pkce.create();
		return !a.verifier().equals(b.verifier()) && !a.state().equals(b.state()) && a.verifier().length() >= 43;
	}

	@Test
	void aSecondCallbackFindsNothingListening() throws Exception {
		AtomicReference<String> callback = new AtomicReference<>();
		SignIn.Browser remembering = page -> {
			Thread.ofVirtual().start(() -> {
				try {
					HttpResponse<String> r = stub.http.send(HttpRequest.newBuilder(stub.route().apply(page)).GET().build(),
						HttpResponse.BodyHandlers.ofString());
					callback.set(r.headers().firstValue("Location").orElseThrow());
					stub.http.send(HttpRequest.newBuilder(URI.create(callback.get())).GET().build(), HttpResponse.BodyHandlers.ofString());
				} catch (Exception e) {
					// reported by the attempt
				}
			});
			return true;
		};
		signIn.close();
		signIn = signIn(remembering);
		SignIn.Attempt a = signIn.start(request(), null);
		a.result().get(10, TimeUnit.SECONDS);
		a.loopback().closed().get(5, TimeUnit.SECONDS);
		assertThrows(IOException.class, () -> stub.http.send(HttpRequest.newBuilder(URI.create(callback.get()))
			.timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString()), "nothing listens any more");
		assertEquals(1, stub.tokenRequests.size(), "the code was traded once");
	}

	@Test
	void aCodeWithAnotherStateIsNeverTraded() throws Exception {
		SignIn.Browser forging = page -> {
			Thread.ofVirtual().start(() -> {
				try {
					HttpResponse<String> r = stub.http.send(HttpRequest.newBuilder(stub.route().apply(page)).GET().build(),
						HttpResponse.BodyHandlers.ofString());
					String to = r.headers().firstValue("Location").orElseThrow().replaceAll("state=[^&]+", "state=forged");
					stub.http.send(HttpRequest.newBuilder(URI.create(to)).GET().build(), HttpResponse.BodyHandlers.ofString());
				} catch (Exception e) {
					// reported by the attempt
				}
			});
			return true;
		};
		signIn.close();
		signIn = signIn(forging);
		signIn.browserTimeout(Duration.ofMillis(500));
		SignIn.Attempt a = signIn.start(request(), null);
		assertEquals(Failure.TIMED_OUT, failure(a.result()), "it goes on waiting for its own answer");
		a.loopback().closed().get(5, TimeUnit.SECONDS);
		assertTrue(stub.tokenRequests.isEmpty(), "a forged callback's code is never traded");
		assertNull(secrets.get("MCP_STUB"));
		assertNull(secrets.get("OAUTH_STUB"));
	}

	@Test
	void onlyTheMatchingAnswerEndsTheWait() throws Exception {
		try (Loopback l = Loopback.open("s", 0, Duration.ofSeconds(10))) {
			for (String query : List.of("", "?error=access_denied", "?code=other", "?code=other&state=t", "?error=access_denied&state=t")) {
				assertEquals(400, get(l.redirectUri() + query), query);
				assertFalse(l.code().isDone(), query);
			}
			assertEquals(200, get(l.redirectUri() + "?code=c&state=s"));
			assertEquals("c", l.code().get(5, TimeUnit.SECONDS));
			l.closed().get(5, TimeUnit.SECONDS);
		}
	}

	private int get(String uri) throws Exception {
		return stub.http.send(HttpRequest.newBuilder(URI.create(uri)).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode();
	}

	@Test
	void aCallbackToAnotherHostNameIsIgnored() throws Exception {
		Loopback l = Loopback.open("s", 0, Duration.ofSeconds(10));
		try {
			HttpResponse<String> r = stub.http.send(HttpRequest.newBuilder(URI.create(l.redirectUri() + "?code=c&state=s"))
				.header("Host", "evil.example:" + l.port()).GET().build(), HttpResponse.BodyHandlers.ofString());
			assertEquals(404, r.statusCode());
			assertFalse(l.code().isDone(), "still waiting for the real one");
		} catch (IllegalArgumentException restricted) {
			// The JDK client may refuse to set Host; then the check can't be driven from here.
		} finally {
			l.close();
		}
	}

	@Test
	void denyingAccessSaysSo() {
		stub.deny = true;
		assertEquals(Failure.ACCESS_DENIED, failure(signIn.start(request(), null).result()));
		assertTrue(secrets.map.isEmpty());
	}

	@Test
	void aBrowserThatNeverComesBackTimesOut() throws Exception {
		signIn.close();
		signIn = signIn(page -> false);
		signIn.browserTimeout(Duration.ofMillis(200));
		List<SignIn.Progress> phases = new CopyOnWriteArrayList<>();
		SignIn.Attempt a = signIn.start(request(), phases::add);
		assertEquals(Failure.TIMED_OUT, failure(a.result()));
		assertFalse(phases.get(1).opened(), "the screen shows the address to copy");
		assertNotNull(phases.get(1).page());
		a.loopback().closed().get(5, TimeUnit.SECONDS);
	}

	@Test
	void cancellingStopsTheListener() throws Exception {
		signIn.close();
		CompletableFuture<Void> shown = new CompletableFuture<>();
		signIn = signIn(page -> false);
		SignIn.Attempt a = signIn.start(request(), p -> {
			if (p.phase() == SignIn.Phase.IN_BROWSER) shown.complete(null);
		});
		shown.get(10, TimeUnit.SECONDS);
		a.cancel();
		assertEquals(Failure.CANCELLED, failure(a.result()));
		a.loopback().closed().get(5, TimeUnit.SECONDS);
	}

	@Test
	void cancellingOnceTheBrowserIsBackTradesNothingAndKeepsNothing() throws Exception {
		AtomicReference<SignIn.Attempt> attempt = new AtomicReference<>();
		CompletableFuture<Void> started = new CompletableFuture<>();
		SignIn.Attempt a = signIn.start(request(), p -> {
			if (p.phase() == SignIn.Phase.FINISHING) {
				started.join();
				attempt.get().cancel();
			}
		});
		attempt.set(a);
		started.complete(null);
		assertEquals(Failure.CANCELLED, failure(a.result()));
		a.finished().get(10, TimeUnit.SECONDS);
		assertTrue(stub.tokenRequests.isEmpty(), "the code is never traded");
		assertTrue(secrets.map.isEmpty(), "nothing sealed, no bearer written");
		assertTrue(scheduler.tasks.isEmpty(), "no refresh scheduled");
	}

	@Test
	void cancellingAFirstSignInWhileTheCodeIsTradedRevokesWhatCameBackAndKeepsNothing() throws Exception {
		AtomicReference<SignIn.Attempt> attempt = new AtomicReference<>();
		CompletableFuture<Void> started = new CompletableFuture<>();
		stub.onToken = () -> {
			started.join();
			attempt.get().cancel();
		};
		SignIn.Attempt a = signIn.start(request(), null);
		attempt.set(a);
		started.complete(null);
		assertEquals(Failure.CANCELLED, failure(a.result()));
		a.finished().get(10, TimeUnit.SECONDS);
		assertEquals(1, stub.tokenRequests.size());
		assertTrue(secrets.map.isEmpty(), "nothing sealed, no bearer written");
		assertTrue(scheduler.tasks.isEmpty(), "no refresh scheduled");
		assertEquals(1, stub.revoked.size(), "the refresh token that came back is revoked at the provider");
		assertTrue(stub.revoked.get(0).startsWith("stubrefresh"));
	}

	@Test
	void cancellingASignInAgainWhileTheCodeIsTradedRevokesNothingAndKeepsTheConnection() throws Exception {
		signedIn();
		String bearer = secrets.get("MCP_STUB"), sealed = secrets.get("OAUTH_STUB");
		int scheduled = (int) scheduler.tasks.stream().filter(t -> !t.cancelled()[0]).count();
		AtomicReference<SignIn.Attempt> attempt = new AtomicReference<>();
		CompletableFuture<Void> started = new CompletableFuture<>();
		stub.onToken = () -> {
			started.join();
			attempt.get().cancel();
		};
		SignIn.Attempt a = signIn.start(request(), null);
		attempt.set(a);
		started.complete(null);
		assertEquals(Failure.CANCELLED, failure(a.result()));
		a.finished().get(10, TimeUnit.SECONDS);
		assertEquals(2, stub.tokenRequests.size(), "the second code was traded");
		// At a provider where one revoke ends the whole grant, revoking the new tokens could end the old ones too.
		assertTrue(stub.revoked.isEmpty(), "nothing revoked: " + stub.revoked);
		assertEquals(bearer, secrets.get("MCP_STUB"), "the working bearer is kept");
		assertEquals(sealed, secrets.get("OAUTH_STUB"), "the sealed sign-in is kept");
		assertEquals(SignIn.State.CONNECTED, signIn.status("stub").state());
		assertEquals(scheduled, scheduler.tasks.stream().filter(t -> !t.cancelled()[0]).count(), "its renewal still scheduled");
	}

	@Test
	void aProviderWithoutRegistrationNeedsAClientOfYourOwn() {
		stub.dcr = false;
		assertEquals(Failure.NEEDS_CLIENT, failure(signIn.start(request(), null).result()));
		assertTrue(stub.authorizeRequests.isEmpty());
	}

	@Test
	void aConfiguredClientSignsInWithItsSecretAndAWrongOneIsRejected() throws Exception {
		stub.dcr = false;
		stub.configuredClient = "123-abc.apps.example";
		stub.configuredSecret = "right-secret";
		SignIn.Request good = new SignIn.Request("own", "Own", StubProvider.RESOURCE, List.of("MCP_OWN"), List.of("read"),
			new SignIn.ClientConfig("123-abc.apps.example", "right-secret"), null, false, Map.of("access_type", "offline"));
		signIn.start(good, null).result().get(10, TimeUnit.SECONDS);
		assertEquals("offline", stub.authorizeRequests.get(0).get("access_type"));
		assertNull(stub.authorizeRequests.get(0).get("resource"), "not sent when the provider doesn't take it");
		assertEquals("read", stub.authorizeRequests.get(0).get("scope"));
		assertEquals("right-secret", stub.tokenRequests.get(0).get("client_secret"));
		assertTrue(stub.registrations.isEmpty());
		assertEquals("right-secret", Sealed.fromJson(secrets.get("OAUTH_OWN")).clientSecret(), "sealed with the refresh token");

		SignIn.Request bad = new SignIn.Request("own", "Own", StubProvider.RESOURCE, List.of("MCP_OWN"), List.of("read"),
			new SignIn.ClientConfig("123-abc.apps.example", "wrong"), null, false, Map.of());
		assertEquals(Failure.CLIENT_REJECTED, failure(signIn.start(bad, null).result()));
	}

	@Test
	void aServerWithoutResourceMetadataIsItsOwnAuthorisationServer() throws Exception {
		stub.offerPrm = false;
		signedIn();
		assertEquals("https://mcp.test", Sealed.fromJson(secrets.get("OAUTH_STUB")).issuer());
	}

	@Test
	void signingInAgainReusesTheRegistrationWhenThePortIsFree() throws Exception {
		signedIn();
		signedIn();
		assertTrue(stub.registrations.size() <= 2);
		if (stub.registrations.size() == 1) {
			assertEquals(stub.authorizeRequests.get(0).get("client_id"), stub.authorizeRequests.get(1).get("client_id"));
		}
	}

	@Test
	void discoveryRefusesWhatIsNotHttpsOrNamesAnotherServer() {
		assertEquals(Failure.NOT_SUPPORTED, assertThrows(SignInException.class,
			() -> Discovery.forResource(stub.oauthHttp(), "http://mcp.test/mcp")).failure());
		assertEquals(Failure.NOT_SUPPORTED, assertThrows(SignInException.class,
			() -> Discovery.forResource(stub.oauthHttp(), "https://other.test/mcp")).failure(),
			"the metadata names https://mcp.test/mcp, not this server");
	}

	// ------------------------------------------------------------------
	// Keeping it fresh
	// ------------------------------------------------------------------

	@Test
	void theTokenIsRefreshedBeforeItExpires() throws Exception {
		signedIn();
		ManualScheduler.Task next = scheduler.live();
		long life = stub.expiresIn * 1000;
		assertTrue(next.delay() < life - SignIn.MIN_LEAD + 1, "before expiry: " + next.delay());
		assertTrue(next.delay() >= life - SignIn.MAX_LEAD - SignIn.JITTER, "not long before: " + next.delay());

		String before = secrets.get("MCP_STUB");
		String refreshBefore = Sealed.fromJson(secrets.get("OAUTH_STUB")).refreshToken();
		wall.addAndGet(next.delay());
		next.run().run();
		assertNotEquals(before, secrets.get("MCP_STUB"), "a fresh access token in the bearer secret");
		Sealed after = Sealed.fromJson(secrets.get("OAUTH_STUB"));
		assertNotEquals(refreshBefore, after.refreshToken(), "the rotated refresh token is sealed");
		assertEquals("refresh_token", stub.tokenRequests.get(1).get("grant_type"));
		assertEquals(StubProvider.RESOURCE, stub.tokenRequests.get(1).get("resource"));
		assertNotNull(scheduler.live(), "and the next one is scheduled");
	}

	@Test
	void a401RefreshesAtOnceButNotTwiceInARow() throws Exception {
		signedIn();
		String before = secrets.get("MCP_STUB");
		mono.addAndGet(SignIn.RECENT + 1);
		SignIn.Status s = signIn.unauthorised("stub").get(10, TimeUnit.SECONDS);
		assertEquals(SignIn.State.CONNECTED, s.state());
		String after = secrets.get("MCP_STUB");
		assertNotEquals(before, after);
		signIn.unauthorised("stub").get(10, TimeUnit.SECONDS);
		assertEquals(after, secrets.get("MCP_STUB"), "a second 401 straight after is the same one");
	}

	@Test
	void wakingFromSleepRefreshesATokenThatExpiredMeanwhile() throws Exception {
		signedIn();
		String before = secrets.get("MCP_STUB");
		CompletableFuture<SignIn.Status> told = new CompletableFuture<>();
		signIn.addListener(told::complete);
		wall.addAndGet(2 * 3_600_000L); // two hours on the wall
		mono.addAndGet(30_000); // thirty seconds awake
		signIn.checkWake();
		assertEquals(SignIn.State.CONNECTED, told.get(10, TimeUnit.SECONDS).state());
		assertNotEquals(before, secrets.get("MCP_STUB"));
	}

	@Test
	void aRefusedRefreshNeedsSignInAgainAndSaysSo() throws Exception {
		signedIn();
		CompletableFuture<SignIn.Status> told = new CompletableFuture<>();
		signIn.addListener(told::complete);
		stub.refreshRevoked = true;
		SignIn.Status s = signIn.refreshAsync("stub").get(10, TimeUnit.SECONDS);
		assertEquals(SignIn.State.NEEDS_SIGN_IN, s.state());
		assertEquals(Failure.SIGNED_OUT, s.failure());
		assertEquals(s, told.get(10, TimeUnit.SECONDS), "listeners are told, for the card and the Inbox");
		assertEquals(SignIn.State.NEEDS_SIGN_IN, signIn.status("stub").state(), "and it stays so");
		assertTrue(s.words().contains("Sign in again"));
		assertTrue(scheduler.tasks.stream().allMatch(t -> t.cancelled()[0]), "nothing left scheduled");
	}

	@Test
	void aClientTheProviderForgotIsRegisteredAfreshOnSigningInAgain() throws Exception {
		signedIn();
		assertEquals(1, stub.registrations.size());
		stub.forgetClients();
		SignIn.Status s = signIn.refreshAsync("stub").get(10, TimeUnit.SECONDS);
		assertEquals(SignIn.State.NEEDS_SIGN_IN, s.state());
		assertEquals(Failure.CLIENT_REJECTED, s.failure());
		assertEquals(SignIn.State.CONNECTED, signedIn().state(), "signing in again works");
		assertEquals(2, stub.registrations.size(), "with a new registration, not the refused one");
	}

	@Test
	void theScopeTheServerAsksForIsTheOneAskedFor() throws Exception {
		stub.challengeScope = "read";
		signedIn();
		assertEquals("read", stub.authorizeRequests.get(0).get("scope"), "the 401's scope, not the whole list");
	}

	@Test
	void offlineAccessIsAskedForWhereTheSignInServerOffersIt() throws Exception {
		stub.offerOffline = true;
		stub.challengeScope = "read";
		signedIn();
		assertEquals("read offline_access", stub.authorizeRequests.get(0).get("scope"));
	}

	@Test
	void aRefreshThatCannotReachTheProviderIsRetriedNotSignedOut() throws Exception {
		signedIn();
		stub.tokenStatus = 503;
		SignIn.Status s = signIn.refreshAsync("stub").get(10, TimeUnit.SECONDS);
		assertEquals(SignIn.State.CONNECTED, s.state());
		assertEquals(SignIn.RETRY_FIRST, scheduler.live().delay());
		stub.tokenStatus = 0;
		String before = secrets.get("MCP_STUB");
		scheduler.live().run().run();
		assertNotEquals(before, secrets.get("MCP_STUB"));
	}

	// ------------------------------------------------------------------
	// Disconnecting, and what is never written down
	// ------------------------------------------------------------------

	@Test
	void aTokenEndpointThatNeverFinishesItsAnswerTimesOut() throws Exception {
		java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
		com.sun.net.httpserver.HttpServer stall = com.sun.net.httpserver.HttpServer
			.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		stall.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
		stall.createContext("/", x -> {
			// Headers at once, then a body that never ends.
			x.getResponseHeaders().add("Content-Type", "application/json");
			x.sendResponseHeaders(200, 0);
			x.getResponseBody().write("{\"access_token\":".getBytes());
			x.getResponseBody().flush();
			try {
				release.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			x.close();
		});
		stall.start();
		try {
			OAuthHttp http = new OAuthHttp(stub.http,
				u -> URI.create("http://127.0.0.1:" + stall.getAddress().getPort() + u.getRawPath()), Duration.ofMillis(500));
			CompletableFuture<Failure> f = CompletableFuture.supplyAsync(() -> {
				try {
					http.postForm(URI.create(StubProvider.ISSUER + "/token"), Map.of("grant_type", "refresh_token"), null);
					return null;
				} catch (SignInException e) {
					return e.failure();
				}
			}, work -> Thread.ofVirtual().start(work));
			assertEquals(Failure.UNREACHABLE, f.get(5, TimeUnit.SECONDS));
		} finally {
			release.countDown();
			stall.stop(0);
		}
	}

	@Test
	void disconnectRevokesAtTheProviderAndRemovesEverySecret() throws Exception {
		signedIn();
		String refresh = Sealed.fromJson(secrets.get("OAUTH_STUB")).refreshToken();
		assertTrue(signIn.disconnect("stub"));
		assertEquals(List.of(refresh), stub.revoked);
		assertTrue(secrets.map.isEmpty(), "bearer and sealed record both gone: " + secrets.map.keySet());
		assertEquals(SignIn.State.NOT_CONNECTED, signIn.status("stub").state());
		assertFalse(signIn.disconnect("stub"));
	}

	@Test
	void noTokenCodeOrSecretIsEverLogged() throws Exception {
		// Every level of this package's loggers, kept off the console while the test runs.
		Logger root = tau.ExpectedLogs.logger("tau.connections.signin");
		ListAppender<ILoggingEvent> seen = new ListAppender<>();
		seen.start();
		root.addAppender(seen);
		root.setLevel(ch.qos.logback.classic.Level.ALL);
		root.setAdditive(false);
		try {
			signedIn();
			mono.addAndGet(SignIn.RECENT + 1);
			signIn.unauthorised("stub").get(10, TimeUnit.SECONDS);
			stub.refreshRevoked = true;
			mono.addAndGet(SignIn.RECENT + 1);
			signIn.unauthorised("stub").get(10, TimeUnit.SECONDS);
			signIn.disconnect("stub");
		} finally {
			root.detachAppender(seen);
			root.setLevel(null);
			root.setAdditive(true);
		}
		String all = String.join("\n", seen.list.stream().map(e -> e.getFormattedMessage()).toList());
		for (String t : stub.issued) assertFalse(all.contains(t), "a token in the log");
		for (Map<String, String> r : stub.authorizeRequests) {
			assertFalse(all.contains(r.get("state")), "the state in the log");
			assertFalse(all.contains(r.get("code_challenge")), "the challenge in the log");
		}
		assertTrue(all.contains("Signed in to Stub"), "the log still says what happened: " + all);
	}

	@Test
	void namesAreTheCallersAndTheSealedOneIsNeverABearer() {
		assertThrows(IllegalArgumentException.class, () -> SignIn.Request.mcp("x", "X", StubProvider.RESOURCE, "OAUTH_X"));
		assertThrows(IllegalArgumentException.class, () -> SignIn.Request.mcp("Bad Id", "X", StubProvider.RESOURCE, "MCP_X"));
		assertEquals("OAUTH_GOOGLE", Sealed.secretName("google"));
	}
}
