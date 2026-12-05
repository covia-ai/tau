package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
		Map<String, tau.Tokens.Scope> scopes = Map.of("writer", TokenPreset.COLLABORATE.scope("tau"), "notes-sync",
			TokenPreset.READ_ONLY.scope("tau"), "login", TokenPreset.UNRESTRICTED.scope("tau"));
		ReachMap.Model m = AccessPanel.reachModel(rows, scopes, id -> id);
		assertEquals(List.of("writer", "notes-sync"), m.tokens().stream().map(ReachMap.Token::name).toList());
		assertTrue(m.targets().stream().noneMatch(t -> t.kind() == ReachMap.Kind2.EVERYTHING),
			"a scope with no listed token behind it draws nothing");
		assertEquals(List.of("x/room", "w/"), m.targets().stream().map(ReachMap.Target::key).toList());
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
}
