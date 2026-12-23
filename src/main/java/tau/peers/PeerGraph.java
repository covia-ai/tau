package tau.peers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Everything a source knows about other nodes at one moment: an immutable
 * snapshot, looked up by key. Read-only to the map; how the map draws it is
 * {@link MapSettings}', held apart.
 */
public final class PeerGraph {

	public static final PeerGraph EMPTY = new PeerGraph(List.of());

	private final Map<String, Node> byKey = new LinkedHashMap<>();

	/** A later node with the same key replaces an earlier one. */
	public PeerGraph(List<Node> nodes) {
		for (Node n : nodes) byKey.put(n.key(), n);
	}

	public List<Node> nodes() {
		return List.copyOf(byKey.values());
	}

	public Node get(String key) {
		return (key == null) ? null : byKey.get(key);
	}

	/** The nodes that belong to {@code key}: a person's or venue's agents, say. */
	public List<Node> partsOf(String key) {
		List<Node> out = new ArrayList<>();
		for (Node n : byKey.values()) if (key.equals(n.belongsTo())) out.add(n);
		return out;
	}

	/** Your own venue, the sun of the map: the venue whose relation is {@link Node#SELF}, or null. */
	public Node home() {
		for (Node n : byKey.values()) if (n.is(Node.VENUE) && Node.SELF.equals(n.relation())) return n;
		return null;
	}

	/** The node {@code n} belongs to, if the graph has it. */
	public Node owner(Node n) {
		return get(n.belongsTo());
	}

	public int size() {
		return byKey.size();
	}
}
