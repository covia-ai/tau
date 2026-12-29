package tau.peers;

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
import convex.lattice.cursor.AForkableCursor;
import covia.adapter.SavedPeers;
import covia.exception.InvalidInputException;

/** The acting person's Covia bookmarks and Tau-only map preferences. */
public final class PeerDirectory {
	private static final AString HIDDEN = Strings.create("hidden");

	private final AForkableCursor<AHashMap<AString, ACell>> settings;
	private final SavedPeers bookmarks;
	private final String self;
	private final Runnable flush;

	public PeerDirectory(AForkableCursor<AHashMap<AString, ACell>> settings, SavedPeers bookmarks,
			String self, Runnable flush) {
		this.self = self;
		this.settings = settings;
		this.bookmarks = bookmarks;
		this.flush = flush;
	}

	public boolean canSave() {
		return bookmarks != null;
	}

	/** An empty value still signals removal of the last bookmark to the map watcher. */
	public ACell savedValue() {
		ACell value = bookmarks == null ? null : bookmarks.value();
		return value == null ? Maps.empty() : value;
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
		var hidden = new HashSet<String>();
		var all = settings.getOrDefault(null);
		if (all != null) all.forEach((did, value) -> {
			if (CVMBool.TRUE.equals(recordMap(value).get(HIDDEN))) hidden.add(did.toString());
		});
		return new Snapshot(canSave() ? bookmarks.list() : Map.of(), hidden);
	}

	public static boolean validKey(String did) {
		if (did == null || !did.startsWith("did:key:z") || did.length() > 128) return false;
		AString id = Strings.create(did);
		var key = UCAN.fromDIDKey(id);
		return key != null && id.equals(UCAN.toDIDKey(key));
	}

	public void save(String did, String name) {
		if (!canSave()) throw new IllegalStateException("Peer directory unavailable");
		if (self.equals(did)) throw new IllegalArgumentException("This node ID belongs to your own Home.");
		try {
			bookmarks.save(did, name);
		} catch (InvalidInputException e) {
			throw new IllegalArgumentException(e.getMessage(), e);
		}
		flush.run();
	}

	public void forget(String did) {
		if (!canSave()) throw new IllegalStateException("Peer directory unavailable");
		bookmarks.forget(did);
		flush.run();
	}

	public void hide(String did, boolean hidden) {
		edit(did, entry -> hidden ? entry.assoc(HIDDEN, CVMBool.TRUE) : entry.dissoc(HIDDEN));
	}

	public void restoreAll() {
		settings.updateAndGet(all -> {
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
		settings.updateAndGet(all -> {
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
