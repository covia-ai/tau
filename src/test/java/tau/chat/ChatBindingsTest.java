package tau.chat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ChatBindingsTest {

	@Test
	void aSwitchIsPendingUntilTheLatestOneLands() {
		ChatBindings chats = new ChatBindings();
		assertFalse(chats.pending());
		long first = chats.begin(true), second = chats.begin(true);
		assertFalse(chats.current(first));
		assertTrue(chats.current(second));
		chats.settle(first); // overtaken: it failed late, or never reached the screen
		assertTrue(chats.pending());
		chats.settle(second);
		assertFalse(chats.pending());
		chats.settle(first);
		assertFalse(chats.pending(), "a late failure of the old one holds nothing back");
	}

	@Test
	void aSwitchOfAgentCanBeCalledOff() {
		ChatBindings chats = new ChatBindings();
		long binding = chats.begin(true);
		assertTrue(chats.turnBack());
		assertFalse(chats.pending());
		assertFalse(chats.current(binding), "so it never reaches the screen");
	}

	/** Turning back from a new principal would leave the last one's chat, Inbox and Jobs under it. */
	@Test
	void aChangeOfPrincipalGoesOn() {
		ChatBindings chats = new ChatBindings();
		chats.begin(false);
		assertFalse(chats.turnBack());
		long over = chats.begin(true);
		assertFalse(chats.turnBack(), "nor from an agent chosen on top of it");
		assertTrue(chats.replacing());
		chats.settle(over);
		assertFalse(chats.replacing());
		assertTrue(chats.turnBack());
	}
}
