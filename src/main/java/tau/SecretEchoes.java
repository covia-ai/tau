package tau;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.ASequence;
import convex.core.data.AString;
import convex.core.data.Strings;
import covia.exception.JobFailedException;
import covia.exception.ResponseException;

/**
 * Takes the owner's secrets out of what came back from a request Tau sent
 * with them. A site or MCP server that echoes its request headers would
 * otherwise put the live secret into the operation's output, and from there
 * into the job record, the model's input and the agent's transcript. Every
 * Tau operation that sends an owner secret (the MCP servers gateway and its
 * Test, the web gateway's search providers, Moltbook) passes the answer
 * through here before it is returned, kept, logged or shown, with each
 * secret it sent.
 *
 * <p>Each secret is found as sent, URL-encoded, and base64-encoded, alone
 * or inside any base64 run that decodes to text containing it (as
 * {@code user:secret} does for basic authentication), and replaced with
 * {@link #placeholder(String)}. A response that holds none comes back as the
 * same object.</p>
 */
public final class SecretEchoes {

	/** A run of base64 (either alphabet) long enough to hold a secret worth finding. */
	private static final Pattern BASE64_RUN = Pattern.compile("[A-Za-z0-9+/_-]{8,}={0,2}");

	private record Sent(String name, String value) {
	}

	private final List<Sent> sent;
	/** Each form a secret can come back in, longest first, with its placeholder. */
	private final Map<String, String> forms;

	private SecretEchoes(List<Sent> sent) {
		this.sent = List.copyOf(sent);
		List<String[]> all = new ArrayList<>();
		for (Sent s : sent) {
			for (String f : forms(s.value())) all.add(new String[] { f, placeholder(s.name()) });
		}
		all.sort(Comparator.comparingInt((String[] f) -> f[0].length()).reversed());
		Map<String, String> m = new LinkedHashMap<>();
		for (String[] f : all) m.putIfAbsent(f[0], f[1]);
		this.forms = m;
	}

	/** Nothing sent: every answer passes through unchanged. */
	public static final SecretEchoes NONE = new SecretEchoes(List.of());

	/** The secret {@code name}, sent as {@code value}; a null or blank value is nothing to find. */
	public static SecretEchoes of(String name, String value) {
		return NONE.and(name, value);
	}

	/** These secrets and {@code name}, sent as {@code value}. */
	public SecretEchoes and(String name, String value) {
		if (value == null || value.isBlank()) return this;
		List<Sent> more = new ArrayList<>(sent);
		more.add(new Sent(name, value));
		return new SecretEchoes(more);
	}

	/** What stands where the secret {@code name} was. */
	public static String placeholder(String name) {
		return "[secret " + name + " removed]";
	}

	/** The forms {@code value} is looked for in: as is, URL-encoded both ways, and base64 in both alphabets. */
	private static List<String> forms(String value) {
		List<String> out = new ArrayList<>();
		out.add(value);
		String url = URLEncoder.encode(value, StandardCharsets.UTF_8);
		out.add(url);
		out.add(url.replace("+", "%20"));
		byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
		String b64 = Base64.getEncoder().encodeToString(bytes);
		String b64url = Base64.getUrlEncoder().encodeToString(bytes);
		for (String b : List.of(b64, b64url)) {
			out.add(b);
			out.add(stripPadding(b));
		}
		return out;
	}

	/** Whether {@code text} holds any of the secrets in any form. */
	public boolean found(String text) {
		return text != null && !forms.isEmpty() && !text.equals(clean(text));
	}

	/** {@code text} with every secret in it replaced by its placeholder. */
	public String clean(String text) {
		if (text == null || forms.isEmpty() || text.isEmpty()) return text;
		String out = text;
		for (Map.Entry<String, String> f : forms.entrySet()) {
			if (out.contains(f.getKey())) out = out.replace(f.getKey(), f.getValue());
		}
		return cleanBase64Runs(out);
	}

	/** Replaces each base64 run whose decoded text contains a secret, whatever it was joined to. */
	private String cleanBase64Runs(String text) {
		Matcher m = BASE64_RUN.matcher(text);
		StringBuilder out = null;
		int last = 0;
		while (m.find()) {
			String hit = holder(decode(m.group()));
			if (hit == null) continue;
			if (out == null) out = new StringBuilder(text.length());
			out.append(text, last, m.start()).append(placeholder(hit));
			last = m.end();
		}
		if (out == null) return text;
		return out.append(text, last, text.length()).toString();
	}

	/** The name of the secret {@code decoded} contains, or null. */
	private String holder(String decoded) {
		if (decoded == null) return null;
		for (Sent s : sent) if (decoded.contains(s.value())) return s.name();
		return null;
	}

	/** {@code run} decoded as base64 text, or null when it isn't base64. */
	private static String decode(String run) {
		String bare = stripPadding(run);
		if (bare.length() % 4 == 1) return null;
		boolean url = bare.indexOf('-') >= 0 || bare.indexOf('_') >= 0;
		if (url && (bare.indexOf('+') >= 0 || bare.indexOf('/') >= 0)) return null;
		try {
			byte[] bytes = (url ? Base64.getUrlDecoder() : Base64.getDecoder()).decode(pad(bare));
			return new String(bytes, StandardCharsets.ISO_8859_1);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static String stripPadding(String b) {
		int end = b.length();
		while (end > 0 && b.charAt(end - 1) == '=') end--;
		return b.substring(0, end);
	}

	private static String pad(String bare) {
		return bare + "==".substring(0, (4 - bare.length() % 4) % 4);
	}

	/**
	 * {@code cell} with every secret replaced in its strings, map keys and
	 * values and sequence elements included; the same cell when it held none.
	 */
	@SuppressWarnings("unchecked")
	public <T extends ACell> T clean(T cell) {
		if (cell == null || forms.isEmpty()) return cell;
		if (cell instanceof AString s) {
			String before = s.toString();
			String after = clean(before);
			return before.equals(after) ? cell : (T) Strings.create(after);
		}
		if (cell instanceof AMap<?, ?> map) {
			AMap<ACell, ACell> out = (AMap<ACell, ACell>) map;
			for (var e : ((AMap<ACell, ACell>) map).entrySet()) {
				ACell k = e.getKey(), v = e.getValue();
				ACell k2 = clean(k), v2 = clean(v);
				if (k2 == k && v2 == v) continue;
				if (k2 != k) out = out.dissoc(k);
				out = out.assoc(k2, v2);
			}
			return (T) out;
		}
		if (cell instanceof ASequence<?> seq) {
			ASequence<ACell> out = (ASequence<ACell>) seq;
			long n = seq.count();
			for (long i = 0; i < n; i++) {
				ACell v = out.get(i);
				ACell v2 = clean(v);
				if (v2 != v) out = out.assoc(i, v2);
			}
			return (T) out;
		}
		return cell;
	}

	/**
	 * {@code e} itself when no message in its chain holds a secret; otherwise
	 * a new failure of the same broad kind with the cleaned message and no
	 * cause, so the secret can't ride along in the chain.
	 */
	public RuntimeException clean(RuntimeException e) {
		if (forms.isEmpty()) return e;
		boolean hit = false;
		for (Throwable t = e; t != null; t = (t.getCause() == t) ? null : t.getCause()) {
			if (found(t.getMessage()) || found(t.toString())) {
				hit = true;
				break;
			}
		}
		if (!hit) return e;
		String message = clean(String.valueOf(e.getMessage()));
		return (e instanceof JobFailedException) ? new JobFailedException(message) : new ResponseException(message);
	}
}
