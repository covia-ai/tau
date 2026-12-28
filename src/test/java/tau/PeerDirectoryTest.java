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

	/** What the version 5 step leaves for the startup pass to move, for a user of its own. */
	private static convex.core.data.AString pending(String name, convex.core.data.ACell peers) {
		var venue = shared.venue();
		var user = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(user);
		var state = venue.engine().adapterState(TauAdapter.NAME);
		state.write(state.userPath(user, "peers-import"), peers);
		return user;
	}

	private static convex.core.data.ACell stillPending(convex.core.data.AString user) {
		var state = shared.venue().engine().adapterState(TauAdapter.NAME);
		return state.read(state.userPath(user, "peers-import"));
	}

	/** While a list can't move, its owner's directory takes no edits, which the move would undo, and no one reads what waits. */
	@Test
	void aListThatCannotMoveIsPrivateAndTakesNoEdits() {
		var venue = shared.venue();
		var user = pending("import-stuck", Maps.of(KEY, 5));
		assertNull(venue.resolve(user.toString(), "x/brightside/peers-import"));
		var state = venue.engine().adapterState(TauAdapter.NAME);
		try (var quiet = ExpectedLogs.warn(TauAdapter.class, "Could not import")) {
			var directory = venue.tau().peerDirectory(user);
			assertFalse(directory.canSave());
			assertThrows(IllegalStateException.class, () -> directory.save(KEY, "New"));
			assertNotNull(stillPending(user));
		} finally {
			state.delete(state.userPath(user, "peers-import"));
		}
		assertTrue(venue.tau().peerDirectory(user).canSave());
	}

	/** Covia refuses some names version 4 took: the peer is kept, by as much of its name as can be shown. */
	@Test
	void aNameCoviaRefusesIsTidiedAndHoldsUpNothingElse() {
		var user = pending("import-name", Maps.of(KEY, "My\u2028lab", OTHER, "Library"));
		var unusable = pending("import-unusable", Maps.of(KEY, "<html>bold", "did:key:zbad", "Not a node"));
		assertTrue(shared.venue().tau().importSavedPeers());
		assertEquals(Map.of(KEY, "My lab", OTHER, "Library"), shared.venue().tau().peerDirectory(user).read().saved());
		assertEquals(Map.of(KEY, ""), shared.venue().tau().peerDirectory(unusable).read().saved());
		assertNull(stillPending(user));
		assertNull(stillPending(unusable));
	}

	/** What isn't a directory or a peer's record is dropped, and what is moves on. */
	@Test
	void whatIsNoPeerRecordDoesNotStopTheUpgrade() {
		var state = Maps.of("users", Maps.of(
			"ada", Maps.of("peers-directory", Maps.of(KEY, Maps.of("saved", true, "name", "Lab"), OTHER, "not a record"), "other", 1),
			"bob", Maps.of("peers-directory", "not a directory")));
		assertEquals(Maps.of("users", Maps.of("ada", Maps.of("other", 1, "peers-import", Maps.of(KEY, "Lab")), "bob", Maps.empty())),
			new PeerSettingsStep().apply(state));
	}

	/** Each person's list moves by itself: one that can't be is left for another try, and the rest still move. */
	@Test
	void oneListThatCannotMoveHoldsUpNobodyElse() {
		var tau = shared.venue().tau();
		var bad = Strings.create(shared.venue().did() + ":public");
		var state = shared.venue().engine().adapterState(TauAdapter.NAME);
		var users = new java.util.ArrayList<convex.core.data.AString>();
		for (int i = 0; i < 12; i++) users.add(pending("import-many-" + i, Maps.of(KEY, "Lab " + i)));
		state.write(state.userPath(bad, "peers-import"), Maps.of(KEY, "Nobody's"));
		try (var quiet = ExpectedLogs.warn(TauAdapter.class, "Could not import")) {
			assertFalse(tau.importSavedPeers(), "it says that something is left");
			for (int i = 0; i < 12; i++) assertEquals(Map.of(KEY, "Lab " + i), tau.peerDirectory(users.get(i)).read().saved());
			assertNotNull(stillPending(bad));
		} finally {
			state.delete(state.userPath(bad, "peers-import"));
		}
	}

	/** Covia's name wins, and a peer it holds with none takes the name Tau had for it. */
	@Test
	void aPeerCoviaHoldsUnnamedTakesTausName() throws Exception {
		var venue = shared.venue();
		var user = pending("import-unnamed", Maps.of(KEY, "Lab", OTHER, "Older"));
		var ctx = venue.engine().context(user);
		venue.engine().jobs().invokeInternal("v/ops/p2p/save", Maps.of("did", KEY), ctx).get(5, TimeUnit.SECONDS);
		venue.engine().jobs().invokeInternal("v/ops/p2p/save", Maps.of("did", OTHER, "name", "Kept"), ctx).get(5, TimeUnit.SECONDS);
		assertTrue(venue.tau().importSavedPeers());
		assertEquals(Map.of(KEY, "Lab", OTHER, "Kept"), venue.tau().peerDirectory(user).read().saved());
	}

	/** A list still waiting is moved before it can be edited, so no later start brings back what was forgotten. */
	@Test
	void aPeerForgottenWhileAListWaitsStaysForgotten() {
		var venue = shared.venue();
		var user = pending("import-forget", Maps.of(KEY, "Old", OTHER, "Library"));
		var directory = venue.tau().peerDirectory(user);
		assertEquals(Map.of(KEY, "Old", OTHER, "Library"), directory.read().saved());
		directory.save(KEY, "New");
		directory.save(OTHER, "");
		directory.forget(KEY);
		assertTrue(venue.tau().importSavedPeers());
		assertEquals(Map.of(OTHER, ""), venue.tau().peerDirectory(user).read().saved());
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
