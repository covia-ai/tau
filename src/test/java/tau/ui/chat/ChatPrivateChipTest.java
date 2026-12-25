package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.AppConfig;
import tau.Identity;
import tau.SessionHistory;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.ui.EventThread;
import tau.ui.ReadsLook;

/** The Private chip belongs to the chat on screen: a past one that used private data has it as it opens. Headless. */
@ReadsLook
class ChatPrivateChipTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void aPastChatOpensWithItsPrivateChip() throws Exception {
		String owner = Identity.of("private-chip").userDID(shared.venue().did());
		ChatSession session = new ChatSession(shared.venue().clientAs(owner), new AppConfig.Chat("private-chip",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
		CompletableFuture<String> asked = new CompletableFuture<>();
		ChatPanel panel = EventThread.get(() -> {
			ChatPanel p = new ChatPanel();
			p.setHost((ChatPanel.Host) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class<?>[] { ChatPanel.Host.class }, (proxy, m, args) -> {
					if (!"chatUsedPrivateData".equals(m.getName())) return null;
					asked.complete((String) args[1]);
					return true;
				}));
			p.setSession(session);
			assertFalse(p.chatMarkedPrivate(), "a new chat has used nothing");
			session.resume("ab12");
			p.restoreSelected(List.of(new SessionHistory.Message("assistant", "hi", null, false, false)));
			return p;
		});
		assertEquals("ab12", asked.get(10, TimeUnit.SECONDS), "asked about the chat that opened");
		// The answer reaches the event thread after the host gives it
		long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (!EventThread.get(panel::chatMarkedPrivate) && System.nanoTime() < until) Thread.onSpinWait();
		assertTrue(EventThread.get(panel::chatMarkedPrivate));
		assertFalse(EventThread.get(() -> {
			session.resume(null);
			panel.startNewConversation();
			return panel.chatMarkedPrivate();
		}), "a new chat starts without the old one's");
	}
}
