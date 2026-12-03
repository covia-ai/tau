package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;

/**
 * A reply that claims an act is judged by the steps of its own turn, back to
 * the owner's last message: a step in an earlier turn backs nothing, and a
 * reply the transcript does not list is not judged. Headless.
 */
@tau.ui.ReadsLook
class UnverifiedReplyTest {

	@Test
	void aReplyIsJudgedByItsOwnTurn() throws Exception {
		SessionHistory.Message ask = new SessionHistory.Message("user", "Email Sam the notes");
		SessionHistory.Activity worked = new SessionHistory.Activity(
			List.of(new SessionHistory.Step(true, "email_send", "ok", false, "{}")));
		SessionHistory.Message backed = new SessionHistory.Message("assistant", "I've sent them.");
		SessionHistory.Message again = new SessionHistory.Message("user", "And Jo?");
		SessionHistory.Message unbacked = new SessionHistory.Message("assistant", "I've sent them to Jo too.");
		ChatPanel panel = onEdt(ChatPanel::new);
		onEdt(() -> {
			panel.restore(List.of(ask, worked, backed, again, unbacked));
			return null;
		});
		assertNull(onEdt(() -> panel.unbacked(backed)), "the step in its turn backs it");
		assertEquals("sent", onEdt(() -> panel.unbacked(unbacked)), "a step in the turn before backs nothing");
		SessionHistory.Message elsewhere = new SessionHistory.Message("assistant", "I've sent them.");
		assertNull(onEdt(() -> panel.unbacked(elsewhere)), "a reply the transcript does not list is not judged");
	}

	private static <T> T onEdt(Supplier<T> work) throws Exception {
		List<T> out = new ArrayList<>(1);
		SwingUtilities.invokeAndWait(() -> out.add(work.get()));
		return out.get(0);
	}
}
