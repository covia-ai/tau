package tau;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.grid.Principals;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.connections.McpServer;
import tau.connections.McpServers;
import tau.connections.McpServersAdapter;
import tau.connections.McpStub;
import tau.model.AgentPermissions;

/**
 * A Test (or a token replacement) reads the server's record, probes the
 * server, then saves from that stale read. An owner action made while the
 * probe is in flight (Remove, a switch turned off) is overwritten. A gate in
 * front of the stub MCP server holds the probe's {@code tools/list} on a
 * latch, so the owner's action lands exactly while the probe is out; no
 * sleeps.
 */
class McpServersRaceTest {

	static final String TOKEN = "test-race-token-abc";
	static Path home;
	static EmbeddedVenue venue;
	static McpStub stub;
	static Gate gate;

	@BeforeAll
	static void boot() throws Exception {
		stub = new McpStub(McpStub.standardTools());
		gate = new Gate(stub.url());
		home = Files.createTempDirectory("tau-mcp-race");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (gate != null) gate.close();
		if (stub != null) stub.close();
	}

	/**
	 * Forwards every request to the stub; when armed, holds the first
	 * {@code tools/list} until released, after signalling that it arrived.
	 */
	static final class Gate implements AutoCloseable {
		final HttpServer server;
		final String target;
		final HttpClient client = HttpClient.newHttpClient();
		final AtomicReference<CountDownLatch[]> armed = new AtomicReference<>();

		Gate(String target) throws IOException {
			this.target = target;
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", this::handle);
			server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
			server.start();
		}

		String url() {
			return "http://localhost:" + server.getAddress().getPort() + "/mcp";
		}

		/** Arms the gate: [0] counts down when the probe's tools/list arrives, [1] releases it. */
		CountDownLatch[] arm() {
			CountDownLatch[] l = { new CountDownLatch(1), new CountDownLatch(1) };
			armed.set(l);
			return l;
		}

		private void handle(HttpExchange x) throws IOException {
			try (x) {
				byte[] body;
				try (InputStream in = x.getRequestBody()) {
					body = in.readAllBytes();
				}
				if (new String(body, StandardCharsets.UTF_8).contains("\"tools/list\"")) {
					CountDownLatch[] l = armed.getAndSet(null);
					if (l != null) {
						l[0].countDown();
						l[1].await(20, TimeUnit.SECONDS);
					}
				}
				HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(target))
					.method(x.getRequestMethod(), HttpRequest.BodyPublishers.ofByteArray(body));
				for (String h : new String[] { "Authorization", "Content-Type", "Accept" }) {
					String v = x.getRequestHeaders().getFirst(h);
					if (v != null) b.header(h, v);
				}
				HttpResponse<byte[]> r = client.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
				r.headers().firstValue("Content-Type").ifPresent(v -> x.getResponseHeaders().add("Content-Type", v));
				byte[] out = r.body();
				x.sendResponseHeaders(r.statusCode(), out.length == 0 ? -1 : out.length);
				if (out.length > 0) x.getResponseBody().write(out);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		@Override
		public void close() {
			server.stop(0);
		}
	}

	record Owner(AString did, McpServers servers, RequestContext assistant) {
	}

	private static Owner owner(String name) throws Exception {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		McpServers servers = new McpServers(McpServers.Access.of(() -> venue, did::toString, new AtomicBoolean(false)::get));
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", AgentPermissions.ASSISTANT)),
			RequestContext.of(did));
		return new Owner(did, servers, venue.engine().context(did, Principals.agentDID(did, Strings.create("Tau"))));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static ACell call(Owner o, String server, String tool) throws Exception {
		return run(McpServersAdapter.CALL_OP, Maps.of("server", server, "tool", tool, "arguments", Maps.empty()),
			o.assistant());
	}

	/** Starts {@code action} off this thread and returns once its probe is held at the gate. */
	private static <T> CompletableFuture<T> heldAtProbe(CountDownLatch[] l, Supplier<T> action) throws Exception {
		CompletableFuture<T> f = CompletableFuture.supplyAsync(action, w -> Thread.ofVirtual().start(w));
		assertTrue(l[0].await(10, TimeUnit.SECONDS), "the probe reached the gate");
		return f;
	}

	@Test
	void removeDuringATestStaysRemoved() throws Exception {
		Owner o = owner("race-remove");
		assertTrue(o.servers().add("Public", gate.url(), null).ok(), "added without a token");
		call(o, "public", "list_issues");

		CountDownLatch[] l = gate.arm();
		CompletableFuture<McpServers.Outcome> testing = heldAtProbe(l, () -> o.servers().test("public"));
		assertTrue(o.servers().remove("public"), "Remove while the Test is in flight");
		assertNull(o.servers().get("public"), "gone at once");
		l[1].countDown();
		testing.get(10, TimeUnit.SECONDS);

		assertAll(() -> assertNull(o.servers().get("public"), "the Test brought the removed server back"),
			() -> assertThrows(Exception.class, () -> call(o, "public", "list_issues"),
				"a removed server's switched-on tool is still callable"));
	}

	@Test
	void aSwitchTurnedOffDuringATestStaysOff() throws Exception {
		Owner o = owner("race-switch");
		assertTrue(o.servers().add("Tokened", gate.url(), TOKEN).ok());
		assertNotNull(o.servers().setTool("tokened", "delete_repo", true));

		CountDownLatch[] l = gate.arm();
		CompletableFuture<McpServers.Outcome> testing = heldAtProbe(l, () -> o.servers().test("tokened"));
		McpServer off = o.servers().setTool("tokened", "delete_repo", false);
		assertFalse(off.tool("delete_repo").on(), "switched off while the Test is in flight");
		l[1].countDown();
		testing.get(10, TimeUnit.SECONDS);

		assertAll(() -> assertFalse(o.servers().get("tokened").tool("delete_repo").on(), "the Test switched delete_repo back on"),
			() -> assertThrows(Exception.class, () -> call(o, "tokened", "delete_repo"),
				"the switched-off delete_repo ran for the owner's assistant"));
	}

	@Test
	void removeDuringATokenReplacementStaysRemoved() throws Exception {
		Owner o = owner("race-replace");
		assertTrue(o.servers().add("Swap", gate.url(), TOKEN).ok());

		CountDownLatch[] l = gate.arm();
		CompletableFuture<McpServers.Outcome> replacing = heldAtProbe(l,
			() -> o.servers().replaceToken("swap", TOKEN + "-new"));
		assertTrue(o.servers().remove("swap"));
		l[1].countDown();
		replacing.get(10, TimeUnit.SECONDS);

		assertAll(() -> assertNull(o.servers().get("swap"), "the replacement brought the removed server back"),
			() -> assertFalse(venue.mcpServers().tokenNames(o.did()).contains("MCP_SWAP"), "and stored its token again"),
			() -> assertThrows(Exception.class, () -> call(o, "swap", "list_issues"),
				"the removed server's switched-on tool is callable with the new token"));
	}
}
