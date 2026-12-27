package tau.model;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * How each provider is asked for its models, and which of those it names can
 * be an agent's: ones that answer a chat in text and call tools. A provider
 * that leaves out a fact asked about here keeps the model listed, since only
 * the provider can say a model won't do.
 */
public final class ModelSources {

	/** One provider's list-models request. Its key goes in {@code keyHeader}, after {@code keyPrefix}, to this address alone. */
	public record Source(String provider, URI address, String keyHeader, String keyPrefix, Map<String, String> headers) {
	}

	/** The models one answer names, and where the rest of the list is, or null when that is all. */
	public record Page(List<ModelListing.Entry> models, URI next) {
	}

	private static final String BEARER = "Bearer ";

	public static final List<Source> ALL = List.of(
		new Source("anthropic", URI.create("https://api.anthropic.com/v1/models?limit=1000"), "x-api-key", "",
			Map.of("anthropic-version", "2023-06-01")),
		bearer("openai", "https://api.openai.com/v1/models"),
		bearer("xai", "https://api.x.ai/v1/language-models"),
		new Source("gemini", URI.create("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"),
			"x-goog-api-key", "", Map.of()),
		bearer("deepseek", "https://api.deepseek.com/models"),
		bearer("mistral", "https://api.mistral.ai/v1/models"),
		bearer("openrouter", "https://openrouter.ai/api/v1/models?supported_parameters=tools&output_modalities=text&limit="
			+ ModelSources.OPENROUTER_PAGE));

	private static final int OPENROUTER_PAGE = 1000;

	private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/@+~-]{0,199}");
	private static final int LONGEST_LABEL = 100;

	private static final Pattern GPT = Pattern.compile("gpt-\\d.*");
	private static final Pattern NOT_CHAT_GPT = Pattern.compile(".*(audio|realtime|transcribe|tts|image|search|instruct|deep-research).*");
	/** OpenAI serves these by its Responses API alone, which Covia uses from GPT-6 on. */
	private static final Pattern RESPONSES_ONLY = Pattern.compile("gpt-[1-5]\\b.*-(codex|pro)(-.*)?");
	private static final Pattern NOT_CHAT_GEMINI = Pattern.compile(".*(tts|image|audio|live|embedding|robotics|computer-use).*");

	private ModelSources() {
	}

	private static Source bearer(String provider, String address) {
		return new Source(provider, URI.create(address), "Authorization", BEARER, Map.of());
	}

	/** The source for this provider, or null for one that isn't asked. */
	public static Source of(String provider) {
		return ALL.stream().filter(s -> s.provider().equals(provider)).findFirst().orElse(null);
	}

	/** Whether {@code id} is fit to be shown, stored and sent as a model's id. */
	public static boolean validId(String id) {
		return id != null && ID.matcher(id).matches();
	}

	/** A label fit to show, or null: one Swing would read as HTML could fetch what it names. */
	public static String cleanLabel(String label) {
		if (label == null || label.isBlank() || label.length() > LONGEST_LABEL || label.indexOf('<') >= 0) return null;
		return label.strip().replaceAll("\\p{Cntrl}", " ");
	}

	/**
	 * Reads {@code json}, the provider's answer at {@code asked}. Throws
	 * {@link IllegalArgumentException} when it isn't a list of models.
	 */
	public static Page read(Source source, URI asked, String json, LocalDate today) {
		ACell root;
		try {
			root = JSON.parse(json);
		} catch (RuntimeException | StackOverflowError e) { // too deeply nested to be a list, too
			throw new IllegalArgumentException("not JSON");
		}
		String provider = source.provider();
		boolean underModels = provider.equals("gemini") || provider.equals("xai");
		if (!(root instanceof AMap<?, ?>) || !(RT.getIn(root, underModels ? "models" : "data") instanceof AVector<?> all)) {
			throw new IllegalArgumentException("not a list of models");
		}
		List<ModelListing.Entry> models = new ArrayList<>();
		for (long i = 0; i < all.count(); i++) {
			if (!(all.get(i) instanceof AMap<?, ?> entry)) continue;
			String id = idOf(provider, entry);
			if (validId(id) && keeps(provider, id, entry, today)) {
				models.add(new ModelListing.Entry(id, labelOf(provider, id, entry), createdOf(entry)));
			}
		}
		return new Page(List.copyOf(models), next(source, asked, root, all.count()));
	}

	private static String idOf(String provider, ACell entry) {
		if (!provider.equals("gemini")) return text(entry, "id");
		String name = text(entry, "name");
		return (name == null) ? null : name.replaceFirst("^models/", "");
	}

	private static String labelOf(String provider, String id, ACell entry) {
		String label = switch (provider) {
			case "anthropic" -> text(entry, "display_name");
			case "gemini" -> text(entry, "displayName");
			case "openrouter", "deepseek" -> text(entry, "name");
			default -> null;
		};
		return id.equals(label) ? null : cleanLabel(label);
	}

	private static boolean keeps(String provider, String id, ACell entry, LocalDate today) {
		return switch (provider) {
			case "anthropic" -> !"retired".equals(text(entry, "lifecycle")) && !"retired".equals(text(entry, "lifecycle", "status"));
			case "openai" -> isChatGpt(id) && !isShutDown(text(entry, "shutdown_date"), today);
			case "gemini" -> id.startsWith("gemini-") && !NOT_CHAT_GEMINI.matcher(id).matches()
				&& allows(entry, "generateContent", "supportedGenerationMethods");
			case "mistral" -> runsMistral(entry) && !hasStandingAlias(id, entry);
			case "openrouter" -> allows(entry, "tools", "supported_parameters")
				&& allows(entry, "text", "architecture", "output_modalities");
			default -> allows(entry, "text", "output_modalities");
		};
	}

	private static boolean isChatGpt(String id) {
		return GPT.matcher(id).matches() && !NOT_CHAT_GPT.matcher(id).matches() && !RESPONSES_ONLY.matcher(id).matches();
	}

	private static boolean isShutDown(String date, LocalDate today) {
		if (date == null || date.length() < 10) return false;
		try {
			return !LocalDate.parse(date.substring(0, 10)).isAfter(today);
		} catch (DateTimeParseException e) {
			return false;
		}
	}

	private static boolean runsMistral(ACell entry) {
		return !CVMBool.FALSE.equals(RT.getIn(entry, "capabilities", "completion_chat"))
			&& !CVMBool.FALSE.equals(RT.getIn(entry, "capabilities", "function_calling"))
			&& RT.getIn(entry, "deprecation") == null;
	}

	/** Mistral lists a model once for each of its names, every entry naming the others: the {@code -latest} one stands for all. */
	private static boolean hasStandingAlias(String id, ACell entry) {
		if (id.endsWith("-latest") || !(RT.getIn(entry, "aliases") instanceof AVector<?> aliases)) return false;
		for (long i = 0; i < aliases.count(); i++) {
			if (String.valueOf(aliases.get(i)).endsWith("-latest")) return true;
		}
		return false;
	}

	/** Whether the list at {@code path} holds {@code wanted}, or the provider gives no such list. */
	private static boolean allows(ACell entry, String wanted, Object... path) {
		if (!(RT.getIn(entry, path) instanceof AVector<?> values)) return true;
		for (long i = 0; i < values.count(); i++) {
			if (wanted.equals(String.valueOf(values.get(i)))) return true;
		}
		return false;
	}

	private static URI next(Source source, URI asked, ACell root, long count) {
		return switch (source.provider()) {
			case "anthropic" -> CVMBool.TRUE.equals(RT.getIn(root, "has_more")) ? with(source, "after_id", text(root, "last_id")) : null;
			case "gemini" -> with(source, "pageToken", text(root, "nextPageToken"));
			case "openrouter" -> (count < OPENROUTER_PAGE) ? null : with(source, "offset", Long.toString(offset(asked) + count));
			default -> null;
		};
	}

	private static long offset(URI asked) {
		String query = asked.getQuery();
		int at = query.indexOf("&offset=");
		return (at < 0) ? 0 : Long.parseLong(query.substring(at + "&offset=".length()));
	}

	private static URI with(Source source, String name, String value) {
		if (value == null || value.isEmpty()) return null;
		return URI.create(source.address() + "&" + name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8));
	}

	private static long createdOf(ACell entry) {
		if (RT.getIn(entry, "created") instanceof CVMLong seconds) return seconds.longValue();
		String at = text(entry, "created_at");
		if (at == null) return 0;
		try {
			return Instant.parse(at).getEpochSecond();
		} catch (DateTimeParseException e) {
			return 0;
		}
	}

	private static String text(ACell cell, Object... path) {
		return (RT.getIn(cell, path) instanceof AString s) ? s.toString() : null;
	}
}
