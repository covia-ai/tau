package tau.plan;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import convex.auth.jwt.JWT;
import convex.core.crypto.AKeyPair;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;

/**
 * A plan service on loopback that answers as the wire contract says, counts
 * every request, and records what arrived, so a test can check both what Tau
 * sends and that it sends nothing at all. It checks each call's identity token
 * the way the service does (its docs/SIGN_IN.md), and refuses with the same
 * codes and facts.
 */
public final class PlanStub implements AutoCloseable {

	record Request(String method, String path, String token, String body) {
		/** The token's fields, once its signature has been checked. */
		AMap<AString, ACell> claims() {
			return JWT.verifyPublic(Strings.create(token));
		}
	}

	final HttpServer server;
	public final AtomicInteger count = new AtomicInteger();
	final List<Request> requests = new CopyOnWriteArrayList<>();
	/** Path → (status, body); a missing path answers 404. */
	final Map<String, Object[]> answers = new ConcurrentHashMap<>();

	/** The service's time, which this computer's clock may not agree with. */
	volatile Clock clock = Clock.systemUTC();
	/** The longest lifetime taken. */
	volatile long maxSeconds = 86400;
	/** Whether the connection is dropped once a request has arrived, with no answer. */
	volatile boolean cut;
	/** Whether every token is refused, however it is written. */
	volatile boolean refuseAll;
	/** What a refusal says the token must be addressed to; null for this service itself. */
	volatile String wantsAudience;

	public PlanStub() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", this::handle);
		server.start();
	}

	public String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	/** The headers of the last call, whatever its path. */
	public volatile com.sun.net.httpserver.Headers headers;

	public void answer(String path, int status, String body) {
		answers.put(path, new Object[] { status, body });
	}

	/** Refuses every token from now on, however it is written. */
	public void refuseAll(boolean refuse) {
		refuseAll = refuse;
	}

	private void handle(HttpExchange x) throws IOException {
		count.incrementAndGet();
		headers = x.getRequestHeaders();
		String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		String path = x.getRequestURI().getPath();
		String auth = x.getRequestHeaders().getFirst("Authorization");
		Request r = new Request(x.getRequestMethod(), path, auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null, body);
		requests.add(r);
		if (cut) {
			x.close();
			return;
		}
		Object[] a = refusal(r);
		if (a == null) a = answers.getOrDefault(path, new Object[] { 404, "{\"state\":\"unknown\"}" });
		byte[] out = ((String) a[1]).getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().set("Content-Type", "application/json");
		x.sendResponseHeaders((Integer) a[0], out.length);
		x.getResponseBody().write(out);
		x.close();
	}

	/** The scope a route needs. */
	static String scope(String path) {
		return path.equals("/v1/models") || path.equals("/v1/tau/chat/completions") ? "model/use" : "plan/manage";
	}

	/** The refusal of a call's token as the service words it, or null when it is accepted. */
	private Object[] refusal(Request r) {
		String audience = "did:web:127.0.0.1%3A" + server.getAddress().getPort();
		String scope = scope(r.path());
		long now = clock.instant().getEpochSecond();
		AMap<AString, ACell> c = r.token() == null ? null : r.claims();
		String code = null;
		if (r.token() == null) code = "plan_token_missing";
		else if (c == null || refuseAll) code = "plan_token_invalid";
		else if (seconds(c, "exp") < now - 60) code = "plan_token_expired";
		else if (seconds(c, "exp") > now + maxSeconds + 60) code = "plan_token_too_long";
		else if (wantsAudience != null || !audience.equals(String.valueOf(RT.getIn(c, "aud")))) code = "plan_token_wrong_audience";
		else if (!scope.equals(String.valueOf(RT.getIn(c, "scope")))) code = "plan_token_wrong_scope";
		if (code == null) return null;
		return new Object[] { code.equals("plan_token_wrong_scope") ? 403 : 401, """
			{"error":{"code":"%s","message":"%s: x","metadata":{"newTokenHelps":true,"audience":"%s","scope":"%s",
			 "maxSeconds":%d,"serverTime":"%s"}}}""".formatted(code, code, wantsAudience != null ? wantsAudience : audience, scope,
				maxSeconds, java.time.Instant.ofEpochSecond(now)) };
	}

	static long seconds(AMap<AString, ACell> claims, String field) {
		return ((convex.core.data.prim.CVMLong) RT.getIn(claims, field)).longValue();
	}

	@Override
	public void close() {
		server.stop(0);
	}

	public static String status(String state, int month) {
		return """
			{"planName":"Plan","status":"%s","cancelAtPeriodEnd":false,"periodEnd":"2027-02-01T00:00:00Z",
			 "graceUntil":null,"pausedReason":null,
			 "usage":{"monthPercent":%d,"dayPercent":10,"resetsAt":"2027-02-01T00:00:00Z",
			          "dayResetsAt":"2027-01-15T00:00:00Z","dailyLimitPercent":100},
			 "backgroundAllowed":true,
			 "models":[{"id":"anthropic/claude-sonnet-5.5","label":"Claude Sonnet 5.5","maker":"Anthropic","default":true}],
			 "lastRefusal":null,"fetchedAt":"2027-01-14T09:00:00Z"}""".formatted(state, month);
	}

	/** A Home to sign as. */
	public static PlanClient.Signer signer() {
		AKeyPair kp = AKeyPair.generate();
		String venue = convex.auth.did.DID.forKey(kp.getAccountKey()).toString();
		return new PlanClient.Signer() {
			public String userDid() {
				return venue + ":u:sam";
			}

			public AKeyPair keyPair() {
				return kp;
			}
		};
	}

	/** The stored token and the cache, in memory. */
	public static final class Memory implements PlanState.TokenStore, PlanState.Cache {
		public volatile String token;
		/** Whether storing a token fails, as a locked vault would. */
		public volatile boolean refuseStore;
		public final Map<String, String> cache = new ConcurrentHashMap<>();

		/** A computer already linked, whose last status was {@code status}. */
		public static Memory linked(String status) {
			Memory m = new Memory();
			m.cache.put("plan.linked", "true");
			m.cache.put("plan.status", status);
			return m;
		}

		public String read() {
			return token;
		}

		public boolean store(String t) {
			if (refuseStore) return false;
			token = t;
			return true;
		}

		public void delete() {
			token = null;
		}

		public String get(String k) {
			return cache.get(k);
		}

		public void set(String k, String v) {
			cache.put(k, v);
		}
	}
}
