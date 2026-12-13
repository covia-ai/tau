package tau.connections.signin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.util.JSON;

/**
 * Everything Tau keeps about one signed-in connection, sealed as a single
 * value beside the MCP servers' sealed tokens ({@link Secrets}) under {@link #secretName}:
 * the refresh token, the client and its secret, and the addresses Tau
 * refreshes and revokes at. The addresses live here, not in the workspace,
 * because the workspace is something an agent can write; if one could move
 * the token endpoint, the next refresh would post the refresh token and the
 * client secret wherever it pointed. The access token itself is not here:
 * it is in the bearer secrets the MCP servers tab's record names.
 *
 * <p>{@code toString} names no secret.</p>
 */
record Sealed(String id, String provider, String resourceUrl, String issuer, String authorizationEndpoint,
		String tokenEndpoint, String revocationEndpoint, String clientId, String clientSecret, String authMethod,
		int redirectPort, boolean sendResource, String resource, List<String> scopes, List<String> bearerSecrets,
		String refreshToken, Long expiresAt, Status status, String failure, long signedInAt, boolean registered) {

	/** Where a connection stands. */
	enum Status {
		/** Signed in; Tau keeps its token fresh. */
		CONNECTED,
		/** The provider ended the sign-in, or rejected the client: the owner must sign in again. */
		NEEDS_SIGN_IN
	}

	/** The prefix of every sealed connection's secret name. */
	static final String PREFIX = "OAUTH_";

	/** The secret name {@code id}'s connection is sealed under: {@code OAUTH_<ID>}. */
	static String secretName(String id) {
		return PREFIX + id.toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9_]", "_");
	}

	Sealed withTokens(String refresh, Long expires) {
		return new Sealed(id, provider, resourceUrl, issuer, authorizationEndpoint, tokenEndpoint, revocationEndpoint,
			clientId, clientSecret, authMethod, redirectPort, sendResource, resource, scopes, bearerSecrets, refresh, expires,
			Status.CONNECTED, null, signedInAt, registered);
	}

	Sealed needingSignIn(String why) {
		return new Sealed(id, provider, resourceUrl, issuer, authorizationEndpoint, tokenEndpoint, revocationEndpoint,
			clientId, clientSecret, authMethod, redirectPort, sendResource, resource, scopes, bearerSecrets, refreshToken,
			expiresAt, Status.NEEDS_SIGN_IN, why, signedInAt, registered);
	}

	/**
	 * As moved from an older install's secret store, where an agent could
	 * have written it: nothing it names is trusted as a place to send to, so
	 * it keeps no refresh token, revocation address, client secret or
	 * registration, and needs signing in again, which finds the addresses
	 * afresh from the server.
	 */
	Sealed movedFromVault() {
		return new Sealed(id, provider, resourceUrl, issuer, authorizationEndpoint, tokenEndpoint, null, clientId, null,
			authMethod, redirectPort, sendResource, resource, scopes, bearerSecrets, null, expiresAt, Status.NEEDS_SIGN_IN,
			SignInException.Failure.SIGNED_OUT.name(), signedInAt, false);
	}

	String toJson() {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("v", 1L);
		m.put("id", id);
		m.put("provider", provider);
		m.put("resourceUrl", resourceUrl);
		m.put("issuer", issuer);
		m.put("authorizationEndpoint", authorizationEndpoint);
		m.put("tokenEndpoint", tokenEndpoint);
		if (revocationEndpoint != null) m.put("revocationEndpoint", revocationEndpoint);
		m.put("clientId", clientId);
		if (clientSecret != null) m.put("clientSecret", clientSecret);
		m.put("authMethod", authMethod);
		m.put("redirectPort", (long) redirectPort);
		m.put("sendResource", sendResource);
		if (resource != null) m.put("resource", resource);
		m.put("scopes", new ArrayList<>(scopes));
		m.put("bearerSecrets", new ArrayList<>(bearerSecrets));
		if (refreshToken != null) m.put("refreshToken", refreshToken);
		if (expiresAt != null) m.put("expiresAt", expiresAt);
		m.put("status", status.name());
		if (failure != null) m.put("failure", failure);
		m.put("signedInAt", signedInAt);
		m.put("registered", registered);
		return JSON.toString(m);
	}

	/** The sealed record in {@code json}, or null when it isn't one. */
	static Sealed fromJson(String json) {
		if (json == null) return null;
		ACell c;
		try {
			c = JSON.parse(json);
		} catch (RuntimeException e) {
			return null;
		}
		if (!(c instanceof AMap<?, ?>)) return null;
		String id = OAuthHttp.str(c, "id");
		String token = OAuthHttp.str(c, "tokenEndpoint");
		String client = OAuthHttp.str(c, "clientId");
		if (id == null || token == null || client == null) return null;
		Status status;
		try {
			status = Status.valueOf(OAuthHttp.str(c, "status"));
		} catch (RuntimeException e) {
			status = Status.NEEDS_SIGN_IN;
		}
		Long port = OAuthHttp.lng(c, "redirectPort");
		Long signed = OAuthHttp.lng(c, "signedInAt");
		return new Sealed(id, OAuthHttp.str(c, "provider"), OAuthHttp.str(c, "resourceUrl"), OAuthHttp.str(c, "issuer"),
			OAuthHttp.str(c, "authorizationEndpoint"), token, OAuthHttp.str(c, "revocationEndpoint"), client,
			OAuthHttp.str(c, "clientSecret"), OAuthHttp.str(c, "authMethod"), (port == null) ? 0 : port.intValue(),
			bool(c, "sendResource"), OAuthHttp.str(c, "resource"), OAuthHttp.strings(c, "scopes"),
			OAuthHttp.strings(c, "bearerSecrets"), OAuthHttp.str(c, "refreshToken"), OAuthHttp.lng(c, "expiresAt"), status,
			OAuthHttp.str(c, "failure"), (signed == null) ? 0 : signed, bool(c, "registered"));
	}

	private static boolean bool(ACell c, String key) {
		return convex.core.data.prim.CVMBool.TRUE.equals(convex.core.lang.RT.getIn(c, key));
	}

	@Override
	public String toString() {
		return "Sealed[" + id + ", " + status + "]";
	}
}
