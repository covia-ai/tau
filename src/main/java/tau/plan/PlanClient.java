package tau.plan;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import convex.auth.did.DID;
import convex.auth.jwt.JWT;
import convex.core.crypto.AKeyPair;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;

/**
 * Talks to the plan service (the wire contract is the service's docs/API.md).
 * Two kinds of call: signed with the Home's venue key (an EdDSA JWT bound to
 * the method, path, and body), and authorised by the plan key. Never called
 * when the plan is off or no plan is linked; never sends a message, a file, or
 * anything from the venue beyond the identity it signs as.
 */
public final class PlanClient {

	/** Who signs: the user's Agent ID and the Home's venue key pair. */
	public interface Signer {
		String userDid();

		AKeyPair keyPair();
	}

	/** A refusal or failure from the service: its HTTP status and plan code (null when it never answered). */
	public static final class Failure extends Exception {
		private static final long serialVersionUID = 1L;
		public final int status;
		public final String code;

		public Failure(int status, String code, String message) {
			super(message);
			this.status = status;
			this.code = code;
		}

		/** Whether the service could not be reached at all. */
		public boolean unreachable() {
			return status == 0;
		}
	}

	/** A sign-up started: the code and fingerprint both sides show, and the page to open. */
	public record Started(String code, String checkoutUrl, Instant expiresAt, String fingerprint) {
	}

	/** Where a sign-up stands: pending, active (with the key, once), expired, or unknown. */
	public record Link(String state, String planKey, PlanStatus plan) {
	}

	public static final String SCHEME = "TauSig ";
	private static final SecureRandom RANDOM = new SecureRandom();

	private final PlanSettings settings;
	private final Signer signer;
	private final HttpClient http;

	/** The time for each whole answer from the plan service, headers and body. */
	static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(20);
	/** The most of an answer Tau reads: the service's answers are a few hundred bytes. */
	static final int MAX_ANSWER = 1 << 20;

	private final Duration within;

	public PlanClient(PlanSettings settings, Signer signer) {
		this(settings, signer, ANSWER_TIMEOUT);
	}

	/** With a time for each whole answer other than {@link #ANSWER_TIMEOUT}: for tests. */
	PlanClient(PlanSettings settings, Signer signer, Duration within) {
		this.settings = settings;
		this.signer = signer;
		this.within = within;
		this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	}

	public Started start() throws Failure {
		Map<String, Object> m = signed("/v1/link/start", Map.of());
		return new Started(str(m, "code"), str(m, "checkoutUrl"), PlanStatus.time(m, "expiresAt"), str(m, "fingerprint"));
	}

	public Link linkStatus(String code) throws Failure {
		try {
			return link(signed("/v1/link/status", Map.of("code", code)));
		} catch (Failure f) {
			if (f.status == 404) return new Link("unknown", null, null);
			throw f;
		}
	}

	public Link restore() throws Failure {
		return link(signed("/v1/link/restore", Map.of()));
	}

	/**
	 * Asks for a new plan key. The key presented keeps working for a few
	 * minutes after (the service's overlap), then stops.
	 */
	public String rotate(String planKey) throws Failure {
		return str(call("POST", "/v1/key/rotate", Map.of(), true, planKey, true), "planKey");
	}

	public void unlink() throws Failure {
		signed("/v1/unlink", Map.of());
	}

	public PlanStatus status(String planKey) throws Failure {
		return PlanStatus.parse(raw("GET", "/v1/plan", null, false, planKey, false));
	}

	public PlanStatus settings(String planKey, Integer dailyLimitPercent, Boolean backgroundAllowed) throws Failure {
		Map<String, Object> body = new LinkedHashMap<>();
		if (dailyLimitPercent != null) body.put("dailyLimitPercent", dailyLimitPercent);
		if (backgroundAllowed != null) body.put("backgroundAllowed", backgroundAllowed);
		return PlanStatus.parse(raw("POST", "/v1/plan/settings", body, false, planKey, false));
	}

	/** A short-lived billing page from the payment provider (card, invoices, cancel). */
	public String portal() throws Failure {
		return str(signed("/v1/billing/portal", Map.of()), "url");
	}

	/** The plan's account page in the browser, valid for a few minutes. */
	public String accountLink() throws Failure {
		return str(signed("/v1/account/link", Map.of()), "url");
	}

	private Link link(Map<String, Object> m) {
		Object plan = m.get("plan");
		return new Link(str(m, "state"), str(m, "planKey"),
			plan == null ? null : PlanStatus.parse(convex.core.util.JSON.toString(plan)));
	}

	private Map<String, Object> signed(String path, Map<String, Object> body) throws Failure {
		return call("POST", path, body, true, null, false);
	}

	private Map<String, Object> call(String method, String path, Map<String, Object> body, boolean sign, String planKey,
			boolean keyHeader) throws Failure {
		return convex.core.util.JSON.jvm(raw(method, path, body, sign, planKey, keyHeader));
	}

	private String raw(String method, String path, Map<String, Object> body, boolean sign, String planKey,
			boolean keyHeader) throws Failure {
		byte[] bytes = body == null ? new byte[0] : convex.core.util.JSON.toString(body).getBytes(StandardCharsets.UTF_8);
		URI uri = URI.create(PlanSettings.trimmed(settings.url()) + path);
		HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(within).header("Content-Type", "application/json");
		if (sign) b.header("Authorization", sign(signer, method, uri.getPath(), bytes, Instant.now().getEpochSecond()));
		if (planKey != null) b.header(keyHeader ? "X-Plan-Key" : "Authorization", keyHeader ? planKey : "Bearer " + planKey);
		b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(bytes));
		HttpResponse<byte[]> answer;
		try {
			// The whole answer within the time, and no more of it than Tau reads (one byte over says too much).
			answer = tau.connections.WholeAnswer.send(http, b.build(), MAX_ANSWER + 1, within);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new Failure(0, null, "Interrupted");
		} catch (Exception e) {
			throw new Failure(0, null, "Can't reach the plan service");
		}
		if (answer.body().length > MAX_ANSWER) {
			throw new Failure(answer.statusCode(), null, "Plan service answered with more than Tau reads");
		}
		Answer r = new Answer(answer.statusCode(), new String(answer.body(), StandardCharsets.UTF_8));
		if (r.statusCode() / 100 != 2) {
			String code = null;
			try {
				Map<String, Object> err = PlanStatus.map(convex.core.util.JSON.<Map<String, Object>>jvm(r.body()).get("error"));
				code = str(err, "code");
			} catch (Exception ignored) {
				// not the error shape: the status alone says enough
			}
			throw new Failure(r.statusCode(), code, "Plan service answered HTTP " + r.statusCode());
		}
		return r.body();
	}

	/** A whole answer, read. */
	private record Answer(int statusCode, String body) {
	}

	/** The signed-call header (docs/API.md, "Authentication"). */
	public static String sign(Signer signer, String method, String path, byte[] body, long nowSeconds) {
		AKeyPair kp = signer.keyPair();
		byte[] nonce = new byte[16];
		RANDOM.nextBytes(nonce);
		AMap<AString, ACell> claims = Maps.of("iss", DID.forKey(kp.getAccountKey()).toString(), "sub", signer.userDid(),
			"aud", "tau-plan", "iat", nowSeconds, "exp", nowSeconds + 120,
			"jti", Base64.getUrlEncoder().withoutPadding().encodeToString(nonce), "htm", method, "htu", path,
			"bh", sha256(body));
		return SCHEME + JWT.signPublic(claims, kp);
	}

	static String sha256(byte[] b) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** The fingerprint the sign-up page shows beside the code: first eight hex digits of SHA-256 of the Agent ID. */
	public static String fingerprint(String userDid) {
		String h = sha256(userDid.getBytes(StandardCharsets.UTF_8)).substring(0, 8).toUpperCase(java.util.Locale.ROOT);
		return h.substring(0, 4) + "-" + h.substring(4);
	}

	static String str(Map<String, Object> m, String k) {
		Object v = m.get(k);
		return v == null ? null : v.toString();
	}
}
