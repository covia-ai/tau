package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import covia.grid.Venue;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.model.AgentRef;
import tau.model.PrivateAgent;

/**
 * The check-before-you-send card's "ask your private agent instead": offered
 * only when an agent other than the chat on screen is still private; of
 * several, the one used last, else the first by name; and choosing it sends
 * the message to that agent's chat, once the chat has switched to it, and
 * never to the chat it was typed in. Headless, on the echo model.
 */
@tau.ui.ReadsLook
class PrivateAskTest {

	private static final String CARD = "4111 1111 1111 1111";

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
	}

	/** A configuration made from the private template, still within it. */
	private static AMap<AString, ACell> privateConfig() {
		return Maps.of(PrivateAgent.MARKER, CVMBool.TRUE, "caps", PrivateAgent.CAPS,
			"llmOperation", "v/ops/langchain/ollama", "model", "qwen3:8b");
	}

	/** {@code record} (or an empty one) carrying {@code config}. */
	@SuppressWarnings("unchecked")
	private static ACell withConfig(ACell record, ACell config) {
		AMap<AString, ACell> base = (record instanceof AMap) ? (AMap<AString, ACell>) record : Maps.empty();
		return base.assoc(Strings.create("config"), config);
	}

	private static void assumeLocalOllama() {
		Assumptions.assumeTrue(PrivateAgent.loopback(PrivateAgent.ollamaUrl()), "Ollama is set to another computer here");
	}

	private static ChatSession session(Venue client, String agentId) {
		return new ChatSession(client, new AppConfig.Chat(agentId, AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo the user."), "Owner");
	}

	@Test
	void noPrivateAgentHidesTheChoice() throws Exception {
		List<AgentRef> agents = List.of(new AgentRef("main", "Tau"), new AgentRef("helper", "Helper"));
		Map<String, ACell> records = Map.of("helper", withConfig(null, Maps.of("llmOperation", "v/ops/langchain/ollama")));
		assertNull(PrivateHandoff.choose(agents, records::get, "main"));

		List<Boolean> offered = new CopyOnWriteArrayList<>();
		ChatPanel panel = onEdt(ChatPanel::new);
		panel.setHost(new ChatPanel.Host() {
			public void newConversation() { }
			public void inspectConversation(String sessionId) { }
			public void showInSessions(String sessionId) { }
			public void stopReply(tau.chat.ChatSession session, boolean waiting) { }
			@Override public String privateAgentId() { return PrivateHandoff.choose(agents, records::get, "main"); }
		});
		assertFalse(onEdt(() -> {
			panel.askAboutPersonal = (found, agent) -> {
				offered.add(agent != null);
				return ChatPanel.PersonalChoice.KEEP;
			};
			return panel.personalChecked("pay with " + CARD);
		}));
		assertEquals(List.of(false), offered, "no private agent: the choice is not offered");
	}

	@Test
	void anAgentNoLongerPrivateIsNotOffered() {
		assumeLocalOllama();
		List<AgentRef> agents = List.of(new AgentRef("main", "Tau"), new AgentRef("vault", "Vault"));
		AMap<AString, ACell> widened = privateConfig().assoc(Strings.create("llmOperation"),
			Strings.create("v/models/openai/gpt-5.4-mini"));
		assertEquals(PrivateAgent.State.NO_LONGER_PRIVATE, PrivateAgent.state(widened));
		assertNull(PrivateHandoff.choose(agents, Map.of("vault", withConfig(null, widened))::get, "main"));
		assertEquals("vault", PrivateHandoff.choose(agents, Map.of("vault", withConfig(null, privateConfig()))::get, "main"));
		assertNull(PrivateHandoff.choose(agents, Map.of("vault", withConfig(null, privateConfig()))::get, "vault"),
			"the chat on screen is not offered to itself");
	}

	@Test
	void theOneUsedLastIsOfferedElseTheFirstByName() throws Exception {
		assumeLocalOllama();
		List<AgentRef> agents = List.of(new AgentRef("main", "Tau"), new AgentRef("zed", "Zed"),
			new AgentRef("amy", "amy"));
		Map<String, ACell> fresh = Map.of("zed", withConfig(null, privateConfig()), "amy", withConfig(null, privateConfig()));
		assertEquals("amy", PrivateHandoff.choose(agents, fresh::get, "main"), "none used: the first by name");

		String did = Identity.of("private-pick").userDID(venue.did());
		Venue client = venue.clientAs(did);
		session(client, "pick-amy").send("earlier");
		session(client, "pick-zed").send("later");
		List<AgentRef> used = List.of(new AgentRef("pick-amy", "amy"), new AgentRef("pick-zed", "Zed"));
		Function<String, ACell> records = id -> withConfig(venue.agentRecord(did, id), privateConfig());
		assertEquals("pick-zed", PrivateHandoff.choose(used, records, null), "the one used last");
	}

	@Test
	void choosingItSendsToThatAgentsChatAndNotThisOne() throws Exception {
		assumeLocalOllama();
		String did = Identity.of("private-ask").userDID(venue.did());
		Venue client = venue.clientAs(did);
		ChatSession main = session(client, "ask-main");
		main.send("hello");
		ChatSession vault = session(client, "ask-vault");

		List<AgentRef> agents = List.of(new AgentRef("ask-main", "Tau"), new AgentRef("ask-vault", "Vault"));
		Function<String, ACell> records = id -> id.equals("ask-vault") ? withConfig(venue.agentRecord(did, id), privateConfig())
			: venue.agentRecord(did, id);
		String[] current = { "ask-main" };
		PrivateHandoff handoff = new PrivateHandoff();
		CompletableFuture<String> committed = new CompletableFuture<>();
		ChatPanel panel = onEdt(ChatPanel::new);
		panel.setHost(new ChatPanel.Host() {
			public void newConversation() { }
			public void inspectConversation(String sessionId) { }
			public void showInSessions(String sessionId) { }
			public void stopReply(tau.chat.ChatSession session, boolean waiting) { }
			@Override public String privateAgentId() { return PrivateHandoff.choose(agents, records, current[0]); }
			@Override public void askPrivateAgent(String agentId, String text) {
				// The switch binds off the event thread and lands later, as the app's does.
				handoff.ask(agentId, text, current[0], aid -> new Thread(() -> SwingUtilities.invokeLater(() -> {
					panel.setSession(vault);
					current[0] = aid;
					handoff.bound(aid, panel::sendAsOwner);
				})).start(), panel::sendAsOwner);
			}
		});
		onEdt(() -> {
			panel.setSession(main);
			panel.setConversationCommittedListener(committed::complete);
			return null;
		});

		String text = "pay with " + CARD + " please";
		List<String> offeredTo = new CopyOnWriteArrayList<>();
		assertTrue(onEdt(() -> {
			panel.input.setText(text);
			panel.askAboutPersonal = (found, agent) -> {
				offeredTo.add(agent);
				return ChatPanel.PersonalChoice.PRIVATE;
			};
			boolean sentHere = panel.keyChecked(panel.input.getText().trim());
			return !sentHere && handoff.waiting();
		}), "not sent here, and held until the chat is the private agent's");
		assertEquals(List.of("ask-vault"), offeredTo);

		committed.get(30, TimeUnit.SECONDS);
		assertTrue(String.valueOf(venue.agentRecord(did, "ask-vault")).contains(CARD), "the private agent's chat has it");
		assertFalse(String.valueOf(venue.agentRecord(did, "ask-main")).contains(CARD), "the chat it was typed in does not");
		assertEquals("", onEdt(panel.input::getText), "the box is cleared");
	}

	private static <T> T onEdt(Supplier<T> work) throws Exception {
		List<T> out = new ArrayList<>(1);
		SwingUtilities.invokeAndWait(() -> out.add(work.get()));
		return out.get(0);
	}
}
