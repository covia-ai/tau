package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tau.TokenPreset;
import tau.ui.orbit.ReachMap;

/** The reach map draws the named tokens listed and nothing else: never a login, which is kept nowhere. Headless. */
class AccessReachTest {

	@Test
	void onlyTheListedNamedTokensAreDrawn() {
		List<AccessPanel.Row> rows = List.of(new AccessPanel.Row("writer", "Collaborate", 1L, "you", false, null),
			new AccessPanel.Row("notes-sync", "Read only", 2L, "you", false, 5L));
		Map<String, tau.Tokens.Scope> scopes = Map.of("writer", TokenPreset.COLLABORATE.scope("a".repeat(32)), "notes-sync",
			TokenPreset.READ_ONLY.scope("tau"), "login", TokenPreset.UNRESTRICTED.scope("tau"));
		ReachMap.Model m = AccessPanel.reachModel(rows, scopes, id -> id);
		assertEquals(List.of("writer", "notes-sync"), m.tokens().stream().map(ReachMap.Token::name).toList());
		assertTrue(m.targets().stream().noneMatch(t -> t.kind() == ReachMap.Kind2.EVERYTHING),
			"a scope with no listed token behind it draws nothing");
		assertEquals(List.of("x/social/room/" + "a".repeat(32), "w/"), m.targets().stream().map(ReachMap.Target::key).toList());
	}

	@Test
	void aTokenAcceptedBeyondMcpCarriesALineAndAnUnknownOneIsLeftOff() {
		List<AccessPanel.Row> rows = List.of(new AccessPanel.Row("ci", "Custom", 1L, "you", false, null),
			new AccessPanel.Row("stale", "Custom", 2L, "you", false, null));
		Map<String, tau.Tokens.Scope> scopes = new java.util.HashMap<>();
		scopes.put("ci", null); // accepted beyond the MCP endpoint
		ReachMap.Model m = AccessPanel.reachModel(rows, scopes, id -> id);
		assertEquals(List.of("ci"), m.tokens().stream().map(ReachMap.Token::name).toList(), "a token with no scope known is left off");
		for (ReachMap.Token t : m.tokens()) assertTrue(!t.lines().isEmpty(), t.name() + " is drawn with a line");
		assertEquals(List.of("beyond"), m.targets().stream().map(ReachMap.Target::key).toList());
	}

	/** A page whose Host lists {@code rows} with Read only scopes, remembering in {@code kept}. */
	private static AccessPanel page(List<AccessPanel.Row> rows, Map<String, String> kept) {
		return new AccessPanel(new AccessPanel.Host() {
			public List<AccessPanel.Row> tokens() { return rows; }
			public convex.lattice.ALatticeComponent<?> tokenStore() { return null; }
			public String chatAgentId() { return "Tau"; }
			public String createToken(String name, tau.Tokens.Scope scope, Long lifetimeSeconds) { return "key"; }
			public String newTokenKey(String name) { return "key"; }
			public void revokeToken(String name) { }
			public String revealTokenKey(String name, char[] passphrase) { return "key"; }
			public char[] rememberedPassphrase() { return null; }
			public String mintLogin(long seconds, boolean asOperator) { return "jwt"; }
			public boolean keepingToolToken() { return false; }
			public void keepToolToken(boolean keep) { }
			public boolean keepingOperatorToken() { return false; }
			public void keepOperatorToken(boolean keep) { }

			@Override
			public Map<String, tau.Tokens.Scope> tokenScopes() {
				Map<String, tau.Tokens.Scope> m = new java.util.HashMap<>();
				for (AccessPanel.Row r : rows) m.put(r.name(), TokenPreset.READ_ONLY.scope("tau"));
				return m;
			}

			@Override
			public tau.ui.components.Reveal.Memory memory() {
				return new tau.ui.components.Reveal.Memory() {
					public String get(String key) { return kept.get(key); }
					public void put(String key, String value) { kept.put(key, value); }
				};
			}
		});
	}

	private static void settle(AccessPanel panel, boolean offered) throws Exception {
		long until = System.currentTimeMillis() + 10_000;
		boolean[] now = new boolean[1];
		do {
			Thread.sleep(30);
			javax.swing.SwingUtilities.invokeAndWait(() -> now[0] = panel.reachOffered());
		} while (now[0] != offered && System.currentTimeMillis() < until);
	}

	@Test
	void theTableComesFirstAndTheMapWaitsBehindShowReach() throws Exception {
		Map<String, String> kept = new java.util.HashMap<>();
		AccessPanel[] p = new AccessPanel[1];
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			p[0] = page(List.of(new AccessPanel.Row("notes-sync", "Read only", 2L, "you", false, null)), kept);
			p[0].bind();
		});
		settle(p[0], true);
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			AccessPanel panel = p[0];
			assertTrue(panel.reachOffered(), "with a named token, the row is offered");
			assertEquals("Show reach", panel.reach().getText());
			assertFalse(panel.reach().body().isVisible(), "the map starts closed");
			assertEquals(1, panel.reachMap().model().tokens().size(), "and still knows its tokens for when it opens");
			panel.reach().toggle();
			assertTrue(panel.reach().body().isVisible());
			assertEquals("open", kept.get("access.reach"), "the page remembers it was left open");
		});
		javax.swing.SwingUtilities.invokeAndWait(() -> assertTrue(page(List.of(), kept).reach().isOpen(),
			"the next page opens as it was left"));
	}

	@Test
	void withNoNamedTokensThereIsNoRow() throws Exception {
		AccessPanel[] p = new AccessPanel[1];
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			p[0] = page(List.of(), new java.util.HashMap<>());
			p[0].bind();
		});
		settle(p[0], false);
		javax.swing.SwingUtilities.invokeAndWait(() -> assertFalse(p[0].reachOffered()));
	}
}
