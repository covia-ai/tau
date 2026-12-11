package tau.connections;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import javax.net.ssl.SSLException;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * <b>Test</b> for an MCP server, run inside Tau, not through the assistant
 * (docs/CONNECTIONS.md, "MCP servers"). It speaks MCP's Streamable HTTP
 * itself: {@code initialize}, then {@code tools/list} page by page, and
 * reports the server's own name and version, its tools with their hints, or
 * which kind of failure it was, in plain words with the fix. The venue's own
 * tool listing drops the server's name and the tools' hints, and folds the
 * failures together, so Tau asks directly.
 *
 * <p>Only https, or a server on this computer ({@link McpServer#checkUrl});
 * no redirect is followed, so the token goes to the address the owner typed
 * and nowhere else; short timeouts; nothing the server says is quoted in a
 * failure, and the token is never in one.</p>
 */
public final class McpProbe {

	/** How a Test went. */
	public enum Outcome {
		OK, BAD_ADDRESS, UNREACHABLE, TLS, REFUSED, FORBIDDEN, NOT_MCP, MOVED, TIMEOUT
	}

	/** A Test's answer: what happened, the server's name and version, its tools, and words for the screen. */
	public record Result(Outcome outcome, String serverName, String serverVersion, List<McpServer.Tool> tools,
			String headline, String words) {

		public boolean ok() {
			return outcome == Outcome.OK;
		}
	}

	/** The probe the app uses: five seconds to connect, ten for each answer. */
	public static final McpProbe STRICT = new McpProbe(Duration.ofSeconds(5), Duration.ofSeconds(10));

	/** MCP's protocol version Tau asks for. */
	static final String PROTOCOL = "2025-06-18";
	/** The most of an answer Tau reads. */
	static final int MAX_BODY = 4 * 1024 * 1024;
	/** The most pages of tools Tau reads. */
	static final int MAX_PAGES = 20;

	private final Duration connect, answer;

	McpProbe(Duration connect, Duration answer) {
		this.connect = connect;
		this.answer = answer;
	}

	/** A probe with these timeouts, for tests. */
	static McpProbe withTimeouts(Duration connect, Duration answer) {
		return new McpProbe(connect, answer);
	}

	/**
	 * Tests the server at {@code url}, sending {@code bearer} when it is not
	 * null. Blocks for up to the timeouts.
	 */
	public Result run(String url, String bearer) {
		String endpoint;
		try {
			endpoint = McpServer.checkUrl(url);
		} catch (IllegalArgumentException e) {
			return fail(Outcome.BAD_ADDRESS, e.getMessage());
		}
		String host = URI.create(endpoint).getHost();
		HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(connect)
			.build();
		try (client) {
			Session s = new Session(client, endpoint, bearer);
			ACell init = s.call("initialize", Maps.of("protocolVersion", PROTOCOL,
				"capabilities", Maps.empty(), "clientInfo", Maps.of("name", "Tau", "version", "1")));
			if (RT.getIn(init, "capabilities", "tools") == null && RT.getIn(init, "serverInfo") == null) {
				return fail(Outcome.NOT_MCP, host);
			}
			String name = McpServer.clean(text(RT.getIn(init, "serverInfo", "name")), McpServer.NAME_MAX);
			String version = McpServer.clean(text(RT.getIn(init, "serverInfo", "version")), McpServer.NAME_MAX);
			s.notify("notifications/initialized");
			List<McpServer.Tool> tools = new ArrayList<>();
			String cursor = null;
			for (int page = 0; page < MAX_PAGES; page++) {
				ACell listed = s.call("tools/list", (cursor == null) ? Maps.empty() : Maps.of("cursor", cursor));
				AVector<ACell> ts = RT.ensureVector(RT.getIn(listed, "tools"));
				if (ts == null) return fail(Outcome.NOT_MCP, host);
				for (ACell t : ts) {
					McpServer.Tool tool = tool(t);
					if (tool != null && tools.stream().noneMatch(x -> x.name().equals(tool.name()))) tools.add(tool);
				}
				cursor = text(RT.getIn(listed, "nextCursor"));
				if (cursor == null || cursor.isEmpty()) break;
			}
			s.close();
			String who = (name == null) ? host : (version == null ? name : name + " " + version);
			int reads = (int) tools.stream().filter(t -> t.kind() == McpServer.Kind.READS).count();
			String words = who + " answered with " + count(tools.size()) + ". " + reads + " only read"
				+ (reads == 1 ? "s" : "") + " and start on; the rest start off until you switch them on.";
			return new Result(Outcome.OK, name, version, List.copyOf(tools), "Working: " + count(tools.size()) + ".", words);
		} catch (Failure f) {
			return fail(f.outcome, host);
		} catch (HttpConnectTimeoutException e) {
			return fail(Outcome.TIMEOUT, host);
		} catch (HttpTimeoutException e) {
			return fail(Outcome.TIMEOUT, host);
		} catch (SSLException e) {
			return fail(Outcome.TLS, host);
		} catch (IOException e) {
			return fail(classify(e), host);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return fail(Outcome.TIMEOUT, host);
		} catch (RuntimeException e) {
			return fail(Outcome.NOT_MCP, host);
		}
	}

	/** An I/O failure, by what caused it: TLS, a timeout or no route. */
	static Outcome classify(Throwable e) {
		for (Throwable t = e; t != null; t = (t.getCause() == t) ? null : t.getCause()) {
			if (t instanceof SSLException) return Outcome.TLS;
			if (t instanceof HttpTimeoutException) return Outcome.TIMEOUT;
			if (t instanceof ConnectException || t instanceof UnknownHostException
				|| t instanceof UnresolvedAddressException) return Outcome.UNREACHABLE;
		}
		return Outcome.UNREACHABLE;
	}

	/** One tool from a listing, cleaned, or null when its name isn't one MCP allows. */
	static McpServer.Tool tool(ACell t) {
		String name = text(RT.getIn(t, "name"));
		if (!McpServer.validToolName(name)) return null;
		String title = McpServer.clean(text(RT.getIn(t, "title")), McpServer.NAME_MAX);
		if (title == null) title = McpServer.clean(text(RT.getIn(t, "annotations", "title")), McpServer.NAME_MAX);
		String desc = McpServer.clean(text(RT.getIn(t, "description")), McpServer.DESCRIPTION_MAX);
		Boolean ro = bool(RT.getIn(t, "annotations", "readOnlyHint"));
		Boolean destructive = bool(RT.getIn(t, "annotations", "destructiveHint"));
		boolean on = McpServer.defaultOn(McpServer.kind(name, ro, destructive));
		ACell schema = RT.ensureMap(RT.getIn(t, "inputSchema"));
		return new McpServer.Tool(name, title, desc, ro, destructive, on, false,
			(schema == null) ? Maps.of("type", "object") : schema);
	}

	/** A failed Test: the outcome, a headline, and what to do, naming only the host. */
	static Result fail(Outcome o, String host) {
		String at = (host == null) ? "the server" : host;
		return switch (o) {
			case BAD_ADDRESS -> new Result(o, null, null, List.of(), "Check the address", host);
			case UNREACHABLE -> new Result(o, null, null, List.of(), "Couldn't reach the server",
				"Nothing answered at " + at + ". Check the address and your internet connection.");
			case TLS -> new Result(o, null, null, List.of(), "The secure connection failed",
				at + " didn't offer a secure connection Tau trusts. Check the address, or ask whoever runs the server.");
			case REFUSED -> new Result(o, null, null, List.of(), "The token was refused",
				at + " didn't accept the token. Paste a new one, or check it hasn't expired or been revoked.");
			case FORBIDDEN -> new Result(o, null, null, List.of(), "The token can't use this server",
				at + " recognised the token but won't let it list tools. Give the token the access the server asks for.");
			case NOT_MCP -> new Result(o, null, null, List.of(), "Not an MCP server",
				at + " answered, but not as an MCP server. Check the address: it usually ends in /mcp.");
			case MOVED -> new Result(o, null, null, List.of(), "The server sent Tau elsewhere",
				at + " answered with a redirect, which Tau doesn't follow with your token. Use the address it moved to.");
			case TIMEOUT -> new Result(o, null, null, List.of(), "The server took too long",
				at + " didn't answer in time. Try again later.");
			case OK -> throw new IllegalArgumentException("not a failure");
		};
	}

	private static String count(int n) {
		return (n == 1) ? "1 tool" : n + " tools";
	}

	private static String text(ACell c) {
		return (c instanceof AString s) ? s.toString() : null;
	}

	private static Boolean bool(ACell c) {
		return (c instanceof CVMBool b) ? b.booleanValue() : null;
	}

	/** A failure Tau has already classified. */
	static final class Failure extends Exception {
		private static final long serialVersionUID = 1L;
		final Outcome outcome;

		Failure(Outcome outcome) {
			super(outcome.name(), null, false, false);
			this.outcome = outcome;
		}
	}

	/** One MCP session over Streamable HTTP: JSON-RPC posts, its session id, and the answers, JSON or event stream. */
	private final class Session {
		private final HttpClient client;
		private final URI endpoint;
		private final String bearer;
		/** The token, should the server echo it into its name or a tool's description. */
		private final tau.SecretEchoes echoes;
		private String sessionId;
		private int next = 1;

		Session(HttpClient client, String endpoint, String bearer) {
			this.client = client;
			this.endpoint = URI.create(endpoint);
			this.bearer = (bearer == null || bearer.isBlank()) ? null : bearer.strip();
			this.echoes = tau.SecretEchoes.of("token", this.bearer);
		}

		private HttpRequest.Builder request() {
			HttpRequest.Builder b = HttpRequest.newBuilder(endpoint).timeout(answer)
				.header("Accept", "application/json, text/event-stream").header("Content-Type", "application/json")
				.header("MCP-Protocol-Version", PROTOCOL);
			if (bearer != null) b.header("Authorization", "Bearer " + bearer);
			if (sessionId != null) b.header("Mcp-Session-Id", sessionId);
			return b;
		}

		ACell call(String method, ACell params) throws IOException, InterruptedException, Failure {
			int id = next++;
			AMap<AString, ACell> msg = Maps.of("jsonrpc", "2.0", "id", id, "method", method, "params", params);
			HttpResponse<InputStream> r = client.send(request().POST(body(msg)).build(),
				HttpResponse.BodyHandlers.ofInputStream());
			int status = r.statusCode();
			String body;
			try (InputStream in = r.body()) {
				body = new String(in.readNBytes(MAX_BODY), StandardCharsets.UTF_8);
			}
			if (status == 401) throw new Failure(Outcome.REFUSED);
			if (status == 403) throw new Failure(Outcome.FORBIDDEN);
			if (status >= 300 && status < 400) throw new Failure(Outcome.MOVED);
			if (status != 200) throw new Failure(Outcome.NOT_MCP);
			Optional<String> sid = r.headers().firstValue("Mcp-Session-Id");
			if (sid.isPresent() && sessionId == null) sessionId = sid.get();
			String type = r.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
			ACell reply = type.startsWith("text/event-stream") ? fromEvents(body, id)
				: type.startsWith("application/json") ? parse(body) : null;
			if (reply == null || !"2.0".equals(text(RT.getIn(reply, "jsonrpc")))) throw new Failure(Outcome.NOT_MCP);
			ACell result = RT.getIn(reply, "result");
			if (result == null) throw new Failure(Outcome.NOT_MCP);
			return echoes.clean(result);
		}

		void notify(String method) throws IOException, InterruptedException {
			AMap<AString, ACell> msg = Maps.of("jsonrpc", "2.0", "method", method);
			client.send(request().POST(body(msg)).build(), HttpResponse.BodyHandlers.discarding());
		}

		/** Ends the session where the server gave one; a server that doesn't support it is no failure. */
		void close() {
			if (sessionId == null) return;
			try {
				client.send(request().DELETE().build(), HttpResponse.BodyHandlers.discarding());
			} catch (IOException e) {
				// best effort
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		private HttpRequest.BodyPublisher body(ACell msg) {
			return HttpRequest.BodyPublishers.ofString(JSON.print(msg).toString());
		}
	}

	/** The JSON-RPC answer with id {@code id} in an event stream's data lines, or null. */
	static ACell fromEvents(String body, int id) {
		StringBuilder data = new StringBuilder();
		for (String line : (body + "\n\n").split("\r?\n", -1)) {
			if (line.startsWith("data:")) {
				data.append(line.substring(5).strip());
			} else if (line.isEmpty() && data.length() > 0) {
				ACell msg = parse(data.toString());
				data.setLength(0);
				ACell got = RT.getIn(msg, "id");
				if (got != null && got.toString().equals(Integer.toString(id))) return msg;
			}
		}
		return null;
	}

	private static ACell parse(String s) {
		try {
			return JSON.parse(s);
		} catch (RuntimeException e) {
			return null;
		}
	}
}
