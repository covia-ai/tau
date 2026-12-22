package tau.model;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;

/**
 * What lets the agents the owner's assistant makes think. Covia runs an
 * agent's model calls with the authority of whoever made it, so a helper the
 * assistant made may call only a model the assistant itself may. Two grants
 * give it the one the owner chose for it: {@code secret/use} on that model's
 * key and {@code outbound/http} to its provider, both bound to the provider's
 * address and both ruled on by a gate ({@link #GATE}) that lets through only a
 * call of the assistant's own model. The key can't be read, sent elsewhere, or
 * used for any other request there.
 *
 * <p>The grants follow the model: {@link #bind} takes out those of an earlier
 * one. A helper names no model, and Covia then runs it on its maker's
 * (docs/PERMISSIONS.md).</p>
 */
public final class ModelUse {

	/** The gate on both grants. */
	public static final String GATE = "v/ops/tau/confirm-model";

	/** Why a call is refused, with the model that would not be. */
	public static final String OTHER_MODEL = "Only a call of the model the owner chose, %s, may use its key. "
		+ "An agent you make runs on it when its config names no llmOperation, model, url, apiKey or providerOptions, "
		+ "so leave those out, or for one already made, update its config with each of them null.";
	/** As {@link #OTHER_MODEL}, when the caller's own config names none. */
	public static final String NO_MODEL = "This agent has no model of its own to use a key for.";

	private static final AString WITH = Strings.intern("with"), CAN = Strings.intern("can"), NB = Strings.intern("nb"),
		URL = Strings.intern("url"), GATED_BY = Strings.intern("gate");
	private static final AString K_LLM_OPERATION = Strings.intern("llmOperation"), K_MODEL = Strings.intern("model"),
		K_API_KEY = Strings.intern("apiKey"), K_PROVIDER_OPTIONS = Strings.intern("providerOptions");

	/** Where Covia sends each provider's calls when a config names no address (its {@code langchain} adapter). */
	private static final Map<String, String> SITES = Map.of(
		"anthropic", "https://api.anthropic.com/",
		"openai", "https://api.openai.com/",
		"xai", "https://api.x.ai/",
		"gemini", "https://generativelanguage.googleapis.com/",
		"deepseek", "https://api.deepseek.com/",
		"mistral", "https://api.mistral.ai/",
		"openrouter", "https://openrouter.ai/");

	private ModelUse() {
	}

	/** Whether {@code cap} is one of these grants. */
	public static boolean grants(ACell cap) {
		ACell gate = RT.getIn(cap, NB, GATED_BY);
		return gate != null && GATE.equals(gate.toString());
	}

	/**
	 * {@code caps} with exactly the grants for the model {@code config} runs
	 * on, in place of any for an earlier one. Unrestricted, and caps that are
	 * not a list, stay as they are.
	 */
	public static ACell bind(ACell caps, ACell config) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return caps;
		List<ACell> out = new ArrayList<>();
		for (ACell c : list) if (!grants(c)) out.add(c);
		out.addAll(forModel(config));
		AVector<ACell> next = Vectors.create(out);
		return next.equals(list) ? caps : next;
	}

	/** The grants for the model {@code config} runs on; none for one Tau knows no address of, as the echo bot. */
	private static List<ACell> forModel(ACell config) {
		String op = text(config, K_LLM_OPERATION);
		Providers.Provider p = Providers.byId(Providers.providerOf(Providers.fromRoute(op, text(config, K_MODEL))));
		String site = site(p, text(config, URL));
		if (site == null) return List.of();
		List<ACell> out = new ArrayList<>();
		String key = text(config, K_API_KEY);
		if (key == null && p != null && p.needsApiKey()) key = "s/" + p.secretName();
		// A key written into the config is not a stored one: there is nothing to use.
		if (key != null && key.startsWith("s/")) out.add(cap(key, "secret/use", site));
		out.add(cap("outbound", "outbound/http", site));
		return out;
	}

	/** The site, with its trailing slash, {@code p}'s calls go to: {@code url}'s when the config names one. */
	private static String site(Providers.Provider p, String url) {
		if (url == null) {
			if (p == null) return null;
			if (!p.runsInstalled()) return SITES.get(p.id());
			url = PrivateAgent.ollamaUrl();
		}
		try {
			URI u = URI.create(url.trim());
			return (u.getScheme() == null || u.getRawAuthority() == null) ? null : u.getScheme() + "://" + u.getRawAuthority() + "/";
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/**
	 * Why one call is refused, or null when it calls the model {@code config},
	 * the caller's own, runs on: the same operation, the same model id, and the
	 * same provider options, which Covia sends as raw fields of the request, so
	 * another {@code model} or a list of fallbacks could be named there.
	 *
	 * @param operation the operation called
	 * @param input     its input
	 */
	public static String refusal(String operation, ACell input, ACell config) {
		String own = text(config, K_LLM_OPERATION), ownModel = text(config, K_MODEL);
		if (own == null) return NO_MODEL;
		String model = text(input, K_MODEL);
		// The input carries the operation's own default, so an id is compared only with what it may be.
		String expected = (ownModel != null) ? ownModel : Providers.modelOf(own);
		boolean same = own.equals(operation) && (model == null ? ownModel == null : expected == null || model.equals(expected))
			&& options(input).equals(options(config));
		return same ? null : OTHER_MODEL.formatted(Providers.shortLabel(Providers.fromRoute(own, ownModel)));
	}

	/** The provider options {@code map} names, none and an empty map alike. */
	private static ACell options(ACell map) {
		ACell v = RT.getIn(map, K_PROVIDER_OPTIONS);
		return (v == null) ? Maps.empty() : v;
	}

	private static AMap<AString, ACell> cap(String with, String can, String site) {
		return Maps.of(WITH, Strings.create(with), CAN, Strings.create(can),
			NB, Maps.of(URL, Strings.create(site), GATED_BY, Strings.create(GATE)));
	}

	private static String text(ACell map, AString key) {
		AString v = RT.ensureString(RT.getIn(map, key));
		return (v == null) ? null : v.toString();
	}
}
