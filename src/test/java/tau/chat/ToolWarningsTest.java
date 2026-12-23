package tau.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/** When the owner is told that an agent's model may not use tools: once for each warning the venue gives. */
class ToolWarningsTest {

	private static final List<String> WARNED = List.of("skillset empty: w/skills",
		"agent declares tools but its Ollama model 'tiny' does not advertise tool-calling");
	private static final List<String> OTHER = List.of("skillset empty: w/skills");

	@Test
	void theSetupDialogKeepsOnlyWarningsTheChatDoesNotExplain() {
		String setup = "duplicate skill";
		String advisory = ToolWarnings.in(WARNED);
		assertEquals(List.of(setup), ToolWarnings.forDialog(List.of(advisory, setup)));
		assertTrue(ToolWarnings.forDialog(List.of(advisory)).isEmpty());
	}

	@Test
	void toldOnceUntilTheVenueSaysOtherwise() {
		ToolWarnings w = new ToolWarnings();
		assertFalse(w.untold("a"), "nothing said yet");
		w.note("a", WARNED);
		assertTrue(w.untold("a"));
		assertFalse(w.untold("a"), "not twice");
		w.note("a", WARNED);
		assertFalse(w.untold("a"), "nor when the same is said again");
		assertFalse(w.untold("b"), "each agent has its own");

		w.note("a", null);
		assertFalse(w.untold("a"), "a session that set nothing up changes nothing");
		w.note("a", OTHER);
		assertFalse(w.untold("a"), "other warnings are not this one");
		w.note("a", WARNED);
		assertTrue(w.untold("a"), "told afresh once it had cleared");
	}

	@Test
	void heldForAChatThatDidNotSetTheAgentUp() {
		// A new agent is made by one session and chatted with through another, which updates nothing
		ToolWarnings w = new ToolWarnings();
		w.note("a", WARNED);
		w.note("a", null);
		assertTrue(w.untold("a"));
	}
}
