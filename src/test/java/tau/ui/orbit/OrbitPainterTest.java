package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tau.ui.components.Theme;
import tau.ui.orbit.OrbitLayout.Frame;
import tau.ui.orbit.OrbitLayout.Placed;
import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Model;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.Route;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.OrbitPainter.Style;
import tau.ui.ReadsLook;
import tau.ui.peers.Colours;

/**
 * The orbit painter: an empty model draws only the centre; each state draws a
 * mark of its own beyond colour; with motion off a frame is the same at every
 * time; the frame rate follows what moves; the field is drawn once; and every
 * identity colour shows at 3:1 on both fields.
 */
@ReadsLook
class OrbitPainterTest {

	private static final Rectangle2D B = new Rectangle2D.Double(0, 0, 420, 300);

	private static BufferedImage frame(Model m, Style s, double t) {
		BufferedImage img = new BufferedImage(420, 300, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		OrbitPainter.paint(g, B, m, s, t, null);
		g.dispose();
		return img;
	}

	private static int[] pixels(BufferedImage img) {
		return img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
	}

	private static Model one(Kind k, State st) {
		return new Model(List.of(new Planet("p", "p", k, st, null, "p", null, st == State.REFUSED ? "social/room/post" : null)),
			st == State.ASKING ? List.of(new Route("p", 0, false)) : List.of());
	}

	private static Placed only(Model m, Style s) {
		Frame f = OrbitLayout.layOut(m, s, B, 0, null, OrbitLayoutTest.measure());
		return f.placed().get(0);
	}

	private static double diff(Color a, Color b) {
		return Math.abs(a.getRed() - b.getRed()) + Math.abs(a.getGreen() - b.getGreen()) + Math.abs(a.getBlue() - b.getBlue());
	}

	@Test
	void anEmptyModelDrawsOnlyTheCentre() {
		Style s = Style.map(Palette.DARK, 180, false);
		BufferedImage img = frame(Model.EMPTY, s, 0);
		Frame f = OrbitLayout.layOut(Model.EMPTY, s, B, 0, null, OrbitLayoutTest.measure());
		assertTrue(f.placed().isEmpty() && f.labels().isEmpty() && f.more().isEmpty());
		Color centre = new Color(img.getRGB(210 + 8, 150 + 8));
		assertTrue(diff(centre, Palette.DARK.core()) < 120, "the core is drawn at the centre: " + centre);
	}

	@Test
	void eachStateHasAMarkBeyondColour() {
		Style s = Style.map(Palette.DARK, 180, false);
		for (State st : State.values()) {
			Planet p = one(Kind.AGENT, st).planets().get(0);
			if (st == State.IDLE) assertEquals(null, p.stateWords());
			else assertTrue(p.stateWords() != null && !p.stateWords().isBlank(), st + " has words");
		}
		assertEquals("refused: social/room/post", one(Kind.AGENT, State.REFUSED).planets().get(0).stateWords());

		// A suspended planet is an outline: its centre shows the field, where an idle one is filled.
		Placed idle = only(one(Kind.AGENT, State.IDLE), s);
		Color filled = new Color(frame(one(Kind.AGENT, State.IDLE), s, 0).getRGB((int) idle.x(), (int) idle.y()));
		Color hollow = new Color(frame(one(Kind.AGENT, State.SUSPENDED), s, 0).getRGB((int) idle.x(), (int) idle.y()));
		assertTrue(diff(filled, Colours.of("p")) < 90, "idle is filled with its colour");
		assertTrue(diff(hollow, Colours.of("p")) > 200, "suspended is hollow");

		// A refusal adds an outline and a slash beyond the planet: pixels change outside the planet's own disc.
		BufferedImage plain = frame(one(Kind.AGENT, State.IDLE), s, 0), refused = frame(one(Kind.AGENT, State.REFUSED), s, 0);
		int outside = changedRing(plain, refused, idle, idle.r() + 2, idle.r() + 6);
		assertTrue(outside > 10, "the refusal's outline shows outside the planet: " + outside);

		// Waiting adds the amber ring.
		BufferedImage waiting = frame(one(Kind.AGENT, State.WAITING), s, 0);
		double rr = idle.r() + 6 * idle.scale();
		Color ring = new Color(waiting.getRGB((int) Math.round(idle.x() + rr), (int) Math.round(idle.y())));
		assertTrue(diff(ring, Palette.DARK.amber()) < 120, "the amber ring is drawn: " + ring);

		// Tau asking draws light on a curve between the centre and the planet.
		BufferedImage asking = frame(one(Kind.AGENT, State.ASKING), s, 0), still = frame(one(Kind.AGENT, State.WORKING), s, 0);
		assertFalse(java.util.Arrays.equals(pixels(asking), pixels(still)), "asking draws its route");
	}

	private static int changedRing(BufferedImage a, BufferedImage b, Placed q, double from, double to) {
		int n = 0;
		for (int y = (int) (q.y() - to - 1); y <= q.y() + to + 1; y++) {
			for (int x = (int) (q.x() - to - 1); x <= q.x() + to + 1; x++) {
				double d = Math.hypot(x - q.x(), y - q.y());
				if (d < from || d > to) continue;
				if (a.getRGB(x, y) != b.getRGB(x, y)) n++;
			}
		}
		return n;
	}

	@Test
	void withMotionOffAFrameIsTheSameAtAnyTime() {
		Model m = OrbitLayoutTest.sample(15);
		Style s = Style.map(Palette.DARK, 180, false);
		assertArrayEquals(pixels(frame(m, s, 0)), pixels(frame(m, s, 1234.5)));
		Style moving = s.withMotion(true);
		assertFalse(java.util.Arrays.equals(pixels(frame(m, moving, 0)), pixels(frame(m, moving, 60))), "with motion on it moves");
	}

	@Test
	void theFrameRateFollowsWhatMoves() {
		Style map = Style.map(Palette.DARK, 180, true);
		assertEquals(0, OrbitPainter.framesPerSecond(Model.EMPTY, map));
		assertEquals(15, OrbitPainter.framesPerSecond(one(Kind.AGENT, State.IDLE), map), "drift alone");
		assertEquals(30, OrbitPainter.framesPerSecond(one(Kind.AGENT, State.WORKING), map), "a working glow");
		assertEquals(30, OrbitPainter.framesPerSecond(one(Kind.AGENT, State.ASKING), map), "light on a route");
		assertEquals(0, OrbitPainter.framesPerSecond(one(Kind.AGENT, State.SUSPENDED), map), "a suspended planet never moves");
		assertEquals(0, OrbitPainter.framesPerSecond(one(Kind.AGENT, State.WORKING), map.withMotion(false)), "motion off");
	}

	@Test
	@org.junit.jupiter.api.parallel.ResourceLock(OrbitStillsTest.FIELDS)
	void theFieldIsDrawnOncePerSize() {
		Model m = OrbitLayoutTest.sample(5);
		Style s = Style.map(Palette.LIGHT, 177, true);
		frame(m, s, 0);
		int drawn = OrbitPainter.fieldsDrawn();
		for (int i = 1; i < 20; i++) frame(m, s, i);
		assertEquals(drawn, OrbitPainter.fieldsDrawn(), "later frames reuse the field");
	}

	@Test
	void theLightFieldHasNoStars() {
		BufferedImage img = frame(Model.EMPTY, Style.map(Palette.LIGHT, 180, false), 0);
		Set<Integer> corner = new LinkedHashSet<>();
		for (int y = 8; y < 60; y++) for (int x = 8; x < 60; x++) corner.add(img.getRGB(x, y));
		assertTrue(corner.size() < 40, "a smooth wash, no specks: " + corner.size());
	}

	@Test
	void everyIdentityColourShowsAtThreeToOneOnBothFields() {
		Set<Color> hues = new LinkedHashSet<>();
		for (int i = 0; i < 2000; i++) hues.add(Colours.of("key-" + i));
		assertTrue(hues.size() >= 8, "the palette is sampled: " + hues.size());
		for (Palette p : List.of(Palette.DARK, Palette.LIGHT)) {
			for (Color c : hues) {
				Color edge = OrbitPainter.edgeFor(c, p.field());
				Color shown = (edge != null) ? edge : c;
				assertTrue(Theme.contrast(shown, p.field()) >= Theme.NON_TEXT_CONTRAST - 0.01,
					c + " shows on " + p.field() + " at " + Theme.contrast(shown, p.field()));
			}
			assertTrue(Theme.contrast(p.amberInk(), p.amber()) >= 7, "the waiting pill's words read on amber");
			assertTrue(Theme.contrast(p.ink(), OrbitPainter.alpha(p.labelPlate(), 1f)) >= Theme.AA_CONTRAST, "labels read");
			assertTrue(Theme.contrast(p.muted(), p.field()) >= Theme.AA_CONTRAST, "the peers caption reads");
			assertTrue(Theme.contrast(p.comet(), p.field()) >= Theme.NON_TEXT_CONTRAST - 0.01, "light on a route shows");
		}
	}

	@Test
	void theSummarySaysWhatTheMapShows() {
		assertEquals("Orbit map: Tau at the centre, 7 of your agents, 4 connected tools, 3 rooms. scout, Tau asked for help; "
			+ "relay, waiting on you; scribe, working; ci-runner, refused: social/room/post; planner, working; digest, suspended. "
			+ "Peers are coming.", OrbitLayoutTest.sample(14).summary());
		assertEquals("Orbit map: Tau at the centre, none of your agents, no connected tools, no rooms. Peers are coming.",
			Model.EMPTY.summary());
	}

	@Test
	void aStillIsPaintedAtTheScaleAsked() {
		BufferedImage img = OrbitPainter.renderStill(600, 400, 2, Palette.DARK, OrbitLayoutTest.sample(5));
		assertEquals(1200, img.getWidth());
		assertEquals(800, img.getHeight());
	}

	/** Grey pixels in the ring between {@code from} and {@code to} points round the planet that stand apart from the field. */
	private static int marked(Palette p, State st) {
		Model m = new Model(List.of(new Planet("scribe", "scribe", Kind.AGENT, st, "your identity", "scribe", null, null)), List.of());
		BufferedImage img = new BufferedImage(820, 150, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		Frame f;
		try {
			f = OrbitPainter.paint(g, new Rectangle2D.Double(0, 0, 820, 150), m, OrbitPainter.Style.band(p, 0.42 * 820, 150, false), 0,
				null);
		} finally {
			g.dispose();
		}
		Placed q = f.placed("scribe");
		double field = grey(p.field().getRGB());
		int n = 0;
		for (int y = 0; y < img.getHeight(); y++) {
			for (int x = 0; x < img.getWidth(); x++) {
				double d = Math.hypot(x + 0.5 - q.x(), y + 0.5 - q.y());
				if (d < q.r() + 2.5 || d > q.r() + 4.5) continue;
				if (Math.abs(grey(img.getRGB(x, y)) - field) > 60) n++;
			}
		}
		return n;
	}

	private static double grey(int rgb) {
		return 0.299 * ((rgb >> 16) & 0xFF) + 0.587 * ((rgb >> 8) & 0xFF) + 0.114 * (rgb & 0xFF);
	}

	@Test
	void workingShowsByAShapeIdleDoesNotHaveEvenInGrey() {
		for (Palette p : List.of(Palette.LIGHT, Palette.DARK)) {
			assertEquals(0, marked(p, State.IDLE), "an idle planet has nothing round it");
			assertTrue(marked(p, State.WORKING) > 20, "a working planet has an arc round it that reads without colour");
		}
	}
}
