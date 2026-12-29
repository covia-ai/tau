package tau;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.auth.ucan.UCAN;
import convex.core.data.AccountKey;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import tau.peers.PeerDirectory;

class PeerDirectoryTest {
	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();
	private static final String KEY = UCAN.toDIDKey(AccountKey.dummy("aa")).toString();
	private static final String OTHER = UCAN.toDIDKey(AccountKey.dummy("bb")).toString();
	private static final String PATH = "x/brightside/peer-settings";

	@Test
	void localChoicesAreIndependentAndOwnerScoped() throws Exception {
		var venue = shared.venue();
		var user = Strings.create(Identity.of("directory-user").userDID(venue.did()));
		var operator = Strings.create(venue.did());
		var directory = venue.tau().peerDirectory(user);
		long jobs = RecordedJobs.of(venue, user.toString());
		assertEquals(PeerDirectory.Snapshot.EMPTY, directory.read());
		assertNull(venue.resolve(user.toString(), PATH));
		directory.save(KEY, "  My lab  ");
		directory.hide(KEY, true);
		directory.hide(OTHER, true);
		var fresh = venue.tau().peerDirectory(user);
		assertEquals(new PeerDirectory.Snapshot(Map.of(KEY, "My lab"), Set.of(KEY, OTHER)), fresh.read());
		assertEquals(jobs, RecordedJobs.of(venue, user.toString()));
		assertEquals(PeerDirectory.Snapshot.EMPTY, venue.tau().peerDirectory(operator).read());
		assertNull(venue.resolve(venue.did(), PATH));
		assertNull(venue.resolve(user.toString(), "x/brightside/peers-directory"));
		assertEquals(Maps.of("hidden", true), RT.getIn(venue.resolve(user.toString(), PATH), KEY));
		var write = venue.clientAs(user.toString()).invoke("v/ops/covia/write", Maps.of(
			"path", PATH, "value", Maps.empty())).get(5, TimeUnit.SECONDS);
		Exception refused = assertThrows(Exception.class, () -> write.future().get(5, TimeUnit.SECONDS));
		assertTrue(refused.getMessage().contains(covia.adapter.AAdapter.LATTICE_READ_ONLY));
		fresh.save(KEY, " ");
		assertEquals(Map.of(KEY, ""), directory.read().saved());
		directory.forget(KEY);
		assertEquals(new PeerDirectory.Snapshot(Map.of(), Set.of(KEY, OTHER)), fresh.read());
		directory.save(OTHER, "Library");
		directory.restoreAll();
		assertEquals(new PeerDirectory.Snapshot(Map.of(OTHER, "Library"), Set.of()), fresh.read());
		assertEquals(Maps.empty(), venue.resolve(user.toString(), PATH));
	}

	@Test
	void operationsAndTheMapShareOneDirectoryWhileOffline() throws Exception {
		var venue = shared.venue();
		var user = Strings.create(Identity.of("directory-ops").userDID(venue.did()));
		var engine = venue.engine();
		engine.getVenueState().users().ensure(user);
		var ctx = engine.context(user);
		var map = venue.tau().peerDirectory(user);
		var empty = map.savedValue();
		long jobs = RecordedJobs.of(venue, user.toString());
		engine.jobs().invokeInternal("v/ops/p2p/save", Maps.of("did", KEY, "name", "My lab"), ctx)
			.get(5, TimeUnit.SECONDS);
		assertNotEquals(empty, map.savedValue());
		assertEquals(Map.of(KEY, "My lab"), map.read().saved());
		map.hide(KEY, true);
		map.save(KEY, "New name");
		var saved = engine.jobs().invokeInternal("v/ops/p2p/saved", Maps.empty(), ctx).get(5, TimeUnit.SECONDS);
		assertEquals(Maps.of("did", KEY, "name", "New name"), RT.getIn(saved, "peers", 0));
		engine.jobs().invokeInternal("v/ops/p2p/forget", Maps.of("did", KEY), ctx).get(5, TimeUnit.SECONDS);
		assertEquals(new PeerDirectory.Snapshot(Map.of(), Set.of(KEY)), map.read());
		assertEquals(jobs, RecordedJobs.of(venue, user.toString()));
	}

	@Test
	void editsPreserveOtherConfigurationAndCannotReviveDeletedUsers() {
		var venue = shared.venue();
		var user = Strings.create(Identity.of("directory-delete").userDID(venue.did()));
		var engine = venue.engine();
		engine.getVenueState().users().ensure(user);
		var state = engine.adapterState(TauAdapter.NAME);
		var path = state.userPath(user, "peer-settings");
		var extra = Maps.of(KEY, Maps.of("future", Maps.of("colour", "blue")));
		state.write(path, extra);
		var directory = venue.tau().peerDirectory(user);
		assertEquals(PeerDirectory.Snapshot.EMPTY, directory.read());
		directory.save(KEY, "Lab");
		directory.hide(KEY, true);
		directory.forget(KEY);
		directory.hide(KEY, false);
		assertEquals(extra, state.read(path));
		engine.deleteUser(engine.venueContext(), user);
		assertThrows(RuntimeException.class, () -> directory.save(KEY, "Late"));
		assertNull(state.read(path));
	}

	@Test
	void invalidNodeKeysAndUnsafeLabelsAreRejected() {
		var venue = shared.venue();
		var directory = venue.tau().peerDirectory(Strings.create(Identity.of("directory-validation").userDID(venue.did())));
		String self = UCAN.toDIDKey(venue.engine().getAccountKey()).toString();
		for (String invalid : new String[] {self, "did:key:zbad", KEY + "/agent", "https://example.org", KEY.replace('z', '0')}) {
			assertThrows(IllegalArgumentException.class, () -> directory.save(invalid, "Lab"));
		}
		for (String invalid : new String[] {"<html>bold", "a\nb", "1".repeat(65), "a\u202eb"}) {
			assertThrows(IllegalArgumentException.class, () -> directory.save(KEY, invalid));
		}
		assertEquals(PeerDirectory.Snapshot.EMPTY, directory.read());
	}
}
