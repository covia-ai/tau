package tau.model;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.MapEntry;
import convex.core.data.Strings;
import convex.core.data.AVector;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * The model providers Tau offers in Settings and agent creation: each maps to
 * a {@code v/models/<provider>/<id>} operation family, the secret name its API
 * key is stored under, and where to get a key. Its models are read from
 * Covia's own {@code langchain} catalogue, bundled with the venue, so each
 * one's path is a preset the venue resolves. Tau keeps no list of its own,
 * only which model is each provider's default.
 *
 * <p>A provider with {@code anyModel} serves far more models than the catalog
 * lists — OpenRouter fronts every vendor, Ollama whatever the owner has pulled —
 * so its model is chosen by id. Tau still names that choice
 * {@code v/models/<provider>/<id>}; {@link #route} turns it into what the agent
 * runs.</p>
 *
 * <p>The last entry is the echo bot: Covia's test model, which repeats the
 * last message and needs no key or network. It is the one entry outside
 * {@code v/models}.</p>
 */
public final class Providers {

	/** The echo bot's provider and model id. */
	public static final String ECHO = "echo";

	/** Covia's test model that echoes the last user message: an offline chat backend. */
	public static final String ECHO_OPERATION = "v/test/ops/llm";

	/** One model choice: its {@code id} (path segment) and a friendly {@code label}. */
	public record Model(String id, String label) {
	}

	/**
	 * A provider: {@code id} (path segment), label, API-key secret name (null = none),
	 * console, models, and {@code anyModel}: whether it takes an id beyond those listed.
	 */
	public record Provider(String id, String label, String secretName, String consoleUrl, List<Model> models,
			boolean anyModel) {
		public boolean needsApiKey() {
			return secretName != null;
		}

		/**
		 * Whether it runs only the models installed into it, as Ollama does:
		 * the venue's catalogue then names models it may not have.
		 */
		public boolean runsInstalled() {
			return anyModel && !needsApiKey();
		}

		public String defaultModelId() {
			return models.isEmpty() ? null : models.get(0).id();
		}

		/** The listed model with this id, or null. */
		public Model model(String modelId) {
			for (Model m : models) {
				if (m.id().equals(modelId)) return m;
			}
			return null;
		}
	}

	/**
	 * What an agent runs for a model choice: its {@code llmOperation}, and the
	 * {@code model} it overrides that operation's default with — null when the
	 * operation names its model itself, which also clears an earlier override.
	 */
	public record Route(String operation, String model) {
	}

	/** Covia's own model catalogue, bundled with the venue, which publishes {@code v/models} from it. */
	private static final String CATALOGUE_RESOURCE = "/adapters/langchain/model-catalog.json";

	/** A version written with a dash, as in {@code claude-opus-5-6}; a longer number, such as a date, is no version. */
	private static final Pattern DASHED_VERSION = Pattern.compile("(?<![\\d.])(\\d{1,2})-(\\d{1,2})(?![\\d.])");

	/** Words a model's name spells otherwise than with a leading capital. */
	private static final Map<String, String> SPELLINGS = Map.of("gpt", "GPT", "deepseek", "DeepSeek");

	/**
	 * All providers, in display order. Each names only the model Tau chooses by
	 * default, which comes first; the rest are what Covia's catalogue lists.
	 */
	public static final List<Provider> ALL = providers(readCatalogue());

	private static List<Provider> providers(ACell catalogue) {
		return List.of(
			// The model a new install starts on (AppConfig.DEFAULT_LLM_OPERATION); Opus costs twice as much.
			provider(catalogue, "anthropic", "Anthropic", "ANTHROPIC_API_KEY",
				"https://console.anthropic.com/settings/keys", "claude-sonnet-5-6", false),
			// Sol, as the default: Astra costs four times as much.
			provider(catalogue, "openai", "OpenAI", "OPENAI_API_KEY", "https://platform.openai.com/api-keys",
				"gpt-6.2-sol", false),
			provider(catalogue, "xai", "Grok (xAI)", "XAI_API_KEY", "https://console.x.ai", "grok-4.3", false),
			provider(catalogue, "gemini", "Gemini (Google)", "GOOGLE_API_KEY",
				"https://aistudio.google.com/app/apikey", "gemini-helium", false),
			// DeepSeek's name for its latest Flash; V4 Flash is retired, and its name only redirected for now.
			provider(catalogue, "deepseek", "DeepSeek", "DEEPSEEK_API_KEY", "https://platform.deepseek.com/api_keys",
				"deepseek-flash", false),
			provider(catalogue, "mistral", "Mistral", "MISTRAL_API_KEY", "https://console.mistral.ai/api-keys",
				"mistral-medium-latest", false),
			// A pinned model, not openrouter/auto: the assistant lives on tool
			// calls, and auto may route a turn to a model without them.
			provider(catalogue, "openrouter", "OpenRouter", "OPENROUTER_API_KEY", "https://openrouter.ai/keys",
				"anthropic/claude-sonnet-5.6", true),
			provider(catalogue, "ollama", "Ollama (local)", null, "https://ollama.com", "qwen", true),
			new Provider(ECHO, "Echo bot (offline, no key)", null, null,
				List.of(new Model(ECHO, "Echo bot (repeats your message)")), false));
	}

	/** A provider whose models are {@code defaultModelId}, then the others the catalogue lists for it. */
	private static Provider provider(ACell catalogue, String id, String label, String secretName, String consoleUrl,
			String defaultModelId, boolean anyModel) {
		List<Model> models = new ArrayList<>();
		models.add(new Model(defaultModelId, label(defaultModelId, false)));
		for (Model m : catalogueModels(catalogue, id)) {
			if (!m.id().equals(defaultModelId)) models.add(m);
		}
		return new Provider(id, label, secretName, consoleUrl, List.copyOf(models), anyModel);
	}

	private static ACell readCatalogue() {
		try (InputStream in = Providers.class.getResourceAsStream(CATALOGUE_RESOURCE)) {
			// Covia's venue jar always carries it: without it the build is broken, and no venue could start.
			if (in == null) throw new IllegalStateException("Covia's model catalogue is missing: " + CATALOGUE_RESOURCE);
			return JSON.parseJSON5(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * The models {@code catalogue} lists for a provider, in its order:
	 * {@code providers[].models[]}, each an {@code id} and perhaps
	 * {@code tags}. An entry of any other shape is left out.
	 */
	static List<Model> catalogueModels(ACell catalogue, String providerId) {
		List<Model> models = new ArrayList<>();
		if (!(RT.getIn(catalogue, "providers") instanceof AVector<?> providers)) return models;
		for (long i = 0; i < providers.count(); i++) {
			ACell provider = (ACell) providers.get(i);
			if (!providerId.equals(String.valueOf(RT.getIn(provider, "name")))) continue;
			if (!(RT.getIn(provider, "models") instanceof AVector<?> entries)) continue;
			for (long j = 0; j < entries.count(); j++) {
				ACell entry = (ACell) entries.get(j);
				AString id = RT.ensureString(RT.getIn(entry, "id"));
				if (id != null) models.add(new Model(id.toString(), label(id.toString(), isPrevious(entry))));
			}
		}
		return models;
	}

	private static boolean isPrevious(ACell catalogueEntry) {
		return RT.getIn(catalogueEntry, "tags") instanceof AVector<?> tags && tags.contains(Strings.create("previous"));
	}

	/**
	 * A model's name made from its id: {@code claude-opus-5-6} is "Claude Opus
	 * 5.6", and OpenRouter's {@code openai/gpt-5.4-mini} "GPT 5.4 Mini", with
	 * " (previous)" after one the catalogue marks so.
	 */
	static String label(String modelId, boolean previous) {
		String name = modelId.substring(modelId.lastIndexOf('/') + 1);
		List<String> words = new ArrayList<>();
		for (String word : DASHED_VERSION.matcher(name).replaceAll("$1.$2").split("-")) {
			if (word.isEmpty()) continue;
			String capitalised = word.substring(0, 1).toUpperCase(Locale.ROOT) + word.substring(1);
			words.add(SPELLINGS.getOrDefault(word, capitalised));
		}
		return String.join(" ", words) + (previous ? " (previous)" : "");
	}

	private Providers() {
	}

	/** The provider with this id, or null. */
	public static Provider byId(String id) {
		for (Provider p : ALL) {
			if (p.id().equals(id)) return p;
		}
		return null;
	}

	/** The model operation path {@code v/models/<provider>/<id>}, or the echo bot's operation. */
	public static String modelOp(String providerId, String modelId) {
		if (ECHO.equals(providerId)) return ECHO_OPERATION;
		return "v/models/" + providerId + "/" + modelId;
	}

	/**
	 * A model operation in plain words, for the composer's model chip: the
	 * listed model's label (the echo bot's included), else the
	 * {@linkplain #nameOf name} its id makes; any other operation as it is.
	 */
	public static String label(String modelOp) {
		if (modelOp == null) return "No model";
		if (tau.plan.IncludedModels.isIncluded(modelOp)) return tau.plan.IncludedModels.label(modelOp);
		Provider p = byId(providerOf(modelOp));
		String id = modelOf(modelOp);
		if (p == null || id == null) return modelOp;
		return nameOf(p, id);
	}

	/**
	 * What to call one of {@code p}'s models: its listed label, else a name
	 * made from its id, so one the provider offers beyond Tau's list reads as
	 * the rest do. A model installed here keeps its id, which is the name it
	 * was installed by and tells two sizes of it apart.
	 */
	public static String nameOf(Provider p, String modelId) {
		Model m = p.model(modelId);
		if (m != null) return m.label();
		String name = p.runsInstalled() ? "" : label(modelId, false);
		return name.isBlank() ? modelId : name;
	}

	/** The model's name without the picker's explanation in brackets: "Echo bot", "Claude Opus 5.5". */
	public static String shortLabel(String modelOp) {
		String l = label(modelOp);
		int bracket = l.indexOf(" (");
		return (bracket > 0) ? l.substring(0, bracket) : l;
	}

	/** Where the model runs or is paid for, in words: "Your key", "On this computer", or null for none. */
	public static String marker(String modelOp) {
		if (modelOp == null || ECHO_OPERATION.equals(modelOp)) return null;
		if (tau.plan.IncludedModels.isIncluded(modelOp)) return "Included";
		Provider p = byId(providerOf(modelOp));
		if (p == null) return null;
		return p.needsApiKey() ? "Your key" : "On this computer";
	}

	/** As {@link #marker(String)}, but "Needs your key" when {@code hasKey} finds none for the model's provider. */
	public static String marker(String modelOp, java.util.function.Predicate<String> hasKey) {
		if (modelOp == null || tau.plan.IncludedModels.isIncluded(modelOp)) return marker(modelOp);
		Provider p = byId(providerOf(modelOp));
		return (p != null && p.needsApiKey() && !hasKey.test(p.id())) ? "Needs your key" : marker(modelOp);
	}

	/** The provider id inside a {@code v/models/<provider>/<id>} path, the echo bot's for its operation, or null. */
	public static String providerOf(String modelOp) {
		if (ECHO_OPERATION.equals(modelOp)) return ECHO;
		if (modelOp == null || !modelOp.startsWith("v/models/")) return null;
		String rest = modelOp.substring("v/models/".length());
		int slash = rest.indexOf('/');
		return (slash > 0) ? rest.substring(0, slash) : null;
	}

	/** The model id inside a {@code v/models/<provider>/<id>} path, the echo bot's for its operation, or null. */
	public static String modelOf(String modelOp) {
		if (ECHO_OPERATION.equals(modelOp)) return ECHO;
		String provider = providerOf(modelOp);
		return (provider != null) ? modelOp.substring(("v/models/" + provider + "/").length()) : null;
	}

	/**
	 * What the agent runs for {@code modelOp}. A model the venue has a preset
	 * for (every one in Covia's catalogue, whether or not Tau names it), or
	 * any operation that is not a model path, runs as it is, keeping the
	 * preset's own settings. Any other id, such as one the
	 * provider itself listed ({@link ModelDiscovery}) or the owner typed, runs
	 * through the provider's own operation with exactly that id as the
	 * agent's model, so it needs no entry in the venue's catalogue.
	 */
	public static Route route(String modelOp) {
		Provider p = byId(providerOf(modelOp));
		String modelId = modelOf(modelOp);
		if (p == null || modelId.isEmpty() || p.model(modelId) != null) {
			return new Route(modelOp, null);
		}
		return new Route("v/ops/langchain/" + p.id(), modelId);
	}

	/**
	 * The models the venue's {@code langchain:models} {@code report} says each
	 * provider serves right now beyond its catalog — Ollama's installed models —
	 * by provider id, in the report's order. Only providers that take
	 * {@code anyModel} are included, since only their ids {@link #route} can run.
	 */
	public static Map<String, List<String>> served(ACell report) {
		Map<String, List<String>> served = new LinkedHashMap<>();
		if (!(RT.getIn(report, "providers") instanceof AVector<?> providers)) return served;
		for (long i = 0; i < providers.count(); i++) {
			ACell entry = (ACell) providers.get(i);
			Provider p = byId(String.valueOf(RT.getIn(entry, "provider")));
			if (p == null || !p.anyModel() || !(RT.getIn(entry, "installedModels") instanceof AVector<?> ids)) continue;
			List<String> list = new ArrayList<>();
			for (long j = 0; j < ids.count(); j++) {
				AString id = RT.ensureString((ACell) ids.get(j));
				if (id != null) list.add(id.toString());
			}
			served.put(p.id(), List.copyOf(list));
		}
		return served;
	}

	/**
	 * The model ids the venue catalogues under {@code v/models}, by provider id,
	 * for the providers listed here. {@code catalogue} is the value at
	 * {@code v/models}: each provider maps ids to model presets (maps holding
	 * an {@code operation}), and a vendor segment such as OpenRouter's
	 * {@code google/} nests one level further, giving the id
	 * {@code google/gemini-3.5-flash}. A provider without an entry is left out.
	 */
	public static Map<String, List<String>> catalogued(ACell catalogue) {
		Map<String, List<String>> catalogued = new LinkedHashMap<>();
		if (!(catalogue instanceof AMap<?, ?> providers)) return catalogued;
		for (Provider p : ALL) {
			List<String> ids = new ArrayList<>();
			collectPresets(providers.get(Strings.create(p.id())), "", ids);
			if (!ids.isEmpty()) catalogued.put(p.id(), List.copyOf(ids));
		}
		return catalogued;
	}

	private static void collectPresets(ACell node, String prefix, List<String> ids) {
		if (!(node instanceof AMap<?, ?> map)) return;
		for (long i = 0; i < map.count(); i++) {
			MapEntry<?, ?> e = map.entryAt(i);
			if (!(e.getKey() instanceof AString key)) continue;
			ACell value = e.getValue();
			if (RT.getIn(value, "operation") != null) {
				ids.add(prefix + key);
			} else if (prefix.isEmpty()) {
				collectPresets(value, key + "/", ids);
			}
		}
	}

	/**
	 * The models to offer each provider: {@link #catalogued} first, then
	 * {@link #served} ids not already there. One that runs what is installed
	 * into it is offered only that, by name with Tau's recommended model first:
	 * an empty list when it has none or is not running, and no entry when the
	 * venue did not say.
	 */
	public static Map<String, List<String>> offered(Map<String, List<String>> catalogued,
			Map<String, List<String>> served) {
		Map<String, List<String>> offered = new LinkedHashMap<>();
		catalogued.forEach((p, ids) -> {
			if (!runsInstalled(p)) offered.put(p, new ArrayList<>(ids));
		});
		served.forEach((p, ids) -> {
			List<String> list = offered.computeIfAbsent(p, k -> new ArrayList<>());
			for (String id : ids) {
				if (!list.contains(id)) list.add(id);
			}
			if (runsInstalled(p)) {
				list.sort(Comparator.comparing((String id) -> !id.equals(PrivateAgent.RECOMMENDED_MODEL))
					.thenComparing(Comparator.naturalOrder()));
			}
		});
		offered.replaceAll((p, ids) -> List.copyOf(ids));
		return offered;
	}

	private static boolean runsInstalled(String providerId) {
		Provider p = byId(providerId);
		return p != null && p.runsInstalled();
	}

	/** Whether {@code installed} has {@code modelId}; an id without a tag is its {@code :latest}, as Ollama reads it. */
	public static boolean has(List<String> installed, String modelId) {
		return installed.contains(modelId) || (modelId.indexOf(':') < 0 && installed.contains(modelId + ":latest"));
	}

	/**
	 * An agent record's model as the choice it was made from: its
	 * {@code llmOperation}, or, when that is a provider's own operation with a
	 * {@code model} id ({@link #route}), {@code v/models/<provider>/<id>}.
	 */
	public static String fromRoute(String llmOperation, String model) {
		String prefix = "v/ops/langchain/";
		if (llmOperation != null && model != null && !model.isBlank() && llmOperation.startsWith(prefix)) {
			return modelOp(llmOperation.substring(prefix.length()), model);
		}
		return llmOperation;
	}

	/** The default provider (Anthropic). */
	public static Provider defaultProvider() {
		return ALL.get(0);
	}
}
