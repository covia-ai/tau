package tau.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tau.ClosedPorts;

/**
 * Test, against a local stub standing in for each platform: the account and
 * what the token can do on success; a plain reason with its fix for a 401, a
 * 403, a wrong site and no network; a redirect never followed; an address
 * that isn't the platform's own never contacted. No answer quotes the token.
 * Dummy tokens only.
 */
class PlatformTestTest {

	private static final String TOKEN = "test-token-123";
	private static HttpServer stub;
	/** Requests seen, by path. */
	private static final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
	/** The Authorization header each path last received. */
	private static final Map<String, String> auth = new ConcurrentHashMap<>();
	private static PlatformTest tester;
	private final Catalogue cat = Catalogue.get();

	@BeforeAll
	static void start() throws IOException {
		stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		stub.createContext("/", PlatformTestTest::answer);
		stub.start();
		int port = stub.getAddress().getPort();
		tester = new PlatformTest(PlatformTest.client(), uri -> reroute(uri, port));
	}

	@AfterAll
	static void stop() {
		stub.stop(0);
	}

	/** The checked address, sent to the stub with its host as the path's first part. */
	private static URI reroute(URI uri, int port) {
		return URI.create("http://127.0.0.1:" + port + "/" + uri.getHost() + uri.getRawPath());
	}

	private static void answer(HttpExchange ex) throws IOException {
		String path = ex.getRequestURI().getPath();
		hits.computeIfAbsent(path, k -> new AtomicInteger()).incrementAndGet();
		String a = ex.getRequestHeaders().getFirst("Authorization");
		if (a != null) auth.put(path, a);
		switch (path) {
			case "/api.github.com/user" -> {
				ex.getResponseHeaders().add("X-OAuth-Scopes", "repo, read:org");
				ex.getResponseHeaders().add("github-authentication-token-expiration", "2027-01-10 12:00:00 UTC");
				send(ex, 200, "{\"login\":\"octo\"}");
			}
			case "/gitlab.com/api/v4/user" -> send(ex, 401, "{\"message\":\"401 Unauthorized " + TOKEN + "\"}");
			case "/api.linear.app/graphql" -> send(ex, 403, "{}");
			case "/acme.atlassian.net/rest/api/3/myself" -> send(ex, 404, "{}");
			case "/api.vercel.com/v2/user" -> {
				ex.getResponseHeaders().add("Location", "/api.vercel.com/elsewhere");
				send(ex, 302, "");
			}
			case "/slack.com/api/auth.test" -> {
				ex.getResponseHeaders().add("x-oauth-scopes", "channels:read,users:read");
				send(ex, 200, a != null && a.endsWith("good") ? "{\"ok\":true,\"user\":\"sam\"}" : "{\"ok\":false,\"error\":\"invalid_auth\"}");
			}
			case "/api.telegram.org/bottest-token-123/getMe" -> send(ex, 401, "{\"ok\":false}");
			case "/api.datadoghq.com/api/v1/validate" -> send(ex, 200, "{\"valid\":true}");
			default -> send(ex, 500, "");
		}
	}

	private static void send(HttpExchange ex, int code, String body) throws IOException {
		byte[] b = body.getBytes(StandardCharsets.UTF_8);
		ex.sendResponseHeaders(code, b.length == 0 ? -1 : b.length);
		try (OutputStream o = ex.getResponseBody()) {
			o.write(b);
		}
	}

	private PlatformTest.Result run(String id, Map<String, String> stored, String site) {
		PlatformTest.Result r = tester.run(cat.byId(id), stored, site);
		assertFalse(r.words().contains(TOKEN), id + " never quotes the token: " + r.words());
		return r;
	}

	@Test
	void successSaysWhoAndWhatTheTokenCanDo() {
		PlatformTest.Result r = run("github", Map.of("GITHUB_TOKEN", TOKEN), null);
		assertEquals(PlatformTest.Outcome.CONNECTED, r.outcome());
		assertEquals("@octo", r.account());
		assertEquals("Connected as @octo", r.chip());
		assertTrue(r.abilities().contains("make changes"), r.abilities());
		assertNotNull(r.expires());
		assertTrue(r.expires().contains("2027"));
		assertEquals("Bearer " + TOKEN, auth.get("/api.github.com/user"), "the stored value, as the skill sends it");
	}

	@Test
	void readOnlyScopesSayTheTokenOnlyReads() {
		PlatformTest.Result r = run("slack", Map.of("SLACK_BOT_TOKEN", "xoxb-good"), null);
		assertTrue(r.ok(), r.words());
		assertEquals("@sam", r.account());
		assertEquals("This token can only read.", r.abilities());
	}

	@Test
	void eachFailureSaysWhatToDo() {
		PlatformTest.Result invalid = run("gitlab", Map.of("GITLAB_TOKEN", TOKEN), null);
		assertEquals(PlatformTest.Outcome.INVALID, invalid.outcome());
		assertEquals("Check this", invalid.chip());
		assertNotNull(invalid.fix());
		assertEquals(cat.byId("gitlab").tokenUrl(), invalid.link(), "links to renew");
		assertFalse(invalid.words().contains("401"), "never a bare status code");

		PlatformTest.Result missing = run("linear", Map.of("LINEAR_API_KEY", TOKEN), null);
		assertEquals(PlatformTest.Outcome.MISSING_PERMISSION, missing.outcome());

		PlatformTest.Result site = run("jira", Map.of("ATLASSIAN_AUTH", "Basic x"), "acme.atlassian.net");
		assertEquals(PlatformTest.Outcome.WRONG_SITE, site.outcome());
		assertTrue(site.headline().contains("acme.atlassian.net"));

		assertEquals(PlatformTest.Outcome.INVALID, run("slack", Map.of("SLACK_BOT_TOKEN", "xoxb-bad"), null).outcome(),
			"Slack's own word for a bad token, in a 200");
		assertEquals(PlatformTest.Outcome.INVALID, run("telegram", Map.of("TELEGRAM_BOT_TOKEN", TOKEN), null).outcome(),
			"a token carried in the path, refused");
		assertTrue(run("datadog", Map.of("DATADOG_API_KEY", TOKEN, "DATADOG_APP_KEY", "x"), null).ok());
	}

	@Test
	void noNetworkReadsAsUnreachable() throws IOException {
		int closed = ClosedPorts.closed();
		PlatformTest offline = new PlatformTest(PlatformTest.client(), uri -> reroute(uri, closed));
		PlatformTest.Result r = offline.run(cat.byId("telegram"), Map.of("TELEGRAM_BOT_TOKEN", TOKEN), null);
		assertEquals(PlatformTest.Outcome.UNREACHABLE, r.outcome());
		assertFalse(r.words().contains(TOKEN));
	}

	@Test
	void aRedirectIsNeverFollowed() {
		PlatformTest.Result r = run("vercel", Map.of("VERCEL_TOKEN", TOKEN), null);
		assertEquals(PlatformTest.Outcome.REDIRECTED, r.outcome());
		assertNull(hits.get("/api.vercel.com/elsewhere"), "the redirect's target is never asked");
	}

	@Test
	void anAddressThatIsNotThePlatformsOwnIsNeverContacted() {
		int before = hits.values().stream().mapToInt(AtomicInteger::get).sum();
		for (String site : List.of("evil.com", "acme.atlassian.net.evil.com", "acme.atlassian.net:8443")) {
			assertEquals(PlatformTest.Outcome.REFUSED, run("jira", Map.of("ATLASSIAN_AUTH", "Basic x"), site).outcome(), site);
		}
		assertEquals(PlatformTest.Outcome.WRONG_SITE, run("jira", Map.of("ATLASSIAN_AUTH", "Basic x"), null).outcome(),
			"no site known");
		assertEquals(before, hits.values().stream().mapToInt(AtomicInteger::get).sum(), "nothing was sent");
	}

	@Test
	void nothingStoredIsNotConnected() {
		PlatformTest.Result r = run("github", Map.of(), null);
		assertEquals(PlatformTest.Outcome.NOT_CONNECTED, r.outcome());
		assertNull(r.chip());
		assertEquals(PlatformTest.Outcome.NOT_CONNECTED,
			run("datadog", Map.of("DATADOG_APP_KEY", "x"), null).outcome(), "the key its test names is missing");
		assertEquals(PlatformTest.Outcome.UNSUPPORTED, run("gmail", Map.of(), null).outcome());
	}

	@Test
	@SuppressWarnings("unchecked")
	void theAppsTestHasNoReroute() throws Exception {
		java.lang.reflect.Field f = PlatformTest.class.getDeclaredField("route");
		f.setAccessible(true);
		URI u = URI.create("https://api.github.com/user");
		assertEquals(u, ((java.util.function.UnaryOperator<URI>) f.get(PlatformTest.STRICT)).apply(u));
	}
	/**
	 * A platform that sends its headers and then never finishes: a body that
	 * stops, or one that goes on past what Tau reads. Neither holds the test.
	 */
	@Test
	void anAnswerThatNeverEndsDoesNotHoldTheTest() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		HttpServer endless = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		endless.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		endless.createContext("/", ex -> {
			ex.sendResponseHeaders(200, 0);
			OutputStream o = ex.getResponseBody();
			if (ex.getRequestURI().getPath().startsWith("/slack.com")) {
				o.write("{\"ok\":".getBytes(StandardCharsets.UTF_8));
			} else {
				byte[] chunk = new byte[64 * 1024];
				Arrays.fill(chunk, (byte) ' ');
				for (int i = 0; i < 40; i++) o.write(chunk);
			}
			o.flush();
			try {
				release.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			ex.close();
		});
		endless.start();
		int port = endless.getAddress().getPort();
		PlatformTest quick = new PlatformTest(PlatformTest.client(), uri -> reroute(uri, port), Duration.ofMillis(300));
		try {
			PlatformTest.Result stalled = CompletableFuture
				.supplyAsync(() -> quick.run(cat.byId("slack"), Map.of("SLACK_BOT_TOKEN", "xoxb-good"), null), work -> Thread.ofVirtual().start(work))
				.get(5, TimeUnit.SECONDS);
			assertEquals(PlatformTest.Outcome.UNREACHABLE, stalled.outcome());

			// Past what Tau reads, the test ends at the size cap, not the deadline, so no deadline may decide it:
			// reading the megabyte can take longer than the stalled case's 300 ms on a busy machine.
			PlatformTest patient = new PlatformTest(PlatformTest.client(), uri -> reroute(uri, port), Duration.ofMinutes(1));
			PlatformTest.Result endlessBody = CompletableFuture
				.supplyAsync(() -> patient.run(cat.byId("github"), Map.of("GITHUB_TOKEN", TOKEN), null), work -> Thread.ofVirtual().start(work))
				.get(2, TimeUnit.MINUTES);
			assertEquals(PlatformTest.Outcome.FAILED, endlessBody.outcome(), endlessBody.words());
		} finally {
			release.countDown();
			endless.stop(0);
		}
	}
}
