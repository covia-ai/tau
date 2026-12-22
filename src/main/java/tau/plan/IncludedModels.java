package tau.plan;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;

/**
 * The plan's included models as an agent runs them. Tau names an included
 * model {@code v/models/included/<vendor>/<model>}; the agent runs it through
 * the venue's OpenRouter operation, pointed at the plan service with the
 * identity token Tau writes for model calls, so every request goes through the plan's limits. Nothing here applies
 * while the plan is off: an agent's configuration is then exactly as before.
 */
public final class IncludedModels {

	/** The provider segment of an included model's name. */
	public static final String PROVIDER = "included";

	public static final String PREFIX = "v/models/" + PROVIDER + "/";

	/** The operation an included model runs through: the plan speaks OpenRouter's format. */
	public static final String OPERATION = "v/ops/langchain/openrouter";

	/** The token for model calls as the model route reads it. */
	public static final String TOKEN_REF = "s/" + PlanState.TOKEN_SECRET;

	private static final AString K_URL = Strings.intern("url");
	private static final AString K_API_KEY = Strings.intern("apiKey");
	private static final AString K_LLM_OPERATION = Strings.intern("llmOperation");
	private static final AString K_MODEL = Strings.intern("model");

	private static volatile PlanSettings settings = PlanSettings.OFF;
	private static volatile java.util.Map<String, String> labels = java.util.Map.of();

	private IncludedModels() {
	}

	/** Set once at start from config.json's {@code plan} section. */
	public static void configure(PlanSettings s) {
		settings = (s == null) ? PlanSettings.OFF : s;
	}

	public static PlanSettings settings() {
		return settings;
	}

	/** Remembers the names the plan gives its models, for the model chip. */
	public static void remember(java.util.List<PlanStatus.IncludedModel> models) {
		java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
		for (PlanStatus.IncludedModel x : models) if (x.id() != null) m.put(x.id(), x.label() == null ? x.id() : x.label());
		labels = java.util.Map.copyOf(m);
	}

	/** An included model's name as shown, or its id when the plan has not named it. */
	public static String label(String modelOp) {
		String id = modelOf(modelOp);
		return id == null ? null : labels.getOrDefault(id, id);
	}

	/** Whether an agent's configuration runs it on the plan: its route carries the plan's token. */
	public static boolean onPlan(ACell agentConfig) {
		return agentConfig != null
			&& Strings.create(TOKEN_REF).equals(convex.core.lang.RT.getIn(agentConfig, K_API_KEY));
	}

	public static boolean isIncluded(String modelOp) {
		return modelOp != null && modelOp.startsWith(PREFIX) && modelOp.length() > PREFIX.length();
	}

	/** {@code v/models/included/<id>} for the plan's model id. */
	public static String modelOp(String modelId) {
		return PREFIX + modelId;
	}

	/** The plan's model id in an included model's name, or null. */
	public static String modelOf(String modelOp) {
		return isIncluded(modelOp) ? modelOp.substring(PREFIX.length()) : null;
	}

	/**
	 * {@code config} with the model route applied for {@code modelOp}. With the
	 * plan off, unchanged. With it on, an included model gets the plan's route,
	 * and any other model clears the agent's {@code url} and {@code apiKey},
	 * since an agent update merges and would otherwise keep the plan's. Tau
	 * sets neither for any other model, so nothing of the owner's is lost.
	 */
	public static AMap<AString, ACell> apply(AMap<AString, ACell> config, String modelOp) {
		return apply(config, modelOp, settings);
	}

	/** As {@link #apply(AMap, String)}, for the given settings. */
	public static AMap<AString, ACell> apply(AMap<AString, ACell> config, String modelOp, PlanSettings s) {
		if (!s.enabled()) return config;
		if (isIncluded(modelOp)) {
			return config.assoc(K_LLM_OPERATION, Strings.create(OPERATION))
				.assoc(K_MODEL, Strings.create(modelOf(modelOp)))
				.assoc(K_URL, Strings.create(s.modelBase()))
				.assoc(K_API_KEY, Strings.create(TOKEN_REF));
		}
		return config.assoc(K_URL, null).assoc(K_API_KEY, null);
	}
}
