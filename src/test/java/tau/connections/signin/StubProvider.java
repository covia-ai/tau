package tau.connections.signin;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.UnaryOperator;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * A stand-in provider on 127.0.0.1: an MCP server at {@code /mcp} that wants
 * a bearer token, its protected resource metadata, and an authorisation
 * server (metadata, authorise, token, registration, revocation) that checks
 * PKCE, redirects and clients the way a real one does. Sign-in reaches it
 * through {@link #route()}, which sends {@code https://mcp.test} and
 * {@code https://auth.test} here; the venue reaches the MCP endpoint at
 * {@link #mcpUrl()} directly.
 *
 * <p>Every token it issues is unique and easy to search for, so a test can
 * look for them in logs, job records and diagnostics.</p>
 */
final class StubProvider implements AutoCloseable {

	static final String RESOURCE = "https://mcp.test/mcp";
	static final String ISSUER = "https://auth.test";

	final HttpServer server;
	final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

	// Switches a test sets.
	volatile boolean dcr = true;
	volatile boolean offerPrm = true;
	volatile boolean deny;
	volatile boolean rotate = true;
	volatile boolean refreshRevoked;
	volatile int tokenStatus; // a status the token endpoint answers with instead, 0 for none
	volatile long expiresIn = 3600;
	volatile String configuredClient, configuredSecret;
	volatile String challengeScope; // a scope the 401 asks for, null for none
	volatile boolean offerOffline; // offline_access in the sign-in server's scopes
	volatile Runnable onToken; // run as a token request arrives, before it is answered

	// What it saw.
	final List<Map<String, String>> authorizeRequests = new CopyOnWriteArrayList<>();
	final List<Map<String, String>> tokenRequests = new CopyOnWriteArrayList<>();
	final List<String> registrations = new CopyOnWriteArrayList<>();
	final List<String> revoked = new CopyOnWriteArrayList<>();
	final ConcurrentLinkedQueue<String> mcpAuth = new ConcurrentLinkedQueue<>();
	final List<String> issued = new CopyOnWriteArrayList<>();

	private final Map<String, String> clients = new ConcurrentHashMap<>(); // id -> redirect uri
	private final Set<String> forgotten = ConcurrentHashMap.newKeySet(); // registered clients it no longer knows
	private final Map<String, String[]> codes = new ConcurrentHashMap<>(); // code -> challenge, redirect, client
	private final Set<String> liveAccess = ConcurrentHashMap.newKeySet();
	private final Set<String> liveRefresh = ConcurrentHashMap.newKeySet();
	private final AtomicInteger n = new AtomicInteger();

	StubProvider() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", x -> {
			try {
				handle(x);
			} catch (Exception e) {
				reply(x, 500, "text/plain", "stub failed");
			} finally {
				x.close();
			}
		});
		server.start();
	}

	int port() {
		return server.getAddress().getPort();
	}

	/** The MCP endpoint as the venue reaches it. */
	String mcpUrl() {
		return "http://localhost:" + port() + "/mcp";
	}

	/** Sends https://mcp.test and https://auth.test here, keeping the path and query. */
	UnaryOperator<URI> route() {
		return u -> URI.create("http://127.0.0.1:" + port() + u.getRawPath() + (u.getRawQuery() == null ? "" : "?" + u.getRawQuery()));
	}

	OAuthHttp oauthHttp() {
		return new OAuthHttp(http, route());
	}

	/** A browser that follows the provider's page to its redirect and on to Tau's loopback, as a person signing in would. */
	SignIn.Browser browser() {
		return page -> {
			Thread.ofVirtual().start(() -> {
				try {
					HttpResponse<String> r = http.send(HttpRequest.newBuilder(route().apply(page)).GET().build(),
						HttpResponse.BodyHandlers.ofString());
					String to = r.headers().firstValue("Location").orElse(null);
					if (to != null) http.send(HttpRequest.newBuilder(URI.create(to)).GET().build(), HttpResponse.BodyHandlers.ofString());
				} catch (Exception e) {
					// The loopback may already be closed: that is what some tests want.
				}
			});
			return true;
		};
	}

	/** Makes every access token issued so far stop working, as an expiry would. */
	/** Forgets every client it registered, as a provider that drops stale registrations does. */
	void forgetClients() {
		forgotten.addAll(clients.keySet());
		clients.clear();
	}

	void expireAccess() {
		liveAccess.clear();
	}

	@Override
	public void close() {
		server.stop(0);
	}

	// ------------------------------------------------------------------

	private void handle(HttpExchange x) throws IOException {
		String path = x.getRequestURI().getRawPath();
		String method = x.getRequestMethod();
		switch (path) {
			case "/.well-known/oauth-protected-resource/mcp" -> {
				if (!offerPrm) {
					reply(x, 404, "text/plain", "no");
					return;
				}
				json(x, 200, "{\"resource\":\"" + RESOURCE + "\",\"authorization_servers\":[\"" + ISSUER + "\"],"
					+ "\"scopes_supported\":[\"read\",\"write\"]}");
			}
			case "/.well-known/oauth-authorization-server" -> json(x, 200, "{\"issuer\":\"" + (offerPrm ? ISSUER : "https://mcp.test")
				+ "\",\"authorization_endpoint\":\"" + ISSUER + "/authorize\",\"token_endpoint\":\"" + ISSUER + "/token\","
				+ (dcr ? "\"registration_endpoint\":\"" + ISSUER + "/register\"," : "")
				+ "\"revocation_endpoint\":\"" + ISSUER + "/revoke\",\"code_challenge_methods_supported\":[\"S256\"],"
				+ "\"token_endpoint_auth_methods_supported\":[\"client_secret_post\",\"none\"]"
				+ (offerOffline ? ",\"scopes_supported\":[\"read\",\"offline_access\"]" : "") + "}");
			case "/register" -> register(x);
			case "/authorize" -> authorize(x);
			case "/token" -> token(x);
			case "/revoke" -> {
				Map<String, String> f = OAuthHttp.query(body(x));
				revoked.add(f.get("token"));
				liveRefresh.remove(f.get("token"));
				liveAccess.remove(f.get("token"));
				reply(x, 200, "text/plain", "");
			}
			case "/mcp" -> mcp(x, method);
			default -> reply(x, 404, "text/plain", "not found");
		}
	}

	private void register(HttpExchange x) throws IOException {
		ACell req = JSON.parse(body(x));
		String redirect = OAuthHttp.strings(req, "redirect_uris").get(0);
		String id = "client-" + n.incrementAndGet();
		clients.put(id, redirect);
		registrations.add(redirect);
		json(x, 201, "{\"client_id\":\"" + id + "\",\"token_endpoint_auth_method\":\"none\"}");
	}

	private void authorize(HttpExchange x) throws IOException {
		Map<String, String> q = OAuthHttp.query(x.getRequestURI().getRawQuery());
		authorizeRequests.add(q);
		String client = q.get("client_id");
		String redirect = q.get("redirect_uri");
		boolean known = (client != null && client.equals(configuredClient)) || (redirect != null && redirect.equals(clients.get(client)));
		if (!known || !"S256".equals(q.get("code_challenge_method"))) {
			reply(x, 400, "text/plain", "bad request");
			return;
		}
		String state = OAuthHttp.enc(q.get("state"));
		if (deny) {
			redirect(x, redirect + "?error=access_denied&state=" + state);
			return;
		}
		String code = "code-" + UUID.randomUUID();
		codes.put(code, new String[] { q.get("code_challenge"), redirect, client });
		redirect(x, redirect + "?code=" + code + "&state=" + state);
	}

	private void token(HttpExchange x) throws IOException {
		Map<String, String> f = OAuthHttp.query(body(x));
		tokenRequests.add(f);
		Runnable hook = onToken;
		if (hook != null) hook.run();
		if (tokenStatus != 0) {
			reply(x, tokenStatus, "text/plain", "busy");
			return;
		}
		String client = f.get("client_id");
		if ((client != null && forgotten.contains(client))
			|| (client != null && client.equals(configuredClient) && !String.valueOf(configuredSecret).equals(f.get("client_secret")))) {
			json(x, 401, "{\"error\":\"invalid_client\"}");
			return;
		}
		if ("authorization_code".equals(f.get("grant_type"))) {
			String[] c = codes.remove(f.get("code")); // single use
			if (c == null || !c[1].equals(f.get("redirect_uri")) || !c[2].equals(client)
				|| f.get("code_verifier") == null || !Pkce.challenge(f.get("code_verifier")).equals(c[0])) {
				json(x, 400, "{\"error\":\"invalid_grant\"}");
				return;
			}
			issue(x, null);
		} else if ("refresh_token".equals(f.get("grant_type"))) {
			String rt = f.get("refresh_token");
			if (refreshRevoked || !liveRefresh.contains(rt)) {
				json(x, 400, "{\"error\":\"invalid_grant\"}");
				return;
			}
			issue(x, rotate ? null : rt);
		} else {
			json(x, 400, "{\"error\":\"unsupported_grant_type\"}");
		}
	}

	private void issue(HttpExchange x, String keepRefresh) throws IOException {
		String access = "stubaccess" + UUID.randomUUID().toString().replace("-", "");
		String refresh = (keepRefresh != null) ? keepRefresh : "stubrefresh" + UUID.randomUUID().toString().replace("-", "");
		liveAccess.add(access);
		liveRefresh.add(refresh);
		issued.add(access);
		issued.add(refresh);
		json(x, 200, "{\"access_token\":\"" + access + "\",\"token_type\":\"Bearer\",\"expires_in\":" + expiresIn
			+ ((keepRefresh == null) ? ",\"refresh_token\":\"" + refresh + "\"" : "") + ",\"scope\":\"read\"}");
	}

	private void mcp(HttpExchange x, String method) throws IOException {
		String auth = x.getRequestHeaders().getFirst("Authorization");
		mcpAuth.add(String.valueOf(auth));
		if ("GET".equals(method)) {
			reply(x, 405, "text/plain", "");
			return;
		}
		if ("DELETE".equals(method)) {
			reply(x, 200, "text/plain", "");
			return;
		}
		String token = (auth != null && auth.startsWith("Bearer ")) ? auth.substring(7) : null;
		if (token == null || !liveAccess.contains(token)) {
			x.getResponseHeaders().add("WWW-Authenticate",
				"Bearer resource_metadata=\"https://mcp.test/.well-known/oauth-protected-resource/mcp\""
					+ ((challengeScope == null) ? "" : ", scope=\"" + challengeScope + "\""));
			json(x, 401, "{\"error\":\"invalid_token\"}");
			return;
		}
		ACell req = JSON.parse(body(x));
		ACell id = RT.getIn(req, "id");
		String m = OAuthHttp.str(req, "method");
		if (id == null) {
			reply(x, 202, "text/plain", "");
			return;
		}
		String idJson = JSON.toString(id);
		String result = switch (String.valueOf(m)) {
			case "initialize" -> "{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{\"tools\":{}},"
				+ "\"serverInfo\":{\"name\":\"stub\",\"version\":\"1\"}}";
			case "tools/list" -> "{\"tools\":[{\"name\":\"whoami\",\"description\":\"Says it is signed in\","
				+ "\"inputSchema\":{\"type\":\"object\",\"properties\":{}},\"annotations\":{\"readOnlyHint\":true}}]}";
			case "tools/call" -> "{\"content\":[{\"type\":\"text\",\"text\":\"signed in\"}],\"isError\":false}";
			case "ping" -> "{}";
			default -> null;
		};
		if (result == null) {
			json(x, 200, "{\"jsonrpc\":\"2.0\",\"id\":" + idJson + ",\"error\":{\"code\":-32601,\"message\":\"no\"}}");
		} else {
			json(x, 200, "{\"jsonrpc\":\"2.0\",\"id\":" + idJson + ",\"result\":" + result + "}");
		}
	}

	/** The bearer tokens the MCP endpoint was sent, in order, without the scheme. */
	List<String> bearersSeen() {
		List<String> out = new ArrayList<>();
		for (String a : mcpAuth) if (a.startsWith("Bearer ")) out.add(a.substring(7));
		return out;
	}

	static String basicId(String header) {
		if (header == null || !header.startsWith("Basic ")) return null;
		String d = new String(Base64.getDecoder().decode(header.substring(6)), StandardCharsets.UTF_8);
		return d.substring(0, d.indexOf(':'));
	}

	private static String body(HttpExchange x) throws IOException {
		return new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
	}

	private static void redirect(HttpExchange x, String to) throws IOException {
		x.getResponseHeaders().add("Location", to);
		x.sendResponseHeaders(302, -1);
	}

	private static void json(HttpExchange x, int status, String body) throws IOException {
		reply(x, status, "application/json", body);
	}

	private static void reply(HttpExchange x, int status, String type, String body) throws IOException {
		byte[] b = body.getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().add("Content-Type", type);
		if (b.length == 0) {
			x.sendResponseHeaders(status, -1);
		} else {
			x.sendResponseHeaders(status, b.length);
			x.getResponseBody().write(b);
		}
	}
}
