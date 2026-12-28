package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.AppConfig;
import tau.Identity;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/** The box while the venue is still starting: a message sent then goes to the chat that opens, and to no other. Headless. */
@ReadsLook
class StartingUpTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private final CompletableFuture<String> committed = new CompletableFuture<>();
	private ChatPanel p;

	@BeforeEach
	void open() throws Exception {
		p = EventThread.get(() -> {
			ChatPanel panel = new ChatPanel();
			panel.setConversationCommittedListener(committed::complete);
			return panel;
		});
	}

	private static ChatSession session(String agent) {
		String owner = Identity.of("starting-up").userDID(shared.venue().did());
		return new ChatSession(shared.venue().clientAs(owner), new AppConfig.Chat(agent,
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
	}

	private void write(String text) {
		p.input.setText(text);
	}

	private void pressEnter() {
		p.input.getActionMap().get("send").actionPerformed(new ActionEvent(p.input, ActionEvent.ACTION_PERFORMED, ""));
	}

	/** Everything the chat put off until after the event that opened it. */
	private static void settle() throws Exception {
		EventThread.get(() -> null);
	}

	@Test
	void aMessageSentBeforeThereIsAChatGoesWhenItOpens() throws Exception {
		ChatSession first = session("starting-first");
		EventThread.get(() -> {
			p.setStartingUp(true);
			assertTrue(p.input.isEnabled() && p.canSend(), "it can be written");
			write("early words");
			pressEnter();
			assertEquals("early words", p.input.getText(), "kept until it goes");
			p.setSession(first);
			return null;
		});
		settle();
		assertEquals("", EventThread.get(p.input::getText));
		assertNotNull(committed.get(20, TimeUnit.SECONDS));
		assertNotNull(first.sessionId());
	}

	@Test
	void aMessageChangedSinceIsLeftToTheOwner() throws Exception {
		EventThread.get(() -> {
			p.setStartingUp(true);
			write("early words");
			pressEnter();
			write("early words, and more");
			p.setSession(session("starting-changed"));
			return null;
		});
		settle();
		EventThread.get(() -> {
			assertEquals("early words, and more", p.input.getText());
			assertFalse(p.waitingForReply());
			return null;
		});
	}

	@Test
	void aRestartSendsNothingToTheNextChat() throws Exception {
		ChatSession last = session("starting-last"), next = session("starting-next");
		EventThread.get(() -> {
			p.setSession(last);
			p.setStartingUp(true);
			write("for the last one");
			pressEnter();
			p.setSession(next);
			return null;
		});
		settle();
		EventThread.get(() -> {
			assertEquals("for the last one", p.input.getText());
			assertFalse(p.waitingForReply());
			return null;
		});
		assertNull(last.sessionId());
		assertNull(next.sessionId());
	}

	@Test
	void aStartThatFailsKeepsTheMessage() throws Exception {
		EventThread.get(() -> {
			p.setStartingUp(true);
			write("early words");
			pressEnter();
			p.setStartingUp(false);
			assertFalse(p.input.isEnabled(), "nobody to write to");
			p.setStartingUp(true); // tried again
			p.setSession(session("starting-again"));
			return null;
		});
		settle();
		EventThread.get(() -> {
			assertEquals("early words", p.input.getText());
			assertFalse(p.waitingForReply(), "sent once more by the owner, or not at all");
			return null;
		});
	}
}
