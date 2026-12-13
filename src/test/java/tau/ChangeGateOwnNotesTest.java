package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
	void theRealNotesAndMemoryStillGoAhead() {
		assertTrue(ChangeGate.ownNotesOrMemory("v/ops/covia/write", Maps.of("path", "n/scratch")));
		assertTrue(ChangeGate.ownNotesOrMemory("v/ops/memory", Maps.of("path", "w/memory", "command", "remember")));
		assertTrue(ChangeGate.ownNotesOrMemory("v/ops/memory-recall", Maps.of("path", "n/memory")));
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
