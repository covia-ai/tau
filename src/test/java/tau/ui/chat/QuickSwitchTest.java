package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.awt.event.ActionEvent;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.AppConfig;
import tau.Identity;
import tau.SharedVenue;
import tau.chat.ChatBindings;
import tau.chat.ChatSession;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/** A message sent while another agent's chat is opening waits in the box, and never reaches the last agent. Headless. */
@ReadsLook
class QuickSwitchTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private final ChatBindings chats = new ChatBindings();
	private final CompletableFuture<String> committed = new CompletableFuture<>();
	private final String owner = Identity.of("quick-switch").userDID(shared.venue().did());

	private ChatSession session(String agent) {
		return new ChatSession(shared.venue().clientAs(owner), new AppConfig.Chat(agent,
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
	}

	private ChatPanel panel(ChatSession open) throws Exception {
		return EventThread.get(() -> {
			ChatPanel p = new ChatPanel();
			p.holdSendingWhile(chats::pending);
			p.setConversationCommittedListener(committed::complete);
			p.setSession(open);
			return p;
		});
	}

	private static void pressEnter(ChatPanel p) {
		p.input.getActionMap().get("send").actionPerformed(new ActionEvent(p.input, ActionEvent.ACTION_PERFORMED, ""));
	}

	@Test
	void aMessageWaitsForTheAgentChosen() throws Exception {
		ChatSession last = session("quick-last"), next = session("quick-next");
		ChatPanel p = panel(last);
		EventThread.get(() -> {
			long binding = chats.begin(true);
			p.input.setText("private words");
			pressEnter(p);
			pressEnter(p);
			assertEquals("private words", p.input.getText(), "kept");
			assertFalse(p.waitingForReply(), "not sent");
			chats.settle(binding);
			p.setSession(next);
			assertEquals("private words", p.input.getText(), "and not sent on its own");
			pressEnter(p);
			assertEquals("", p.input.getText());
			return null;
		});
		assertNotNull(committed.get(20, TimeUnit.SECONDS));
		assertNotNull(next.sessionId());
		assertNull(last.sessionId(), "the last agent heard nothing");
	}

	@Test
	void aSwitchDuringTheCheckBeforeSendingHoldsItToo() throws Exception {
		ChatSession last = session("quick-asked");
		ChatPanel p = panel(last);
		String text = "use sk-ant-api03-AbCdEfGhIjKlMnOpQrStUvWx";
		EventThread.get(() -> {
			p.askAboutKey = found -> {
				chats.begin(true);
				return ChatPanel.KeyChoice.SEND;
			};
			p.input.setText(text);
			pressEnter(p);
			assertEquals(text, p.input.getText());
			assertFalse(p.waitingForReply());
			return null;
		});
		assertNull(last.sessionId());
	}

	@Test
	void aSwitchThatFailsLetsTheChatGoOn() throws Exception {
		ChatSession last = session("quick-stays");
		ChatPanel p = panel(last);
		EventThread.get(() -> {
			long binding = chats.begin(true);
			p.input.setText("hello");
			pressEnter(p);
			chats.settle(binding);
			p.syncSending();
			pressEnter(p);
			assertEquals("", p.input.getText());
			return null;
		});
		assertNotNull(committed.get(20, TimeUnit.SECONDS));
		assertNotNull(last.sessionId());
	}

	@Test
	void sendIsGreyedWhileItWaits() throws Exception {
		ChatPanel p = panel(session("quick-greyed"));
		EventThread.get(() -> {
			assertTrue(p.canSend());
			chats.begin(true);
			p.syncSending();
			assertFalse(p.canSend());
			assertTrue(chats.turnBack());
			p.syncSending();
			assertTrue(p.canSend());
			return null;
		});
	}

	@Test
	void wordsHandedOverStayWithTheDraft() throws Exception {
		ChatSession last = session("quick-handed");
		ChatPanel p = panel(last);
		EventThread.get(() -> {
			chats.begin(true);
			p.input.setText("a draft");
			p.sendAsOwner("private words");
			assertEquals("a draft\n\nprivate words", p.input.getText());
			assertFalse(p.waitingForReply());
			return null;
		});
		assertNull(last.sessionId());
	}

	@Test
	void aHandoffOvertakenGivesItsWordsBack() {
		PrivateHandoff handoff = new PrivateHandoff();
		handoff.ask("vault", "private words", "tau", id -> { }, text -> fail("sent before the switch"));
		assertEquals("private words", handoff.bound("other", text -> fail("sent to another agent")));
		assertNull(handoff.drop());
	}
}
