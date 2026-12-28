package tau.model;

import java.util.ArrayList;
import java.util.List;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.Agent;
import covia.venue.Engine;

/**
 * Whom a change of the owner's default model changes, by name: the agents
 * that follow it, and those with a model of their own, which it leaves alone.
 * Settings → Models says both before the owner saves.
 */
public record ModelReach(List<String> follow, List<String> keep) {

	/** Nobody known yet, as before the venue is up. */
	public static final ModelReach NONE = new ModelReach(List.of(), List.of());

	/** How many names a sentence gives before it counts the rest. */
	private static final int NAMED = 10;
	/** As many makers as Covia follows to find an agent's model. */
	private static final int MOST_MAKERS = 8;

	private static final AString[] ROUTE = { Strings.intern("llmOperation"), Strings.intern("url"), Strings.intern("apiKey") };

	/**
	 * Whether the agent {@code record} describes thinks with the model of the
	 * agent {@code did}: its own config names no model, and Covia then runs it
	 * on its maker's, or on its maker's maker's.
	 */
	public static boolean follows(Engine engine, ACell record, AString did) {
		ACell at = record;
		for (int i = 0; i < MOST_MAKERS && at != null; i++) {
			AMap<AString, ACell> config = RT.ensureMap(RT.getIn(at, Fields.CONFIG));
			if (config != null) for (AString key : ROUTE) if (config.get(key) != null) return false;
			AString maker = RT.ensureString(RT.getIn(at, Agent.KEY_CONTROLLER));
			if (maker == null) return false;
			if (maker.equals(did)) return true;
			Agent agent = engine.getAgent(maker);
			at = (agent == null) ? null : agent.getRecord();
		}
		return false;
	}

	/** Who uses the default as it stands, and who does not. */
	public String standing() {
		StringBuilder sb = new StringBuilder("New agents start with this model.");
		if (!follow.isEmpty()) {
			sb.append(' ').append(names(follow)).append(one(follow) ? " uses it too, and changes" : " use it too, and change")
				.append(" when you change it.");
		}
		return sb.append(kept()).toString();
	}

	/** What making {@code model} the default would change, and what it would not. */
	public String changing(String model) {
		String first = follow.isEmpty() ? "New agents will start with " + model + "."
			: "Saving changes " + names(follow) + " to " + model + ". New agents will start with it.";
		return first + kept();
	}

	/** As {@link #changing}, for a {@code model} nobody runs on until the owner's {@code provider} key is saved. */
	public String waiting(String model, String provider) {
		String key = " your " + provider + " key is saved.";
		return "New agents start with " + model + (follow.isEmpty() ? ", which can't answer until" + key
			: ". " + names(follow) + " will use it once" + key) + kept();
	}

	private String kept() {
		if (keep.isEmpty()) return "";
		return " " + names(keep) + (one(keep) ? " has a model of its own, which stays as it is."
			: " have models of their own, which stay as they are.");
	}

	private static boolean one(List<String> names) {
		return names.size() == 1;
	}

	/** Names as a sentence lists them: "Odin, Thor and Eir". */
	static String names(List<String> names) {
		List<String> parts = new ArrayList<>(names);
		if (names.size() > NAMED) {
			parts = new ArrayList<>(names.subList(0, NAMED));
			parts.add((names.size() - NAMED) + " more");
		}
		if (parts.size() == 1) return parts.get(0);
		return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
	}
}
