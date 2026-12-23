package tau.peers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
		return P2PSource.decode(Maps.of("joined", true, "self", Maps.of("did", HOME), "peers", Vectors.create(peers)));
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
