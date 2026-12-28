package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import covia.exception.CapabilityDeniedException;
import tau.FailureCode;
import tau.SessionHistory;
import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.components.StatusBadge;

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

	/** Nobody waits for a queued message, so its failed turn is shown from the venue's record. */
	@Test
	void aTurnNobodyWaitedForShowsItsFailureOnceAboveWhatIsQueued() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		String error = "Transition failed: Model provider ollama failed to answer for model x (HTTP 500: down); retry later";
		SwingUtilities.invokeAndWait(() -> {
			ChatPanel panel = new ChatPanel();
			panel.restore(List.of(HELLO, new SessionHistory.Message("user", "next", null, true, false)));
			Component queued = panel.rows().get(1);
			var first = new SessionHistory.FailedTurn(0, 10, 20, error, FailureCode.NONE);
			panel.showFailedTurn(first, 1);
			assertEquals(3, panel.rows().size());
			assertEquals(queued, panel.rows().get(2), "the failure is above the message still queued");

			// The queued one is taken, and fails the same way
			panel.refreshTo(List.of(HELLO, new SessionHistory.Message("user", "next", null, false, false)));
			panel.showFailedTurn(first, 0);
			assertEquals(3, panel.rows().size(), "a turn's failure is shown once");
			panel.showFailedTurn(new SessionHistory.FailedTurn(10, 30, 40, error, FailureCode.NONE), 0);
			assertEquals(4, panel.rows().size(), "the next turn's is its own");

			// Read by a turn that has failed, but still drawn as queued: the failure goes under it
			ChatPanel lagging = new ChatPanel();
			lagging.restore(List.of(HELLO, new SessionHistory.Message("user", "next", null, true, false)));
			Component read = lagging.rows().get(1);
			lagging.showFailedTurn(first, 0);
			assertEquals(read, lagging.rows().get(1));

			// Another agent's chat and back: the transcript is drawn without its notes, so the failure is told again
			lagging.restore(List.of(HELLO));
			assertEquals(1, lagging.rows().size());
			lagging.showFailedTurn(first, 0);
			assertEquals(2, lagging.rows().size());

			// Compacted, the conversation is shorter, and a later failure still shows
			panel.refreshTo(List.of(HELLO));
			panel.showFailedTurn(new SessionHistory.FailedTurn(30, 50, 60, error, FailureCode.NONE), 0);
			assertEquals(4, panel.rows().size());
			panel.showFailedTurn(null, 0);
			assertEquals(4, panel.rows().size());
		});
	}

	/** Its failure is told by the code the venue recorded, as one that was waited for is. */
	@Test
	void aFailureNobodyWaitedForKeepsItsCode() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		SwingUtilities.invokeAndWait(() -> {
			ChatPanel panel = new ChatPanel();
			panel.restore(List.of(HELLO));
			panel.showFailedTurn(new SessionHistory.FailedTurn(0, 10, 20, "odd", FailureCode.NONE), 0);
			assertFalse(calm(panel.rows().getLast()));
			panel.showFailedTurn(new SessionHistory.FailedTurn(10, 30, 40, "odd",
				new FailureCode(CapabilityDeniedException.CODE, null)), 0);
			assertTrue(calm(panel.rows().getLast()), "a refusal, not a fault");
		});
	}

	/** Whether a row shows the badge of a refusal. */
	private static boolean calm(Component row) {
		return row instanceof StatusBadge
			|| row instanceof Container c && java.util.Arrays.stream(c.getComponents()).anyMatch(NotesKeptTest::calm);
	}
}
