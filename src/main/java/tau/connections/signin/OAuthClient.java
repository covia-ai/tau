package tau.connections.signin;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

import tau.connections.signin.SignInException.Failure;

/**
 * The calls Tau makes to an authorisation server: register itself as a
 * client (RFC 7591), trade a code for tokens, refresh, and revoke (RFC 7009).
 * Each is one request over {@link OAuthHttp}; none is a venue job, so no
 * token, code or client secret is ever in a job record.
 */
final class OAuthClient {

	/** The name Tau registers under. */
	static final String CLIENT_NAME = "Tau";

	private final OAuthHttp http;
	private final LongSupplier clock;

	OAuthClient(OAuthHttp http, LongSupplier clock) {
		this.http = http;
		this.clock = clock;
	}

	/** A client Tau signs in as: its id, its secret when it has one, and how it proves itself at the token endpoint. */
	record Client(String id, String secret, String authMethod) {
		@Override
		public String toString() {
			return "Client[" + id + (secret == null ? "" : ", secret") + "]";
		}
	}

	/** Tokens from one exchange or refresh; {@code expiresAt} in epoch milliseconds, null when the server didn't say. */
	record TokenSet(String access, String refresh, Long expiresAt, String scope) {
		@Override
		public String toString() {
			return "TokenSet[" + (refresh == null ? "" : "refresh, ") + "expires " + expiresAt + "]";
		}
	}

	/** Registers Tau as a native, public client with exactly {@code redirectUri}. */
	Client register(Discovery.AuthServer as, String redirectUri) throws SignInException {
		if (!as.registers()) throw new SignInException(Failure.NEEDS_CLIENT);
		String body = "{\"client_name\":\"" + CLIENT_NAME + "\",\"redirect_uris\":[\"" + redirectUri + "\"],"
			+ "\"grant_types\":[\"authorization_code\",\"refresh_token\"],\"response_types\":[\"code\"],"
			+ "\"token_endpoint_auth_method\":\"none\",\"application_type\":\"native\"}";
		OAuthHttp.Answer a = http.postJson(as.registrationEndpoint(), body);
		if (!a.ok() || a.str("client_id") == null) {
			throw new SignInException(a.status() >= 500 ? Failure.PROVIDER_ERROR : Failure.CLIENT_REJECTED, "registration");
		}
		String secret = a.str("client_secret");
		String method = a.str("token_endpoint_auth_method");
		if (method == null) method = (secret == null) ? "none" : "client_secret_basic";
		return new Client(a.str("client_id"), secret, method);
	}

	/** The address the browser opens to sign in. */
	static URI authorizeUrl(Discovery.AuthServer as, Client client, String redirectUri, Pkce pkce, List<String> scopes,
		boolean sendResource, Map<String, String> extra) {
		Map<String, String> q = new LinkedHashMap<>();
		q.put("response_type", "code");
		q.put("client_id", client.id());
		q.put("redirect_uri", redirectUri);
		q.put("code_challenge", pkce.challenge());
		q.put("code_challenge_method", "S256");
		q.put("state", pkce.state());
		if (!scopes.isEmpty()) q.put("scope", String.join(" ", scopes));
		if (sendResource && as.resource() != null) q.put("resource", as.resource());
		q.putAll(extra);
		String base = as.authorizationEndpoint().toString();
		return URI.create(base + (base.contains("?") ? "&" : "?") + OAuthHttp.form(q));
	}

	/** Trades {@code code} for tokens. */
	TokenSet exchange(URI tokenEndpoint, Client client, String code, String verifier, String redirectUri, String resource)
		throws SignInException {
		Map<String, String> f = new LinkedHashMap<>();
		f.put("grant_type", "authorization_code");
		f.put("code", code);
		f.put("redirect_uri", redirectUri);
		f.put("code_verifier", verifier);
		f.put("resource", resource);
		return tokens(tokenEndpoint, client, f, null, false);
	}

	/** Refreshes with {@code refreshToken}; the answer keeps it when the server didn't rotate it. */
	TokenSet refresh(URI tokenEndpoint, Client client, String refreshToken, String resource) throws SignInException {
		Map<String, String> f = new LinkedHashMap<>();
		f.put("grant_type", "refresh_token");
		f.put("refresh_token", refreshToken);
		f.put("resource", resource);
		return tokens(tokenEndpoint, client, f, refreshToken, true);
	}

	/** Asks the server to forget {@code token}; true when it said so. Never throws for an answer it didn't like. */
	boolean revoke(URI revocationEndpoint, Client client, String token, String hint) {
		if (revocationEndpoint == null || token == null) return false;
		Map<String, String> f = new LinkedHashMap<>();
		f.put("token", token);
		f.put("token_type_hint", hint);
		try {
			return post(revocationEndpoint, client, f).ok();
		} catch (SignInException e) {
			return false;
		}
	}

	private TokenSet tokens(URI endpoint, Client client, Map<String, String> f, String keepRefresh, boolean refreshing)
		throws SignInException {
		OAuthHttp.Answer a = post(endpoint, client, f);
		if (!a.ok()) {
			String error = a.str("error");
			if ("invalid_client".equals(error) || "unauthorized_client".equals(error)) {
				throw new SignInException(Failure.CLIENT_REJECTED, error);
			}
			if ("invalid_grant".equals(error)) {
				throw new SignInException(refreshing ? Failure.SIGNED_OUT : Failure.BAD_REDIRECT, error);
			}
			if (a.status() == 401) throw new SignInException(Failure.CLIENT_REJECTED, "401");
			throw new SignInException(Failure.PROVIDER_ERROR, "status " + a.status());
		}
		String access = a.str("access_token");
		String type = a.str("token_type");
		if (access == null || access.isBlank() || access.length() > 16384
			|| (type != null && !"bearer".equals(type.toLowerCase(Locale.ROOT)))) {
			throw new SignInException(Failure.PROVIDER_ERROR, "no bearer token");
		}
		Long in = OAuthHttp.lng(a.json(), "expires_in");
		Long at = (in == null || in <= 0) ? null : clock.getAsLong() + in * 1000;
		String refresh = a.str("refresh_token");
		return new TokenSet(access, (refresh == null || refresh.isBlank()) ? keepRefresh : refresh, at, a.str("scope"));
	}

	private OAuthHttp.Answer post(URI endpoint, Client client, Map<String, String> form) throws SignInException {
		Map<String, String> f = new LinkedHashMap<>(form);
		String basic = null;
		if (client.secret() == null || "none".equals(client.authMethod())) {
			f.put("client_id", client.id());
		} else if ("client_secret_post".equals(client.authMethod())) {
			f.put("client_id", client.id());
			f.put("client_secret", client.secret());
		} else {
			basic = Base64.getEncoder().encodeToString((OAuthHttp.enc(client.id()) + ":" + OAuthHttp.enc(client.secret()))
				.getBytes(StandardCharsets.UTF_8));
		}
		return http.postForm(endpoint, f, basic);
	}
}
