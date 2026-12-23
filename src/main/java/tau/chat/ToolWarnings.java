package tau.chat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells the owner when the venue says an agent's model may not be able
 * to use tools (docs/ONBOARDING.md, Settings afterwards). The venue checks this
 * whenever an agent is created or updated and answers with warnings in its own
 * words; Tau asks the model nothing itself.
 */
public final class ToolWarnings {

	/**
	 * How each of the venue's warnings about a model and tools begins
	 * (Covia's {@code AgentAdapter.toolCapabilityWarning}). Its warnings are
	 * plain sentences with no kind, so this is how the one is told from the
	 * rest; {@code ChatSessionTest} fails if the venue words it otherwise.
	 */
	private static final String ADVISORY = "agent declares tools but";

	/** The latest advisory the venue gave for each agent, by the agent's address. */
	private final Map<String, String> latest = new ConcurrentHashMap<>();
	/** The advisory the owner was last told for each agent. */
	private final Map<String, String> told = new ConcurrentHashMap<>();

	/** The venue's advisory that the model may not use tools, among {@code warnings}; null when it gave none. */
	public static String in(List<String> warnings) {
		if (warnings == null) return null;
		for (String w : warnings) if (w != null && w.startsWith(ADVISORY)) return w;
		return null;
	}

	/** Keep other setup warnings in the creation dialog. The agent's chat explains the model advisory once. */
	public static List<String> forDialog(List<String> warnings) {
		return warnings.stream().filter(w -> !w.startsWith(ADVISORY)).toList();
	}

	/**
	 * Takes what the venue said when {@code agent} was last created or updated.
	 * Null, from a session that did neither, changes nothing; a list without
	 * the advisory clears it, so a later one is told afresh.
	 */
	public void note(String agent, List<String> warnings) {
		if (warnings == null) return;
		String advisory = in(warnings);
		if (advisory == null) {
			latest.remove(agent);
			told.remove(agent);
		} else {
			latest.put(agent, advisory);
		}
	}

	/**
	 * Whether {@code agent} has an advisory the owner has not been told; it
	 * then counts as told. One that cleared and came back is told again: the
	 * owner chose such a model again.
	 */
	public boolean untold(String agent) {
		String advisory = latest.get(agent);
		return advisory != null && !advisory.equals(told.put(agent, advisory));
	}

	/**
	 * What the owner is told, naming the model as the pickers do.
	 * {@code standard}: the agent is the owner's assistant, whose model
	 * Settings chooses; any other agent keeps the model it was made with.
	 */
	public static String sentence(String model, boolean standard) {
		return model + " may not be able to use tools. Without them an agent can only talk: it cannot read files, "
			+ "remember or use the web. " + (standard ? "Choose another model in Settings → Models."
				: "An agent made with another model can.");
	}
}
