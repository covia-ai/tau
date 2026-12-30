package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;

import org.junit.jupiter.api.Test;

import convex.auth.ucan.Capability;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import tau.TokenPreset;
import tau.Tokens;
import tau.ui.components.Times;
import tau.ui.ReadsLook;
import tau.ui.orbit.ReachMap.Line;
import tau.ui.orbit.ReachMap.Token;

/**
 * The Vault → Access reach map: each token's lines come from its own tools
 * and permissions and nothing else, read-only access is never solid, an
 * expired token is greyed and says so. Headless.
 */
@ReadsLook
class ReachMapTest {

	private static final long NOW = 1_790_000_000_000L;

	private static List<String> labels(List<Line> lines) {
		return lines.stream().map(l -> l.target().label() + (l.change() ? " (solid)" : " (dashed)")).toList();
	}

	@Test
	void eachPresetReachesWhatItsToolsAndPermissionsGive() {
		assertEquals(List.of("Your workspace (dashed)"), labels(ReachMap.reach(TokenPreset.READ_ONLY.scope("tau"), id -> id)));
		assertEquals(List.of("Room aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa (solid)"),
			labels(ReachMap.reach(TokenPreset.COLLABORATE.scope("a".repeat(32)), id -> id)));
		assertEquals(List.of("Ask Tau (solid)", "Your jobs (dashed)", "Your workspace (dashed)"),
			labels(ReachMap.reach(TokenPreset.ASK_ASSISTANT.scope("tau"), id -> "Tau")));
		assertEquals(List.of("Everything you can do (solid)"), labels(ReachMap.reach(TokenPreset.UNRESTRICTED.scope("tau"), id -> id)),
			"an unrestricted token is one target, not a list of everything");
	}

	@Test
	void aPermissionWithoutAToolToUseItReachesNothing() {
		Tokens.Scope roomsButNoTools = new Tokens.Scope(Vectors.of(Strings.create("v/ops/covia/read")),
			Vectors.of(Capability.create(Strings.create("x/social/room"), Strings.create("social/room/post")),
				Capability.create(Strings.create("w/notes/"), Capability.CRUD_READ)));
		assertEquals(List.of("Your workspace · notes/ (dashed)"), labels(ReachMap.reach(roomsButNoTools, id -> id)),
			"no room tool, so no room; the path prefix shows");
		assertTrue(ReachMap.reach(null, id -> id).isEmpty(), "a token accepted elsewhere draws no lines");
	}

	@Test
	void readOnlyAccessIsNeverSolid() {
		for (TokenPreset p : TokenPreset.values()) {
			for (Line l : ReachMap.reach(p.scope(p == TokenPreset.COLLABORATE ? "b".repeat(32) : "tau"), id -> id)) {
				if (l.target().kind() == ReachMap.Kind2.WORKSPACE && p != TokenPreset.UNRESTRICTED) {
					assertFalse(l.change(), p + " only reads the workspace");
				}
			}
		}
		Tokens.Scope writes = new Tokens.Scope(Vectors.of(Strings.create("v/ops/covia/read")),
			Vectors.of(Capability.create(Strings.create("w/"), Strings.create("crud/write"))));
		assertFalse(ReachMap.reach(writes, id -> id).get(0).change(), "a write permission without the write tool still only reads");
	}

	@Test
	void anExpiredTokenIsGreyedAndSaysSo() {
		Token expired = new Token("old", NOW - 1, ReachMap.reach(TokenPreset.COLLABORATE.scope("a".repeat(32)), id -> id));
		assertEquals("expired", expired.expiry(NOW));
		assertEquals("expires in 28 days", new Token("t", NOW + 28 * Times.DAY + 1000, List.of()).expiry(NOW));
		assertEquals("until revoked", new Token("t", null, List.of()).expiry(NOW));
		assertTrue(ReachMap.spoken(expired, NOW).startsWith("old, expired: can post Room aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"));

		// Its lines are drawn faint: well under a live token's.
		int faint = strongest(new Token("old", NOW - 1, expired.lines())), live = strongest(new Token("old", null, expired.lines()));
		assertTrue(faint > 0, "the lines are drawn");
		assertTrue(faint < live * 0.8, "and faint: " + faint + " against " + live);
	}

	private static int strongest(Token t) {
		BufferedImage img = new BufferedImage(600, 260, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		ReachMap.paint(g, ReachMap.Model.of(List.of(t)), OrbitPainter.Palette.DARK, 600, 260, NOW, null, null, false);
		g.dispose();
		int strongest = 0;
		for (int x = (int) ReachMap.LINE_FROM + 20; x < 300; x++) {
			for (int y = 0; y < 220; y++) strongest = Math.max(strongest, img.getRGB(x, y) >>> 24);
		}
		return strongest;
	}

	@Test
	void theFirstSolidLineCarriesItsVerb() {
		Token t = new Token("writer", null, ReachMap.reach(TokenPreset.COLLABORATE.scope("a".repeat(32)), id -> id));
		assertEquals("can post", t.lines().get(0).target().verb());
	}

	@Test
	void thePanelIsSizedToItsTokensAndTheirLinesNeverShareAStart() {
		Token a = new Token("writer", null, ReachMap.reach(TokenPreset.COLLABORATE.scope("a".repeat(32)), id -> id));
		Token b = new Token("notes-sync", null, ReachMap.reach(TokenPreset.READ_ONLY.scope("tau"), id -> id));
		int edge = ReachMap.TOP + ReachMap.HEAD;
		assertEquals(edge + ReachMap.ROW + edge + ReachMap.LEGEND, ReachMap.height(ReachMap.Model.of(List.of(a, b))),
			"the top, the tokens a row apart, the same below, and the legend");
		assertEquals(edge + edge + ReachMap.LEGEND, ReachMap.height(ReachMap.Model.of(List.of(b))), "one token, one target");
		assertEquals(edge + edge + ReachMap.LEGEND, ReachMap.height(ReachMap.Model.of(List.of(a))), "one room");
		ReachMap.Frame f = ReachMap.layOut(ReachMap.Model.of(List.of(a, b)), 800, ReachMap.height(ReachMap.Model.of(List.of(a, b))));
		assertEquals(edge, f.tokens().get(0).y(), 1e-9, "the first token's name sits 24 below the top, with no half row above it");
		assertEquals(edge + ReachMap.ROW, f.tokens().get(1).y(), 1e-9);
		for (int n = 1; n <= 4; n++) {
			for (int i = 1; i < n; i++) {
				assertEquals(12, ReachMap.start(100, i, n) - ReachMap.start(100, i - 1, n), 1e-9, "each line starts 12 points from the last");
			}
			assertEquals(100, (ReachMap.start(100, 0, n) + ReachMap.start(100, n - 1, n)) / 2, 1e-9, "fanned about the token");
		}
	}

	@Test
	void tokenColoursAreNeverAmberOrOrange() {
		for (String name : List.of("writer", "notes-sync", "ci", "deploy", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j")) {
			java.awt.Color c = tau.ui.peers.Colours.of("token:" + name);
			float hue = java.awt.Color.RGBtoHSB(c.getRed(), c.getGreen(), c.getBlue(), null)[0] * 360;
			assertFalse(hue >= 20 && hue <= 55, name + " draws at hue " + hue + ", too close to waiting amber");
		}
	}

	@Test
	void aTokenAcceptedBeyondMcpHasOneSolidLine() {
		List<Line> beyond = ReachMap.beyond();
		assertEquals(1, beyond.size());
		assertTrue(beyond.get(0).change(), "it can change what its permissions reach");
	}
}
