package tau.ui.inspect;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import covia.api.Fields;
import tau.chat.SetupDefaults;

/** What an agent's page lets its owner change, each with its own place there, where what came of a change is said. */
public enum AgentSetting {
	INSTRUCTIONS, PERMISSIONS, MODEL, KNOWS, TOOLS, LIMIT, KEY, ACCEPTS;

	/** Where the page shows {@code part} of an agent's setup. */
	public static AgentSetting of(SetupDefaults.Part part) {
		return switch (part) {
			case CONTEXT -> KNOWS;
			case TASKS -> LIMIT;
			default -> TOOLS;
		};
	}

	/** Where the page shows the list that {@code change} is to. */
	public static AgentSetting of(AMap<AString, ACell> change) {
		return (change.containsKey(SetupDefaults.Part.CONTEXT.key) || change.containsKey(Fields.LOADS)) ? KNOWS : TOOLS;
	}
}
