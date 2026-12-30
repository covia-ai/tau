package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import javax.accessibility.AccessibleState;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;
import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.components.Reveal;

/**
 * The agents Tau asked for help in a chat sit behind a quiet row, "2 agents
 * helped · Show agents": closed by default, remembered, the strip unchanged
 * once open, and no row at all while no agent has helped. Headless.
 */
@ChangesLook
class ChatAgentsRowTest {

	private static <T> T onEdt(Callable<T> c) throws Exception {
		Object[] out = new Object[1];
		Exception[] err = new Exception[1];
		SwingUtilities.invokeAndWait(() -> {
			try {
				out[0] = c.call();
			} catch (Exception e) {
				err[0] = e;
			}
		});
		if (err[0] != null) throw err[0];
		@SuppressWarnings("unchecked")
		T t = (T) out[0];
		return t;
	}

	private static SessionHistory.Step ask(String agent) {
		return new SessionHistory.Step(true, "agent_request", "ok", false, "{\"agentId\":\"" + agent + "\",\"input\":\"look\"}");
	}

	private static List<SessionHistory.Item> chat(SessionHistory.Step... steps) {
		return List.of(new SessionHistory.Message("user", "Find the launch notes", null, false, false),
			new SessionHistory.Activity(List.of(steps)),
			new SessionHistory.Message("assistant", "Here they are.", null, false, false));
	}

	private static ChatPanel panel(List<SessionHistory.Item> items) {
		ChatPanel panel = new ChatPanel();
		panel.orbitFor(() -> "did:key:zMe", () -> "tau", n -> {
		});
		panel.restore(items);
		return panel;
	}

	@Test
	void itStartsClosedAndSaysHowManyAgentsHelped() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			ChatPanel panel = panel(chat(ask("scout"), ask("relay")));
			Reveal row = panel.agents();
			assertTrue(panel.agentsOffered());
			assertFalse(row.isOpen(), "closed by default");
			assertEquals("2 agents helped · Show agents", row.getText());
			assertFalse(row.body().isVisible(), "the strip is not on screen, so nothing in it ticks");

			row.toggle();
			assertEquals("Hide agents", row.getText());
			assertTrue(row.body().isVisible());
			assertEquals(List.of("scout", "relay"), panel.orbit().strip().nodes().stream().map(n -> n.id()).toList(),
				"opened, it shows the strip as it was");
			assertEquals("Agents Tau asked for help in this chat", panel.orbit().caption());

			row.toggle();
			assertEquals("2 agents helped · Show agents", row.getText());
			return null;
		});
	}

	@Test
	void oneAgentReadsInTheSingular() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			assertEquals("1 agent helped · Show agents", panel(chat(ask("scout"))).agents().getText());
			return null;
		});
	}

	@Test
	void itTellsTheWindowWhoseRequestWasRefused() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			List<Map<String, String>> told = new java.util.ArrayList<>();
			ChatPanel panel = new ChatPanel();
			panel.onRefused(told::add);
			panel.orbitFor(() -> "did:key:zMe", () -> "tau", n -> {
			});
			SessionHistory.Step refused = new SessionHistory.Step(true, "agent_request",
				"Capability denied: requires social/room/post on x/social/room/launch-week. Your capabilities are: invoke on v/ops/", true,
				"{\"agentId\":\"scout\",\"input\":\"post it\"}");
			panel.restore(chat(refused));
			assertEquals(Map.of("did:key:zMe/g/scout", "social/room/post"), told.get(told.size() - 1));
			panel.restore(chat(ask("scout")));
			assertEquals(Map.of(), told.get(told.size() - 1), "a later answer clears it");
			return null;
		});
	}

	@Test
	void noRowWhenNoAgentHelped() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			ChatPanel none = panel(chat(new SessionHistory.Step(true, "covia_read", "ok", false, "{}")));
			assertFalse(none.agentsOffered(), "no empty row when no agent helped");
			ChatPanel empty = panel(List.of());
			assertFalse(empty.agentsOffered());
			return null;
		});
	}

	@Test
	void itReadsAsExpandedOrCollapsedAndIsReachedByKeyboard() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		onEdt(() -> {
			Reveal row = panel(chat(ask("scout"))).agents();
			assertTrue(row.isFocusable());
			var ac = row.getAccessibleContext();
			assertEquals("1 agent helped · Show agents", ac.getAccessibleName());
			assertTrue(ac.getAccessibleStateSet().contains(AccessibleState.COLLAPSED));
			assertTrue(row.getInputMap(javax.swing.JComponent.WHEN_FOCUSED)
				.get(javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER, 0)) != null, "Enter toggles it");
			row.toggle();
			assertTrue(ac.getAccessibleStateSet().contains(AccessibleState.EXPANDED));
			return null;
		});
	}

	@Test
	void itRemembersWhetherItWasLeftOpen() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		Map<String, String> kept = new HashMap<>();
		Reveal.Memory memory = new Reveal.Memory() {
			@Override
			public String get(String key) {
				return kept.get(key);
			}

			@Override
			public void put(String key, String value) {
				kept.put(key, value);
			}
		};
		ChatPanel.Host host = new ChatPanel.Host() {
			@Override
			public void newConversation() {
			}

			@Override
			public void inspectConversation(String sessionId) {
			}

			@Override
			public void showInSessions(String sessionId) {
			}

			@Override
			public void stopReply(tau.chat.ChatSession session, boolean waiting) {
			}

			@Override
			public Reveal.Memory memory() {
				return memory;
			}
		};
		onEdt(() -> {
			ChatPanel first = panel(chat(ask("scout")));
			first.setHost(host);
			assertFalse(first.agents().isOpen(), "closed until it is opened");
			first.agents().toggle();
			assertEquals("open", kept.get("chat.agents"));
			ChatPanel next = panel(chat(ask("scout")));
			next.setHost(host);
			assertTrue(next.agents().isOpen(), "opens as it was left");
			assertEquals("Hide agents", next.agents().getText());
			return null;
		});
	}
}
