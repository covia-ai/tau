package tau.model;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * The model providers Tau offers in Settings and agent creation: each maps to
 * a {@code v/models/<provider>/<id>} operation family, the secret name its API
 * key is stored under, and where to get a key. The models named here are those
 * of Covia's own catalogue, shown until the provider has been asked for its
 * list ({@link tau.ModelLists}).
 *
 * <p>Any model a provider serves is named {@code v/models/<provider>/<id>},
 * whether or not the venue has a preset there; {@link #route} turns that into
 * what the agent runs. One with {@code anyModel} (OpenRouter fronts every
 * vendor, Ollama whatever the owner has pulled) also takes an id typed in.</p>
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

	/** What the venue publishes {@code v/models} from. Before {@link #ALL}, which is made from it. */
	private static final ACell CATALOGUE = catalogue();

	/** All providers, in display order; the first model of each is its default. */
	public static final List<Provider> ALL = List.of(
		new Provider("anthropic", "Anthropic", "ANTHROPIC_API_KEY", "https://console.anthropic.com/settings/keys",
			bundled("anthropic", "claude-opus-5-5"), false),
		new Provider("openai", "OpenAI", "OPENAI_API_KEY", "https://platform.openai.com/api-keys",
			bundled("openai", "gpt-5.6-terra"), false),
		new Provider("xai", "Grok (xAI)", "XAI_API_KEY", "https://console.x.ai",
			bundled("xai", "grok-4.3"), false),
		new Provider("gemini", "Gemini (Google)", "GOOGLE_API_KEY", "https://aistudio.google.com/app/apikey",
			bundled("gemini", "gemini-3.6-flash"), false),
		new Provider("deepseek", "DeepSeek", "DEEPSEEK_API_KEY", "https://platform.deepseek.com/api_keys",
			bundled("deepseek", "deepseek-v4-flash"), false),
		new Provider("mistral", "Mistral", "MISTRAL_API_KEY", "https://console.mistral.ai/api-keys",
			bundled("mistral", "mistral-medium-latest"), false),
		// A pinned model first: the assistant lives on tool calls, and
		// openrouter/auto may route a turn to a model without them.
		new Provider("openrouter", "OpenRouter", "OPENROUTER_API_KEY", "https://openrouter.ai/keys",
			bundled("openrouter", "anthropic/claude-sonnet-5"), true),
		new Provider("ollama", "Ollama (local)", null, "https://ollama.com",
			bundled("ollama", "qwen2.5"), true),
		new Provider(ECHO, "Echo bot (offline, no key)", null, null,
			List.of(new Model(ECHO, "Echo bot (repeats your message)")), false));

	private Providers() {
	}

	private static ACell catalogue() {
		try (InputStream in = Providers.class.getResourceAsStream("/adapters/langchain/model-catalog.json")) {
			return JSON.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** The provider's models in Covia's catalogue. */
	private static List<Model> bundled(String providerId, String defaultId) {
		List<Model> models = new ArrayList<>();
		for (ACell provider : RT.ensureVector(RT.getIn(CATALOGUE, "providers"))) {
			if (!providerId.equals(RT.getIn(provider, "name").toString())) continue;
			for (ACell model : RT.ensureVector(RT.getIn(provider, "models"))) {
				String id = RT.getIn(model, "id").toString();
				models.add(new Model(id, nameOf(id)));
			}
		}
		return startingWith(defaultId, models);
	}

	/** {@code models} in their order, but the one with {@code defaultId} first. */
	public static List<Model> startingWith(String defaultId, Collection<Model> models) {
		return models.stream().sorted(Comparator.comparing((Model m) -> !m.id().equals(defaultId))).toList();
	}

	/** A name made from a model's id: {@code claude-opus-5-5} is Claude Opus 5.5. */
	public static String nameOf(String modelId) {
		String words = modelId.substring(modelId.lastIndexOf('/') + 1)
			.replaceAll("(?<=\\d)-(?=\\d{1,2}(?!\\d))", ".").replace('-', ' ');
		return Pattern.compile("\\b[a-z]").matcher(words).replaceAll(m -> m.group().toUpperCase(Locale.ROOT))
			.replace("Gpt ", "GPT-").replace("Deepseek", "DeepSeek");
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
	 * listed model's label (the echo bot's included), else one made from its
	 * id; any other operation as it is.
	 */
	public static String label(String modelOp) {
		if (modelOp == null) return "No model";
		if (tau.plan.IncludedModels.isIncluded(modelOp)) return tau.plan.IncludedModels.label(modelOp);
		Provider p = byId(providerOf(modelOp));
		String id = modelOf(modelOp);
		return (p == null || id == null) ? modelOp : named(p, id).label();
	}

	/** {@code p}'s model {@code id}, listed or not. One installed on this computer goes by the id it was installed under. */
	public static Model named(Provider p, String id) {
		Model listed = p.model(id);
		if (listed != null) return listed;
		return new Model(id, p.runsInstalled() ? id : nameOf(id));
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
	 * for, or any operation that is not a model path, runs as it is. Any other
	 * id runs through its provider's own operation, as the agent's model.
	 */
	public static Route route(String modelOp) {
		Provider p = byId(providerOf(modelOp));
		String modelId = modelOf(modelOp);
		if (p == null || modelId.isEmpty() || p.model(modelId) != null) return new Route(modelOp, null);
		return new Route("v/ops/langchain/" + p.id(), modelId);
	}

	/**
	 * What the venue's {@code langchain:models} {@code report} says is
	 * installed for each provider that runs only that (Ollama), by provider id:
	 * its chat models by name, Tau's recommended one first. An empty list when
	 * it has none or is not running, and no entry when the venue did not say.
	 */
	public static Map<String, List<Model>> installed(ACell report) {
		Map<String, List<Model>> installed = new LinkedHashMap<>();
		if (!(RT.getIn(report, "providers") instanceof AVector<?> providers)) return installed;
		for (long i = 0; i < providers.count(); i++) {
			ACell entry = (ACell) providers.get(i);
			Provider p = byId(String.valueOf(RT.getIn(entry, "provider")));
			if (p == null || !p.runsInstalled() || !(RT.getIn(entry, "installedModels") instanceof AVector<?> ids)) continue;
			List<String> list = new ArrayList<>();
			for (long j = 0; j < ids.count(); j++) {
				AString id = RT.ensureString((ACell) ids.get(j));
				if (id != null && !id.toString().contains("embed")) list.add(id.toString());
			}
			list.sort(Comparator.comparing((String id) -> !id.equals(PrivateAgent.RECOMMENDED_MODEL))
				.thenComparing(Comparator.naturalOrder()));
			installed.put(p.id(), list.stream().map(id -> new Model(id, id)).toList());
		}
		return installed;
	}

	/** Whether {@code installed} has {@code modelId}; an id without a tag is its {@code :latest}, as Ollama reads it. */
	public static boolean has(List<Model> installed, String modelId) {
		String tagged = (modelId.indexOf(':') < 0) ? modelId + ":latest" : modelId;
		return installed.stream().anyMatch(m -> m.id().equals(modelId) || m.id().equals(tagged));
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
