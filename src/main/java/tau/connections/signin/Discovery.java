package tau.connections.signin;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import tau.connections.signin.SignInException.Failure;

/**
 * Finds where to sign in for a server, from what the server says about
 * itself: its protected resource metadata (RFC 9728, as the MCP authorisation
 * spec uses it), then its authorisation server's metadata (RFC 8414, or
 * OpenID discovery). A server with no resource metadata is taken to be its
 * own authorisation server, as earlier MCP servers are.
 *
 * <p>Everything a server says is untrusted: every address must be https,
 * the resource metadata must name the server it was fetched for, the
 * authorisation server's metadata must name the issuer it was fetched for,
 * and it must offer PKCE with S256. Anything else is refused as
 * {@link Failure#NOT_SUPPORTED}.</p>
 */
final class Discovery {

	private static final Pattern RESOURCE_METADATA = Pattern.compile("resource_metadata=\"([^\"]+)\"");
	private static final Pattern SCOPE = Pattern.compile("(?:^|[ ,])scope=\"([^\"]*)\"");

	private Discovery() {
	}

	/** Where and how to sign in for one server. */
	record AuthServer(String issuer, URI authorizationEndpoint, URI tokenEndpoint, URI registrationEndpoint,
			URI revocationEndpoint, List<String> scopesSupported, String resource, List<String> authMethods,
			List<String> challengeScopes) {

		/** Whether it registers clients itself (RFC 7591). */
		boolean registers() {
			return registrationEndpoint != null;
		}

		/**
		 * The scopes to ask for when the caller names none, as the MCP
		 * authorisation spec chooses them: those the server's 401 asked for,
		 * else every scope it lists; with {@code offline_access} added where
		 * it is offered, so the sign-in comes with a refresh token.
		 */
		List<String> defaultScopes() {
			List<String> out = new ArrayList<>(challengeScopes.isEmpty() ? scopesSupported : challengeScopes);
			if (scopesSupported.contains("offline_access") && !out.contains("offline_access")) out.add("offline_access");
			return List.copyOf(out);
		}

		AuthServer withChallenge(List<String> scopes) {
			return new AuthServer(issuer, authorizationEndpoint, tokenEndpoint, registrationEndpoint, revocationEndpoint,
				scopesSupported, resource, authMethods, List.copyOf(scopes));
		}
	}

	/** Discovers the sign-in for the server at {@code resourceUrl}. */
	static AuthServer forResource(OAuthHttp http, String resourceUrl) throws SignInException {
		URI resource = OAuthHttp.https(resourceUrl);
		List<String> challenge = new ArrayList<>();
		OAuthHttp.Answer prm = protectedResource(http, resource, challenge);
		String issuer;
		List<String> scopes = List.of();
		String resourceId = trim(resource.toString());
		if (prm != null) {
			String named = prm.str("resource");
			if (named != null && !trim(named).equals(resourceId)) {
				throw new SignInException(Failure.NOT_SUPPORTED, "resource metadata names another server");
			}
			List<String> servers = OAuthHttp.strings(prm.json(), "authorization_servers");
			if (servers.isEmpty()) throw new SignInException(Failure.NOT_SUPPORTED, "no authorisation server");
			issuer = servers.get(0);
			scopes = OAuthHttp.strings(prm.json(), "scopes_supported");
			if (named != null) resourceId = named;
		} else {
			issuer = resource.getScheme() + "://" + resource.getRawAuthority();
		}
		return authServer(http, issuer, scopes, resourceId).withChallenge(challenge);
	}

	/** The authorisation server {@code issuer}'s sign-in, for {@code resource}. */
	static AuthServer authServer(OAuthHttp http, String issuer, List<String> resourceScopes, String resource)
		throws SignInException {
		URI is = OAuthHttp.https(issuer);
		String origin = is.getScheme() + "://" + is.getRawAuthority();
		String path = trim(is.getRawPath() == null ? "" : is.getRawPath());
		List<String> tries = new ArrayList<>();
		tries.add(origin + "/.well-known/oauth-authorization-server" + path);
		tries.add(origin + "/.well-known/openid-configuration" + path);
		if (!path.isEmpty()) tries.add(origin + path + "/.well-known/openid-configuration");
		OAuthHttp.Answer meta = null;
		for (String t : tries) {
			OAuthHttp.Answer a = http.get(OAuthHttp.https(t));
			if (a.ok() && a.json() != null) {
				meta = a;
				break;
			}
		}
		if (meta == null) throw new SignInException(Failure.NOT_SUPPORTED, "no authorisation server metadata");
		String named = meta.str("issuer");
		if (named == null || !trim(named).equals(trim(issuer))) {
			throw new SignInException(Failure.NOT_SUPPORTED, "issuer doesn't match");
		}
		if (!OAuthHttp.strings(meta.json(), "code_challenge_methods_supported").contains("S256")) {
			throw new SignInException(Failure.NOT_SUPPORTED, "no PKCE with S256");
		}
		URI authorize = OAuthHttp.https(meta.str("authorization_endpoint"));
		URI token = OAuthHttp.https(meta.str("token_endpoint"));
		URI register = optional(meta.str("registration_endpoint"));
		URI revoke = optional(meta.str("revocation_endpoint"));
		List<String> asScopes = OAuthHttp.strings(meta.json(), "scopes_supported");
		List<String> scopes = new ArrayList<>(resourceScopes.isEmpty() ? asScopes : resourceScopes);
		// offline_access is the sign-in server's to offer, whatever the resource lists.
		if (asScopes.contains("offline_access") && !scopes.contains("offline_access")) scopes.add("offline_access");
		List<String> methods = OAuthHttp.strings(meta.json(), "token_endpoint_auth_methods_supported");
		return new AuthServer(trim(named), authorize, token, register, revoke, List.copyOf(scopes), resource, List.copyOf(methods),
			List.of());
	}

	/** The server's protected resource metadata, or null when it offers none. */
	private static OAuthHttp.Answer protectedResource(OAuthHttp http, URI resource, List<String> challengeScopes)
		throws SignInException {
		List<String> tries = new ArrayList<>();
		OAuthHttp.Answer challenge;
		try {
			challenge = http.probe(resource);
		} catch (SignInException e) {
			if (e.failure() == Failure.UNREACHABLE) throw e;
			challenge = null;
		}
		if (challenge != null && challenge.wwwAuthenticate() != null) {
			Matcher m = RESOURCE_METADATA.matcher(challenge.wwwAuthenticate());
			if (m.find()) tries.add(m.group(1));
			Matcher sc = SCOPE.matcher(challenge.wwwAuthenticate());
			if (sc.find()) for (String x : sc.group(1).trim().split("\\s+")) if (!x.isEmpty()) challengeScopes.add(x);
		}
		String origin = resource.getScheme() + "://" + resource.getRawAuthority();
		String path = trim(resource.getRawPath() == null ? "" : resource.getRawPath());
		if (!path.isEmpty()) tries.add(origin + "/.well-known/oauth-protected-resource" + path);
		tries.add(origin + "/.well-known/oauth-protected-resource");
		for (String t : tries) {
			OAuthHttp.Answer a = http.get(OAuthHttp.https(t));
			if (a.ok() && a.json() != null && !OAuthHttp.strings(a.json(), "authorization_servers").isEmpty()) return a;
		}
		return null;
	}

	private static URI optional(String url) throws SignInException {
		return (url == null || url.isBlank()) ? null : OAuthHttp.https(url);
	}

	/** {@code s} without a trailing slash, so {@code https://a/} and {@code https://a} name the same thing. */
	static String trim(String s) {
		String t = s.strip();
		while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
		return t;
	}
}
