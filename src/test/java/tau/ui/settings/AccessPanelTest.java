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
import tau.Privilege;
import tau.PrivilegeWords;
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

	private boolean keeping, remembered;
	private List<AccessPanel.Row> rows = List.of();
	private volatile String made;
	private final java.util.Map<Privilege, Privilege.Who> set = new java.util.concurrent.ConcurrentHashMap<>();
	private volatile boolean refusing;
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
		public char[] rememberedPassphrase() { return remembered ? "pass".toCharArray() : null; }
		public String mintLogin(long seconds, boolean asOperator) { return "jwt"; }
		public boolean keepingToolToken() { return keeping; }
		public void keepToolToken(boolean keep) { }
		public boolean keepingOperatorToken() { return false; }
		public void keepOperatorToken(boolean keep) { }
		public String mcpUrl() { return "http://127.0.0.1:8085/mcp"; }
		public List<AccessPanel.Permission> permissions() {
			return java.util.Arrays.stream(Privilege.values())
				.map(p -> new AccessPanel.Permission(p, set.getOrDefault(p, p.starting), List.of("Odin"))).toList();
		}
		public void setPermission(Privilege p, Privilege.Who who) throws java.io.IOException {
			if (refusing) throw new java.io.IOException("Not now.");
			set.put(p, who);
		}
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

	@Test
	void aShownKeyIsHiddenOnceThePageIsLeft() throws Exception {
		remembered = true;
		rows = List.of(new AccessPanel.Row("mine", "Read only", 1L, "you", false, null));
		AccessPanel panel = EventThread.get(() -> new AccessPanel(host));
		javax.swing.SwingUtilities.invokeAndWait(panel::bind);
		awaitListed(panel, "mine");
		javax.swing.SwingUtilities.invokeAndWait(() -> SecretsPanelTest.press(panel, "Show the key"));
		long end = System.nanoTime() + 20_000_000_000L;
		while (!EventThread.get(() -> SecretsPanelTest.text(panel).lines().anyMatch("key"::equals))) {
			assertTrue(System.nanoTime() < end, "shown in time");
			Thread.sleep(5);
		}
		javax.swing.SwingUtilities.invokeAndWait(() -> SecretsPanelTest.leave(panel));
		assertFalse(EventThread.get(() -> SecretsPanelTest.text(panel).lines().anyMatch("key"::equals)), "back behind its mask");
	}

	@Test
	void whatAgentsMayDoShowsWhatStandsAndKeepsAChoice() throws Exception {
		rows = List.of(new AccessPanel.Row("mine", "Read only", 1L, "you", false, null));
		set.put(Privilege.REVOKE_TOKENS, Privilege.Who.OWNER);
		AccessPanel panel = EventThread.get(() -> new AccessPanel(host));
		assertFalse(EventThread.get(() -> panel.permission(Privilege.CREATE_TOKENS).isEnabled()), "nothing to choose until it is read");
		javax.swing.SwingUtilities.invokeAndWait(panel::bind);
		awaitChoice(panel, Privilege.REVOKE_TOKENS, Privilege.Who.OWNER);
		assertEquals(java.util.Map.of(Privilege.REVOKE_TOKENS, Privilege.Who.OWNER), set, "showing them sets nothing");
		assertEquals(Privilege.PERMISSIONS.choices().size(), EventThread.get(() -> panel.permission(Privilege.PERMISSIONS).getItemCount()));

		java.util.concurrent.atomic.AtomicReference<PrivilegeWords.Choice> asked = new java.util.concurrent.atomic.AtomicReference<>();
		panel.confirmOpening = chosen -> { asked.set(chosen); return false; };
		choose(panel, Privilege.CREATE_TOKENS, Privilege.Who.AGENTS);
		assertEquals(new PrivilegeWords.Choice(Privilege.CREATE_TOKENS, Privilege.Who.AGENTS), asked.get(),
			"letting others do it without them is confirmed first");
		awaitChoice(panel, Privilege.CREATE_TOKENS, Privilege.CREATE_TOKENS.starting);
		assertFalse(set.containsKey(Privilege.CREATE_TOKENS), "and declined, changes nothing");

		panel.confirmOpening = chosen -> true;
		choose(panel, Privilege.CREATE_TOKENS, Privilege.Who.AGENTS);
		long until = System.currentTimeMillis() + 5000;
		while (!set.containsKey(Privilege.CREATE_TOKENS) && System.currentTimeMillis() < until) Thread.onSpinWait();
		assertEquals(Privilege.Who.AGENTS, set.get(Privilege.CREATE_TOKENS));

		panel.confirmOpening = chosen -> { throw new AssertionError("closing one off needs no confirming"); };
		refusing = true;
		choose(panel, Privilege.ENVOYS, Privilege.Who.OWNER);
		awaitChoice(panel, Privilege.ENVOYS, Privilege.ENVOYS.starting);
	}

	private static void choose(AccessPanel panel, Privilege p, Privilege.Who who) throws Exception {
		javax.swing.SwingUtilities.invokeAndWait(() -> panel.permission(p).setSelectedItem(new PrivilegeWords.Choice(p, who)));
	}

	/** Waits until {@code p} shows {@code who} and may be chosen, which a worker sets on the event thread. */
	private static void awaitChoice(AccessPanel panel, Privilege p, Privilege.Who who) throws Exception {
		long until = System.currentTimeMillis() + 5000;
		boolean now;
		do {
			now = EventThread.get(() -> panel.permission(p).isEnabled() && new PrivilegeWords.Choice(p, who).equals(panel.permission(p).getSelectedItem()));
			if (!now) Thread.onSpinWait();
		} while (!now && System.currentTimeMillis() < until);
		assertTrue(now, p + " shows " + who);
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
