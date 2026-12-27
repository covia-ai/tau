package tau.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.MapEntry;
import convex.core.data.Strings;
import convex.core.data.AVector;
import convex.core.lang.RT;

/**
 * The model providers Tau offers in Settings and agent creation, mirroring
 * the venue's {@code langchain} catalog: each provider maps to a
 * {@code v/models/<provider>/<id>} operation family, the secret name its API key
 * is stored under, and where to get a key. Every model listed here is one the
 * venue catalogues, so its path is an operation the venue resolves.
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

	/** All providers, in display order; the first model of each is its default. */
	public static final List<Provider> ALL = List.of(
		new Provider("anthropic", "Anthropic", "ANTHROPIC_API_KEY", "https://console.anthropic.com/settings/keys",
			List.of(new Model("claude-opus-5-6", "Claude Opus 5.6"),
				new Model("claude-sonnet-5-6", "Claude Sonnet 5.6"),
				new Model("claude-fable-5-2", "Claude Fable 5.2"),
				new Model("claude-haiku-5-5", "Claude Haiku 5.5"),
				// Earlier models stay listed, as in Covia's catalogue, so an
				// install that chose one of these still sees it by name in Settings.
				new Model("claude-opus-5-5", "Claude Opus 5.5 (previous)"),
				new Model("claude-sonnet-5-5", "Claude Sonnet 5.5 (previous)"),
				new Model("claude-fable-5-1", "Claude Fable 5.1 (previous)"),
				new Model("claude-opus-5", "Claude Opus 5 (previous)"),
				new Model("claude-sonnet-5", "Claude Sonnet 5 (previous)"),
				new Model("claude-haiku-4-5-20251001", "Claude Haiku 4.5 (previous)")), false),
		// Sol first, as the default: Astra costs four times as much.
		new Provider("openai", "OpenAI", "OPENAI_API_KEY", "https://platform.openai.com/api-keys",
			List.of(new Model("gpt-6.2-sol", "GPT-6.2 Sol"),
				new Model("gpt-6.3-astra", "GPT-6.3 Astra"),
				new Model("gpt-6.1-terra", "GPT-6.1 Terra"),
				new Model("gpt-6-luna", "GPT-6 Luna"),
				new Model("gpt-5.6-terra", "GPT-5.6 Terra (previous)"),
				new Model("gpt-5.4-mini", "GPT-5.4 mini (previous)")), false),
		new Provider("xai", "Grok (xAI)", "XAI_API_KEY", "https://console.x.ai",
			List.of(new Model("grok-4.3", "Grok 4.3"),
				new Model("grok-4.7", "Grok 4.7"),
				new Model("grok-4.5", "Grok 4.5")), false),
		new Provider("gemini", "Gemini (Google)", "GOOGLE_API_KEY", "https://aistudio.google.com/app/apikey",
			List.of(new Model("gemini-helium", "Gemini Helium"),
				new Model("gemini-4-neon", "Gemini Neon"),
				new Model("gemini-4-carbon", "Gemini Carbon"),
				new Model("gemini-3.6-flash", "Gemini 3.6 Flash (previous)"),
				new Model("gemini-3.5-flash", "Gemini 3.5 Flash (previous)")), false),
		new Provider("deepseek", "DeepSeek", "DEEPSEEK_API_KEY", "https://platform.deepseek.com/api_keys",
			// DeepSeek's name for its latest Flash; V4 Flash is retired, and its name only redirected for now.
			List.of(new Model("deepseek-flash", "DeepSeek Flash"),
				new Model("deepseek-v4-pro", "DeepSeek V4 Pro"),
				new Model("deepseek-v4-flash", "DeepSeek V4 Flash (previous)")), false),
		new Provider("mistral", "Mistral", "MISTRAL_API_KEY", "https://console.mistral.ai/api-keys",
			List.of(new Model("mistral-medium-latest", "Mistral Medium"),
				new Model("mistral-large-latest", "Mistral Large"),
				new Model("mistral-5-flash", "Mistral 5 Flash"),
				new Model("mistral-5-nano", "Mistral 5 Nano")), false),
		// A pinned model first: the assistant lives on tool calls, and
		// openrouter/auto may route a turn to a model without them.
		new Provider("openrouter", "OpenRouter", "OPENROUTER_API_KEY", "https://openrouter.ai/keys",
			List.of(new Model("anthropic/claude-sonnet-5.6", "Claude Sonnet 5.6"),
				new Model("anthropic/claude-opus-5.6", "Claude Opus 5.6"),
				new Model("openai/gpt-6.2-sol", "GPT-6.2 Sol"),
				new Model("openai/gpt-6.3-astra", "GPT-6.3 Astra"),
				new Model("google/gemini-helium", "Gemini Helium"),
				new Model("deepseek/deepseek-v4.1-flash", "DeepSeek V4.1 Flash"),
				new Model("mistralai/mistral-large-4-0", "Mistral Large 4"),
				new Model("mistralai/mistral-medium-latest", "Mistral Medium"),
				new Model("openrouter/auto", "Auto (OpenRouter picks)"),
				new Model("anthropic/claude-sonnet-5", "Claude Sonnet 5 (previous)"),
				new Model("openai/gpt-5.4-mini", "GPT-5.4 mini (previous)"),
				new Model("google/gemini-3.5-flash", "Gemini 3.5 Flash (previous)"),
				new Model("deepseek/deepseek-v4-flash", "DeepSeek V4 Flash (previous)")), true),
		new Provider("ollama", "Ollama (local)", null, "https://ollama.com",
			List.of(new Model("qwen", "Qwen (local)")), true),
		new Provider(ECHO, "Echo bot (offline, no key)", null, null,
			List.of(new Model(ECHO, "Echo bot (repeats your message)")), false));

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
	 * listed model's label (the echo bot's included), else its id; any other
	 * operation as it is.
	 */
	public static String label(String modelOp) {
		if (modelOp == null) return "No model";
		if (tau.plan.IncludedModels.isIncluded(modelOp)) return tau.plan.IncludedModels.label(modelOp);
		Provider p = byId(providerOf(modelOp));
		String id = modelOf(modelOp);
		if (p == null || id == null) return modelOp;
		Model m = p.model(id);
		return (m != null) ? m.label() : id;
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
	 * What the agent runs for {@code modelOp}. A listed model, or any operation
	 * that is not a model path, runs as it is. An id the venue does not
	 * catalogue, for a provider that takes {@code anyModel}, runs through the
	 * provider's own operation with that id as the agent's model.
	 */
	public static Route route(String modelOp) {
		Provider p = byId(providerOf(modelOp));
		String modelId = modelOf(modelOp);
		if (p == null || !p.anyModel() || modelId.isEmpty() || p.model(modelId) != null) {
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
