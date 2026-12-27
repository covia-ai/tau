package tau.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * What a model's id says about it: a name to show where its provider gives
 * none, and which ids are one model under two names. Providers list a model
 * both by a standing id ({@code claude-haiku-4-5}, {@code mistral-large-latest})
 * and by dated snapshots of it ({@code claude-haiku-4-5-20251001}).
 */
public final class ModelNames {

	private static final String LATEST = "-latest";
	/** A snapshot's ending: 20251001, 2025-10-01, 2411 or 001. */
	private static final Pattern DATE = Pattern.compile("-(\\d{8}|\\d{4}-\\d{2}-\\d{2}|\\d{3,4})$");
	private static final Pattern VERSION_PART = Pattern.compile("\\d{1,2}");
	private static final Pattern VERSION = Pattern.compile("[\\d.]+");
	/** A size in billions of weights: 8b. */
	private static final Pattern SIZE = Pattern.compile("\\d+b");
	/** Words that are not written with one capital. */
	private static final Map<String, String> WORDS = Map.of("gpt", "GPT", "oss", "OSS", "glm", "GLM", "ai", "AI",
		"deepseek", "DeepSeek");
	private static final String AUTO = "openrouter/auto";

	private ModelNames() {
	}

	/** Whether {@code id} names one dated snapshot of a model. */
	static boolean isDated(String id) {
		return DATE.matcher(id).find();
	}

	/** {@code id} without its date or {@code -latest}: the same for every name of one model. */
	static String undated(String id) {
		if (id.endsWith(LATEST)) return id.substring(0, id.length() - LATEST.length());
		return DATE.matcher(id).replaceFirst("");
	}

	/** Whether two different ids name one model. Two dated snapshots are two models. */
	public static boolean sameModel(String a, String b) {
		return !a.equals(b) && !(isDated(a) && isDated(b)) && undated(a).equals(undated(b));
	}

	/**
	 * A name made from an id: {@code claude-opus-5-5} is Claude Opus 5.5,
	 * {@code openai/gpt-5.4-mini} is GPT-5.4 Mini. Never blank for an id that isn't.
	 */
	public static String label(String id) {
		if (AUTO.equals(id)) return "Auto (OpenRouter picks)";
		String bare = undated(id.substring(id.lastIndexOf('/') + 1)).replace(':', '-');
		List<String> words = new ArrayList<>();
		for (String token : bare.split("-")) {
			if (token.isEmpty()) continue;
			String before = words.isEmpty() ? "" : words.getLast();
			if (VERSION_PART.matcher(token).matches() && VERSION.matcher(before).matches()) {
				words.set(words.size() - 1, before + "." + token);
			} else if (before.equals("GPT")) {
				words.set(words.size() - 1, before + "-" + word(token));
			} else {
				words.add(word(token));
			}
		}
		return words.isEmpty() ? id : String.join(" ", words);
	}

	private static String word(String token) {
		String known = WORDS.get(token);
		if (known != null) return known;
		if (SIZE.matcher(token).matches()) return token.toUpperCase(Locale.ROOT);
		return token.substring(0, 1).toUpperCase(Locale.ROOT) + token.substring(1);
	}
}
