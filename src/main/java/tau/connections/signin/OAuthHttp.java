package tau.connections.signin;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.exception.ConfigurationException;
import covia.exception.InvalidInputException;
import covia.venue.Engine;
import tau.connections.signin.SignInException.Failure;

/**
 * Tau's own HTTP for signing in: metadata reads, token exchange, refresh,
 * registration and revocation. Every address is checked before anything is
 * sent: https only, no user part, no fragment, and in the app the venue's own
 * address guard, since a server's answers name the next addresses Tau sends
 * to and must not point it at this computer or the owner's network. A redirect is never
 * followed, since following one would send a code, a refresh token or a
 * client secret to whatever address the reply named. Nothing here logs a
 * request, a body or an address with its query.
 *
 * <p>Headless tests reach local stubs through {@link #route}, applied after
 * the checks, so nothing in the app can loosen them.</p>
 */
final class OAuthHttp {

	static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
	static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
	/** The most of an answer read: metadata and token answers are small. */
	static final int MAX_BODY = 256 * 1024;

	/**
	 * The app's: https to the address itself, nothing rerouted, and only to
	 * an address {@code engine}'s guard passes (not private or internal, not
	 * blocked by the operator).
	 */
	static OAuthHttp strict(Engine engine) {
		return new OAuthHttp(
			HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(CONNECT_TIMEOUT).build(),
			UnaryOperator.identity(), REQUEST_TIMEOUT, engine::requireSafeUrl);
	}

	private final HttpClient http;
	private final UnaryOperator<URI> route;
	private final Duration timeout;
	private final Consumer<String> guard;

	/** Without the venue's guard, reaching local stubs through {@code route}: for tests. */
	OAuthHttp(HttpClient http, UnaryOperator<URI> route) {
		this(http, route, REQUEST_TIMEOUT);
	}

	/** With a time for each whole answer other than {@link #REQUEST_TIMEOUT}: for tests. */
	OAuthHttp(HttpClient http, UnaryOperator<URI> route, Duration timeout) {
		this(http, route, timeout, url -> {});
	}

	/** {@code guard} refuses an address by throwing, as {@link Engine#requireSafeUrl(String)} does. */
	OAuthHttp(HttpClient http, UnaryOperator<URI> route, Duration timeout, Consumer<String> guard) {
		this.http = http;
		this.route = route;
		this.timeout = timeout;
		this.guard = guard;
	}

	/** An answer: its status, its body as JSON when it was JSON (else null), and one header Tau reads. */
	record Answer(int status, ACell json, String wwwAuthenticate) {
		boolean ok() {
			return status >= 200 && status < 300;
		}

		String str(String key) {
			return OAuthHttp.str(json, key);
		}
	}

	/**
	 * {@code url} as a URI Tau will send to: absolute https, a host, no user
	 * part and no fragment. Throws {@link SignInException} with
	 * {@link Failure#NOT_SUPPORTED} otherwise.
	 */
	static URI https(String url) throws SignInException {
		if (url == null) throw new SignInException(Failure.NOT_SUPPORTED, "no address");
		try {
			URI u = new URI(url.trim());
			if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null || u.getRawUserInfo() != null
				|| u.getRawFragment() != null) throw new SignInException(Failure.NOT_SUPPORTED, "not an https address");
			return u;
		} catch (java.net.URISyntaxException e) {
			throw new SignInException(Failure.NOT_SUPPORTED, "not an address");
		}
	}

	/** GETs {@code url} as JSON. */
	Answer get(URI url) throws SignInException {
		HttpRequest req = base(url).header("Accept", "application/json").GET().build();
		return send(req);
	}

	/** POSTs {@code form} to {@code url}, with HTTP Basic client credentials when {@code basic} is given. */
	Answer postForm(URI url, Map<String, String> form, String basic) throws SignInException {
		HttpRequest.Builder b = base(url).header("Accept", "application/json")
			.header("Content-Type", "application/x-www-form-urlencoded")
			.POST(HttpRequest.BodyPublishers.ofString(form(form)));
		if (basic != null) b.header("Authorization", "Basic " + basic);
		return send(b.build());
	}

	/** POSTs {@code json} to {@code url}. */
	Answer postJson(URI url, String json) throws SignInException {
		HttpRequest req = base(url).header("Accept", "application/json").header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(json)).build();
		return send(req);
	}

	/** A POST to an MCP endpoint that only asks it to begin, to read its challenge: no token is sent. */
	Answer probe(URI url) throws SignInException {
		String init = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":"
			+ "\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"Tau\",\"version\":\"1\"}}}";
		HttpRequest req = base(url).header("Accept", "application/json, text/event-stream")
			.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(init)).build();
		return send(req);
	}

	private HttpRequest.Builder base(URI url) throws SignInException {
		URI checked = https(url.toString());
		try {
			guard.accept(checked.toString());
		} catch (InvalidInputException | ConfigurationException e) {
			// A private, internal or blocked address, or a guard that cannot run: nothing is sent.
			throw new SignInException(Failure.NOT_SUPPORTED, "an address Tau does not send to");
		}
		return HttpRequest.newBuilder(route.apply(checked)).timeout(timeout).header("User-Agent", "Tau");
	}

	private Answer send(HttpRequest req) throws SignInException {
		HttpResponse<byte[]> res;
		try {
			// The whole answer within the time, and no more of it than could be parsed (one byte over says too much).
			res = tau.connections.WholeAnswer.send(http, req, MAX_BODY + 1, timeout);
		} catch (IOException e) {
			// Never the exception's message: it can carry the address.
			throw new SignInException(Failure.UNREACHABLE);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new SignInException(Failure.CANCELLED);
		}
		byte[] body = res.body();
		ACell json = null;
		String type = res.headers().firstValue("Content-Type").orElse("");
		if (body != null && body.length > 0 && body.length <= MAX_BODY && (type.contains("json") || type.isEmpty()
			|| looksJson(body))) {
			try {
				json = JSON.parse(new String(body, StandardCharsets.UTF_8));
			} catch (RuntimeException e) {
				json = null;
			}
		}
		return new Answer(res.statusCode(), (json instanceof AMap<?, ?>) ? json : null,
			res.headers().firstValue("WWW-Authenticate").orElse(null));
	}

	private static boolean looksJson(byte[] body) {
		for (byte b : body) {
			if (b == ' ' || b == '\n' || b == '\r' || b == '\t') continue;
			return b == '{';
		}
		return false;
	}

	static String form(Map<String, String> form) {
		StringBuilder b = new StringBuilder();
		for (Map.Entry<String, String> e : form.entrySet()) {
			if (e.getValue() == null) continue;
			if (b.length() > 0) b.append('&');
			b.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
		}
		return b.toString();
	}

	static String enc(String s) {
		return URLEncoder.encode(s, StandardCharsets.UTF_8);
	}

	/** The query of {@code q} as a map, first value of each name. */
	static Map<String, String> query(String q) {
		Map<String, String> out = new LinkedHashMap<>();
		if (q == null || q.isEmpty()) return out;
		for (String part : q.split("&")) {
			int eq = part.indexOf('=');
			String k = java.net.URLDecoder.decode(eq < 0 ? part : part.substring(0, eq), StandardCharsets.UTF_8);
			String v = (eq < 0) ? "" : java.net.URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
			out.putIfAbsent(k, v);
		}
		return out;
	}

	static String str(ACell json, String key) {
		ACell v = RT.getIn(json, key);
		return (v instanceof AString s) ? s.toString() : null;
	}

	static Long lng(ACell json, String key) {
		ACell v = RT.getIn(json, key);
		if (v instanceof convex.core.data.prim.AInteger i) return i.longValue();
		if (v instanceof convex.core.data.prim.ANumeric n) return (long) n.doubleValue();
		if (v instanceof AString s) {
			try {
				return Long.parseLong(s.toString().trim());
			} catch (NumberFormatException e) {
				return null;
			}
		}
		return null;
	}

	static List<String> strings(ACell json, String key) {
		List<String> out = new ArrayList<>();
		AVector<ACell> v = RT.ensureVector(RT.getIn(json, key));
		if (v == null) return out;
		for (ACell c : v) if (c instanceof AString s) out.add(s.toString());
		return out;
	}
}
