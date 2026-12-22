package tau.connections;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * One platform on the Connections screen, as the catalogue
 * ({@code tau/connections/platforms.json}, read by {@link Catalogue})
 * describes it: what the owner types, how that becomes the secret the
 * platform's skill reads, the one host it may reach, and the read-only call
 * that {@link PlatformTest} makes to check it. A platform is used by one
 * consumer: its skill, or, for a web search provider ({@code usedBy}
 * {@value #WEB_SEARCH}), Tau's own web gateway, which sends the key itself
 * and grants no agent any use of it.
 *
 * <p>A secret's value is written as a template over the owner's inputs:
 * {@code {token}} is an input, and {@code b64(...)} is the Base64 of what is
 * inside it once its inputs are filled ({@code Basic b64({email}:{token})}).
 * A Test header or path names a stored secret as {@code {secret}} (the first)
 * or {@code {secret:NAME}}.</p>
 */
public record Platform(String id, String name, String group, Route route, String tab, String does, String skill,
		String core, String host, Site site, List<Field> fields, List<Secret> secrets, Test test, String tokenUrl,
		String tokenLink, String scopes, List<String> prompts, String usedBy) {

	/** {@code usedBy} for a web search provider, whose key Tau's web gateway uses for the owner. */
	public static final String WEB_SEARCH = "web-search";

	/** How the owner connects it. */
	public enum Route {
		/** Paste a token (or a key and its parts) into the card's Connect dialog. */
		TOKEN,
		/** A browser sign-in, done on the MCP servers tab; the card leads there. */
		SIGN_IN,
		/** Set up on a tab of its own (Discord); the card opens that tab. */
		TAB
	}

	/** A platform that lives at the owner's own address: the host is their site, which must end in {@code suffix}. */
	public record Site(String suffix, String example) {
	}

	/** One input in the Connect dialog. {@code secret}: typed into a password field and never shown again. */
	public record Field(String id, String label, boolean secret, boolean site, String placeholder) {
	}

	/** One secret the platform's skill reads, its value made from the inputs; {@code whenPrefix}: only when the token starts so. */
	public record Secret(String name, String value, String whenPrefix) {
	}

	/**
	 * The read-only check: {@code path} on the platform's host, the headers to
	 * send, where in the reply the account's name is ({@code account}, JSON
	 * pointers tried in order), and what the platform says about the token
	 * (its scopes, which of them can change things, its expiry).
	 */
	public record Test(String method, String path, Map<String, String> headers, String body, List<String> account,
			String accountPrefix, String ok, String error, String scopesHeader, String scopesPointer,
			List<String> writeScopes, String writeWords, String expiryHeader, Map<String, String> warnPrefixes) {
	}

	private static final Pattern INPUT = Pattern.compile("\\{([A-Za-z][A-Za-z0-9]*)\\}");
	private static final Pattern SECRET_REF = Pattern.compile("\\{secret(?::([A-Za-z0-9_.-]+))?\\}");

	/** Whether the owner pastes something to connect it. */
	public boolean pastes() {
		return route == Route.TOKEN;
	}

	/** Whether its {@code tokenUrl} is where the owner creates a token; {@code tokenLink} names a link that isn't. */
	public boolean createsTokens() {
		return tokenLink == null;
	}

	/** What the link to its {@code tokenUrl} says. */
	public String tokenLinkText() {
		return createsTokens() ? "Create a token at " + name : tokenLink;
	}

	/** Whether Tau's web gateway uses it for the owner's searches, rather than a skill through the assistant's grants. */
	public boolean webSearch() {
		return WEB_SEARCH.equals(usedBy);
	}

	/** Whether it lives at the owner's own site (Jira, Confluence, Zendesk, Shopify). */
	public boolean siteBased() {
		return site != null;
	}

	/**
	 * Whether a stored secret of its name is bound to the assistant at launch
	 * (secret use and outbound calls to its fixed host): a pasted token of a
	 * fixed-address platform that is not a web search key.
	 */
	public boolean bindsAtLaunch() {
		return pastes() && !webSearch() && !siteBased();
	}

	/** Every secret name it may be stored under, in the catalogue's order. */
	public List<String> secretNames() {
		return secrets.stream().map(Secret::name).toList();
	}

	/** The path of the non-secret record Tau writes when it is connected: its host, and its site when it has one. */
	public String recordPath() {
		return "w/connections/" + id;
	}

	/**
	 * The secrets to store for what the owner typed, by name, in order. A
	 * secret with {@code whenPrefix} is chosen when the token starts so, and
	 * the next one without a prefix otherwise; the others are all stored.
	 *
	 * @throws IllegalArgumentException naming the field left empty
	 */
	public Map<String, String> secretValues(Map<String, String> inputs) {
		for (Field f : fields) {
			if (f.site()) continue;
			String v = inputs.get(f.id());
			if (v == null || v.isBlank()) throw new IllegalArgumentException("Fill in " + f.label() + ".");
		}
		Map<String, String> out = new LinkedHashMap<>();
		boolean chosen = false;
		for (Secret s : secrets) {
			if (s.whenPrefix() != null) {
				String token = inputs.getOrDefault("token", "").strip();
				if (!token.startsWith(s.whenPrefix())) continue;
				out.put(s.name(), render(s.value(), inputs));
				chosen = true;
				continue;
			}
			if (chosen && secrets.stream().anyMatch(x -> x.whenPrefix() != null)) continue;
			out.put(s.name(), render(s.value(), inputs));
		}
		return out;
	}

	/** {@code template} with each {@code {input}} filled and each {@code b64(...)} encoded. */
	static String render(String template, Map<String, String> inputs) {
		StringBuilder out = new StringBuilder();
		int i = 0;
		while (i < template.length()) {
			int b = template.indexOf("b64(", i);
			if (b < 0) {
				out.append(fill(template.substring(i), inputs));
				break;
			}
			int end = template.indexOf(')', b);
			if (end < 0) throw new IllegalArgumentException("Unclosed b64( in a catalogue template");
			out.append(fill(template.substring(i, b), inputs));
			String inner = fill(template.substring(b + 4, end), inputs);
			out.append(Base64.getEncoder().encodeToString(inner.getBytes(StandardCharsets.UTF_8)));
			i = end + 1;
		}
		return out.toString();
	}

	private static String fill(String part, Map<String, String> inputs) {
		Matcher m = INPUT.matcher(part);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String v = inputs.get(m.group(1));
			if (v == null) throw new IllegalArgumentException("No input " + m.group(1));
			m.appendReplacement(sb, Matcher.quoteReplacement(v.strip()));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	/** {@code text} with each {@code {secret}} or {@code {secret:NAME}} replaced by the stored value, for a Test call. */
	String withSecrets(String text, Map<String, String> stored) {
		Matcher m = SECRET_REF.matcher(text);
		StringBuilder sb = new StringBuilder();
		while (m.find()) {
			String name = (m.group(1) != null) ? m.group(1) : firstStored(stored);
			String v = (name == null) ? null : stored.get(name);
			if (v == null) throw new IllegalArgumentException("Not connected");
			m.appendReplacement(sb, Matcher.quoteReplacement(v));
		}
		m.appendTail(sb);
		return sb.toString();
	}

	/** The first of its secrets that is stored. */
	private String firstStored(Map<String, String> stored) {
		for (String n : secretNames()) if (stored.containsKey(n)) return n;
		return null;
	}

	/** The secret names that Test needs: those it names, or the first stored when it names {@code {secret}}. */
	List<String> namedInTest() {
		java.util.Set<String> out = new java.util.LinkedHashSet<>();
		java.util.List<String> texts = new java.util.ArrayList<>(test.headers().values());
		texts.add(test.path());
		for (String t : texts) {
			Matcher m = SECRET_REF.matcher(t);
			while (m.find()) if (m.group(1) != null) out.add(m.group(1));
		}
		return List.copyOf(out);
	}

	/**
	 * The site the owner typed, as the one host it may be: a name such as
	 * {@code acme}, {@code acme.atlassian.net} or a pasted
	 * {@code https://acme.atlassian.net/jira/...} all give
	 * {@code acme.atlassian.net}.
	 *
	 * @throws IllegalArgumentException when it isn't a single name under the platform's suffix
	 */
	public String siteHost(String typed) {
		if (site == null) throw new IllegalStateException(name + " has no site");
		String s = (typed == null) ? "" : typed.strip().toLowerCase(Locale.ROOT);
		if (s.startsWith("https://")) s = s.substring(8);
		else if (s.startsWith("http://")) s = s.substring(7);
		int slash = s.indexOf('/');
		if (slash >= 0) s = s.substring(0, slash);
		if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
		String label = s.endsWith(site.suffix()) ? s.substring(0, s.length() - site.suffix().length()) : s;
		if (!label.matches("[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?")) {
			throw new IllegalArgumentException("That isn't a " + name + " address. It looks like " + site.example() + ".");
		}
		return label + site.suffix();
	}

	/** Whether {@code candidate} is a host this platform may be reached at: its own, or a site under its suffix. */
	public boolean allowsHost(String candidate) {
		if (candidate == null) return false;
		String h = candidate.toLowerCase(Locale.ROOT);
		if (site == null) return h.equals(host);
		try {
			return siteHost(h).equals(h);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}
}
