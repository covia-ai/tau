package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.token.AccessToken;

/**
 * Connecting a tool: each client's settings carry the endpoint and the named
 * token's key in the shape that client reads (stdio clients through the bridge's
 * scoped key, never a login); the connection test proves a key works and
 * tells a refused key from a venue that isn't there; the presets offered
 * without Advanced are scoped, and none of them reaches Claude Code except
 * through the assistant, which the page says; a token lasts 30 days unless
 * the owner chooses otherwise.
 */
class ConnectToolTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final String URL = "http://127.0.0.1:8085/mcp";
	private static final String KEY = "tk_example\"key";

	@Test
	void eachClientGetsTheEndpointAndKeyInItsOwnShape() {
		String code = ConnectTool.config(ConnectTool.Client.CLAUDE_CODE, URL, "abc", "java", "tau.jar");
		assertTrue(code.startsWith("claude mcp add --transport http"), code);
		assertTrue(code.contains(URL) && code.contains("Authorization: Bearer abc"), code);

		String codex = ConnectTool.config(ConnectTool.Client.CODEX, URL, "abc", "java", "tau.jar");
		assertTrue(codex.startsWith("[mcp_servers.tau]"), codex);
		assertTrue(codex.contains("url = \"" + URL + "\"") && codex.contains("\"Bearer abc\""), codex);

		for (ConnectTool.Client c : List.of(ConnectTool.Client.ANTIGRAVITY, ConnectTool.Client.CURSOR, ConnectTool.Client.OTHER_HTTP)) {
			ACell server = server(ConnectTool.config(c, URL, KEY, "java", "tau.jar"));
			assertEquals(URL, String.valueOf(RT.getIn(server, "url")), c.label);
			assertEquals("Bearer " + KEY, String.valueOf(RT.getIn(server, "headers", "Authorization")), "escaped, and whole");
		}
		String a2aUrl = "http://127.0.0.1:8085/a2a/did:key:z123:u:alice/g/Tau";
		ACell a2a = JSON.parse(ConnectTool.config(ConnectTool.Client.A2A, a2aUrl, KEY, "java", "tau.jar"));
		assertEquals(a2aUrl, String.valueOf(RT.getIn(a2a, "url")));
		assertEquals(a2aUrl + "/.well-known/agent-card.json", String.valueOf(RT.getIn(a2a, "agentCard")));
		assertEquals("Bearer " + KEY, String.valueOf(RT.getIn(a2a, "headers", "Authorization")));
		for (ConnectTool.Client c : List.of(ConnectTool.Client.CLAUDE_DESKTOP, ConnectTool.Client.OTHER_STDIO)) {
			assertTrue(c.stdio());
			ACell server = server(ConnectTool.config(c, URL, KEY, "/opt/java/bin/java", "C:\\Apps\\Tau\\tau.jar"));
			assertEquals("/opt/java/bin/java", String.valueOf(RT.getIn(server, "command")));
			assertEquals("C:\\Apps\\Tau\\tau.jar", String.valueOf(RT.nth(RT.getIn(server, "args"), 1)), "a Windows path survives");
			assertEquals("--mcp-stdio", String.valueOf(RT.nth(RT.getIn(server, "args"), 2)));
			assertEquals(KEY, String.valueOf(RT.getIn(server, "env", McpStdio.TOKEN_ENV)), "the bridge sends the scoped key");
		}
	}

	@Test
	void theBridgeTakesAScopedKeyFromItsEnvironment() {
		assertEquals("abc", McpStdio.scopedKey("abc"));
		assertEquals("abc", McpStdio.scopedKey("  Bearer abc \n"));
		assertNull(McpStdio.scopedKey(""));
		assertNull(McpStdio.scopedKey("abc\r\nX-Injected: 1"), "no header injection");
		assertNull(McpStdio.scopedKey(null));
	}

	@Test
	void theConnectionTestProvesTheKeyAndTellsTheFailuresApart() throws Exception {
		AString owner = Strings.create(Identity.of("connect-owner").userDID(shared.venue().did()));
		shared.venue().engine().getVenueState().users().ensure(owner.toString());
		Tokens tokens = new Tokens(shared.venue().engine(), owner);
		String key = tokens.create("cursor", TokenPreset.READ_ONLY.scope("Tau"), Tokens.DEFAULT_LIFETIME_SECONDS).bearer();
		String mcp = shared.venue().url() + "mcp";

		ConnectTool.Test works = ConnectTool.test(mcp, key);
		assertEquals(ConnectTool.Outcome.WORKS, works.outcome(), works.words());
		assertEquals(2, works.tools(), "read and list: the token's own tools, no more");

		assertEquals(ConnectTool.Outcome.KEY_REFUSED, ConnectTool.test(mcp, "not-a-key").outcome());
		tokens.revoke("cursor");
		assertEquals(ConnectTool.Outcome.KEY_REFUSED, ConnectTool.test(mcp, key).outcome(), "a revoked key");

		int closed = ClosedPorts.closed();
		assertEquals(ConnectTool.Outcome.NOT_RUNNING, ConnectTool.test("http://127.0.0.1:" + closed + "/mcp", key).outcome());
	}

	@Test
	void aDroppedConnectionIsTriedAgainBeforeAnythingIsDecided() throws Exception {
		// Accepted, then reset before an answer (as a venue may drop a refused request), then a 401: the key is refused.
		try (Dropping venue = new Dropping(1)) {
			assertEquals(ConnectTool.Outcome.KEY_REFUSED, ConnectTool.test(venue.url(), "revoked").outcome());
			assertEquals(2, venue.accepted.get(), "tried once more, on a fresh connection");
		}
		// Reset every time: something is there but not answering as it should; it is not "not running".
		try (Dropping venue = new Dropping(Integer.MAX_VALUE)) {
			assertEquals(ConnectTool.Outcome.FAILED, ConnectTool.test(venue.url(), "any").outcome());
			assertEquals(2, venue.accepted.get(), "and only once more");
		}
	}

	@Test
	void anAnswerThatNeverEndsFailsOnceAndInTime() throws Exception {
		java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
		// How often each path was asked for.
		var asked = new java.util.concurrent.ConcurrentHashMap<String, Integer>();
		com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer
			.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", x -> {
			asked.merge(x.getRequestURI().getPath(), 1, Integer::sum);
			x.getRequestBody().readAllBytes();
			x.getResponseHeaders().add("Content-Type", "text/event-stream");
			x.sendResponseHeaders(200, 0);
			java.io.OutputStream o = x.getResponseBody();
			if (x.getRequestURI().getPath().equals("/long")) {
				// More than Tau reads, then held open.
				byte[] chunk = new byte[1 << 20];
				java.util.Arrays.fill(chunk, (byte) ' ');
				for (int i = 0; i < 20; i++) o.write(chunk);
			} else {
				o.write("data: {\"jsonrpc\":".getBytes(java.nio.charset.StandardCharsets.UTF_8));
			}
			o.flush();
			try {
				release.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			x.close();
		});
		server.start();
		String base = "http://127.0.0.1:" + server.getAddress().getPort();
		try {
			// Too long an answer ends the test by its length, well before its time is up: a long time, since a
			// busy computer takes a while to read it.
			assertTrue(assertFailsOnce(base, "/long", java.time.Duration.ofMinutes(2), 40, asked), "asked");
			// The stalled answer waits out its time. On a busy computer that can end before the request
			// reaches the server, which shows nothing: then again, for longer, on a path of its own. The server
			// never ends it, so that it ends at all shows Tau stops waiting.
			int seconds = 2;
			while (!assertFailsOnce(base, "/stall" + seconds, java.time.Duration.ofSeconds(seconds), 40, asked)) {
				seconds *= 2;
				assertTrue(seconds <= 16, "the server was never asked");
			}
		} finally {
			release.countDown();
			server.stop(0);
		}
	}

	/** The test at {@code path} fails by {@code limit} seconds, having asked once; false when its time ended before it could ask at all. */
	private static boolean assertFailsOnce(String base, String path, java.time.Duration within, int limit,
			java.util.Map<String, Integer> asked) throws Exception {
		ConnectTool.Test t = java.util.concurrent.CompletableFuture
			.supplyAsync(() -> ConnectTool.test(base + path, "any", within), work -> Thread.ofVirtual().start(work))
			.get(limit, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(ConnectTool.Outcome.FAILED, t.outcome(), path);
		int times = asked.getOrDefault(path, 0);
		assertTrue(times <= 1, path + ": an answer that started is not a dropped connection, so not asked again");
		return times == 1;
	}

	@Test
	void aTimeoutTheClientWrapsIsStillATimeout() {
		// What the client throws when its own timer ends a chunked answer part way: the timeout two causes down.
		java.io.IOException wrapped = new java.io.IOException("chunked transfer encoding, state: READING_LENGTH",
			new java.io.IOException("connection closed locally", new java.net.http.HttpTimeoutException("request timed out")));
		assertTrue(ConnectTool.timedOut(wrapped), "so the answer that started is not asked for again");
		assertTrue(ConnectTool.timedOut(new java.net.http.HttpTimeoutException("no whole answer in time")));
		assertFalse(ConnectTool.timedOut(new java.io.IOException("connection reset", new java.net.SocketException("reset"))),
			"a reset is a drop, tried once more");
		assertFalse(ConnectTool.timedOut(new java.net.ConnectException("refused")));
	}

	/** A local server that resets the first {@code drops} connections, then answers 401. */
	private static final class Dropping implements AutoCloseable {
		final java.net.ServerSocket server = new java.net.ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress());
		final java.util.concurrent.atomic.AtomicInteger accepted = new java.util.concurrent.atomic.AtomicInteger();
		private final Thread thread;

		Dropping(int drops) throws java.io.IOException {
			thread = Thread.ofVirtual().start(() -> {
				while (!server.isClosed()) {
					try (java.net.Socket s = server.accept()) {
						int n = accepted.incrementAndGet();
						// Read the whole request before answering or dropping, as a server would: closing
						// with the body still unread resets the connection, and the 401 may never be seen.
						java.io.InputStream in = s.getInputStream();
						byte[] buf = new byte[8192];
						StringBuilder head = new StringBuilder();
						while (!head.toString().contains("\r\n\r\n")) {
							int r = in.read(buf);
							if (r < 0) break;
							head.append(new String(buf, 0, r, java.nio.charset.StandardCharsets.ISO_8859_1));
						}
						java.util.regex.Matcher length = java.util.regex.Pattern
							.compile("(?im)^content-length:\\s*(\\d+)").matcher(head);
						int end = head.indexOf("\r\n\r\n");
						int unread = (length.find() && end >= 0) ? Integer.parseInt(length.group(1)) - (head.length() - end - 4) : 0;
						while (unread > 0) {
							int r = in.read(buf, 0, Math.min(buf.length, unread));
							if (r < 0) break;
							unread -= r;
						}
						if (n <= drops) {
							s.setSoLinger(true, 0); // closes with a reset
						} else {
							s.getOutputStream().write(("HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
								.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
							s.getOutputStream().flush();
						}
					} catch (java.io.IOException e) {
						// closed: done
					}
				}
			});
		}

		String url() {
			return "http://127.0.0.1:" + server.getLocalPort() + "/mcp";
		}

		@Override
		public void close() throws Exception {
			server.close();
			thread.join(5000);
		}
	}

	@Test
	void aConnectedToolsTokenLastsThirtyDaysByDefault() {
		AString owner = Strings.create(Identity.of("connect-lifetime").userDID(shared.venue().did()));
		shared.venue().engine().getVenueState().users().ensure(owner.toString());
		Tokens tokens = new Tokens(shared.venue().engine(), owner);
		long before = System.currentTimeMillis();
		tokens.create("codex", TokenPreset.ASK_ASSISTANT.scope("Tau"), Tokens.DEFAULT_LIFETIME_SECONDS);
		AccessToken made = tokens.list().stream().filter(t -> "codex".equals(String.valueOf(t.name()))).findFirst().orElseThrow();
		Long expires = made.expires();
		assertNotNull(expires, "named tokens made here expire");
		long thirtyDays = 30L * 24 * 3600 * 1000;
		assertTrue(expires >= before + thirtyDays && expires <= System.currentTimeMillis() + thirtyDays, "30 days from now");
	}

	@Test
	void presetsOfferedWithoutAdvancedAreScopedAndKeepClaudeCodeOut() {
		assertFalse(TokenPreset.scoped().contains(TokenPreset.UNRESTRICTED));
		assertTrue(TokenPreset.scoped().contains(ConnectTool.DEFAULT_PRESET), "the default is offered");
		assertFalse(ConnectTool.DEFAULT_PRESET.asksTheAssistant(), "the default cannot hand the assistant work");
		for (TokenPreset p : TokenPreset.values()) {
			Tokens.Scope scope = p.scope(p == TokenPreset.COLLABORATE ? "a".repeat(32) : "Tau");
			if (p == TokenPreset.UNRESTRICTED) continue; // the explicit one, behind Advanced
			assertFalse(String.valueOf(scope.tools()).contains("claudecode"), p + " names no Claude Code tool");
			assertFalse(String.valueOf(scope.caps()).contains("claudecode"), p + " grants nothing on Claude Code");
			assertFalse(String.valueOf(scope.caps()).contains("unrestricted"), p + " is scoped");
		}
		assertTrue(TokenPreset.ASK_ASSISTANT.asksTheAssistant(), "so the page says it can run commands");
		assertTrue(TokenPreset.UNRESTRICTED.asksTheAssistant());
		assertFalse(TokenPreset.READ_ONLY.asksTheAssistant());
		assertFalse(TokenPreset.COLLABORATE.asksTheAssistant());
		assertEquals(30L * 24 * 3600, Tokens.DEFAULT_LIFETIME_SECONDS);
	}

	/** The {@code tau} server in a client's JSON settings. */
	private static ACell server(String config) {
		ACell parsed = JSON.parse(config);
		ACell server = RT.getIn(parsed, "mcpServers", ConnectTool.SERVER);
		assertNotNull(server, config);
		return server;
	}
}
