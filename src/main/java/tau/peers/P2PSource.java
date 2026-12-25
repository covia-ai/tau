package tau.peers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.P2PAdapter;
import covia.exception.InvalidInputException;
import covia.venue.AgentAddress;
import covia.venue.Engine;
import tau.EmbeddedVenue;

/** Read-only view of the embedded venue's P2P adapter. Listening here never joins or dials. */
public final class P2PSource implements PeerSource {

	private static final Logger log = LoggerFactory.getLogger(P2PSource.class);
	private static final AString PEERS = Strings.create("v/ops/p2p/peers");
	private static final AString CONNECTIONS = Strings.create("v/ops/p2p/connections");
	private static final AString DISCOVER = Strings.create("v/ops/p2p/discover");
	// MapLayout spreads roots pairwise. Bound the work on the event thread even on a large network.
	static final int LIMIT = 64;

	public enum State { LOADING, OFF, JOINED, UNAVAILABLE }

	/** Discovery is a temporary view of this Home's registry, never a claim about another node's routes. */
	public enum Scope { MINE, SAVED, ALL, FORWARDERS, VIA_RELAY, LISTING, REMOVED }

	/** One principal's local selections by node key. An empty value means no personal label. */
	public record View(PeerDirectory.Snapshot directory, Scope scope, String search, PeerVisibility visibility) {
		public View(Map<String, String> saved, Scope scope, String search, PeerVisibility visibility) {
			this(new PeerDirectory.Snapshot(saved, java.util.Set.of()), scope, search, visibility);
		}

		public Map<String, String> saved() {
			return directory.saved();
		}

		public View(Map<String, String> saved, Scope scope, String search) {
			this(saved, scope, search, PeerVisibility.DEFAULT);
		}

		public static final View MINE = new View(Map.of(), Scope.MINE, "");
		public static final View ALL = new View(Map.of(), Scope.ALL, "");

		public View {
			search = search.strip();
			if (scope != Scope.LISTING) search = search.toLowerCase(Locale.ROOT);
		}

		private boolean includes(Node peer, String advertised, boolean forwarding, boolean indirect, List<String> points,
				boolean configured) {
			boolean hidden = directory.hidden().contains(peer.key()) || visibility.hidden(peer.key());
			if (hidden != (scope == Scope.REMOVED)) return false;
			boolean include = switch (scope) {
				case MINE -> configured || Node.CONNECTED.equals(peer.status()) || saved().containsKey(peer.key());
				case SAVED -> saved().containsKey(peer.key());
				case ALL, REMOVED -> true;
				case FORWARDERS -> forwarding;
				case VIA_RELAY -> indirect || !points.isEmpty();
				case LISTING -> points.contains(search);
			};
			return include && (scope == Scope.LISTING || search.isEmpty() || peer.key().toLowerCase(Locale.ROOT).contains(search)
				|| peer.label().toLowerCase(Locale.ROOT).contains(search)
				|| (advertised != null && advertised.toLowerCase(Locale.ROOT).contains(search)));
		}
	}

	/** Where to dial a peer: one of the owner's starting points, or only what the peer says of itself. */
	public record Address(String url, boolean configured) {}

	/** Total includes hidden peers. Matched counts peers before applying the drawing limit. */
	public record Snapshot(State state, int total, int matched, List<Node> nodes, boolean complete, boolean relayIds,
			Map<String, Address> targets) {
		private Snapshot(State state) {
			this(state, 0, 0, List.of(), state == State.OFF, false, Map.of());
		}
	}

	private volatile View view = View.MINE;
	private final Supplier<EmbeddedVenue> venue;
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
	private volatile Snapshot snapshot = new Snapshot(State.LOADING);
	private volatile Watch watch;

	public P2PSource(Supplier<EmbeddedVenue> venue) {
		this.venue = venue;
	}

	/** A new principal must never see the previous one's private selection. */
	public synchronized void setView(View next) {
		if (view.equals(next)) return;
		if (!view.directory().equals(next.directory()) || !view.visibility().equals(next.visibility())) {
			snapshot = new Snapshot(State.LOADING);
		}
		view = next;
		if (watch != null) watch.pending.offer(true);
	}

	public Snapshot snapshot() {
		return snapshot;
	}

	/** Only real peers in the current joined view can be selected for an explicit connection. */
	public PeerConnection connection(Node peer) {
		Snapshot current = snapshot;
		EmbeddedVenue home = venue.get();
		return home == null || !connectable(current, peer) ? null : new PeerConnection(home, peer.key());
	}

	/** The key alone says which peer it is: its name, addresses and status may have moved on since {@code peer} was read. */
	static boolean connectable(Snapshot current, Node peer) {
		return current.state() == State.JOINED && peer.is(Node.PEER) && PeerDirectory.validKey(peer.key())
			&& current.nodes().stream().anyMatch(n -> n.is(Node.PEER) && n.key().equals(peer.key())
				&& !Node.CONNECTED.equals(n.status()));
	}

	@Override
	public PeerGraph graph() {
		return new PeerGraph(snapshot.nodes());
	}

	@Override
	public synchronized void refresh() {
		if (watch != null) watch.wake();
	}

	@Override
	public synchronized AutoCloseable onChange(Runnable changed) {
		listeners.add(changed);
		if (watch == null) {
			watch = new Watch();
			watch.thread.start();
		}
		return () -> remove(changed);
	}

	private synchronized void remove(Runnable changed) {
		if (listeners.remove(changed) && listeners.isEmpty()) {
			watch.thread.interrupt();
			watch = null;
			snapshot = new Snapshot(State.LOADING);
		}
	}

	/** One serial reader while visible. A burst during a read owes just one more read. */
	private final class Watch implements Runnable {
		final Thread thread = Thread.ofVirtual().name("tau-p2p-peers").unstarted(this);
		final ArrayBlockingQueue<Boolean> pending = new ArrayBlockingQueue<>(1);
		private View published;
		private volatile boolean dirty = true;

		void wake() {
			dirty = true;
			pending.offer(true);
		}

		@Override
		public void run() {
			while (watch == this && !thread.isInterrupted()) {
				try {
					follow(venue.get());
				} catch (InterruptedException stopped) {
					return;
				} catch (Exception failure) {
					if (snapshot.state() != State.UNAVAILABLE) log.warn("Could not read P2P peers", failure);
					View request = view;
					publish(request, project(null, State.UNAVAILABLE, request, Map.of()));
					try {
						pending.poll(5, TimeUnit.SECONDS);
					} catch (InterruptedException stopped) {
						return;
					}
				}
			}
		}

		private void follow(EmbeddedVenue current) throws Exception {
			Engine engine = current == null ? null : current.engine();
			long version = engine == null ? 0 : engine.adapterRegistryVersion();
			BooleanSupplier active = () -> watch == this && venue.get() == current
				&& (engine == null || engine.adapterRegistryVersion() == version);
			P2PAdapter adapter = engine == null ? null : engine.findAdapter(P2PAdapter.class);
			try (var subscription = adapter == null ? null : adapter.subscribe(event -> wake())) {
				// Cache just this scope until a peer event or explicit refresh. Text searches stay local.
				ACell records = null;
				AString previous = null;
				while (active.getAsBoolean()) {
					View request = view;
					if (adapter == null) {
						publish(request, project(null, State.UNAVAILABLE, request, Map.of()));
					} else {
						AString op = operation(request.scope(), path -> engine.resolvePathUnchecked(path, engine.venueContext()) != null);
						if (dirty || records == null || !op.equals(previous)) {
							dirty = false;
							records = read(op, (path, input) -> engine.jobs().invokeInternal(path, input, engine.venueContext())
								.get(10, TimeUnit.SECONDS), () -> active.getAsBoolean() && view == request);
							previous = op;
						}
						if (!active.getAsBoolean()) return;
						if (records != null) publish(request, decode(records, request, CONNECTIONS.equals(op),
							engine.adapterConfig("p2p")));
					}
					// Check for reconfiguration even when no peer event arrives.
					while (pending.poll(1, TimeUnit.SECONDS) == null) {
						if (!active.getAsBoolean()) return;
					}
				}
			}
		}

		private void publish(View request, Snapshot next) {
			synchronized (P2PSource.this) {
				if (watch != this || view != request || (published == request && snapshot.equals(next))) return;
				published = request;
				snapshot = next;
			}
			for (Runnable changed : listeners) changed.run();
		}
	}

	/** Only an absent operation selects the legacy read. A failed read must not broaden its scope. */
	static AString operation(Scope scope, Predicate<AString> installed) {
		AString preferred = (scope == Scope.MINE || scope == Scope.SAVED) ? CONNECTIONS : DISCOVER;
		return installed.test(preferred) ? preferred : PEERS;
	}

	@FunctionalInterface
	interface Reader {
		ACell invoke(AString path, ACell input) throws Exception;
	}

	/** Follow the local registry's exclusive cursors only while the same discovery view is wanted. */
	static ACell read(AString op, Reader reader, BooleanSupplier current) throws Exception {
		if (!DISCOVER.equals(op)) return reader.invoke(op, Maps.empty());
		AVector<ACell> records = Vectors.empty();
		AString after = null;
		while (current.getAsBoolean()) {
			var input = after == null ? Maps.of("limit", 256) : Maps.of("limit", 256, "after", after);
			ACell page = reader.invoke(op, input);
			if (!CVMBool.TRUE.equals(RT.getIn(page, "joined"))) return page;
			AVector<ACell> peers = RT.ensureVector(RT.getIn(page, "peers"));
			if (peers == null) throw new IllegalStateException("Missing P2P discovery records");
			records = records.concat(peers);
			ACell next = RT.getIn(page, "next");
			if (next == null && after == null) return page;
			if (next == null) return Maps.of("joined", true, "self", RT.getIn(page, "self"), "peers", records);
			AString cursor = RT.ensureString(next);
			if (cursor == null || peers.isEmpty() || !cursor.equals(RT.getIn(peers.get(peers.count() - 1), "did"))
					|| (after != null && cursor.compareTo(after) <= 0)) {
				throw new IllegalStateException("Invalid P2P discovery cursor");
			}
			after = cursor;
		}
		return null;
	}

	/** The adapter provides canonical key DIDs. A declared alias never establishes ownership. */
	static Snapshot decode(ACell result, View view) {
		return decode(result, view, false);
	}

	static Snapshot decode(ACell result, View view, boolean connectionsOnly) {
		return decode(result, view, connectionsOnly, null);
	}

	static Snapshot decode(ACell result, View view, boolean connectionsOnly, ACell config) {
		boolean joined = CVMBool.TRUE.equals(RT.getIn(result, "joined"));
		var configured = new HashMap<String, List<String>>();
		AVector<ACell> seeds = joined && config != null ? RT.ensureVector(RT.getIn(config, "peers")) : null;
		if (seeds != null) for (ACell seed : seeds) {
			AString did = RT.ensureString(RT.getIn(seed, "did"));
			AString raw = RT.ensureString(RT.getIn(seed, "address"));
			String address = raw == null ? null : PeerConnection.endpoint(raw.toString());
			if (did != null && address != null && PeerDirectory.validKey(did.toString())) {
				configured.computeIfAbsent(did.toString(), key -> new ArrayList<>()).add(address);
			}
		}
		Snapshot snapshot = project(result, joined ? State.JOINED : State.OFF, view, configured);
		// Disconnected nodes omitted by the adapter may still have placements in Discover.
		if (connectionsOnly && joined && snapshot.complete()) {
			return new Snapshot(snapshot.state(), snapshot.total(), snapshot.matched(), snapshot.nodes(), false,
				snapshot.relayIds(), snapshot.targets());
		}
		return snapshot;
	}

	private static Snapshot project(ACell result, State state, View view, Map<String, List<String>> configured) {
		ACell self = result == null ? null : RT.getIn(result, "self", "did");
		var absent = new HashMap<>(view.saved());
		for (String key : configured.keySet()) absent.putIfAbsent(key, null);
		var targets = new HashMap<String, Address>();
		if (view.scope() == Scope.REMOVED) {
			for (String key : view.directory().hidden()) absent.putIfAbsent(key, null);
		}
		if (self != null) absent.remove(self.toString());
		List<Node> nodes = new ArrayList<>();
		var offers = new HashMap<String, AVector<ACell>>();
		int total = 0;
		boolean relayIds = result != null && RT.getIn(result, "self", "pointsOfPresence") != null;
		AVector<ACell> records = state == State.JOINED ? RT.ensureVector(RT.getIn(result, "peers")) : null;
		if (records == null) records = Vectors.empty();
		for (ACell peer : records) {
			AString did = RT.ensureString(RT.getIn(peer, "did"));
			if (did == null || did.equals(self) || !did.toString().startsWith("did:key:")) continue;
			total++;
			String key = did.toString();
			String saved = absent.remove(key);
			boolean connected = CVMBool.TRUE.equals(RT.getIn(peer, "connected"));
			boolean forwarding = CVMBool.TRUE.equals(RT.getIn(peer, "relay"));
			String reach = String.valueOf(RT.getIn(peer, "reach"));
			String route = switch (reach) {
				case "outbound" -> "Outgoing";
				case "inbound" -> "Incoming";
				case "relay" -> "Relay advertised";
				default -> "No direct connection";
			};
			List<Node.Fact> facts = new ArrayList<>();
			facts.add(Node.Fact.of("Route", route));
			List<String> seeds = configured.getOrDefault(key, List.of());
			String seed = seeds.isEmpty() ? null : seeds.getLast();
			Address target = addresses(facts, seeds, RT.ensureVector(RT.getIn(peer, "transports")));
			if (forwarding) facts.add(Node.Fact.of("Forwarding", "Offered"));
			AVector<ACell> declared = RT.ensureVector(RT.getIn(peer, "pointsOfPresence"));
			List<String> points = new ArrayList<>();
			if (declared != null) {
				relayIds = true;
				for (ACell entry : declared) {
					if (entry instanceof AString id && id.toString().startsWith("did:key:")) points.add(id.toString());
				}
			}
			if (!points.isEmpty()) facts.add(Node.Fact.of("Relays listed", String.join("\n", points)));
			facts.add(Node.Fact.of("Node ID", key));
			String advertised = name(RT.ensureString(RT.getIn(peer, "name")));
			String personal = Node.peerName(saved);
			if (personal != null && advertised != null && !personal.equals(advertised)) {
				facts.add(Node.Fact.of("Advertised name", advertised));
			}
			String label = personal == null ? advertised : personal;
			Node node = new Node(key, label == null ? seed : label, Node.PEER,
				saved == null ? Node.UNKNOWN : Node.KNOWN, connected ? Node.CONNECTED : Node.NOT_CONNECTED, null, facts);
			if (!view.includes(node, advertised, forwarding, "relay".equals(reach), points, seed != null)) continue;
			if (target != null) targets.put(key, target);
			nodes.add(node);
			AVector<ACell> agents = RT.ensureVector(RT.getIn(peer, "agents"));
			if (agents != null) offers.put(key, agents);
		}
		total += absent.size();
		absent.forEach((key, saved) -> {
			List<String> seeds = configured.getOrDefault(key, List.of());
			String seed = seeds.isEmpty() ? null : seeds.getLast();
			String label = Node.peerName(saved);
			List<Node.Fact> facts = new ArrayList<>();
			facts.add(Node.Fact.of("Route", "No verified connection"));
			Address target = addresses(facts, seeds, null);
			facts.add(Node.Fact.of("Node ID", key));
			Node node = new Node(key, label == null ? seed : label, Node.PEER,
				saved == null ? Node.UNKNOWN : Node.KNOWN, Node.NOT_CONNECTED, null, facts);
			if (!view.includes(node, null, false, false, List.of(), seed != null)) return;
			if (target != null) targets.put(key, target);
			nodes.add(node);
		});
		nodes.sort(Comparator.comparing((Node n) -> !Node.CONNECTED.equals(n.status()))
			.thenComparing(n -> !Node.KNOWN.equals(n.relation())).thenComparing(Node::key));
		List<Node> peers = nodes.stream().limit(LIMIT).toList();
		targets.keySet().retainAll(peers.stream().map(Node::key).toList());
		Map<String, Address> suggestions = Map.copyOf(targets);
		List<Node> visible = new ArrayList<>(peers);
		for (Node peer : peers) {
			var agents = offers.get(peer.key());
			if (agents == null) continue;
			for (ACell ref : agents) {
				if (visible.size() == peers.size() + LIMIT)
					return new Snapshot(state, total, nodes.size(), List.copyOf(visible), false, relayIds, suggestions);
				Node agent = advertised(peer.key(), RT.ensureString(ref));
				if (agent != null) visible.add(agent);
			}
		}
		return new Snapshot(state, total, nodes.size(), List.copyOf(visible), state != State.UNAVAILABLE && total == peers.size(),
			relayIds, suggestions);
	}

	/**
	 * Prefers the operator's address even when a peer publishes a different one,
	 * and the last of several, all of which are listed: which Covia is dialling isn't known.
	 * A peer's own claim is listed whatever it is, but offered for dialling only
	 * if it could be a public address, never one on this computer or its network.
	 */
	private static Address addresses(List<Node.Fact> facts, List<String> seeds, AVector<ACell> transports) {
		if (!seeds.isEmpty()) facts.add(Node.Fact.of("Configured", String.join("\n", seeds)));
		List<String> advertised = new ArrayList<>();
		if (transports != null) for (long i = 0; i < Math.min(8, transports.count()); i++) {
			if (!(transports.get(i) instanceof AString url) || url.count() > 320) continue;
			String address = PeerConnection.tcp(url.toString());
			if (address != null && !advertised.contains(address)) advertised.add(address);
		}
		if (!advertised.isEmpty()) facts.add(Node.Fact.of("Advertised", String.join("\n", advertised)));
		if (!seeds.isEmpty()) return new Address(seeds.getLast(), true);
		return advertised.stream().filter(PeerConnection::couldBePublic).findFirst()
			.map(address -> new Address(address, false)).orElse(null);
	}

	/** A peer can advertise an address. It cannot replace another peer's entry or a local agent. */
	private static Node advertised(String peer, AString ref) {
		if (ref == null) return null;
		try {
			AgentAddress agent = AgentAddress.parse(null, ref);
			if (!agent.address().equals(ref)) return null;
			String label = name(agent.agentId());
			if (label == null) return null;
			var id = Node.Reference.local("p2p-agent", peer, "agent address", ref.toString());
			return new Node(id, label, Node.AGENT, null, Node.ADVERTISED, peer,
				List.of(Node.Fact.of("Node ID", peer), Node.Fact.of("Agent address", ref.toString())));
		} catch (InvalidInputException | IllegalArgumentException invalid) {
			return null;
		}
	}

	private static String name(AString raw) {
		return raw == null ? null : Node.peerName(raw.toString());
	}
}
