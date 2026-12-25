package tau.peers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;

class P2PSourceTest {
	private static final String HOME = "did:key:home";
	private static final String OTHER = "did:key:other";

	private static P2PSource.Snapshot snapshot(ACell... peers) {
		return P2PSource.decode(Maps.of("joined", true, "self", Maps.of("did", HOME), "peers", Vectors.create(peers)), P2PSource.View.ALL);
	}

	@Test
	void onlyUnambiguousTcpTargetsCanBeOffered() {
		assertEquals("tcp://venue.example:18888", PeerConnection.tcp("venue.example:18888"));
		assertEquals("tcp://[::1]:1234", PeerConnection.tcp("tcp://[::1]:1234"));
		for (String invalid : new String[] {null, "", "tcp://", "host:0", "host:65536", "https://host:443",
				"tcp://user@host:1", "host:2/other", "host:3?q", "host:4#other", "host:12\n", "a\u202eb:12",
				"127.1:80", "tcp://127.1:80", "tcp://127.0.1:80", "tcp://127.1.:80"}) {
			assertNull(PeerConnection.tcp(invalid), invalid);
		}
		String longest = "a.".repeat(155) + "b:12";
		assertEquals("tcp://" + longest, PeerConnection.tcp(longest));
		assertNull(PeerConnection.tcp("aa" + longest), "too long once its scheme is added");
		for (String address : new String[] {"tcp://hub.example:1234", "tcp://hub.example.:1234", "tcp://8.8.8.8:1234", "tcp://100.128.0.1:1234", "tcp://localhost.example:1234", "tcp://[2606:4700::1]:1234"}) {
			assertTrue(PeerConnection.couldBePublic(address), address);
		}
	}

	@Test
	void startingPointSurvivesMissingRecordsAndTakesPrecedenceOverAdvertisedAddresses() {
		String key = convex.auth.ucan.UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ab")).toString();
		var config = Maps.of("peers", Vectors.of(Maps.of("did", key, "address", "hub.example:1234")));
		var empty = Maps.of("joined", true, "peers", Vectors.empty());
		var offline = P2PSource.decode(empty, P2PSource.View.MINE, true, config);
		assertEquals(Node.NOT_CONNECTED, offline.nodes().getFirst().status());
		assertEquals(Node.UNKNOWN, offline.nodes().getFirst().relation());
		assertEquals(new P2PSource.Address("tcp://hub.example:1234", true), offline.targets().get(key));
		var removed = new P2PSource.View(java.util.Map.of(), P2PSource.Scope.MINE, "",
			PeerVisibility.DEFAULT.withHidden(key, true));
		assertTrue(P2PSource.decode(empty, removed, true, config).nodes().isEmpty());
		assertTrue(P2PSource.decode(Maps.of("joined", false), P2PSource.View.MINE, true, config).targets().isEmpty());
		var peer = Maps.of("did", key, "transports", Vectors.of(11, "https://bad:443", "tcp://other.example:1234"));
		var advertised = snapshot(peer);
		assertEquals(new P2PSource.Address("tcp://other.example:1234", false), advertised.targets().get(key));
		var both = P2PSource.decode(Maps.of("joined", true, "peers", Vectors.of(peer)), P2PSource.View.MINE, false, config);
		assertEquals(1, both.total());
		assertEquals(offline.targets(), both.targets());
		var facts = both.nodes().getFirst().facts().stream().map(Node.Fact::value).toList();
		assertTrue(facts.containsAll(java.util.List.of("tcp://hub.example:1234", "tcp://other.example:1234")));
	}

	@Test
	void aPeersOwnClaimIsOfferedOnlyIfItCouldBePublic() {
		for (String local : new String[] {"tcp://127.0.0.1:6379", "tcp://localhost:80", "tcp://192.168.1.1:80", "tcp://10.0.0.1:80",
				"tcp://169.254.1.1:80", "tcp://[::1]:80", "tcp://[fe80::1]:80", "tcp://[fd00::1]:80", "tcp://[::ffff:127.0.0.1]:80",
				"tcp://2130706433:80", "tcp://0x7f000001:80", "tcp://0177.0.0.1:80", "tcp://localhost.:80", "tcp://router:80", "tcp://nas.local.:80",
				"tcp://localhost.localdomain:80", "tcp://router.lan:80", "tcp://db.internal:80", "tcp://nas.home.arpa:80",
				"tcp://100.64.0.1:80", "tcp://100.127.0.1:80", "tcp://198.18.0.1:80", "tcp://224.0.0.1:80", "tcp://[ff02::1]:80",
				"tcp://[::ffff:100.64.0.1]:80", "tcp://[::ffff:6440:1]:80", "tcp://[0:0:0:0:0:ffff:c0a8:101]:80"}) {
			var alone = snapshot(Maps.of("did", OTHER, "transports", Vectors.of(local)));
			assertNull(alone.targets().get(OTHER), local);
			assertTrue(alone.nodes().getFirst().facts().contains(Node.Fact.of("Advertised", local)), "still listed as its claim");
			var both = snapshot(Maps.of("did", OTHER, "transports", Vectors.of(local, "tcp://other.example:1234")));
			assertEquals(new P2PSource.Address("tcp://other.example:1234", false), both.targets().get(OTHER));
		}
		var shortened = snapshot(Maps.of("did", OTHER, "transports", Vectors.of("tcp://127.1:80", "127.1:80")));
		assertTrue(shortened.targets().isEmpty(), "not an address Tau reads at all");
		String key = convex.auth.ucan.UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ab")).toString();
		var config = Maps.of("peers", Vectors.of(Maps.of("did", key, "address", "192.168.1.1:80")));
		var own = P2PSource.decode(Maps.of("joined", true, "peers", Vectors.empty()), P2PSource.View.MINE, false, config);
		assertEquals(new P2PSource.Address("tcp://192.168.1.1:80", true), own.targets().get(key), "the owner may choose a local one");
	}

	@Test
	void aStartingPointIsReadAsCoviaReadsIt() {
		String key = convex.auth.ucan.UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ab")).toString();
		var config = Maps.of("peers", Vectors.of(Maps.of("did", key, "address", "tcp://hub.example:1234/"),
			Maps.of("did", key, "address", "next.example:1234")));
		var peer = Maps.of("did", key, "transports", Vectors.of("tcp://other.example:1234"));
		var known = P2PSource.decode(Maps.of("joined", true, "peers", Vectors.of(peer)), P2PSource.View.MINE, false, config);
		assertEquals(new P2PSource.Address("tcp://next.example:1234", true), known.targets().get(key), "the last one listed");
		assertTrue(known.nodes().getFirst().facts().contains(Node.Fact.of("Configured", "tcp://hub.example:1234\ntcp://next.example:1234")));
	}

	@Test
	void aPeerStaysTheSameOneWhenItsDetailsChange() {
		String key = convex.auth.ucan.UCAN.toDIDKey(convex.core.data.AccountKey.dummy("ab")).toString();
		var seen = snapshot(Maps.of("did", key)).nodes().getFirst();
		var renamed = snapshot(Maps.of("did", key, "name", "Lab", "transports", Vectors.of("tcp://other.example:1234")));
		assertTrue(P2PSource.connectable(renamed, seen));
		assertFalse(P2PSource.connectable(snapshot(Maps.of("did", key, "connected", true)), seen));
		assertFalse(P2PSource.connectable(snapshot(), seen));
		assertFalse(P2PSource.connectable(P2PSource.decode(Maps.of("joined", false),
			new P2PSource.View(java.util.Map.of(key, "Lab"), P2PSource.Scope.MINE, "")), seen));
	}

	@Test
	void hidingSurvivesForgettingAndRemovedPeersCanBeRestoredOffline() {
		var choices = new PeerDirectory.Snapshot(java.util.Map.of(OTHER, "Library"), java.util.Set.of("did:key:hidden"));
		var saved = new P2PSource.View(choices, P2PSource.Scope.SAVED, "", PeerVisibility.DEFAULT);
		var data = Maps.of("joined", true, "peers", Vectors.of(
			Maps.of("did", OTHER, "connected", false), Maps.of("did", "did:key:live", "connected", true),
			Maps.of("did", "did:key:hidden", "connected", true, "agents", Vectors.of("did:example:b/g/Desk"))));
		assertEquals(java.util.List.of("Library"), P2PSource.decode(data, saved).nodes().stream().map(Node::label).toList());
		var mine = new P2PSource.View(choices, P2PSource.Scope.MINE, "", PeerVisibility.DEFAULT);
		assertEquals(2, P2PSource.decode(data, mine).nodes().size());
		var removed = new P2PSource.View(choices, P2PSource.Scope.REMOVED, "", PeerVisibility.DEFAULT);
		var offline = P2PSource.decode(Maps.of("joined", false), removed).nodes();
		assertEquals(1, offline.size());
		assertEquals("did:key:hidden", offline.getFirst().key());
		assertEquals(Node.UNKNOWN, offline.getFirst().relation());
	}

	@Test
	void useOnlyTheRequestedReadAndKeepPlacementsForUndiscoveredPeers() throws Exception {
		for (var scope : P2PSource.Scope.values()) {
			assertEquals("v/ops/p2p/peers", P2PSource.operation(scope, path -> false).toString());
			String name = (scope == P2PSource.Scope.MINE || scope == P2PSource.Scope.SAVED) ? "connections" : "discover";
			assertEquals("v/ops/p2p/" + name, P2PSource.operation(scope, path -> true).toString());
		}
		var op = P2PSource.operation(P2PSource.Scope.MINE, path -> true);
		var data = P2PSource.read(op, (path, input) -> {
			assertEquals(op, path);
			assertEquals(Maps.empty(), input);
			return Maps.of("joined", true, "peers", Vectors.of(Maps.of("did", OTHER, "connected", true)));
		}, () -> true);
		var snap = P2PSource.decode(data, P2PSource.View.MINE, true);
		assertEquals(Node.CONNECTED, snap.nodes().getFirst().status());
		assertFalse(snap.complete());
	}

	@Test
	void searchFindsLaterPagesAndNeverSendsPrivateTextToTheAdapter() throws Exception {
		var op = P2PSource.operation(P2PSource.Scope.ALL, path -> true);
		var calls = new java.util.ArrayList<ACell>();
		var first = Maps.of("joined", true, "self", Maps.of("did", HOME),
			"peers", Vectors.of(Maps.of("did", OTHER)), "next", OTHER);
		var result = P2PSource.read(op, (path, input) -> {
			assertEquals(op, path);
			calls.add(input);
			if (calls.size() == 1) return first;
			return Maps.of("joined", true, "self", Maps.of("did", HOME),
				"peers", Vectors.of(Maps.of("did", "did:key:z", "name", "Last")));
		}, () -> true);
		assertEquals(java.util.List.of(Maps.of("limit", 256), Maps.of("limit", 256, "after", OTHER)), calls);
		var search = new P2PSource.View(java.util.Map.of(), P2PSource.Scope.ALL, "last");
		assertEquals("did:key:z", P2PSource.decode(result, search).nodes().getFirst().key());
		assertEquals(2, P2PSource.decode(result, P2PSource.View.ALL).total());
		calls.clear();
		assertNull(P2PSource.read(op, (path, input) -> {
			calls.add(input);
			return first;
		}, calls::isEmpty));
		assertEquals(1, calls.size());
		assertThrows(IllegalStateException.class, () -> P2PSource.read(op, (path, input) -> first, () -> true));
	}

	@Test
	void removingByKeyHidesExactlyOneSystemUntilItIsRestored() {
		String same = "did:key:another";
		var data = Maps.of("joined", true, "peers", Vectors.of(
			Maps.of("did", OTHER, "name", "Lab", "connected", true, "agents", Vectors.of("did:example:sam/g/Desk")),
			Maps.of("did", same, "name", "Lab", "connected", true)));
		var removed = PeerVisibility.DEFAULT.withHidden(OTHER, true);
		assertFalse(removed.encode().contains(OTHER));
		assertFalse(PeerVisibility.preference(HOME).equals(PeerVisibility.preference(OTHER)));
		var restoredPrefs = PeerVisibility.parse(removed.encode());
		assertTrue(restoredPrefs.hidden(OTHER));
		assertFalse(restoredPrefs.hidden(same));
		for (var scope : new P2PSource.Scope[] {P2PSource.Scope.MINE, P2PSource.Scope.ALL}) {
			var snap = P2PSource.decode(data, new P2PSource.View(java.util.Map.of(), scope, "", restoredPrefs));
			assertFalse(snap.complete());
			assertEquals(1, snap.nodes().size());
			assertEquals(same, snap.nodes().getFirst().key());
		}
		var review = new P2PSource.View(java.util.Map.of(), P2PSource.Scope.REMOVED, "lab", restoredPrefs);
		var hidden = P2PSource.decode(data, review);
		assertEquals(2, hidden.nodes().size());
		assertEquals(OTHER, hidden.nodes().getFirst().key());
		assertEquals(Node.CONNECTED, hidden.nodes().getFirst().status());
		assertEquals(OTHER, hidden.nodes().getLast().belongsTo());
		assertEquals(PeerVisibility.DEFAULT, restoredPrefs.withHidden(OTHER, false));
		assertEquals(3, P2PSource.decode(data, P2PSource.View.MINE).nodes().size());
	}

	@Test
	void onlyLiveAndChosenPeersAppearByDefaultEvenWhenTheRegistryChanges() {
		var mine = new P2PSource.View(java.util.Map.of(OTHER, "My peer"), P2PSource.Scope.MINE, "");
		var known = Maps.of("joined", true, "self", Maps.of("did", HOME), "peers", Vectors.of(
			Maps.of("did", OTHER, "reach", "relay", "updated", Long.MAX_VALUE),
			Maps.of("did", "did:key:hidden", "name", "My peer", "alsoKnownAs", Vectors.of(OTHER),
				"agents", Vectors.of("did:example:alice/g/Desk")),
			Maps.of("did", "did:key:live", "connected", true)));
		var result = P2PSource.decode(known, mine);
		assertEquals(3, result.total());
		assertEquals(2, result.matched());
		assertFalse(result.complete());
		assertEquals(2, result.nodes().size());
		assertEquals("did:key:live", result.nodes().getFirst().key());
		assertEquals(OTHER, result.nodes().getLast().key());
		assertEquals(Node.NOT_CONNECTED, result.nodes().getLast().status());
		assertEquals(1, P2PSource.decode(known, P2PSource.View.MINE).nodes().size());
		assertEquals(4, P2PSource.decode(known, P2PSource.View.ALL).nodes().size());

		var offline = P2PSource.decode(Maps.of("joined", false), mine);
		assertEquals(1, offline.nodes().size());
		assertEquals(OTHER, offline.nodes().getFirst().key());
		assertEquals("My peer", offline.nodes().getFirst().label());
		assertEquals(Node.NOT_CONNECTED, offline.nodes().getFirst().status());
	}

	@Test
	void privateLabelsTakePrecedenceOnlyForTheirOwnerAndCannotClaimARoute() {
		var known = Maps.of("joined", true, "self", Maps.of("did", HOME), "peers", Vectors.of(
			Maps.of("did", OTHER, "name", "Public name")));
		var mine = new P2PSource.View(java.util.Map.of(OTHER, "My lab", HOME, "Self"), P2PSource.Scope.MINE, "");
		var result = P2PSource.decode(known, mine);
		assertEquals(1, result.total());
		Node peer = result.nodes().getFirst();
		assertEquals("My lab", peer.name());
		assertTrue(peer.facts().contains(Node.Fact.of("Advertised name", "Public name")));
		assertEquals(Node.NOT_CONNECTED, peer.status());
		for (String text : new String[] {"Public", "lab", OTHER}) {
			var search = new P2PSource.View(mine.saved(), P2PSource.Scope.ALL, text);
			assertEquals(1, P2PSource.decode(known, search).matched());
		}
		assertEquals("Public name", P2PSource.decode(known, P2PSource.View.ALL).nodes().getFirst().name());
		assertTrue(P2PSource.decode(known, P2PSource.View.MINE).nodes().isEmpty());
		for (String unsafe : new String[] {"", "<html>text", "\u202e"}) {
			var saved = new P2PSource.View(java.util.Map.of(OTHER, unsafe), P2PSource.Scope.MINE, "");
			assertEquals("Public name", P2PSource.decode(known, saved).nodes().getFirst().name());
			assertNull(P2PSource.decode(Maps.of("joined", false), saved).nodes().getFirst().name());
		}
	}

	@Test
	void searchRunsBeforeTheDrawingLimitAndSeparatesTheTwoRelayClaims() {
		ACell[] peers = new ACell[P2PSource.LIMIT + 2];
		for (int i = 0; i < P2PSource.LIMIT; i++) peers[i] = Maps.of("did", "did:key:" + i);
		peers[P2PSource.LIMIT] = Maps.of("did", OTHER, "name", "Beacon", "reach", "relay");
		peers[P2PSource.LIMIT + 1] = Maps.of("did", "did:key:z", "name", "Port", "relay", true);
		var known = Maps.of("joined", true, "peers", Vectors.create(peers));
		var search = new P2PSource.View(java.util.Map.of(), P2PSource.Scope.ALL, " beAC ");
		assertEquals(OTHER, P2PSource.decode(known, search).nodes().getFirst().key());
		var indirect = new P2PSource.View(java.util.Map.of(), P2PSource.Scope.VIA_RELAY, "");
		assertEquals(1, P2PSource.decode(known, indirect).matched());
		assertEquals(OTHER, P2PSource.decode(known, indirect).nodes().getFirst().key());
		var forwarding = new P2PSource.View(java.util.Map.of(), P2PSource.Scope.FORWARDERS, "did:key:z");
		assertEquals("did:key:z", P2PSource.decode(known, forwarding).nodes().getFirst().key());
		assertTrue(P2PSource.decode(known, P2PSource.View.MINE).nodes().isEmpty());
	}

	@Test
	void lookUpExactDeclaredPointsOfPresenceEvenForADirectlyConnectedPeer() {
		String relay = "did:key:Relay";
		var result = Maps.of("joined", true, "peers", Vectors.of(
			Maps.of("did", OTHER, "connected", true, "reach", "outbound", "pointsOfPresence", Vectors.of(relay)),
			Maps.of("did", "did:key:third", "name", relay, "relay", true, "alsoKnownAs", Vectors.of(relay)),
			Maps.of("did", "did:key:lower", "pointsOfPresence", Vectors.of("did:key:relay"))));
		var listing = new P2PSource.View(java.util.Map.of(), P2PSource.Scope.LISTING, relay);
		var snap = P2PSource.decode(result, listing);
		assertTrue(snap.relayIds());
		assertEquals(1, snap.matched());
		Node peer = snap.nodes().getFirst();
		assertEquals(OTHER, peer.key());
		assertEquals(Node.CONNECTED, peer.status());
		assertTrue(peer.facts().contains(Node.Fact.of("Relays listed", relay)));
		assertEquals(2, P2PSource.decode(result,
			new P2PSource.View(java.util.Map.of(), P2PSource.Scope.VIA_RELAY, "")).matched());
		assertFalse(snapshot(Maps.of("did", OTHER, "reach", "relay")).relayIds());
	}

	@Test
	void onlyTheKeyIdentifiesAPeerAndOnlyAConnectionMakesItConnected() {
		var result = snapshot(Maps.of("did", HOME), Maps.of("did", "did:web:example.org"),
			Maps.of("did", OTHER, "reach", "relay", "alsoKnownAs", Vectors.of(HOME)));
		assertEquals(1, result.total());
		assertTrue(result.complete());
		Node peer = result.nodes().getFirst();
		assertEquals(OTHER, peer.key());
		assertEquals(Node.PEER, peer.kind());
		assertEquals(Node.UNKNOWN, peer.relation());
		assertNull(peer.name());
		assertNull(peer.belongsTo());
		assertEquals(Node.NOT_CONNECTED, peer.status());
		assertNull(new PeerGraph(result.nodes()).home());

		Node later = snapshot(Maps.of("did", OTHER, "name", "Home", "connected", true)).nodes().getFirst();
		assertEquals(peer.key(), later.key());
		assertEquals("Home", later.name());
		assertEquals(Node.CONNECTED, later.status());
	}

	@Test
	void offersBelongToTheAdvertisingPeerAndNeverReplaceALocalAgent() {
		String address = "did:example:alice/g/Desk";
		var result = snapshot(Maps.of("did", OTHER, "agents", Vectors.of(address, "Desk", 1L)),
			Maps.of("did", "did:key:third", "agents", Vectors.of(address)));
		assertTrue(result.complete());
		assertEquals(2, result.total());
		var graph = new PeerGraph(result.nodes());
		assertEquals(4, graph.size());
		Node desk = graph.partsOf(OTHER).getFirst();
		assertEquals(Node.AGENT, desk.kind());
		assertEquals(Node.ADVERTISED, desk.status());
		assertEquals(address, desk.reference().value());
		assertNull(graph.get(address));
		assertEquals("Desk", desk.name());
		var layout = new MapLayout(graph, MapSettings.DEFAULT);
		assertEquals(OTHER, layout.get(desk.key()).star().node.key());
		assertEquals(1, graph.partsOf("did:key:third").size());
		assertNull(new PeerGraph(snapshot(Maps.of("did", OTHER)).nodes()).get(desk.key()));
	}

	@Test
	void limitingOffersDoesNotHidePeersOrPruneSavedPlacements() {
		ACell[] refs = new ACell[P2PSource.LIMIT + 1];
		for (int i = 0; i < refs.length; i++) refs[i] = Strings.create("did:example:alice/g/Desk" + i);
		var result = snapshot(Maps.of("did", OTHER, "agents", Vectors.create(refs)), Maps.of("did", "did:key:third"));
		assertFalse(result.complete());
		assertEquals(2, result.total());
		assertEquals(2 + P2PSource.LIMIT, result.nodes().size());
	}

	@Test
	void remoteNamesAreBoundedAndCannotSupplySwingMarkup() {
		assertNull(snapshot(Maps.of("did", OTHER, "name", " <HtMl>markup")).nodes().getFirst().name());
		Node peer = snapshot(Maps.of("did", OTHER, "name", "\n\u202e" + "x".repeat(500))).nodes().getFirst();
		assertTrue(peer.name().matches("x{1,64}"));
	}

	@Test
	void aLargeRegistryKeepsConnectedNodesFirstAndReportsTheTotal() {
		ACell[] entries = new ACell[P2PSource.LIMIT + 3];
		for (int i = 0; i < entries.length; i++) entries[i] = Maps.of("did", "did:key:" + i);
		entries[entries.length - 1] = Maps.of("did", OTHER, "connected", true);
		var result = snapshot(entries);
		assertEquals(entries.length, result.total());
		assertFalse(result.complete());
		assertEquals(P2PSource.LIMIT, result.nodes().size());
		assertEquals(OTHER, result.nodes().getFirst().key());
	}
}
