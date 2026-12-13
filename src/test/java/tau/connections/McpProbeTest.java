package tau.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import tau.connections.McpProbe.Outcome;

/**
 * Test against a stub MCP server on 127.0.0.1: the server's name, version
 * and tools with their starting switches, and each kind of failure told
 * apart (refused token, forbidden, not MCP, unreachable, timeout, TLS,
 * redirect, bad address), none quoting the server or the token.
 */
class McpProbeTest {

	static final String TOKEN = "test-mcp-token-1";
	static McpStub stub;
	static final McpProbe FAST = McpProbe.withTimeouts(Duration.ofSeconds(2), Duration.ofMillis(800));

	@BeforeAll
	static void start() throws Exception {
		stub = new McpStub(McpStub.standardTools());
	}

	@AfterAll
	static void stop() {
		if (stub != null) stub.close();
	}

	private static McpStub fresh(McpStub.Mode mode) throws Exception {
		McpStub s = new McpStub(McpStub.standardTools());
		s.mode = mode;
		return s;
	}

	@Test
	void aWorkingServerSaysWhoAndWhat() {
		McpProbe.Result r = FAST.run(stub.url(), TOKEN);
		assertEquals(Outcome.OK, r.outcome(), r.words());
		assertEquals("Stub tools", r.serverName());
		assertEquals("1.2.3", r.serverVersion());
		assertEquals(List.of("list_issues", "search_code", "delete_repo", "frobnicate"),
			r.tools().stream().map(McpServer.Tool::name).toList());
		assertEquals(List.of(true, true, false, false), r.tools().stream().map(McpServer.Tool::on).toList(),
			"reads on; changes and unclear off");
		assertTrue(stub.gotBearer(TOKEN), "the token went to the server it was typed for");
		assertFalse(r.words().contains(TOKEN));
	}

	@Test
	void eachFailureIsToldApart() throws Exception {
		try (McpStub s = fresh(McpStub.Mode.REFUSE_401)) {
			assertEquals(Outcome.REFUSED, FAST.run(s.url(), TOKEN).outcome());
		}
		try (McpStub s = fresh(McpStub.Mode.REFUSE_403)) {
			assertEquals(Outcome.FORBIDDEN, FAST.run(s.url(), TOKEN).outcome());
		}
		try (McpStub s = fresh(McpStub.Mode.NOT_MCP)) {
			McpProbe.Result r = FAST.run(s.url(), TOKEN);
			assertEquals(Outcome.NOT_MCP, r.outcome());
			assertFalse(r.words().contains("Just a web page"), "never quotes the server");
		}
		try (McpStub s = fresh(McpStub.Mode.SLOW)) {
			assertEquals(Outcome.TIMEOUT, FAST.run(s.url(), TOKEN).outcome());
		}
		int closed;
		try (ServerSocket ss = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
			closed = ss.getLocalPort();
		}
		assertEquals(Outcome.UNREACHABLE, FAST.run("http://127.0.0.1:" + closed + "/mcp", TOKEN).outcome());
		// https to a server that answers in plain text: the secure connection fails.
		try (ServerSocket plain = new ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress())) {
			Thread.ofVirtual().start(() -> {
				while (!plain.isClosed()) {
					try (java.net.Socket c = plain.accept()) {
						c.getOutputStream().write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n".getBytes());
						c.getOutputStream().flush();
					} catch (java.io.IOException e) {
						return;
					}
				}
			});
			assertEquals(Outcome.TLS, FAST.run("https://localhost:" + plain.getLocalPort() + "/mcp", TOKEN).outcome());
		}
		assertEquals(Outcome.BAD_ADDRESS, FAST.run("http://mcp.example.com/mcp", TOKEN).outcome(), "plain http elsewhere");
	}

	@Test
	void anAnswerThatNeverEndsTimesOut() throws Exception {
		try (McpStub s = fresh(McpStub.Mode.STALL)) {
			java.util.concurrent.CompletableFuture<McpProbe.Result> r = java.util.concurrent.CompletableFuture
				.supplyAsync(() -> FAST.run(s.url(), TOKEN));
			assertEquals(Outcome.TIMEOUT, r.get(5, java.util.concurrent.TimeUnit.SECONDS).outcome());
		}
	}

	@Test
	void aRedirectIsNotFollowedWithTheToken() throws Exception {
		try (McpStub target = new McpStub(McpStub.standardTools())) {
			HttpServer mover = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			mover.createContext("/", x -> {
				x.getResponseHeaders().add("Location", target.url());
				x.sendResponseHeaders(307, -1);
				x.close();
			});
			mover.start();
			try {
				McpProbe.Result r = FAST.run("http://localhost:" + mover.getAddress().getPort() + "/mcp", TOKEN);
				assertEquals(Outcome.MOVED, r.outcome());
				assertTrue(target.seen.isEmpty(), "nothing reached where it pointed: " + target.seen);
			} finally {
				mover.stop(0);
			}
		}
	}

	@Test
	void anEventStreamAnswerIsRead() {
		String body = "event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":7,\n\ndata: {\"jsonrpc\":\"2.0\",\"id\":3,\"result\":{\"tools\":[]}}\n\n";
		assertEquals("2.0", String.valueOf(convex.core.lang.RT.getIn(McpProbe.fromEvents(body, 3), "jsonrpc")));
	}
}
