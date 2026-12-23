package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import javax.swing.SwingUtilities;
import javax.swing.undo.UndoManager;

import org.junit.jupiter.api.Test;

import tau.ui.components.Undo;

/**
 * A message holding something shaped like a key is caught before it is sent:
 * stored as a secret on request (and not sent), sent only when the owner
 * says so, kept otherwise; a message with no key is never asked about. What
 * is stored is the whole key, a private key's whole block among them, and
 * the box is left naming the secret it was stored as, with nothing of the key
 * in it. Headless.
 */
@tau.ui.ReadsLook
class KeyCatchTest {

	private static final String KEY = "sk-ant-api03-AbCdEfGhIjKlMnOpQrStUvWx";
	private static final String BODY_1 = "b3BlbnNzaC1rZXktdjEAAAAABG5vbmUAAAAEbm9uZQAAAAAAAAABAAAAMwAAAAtzc2gtZW";
	private static final String BODY_2 = "QyNTUxOQAAACBzZWVkZWQtc2VlZGVkLXNlZWRlZC1zZWVkZWQtc2VlZGVkAAAAmAAAAAAA";

	/** A chat panel whose host keeps what it is given, as the name {@code storedAs} picks. */
	private record Chat(ChatPanel panel, List<String> stored) {
	}

	private static Chat chat(UnaryOperator<String> storedAs) throws Exception {
		List<String> stored = new CopyOnWriteArrayList<>();
		ChatPanel panel = onEdt(ChatPanel::new);
		panel.setHost(new ChatPanel.Host() {
			public void newConversation() { }
			public void inspectConversation(String sessionId) { }
			public void showInSessions(String sessionId) { }
			public void stopReply(tau.chat.ChatSession session, boolean waiting) { }
			@Override public String storeNewSecret(String name, String value) {
				stored.add(value);
				return storedAs.apply(name);
			}
		});
		return new Chat(panel, stored);
	}

	/** The owner types {@code text} and sends it, choosing {@code choice} if asked; whether it would go out. */
	private static boolean send(ChatPanel panel, String text, ChatPanel.KeyChoice choice) throws Exception {
		return onEdt(() -> {
			panel.input.setText(text);
			panel.askAboutKey = found -> choice;
			return panel.keyChecked(panel.input.getText().trim());
		});
	}

	/** The name the last store left in the box, once it has landed. */
	private static String stored(ChatPanel panel) throws Exception {
		return panel.keyStore.get(10, TimeUnit.SECONDS);
	}

	@Test
	void aKeyIsCaughtBeforeItIsSent() throws Exception {
		Chat chat = chat(name -> name);
		ChatPanel panel = chat.panel();
		List<String> asked = new ArrayList<>();
		assertTrue(onEdt(() -> {
			panel.askAboutKey = found -> {
				asked.add(found.secretName());
				return ChatPanel.KeyChoice.STORE;
			};
			return panel.keyChecked("summarise my notes");
		}), "no key: sent");
		assertTrue(asked.isEmpty(), "and nothing asked");

		assertFalse(send(panel, "use " + KEY + " for this", ChatPanel.KeyChoice.STORE), "stored instead of sent");
		String name = stored(panel);
		assertEquals(List.of(KEY), chat.stored());
		String box = onEdt(panel.input::getText);
		assertFalse(box.contains(KEY), box);
		assertTrue(box.contains("s/" + name), "the box names the secret instead: " + box);

		assertTrue(send(panel, "use " + KEY, ChatPanel.KeyChoice.SEND), "sent only when the owner says so");
		assertFalse(send(panel, "use " + KEY, ChatPanel.KeyChoice.KEEP), "kept in the box otherwise");
		assertEquals(1, chat.stored().size(), "and stored only when asked");
	}

	@Test
	void aWholePrivateKeyIsStoredAndNothingOfItIsSent() throws Exception {
		Chat chat = chat(name -> name);
		ChatPanel panel = chat.panel();
		String block = "-----BEGIN OPENSSH PRIVATE KEY-----\n" + BODY_1 + "\n" + BODY_2 + "\n-----END OPENSSH PRIVATE KEY-----";
		assertFalse(send(panel, "here is my key\n" + block + "\nplease keep it", ChatPanel.KeyChoice.STORE));
		stored(panel);
		assertEquals(List.of(block), chat.stored(), "the whole block, not its first line");
		assertNothingOfTheKeyIsSent(panel);

		// Without its END line, everything from the BEGIN line on is the key.
		String cut = "-----BEGIN RSA PRIVATE KEY-----\n" + BODY_1 + "\n" + BODY_2;
		assertFalse(send(panel, "key:\n" + cut, ChatPanel.KeyChoice.STORE));
		stored(panel);
		assertEquals(cut, chat.stored().get(1));
		assertNothingOfTheKeyIsSent(panel);
	}

	/** What the box now holds goes out as it is, asking nothing, and carries no line of the key. */
	private static void assertNothingOfTheKeyIsSent(ChatPanel panel) throws Exception {
		String box = onEdt(panel.input::getText);
		for (String part : new String[] { "PRIVATE KEY", BODY_1, BODY_2 }) assertFalse(box.contains(part), box);
		assertTrue(onEdt(() -> {
			panel.askAboutKey = found -> fail("asked again about " + found.kind());
			return panel.keyChecked(box.trim());
		}), "nothing key-shaped is left to catch");
	}

	@Test
	void theBoxNamesTheSecretTheKeyWasStoredAs() throws Exception {
		ChatPanel panel = chat(name -> name + "_2").panel();
		assertFalse(send(panel, "use " + KEY, ChatPanel.KeyChoice.STORE));
		assertEquals("ANTHROPIC_API_KEY_2", stored(panel));
		assertTrue(onEdt(panel.input::getText).contains("s/ANTHROPIC_API_KEY_2"), "the name used, not the one asked for");
	}

	@Test
	void undoCannotBringAStoredKeyBackIntoTheBox() throws Exception {
		ChatPanel panel = chat(name -> name).panel();
		assertFalse(onEdt(() -> {
			// Typed, not set, so the box remembers it as it would the owner's own edit.
			panel.input.replaceSelection("use " + KEY);
			panel.askAboutKey = found -> ChatPanel.KeyChoice.STORE;
			return panel.keyChecked(panel.input.getText().trim());
		}));
		assertEquals("ANTHROPIC_API_KEY", stored(panel));
		assertFalse(onEdt(() -> ((UndoManager) panel.input.getClientProperty(Undo.KEY)).canUndo()));
	}

	@Test
	void aKeyThatCouldNotBeStoredStaysInTheBox() throws Exception {
		Chat chat = chat(name -> null);
		ChatPanel panel = chat.panel();
		assertFalse(send(panel, "use " + KEY, ChatPanel.KeyChoice.STORE), "not sent either");
		assertNull(stored(panel));
		assertEquals("use " + KEY, onEdt(panel.input::getText), "the owner's words are kept");
	}

	@Test
	void aPlatformsTokenCanBeSavedAsItsConnection() throws Exception {
		String github = "ghp_" + "a1".repeat(18);
		String slackUser = "xoxp-" + "1a".repeat(10);
		assertEquals("github", ChatPanel.pastePlatform(tau.KeyShapes.find(github)).id());
		assertEquals("slack", ChatPanel.pastePlatform(tau.KeyShapes.find(slackUser)).id());
		assertNull(ChatPanel.pastePlatform(tau.KeyShapes.find(KEY)), "a model key is no connection");
		assertNull(ChatPanel.pastePlatform(tau.KeyShapes.find("ATATT3" + "x1".repeat(30))),
			"a token that needs a site and an email is connected on the Platforms tab");

		List<String> saved = new CopyOnWriteArrayList<>();
		List<String> asked = new CopyOnWriteArrayList<>();
		ChatPanel panel = onEdt(ChatPanel::new);
		panel.setHost(new ChatPanel.Host() {
			public void newConversation() { }
			public void inspectConversation(String sessionId) { }
			public void showInSessions(String sessionId) { }
			public void stopReply(tau.chat.ChatSession session, boolean waiting) { }
			@Override public boolean platformConnected(tau.connections.Platform p) { return true; }
			@Override public tau.connections.PlatformTest.Result connectPasted(tau.connections.Platform p, String value) {
				saved.add(p.id() + " " + value);
				return new tau.connections.PlatformTest.Result(tau.connections.PlatformTest.Outcome.CONNECTED, "@sam",
					"Connected as @sam.", null, null, null, null);
			}
		});
		onEdt(() -> panel.confirmReplace = p -> {
			asked.add(p.id());
			return false;
		});
		assertFalse(send(panel, "use " + slackUser, ChatPanel.KeyChoice.CONNECT));
		assertEquals(List.of("slack"), asked, "replacing a stored token asks first");
		assertTrue(saved.isEmpty(), "and a no saves nothing");

		onEdt(() -> panel.confirmReplace = p -> true);
		assertFalse(send(panel, "use " + slackUser + " please", ChatPanel.KeyChoice.CONNECT), "saved, not sent");
		assertEquals("SLACK_USER_TOKEN", stored(panel), "under the name its skill reads, by its prefix");
		assertEquals(List.of("slack " + slackUser), saved);
		String box = onEdt(panel.input::getText);
		assertFalse(box.contains(slackUser), box);
	}

	@Test
	void personalDataWaitsForTheOwnersChoice() throws Exception {
		String card = "4111 1111 1111 1111";
		List<String> privately = new CopyOnWriteArrayList<>();
		String[] privateAgent = { null };
		ChatPanel panel = onEdt(ChatPanel::new);
		panel.setHost(new ChatPanel.Host() {
			public void newConversation() { }
			public void inspectConversation(String sessionId) { }
			public void showInSessions(String sessionId) { }
			public void stopReply(tau.chat.ChatSession session, boolean waiting) { }
			@Override public String privateAgentId() { return privateAgent[0]; }
			@Override public void askPrivateAgent(String agentId, String text) { privately.add(agentId + ": " + text); }
		});
		List<Boolean> offered = new CopyOnWriteArrayList<>();
		java.util.function.Function<ChatPanel.PersonalChoice, Boolean> send = choice -> {
			try {
				return onEdt(() -> {
					panel.input.setText("pay with " + card + " please");
					panel.askAboutPersonal = (found, agent) -> {
						offered.add(agent != null);
						assertEquals("a card number", found.kind());
						return choice;
					};
					return panel.keyChecked(panel.input.getText().trim());
				});
			} catch (Exception e) {
				throw new AssertionError(e);
			}
		};
		assertTrue(onEdt(() -> {
			panel.askAboutPersonal = (f, a) -> fail("asked about " + f.kind());
			return panel.keyChecked("order 1234567890 ships on 2026-12-11 for £12.99");
		}), "ordinary text is never stopped");

		assertFalse(send.apply(ChatPanel.PersonalChoice.KEEP), "nothing is sent until the owner chooses");
		assertEquals(List.of(false), offered, "no private agent: no such choice");
		assertTrue(send.apply(ChatPanel.PersonalChoice.SEND), "sent when the owner says so");
		assertFalse(send.apply(ChatPanel.PersonalChoice.REMOVE));
		assertEquals("pay with please", onEdt(panel.input::getText), "removed from the box, the rest kept");

		privateAgent[0] = "Vault";
		assertFalse(send.apply(ChatPanel.PersonalChoice.PRIVATE), "not sent here");
		assertEquals(List.of("Vault: pay with " + card + " please"), privately, "asked of the private agent instead");
		assertTrue(offered.get(offered.size() - 1), "offered once a private agent exists");
		assertTrue(ChatPanel.personalQuestion(tau.PersonalData.find(card), true)
			.startsWith("This looks like a card number. Send anyway, remove it, or ask your private agent instead."));
	}

	private static <T> T onEdt(Supplier<T> work) throws Exception {
		List<T> out = new ArrayList<>(1);
		SwingUtilities.invokeAndWait(() -> out.add(work.get()));
		return out.get(0);
	}
}
