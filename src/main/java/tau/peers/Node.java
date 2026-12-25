package tau.peers;

import java.util.List;
import java.util.Objects;

import convex.core.data.Strings;

/**
 * A Tau node is a display snapshot of an entity on the star map. Its source
 * owns the underlying record. Only the map key enters layout and selection.
 *
 * <p>{@code kind}, {@code relation} and {@code status} are open strings;
 * the constants below are the ones Tau draws specially, and anything
 * else is shown plainly. {@code belongsTo} is the key of the node this one is
 * part of (a user's venue, an agent's user), or null.
 *
 * <p>The key need not be a bare DID: a part of a principal the network knows
 * by one DID, such as a venue's operator, which acts as the venue itself, is
 * keyed by a DID URL under it ({@code <venueDID>#operator}).
 */
public record Node(Reference reference, String name, String kind, String relation, String status, String belongsTo,
		List<Fact> facts) {

	/** A stable layout key and the identifier the owner can inspect and copy. */
	public record Reference(String key, String label, String value) {
		public Reference {
			if (key == null || key.isBlank() || label == null || label.isBlank() || value == null || value.isBlank())
				throw new IllegalArgumentException("A map reference needs a key and a labelled identifier");
		}

		/** Keep local addresses and names out of saved placements. */
		public static Reference local(String kind, String scope, String label, String value) {
			String key = "local:" + kind + ":" + Strings.create(scope + "\n" + value).getHash().toHexString();
			return new Reference(key, label, value);
		}
	}

	/** Existing DID and DID URL keys retain their colours, positions and tracking. */
	public Node(String did, String name, String kind, String relation, String status, String belongsTo, List<Fact> facts) {
		this(new Reference(did, "DID", did), name, kind, relation, status, belongsTo, facts);
	}

	public String key() {
		return reference.key();
	}

	/** Venues and P2P nodes are stars, users are planets, agents are moons. */
	public static final String VENUE = "venue", PERSON = "person", AGENT = "agent", PEER = "peer";
	public static final String MCP = "mcp", WEBSITE = "website";

	/**
	 * Relations to you. Your own venue is {@code self}; on it, you are
	 * {@code self}, its operator {@code operator} and anyone else a
	 * {@code member}. Elsewhere, users are people you trust, services you use
	 * or known; venues are linked to you, listed in a directory, or unknown. An
	 * agent has no relation, except your main assistant, which is {@code main}.
	 */
	public static final String SELF = "self", OPERATOR = "operator", MEMBER = "member", TRUSTED = "trusted",
		USES = "uses", KNOWN = "known", LINKED = "linked", LISTED = "listed", UNKNOWN = "unknown", MAIN = "main";

	/** Statuses. */
	public static final String CONNECTED = "connected", IDLE = "idle", OFFLINE = "offline",
		NOT_CONNECTED = "not-connected", CONFIGURED = "configured", ADVERTISED = "advertised";

	public Node {
		Objects.requireNonNull(reference);
		facts = (facts == null) ? List.of() : List.copyOf(facts);
	}

	/** Both private labels and remote names can reach map labels and Swing tooltips. */
	static String peerName(String raw) {
		if (raw == null) return null;
		StringBuilder label = new StringBuilder();
		raw.codePoints().limit(64)
			.filter(c -> !Character.isISOControl(c) && Character.getType(c) != Character.FORMAT)
			.forEach(label::appendCodePoint);
		String name = label.toString().strip();
		return name.isEmpty() || name.regionMatches(true, 0, "<html>", 0, 6) ? null : name;
	}

	/** The name to show: the node's own, else its public identifier. */
	public String label() {
		return (name != null && !name.isBlank()) ? name : reference.value();
	}

	public boolean is(String kind) {
		return kind.equals(this.kind);
	}

	/**
	 * One thing a card can say about a node: a labelled value, or, for a
	 * {@code section}, a labelled list such as what the node may do.
	 */
	public record Fact(String label, List<String> values, boolean section) {

		public Fact {
			values = (values == null) ? List.of() : List.copyOf(values);
		}

		public static Fact of(String label, String value) {
			return new Fact(label, List.of(value), false);
		}

		public static Fact list(String label, String... values) {
			return new Fact(label, List.of(values), true);
		}

		/** The single value of a plain fact, or the items joined. */
		public String value() {
			return String.join(", ", values);
		}
	}
}
