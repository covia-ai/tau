package tau.model;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.Agent;
import covia.venue.Engine;
import tau.chat.ChatSession;
import tau.plan.IncludedModels;

/**
 * The model one agent thinks with, where that choice comes from, and whose
 * key it uses: what its page says, and what <i>Change model</i> there writes.
 * The agent's record holds the choice. The standard assistant is kept on the
 * owner's default until it is given a model of its own, which its record then
 * marks ({@link #OWN}), since Tau writes a model there either way.
 *
 * @param op     the model, as the pickers name it
 * @param source where the choice comes from
 * @param maker  the agent whose model it follows, by name; null for none
 * @param ownKey the secret its own key is kept as, empty for one written in its
 *               configuration, null while it uses the owner's shared key
 */
public record AgentModel(String op, Source source, String maker, String ownKey) {

	/** Where an agent's model comes from. */
	public enum Source {
		/** Chosen for this agent, and changed only on its page. */
		OWN,
		/** The owner's default, which the standard assistant follows until it is given one of its own. */
		DEFAULT,
		/** The owner's default, which Tau keeps the gods on. */
		KEPT,
		/** The model of the agent that made it, on whose authority it thinks. */
		MAKER,
		/** Chosen for it by the agent that made it, on whose authority it thinks. */
		MADE_WITH
	}

	/** Marks the standard assistant's record while its model is its own, not the default. */
	public static final AString OWN = Strings.intern("ownModel");

	private static final AString K_LLM_OPERATION = Strings.intern("llmOperation"), K_MODEL = Strings.intern("model"),
		K_URL = Strings.intern("url"), K_API_KEY = Strings.intern("apiKey"),
		K_PROVIDER_OPTIONS = Strings.intern("providerOptions"), K_INPUT = Strings.intern("input"),
		K_MODEL_OPERATION = Strings.intern("modelOperation");

	/**
	 * The model of the agent {@code record} describes, running on
	 * {@code running}, its config with any model it takes from its maker.
	 *
	 * @param follows {@link Source#KEPT} for a god, {@link Source#DEFAULT} for the
	 *                standard assistant without a model of its own, null for any other
	 * @param maker   the name of the agent that made it, or null when no agent did
	 */
	public static AgentModel of(ACell record, ACell running, Source follows, String maker) {
		boolean names = text(RT.getIn(record, Fields.CONFIG), K_LLM_OPERATION) != null;
		Source source = (follows != null) ? follows : (maker == null) ? Source.OWN : names ? Source.MADE_WITH : Source.MAKER;
		String key = IncludedModels.onPlan(running) ? null : text(running, K_API_KEY);
		return new AgentModel(opOf(running), source, (follows != null) ? null : maker,
			(key == null) ? null : key.startsWith("s/") ? key.substring(2) : "");
	}

	/** The agent that made the one {@code record} describes, or null when the owner did, or it is gone. */
	public static Agent maker(Engine engine, ACell record) {
		AString maker = RT.ensureString(RT.getIn(record, Agent.KEY_CONTROLLER));
		return (maker == null) ? null : engine.getAgent(maker);
	}

	/** Whether the standard assistant configured as {@code config} has a model of its own. */
	public static boolean chosen(ACell config) {
		return CVMBool.TRUE.equals(RT.getIn(config, OWN)) && opOf(config) != null;
	}

	/** The model {@code config} runs, as the pickers name it; null when it names none. */
	public static String opOf(ACell config) {
		String model = text(config, K_MODEL);
		if (IncludedModels.onPlan(config) && model != null) return IncludedModels.modelOp(model);
		return Providers.fromRoute(text(config, K_LLM_OPERATION), model);
	}

	/** Whether the owner may change it on the agent's page: not when Tau keeps it, or its maker's authority limits it. */
	public boolean changeable() {
		return source == Source.OWN || source == Source.DEFAULT;
	}

	/** Where the choice comes from, in a sentence. */
	public String sourceWords() {
		return switch (source) {
			case OWN -> "Its own. Changing your default doesn't change it.";
			case DEFAULT -> "It follows your default, from Settings → Models.";
			case KEPT -> "The gods always use your default, from Settings → Models.";
			case MAKER -> "The same as " + maker + ", which made it. It changes with " + maker + "'s.";
			case MADE_WITH -> "Chosen by " + maker + ", which made it and can change it.";
		};
	}

	/** Whose key it uses, in words. */
	public String keyWords() {
		if (ownKey == null) return sharedKey(op);
		return ownKey.isEmpty() ? "A key of its own, kept in its configuration" : "A key of its own: " + ownKey + " in your Secrets";
	}

	/** Whose key an agent on {@code modelOp} uses when it has none of its own. */
	public static String sharedKey(String modelOp) {
		if (IncludedModels.isIncluded(modelOp)) return "None: your plan covers this model";
		Providers.Provider p = Providers.byId(Providers.providerOf(modelOp));
		if (p == null) return "Whichever its model operation names";
		return p.needsApiKey() ? "Your " + p.label() + " key, shared by all your agents" : "None needed";
	}

	/** Whether moving from {@link #op} to {@code next} leaves the key of its own behind: it is one provider's. */
	public boolean keepsKey(String next) {
		return ownKey != null && sameProvider(op, next);
	}

	/**
	 * What {@code agent:update} writes to put the agent {@code record}
	 * describes on {@code op}: the model, what Tau tells it of its model, and
	 * for the standard assistant whether the choice is its own ({@code own};
	 * null for any other agent). On another provider, the address, key and
	 * options meant for the last one go, so its key is never sent elsewhere.
	 */
	public static AMap<AString, ACell> change(ACell record, String op, Boolean own) {
		ACell config = RT.getIn(record, Fields.CONFIG);
		Providers.Route route = Providers.route(op);
		AMap<AString, ACell> next = Maps.of(K_LLM_OPERATION, route.operation(), K_MODEL, route.model());
		next = routed(IncludedModels.apply(next, op), config, op);
		if (own != null) next = next.assoc(OWN, own ? CVMBool.TRUE : null);
		for (AString key : new AString[] { Strings.create(ChatSession.CONTEXT_LOAD_KEY), tau.OlderInstall.CONTEXT_LOAD_KEY }) {
			AMap<AString, ACell> load = RT.ensureMap(RT.getIn(config, Fields.LOADS, key));
			AMap<AString, ACell> input = (load == null) ? null : RT.ensureMap(load.get(K_INPUT));
			if (input == null) continue;
			next = next.assoc(Fields.LOADS, Maps.of(key,
				load.assoc(K_INPUT, input.assoc(K_MODEL_OPERATION, Strings.create(op)))));
			break;
		}
		return next;
	}

	/**
	 * {@code update}, which puts the agent configured as {@code config} on
	 * {@code op}, with the address, key and options it has now kept on the same
	 * provider and cleared on another: an update merges, so what it leaves out
	 * stays. The plan's own route, already in {@code update}, stands.
	 */
	public static AMap<AString, ACell> routed(AMap<AString, ACell> update, ACell config, String op) {
		boolean included = IncludedModels.isIncluded(op), onPlan = IncludedModels.onPlan(config);
		Providers.Route route = Providers.route(op);
		boolean stays = included == onPlan && (sameProvider(opOf(config), op)
			|| RT.getIn(config, K_LLM_OPERATION) != null && Strings.create(route.operation()).equals(RT.getIn(config, K_LLM_OPERATION)));
		if (stays) return included ? update : update.dissoc(K_URL).dissoc(K_API_KEY);
		for (AString key : new AString[] { K_URL, K_API_KEY, K_PROVIDER_OPTIONS }) {
			if (RT.getIn(config, key) != null && RT.getIn(update, key) == null) update = update.assoc(key, null);
		}
		return update;
	}

	private static boolean sameProvider(String a, String b) {
		String p = Providers.providerOf(a);
		return p != null && p.equals(Providers.providerOf(b));
	}

	private static String text(ACell map, AString key) {
		AString v = RT.ensureString(RT.getIn(map, key));
		return (v == null) ? null : v.toString();
	}
}
