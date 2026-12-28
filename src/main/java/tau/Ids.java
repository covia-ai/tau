package tau;

import convex.core.data.ABlob;
import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Strings;
import covia.grid.Principals;

/**
 * Venue ids — job, session and Inbox request ids — as Tau holds them:
 * hex text without {@code 0x}. The venue keeps ids as blobs; an older record
 * may still hold one as text, which is taken as it is. Reading an id the other
 * way, from text a caller gave, is Covia's {@code HexId}.
 */
public final class Ids {

	private Ids() {}

	/** The id in a record's field as hex text, or null when the field holds no id. */
	public static String text(ACell cell) {
		if (cell instanceof ABlob b) return b.toHexString();
		if (cell instanceof AString s) return s.toString();
		return null;
	}

	/**
	 * The id of {@code owner}'s agent when {@code principal} names one, or null
	 * for anyone else's agent, for a person and for nobody. A name of any shape
	 * is taken, since rooms and records hold names that others chose.
	 */
	public static String agentOf(String owner, String principal) {
		if (owner == null || principal == null) return null;
		AString did = Strings.create(principal);
		AString agent = Principals.agentIdOf(did);
		return (agent != null && Principals.userOf(did).toString().equals(owner)) ? agent.toString() : null;
	}
}
