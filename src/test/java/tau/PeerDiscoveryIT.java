package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.auth.ucan.UCAN;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.P2PAdapter;
import covia.grid.Status;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.peers.PeerLayer;
import tau.peers.PeerSource;
import tau.peers.Node;
import tau.peers.P2PSource;
import tau.peers.SamplePeerSource;

/** Two outbound-only Homes given just one hub. Only the hub listens, on a temporary port. */
class PeerDiscoveryIT {

	@TempDir
	Path home;

	@Test
	void versionFourBookmarksTransferOnceEvenWhileTheAdapterIsOff() throws Exception {
		try (var directory = new StoreTestDirectory()) {
			var config = SharedVenue.config(directory.path()).assoc(Config.STORE,
				Strings.create(directory.path().resolve("venue.etch").toString()));
			var adapters = RT.ensureMap(config.get(Config.ADAPTERS));
			var disabled = config.assoc(Config.ADAPTERS, adapters.assoc(Strings.create("p2p"), Maps.of("enabled", false)));
			String a = UCAN.toDIDKey(convex.core.data.AccountKey.dummy("aa")).toString();
			String b = UCAN.toDIDKey(convex.core.data.AccountKey.dummy("bb")).toString();
			String c = UCAN.toDIDKey(convex.core.data.AccountKey.dummy("cc")).toString();
			AString owner;
			AString operator;
			try (var venue = EmbeddedVenue.launch(config)) {
				owner = Strings.create(Identity.of("directory-import").userDID(venue.did()));
				operator = Strings.create(venue.did());
				venue.tau().peerDirectory(owner).save(b, "Existing");
				var state = venue.engine().adapterState(TauAdapter.NAME);
				state.write(state.userPath(owner, "peers-directory"), Maps.of(
					a, Maps.of("saved", true, "hidden", true, "future", "keep"),
					b, Maps.of("saved", true, "name", "Older"),
					c, Maps.of("hidden", true)));
				state.write(state.userPath(operator, "peers-directory"), Maps.of(a, Maps.of("saved", true, "name", "Admin")));
				var versions = venue.engine().getVenueState().cursor().path(covia.lattice.Covia.ADAPTER_VERSIONS);
				versions.set(RT.ensureMap(versions.get()).assoc(Strings.create(TauAdapter.NAME),
					convex.core.data.prim.CVMLong.create(4)));
			}
			try (var venue = EmbeddedVenue.launch(disabled)) {
				assertNull(venue.engine().findAdapter(P2PAdapter.class));
				var map = venue.tau().peerDirectory(owner);
				assertTrue(map.read().saved().isEmpty());
				assertEquals(java.util.Set.of(a, c), map.read().hidden());
				assertThrows(IllegalStateException.class, () -> map.save(c, "Second writer"));
				var state = venue.engine().adapterState(TauAdapter.NAME);
				assertNull(state.read(state.userPath(owner, "peers-import")), "nothing waits for the adapter");
				assertNull(state.read(state.userPath(operator, "peers-import")));
				assertNull(venue.resolve(venue.did(), "v/info/adapters/p2p"), "and it is as off as the config says");
				// Turned on while Tau runs, and edited by Covia's operations alone.
				venue.engine().enableAdapter("p2p");
				var ctx = venue.engine().context(operator);
				assertEquals(java.util.Map.of(a, "Admin"), venue.tau().peerDirectory(operator).read().saved());
				venue.engine().jobs().invokeInternal("v/ops/p2p/save", Maps.of("did", a, "name", "New"), ctx).get(5, TimeUnit.SECONDS);
				venue.engine().jobs().invokeInternal("v/ops/p2p/forget", Maps.of("did", a), ctx).get(5, TimeUnit.SECONDS);
			}
			try (var venue = EmbeddedVenue.launch(config)) {
				var state = venue.engine().adapterState(TauAdapter.NAME);
				var map = venue.tau().peerDirectory(owner);
				assertEquals(java.util.Map.of(a, "", b, "Existing"), map.read().saved());
				assertEquals(java.util.Map.of(), venue.tau().peerDirectory(operator).read().saved(), "forgotten through Covia is forgotten");
				assertEquals(Maps.of(a, Maps.of("hidden", true, "future", "keep"), c, Maps.of("hidden", true)),
					state.read(state.userPath(owner, "peer-settings")));
				assertNull(state.read(state.userPath(owner, "peers-directory")));
				assertNull(state.read(state.userPath(owner, "peers-import")));
				assertNull(state.read(state.userPath(operator, "peers-import")));
				map.forget(a);
			}
			try (var venue = EmbeddedVenue.launch(config)) {
				var choices = venue.tau().peerDirectory(owner).read();
				assertEquals(java.util.Map.of(b, "Existing"), choices.saved(), "a forgotten peer stays forgotten");
				assertEquals(java.util.Set.of(a, c), choices.hidden());
			}
		}
	}

	@Test
	void personalDirectorySurvivesAStoreRestartWithoutJoining() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			var config = SharedVenue.config(directory.path()).assoc(Config.STORE,
				Strings.create(directory.path().resolve("venue.etch").toString()));
			String key = UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ca")).toString();
			AString owner;
			try (var venue = EmbeddedVenue.launch(config)) {
				owner = Strings.create(Identity.of("directory-restart").userDID(venue.did()));
				var peers = venue.tau().peerDirectory(owner);
				peers.save(key, "Local label");
				peers.hide(key, true);
			}
			try (var venue = EmbeddedVenue.launch(config)) {
				var peers = venue.tau().peerDirectory(owner);
				assertEquals(java.util.Set.of(key), peers.read().hidden());
				peers.hide(key, false);
				var source = new P2PSource(() -> venue);
				source.setView(new P2PSource.View(peers.read(), P2PSource.Scope.MINE, "", tau.peers.PeerVisibility.DEFAULT));
				var changes = new LinkedBlockingQueue<Boolean>();
				try (var watch = source.onChange(() -> changes.add(true))) {
					var peer = awaitPeer(source, changes, Strings.create(key), "Local label");
					assertEquals("Local label", peer.name());
					assertEquals(Node.NOT_CONNECTED, peer.status());
					assertEquals(P2PSource.State.OFF, source.snapshot().state());
				}
			}
		}
	}

	@Test
	void aDefaultHomeStaysOutOfTheNetwork() throws Exception {
		try (var venue = EmbeddedVenue.launch(SharedVenue.config(home.resolve("default")))) {
			long before = RecordedJobs.of(venue, venue.did());
			P2PSource source = new P2PSource(() -> venue);
			var changes = new LinkedBlockingQueue<P2PSource.State>();
			try (var watch = source.onChange(() -> changes.add(source.snapshot().state()))) {
				assertEquals(P2PSource.State.OFF, changes.poll(10, TimeUnit.SECONDS));
				String other = "did:key:other";
				source.setView(new P2PSource.View(java.util.Map.of(other, "Private lab"), P2PSource.Scope.MINE, ""));
				assertEquals(P2PSource.State.OFF, changes.poll(10, TimeUnit.SECONDS));
				assertEquals("Private lab", source.graph().get(other).name());
				assertEquals(Node.NOT_CONNECTED, source.graph().get(other).status());

				// The next principal has no selections. Even before their read finishes, the old label must be gone.
				source.setView(P2PSource.View.MINE);
				assertEquals(0, source.graph().size());
				assertEquals(P2PSource.State.OFF, changes.poll(10, TimeUnit.SECONDS));
				assertEquals(0, source.graph().size());
				venue.engine().configureAdapter("p2p", Maps.of("join", true));
				assertEquals(P2PSource.State.JOINED, changes.poll(10, TimeUnit.SECONDS));
				assertEquals(0, source.graph().size());
				assertEquals(before, RecordedJobs.of(venue, venue.did()));
			}
			assertEquals(P2PSource.State.LOADING, source.snapshot().state());
		}
	}

	@Test
	void aListeningAddressCannotStandInForTheSelectedKey() throws Exception {
		try (var hub = launch("Other", Maps.of("port", 0, "url", "tcp://127.0.0.1:0", "allowPrivateURL", true));
				var caller = launch("Caller", Maps.empty())) {
			var address = RT.getIn(snapshot(hub), "self", "transports", 0).toString();
			var source = new P2PSource(() -> caller);
			var expected = UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ab"));
			source.setView(new P2PSource.View(java.util.Map.of(expected.toString(), "Lab"), P2PSource.Scope.MINE, ""));
			var changes = new LinkedBlockingQueue<Boolean>();
			try (var watch = source.onChange(() -> changes.add(true))) {
				var peer = awaitPeer(source, changes, expected, "Lab");
				var request = source.connection(peer);
				assertNotNull(request);
				var refused = assertThrows(ExecutionException.class, () -> request.connect(address).get(20, TimeUnit.SECONDS));
				assertInstanceOf(TimeoutException.class, refused.getCause());
				var jobs = caller.engine().jobs().getJobs(RequestContext.of(Strings.create(caller.did())));
				assertEquals(1, jobs.count());
				assertEquals(Status.CANCELLED, RT.getIn(jobs.entryAt(0).getValue(), "status"), "no unanswered job is left");
				assertTrue(RT.ensureVector(RT.getIn(snapshot(caller), "peers")).isEmpty());
				assertEquals(Node.NOT_CONNECTED, source.graph().get(expected.toString()).status());
			}
		}
	}

	@Test
	void connectAnOfflineSavedPeerByKeyAndObserveTheAuthenticatedRoute() throws Exception {
		try (var hub = launch("Listener", Maps.of("port", 0, "url", "tcp://127.0.0.1:0", "allowPrivateURL", true));
				var home = launch("Caller", Maps.empty())) {
			var address = RT.getIn(snapshot(hub), "self", "transports", 0).toString();
			var source = new P2PSource(() -> home);
			var id = key(hub);
			source.setView(new P2PSource.View(java.util.Map.of(id.toString(), "Lab"), P2PSource.Scope.MINE, ""));
			var changes = new LinkedBlockingQueue<Boolean>();
			try (var watch = source.onChange(() -> changes.add(true))) {
				var peer = awaitPeer(source, changes, id, "Lab");
				assertEquals(Node.NOT_CONNECTED, peer.status());
				var request = source.connection(peer);
				assertNotNull(request);
				assertEquals(id.toString(), request.did());
				var refused = assertThrows(ExecutionException.class, () -> request.connect("https://example.org:443").get(20, TimeUnit.SECONDS));
				assertInstanceOf(IllegalArgumentException.class, refused.getCause());
				request.connect(address).get(20, TimeUnit.SECONDS);
				for (String actor : new String[] {home.did(), Identity.of("peer-owner").userDID(home.did())}) {
					var left = Tau.departures(home, actor, actor.equals(home.did()));
					assertEquals(java.util.List.of(id.toString()), left.stream().map(Departures.Step::destination).toList(), "the Record shows it once to " + actor);
					assertEquals(actor.equals(home.did()), left.getFirst().jobId() != null, "a job only its owner can open");
				}
				long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
				while (!Node.CONNECTED.equals(source.graph().get(id.toString()).status())) {
					assertNotNull(changes.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS));
				}
				assertNull(source.connection(peer));
				assertNull(source.connection(source.graph().get(id.toString())));
				assertEquals(P2PAdapter.OUTBOUND, route(RT.getIn(snapshot(home), "peers"), id));
				assertNull(RT.getIn(home.engine().adapterConfig("p2p"), "peers"));
				hub.engine().configureAdapter("p2p", Maps.of("join", false));
				end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
				while (!Node.NOT_CONNECTED.equals(source.graph().get(id.toString()).status())) {
					assertNotNull(changes.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS));
				}
				assertEquals(request, source.connection(source.graph().get(id.toString())));
			}
		}
	}

	@Test
	void discoverAnotherHomeThroughTheHub() throws Exception {
		try (var hub = launch("Hub", Maps.of("port", 0, "url", "tcp://127.0.0.1:0", "allowPrivateURL", true))) {
			ACell address = RT.getIn(snapshot(hub), "self", "transports", 0);
			assertNotNull(address);
			AMap<AString, ACell> viaHub = Maps.of("peers", Vectors.of(Maps.of("did", key(hub), "address", address)));
			try (var first = launch("First", viaHub)) {
				P2PSource source = new P2PSource(() -> first);
				var changes = new LinkedBlockingQueue<Boolean>();
				try (var watch = source.onChange(() -> changes.add(true))) {
					assertEquals(Node.CONNECTED, awaitPeer(source, changes, key(hub)).status());
					assertEquals(address.toString(), source.snapshot().targets().get(key(hub).toString()));
					// Join after the initial read so the adapter must announce the new peer.
					try (var second = launch("Second", viaHub)) {
						// A connections-only read cannot report how many other identities exist.
						assertEquals(1, source.graph().size());
						source.setView(P2PSource.View.ALL);
						Node discovered = awaitPeer(source, changes, key(second));
						assertEquals(Node.NOT_CONNECTED, discovered.status());
						assertEquals(2, source.graph().size());
						var examples = new PeerLayer(PeerLayer.EXAMPLES, new SamplePeerSource(), true);
						var combined = PeerSource.combined(examples, source);
						assertTrue(combined.graph().size() > 2);
						examples.setShown(false);
						assertEquals(source.graph().nodes(), combined.graph().nodes());
						source.setView(P2PSource.View.MINE);
						long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
						while (source.graph().size() != 1) {
							assertNotNull(changes.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS));
						}
						assertEquals(Node.CONNECTED, source.graph().get(key(hub).toString()).status());
						var engine = first.engine();
						var connections = engine.resolvePathUnchecked(Strings.create("v/ops/p2p/connections"), engine.venueContext());
						// With the scoped read, the other Home's record never enters the default snapshot.
						assertEquals(connections == null ? 2 : 1, source.snapshot().total());
						var hidden = tau.peers.PeerVisibility.DEFAULT.withHidden(key(hub).toString(), true);
						source.setView(new P2PSource.View(java.util.Map.of(), P2PSource.Scope.MINE, "", hidden));
						end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
						while (source.snapshot().state() != P2PSource.State.JOINED) {
							assertNotNull(changes.poll(end - System.nanoTime(), TimeUnit.NANOSECONDS));
						}
						assertEquals(0, source.graph().size());
						assertEquals(P2PAdapter.OUTBOUND, route(RT.getIn(snapshot(first), "peers"), key(hub)));
						source.setView(new P2PSource.View(java.util.Map.of(), P2PSource.Scope.REMOVED, "", hidden));
						assertEquals(Node.CONNECTED, awaitPeer(source, changes, key(hub)).status());
						source.setView(P2PSource.View.MINE);
						assertEquals(Node.CONNECTED, awaitPeer(source, changes, key(hub)).status());
						var directory = first.tau().peerDirectory(Strings.create(first.did()));
						directory.save(key(second).toString(), "Other Home");
						source.setView(new P2PSource.View(directory.read(), P2PSource.Scope.MINE, "", tau.peers.PeerVisibility.DEFAULT));
						var saved = awaitPeer(source, changes, key(second), "Other Home");
						assertEquals("Other Home", saved.name());
						assertEquals(Node.NOT_CONNECTED, saved.status());
						ACell peers = RT.getIn(snapshot(first), "peers");
						assertEquals(P2PAdapter.OUTBOUND, route(peers, key(hub)));
						assertEquals(P2PAdapter.NONE, route(peers, key(second)));
						assertTrue(RT.ensureVector(RT.getIn(snapshot(second), "self", "transports")).isEmpty());
					}
				}
				assertEquals(0, source.graph().size());
			}
		}
	}

	private EmbeddedVenue launch(String directory, AMap<AString, ACell> settings) {
		var config = SharedVenue.config(home.resolve(directory));
		var adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		var p2p = settings.assoc(Strings.create("join"), CVMBool.TRUE);
		return EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters.assoc(Strings.create("p2p"), p2p)));
	}

	private static AString key(EmbeddedVenue venue) {
		return UCAN.toDIDKey(venue.engine().getAccountKey());
	}

	private static ACell route(ACell peers, AString did) {
		for (ACell peer : RT.ensureVector(peers)) {
			if (did.equals(RT.getIn(peer, "did"))) return RT.getIn(peer, "reach");
		}
		throw new AssertionError("Missing peer " + did);
	}

	private static ACell snapshot(EmbeddedVenue venue) throws Exception {
		var engine = venue.engine();
		return engine.jobs().invokeInternal(Strings.create("v/ops/p2p/peers"), Maps.empty(), engine.venueContext())
			.get(10, TimeUnit.SECONDS);
	}

	/**
	 * All three have the same name, which can arrive after the node record: usually
	 * at once, but sometimes only when the nodes next bring each other up to date,
	 * 30 seconds later.
	 */
	private static Node awaitPeer(P2PSource source, LinkedBlockingQueue<Boolean> changes, AString did) throws Exception {
		return awaitPeer(source, changes, did, AppConfig.DEFAULT_VENUE_NAME);
	}

	private static Node awaitPeer(P2PSource source, LinkedBlockingQueue<Boolean> changes, AString did, String name) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
		do {
			Node peer = source.graph().get(did.toString());
			if (peer != null && name.equals(peer.name())) return peer;
		} while (changes.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) != null);
		throw new AssertionError("Waiting for " + did + " in " + source.snapshot());
	}
}
