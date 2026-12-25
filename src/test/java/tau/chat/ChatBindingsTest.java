package tau.chat;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ChatBindingsTest {

	@Test
	void aSwitchIsPendingUntilTheLatestOneLands() {
		ChatBindings chats = new ChatBindings();
		assertFalse(chats.pending());
		long first = chats.begin(), second = chats.begin();
		assertFalse(chats.current(first));
		assertTrue(chats.current(second));
		chats.settle(first); // overtaken: it failed late, or never reached the screen
		assertTrue(chats.pending());
		chats.settle(second);
		assertFalse(chats.pending());
		chats.settle(first);
		assertFalse(chats.pending(), "a late failure of the old one holds nothing back");
	}
}
