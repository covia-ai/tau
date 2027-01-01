package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Words asked for from Search go in the message box of the right chat, and are never sent for the owner. */
class PrivateHandoffTest {

	private final PrivateHandoff handoff = new PrivateHandoff();
	private final List<String> sent = new ArrayList<>();
	private final List<String> put = new ArrayList<>();
	private final List<String> switched = new ArrayList<>();

	@Test
	void wordsGoInTheBoxOfTheChatOnScreen() {
		handoff.write("tau", "plan a walk", "tau", switched::add, put::add);
		assertEquals(List.of("plan a walk"), put);
		assertTrue(switched.isEmpty());
	}

	@Test
	void fromAnotherAgentsChatTheyWaitForTheirOwnAndAreNotSent() {
		handoff.write("tau", "plan a walk", "scout", switched::add, put::add);
		assertEquals(List.of("tau"), switched);
		assertTrue(put.isEmpty(), "not in the other agent's box");
		assertNull(handoff.bound("tau", sent::add));
		assertEquals(List.of("plan a walk"), put);
		assertTrue(sent.isEmpty());
		handoff.bound("tau", sent::add);
		assertEquals(1, put.size(), "once");
	}

	@Test
	void overtakenTheyComeBackToTheOwner() {
		handoff.write("tau", "plan a walk", "scout", switched::add, put::add);
		assertEquals("plan a walk", handoff.bound("vera", sent::add));
		assertTrue(put.isEmpty() && sent.isEmpty());
	}
}
