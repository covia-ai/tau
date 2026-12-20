package tau;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;

/**
 * One <em>Always allow</em> the owner gave: {@code agent} may make this kind of
 * change in this place without asking. {@link ChangeGate} looks for one before
 * it asks; {@link TauAdapter#allowedChanges} keeps them, for the gate and for
 * any screen that lists them.
 *
 * @param agent  the agent's id
 * @param delete whether it may delete there; otherwise it may replace
 * @param place  where, as the gate names it: {@code w/notes}, {@code file://files}, {@code dlfs/vault}
 * @param since  when the owner allowed it, in epoch millis
 */
public record AllowedChange(String agent, boolean delete, String place, long since) {

	private static final String CHANGE = "change", PLACE = "place", SINCE = "since";
	private static final String DELETE = "delete", REPLACE = "replace";

	/** The name it is kept under, below its agent: the same for the same change in the same place. */
	String key() {
		return Strings.create(verb() + " " + place).getHash().toHexString();
	}

	AMap<AString, ACell> toCell() {
		return Maps.of(CHANGE, verb(), PLACE, place, SINCE, since);
	}

	/** {@code cell} as {@link #toCell} wrote it for {@code agent}, or null when it is not one. */
	static AllowedChange of(String agent, ACell cell) {
		String change = String.valueOf(RT.getIn(cell, CHANGE));
		if (!(RT.getIn(cell, PLACE) instanceof AString place) || !(change.equals(DELETE) || change.equals(REPLACE))) return null;
		return new AllowedChange(agent, change.equals(DELETE), place.toString(),
			(RT.getIn(cell, SINCE) instanceof convex.core.data.prim.CVMLong n) ? n.longValue() : 0);
	}

	private String verb() {
		return delete ? DELETE : REPLACE;
	}

	/** What it allows, in plain words: "replace anything in the vault", "delete notes in your workspace, and anything inside it". */
	public String words() {
		if (place.startsWith("file://")) return verb() + " anything in your file folder " + place.substring("file://".length());
		if (place.equals("dlfs/vault")) return verb() + " anything in the vault";
		if (place.startsWith("dlfs/")) return verb() + " anything in your drive " + place.substring("dlfs/".length());
		return verb() + " " + (place.startsWith("w/") ? place.substring(2) : place) + " in your workspace, and anything inside it";
	}
}
