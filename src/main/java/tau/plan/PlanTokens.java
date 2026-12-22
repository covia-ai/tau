package tau.plan;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

import convex.auth.jwt.JWT;
import convex.core.crypto.AKeyPair;
import convex.core.crypto.util.Multikey;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMLong;

/**
 * Writes the identity tokens Tau signs in to the plan service with (the
 * service's docs/SIGN_IN.md). A token is a JWT signed with the Home's key: it
 * says who the user is, that it is for the plan service alone, the one thing
 * it may be used for (its scope), and when it stops working. Writing one makes
 * no network call.
 * <p>
 * A refusal the service sends says how to write a token it accepts. {@link
 * #learn} takes the service's time and its longest lifetime from one, so a
 * wrong clock on this computer does not matter. It never takes the audience or
 * the scope: a refusal naming others is not followed.
 */
final class PlanTokens {

	/** Included models, within the plan's limits. */
	static final String MODEL_USE = "model/use";
	/** The sign-up, the plan, its settings and billing. */
	static final String PLAN_MANAGE = "plan/manage";

	/** How long a {@link #PLAN_MANAGE} token lasts: one is written for each request. */
	static final Duration MANAGE_LIFETIME = Duration.ofMinutes(5);

	private final String audience;
	private final PlanClient.Signer signer;
	private final Clock clock;
	/** The service's time less this computer's. */
	private volatile Duration ahead = Duration.ZERO;
	/** The longest lifetime the service has said it takes, or null while it has not refused one. */
	private volatile Duration longest;

	PlanTokens(PlanSettings settings, PlanClient.Signer signer, Clock clock) {
		this.audience = audience(settings.url());
		this.signer = signer;
		this.clock = clock;
	}

	/**
	 * The plan service's DID, whom every token is addressed to: {@code did:web:}
	 * and the host of {@code url} in lower case, with a port that is not the
	 * scheme's own as {@code %3A<port>}. The service makes the same name from
	 * its public address.
	 */
	static String audience(String url) {
		URI u = URI.create(url.trim());
		String host = u.getHost().toLowerCase(Locale.ROOT);
		int usual = "http".equalsIgnoreCase(u.getScheme()) ? 80 : 443;
		return "did:web:" + host + (u.getPort() < 0 || u.getPort() == usual ? "" : "%3A" + u.getPort());
	}

	/** A token for {@code scope} that stops working after {@code lifetime}, or sooner if the service takes no longer one. */
	String write(String scope, Duration lifetime) {
		Duration most = longest;
		if (most != null && lifetime.compareTo(most) > 0) lifetime = most;
		AKeyPair kp = signer.keyPair();
		String user = signer.userDid();
		long now = now().getEpochSecond();
		AMap<AString, ACell> claims = Maps.of(JWT.SUB, user, JWT.ISS, user, JWT.AUD, audience, JWT.SCOPE, scope,
			JWT.IAT, now, JWT.EXP, now + lifetime.toSeconds());
		// Covia's own writer has no scope yet (covia#808): this is the call it makes.
		return JWT.signPublic(claims, kp, Strings.create(user + "#" + Multikey.encodePublicKey(kp.getAccountKey()))).toString();
	}

	/** The time at the service, as far as Tau knows it. */
	Instant now() {
		return clock.instant().plus(ahead);
	}

	/** How far the service's clock is ahead of this computer's. */
	Duration ahead() {
		return ahead;
	}

	/** Takes up a difference learnt in an earlier run. */
	void ahead(Duration difference) {
		ahead = difference;
	}

	/**
	 * Learns from a refusal how to write a token the service accepts. False
	 * when it says a new token would not help, or when it asks for another
	 * scope than {@code scope} or another audience than the plan service: a
	 * token for those is never written.
	 */
	boolean learn(Map<String, Object> refusal, String scope) {
		if (!Boolean.TRUE.equals(refusal.get("newTokenHelps"))) return false;
		if (!scope.equals(refusal.get("scope")) || !audience.equals(refusal.get("audience"))) return false;
		if (refusal.get("maxSeconds") instanceof Number n && n.longValue() > 0) longest = Duration.ofSeconds(n.longValue());
		Instant there = PlanStatus.time(refusal, "serverTime");
		if (there != null) {
			Duration d = Duration.between(clock.instant(), there);
			// A second or two is the answer's own journey, not the clock.
			ahead = d.abs().compareTo(Duration.ofSeconds(5)) < 0 ? Duration.ZERO : d;
		}
		return true;
	}

	/** When {@code token} was written and when it stops working; null for anything Tau did not write for this use. */
	Span span(String token, String scope) {
		if (token == null) return null;
		JWT jwt = JWT.parse(Strings.create(token));
		AMap<AString, ACell> c = jwt == null ? null : jwt.getClaims();
		if (c == null || !is(c, JWT.SUB, signer.userDid()) || !is(c, JWT.AUD, audience) || !is(c, JWT.SCOPE, scope)) return null;
		if (!(c.get(JWT.IAT) instanceof CVMLong from) || !(c.get(JWT.EXP) instanceof CVMLong to)) return null;
		return new Span(Instant.ofEpochSecond(from.longValue()), Instant.ofEpochSecond(to.longValue()));
	}

	private static boolean is(AMap<AString, ACell> claims, AString key, String value) {
		return Strings.create(value).equals(claims.get(key));
	}

	/** From when to when a token works. */
	record Span(Instant from, Instant to) {
		Duration lifetime() {
			return Duration.between(from, to);
		}

		/** Whether less than a quarter of it is left at {@code now}, or it was written later than {@code now}. */
		boolean ending(Instant now) {
			return now.isBefore(from) || Duration.between(now, to).multipliedBy(4).compareTo(lifetime()) < 0;
		}
	}
}
