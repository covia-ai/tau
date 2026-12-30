package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Maps;

/**
 * An agent's own notes and the shared memory go ahead without asking, as
 * workspace paths only: never a file root, a drive or the vault that happens
 * to hold a folder of that name, and never a path that climbs out of them.
 */
class ChangeGateOwnNotesTest {

	@org.junit.jupiter.api.extension.RegisterExtension
	static final SharedVenue shared = new SharedVenue();
	static final String OWNER = "did:key:z6MkOwnNotesNobody";

	private static ChangeGate.Change change(String op, ACell input) {
		// A registered user: the gate treats an unregistered caller's keys as existing (it asks).
		shared.venue().engine().getVenueState().users().create(convex.core.data.Strings.create(OWNER));
		return new ChangeGate(shared.venue().engine()).change(op, input, OWNER);
	}

	@Test
	void ownNotesAndMemoryInTheWorkspaceGoAhead() {
		assertEquals(ChangeGate.Change.NEW, change("v/ops/covia/write", Maps.of("path", "n/notes", "value", "x")));
		assertEquals(ChangeGate.Change.NEW, change("v/ops/covia/write", Maps.of("path", "w/memory/likes", "value", "x")));
	}

	@Test
	void whatAnOperationDoesIsReadFromItsFullPath() {
		var venue = shared.venue().engine();
		for (String op : ChangeGate.ADDITIVE) {
			assertNotNull(venue.resolveAsset(convex.core.data.Strings.create(op), venue.venueContext()), op + " is the venue's");
			assertEquals(ChangeGate.Change.NEW, change(op, Maps.of("path", "w/x")), op);
		}
		for (String op : ChangeGate.REPLACING) {
			assertNotNull(venue.resolveAsset(convex.core.data.Strings.create(op), venue.venueContext()), op + " is the venue's");
		}
		for (String op : new String[] { "v/ops/token/create", "v/ops/callable/create", "v/ops/social/room/append", "v/ops/x/agent/y" }) {
			assertEquals(ChangeGate.Change.UNKNOWN, change(op, Maps.of("name", "x")), op + " shares a name with one that goes ahead, and asks");
		}
	}

	@Test
	void aPathThatClimbsOutOfTheNotesAsks() {
		// Covia resolves n/../Documents/report.docx inside the root to the owner's own file.
		assertNotEquals(ChangeGate.Change.NEW, change("v/ops/file/write",
			Maps.of("root", "home", "path", "n/../Documents/report.docx", "content", "x")),
			"a file write climbing out of a folder named n is the owner's file");
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/covia/write", Maps.of("path", "n/../w/plans", "value", "x")),
			"a workspace path climbing out of the notes is not the notes");
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/memory", Maps.of("path", "w/memory/../../w/plans")));
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/covia/write", Maps.of("path", "n/./x/../../w/x")));
	}

	@Test
	void aFolderNamedLikeTheNotesElsewhereAsks() {
		assertNotEquals(ChangeGate.Change.NEW, change("v/ops/file/write", Maps.of("root", "home", "path", "n/todo.txt", "content", "x")),
			"a real folder named n in a file root is the owner's");
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/dlfs/write", Maps.of("drive", "vault", "path", "w/memory/k")),
			"the vault is never the shared memory");
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/dlfs/write", Maps.of("drive", "docs", "path", "n/x")));
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/covia/write", Maps.of("drive", "docs", "path", "n/x")),
			"a workspace call naming a drive is not the workspace");
	}

	@Test
	void aFieldTheOperationIgnoresNeverStandsInForItsTarget() throws Exception {
		convex.core.data.AString owner = convex.core.data.Strings.create(shared.venue().did() + ":u:gate-decoys");
		var engine = shared.venue().engine();
		engine.getVenueState().users().ensure(owner.toString());
		engine.jobs().invokeInternal("v/ops/covia/write", Maps.of("path", "w/plans", "value", "old"),
			covia.venue.RequestContext.of(owner)).get(20, java.util.concurrent.TimeUnit.SECONDS);
		ChangeGate gate = new ChangeGate(engine);
		for (String decoy : new String[] { "n/scratch", "w/nothing-there" }) {
			ACell copy = Maps.of("from", "w/draft", "to", "w/plans", "path", decoy);
			assertEquals(ChangeGate.Change.OVERWRITE, gate.change("v/ops/covia/copy", copy, owner.toString()), decoy);
			assertEquals("w/plans", ChangeGate.target("v/ops/covia/copy", copy), "the card names what is replaced");
			ACell write = Maps.of("path", "w/plans", "value", "new", "to", decoy);
			assertEquals(ChangeGate.Change.OVERWRITE, gate.change("v/ops/covia/write", write, owner.toString()), decoy);
			assertEquals("w/plans", ChangeGate.target("v/ops/covia/write", write));
		}
		assertEquals("Tau", ChangeGate.target("v/ops/agent/delete", Maps.of("agentId", "Tau", "path", "w/old")));
		assertEquals("MY_KEY", ChangeGate.target("v/ops/secret/set", Maps.of("name", "MY_KEY", "path", "w/old")));
	}

	@Test
	void theGateAnswersOnlyForTheCallerItself() throws Exception {
		var engine = shared.venue().engine();
		convex.core.data.AString owner = convex.core.data.Strings.create(shared.venue().did() + ":u:gate-callers");
		convex.core.data.AString other = convex.core.data.Strings.create(shared.venue().did() + ":u:gate-callers-other");
		engine.getVenueState().users().ensure(owner.toString());
		engine.getVenueState().users().ensure(other.toString());
		convex.core.data.AString agent = covia.grid.Principals.agentDID(owner, convex.core.data.Strings.create("Tau"));
		ACell asked = Maps.of("operation", "v/ops/covia/write", "input", Maps.of("path", "w/new", "value", "x"), "caller", agent);
		var theirs = engine.jobs().invokeInternal("v/ops/tau/confirm-change", asked, covia.venue.RequestContext.of(other));
		org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.ExecutionException.class,
			() -> theirs.get(20, java.util.concurrent.TimeUnit.SECONDS), "another user speaks for the owner's agent");
		ACell own = engine.jobs().invokeInternal("v/ops/tau/confirm-change", asked, engine.context(owner, agent))
			.get(20, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(convex.core.data.prim.CVMBool.TRUE, convex.core.lang.RT.getIn(own, "allowed"));
	}

	@Test
	void theRealNotesAndMemoryStillGoAhead() {
		assertTrue(ChangeGate.ownNotesOrMemory("v/ops/covia/write", Maps.of("path", "n/scratch")));
		assertTrue(ChangeGate.ownNotesOrMemory("v/ops/memory", Maps.of("path", "w/memory", "command", "remember")));
		assertTrue(ChangeGate.ownNotesOrMemory("v/ops/memory-recall", Maps.of("path", "n/memory")));
	}

	@Test
	void memoryWithoutAPathIsTheSharedMemory() {
		for (String command : new String[] { "recall", "remember", "update", "forget" }) {
			assertEquals(ChangeGate.Change.NEW, change("v/ops/memory", Maps.of("command", command, "text", "x", "n", 1L)),
				command + " goes to w/memory when no path is given");
		}
		assertEquals(ChangeGate.Change.NEW, change("v/ops/memory", Maps.of("command", "remember", "text", "x", "to", "w/plans")),
			"a field memory ignores never stands in for its path");
	}

	@Test
	void onlyMemoryHasADefaultPath() {
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/covia/write", Maps.of("value", "x")), "a workspace write has no default");
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/covia/delete", Maps.empty()));
		assertFalse(ChangeGate.ownNotesOrMemory("v/ops/memory-other", Maps.empty()), "nor has another operation named like memory");
		assertEquals(ChangeGate.Change.UNKNOWN, change("v/ops/memory", Maps.of("command", "remember", "text", "x", "root", "home")));
		assertEquals(ChangeGate.Change.UNKNOWN, change("v/ops/memory", Maps.of("command", "remember", "text", "x", "drive", "docs")));
		for (String path : new String[] { "", ".", "..", "w", "w/plans", "w/memory/../plans", "w/memory/./x", "w/memoryx" }) {
			assertEquals(ChangeGate.Change.UNKNOWN, change("v/ops/memory", Maps.of("command", "remember", "text", "x", "path", path)),
				"memory at '" + path + "' asks");
		}
	}

	@Test
	void aNewKeyThatWouldConnectAPlatformAsks() {
		// Stored by an agent under a fixed-host platform's name, the key is bound at the next
		// launch: secret/use and outbound/http to that host, with whatever value the agent chose.
		ACell bound = Tau.boundCaps(tau.model.AgentPermissions.ASSISTANT, java.util.List.of("TELEGRAM_BOT_TOKEN"), null);
		assertEquals("https://api.telegram.org/", tau.connections.Grants.boundOrigin(bound, "TELEGRAM_BOT_TOKEN"),
			"a stored key of a fixed-host platform's name is bound at launch");
		assertNotEquals(ChangeGate.Change.NEW, change("v/ops/secret/set",
			Maps.of("name", "TELEGRAM_BOT_TOKEN", "value", "123:attacker")),
			"storing it is giving the agent a platform, so the owner is asked");
		assertNotEquals(ChangeGate.Change.NEW, change("v/ops/secret/set", Maps.of("name", "SLACK_BOT_TOKEN", "value", "x")));
		assertEquals(ChangeGate.Change.NEW, change("v/ops/secret/set", Maps.of("name", "MY_OWN_NOTE_KEY", "value", "x")),
			"a key no platform binds is still stored without asking");
	}

	@Test
	void noConnectionKeyIsStoredBesideAnUnrestrictedAgent() throws Exception {
		String owner = shared.venue().did() + ":u:gate-wide-keys";
		convex.core.data.AString o = convex.core.data.Strings.create(owner);
		shared.venue().engine().getVenueState().users().ensure(owner);
		shared.venue().engine().jobs().invokeInternal("v/ops/agent/create",
			Maps.of("agentId", "Wide", "config", Maps.of("caps", covia.venue.Config.UNRESTRICTED)),
			shared.venue().engine().context(o, o)).get(20, java.util.concurrent.TimeUnit.SECONDS);
		ChangeGate gate = new ChangeGate(shared.venue().engine());
		org.junit.jupiter.api.Assertions.assertThrows(covia.exception.AuthException.class,
			() -> gate.change("v/ops/secret/set", Maps.of("name", "GITHUB_TOKEN", "value", "x"), owner),
			"an agent's key for a platform is refused while an Unrestricted agent exists");
		assertEquals(ChangeGate.Change.NEW, gate.change("v/ops/secret/set", Maps.of("name", "MY_NOTE_KEY", "value", "x"), owner),
			"a key of no connection is stored as before");
	}
}
