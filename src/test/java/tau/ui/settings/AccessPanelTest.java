package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import convex.lattice.ALatticeComponent;
import tau.ConnectTool;
import tau.ui.EventThread;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.Tokens;

/**
 * Settings → Access offers scoped tokens only until the owner asks for the
 * advanced options: logins as them or as the venue operator, the Unrestricted
 * preset and keys that last until revoked stay reachable behind that step,
 * and show at once when one of the local logins is already kept. Connect
 * names no tool beyond the generic clients' settings, writes each client's
 * settings, and never takes a name already in use. A token an agent made
 * offers no new key here. Headless.
 */
@ReadsLook
class AccessPanelTest {

	private boolean keeping;
	private List<AccessPanel.Row> rows = List.of();
	private volatile String made;
	private CountDownLatch creating = new CountDownLatch(1);

	private final AccessPanel.Host host = new AccessPanel.Host() {
		public List<AccessPanel.Row> tokens() { return rows; }
		public ALatticeComponent<?> tokenStore() { return null; }
		public String chatAgentId() { return "Tau"; }
		public String createToken(String name, Tokens.Scope scope, Long lifetimeSeconds) {
			made = name;
			creating.countDown();
			return "key";
		}
		public String newTokenKey(String name) { return "key"; }
		public void revokeToken(String name) { }
		public String revealTokenKey(String name, char[] passphrase) { return "key"; }
		public char[] rememberedPassphrase() { return null; }
		public String mintLogin(long seconds, boolean asOperator) { return "jwt"; }
		public boolean keepingToolToken() { return keeping; }
		public void keepToolToken(boolean keep) { }
		public boolean keepingOperatorToken() { return false; }
		public void keepOperatorToken(boolean keep) { }
		public String mcpUrl() { return "http://127.0.0.1:8085/mcp"; }
	};

	@Test
	@OnEventThread
	void advancedAccessIsBehindItsOwnStep() {
		AccessPanel panel = new AccessPanel(host);
		assertFalse(panel.advancedShown());
		List<String> offered = panel.offered();
		assertTrue(offered.contains("READ_ONLY"), "the scoped presets are offered");
		assertFalse(offered.contains("LOGIN"));
		assertFalse(offered.contains("OPERATOR"));
		assertFalse(offered.contains("UNRESTRICTED"));
		assertFalse(panel.offersUntilRevoked());
		panel.showAdvanced();
		offered = panel.offered();
		assertTrue(offered.containsAll(List.of("LOGIN", "OPERATOR", "UNRESTRICTED")), "still reachable");
		assertTrue(panel.offersUntilRevoked());
	}

	@Test
	@OnEventThread
	void aLocalLoginAlreadyKeptStaysInView() {
		keeping = true;
		assertTrue(new AccessPanel(host).advancedShown());
	}

	@Test
	@OnEventThread
	void aConnectedToolGetsItsSettingsAndAFreeName() {
		AccessPanel panel = new AccessPanel(host);
		assertEquals("claude-code", panel.connectName(ConnectTool.Client.CLAUDE_CODE));
		assertEquals("mcp-client", panel.connectName(ConnectTool.Client.CODEX), "the generic clients share a name");
		panel.showConnected(ConnectTool.Client.OTHER_HTTP, "mcp-client", "http://127.0.0.1:8085/mcp", "the-key");
		assertTrue(panel.madeShown());
		assertTrue(panel.connectSettings().contains("\"Authorization\": \"Bearer the-key\""));
	}

	@Test
	@OnEventThread
	void theGenericClientWritesTomlWhenAsked() {
		AccessPanel panel = new AccessPanel(host);
		panel.chooseClient(ConnectTool.Client.CODEX);
		assertEquals(ConnectTool.Client.CODEX, panel.chosenClient(), "TOML settings, as before");
		panel.chooseClient(ConnectTool.Client.CURSOR);
		assertEquals(ConnectTool.Client.OTHER_HTTP, panel.chosenClient(), "JSON settings, as before");
	}

	@Test
	void aNameMustFitAndBeFree() throws Exception {
		rows = List.of(new AccessPanel.Row("claude-code", "Read only", 1L, "you", false, null));
		AccessPanel panel = EventThread.get(() -> new AccessPanel(host));
		javax.swing.SwingUtilities.invokeAndWait(panel::bind);
		awaitListed(panel, "claude-code");
		assertNotNull(panel.nameProblem("claude-code"), "taken");
		assertNotNull(panel.nameProblem("Claude Code"), "not the venue's pattern");
		assertNotNull(panel.nameProblem(""));
		assertNull(panel.nameProblem("claude-code-2"));
		assertEquals("claude-code-2", panel.connectName(ConnectTool.Client.CLAUDE_CODE));
	}

	@Test
	void connectMakesTheNamedToken() throws Exception {
		AccessPanel panel = EventThread.get(() -> new AccessPanel(host));
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			panel.chooseClient(ConnectTool.Client.CLAUDE_CODE);
			panel.connectNow();
		});
		assertTrue(creating.await(5, TimeUnit.SECONDS));
		assertEquals("claude-code", made);
	}

	@Test
	@OnEventThread
	void aLoginShowsOnceOnTheCard() {
		AccessPanel panel = new AccessPanel(host);
		panel.showAdvanced();
		panel.makeLogin(false, 3600, "1 hour");
		assertEquals("jwt", panel.connectSettings());
	}

	@Test
	void onlyTheOwnersTokensOfferANewKey() throws Exception {
		rows = List.of(new AccessPanel.Row("mine", "Read only", 1L, "you", false, null),
			new AccessPanel.Row("scout", "Collaborate", 2L, "scout", false, null));
		AccessPanel panel = EventThread.get(() -> new AccessPanel(host));
		javax.swing.SwingUtilities.invokeAndWait(panel::bind);
		awaitListed(panel, "mine");
		java.util.Set<String>[] renewable = new java.util.Set[1];
		javax.swing.SwingUtilities.invokeAndWait(() -> renewable[0] = panel.renewable());
		assertEquals(java.util.Set.of("mine"), renewable[0]);
	}

	/** Waits until the list shows {@code name}, which its worker sets on the event thread. */
	private static void awaitListed(AccessPanel panel, String name) throws Exception {
		long until = System.currentTimeMillis() + 5000;
		boolean[] now = { false };
		do {
			javax.swing.SwingUtilities.invokeAndWait(() -> now[0] = panel.nameProblem(name) != null
				&& panel.nameProblem(name).startsWith("A token already"));
			if (!now[0]) Thread.onSpinWait();
		} while (!now[0] && System.currentTimeMillis() < until);
		assertTrue(now[0], name + " listed");
	}
}
