package tau.connections;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.prim.CVMBool;
import convex.core.util.JSON;

/**
 * A platform's <b>Test</b>: one read-only call, made by Tau itself (not by
 * the agent, not as a job), that says whether a connection works, which
 * account it is, and where the platform says so, what the token can do.
 *
 * <p>The call is strict. It goes over HTTPS only, to the catalogue's host for
 * the platform (or the owner's site under the platform's own suffix), and
 * nowhere else; a redirect is never followed, since following one would send
 * the token to whatever address the reply named; timeouts are short. A
 * failure is said in plain words with what to do, and never quotes the
 * token, the request, its headers or its address (Telegram carries its token
 * in the path). Headless tests reach a stub server through a package-private
 * route applied after those checks, so nothing in the app can loosen them.</p>
 */
public final class PlatformTest {

	/** How a test went. */
	public enum Outcome {
		/** The platform accepted the token. */
		CONNECTED,
		/** Nothing is stored under the platform's secret names. */
		NOT_CONNECTED,
		/** No answer: offline, the name didn't resolve, or it timed out. */
		UNREACHABLE,
		/** 401, or the platform's own word for a bad token: wrong, expired or revoked. */
		INVALID,
		/** 403, or the platform's word for a missing scope. */
		MISSING_PERMISSION,
		/** A site platform that answered 404, or a site Tau doesn't know. */
		WRONG_SITE,
		/** The platform answered with a redirect, which Tau never follows. */
		REDIRECTED,
		/** Tau refused to send it: the address isn't the platform's own, or isn't HTTPS. */
		REFUSED,
		/** Busy, down, or an answer Tau couldn't read. */
		FAILED,
		/** The platform has no Test (a sign-in platform, or one set up on its own tab). */
		UNSUPPORTED
	}

	/**
	 * A test's answer, in words for the card: {@code headline} says what
	 * happened, {@code fix} what to do (null when nothing), {@code link} where
	 * to do it, {@code abilities} what the token can do where the platform
	 * says, {@code expires} when it stops working.
	 */
	public record Result(Outcome outcome, String account, String headline, String fix, String link, String abilities,
			String expires) {

		public boolean ok() {
			return outcome == Outcome.CONNECTED;
		}

		/** The card's status chip: who it is connected as, or that it needs a look. */
		public String chip() {
			if (ok()) return (account != null) ? "Connected as " + account : "Connected";
			return (outcome == Outcome.NOT_CONNECTED) ? null : "Check this";
		}

		/** Everything the card shows under its name, one sentence after another. */
		public String words() {
			StringBuilder b = new StringBuilder(headline);
			if (abilities != null) b.append(' ').append(abilities);
			if (expires != null) b.append(' ').append(expires);
			if (fix != null) b.append(' ').append(fix);
			return b.toString();
		}

		static Result of(Outcome o, String headline, String fix, String link) {
			return new Result(o, null, headline, fix, link, null, null);
		}
	}

	static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
	static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
	/** The most of an answer Tau reads; a longer one is no check Tau can judge. */
	static final int MAX_BODY = 1 << 20;
	/** The longest account name shown; a platform's reply is untrusted. */
	private static final int ACCOUNT_MAX = 60;

	/** The test the app runs: HTTPS to the platform's own host, nothing rerouted. */
	public static final PlatformTest STRICT = new PlatformTest(client(), UnaryOperator.identity());

	private final HttpClient http;
	/** Where an already-checked address is sent: itself in the app, a local stub in tests. */
	private final UnaryOperator<URI> route;
	/** The time for the whole answer, headers and body. */
	private final Duration timeout;

	PlatformTest(HttpClient http, UnaryOperator<URI> route) {
		this(http, route, REQUEST_TIMEOUT);
	}

	/** With a time for the whole answer other than {@link #REQUEST_TIMEOUT}: for tests. */
	PlatformTest(HttpClient http, UnaryOperator<URI> route, Duration timeout) {
		this.http = http;
		this.route = route;
		this.timeout = timeout;
	}

	/** An HTTP client that never follows a redirect and gives up connecting after a few seconds. */
	static HttpClient client() {
		return HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(CONNECT_TIMEOUT).build();
	}

	/**
	 * Tests {@code p} with the secrets stored for it ({@code stored}, by name;
	 * only those present) at {@code siteHost} for a site platform (null
	 * otherwise). Blocks for up to the timeouts: call it off the event thread.
	 */
	public Result run(Platform p, Map<String, String> stored, String siteHost) {
		Platform.Test t = p.test();
		if (t == null) return Result.of(Outcome.UNSUPPORTED, p.name() + " has no test.", null, null);
		boolean any = p.secretNames().stream().anyMatch(stored::containsKey);
		if (!any || !stored.keySet().containsAll(p.namedInTest())) {
			return Result.of(Outcome.NOT_CONNECTED, "Not connected yet.", null, null);
		}
		String host = p.siteBased() ? siteHost : p.host();
		if (p.siteBased() && host == null) {
			return Result.of(Outcome.WRONG_SITE, "Tau doesn't know which " + p.name() + " site this token is for.",
				"Use Replace token… and give your site.", null);
		}
		if (!p.allowsHost(host)) return refused(p);
		URI uri;
		try {
			String path = p.withSecrets(t.path(), stored);
			if (!path.startsWith("/") || path.startsWith("//") || path.contains("@") || path.contains("\\")
				|| path.contains("#")) return refused(p);
			uri = new URI("https://" + host + path);
		} catch (URISyntaxException | IllegalArgumentException e) {
			return refused(p);
		}
		if (!"https".equals(uri.getScheme()) || !host.equalsIgnoreCase(uri.getHost()) || uri.getPort() != -1
			|| uri.getRawUserInfo() != null) return refused(p);

		HttpRequest.Builder req = HttpRequest.newBuilder(route.apply(uri)).timeout(timeout)
			.header("User-Agent", "Tau");
		try {
			for (Map.Entry<String, String> h : t.headers().entrySet()) {
				req.header(h.getKey(), p.withSecrets(h.getValue(), stored));
			}
		} catch (IllegalArgumentException e) {
			return Result.of(Outcome.NOT_CONNECTED, "Not connected yet.", null, null);
		}
		if ("POST".equals(t.method())) {
			req.POST(HttpRequest.BodyPublishers.ofString(t.body() == null ? "" : t.body()));
		} else {
			req.GET();
		}

		HttpResponse<byte[]> res;
		try {
			// The whole answer within the time, and no more of it than Tau reads (one byte over says too much).
			res = WholeAnswer.send(http, req.build(), MAX_BODY + 1, timeout);
		} catch (HttpTimeoutException e) {
			return Result.of(Outcome.UNREACHABLE, p.name() + " took too long to answer.", "Try again later.", null);
		} catch (IOException e) {
			// Never the exception's message: it can carry the address, and Telegram's has the token in it.
			return Result.of(Outcome.UNREACHABLE, "Couldn't reach " + p.name() + ".",
				"Check your internet connection, then test again.", null);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return Result.of(Outcome.UNREACHABLE, "The test was stopped before " + p.name() + " answered.", null, null);
		}
		return judge(p, stored, host, res);
	}

	private static Result refused(Platform p) {
		return Result.of(Outcome.REFUSED, "Tau didn't send the test: that address isn't " + p.name() + "'s own.",
			"Connect again from the card.", null);
	}

	/** What the platform's answer means. */
	static Result judge(Platform p, Map<String, String> stored, String host, HttpResponse<byte[]> res) {
		Platform.Test t = p.test();
		int code = res.statusCode();
		String renew = p.tokenUrl();
		if (code >= 300 && code < 400) {
			return Result.of(Outcome.REDIRECTED, p.name() + " tried to send the test somewhere else, so Tau stopped.",
				"Tau never follows a redirect with your token." + (p.siteBased() ? " Check the site address." : ""), null);
		}
		if (code == 401) return invalid(p, renew);
		if (code == 403) return missing(p, needed(res, null), renew);
		if (code == 404) {
			if (p.siteBased()) {
				return Result.of(Outcome.WRONG_SITE, p.name() + " couldn't find the site " + host + ".",
					"Check the address, then use Replace token… to give the right one.", null);
			}
			// A token in the path that the platform doesn't know reads as not found.
			if (t.path().contains("{secret")) return invalid(p, renew);
			return Result.of(Outcome.FAILED, p.name() + " didn't recognise Tau's check.", "Try again later.", null);
		}
		if (code == 429) return Result.of(Outcome.FAILED, p.name() + " is busy just now.", "Try again in a minute.", null);
		if (code >= 500) return Result.of(Outcome.FAILED, p.name() + " is having trouble just now.", "Try again later.", null);
		if (code < 200 || code >= 300) {
			return Result.of(Outcome.FAILED, p.name() + " didn't accept the check.", "Try again later.", null);
		}

		if (res.body().length > MAX_BODY) {
			return Result.of(Outcome.FAILED, p.name() + " sent more than Tau reads for a check.", "Try again later.", null);
		}
		ACell body;
		try {
			String text = new String(res.body(), StandardCharsets.UTF_8);
			body = (text == null || text.isBlank()) ? null : JSON.parse(text);
		} catch (RuntimeException e) {
			body = null;
		}
		if (t.ok() != null) {
			ACell ok = pointer(body, t.ok());
			if (!(ok instanceof CVMBool b && b.booleanValue())) {
				String error = (t.error() == null) ? null : text(pointer(body, t.error()));
				if (error != null && (error.equals("missing_scope") || error.equals("not_allowed_token_type"))) {
					return missing(p, needed(res, text(pointer(body, "/needed"))), renew);
				}
				if (error != null && !error.equals("invalid_auth") && !error.equals("not_authed")
					&& !error.equals("token_revoked") && !error.equals("token_expired") && !error.equals("account_inactive")) {
					return Result.of(Outcome.FAILED, p.name() + " didn't accept the check.", "Try again later.", null);
				}
				return invalid(p, renew);
			}
		}
		String account = null;
		for (String ptr : t.account()) {
			account = clean(text(pointer(body, ptr)));
			if (account != null) break;
		}
		if (account != null && t.accountPrefix() != null) account = t.accountPrefix() + account;
		return new Result(Outcome.CONNECTED, account,
			(account != null) ? "Connected as " + account + "." : "Connected: " + p.name() + " accepted the key.",
			null, null, abilities(p, stored, res, body), expires(t, res));
	}

	private static Result invalid(Platform p, String renew) {
		return Result.of(Outcome.INVALID, p.name() + " didn't accept this token: it is wrong, expired or revoked.",
			p.createsTokens() ? "Create a new one, then use Replace token…."
				: "If you have another that works, use Replace token….", renew);
	}

	private static Result missing(Platform p, String needed, String renew) {
		return Result.of(Outcome.MISSING_PERMISSION, p.name() + " accepted the token, but it is missing a permission"
			+ ((needed != null) ? " (" + needed + ")." : "."),
			p.createsTokens() ? "Give the token that permission, or create one that has it."
				: "Give the token's account that permission.", renew);
	}

	/** The permission a refusal names, where the platform says: Slack's {@code needed}, GitHub's accepted-permissions header. */
	private static String needed(HttpResponse<?> res, String fromBody) {
		String n = clean(fromBody);
		if (n == null) n = clean(res.headers().firstValue("X-Accepted-GitHub-Permissions").orElse(null));
		if (n == null) n = clean(res.headers().firstValue("X-Accepted-OAuth-Scopes").orElse(null));
		return n;
	}

	/** What the token can do, in words, where the platform reports its scopes, or the key's own prefix warns. */
	static String abilities(Platform p, Map<String, String> stored, HttpResponse<?> res, ACell body) {
		Platform.Test t = p.test();
		String first = null;
		for (String n : p.secretNames()) {
			if (stored.containsKey(n)) {
				first = stored.get(n);
				break;
			}
		}
		if (first != null) {
			for (Map.Entry<String, String> w : t.warnPrefixes().entrySet()) {
				if (first.startsWith(w.getKey())) return w.getValue();
			}
		}
		List<String> scopes = new ArrayList<>();
		if (t.scopesHeader() != null) {
			res.headers().firstValue(t.scopesHeader()).ifPresent(v -> {
				for (String s : v.split(",")) if (!s.isBlank()) scopes.add(s.strip());
			});
			if (res.headers().firstValue(t.scopesHeader()).isEmpty()) return null;
		}
		if (t.scopesPointer() != null && pointer(body, t.scopesPointer()) instanceof AVector<?> v) {
			for (long i = 0; i < v.count(); i++) scopes.add(String.valueOf(v.get(i)));
		}
		if (scopes.isEmpty()) return (t.scopesHeader() != null) ? "This token has no scopes, so it can only read public data." : null;
		for (String s : scopes) {
			if (writes(s, t.writeScopes())) return "This token can make changes: " + t.writeWords() + ".";
		}
		return "This token can only read.";
	}

	/** Whether scope {@code s} is one of {@code patterns}: exact, {@code prefix*} or {@code *suffix}. */
	static boolean writes(String s, List<String> patterns) {
		for (String pat : patterns) {
			if (pat.endsWith("*") && s.startsWith(pat.substring(0, pat.length() - 1))) return true;
			if (pat.startsWith("*") && s.endsWith(pat.substring(1))) return true;
			if (pat.equals(s)) return true;
		}
		return false;
	}

	/** When the token stops working, where the platform says (GitHub's fine-grained tokens). */
	static String expires(Platform.Test t, HttpResponse<?> res) {
		if (t.expiryHeader() == null) return null;
		String v = res.headers().firstValue(t.expiryHeader()).orElse(null);
		if (v == null || v.length() < 10) return null;
		try {
			LocalDate d = LocalDate.parse(v.substring(0, 10));
			return "It expires on " + d.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)) + ".";
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** The value at JSON pointer {@code ptr} ({@code /a/0/b}) in {@code body}, or null. */
	static ACell pointer(ACell body, String ptr) {
		ACell at = body;
		for (String part : ptr.substring(1).split("/")) {
			if (at == null) return null;
			if (at instanceof AVector<?> v) {
				try {
					int i = Integer.parseInt(part);
					at = (i >= 0 && i < v.count()) ? v.get(i) : null;
				} catch (NumberFormatException e) {
					return null;
				}
			} else {
				at = convex.core.lang.RT.getIn(at, part);
			}
		}
		return at;
	}

	private static String text(ACell c) {
		if (c == null) return null;
		return (c instanceof AString s) ? s.toString() : c.toString();
	}

	/** An untrusted name made safe to show: one line, no control characters, not too long; null when empty. */
	static String clean(String s) {
		if (s == null) return null;
		String out = s.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip().replaceAll("\\s+", " ");
		if (out.isEmpty()) return null;
		return (out.length() <= ACCOUNT_MAX) ? out : out.substring(0, ACCOUNT_MAX - 1) + "…";
	}
}
