package tau.plan;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

import convex.core.crypto.AKeyPair;

/**
 * Talks to the plan service (the wire contract is the service's docs/API.md).
 * Every call carries an identity token Tau writes for it ({@link PlanTokens}).
 * A refusal that says a new token would help is followed once: Tau writes
 * another the way it asks and sends the call again. Never called when the plan
 * is off or no plan is linked; never sends a message, a file, or anything from
 * the venue beyond the identity it signs as.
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
		/** What the service said with it ({@code error.metadata}): how to write a token it accepts, say. */
		final transient Map<String, Object> metadata;

		public Failure(int status, String code, String message) {
			this(status, code, message, Map.of());
		}

		Failure(int status, String code, String message, Map<String, Object> metadata) {
			super(message);
			this.status = status;
			this.code = code;
			this.metadata = metadata;
		}

		/** Whether the service could not be reached at all. */
		public boolean unreachable() {
			return status == 0;
		}

		/** Whether the service refused the identity token, not what it asked for. */
		public boolean tokenRefused() {
			return PlanRefusal.isToken(code);
		}
	}

	/** A sign-up started: the code and fingerprint both sides show, and the page to open. */
	public record Started(String code, String checkoutUrl, Instant expiresAt, String fingerprint) {
	}

	/** Where a sign-up stands: pending, active (with the plan), expired, or unknown. */
	public record Link(String state, PlanStatus plan) {
	}

	private final PlanSettings settings;
	private final PlanTokens tokens;
	private final HttpClient http;

	/** The time for each whole answer from the plan service, headers and body. */
	static final Duration ANSWER_TIMEOUT = Duration.ofSeconds(20);
	/** The most of an answer Tau reads: the service's answers are a few hundred bytes. */
	static final int MAX_ANSWER = 1 << 20;

	private final Duration within;

	public PlanClient(PlanSettings settings, Signer signer) {
		this(settings, signer, ANSWER_TIMEOUT, Clock.systemUTC());
	}

	/** With a time for each whole answer other than {@link #ANSWER_TIMEOUT}, and a clock of its own: for tests. */
	PlanClient(PlanSettings settings, Signer signer, Duration within, Clock clock) {
		this.settings = settings;
		this.tokens = new PlanTokens(settings, signer, clock);
		this.within = within;
		this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	}

	/** What writes the tokens these calls carry. */
	PlanTokens tokens() {
		return tokens;
	}

	public Started start() throws Failure {
		Map<String, Object> m = manage("/v1/link/start", Map.of());
		return new Started(str(m, "code"), str(m, "checkoutUrl"), PlanStatus.time(m, "expiresAt"), str(m, "fingerprint"));
	}

	public Link linkStatus(String code) throws Failure {
		try {
			Map<String, Object> m = manage("/v1/link/status", Map.of("code", code));
			Object plan = m.get("plan");
			return new Link(str(m, "state"), plan == null ? null : PlanStatus.parse(convex.core.util.JSON.toString(plan)));
		} catch (Failure f) {
			if (f.status == 404) return new Link("unknown", null);
			throw f;
		}
	}

	/** This identity's plan, ended or not; a 404 when it never had one. */
	public PlanStatus status() throws Failure {
		return PlanStatus.parse(managed("GET", "/v1/plan", null));
	}

	public PlanStatus settings(Integer dailyLimitPercent, Boolean backgroundAllowed) throws Failure {
		Map<String, Object> body = new LinkedHashMap<>();
		if (dailyLimitPercent != null) body.put("dailyLimitPercent", dailyLimitPercent);
		if (backgroundAllowed != null) body.put("backgroundAllowed", backgroundAllowed);
		return PlanStatus.parse(managed("POST", "/v1/plan/settings", body));
	}

	/** A short-lived billing page from the payment provider (card, invoices, cancel). */
	public String portal() throws Failure {
		return str(manage("/v1/billing/portal", Map.of()), "url");
	}

	/** The plan's account page in the browser, valid for a few minutes. */
	public String accountLink() throws Failure {
		return str(manage("/v1/account/link", Map.of()), "url");
	}

	/**
	 * A token for model calls that the service has just accepted: written for
	 * {@code lifetime}, and tried on the list of included models, which costs
	 * nothing.
	 */
	public String acceptedModelToken(Duration lifetime) throws Failure {
		String[] sent = new String[1];
		signedIn("GET", "/v1/models", null, PlanTokens.MODEL_USE, () -> sent[0] = tokens.write(PlanTokens.MODEL_USE, lifetime));
		return sent[0];
	}

	private Map<String, Object> manage(String path, Map<String, Object> body) throws Failure {
		return convex.core.util.JSON.jvm(managed("POST", path, body));
	}

	/** A call that manages the plan, with a token written for it alone. */
	private String managed(String method, String path, Map<String, Object> body) throws Failure {
		return signedIn(method, path, body, PlanTokens.PLAN_MANAGE,
			() -> tokens.write(PlanTokens.PLAN_MANAGE, PlanTokens.MANAGE_LIFETIME));
	}

	/** Sends a call with a token from {@code writer}; refused in a way a new token puts right, once more with another. */
	private String signedIn(String method, String path, Map<String, Object> body, String scope,
			java.util.function.Supplier<String> writer) throws Failure {
		try {
			return send(method, path, body, writer.get());
		} catch (Failure f) {
			if (!f.tokenRefused() || !tokens.learn(f.metadata, scope)) throw f;
			return send(method, path, body, writer.get());
		}
	}

	private String send(String method, String path, Map<String, Object> body, String token) throws Failure {
		HttpRequest request = HttpRequest.newBuilder(URI.create(PlanSettings.trimmed(settings.url()) + path)).timeout(within)
			.header("Content-Type", "application/json").header("Authorization", "Bearer " + token)
			.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(convex.core.util.JSON.toString(body)))
			.build();
		HttpResponse<byte[]> answer;
		try {
			// The whole answer within the time, and no more of it than Tau reads (one byte over says too much).
			answer = tau.connections.WholeAnswer.send(http, request, MAX_ANSWER + 1, within);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new Failure(0, null, "Interrupted");
		} catch (Exception e) {
			throw new Failure(0, null, "Can't reach the plan service");
		}
		int status = answer.statusCode();
		if (answer.body().length > MAX_ANSWER) throw new Failure(status, null, "Plan service answered with more than Tau reads");
		String text = new String(answer.body(), StandardCharsets.UTF_8);
		if (status / 100 == 2) return text;
		Map<String, Object> error = Map.of();
		try {
			error = PlanStatus.map(convex.core.util.JSON.<Map<String, Object>>jvm(text).get("error"));
		} catch (Exception ignored) {
			// not the error shape: the status alone says enough
		}
		String code = str(error, "code");
		throw new Failure(status, code, "Plan service answered HTTP " + status + (code == null ? "" : ", " + code),
			PlanStatus.map(error.get("metadata")));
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
