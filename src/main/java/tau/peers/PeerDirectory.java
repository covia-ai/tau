package tau.peers;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import convex.auth.ucan.UCAN;
import convex.core.data.ACell;
import convex.core.data.AHashMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.lattice.MapComponent;
import convex.lattice.cursor.AForkableCursor;

/**
 * One principal's choices about node keys. Each record is an open map.
 * Only explicit membership pins a peer. Other settings can exist on their
 * own and edits preserve unrelated fields, including ones we don't render.
 * No discovery records, network permissions or contact instructions live here.
 */
public final class PeerDirectory {
	private static final AString SAVED = Strings.create("saved");
	private static final AString NAME = Strings.create("name");
	private static final AString HIDDEN = Strings.create("hidden");

	private final AForkableCursor<AHashMap<AString, ACell>> cursor;
	private final MapComponent<AString, ACell> records;
	private final String self;
	private final Runnable flush;

	public PeerDirectory(AForkableCursor<AHashMap<AString, ACell>> cursor, String self, Runnable flush) {
		this.self = self;
		this.cursor = cursor;
		records = new MapComponent<>(cursor);
		this.flush = flush;
	}

	/** Empty label means follow the peer's advertised name. */
	public record Snapshot(Map<String, String> saved, Set<String> hidden) {
		public static final Snapshot EMPTY = new Snapshot(Map.of(), Set.of());

		public Snapshot {
			saved = Map.copyOf(saved);
			hidden = Set.copyOf(hidden);
		}
	}

	public Snapshot read() {
		var all = records.get();
		if (all == null) return Snapshot.EMPTY;
		var saved = new HashMap<String, String>();
		var hidden = new HashSet<String>();
		all.forEach((did, value) -> {
			var entry = recordMap(value);
			if (CVMBool.TRUE.equals(entry.get(SAVED))) {
				saved.put(did.toString(), entry.get(NAME) instanceof AString name ? name.toString() : "");
			}
			if (CVMBool.TRUE.equals(entry.get(HIDDEN))) hidden.add(did.toString());
		});
		return new Snapshot(saved, hidden);
	}

	public static boolean validKey(String did) {
		if (did == null || !did.startsWith("did:key:z") || did.length() > 128) return false;
		AString id = Strings.create(did);
		var key = UCAN.fromDIDKey(id);
		return key != null && id.equals(UCAN.toDIDKey(key));
	}

	public void save(String did, String name) {
		if (self.equals(did)) throw new IllegalArgumentException("This node ID belongs to your own Home.");
		String label = name.strip();
		if (!label.isEmpty() && !label.equals(Node.peerName(label))) {
			throw new IllegalArgumentException("Use a plain name of up to 64 characters.");
		}
		edit(did, entry -> {
			var saved = entry.assoc(SAVED, CVMBool.TRUE);
			return label.isEmpty() ? saved.dissoc(NAME) : saved.assoc(NAME, Strings.create(label));
		});
	}

	public void forget(String did) {
		edit(did, entry -> entry.dissoc(SAVED).dissoc(NAME));
	}

	public void hide(String did, boolean hidden) {
		edit(did, entry -> hidden ? entry.assoc(HIDDEN, CVMBool.TRUE) : entry.dissoc(HIDDEN));
	}

	public void restoreAll() {
		cursor.updateAndGet(all -> {
			if (all == null) return null;
			var result = all;
			for (var item : all.entrySet()) {
				var entry = recordMap(item.getValue());
				if (entry.containsKey(HIDDEN)) result = replace(result, item.getKey(), entry.dissoc(HIDDEN));
			}
			return result;
		});
		flush.run();
	}

	private void edit(String did, UnaryOperator<AHashMap<AString, ACell>> change) {
		if (!validKey(did)) throw new IllegalArgumentException("Use the full node ID starting with did:key:z.");
		AString key = Strings.create(did);
		cursor.updateAndGet(all -> {
			if (all == null) all = Maps.empty();
			return replace(all, key, change.apply(recordMap(all.get(key))));
		});
		flush.run();
	}

	private static AHashMap<AString, ACell> recordMap(ACell value) {
		if (value == null) return Maps.empty();
		AHashMap<AString, ACell> entry = RT.ensureHashMap(value);
		if (entry == null) throw new IllegalStateException("Invalid peer directory record");
		return entry;
	}

	private static AHashMap<AString, ACell> replace(AHashMap<AString, ACell> all, AString key,
			AHashMap<AString, ACell> entry) {
		return entry.isEmpty() ? all.dissoc(key) : all.assoc(key, entry);
	}
}
