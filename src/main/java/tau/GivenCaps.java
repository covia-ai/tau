package tau;

import java.util.Set;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;

/**
 * What an operation on an agent says of the permissions it gives, read in one
 * place for every check that turns on them: the change gate and the gods'
 * bridge. Covia takes an agent's config in several forms: a map, one wrapped
 * under {@code agent}, layers, JSON text and a reference to one kept
 * elsewhere. Only the plain map says here what it gives, so any other form is
 * {@link #readable not readable}, and nothing goes ahead on one.
 *
 * @param operation the operation's full path
 * @param readable  whether {@code named} and {@code caps} say all the call gives
 * @param named     whether the call names caps at all, null among them
 * @param caps      the caps it names, or null
 */
record GivenCaps(String operation, boolean readable, boolean named, ACell caps) {

	private static final String CREATE = "v/ops/agent/create", FROM_SKILLS = "v/ops/agent/from-skills",
		FORK = "v/ops/agent/fork", UPDATE = "v/ops/agent/update";
	private static final Set<String> CONFIGURING = Set.of(CREATE, FROM_SKILLS, FORK, UPDATE);
	/** The key of a config's wrapped form. */
	private static final AString FACET = Strings.intern("agent");

	/** How a caller is told to give a config that can be read. */
	static final String INLINE = "give the agent's config inline, as one map with its permissions in caps";

	/** What {@code input} to {@code operation} gives an agent; nothing for any but the operations that configure one. */
	static GivenCaps of(String operation, ACell input) {
		if (!CONFIGURING.contains(operation)) return new GivenCaps(operation, true, false, null);
		ACell config = RT.getIn(input, Fields.CONFIG);
		AMap<AString, ACell> map = RT.ensureMap(config);
		boolean plain = (config == null) || (map != null && !map.containsKey(FACET));
		boolean named = plain && map != null && map.containsKey(Fields.CAPS);
		// A definition brings a config of its own, and a fork its source's, whose caps stand unless the call names others.
		boolean elsewhere = RT.getIn(input, Fields.DEFINITION) != null || FORK.equals(operation);
		return new GivenCaps(operation, plain && (named || !elsewhere), named, named ? map.get(Fields.CAPS) : null);
	}

	/** Whether the call makes a new agent. */
	boolean makes() {
		return CONFIGURING.contains(operation) && !UPDATE.equals(operation);
	}

	/** Whether the call sets an agent's caps, or may: a new agent has some whether it names them or not. */
	boolean sets() {
		return makes() || named || !readable;
	}
}
