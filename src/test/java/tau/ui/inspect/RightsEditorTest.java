package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.model.AgentPermissions;
import tau.model.AgentRights;
import tau.model.AgentRights.Choice;
import tau.model.AgentRights.Right;
import tau.model.PrivateAgent;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** The form shows what an agent holds, takes a choice for each permission, and follows what a wider one decides. */
@ReadsLook
@OnEventThread
class RightsEditorTest {

	private static Right right(String with, String can) {
		return AgentRights.ALL.stream().filter(r -> r.with().equals(with) && r.can().equals(can)).findFirst().orElseThrow();
	}

	private static final Right WRITE = right("w/", "crud/write"), MEMORY = right("w/memory", "crud/write"), SECRET = right("s/", "secret/write");

	@Test
	void aPressIsAChoice() {
		RightsEditor editor = new RightsEditor(AgentPermissions.ASSISTANT, false, true);
		assertEquals(AgentRights.of(AgentPermissions.ASSISTANT), editor.chosen());
		assertNull(editor.button(SECRET, Choice.ALLOWED));
		assertTrue(editor.button(WRITE, Choice.ASKS).isSelected());

		assertFalse(editor.button(MEMORY, Choice.OFF).isEnabled(), "writing to the workspace takes in the shared memory");
		editor.button(WRITE, Choice.OFF).doClick();
		assertEquals(Choice.OFF, editor.chosen().get(WRITE));
		assertTrue(editor.button(MEMORY, Choice.OFF).isEnabled());
		assertTrue(editor.button(MEMORY, Choice.ALLOWED).isSelected(), "its own choice is back");
	}

	@Test
	void anAgentKeptOnThisComputerIsOfferedLessNeverMore() {
		RightsEditor editor = new RightsEditor(PrivateAgent.CAPS, true, false);
		assertNull(editor.button(WRITE, Choice.ALLOWED));
		Right files = right("file://", "crud/write");
		assertNull(editor.button(files, Choice.ALLOWED));
		assertNotNull(editor.button(files, Choice.OFF));
	}
}
