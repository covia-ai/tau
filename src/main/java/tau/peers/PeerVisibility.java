package tau.peers;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import convex.core.data.Strings;

/** A local display preference. Keep names and raw node IDs out of the preferences file. */
public record PeerVisibility(Set<String> removed) {
	public static final PeerVisibility DEFAULT = new PeerVisibility(Set.of());

	public PeerVisibility {
		removed = Set.copyOf(removed);
	}

	public static String preference(String principal) {
		return "peers.removed." + hash(principal);
	}

	public static PeerVisibility parse(String value) {
		return value == null || value.isBlank() ? DEFAULT
			: new PeerVisibility(new HashSet<>(List.of(value.split(","))));
	}

	public String encode() {
		return String.join(",", removed);
	}

	public boolean hidden(String key) {
		return !removed.isEmpty() && removed.contains(hash(key));
	}

	public PeerVisibility withHidden(String key, boolean hidden) {
		Set<String> next = new HashSet<>(removed);
		if (hidden) next.add(hash(key));
		else next.remove(hash(key));
		return new PeerVisibility(next);
	}

	private static String hash(String id) {
		return Strings.create(id).getHash().toHexString();
	}
}
