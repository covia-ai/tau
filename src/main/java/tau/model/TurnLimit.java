package tau.model;

import java.util.Locale;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.api.Fields;
import covia.grid.Asset;
import covia.venue.Agent;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * How many tool steps an agent may take in one turn before Covia stops it.
 * A step is one reply of the model in which it calls tools, however many it
 * calls at once. The agent's own limit is {@code config.maxToolIterations};
 * without one, a default applies.
 *
 * @param own        the agent's own limit, null when it follows the default
 * @param standard   the default, in force while {@code own} is null
 * @param perSubgoal whether each goal and subgoal the agent works on has the
 *                   limit to itself, as in a goal tree, rather than the turn
 */
public record TurnLimit(Long own, long standard, boolean perSubgoal) {

	/** The most Covia counts to. */
	public static final long MOST = Integer.MAX_VALUE;

	/**
	 * What a goal tree allows each subgoal unless its agent says otherwise,
	 * whatever the venue's default: {@code GoalTreeAdapter.MAX_ITERATIONS},
	 * which Covia doesn't publish.
	 */
	static final long GOAL_TREE = 50;

	/**
	 * The limit on the agent {@code record} describes, on {@code engine} for
	 * its owner {@code ctx}; null where Covia applies none: an agent it
	 * reaches elsewhere, or one whose turns run through an operation that
	 * isn't Covia's own agent loop.
	 */
	public static TurnLimit of(Engine engine, ACell record, RequestContext ctx) {
		if (record == null || RT.getIn(record, Agent.KEY_AGENT) != null) return null;
		ACell config = RT.getIn(record, Fields.CONFIG);
		AString operation = RT.ensureString(RT.getIn(config, Fields.OPERATION));
		if (operation == null) operation = engine.config().getDefaultTransitionOp();
		Asset asset;
		try {
			asset = engine.resolveLocalAsset(operation, ctx);
		} catch (RuntimeException e) {
			return null; // an operation that can't be read has no limit to show
		}
		AString adapter = (asset == null) ? null : RT.ensureString(RT.getIn(asset.meta(), Fields.OPERATION, Fields.ADAPTER));
		if (adapter == null) return null;
		boolean tree = adapter.toString().startsWith("goaltree:");
		if (!tree && !adapter.toString().startsWith("llmagent:")) return null;
		// Covia passes over a value that isn't a count of at least one.
		ACell set = RT.getIn(config, AbstractLLMAdapter.K_MAX_TOOL_ITERATIONS);
		Long own = (set instanceof CVMLong n && n.longValue() >= 1) ? Math.min(n.longValue(), MOST) : null;
		// A goal tree with such a value takes the venue's default, not its built-in one.
		return new TurnLimit(own, (tree && (set == null || own != null)) ? GOAL_TREE
			: engine.config().getMaxToolIterations(), tree);
	}

	/**
	 * The limit {@code typed} asks for, null when it is empty and so asks for
	 * the default.
	 *
	 * @throws IllegalArgumentException in words for the owner, when it is not
	 *         a count Covia would follow
	 */
	public static Long parse(String typed) {
		String text = typed.strip();
		if (text.isEmpty()) return null;
		if (text.matches("[0-9]+|[0-9]{1,3}(,[0-9]{3})+")) {
			String digits = text.replace(",", "").replaceFirst("^0+(?=[0-9])", "");
			long n = (digits.length() > 10) ? Long.MAX_VALUE : Long.parseLong(digits);
			if (n > MOST) throw new IllegalArgumentException("Enter " + words(MOST) + " or less.");
			if (n >= 1) return n;
		}
		throw new IllegalArgumentException("Enter a whole number, 1 or more, or leave it empty for the default.");
	}

	/** A count as it is shown, and as {@link #parse} takes it: {@code 1,000}. */
	public static String words(long n) {
		return String.format(Locale.ROOT, "%,d", n);
	}
}
