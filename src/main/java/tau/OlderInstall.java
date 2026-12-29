package tau;

import java.util.function.Predicate;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;

/**
 * The names an install from before the rename still holds, when Tau was called
 * Brightside, and what this build does with each: the one home for old names
 * that are read or replaced. The names kept for good, because the store or a
 * running older build depends on them, stay where they are used
 * ({@code docs/ARCHITECTURE.md}, "Names from before the rename").
 */
public final class OlderInstall {

	/** The main assistant's id where {@code config.json} names none. */
	static final String AGENT_ID = "Brightside";
	/** Where the shipped skills were; an agent may pin one there or list the directory. */
	public static final String SKILLSET = "v/skills/brightside";
	/** The log-reading skill's path below {@link #SKILLSET}, the one whose own name changed. */
	static final String LOGS = SKILLSET + "/diagnostics/brightside-logs";
	/** The owner's Discord bot. */
	static final String DISCORD_BOT = "brightside";
	/** The load that told an agent its owner's name and model. */
	public static final AString CONTEXT_LOAD_KEY = Strings.intern("brightside-context");
	/** The app's version in the record of the versions a store last started under. */
	static final String VERSION_KEY = "brightside";

	private OlderInstall() {
	}

	/**
	 * {@code config} with the assistant this person already has: where
	 * {@code config.json} names none, an older install's is {@link #AGENT_ID},
	 * and the default of today would make a new, empty one beside it. Only while
	 * there is no agent of today's default id, so nobody's assistant changes.
	 */
	static AppConfig assistant(AppConfig config, Predicate<String> agentExists) {
		if (config.namesAssistant() || agentExists.test(AppConfig.DEFAULT_AGENT_ID) || !agentExists.test(AGENT_ID)) return config;
		return config.withAssistant(AGENT_ID);
	}

	/** Where the skill now at {@code path} was. */
	static String skillPath(String path) {
		if (path.equals(TauSkillsAdapter.TAU_LOGS)) return LOGS;
		return SKILLSET + path.substring(TauSkillsAdapter.SKILLSET.length());
	}

	/**
	 * What an update writes to {@code loads} to mask the old context load,
	 * empty when there is none. An update merges, so leaving the entry out
	 * would keep it, and the agent would be told its model and its owner's name
	 * twice, the first time out of date; Covia reads a null entry as no load.
	 */
	public static AMap<AString, ACell> withoutOldContext(AMap<AString, ACell> loads) {
		return loads.containsKey(CONTEXT_LOAD_KEY) ? Maps.of(CONTEXT_LOAD_KEY, null) : Maps.empty();
	}
}
