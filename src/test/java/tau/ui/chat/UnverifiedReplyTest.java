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

	@Test
	void aWaitingStepShowsTheAnswerOnceTheChatCarriesOn() throws Exception {
		SessionHistory.Step wait = new SessionHistory.Step(true, "covia_write",
			tau.WebGateway.APPROVAL_PREFIX + " to replace plan. Nothing was changed.", true, "{}");
		SessionHistory.Activity asked = new SessionHistory.Activity(List.of(wait));
		SessionHistory.Message stop = new SessionHistory.Message("assistant", "It's in your Inbox.");
		SessionHistory.Message carried = new SessionHistory.Message("user",
			"You approved this in the Inbox: replace plan. If it's still needed, make the same call again.", "Inbox", false);
		ChatPanel panel = onEdt(ChatPanel::new);
		List<String> before = onEdt(() -> {
			panel.restore(List.of(asked, stop));
			return badges(panel);
		});
		assertEquals(true, before.contains(ExpandableActivity.WAITING_FOR_YOU), before.toString());
		List<String> after = onEdt(() -> {
			panel.restore(List.of(asked, stop, carried));
			return badges(panel);
		});
		assertEquals(true, after.contains(tau.WebGateway.ANSWER_APPROVED), after.toString());
	}

	@Test
	void inAnOpenChatTheBadgeFollowsTheCarryOnOnceItSettles() throws Exception {
		String waiting = tau.WebGateway.APPROVAL_PREFIX + " to replace plan. Nothing was changed.";
		SessionHistory.Message stop = new SessionHistory.Message("assistant", "It's in your Inbox.");
		String line = "You approved this in the Inbox: replace plan. If it's still needed, make the same call again.";
		ChatPanel panel = onEdt(ChatPanel::new);
		onEdt(() -> {
			panel.restore(List.of(new SessionHistory.Activity(List.of(new SessionHistory.Step(true, "covia_write", waiting, true, "{}"))),
				stop));
			return null;
		});
		// The watcher's reads of the open chat: fresh items each time, as the venue's record is parsed again.
		List<SessionHistory.Item> carried = List.of(
			new SessionHistory.Activity(List.of(new SessionHistory.Step(true, "covia_write", waiting, true, "{}"))),
			stop, new SessionHistory.Message("user", line, "Inbox", false));
		List<String> running = onEdt(() -> {
			panel.refreshTo(carried, true);
			return badges(panel);
		});
		assertEquals(true, running.contains(ExpandableActivity.WAITING_FOR_YOU), "unchanged while the carried-on turn runs");
		List<String> settled = onEdt(() -> {
			panel.refreshTo(carried, false);
			return badges(panel);
		});
		assertEquals(true, settled.contains(tau.WebGateway.ANSWER_APPROVED), settled.toString());
		assertEquals(false, settled.contains(ExpandableActivity.WAITING_FOR_YOU), settled.toString());
	}

	private static List<String> badges(java.awt.Container c) {
		List<String> out = new ArrayList<>();
		for (java.awt.Component k : c.getComponents()) {
			if (k instanceof tau.ui.components.StatusBadge b) out.add(b.getText());
			if (k instanceof java.awt.Container sub) out.addAll(badges(sub));
		}
		return out;
	}

	private static <T> T onEdt(Supplier<T> work) throws Exception {
		List<T> out = new ArrayList<>(1);
		SwingUtilities.invokeAndWait(() -> out.add(work.get()));
		return out.get(0);
	}
}
