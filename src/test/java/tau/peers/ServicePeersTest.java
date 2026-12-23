package tau.peers;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tau.connections.McpServer;

class ServicePeersTest {
	private static final String OWNER = "did:example:home:u:sam";
	private static final String SITE = "example.org";

	private static McpServer server(String label) {
		return new McpServer("reference", label, "https://example.org/mcp?key=private", "secret-name",
			null, null, List.of(), true, 123L);
	}

	@Test
	void aServerAndSiteWithTheSameLabelAreIndependentOfOneAnotherAndTheOwner() {
		List<Node> nodes = ServicePeers.of(OWNER, List.of(server(SITE)),
			List.of(SITE, "EXAMPLE.ORG.", "https://example.org/?key=private"));
		assertEquals(2, nodes.size());
		Node mcp = nodes.getFirst(), web = nodes.getLast();
		assertEquals(mcp.label(), web.label());
		assertNotEquals(mcp.key(), web.key());
		assertEquals("reference", mcp.reference().value());
		assertEquals(SITE, web.reference().value());
		assertEquals(Node.CONFIGURED, mcp.status());
		assertEquals(Node.CONFIGURED, web.status());
		assertFalse(nodes.toString().contains("private"));
		assertFalse(nodes.toString().contains("secret-name"));
		assertEquals(mcp.key(), ServicePeers.of(OWNER, List.of(server("Renamed")), List.of()).getFirst().key());
		assertNotEquals(mcp.key(), ServicePeers.of("another", List.of(server(SITE)), List.of()).getFirst().key());
		assertEquals(2, new MapLayout(new PeerGraph(nodes), MapSettings.DEFAULT).roots().size());
	}

	@Test
	void aLargeLayerKeepsThePositionsOfNodesBeyondTheDrawingLimit() {
		int limit = PeerLayer.SERVICES.limit();
		List<String> sites = java.util.stream.IntStream.range(0, limit + 5).mapToObj(i -> "site" + i + ".org").toList();
		var all = ServicePeers.of(OWNER, List.of(), sites);
		var layer = new PeerLayer(PeerLayer.SERVICES, new LiveSource(() -> all), true);
		layer.refresh();
		assertEquals(limit, layer.graph().size());
		assertEquals(all.size(), layer.total());
		String key = all.getLast().key();
		assertNull(layer.graph().get(key));
		var settings = MapSettings.DEFAULT.withPlacement(key, new MapSettings.Free(3, 4));
		assertEquals(settings, settings.prune(layer.graph(), layer.layers()));
	}

	@Test
	void hidingALayerKeepsItsPlacesAndStopsTrackingWithoutReadingIt() throws Exception {
		AtomicInteger reads = new AtomicInteger();
		var services = new PeerLayer(PeerLayer.SERVICES, new LiveSource(() -> {
			reads.incrementAndGet();
			return ServicePeers.of(OWNER, List.of(), List.of(SITE));
		}), false);
		var examples = new PeerLayer(PeerLayer.EXAMPLES, new SamplePeerSource(), true);
		PeerSource source = PeerSource.combined(services, examples);
		source.refresh();
		assertEquals(0, reads.get());
		AtomicInteger changes = new AtomicInteger();
		try (var watching = source.onChange(changes::incrementAndGet)) {
			services.setShown(true);
			assertEquals(1, reads.get());
			Node site = services.graph().nodes().getFirst();
			examples.setShown(false);
			assertEquals(List.of(site), source.graph().nodes());
			MapSettings settings = MapSettings.DEFAULT.withPlacement(site.key(), new MapSettings.Free(1, 2))
				.withView(new MapSettings.View(1, false, site.key()));
			assertFalse(settings.toCell().toString().contains(SITE));
			services.setShown(false);
			assertTrue(source.graph().nodes().isEmpty());
			MapSettings saved = MapSettings.fromCell(settings.toCell()).prune(source.graph(), source.layers());
			assertEquals(settings.placements(), saved.placements());
			assertNull(saved.view().track());
		}
		services.setShown(true);
		assertEquals(3, changes.get());
	}
}
