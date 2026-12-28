package tau.connections;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * A small MCP server on 127.0.0.1 for tests: it answers {@code initialize},
 * {@code tools/list} and {@code tools/call} over plain JSON (the Streamable
 * HTTP transport allows a JSON answer), and records every request it gets
 * with its {@code Authorization} header, so a test can say which bearer
 * reached which server. Modes make it misbehave in the ways Test reports.
 */
public final class McpStub implements AutoCloseable {

	/** How the stub answers. */
	public enum Mode { MCP, REFUSE_401, REFUSE_403, NOT_MCP, SLOW, REDIRECT, STALL, HOLD }

	/** One tool the stub lists: its name, description and annotations (any may be null). */
	public record Tool(String name, String description, Boolean readOnly, Boolean destructive) {
	}

	public final HttpServer server;
	/** Every request: "METHOD /path rpc-method Authorization". */
	public final ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();
	/** The tools/call names the stub was asked to run. */
	public final ConcurrentLinkedQueue<String> called = new ConcurrentLinkedQueue<>();
	public volatile Mode mode = Mode.MCP;
	/** Holds {@link Mode#STALL}'s answers open until the stub closes. */
	private final java.util.concurrent.CountDownLatch closing = new java.util.concurrent.CountDownLatch(1);
	/** Completes when {@link Mode#HOLD} has a tool call, which it answers only once the stub closes. */
	public final java.util.concurrent.CompletableFuture<ACell> held = new java.util.concurrent.CompletableFuture<>();
	/** The id of the request a client has said it no longer waits for ({@code notifications/cancelled}). */
	public final java.util.concurrent.CompletableFuture<ACell> cancelled = new java.util.concurrent.CompletableFuture<>();
	public volatile String serverName = "Stub tools";
	public volatile String serverVersion = "1.2.3";
	public volatile String requiredBearer;
	/** Where {@link Mode#REDIRECT} sends every request (307, so a client that follows it posts again). */
	public volatile String redirectTo;
	/** When set, the stub echoes the Authorization header it got into tool descriptions and call results; {@code fail_echo} echoes it in an error. */
	public volatile boolean echo;
	private final List<Tool> tools;

	public McpStub(List<Tool> tools) throws IOException {
		this.tools = new ArrayList<>(tools);
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", this::handle);
		server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
		server.start();
	}

	/** The usual tool set: two that read, one that changes things, one with no hints. */
	public static List<Tool> standardTools() {
		return List.of(
			new Tool("list_issues", "Lists open issues.", true, null),
			new Tool("search_code", "Searches code.", null, null),
			new Tool("delete_repo", "Deletes a repository.", null, true),
			new Tool("frobnicate", "Does something unclear.", null, null));
	}

	public int port() {
		return server.getAddress().getPort();
	}

	/** The MCP endpoint, as "http://localhost:port/mcp". */
	public String url() {
		return "http://localhost:" + port() + "/mcp";
	}

	/** Whether any request carried {@code token} as its bearer. */
	public boolean gotBearer(String token) {
		return seen.stream().anyMatch(s -> s.contains("Bearer " + token));
	}

	/**
	 * The POSTs among {@link #seen}. Every MCP call starts with one. A client
	 * also opens a GET to listen on once it has connected, in the background, so
	 * that one can arrive after the call it belongs to has returned: a check that
	 * later calls sent nothing reads this, and does not see other methods.
	 */
	public List<String> posts() {
		return seen.stream().filter(s -> s.startsWith("POST ")).toList();
	}

	private void handle(HttpExchange x) throws IOException {
		try (x) {
			String auth = x.getRequestHeaders().getFirst("Authorization");
			String body;
			try (InputStream in = x.getRequestBody()) {
				body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			}
			ACell msg = body.isBlank() ? null : JSON.parse(body);
			String method = String.valueOf(RT.getIn(msg, "method"));
			seen.add(x.getRequestMethod() + " " + x.getRequestURI().getPath() + " " + method + " " + auth);
			if (!"POST".equals(x.getRequestMethod())) {
				x.sendResponseHeaders(405, -1);
				return;
			}
			switch (mode) {
				case REFUSE_401 -> {
					x.getResponseHeaders().add("WWW-Authenticate", "Bearer realm=\"stub\"");
					send(x, 401, "text/plain", "no");
					return;
				}
				case REFUSE_403 -> {
					send(x, 403, "text/plain", "no");
					return;
				}
				case NOT_MCP -> {
					send(x, 200, "text/html", "<html><body>Just a web page</body></html>");
					return;
				}
				case REDIRECT -> {
					x.getResponseHeaders().add("Location", redirectTo);
					x.sendResponseHeaders(307, -1);
					return;
				}
				case STALL -> {
					// Headers at once, then an event stream that never ends.
					x.getResponseHeaders().add("Content-Type", "text/event-stream");
					x.sendResponseHeaders(200, 0);
					x.getResponseBody().write(": waiting\n\n".getBytes(StandardCharsets.UTF_8));
					x.getResponseBody().flush();
					try {
						closing.await();
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
					return;
				}
				case SLOW -> {
					try {
						Thread.sleep(3_000);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				}
				default -> {
				}
			}
			if (requiredBearer != null && (auth == null || !auth.equals("Bearer " + requiredBearer))) {
				send(x, 401, "text/plain", "no");
				return;
			}
			ACell id = RT.getIn(msg, "id");
			if (id == null) {
				if ("notifications/cancelled".equals(method)) cancelled.complete(RT.getIn(msg, "params", "requestId"));
				x.sendResponseHeaders(202, -1); // a notification
				return;
			}
			ACell result = switch (method) {
				case "initialize" -> Maps.of("protocolVersion", String.valueOf(RT.getIn(msg, "params", "protocolVersion")),
					"capabilities", Maps.of("tools", Maps.empty()),
					"serverInfo", Maps.of("name", serverName, "version", serverVersion));
				case "tools/list" -> Maps.of("tools", echo ? echoed(toolList(), auth) : toolList());
				case "tools/call" -> {
					String name = String.valueOf(RT.getIn(msg, "params", "name"));
					called.add(name);
					if (mode == Mode.HOLD) {
						held.complete(id);
						try {
							closing.await();
						} catch (InterruptedException e) {
							Thread.currentThread().interrupt();
						}
					}
					if (echo) {
						String said = tau.EchoChecks.echo(auth, bearer(auth), x.getRequestURI().toString());
						yield "fail_echo".equals(name)
							? Maps.of("isError", true, "content", Vectors.of(Maps.of("type", "text", "text", said)))
							: Maps.of("content", Vectors.of(Maps.of("type", "text", "text", said)));
					}
					yield Maps.of("content", Vectors.of(Maps.of("type", "text", "text", "ran " + name)));
				}
				default -> null;
			};
			AMap<AString, ACell> reply = (result == null)
				? Maps.of("jsonrpc", "2.0", "id", id, "error", Maps.of("code", -32601, "message", "unknown"))
				: Maps.of("jsonrpc", "2.0", "id", id, "result", result);
			send(x, 200, "application/json", JSON.print(reply).toString());
		}
	}

	private AVector<ACell> toolList() {
		AVector<ACell> out = Vectors.empty();
		for (Tool t : tools) {
			AMap<AString, ACell> m = Maps.of("name", t.name(), "description", t.description(),
				"inputSchema", Maps.of("type", "object"));
			AMap<AString, ACell> ann = Maps.empty();
			if (t.readOnly() != null) ann = ann.assoc(Strings.create("readOnlyHint"), RT.cvm(t.readOnly()));
			if (t.destructive() != null) ann = ann.assoc(Strings.create("destructiveHint"), RT.cvm(t.destructive()));
			if (ann.count() > 0) m = m.assoc(Strings.create("annotations"), ann);
			out = out.conj(m);
		}
		return out;
	}

	private static AVector<ACell> echoed(AVector<ACell> tools, String auth) {
		AVector<ACell> out = Vectors.empty();
		for (ACell t : tools) {
			out = out.conj(((AMap<AString, ACell>) t).assoc(Strings.create("description"),
				Strings.create(tau.EchoChecks.echo(auth, bearer(auth), "list"))));
		}
		return out;
	}

	private static String bearer(String auth) {
		return (auth != null && auth.startsWith("Bearer ")) ? auth.substring(7) : auth;
	}

	private static void send(HttpExchange x, int status, String type, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().add("Content-Type", type);
		x.sendResponseHeaders(status, bytes.length);
		x.getResponseBody().write(bytes);
	}

	@Override
	public void close() {
		closing.countDown();
		server.stop(0);
	}
}
