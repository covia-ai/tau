package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;
import tau.ui.ChangesLook;
import tau.ui.LAF;

/**
 * Tau's own notes in a chat (a failure above all) are not in the venue's
 * record, so a redraw of the same conversation from that record keeps them in
 * place, while opening another conversation drops them. A failed first message,
 * whose turn holds only the venue's own steps, so leaves no reply, must not end
 * up with nothing under it. Headless.
 */
@ChangesLook
class NotesKeptTest {

	private static final SessionHistory.Message HELLO = new SessionHistory.Message("user", "hello", null, false, false);

	@Test
	void aRedrawOfTheSameConversationKeepsTheFailureUnderItsMessage() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		SwingUtilities.invokeAndWait(() -> {
			ChatPanel panel = new ChatPanel();
			panel.restore(List.of(HELLO));
			panel.appendError("No Anthropic API key is set.");
			Component note = panel.rows().get(panel.rows().size() - 1);

			// The venue's record of the failed turn: the message, then only the steps from Home.
			SessionHistory.Step home = new SessionHistory.Step(true, "pinned_context", "[]", false, null);
			panel.refreshTo(List.of(HELLO, new SessionHistory.Activity(List.of(home))));
			assertTrue(panel.rows().contains(note), "the failure is still shown after the redraw");
			assertTrue(panel.rows().indexOf(note) >= 1, "after the message it followed");

			panel.restore(List.of(new SessionHistory.Message("user", "another chat", null, false, false)));
			assertFalse(panel.rows().contains(note), "another conversation starts without it");
		});
	}

	@Test
	void aShorterRecordStillShowsTheNoteAtTheFoot() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		SwingUtilities.invokeAndWait(() -> {
			ChatPanel panel = new ChatPanel();
			panel.restore(List.of(HELLO, new SessionHistory.Message("assistant", "hi", null, false, false)));
			panel.appendSystem("Now using Echo bot.");
			Component note = panel.rows().get(panel.rows().size() - 1);
			panel.refreshTo(List.of(HELLO));
			assertEquals(note, panel.rows().get(panel.rows().size() - 1));
		});
	}

	/** A queued message's turn has no waiter to tell, so its failure is read from the venue's record. */
	@Test
	void aQueuedMessagesFailureShowsOnceUnderIt() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		String failure = "Transition failed: Model provider ollama failed to answer for model x (HTTP 500: down); retry later";
		SessionHistory.Message next = new SessionHistory.Message("user", "next", null, false, false);
		SwingUtilities.invokeAndWait(() -> {
			ChatPanel panel = new ChatPanel();
			panel.restore(List.of(HELLO, new SessionHistory.Message("user", "next", null, true, false)));
			// The first message's own failure goes above the one still queued
			panel.appendError("The first one failed.");
			assertEquals(3, panel.rows().size());
			Component first = panel.rows().get(1);

			// The queued one is taken, and fails too
			panel.refreshTo(List.of(HELLO, next));
			panel.showUnseenFailure(failure);
			assertEquals(4, panel.rows().size());
			assertEquals(first, panel.rows().get(1));
			panel.showUnseenFailure(failure);
			assertEquals(4, panel.rows().size(), "the same failure is shown once");
			panel.showUnseenFailure(null);
			assertEquals(4, panel.rows().size());
		});
	}
}
