package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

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
import covia.venue.Config;

/** Two outbound-only Homes given just one hub. Only the hub listens, on a temporary port. */
class PeerDiscoveryIT {

	@TempDir
	Path home;

	@Test
	void aDefaultHomeStaysOutOfTheNetwork() throws Exception {
		try (var venue = EmbeddedVenue.launch(SharedVenue.config(home.resolve("default")))) {
			assertEquals(CVMBool.FALSE, RT.getIn(snapshot(venue), "joined"));
		}
	}

	@Test
	void discoverAnotherHomeThroughTheHub() throws Exception {
		try (var hub = launch("Hub", Maps.of("port", 0, "url", "tcp://127.0.0.1:0", "allowPrivateURL", true))) {
			ACell address = RT.getIn(snapshot(hub), "self", "transports", 0);
			assertNotNull(address);
			AMap<AString, ACell> viaHub = Maps.of("peers", Vectors.of(Maps.of("did", key(hub), "address", address)));
			try (var first = launch("First", viaHub);
					var second = launch("Second", viaHub)) {
				// All three venues have the same default name. Only the keys distinguish them.
				ACell direct = awaitPeer(first, key(hub));
				assertEquals(CVMBool.TRUE, RT.getIn(direct, "connected"));
				assertEquals(P2PAdapter.OUTBOUND, RT.getIn(direct, "reach"));

				ACell discovered = awaitPeer(first, key(second));
				assertEquals(CVMBool.FALSE, RT.getIn(discovered, "connected"));
				assertEquals(P2PAdapter.NONE, RT.getIn(discovered, "reach"));
				assertTrue(RT.ensureVector(RT.getIn(discovered, "transports")).isEmpty());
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

	private static ACell snapshot(EmbeddedVenue venue) throws Exception {
		var engine = venue.engine();
		return engine.jobs().invokeInternal(Strings.create("v/ops/p2p/peers"), Maps.empty(), engine.venueContext())
			.get(10, TimeUnit.SECONDS);
	}

	/** Subscribe before reading. The node record and the name can arrive separately. */
	private static ACell awaitPeer(EmbeddedVenue venue, AString did) throws Exception {
		AString name = Strings.create(AppConfig.DEFAULT_VENUE_NAME);
		var changes = new LinkedBlockingQueue<P2PAdapter.PeerEvent>();
		var adapter = venue.engine().findAdapter(P2PAdapter.class);
		try (var subscription = adapter.subscribe(changes::add)) {
			long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			do {
				for (ACell peer : RT.ensureVector(RT.getIn(snapshot(venue), "peers"))) {
					if (did.equals(RT.getIn(peer, "did")) && name.equals(RT.getIn(peer, "name"))) {
						return peer;
					}
				}
			} while (changes.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) != null);
			throw new AssertionError("Waiting for " + did + " in " + snapshot(venue));
		}
	}
}
