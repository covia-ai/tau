package tau;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Text shaped like a key: the one list of key shapes. A message holding one is
 * caught before it is sent into a chat, where it would stay in the
 * conversation and its job records ({@link #find}); titles, problem details
 * and diagnostics show every shape masked ({@link #mask}).
 *
 * <p>The named shapes are well-known prefixes that almost never occur in
 * ordinary words, each with the secret it would be stored as; they are both
 * caught and masked. Catching is conservative on purpose: a miss is the same
 * as no catch, a false catch costs one question. The broad shapes (short
 * prefixes, long unbroken runs mixing letters and digits) would stop too many
 * ordinary messages, so they are masked only.</p>
 */
public final class KeyShapes {

	/** Shown in place of a masked key. */
	public static final String MASK = "•••";

	/** A key found: what kind it looks like, the text itself, and the secret it would be stored as. */
	public record Found(String kind, String text, String secretName) {
		/** The key with its middle masked, for saying which text was meant. */
		public String masked() {
			return text.length() <= 10 ? MASK : text.substring(0, 6) + "…" + text.substring(text.length() - 2);
		}
	}

	private record Shape(String kind, String secretName, Pattern pattern) {
	}

	/**
	 * Caught and masked, most specific first. A private key is the whole block,
	 * from its BEGIN line through the matching END line, or to the end of the
	 * text when there is none; it comes first so no line of its body is taken
	 * for another shape.
	 */
	private static final List<Shape> NAMED = List.of(
		new Shape("a private key", "PRIVATE_KEY",
			Pattern.compile("(?s)-----BEGIN ([A-Z0-9 ]*PRIVATE KEY(?: BLOCK)?)-----(?:.*?-----END \\1-----|.*)")),
		new Shape("an Anthropic key", "ANTHROPIC_API_KEY", Pattern.compile("\\bsk-ant-[-_A-Za-z0-9]{12,}")),
		new Shape("an OpenRouter key", "OPENROUTER_API_KEY", Pattern.compile("\\bsk-or-[-_A-Za-z0-9]{12,}")),
		new Shape("an OpenAI key", "OPENAI_API_KEY", Pattern.compile("\\bsk-(proj-)?[-_A-Za-z0-9]{20,}")),
		// An access token of this venue's, from Settings > Access or made for an envoy.
		new Shape("a Tau access token", "TAU_ACCESS_TOKEN", Pattern.compile("\\bcvtok_[A-Za-z0-9]{32,}")),
		new Shape("a Tau plan key", "TAU_PLAN_KEY", Pattern.compile("\\btpk_[-_A-Za-z0-9]{32,}")),
		new Shape("a Stripe key", "STRIPE_KEY", Pattern.compile("\\b(sk|rk)_(live|test)_[A-Za-z0-9]{16,}")),
		new Shape("an xAI key", "XAI_API_KEY", Pattern.compile("\\bxai-[-_A-Za-z0-9]{12,}")),
		new Shape("a Groq key", "GROQ_API_KEY", Pattern.compile("\\bgsk_[-_A-Za-z0-9]{12,}")),
		new Shape("a Google API key", "GOOGLE_API_KEY", Pattern.compile("\\bAIza[-_A-Za-z0-9]{30,}")),
		// A Google sign-in's own: a desktop client's secret, an access token, a refresh token.
		new Shape("a Google client secret", "GOOGLE_CLIENT_SECRET", Pattern.compile("\\bGOCSPX-[-_A-Za-z0-9]{20,}")),
		new Shape("a Google access token", "GOOGLE_ACCESS_TOKEN", Pattern.compile("\\bya29\\.[-_A-Za-z0-9]{20,}")),
		new Shape("a Google refresh token", "GOOGLE_REFRESH_TOKEN", Pattern.compile("(?<![A-Za-z0-9/])1//[-_A-Za-z0-9]{20,}")),
		new Shape("an AWS access key", "AWS_ACCESS_KEY_ID", Pattern.compile("\\b(AKIA|ASIA)[0-9A-Z]{16}\\b")),
		new Shape("a GitHub token", "GITHUB_TOKEN", Pattern.compile("\\b(gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,})")),
		new Shape("a GitLab token", "GITLAB_TOKEN", Pattern.compile("\\bglpat-[-_A-Za-z0-9]{20,}")),
		new Shape("a Slack user token", "SLACK_USER_TOKEN", Pattern.compile("\\bxoxp-[A-Za-z0-9-]{10,}")),
		new Shape("a Slack token", "SLACK_BOT_TOKEN", Pattern.compile("\\bxox[abosr]-[A-Za-z0-9-]{10,}")),
		new Shape("a Linear key", "LINEAR_API_KEY", Pattern.compile("\\blin_(api|oauth)_[A-Za-z0-9]{32,}")),
		new Shape("a Notion token", "NOTION_TOKEN", Pattern.compile("\\b(ntn_[A-Za-z0-9]{40,}|secret_[A-Za-z0-9]{43})\\b")),
		new Shape("a Sentry token", "SENTRY_TOKEN", Pattern.compile("\\bsntry[su]_[A-Za-z0-9+/=_-]{40,}")),
		new Shape("an Atlassian token", "ATLASSIAN_API_TOKEN", Pattern.compile("\\bATATT3[A-Za-z0-9_=-]{40,}")),
		new Shape("a Tavily key", "TAVILY_API_KEY", Pattern.compile("\\btvly-[-_A-Za-z0-9]{20,}")),
		// Vercel's own prefixes: vcp_ personal, vci_ integration, vca_ app access, vcr_ app refresh, vck_ API key;
		// a digit in the body, so a snake_case name such as vcr_recording_of_the_meeting isn't one.
		new Shape("a Vercel token", "VERCEL_TOKEN", Pattern.compile("\\bvc[pikar]_(?=[A-Za-z0-9_-]*[0-9])[A-Za-z0-9_-]{20,}")),
		// No prefix of their own: only beside their platform's name, so ordinary text is never stopped.
		// A bare older Vercel token (24 letters and digits) is masked in diagnostics only by matching what
		// the owner stored (Diagnostics#redact(String, java.util.Collection)).
		new Shape("a Vercel token", "VERCEL_TOKEN",
			Pattern.compile("(?i)\\bvercel[_ -]?(?:api[_ -]?)?(?:token|key)?\\W{1,4}(?<key>(?-i:[A-Za-z0-9]{24}))\\b")),
		new Shape("a Cloudflare token", "CLOUDFLARE_API_TOKEN",
			Pattern.compile("(?i)\\b(?:cloudflare|cf)[_ -]?(?:api[_ -]?)?(?:token|key)?\\W{1,4}(?<key>(?-i:[A-Za-z0-9_-]{40}))(?![A-Za-z0-9_-])")),
		new Shape("a Datadog key", "DATADOG_API_KEY",
			Pattern.compile("(?i)\\b(?:datadog|dd)[_ -]?(?:api|app)[_ -]?key\\W{1,4}(?<key>[a-f0-9]{32}(?:[a-f0-9]{8})?)\\b")));

	/**
	 * Masked wherever the named shapes are, in details and logs too, but never
	 * stopped in a message: a key told by where it stands or by its form,
	 * never by its length alone, so the ids a diagnosis needs stay.
	 */
	private static final List<Pattern> IN_PLACE = List.of(
		// A signed login (JWT): its header is JSON, so it always begins eyJ.
		Pattern.compile("\\beyJ[-_A-Za-z0-9]{8,}\\.[-_A-Za-z0-9]{8,}\\.[-_A-Za-z0-9]{16,}"),
		// A Discord bot token: the bot's number in base64, a time, a signature.
		Pattern.compile("\\b[MNO][-_A-Za-z0-9]{17,}\\.[-_A-Za-z0-9]{6}\\.[-_A-Za-z0-9]{27,}"),
		// Whatever an Authorization header carries.
		Pattern.compile("(?i)\\bbearer\\s+(?<key>(?=\\S*[0-9])[-._~+/=A-Za-z0-9]{20,})"),
		// A Mistral key has no prefix of its own: only beside its name.
		Pattern.compile("(?i)\\bmistral[_ -]?(?:api[_ -]?)?(?:token|key)?\\W{1,4}(?<key>(?-i:[A-Za-z0-9]{32}))\\b"));

	/** Masked only: the named prefixes at looser lengths, short prefixes, and long mixed runs. */
	private static final Pattern BROAD = Pattern.compile(
		"(?:sk|pk|rk)[-_][A-Za-z0-9_\\-]{12,}"
		+ "|(?:ghp|gho|ghu|ghs|ghr|github_pat|glpat|xox[abprs])[-_][A-Za-z0-9_\\-]{8,}"
		+ "|(?:AKIA|ASIA)[A-Z0-9]{12,}|AIza[A-Za-z0-9_\\-]{20,}"
		+ "|(?=[A-Za-z0-9_\\-+/=]*[0-9])(?=[A-Za-z0-9_\\-+/=]*[A-Za-z])[A-Za-z0-9_\\-+/=]{32,}");

	private KeyShapes() {
	}

	/**
	 * The first key-shaped text in {@code text} of a named shape, or null when
	 * there is none. A shape found by the name beside it gives the key alone.
	 */
	public static Found find(String text) {
		if (text == null || text.isEmpty()) return null;
		for (Shape s : NAMED) {
			Matcher m = s.pattern().matcher(text);
			if (m.find()) return new Found(s.kind(), key(m), s.secretName());
		}
		return null;
	}

	private static String key(Matcher m) {
		try {
			String k = m.group("key");
			return (k != null) ? k : m.group();
		} catch (IllegalArgumentException noKeyGroup) {
			return m.group();
		}
	}

	/**
	 * {@code text} with every key-shaped part, of every shape, replaced by
	 * {@link #MASK}; null stays null. For what screenshots and reports show,
	 * where an id lost to a broad shape costs nothing.
	 */
	public static String mask(String text) {
		if (text == null) return null;
		return BROAD.matcher(maskKeys(text)).replaceAll(MASK);
	}

	/**
	 * {@code text} with the named shapes, and keys told by where they stand,
	 * replaced by {@link #MASK}; null stays null. For details and logs, whose ids and paths are what a
	 * diagnosis needs and which a broad shape would also take.
	 */
	public static String maskKeys(String text) {
		if (text == null) return null;
		String out = text;
		for (Shape s : NAMED) out = maskShape(s.pattern(), out);
		for (Pattern p : IN_PLACE) out = maskShape(p, out);
		return out;
	}

	/** {@code text} with {@code shape} masked: the key alone when the shape names it, so its label stays. */
	private static String maskShape(Pattern shape, String text) {
		Matcher m = shape.matcher(text);
		StringBuilder b = new StringBuilder();
		while (m.find()) {
			int start = m.start(), end = m.end();
			try {
				if (m.group("key") != null) {
					start = m.start("key");
					end = m.end("key");
				}
			} catch (IllegalArgumentException noKeyGroup) {
				// the whole match is the key
			}
			m.appendReplacement(b, Matcher.quoteReplacement(text.substring(m.start(), start) + MASK + text.substring(end, m.end())));
		}
		m.appendTail(b);
		return b.toString();
	}

	/**
	 * A title for a list or a heading made from {@code text}: its first line,
	 * {@link #mask masked}, cut to at most {@code max} characters ending in
	 * "…"; null stays null.
	 */
	public static String titleLine(String text, int max) {
		if (text == null) return null;
		String line = mask(text).strip();
		int nl = line.indexOf('\n');
		if (nl >= 0) line = line.substring(0, nl).strip();
		return (line.length() <= max) ? line : line.substring(0, max - 1).strip() + "…";
	}
}
