package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.Maps;
import covia.adapter.TestAdapter;
import covia.api.Fields;
import covia.grid.Venue;
import tau.AppConfig;
import tau.Identity;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.ui.EventThread;
import tau.ui.ReadsLook;
import tau.ui.chat.ChatPanel.Replied;

/**
 * The panel tells of each reply to a message sent in it, and of each that
 * failed, with the chat it belongs to, though another chat is on screen by
 * then; and never of one the owner stopped.
 */
@ReadsLook
class ReplyElsewhereTest {
	private static final int T = 15;

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private final BlockingQueue<Replied> told = new LinkedBlockingQueue<>();

	private static Venue user(String name) {
		return shared.venue().clientAs(Identity.of(name).userDID(shared.venue().did()));
	}

	/** An agent whose model call waits at the gate {@code name}. */
	private static ChatSession held(Venue user, String name) throws Exception {
		user.invoke("v/ops/agent/create", Maps.of(Fields.AGENT_ID, name, Fields.CONFIG, Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", "v/test/ops/nevertoolllm", "model", "hold:" + name,
			"toolCallTimeoutMs", 3_600_000L, "caps", covia.venue.Config.UNRESTRICTED)))
			.get(T, TimeUnit.SECONDS).future().get(T, TimeUnit.SECONDS);
		return new ChatSession(user, new AppConfig.Chat(name, AppConfig.DEFAULT_OPERATION, "v/test/ops/nevertoolllm", ""), null, false);
	}

	private ChatPanel panel(ChatSession session) throws Exception {
		return EventThread.get(() -> {
			ChatPanel chat = new ChatPanel();
			chat.onReplied(told::add);
			chat.setSession(session);
			return chat;
		});
	}

	/**
	 * Sends a message and waits until the agent is at work on it and the session
	 * knows its chat. The agent starts on a thread of its own, so either can come first.
	 */
	private static void sendAndHold(ChatPanel chat, ChatSession session, TestAdapter.TestGate gate) throws Exception {
		EventThread.get(() -> {
			chat.sendAsOwner("take your time");
			return null;
		});
		assertTrue(gate.awaitEntered(T, TimeUnit.SECONDS), "the agent is at work");
		until(() -> session.sessionId() != null, "the venue has accepted the message");
	}

	private static void until(BooleanSupplier reached, String what) throws InterruptedException {
		long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(T);
		while (!reached.getAsBoolean()) {
			assertTrue(System.nanoTime() < end, what);
			Thread.sleep(10);
		}
	}

	private Replied next() throws InterruptedException {
		Replied r = told.poll(T, TimeUnit.SECONDS);
		assertTrue(r != null, "told of the reply");
		return r;
	}

	@Test
	void aReplyIsToldOfThoughItsChatWasLeft() throws Exception {
		ChatSession session = held(user("reply-elsewhere"), "reply-elsewhere");
		ChatPanel chat = panel(session);
		try (TestAdapter.TestGate gate = TestAdapter.createGate("reply-elsewhere")) {
			sendAndHold(chat, session, gate);
			String sid = session.sessionId();
			EventThread.get(() -> {
				chat.startNewConversation();
				return null;
			});
			assertTrue(told.isEmpty(), "nothing has come yet");
			gate.close();
			Replied r = next();
			assertEquals("reply-elsewhere", r.agent());
			assertEquals(sid, r.session());
			assertFalse(r.failed());
			assertFalse(r.onScreen());
		}
	}

	@Test
	void aStoppedReplyIsNotToldOfAndTheNextIs() throws Exception {
		ChatSession session = held(user("reply-stopped"), "reply-stopped");
		ChatPanel chat = panel(session);
		try (TestAdapter.TestGate gate = TestAdapter.createGate("reply-stopped")) {
			sendAndHold(chat, session, gate);
			assertTrue(session.stopReply());
		}
		// The panel has dealt with the stop once it takes a message as a new one again.
		until(() -> EventThread.get(chat::turnStatus) == null, "the stopped turn is over");
		assertTrue(told.isEmpty(), "the owner stopped it themselves");
		// The stopped call left its result in the chat, so the model now answers without another.
		EventThread.get(() -> {
			chat.sendAsOwner("and again");
			return null;
		});
		Replied r = next();
		assertFalse(r.failed(), "the next one is the first told of");
		assertTrue(r.onScreen());
	}

	@Test
	void aReplyThatFailsIsToldOfAsFailed() throws Exception {
		Venue user = user("reply-failed");
		user.invoke("v/ops/agent/create", Maps.of(Fields.AGENT_ID, "broken", Fields.CONFIG, Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", "v/test/ops/error")))
			.get(T, TimeUnit.SECONDS).future().get(T, TimeUnit.SECONDS);
		ChatPanel chat = panel(new ChatSession(user, new AppConfig.Chat("broken", AppConfig.DEFAULT_OPERATION, "v/test/ops/error", ""), null, false));
		try (var logs = tau.ExpectedLogs.warn(ChatPanel.class, "Chat send failed")) {
			EventThread.get(() -> {
				chat.sendAsOwner("hello");
				return null;
			});
			Replied r = next();
			assertTrue(r.failed());
			assertTrue(r.onScreen());
			assertTrue(r.session() != null, "the failed message is in a chat, which can be opened");
			EventThread.get(() -> null); // the failure is shown, and logged, before the panel is let go
		}
	}
}
