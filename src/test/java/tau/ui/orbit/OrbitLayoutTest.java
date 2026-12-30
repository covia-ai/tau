package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;
import tau.ui.orbit.OrbitLayout.Frame;
import tau.ui.orbit.OrbitLayout.Label;
import tau.ui.orbit.OrbitLayout.Placed;
import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Labels;
import tau.ui.orbit.OrbitPainter.Model;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.Route;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * The orbit map's layout at 0, 1, 5, 15, and 40 planets, as it drifts: every
 * label inside the map, no two labels overlapping, and no label over a
 * planet's marks, the core, or the peers caption; the "+N" beyond an orbit's
 * capacity; compact maps naming only; and the band labelling only the
 * focused planet and whatever waits on you.
 */
@ReadsLook
class OrbitLayoutTest {

	/** The mock's sample: agents, tools with their tokens, and rooms, in the live mix of states. */
	static final Object[][] SAMPLE = { { "scout", Kind.AGENT }, { "relay", Kind.CLIENT }, { "scribe", Kind.AGENT },
		{ "release", Kind.ROOM }, { "ci-runner", Kind.CLIENT }, { "reviewer", Kind.AGENT }, { "planner", Kind.AGENT },
		{ "triage", Kind.AGENT }, { "notes", Kind.AGENT }, { "digest", Kind.AGENT }, { "editor", Kind.CLIENT },
		{ "notebook", Kind.CLIENT }, { "standup", Kind.ROOM }, { "ci-watch", Kind.ROOM }, { "design", Kind.ROOM } };
	static final Map<String, State> LIVE = Map.of("scout", State.ASKING, "scribe", State.WORKING, "relay", State.WAITING,
		"ci-runner", State.REFUSED, "digest", State.SUSPENDED, "planner", State.WORKING);

	static Model sample(int n) {
		List<Planet> planets = new ArrayList<>();
		List<Route> routes = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			Object[] d = SAMPLE[i % SAMPLE.length];
			String id = (String) d[0] + (i >= SAMPLE.length ? "-" + i : "");
			Kind k = (Kind) d[1];
			State st = LIVE.getOrDefault(id, State.IDLE);
			planets.add(new Planet(id, id, k, st, k == Kind.CLIENT ? "token " + id : "your identity", id,
				k == Kind.CLIENT ? id : null, st == State.REFUSED ? "social/room/post" : null));
			if (st == State.ASKING) routes.add(new Route(id, 0, false));
		}
		return new Model(planets, routes);
	}

	static OrbitLayout.Measure measure() {
		Graphics2D g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
		OrbitPainter.hints(g);
		return OrbitPainter.measurer(g);
	}

	/**
	 * Labels inside the map, never overlapping, and never over the core, the
	 * caption or a planet in an attention state; with {@code crowded} false,
	 * never over an idle planet either. (In a crowded map a waiting planet's
	 * label, which always shows, may lie over idle planets when nowhere is free.)
	 */
	private static void assertTidy(Frame f, Rectangle2D bounds, String what, boolean crowded) {
		List<Rectangle2D> marks = new ArrayList<>();
		marks.add(new Rectangle2D.Double(f.cx() - f.core() * 1.8, f.cy() - f.core() * 1.8, f.core() * 3.6, f.core() * 3.6));
		if (f.caption() != null) marks.add(f.caption());
		for (Placed q : f.placed()) {
			if (crowded && !q.planet().state().attention()) continue;
			double e = OrbitLayout.reach(q);
			marks.add(new Rectangle2D.Double(q.x() - e, q.y() - e, 2 * e, 2 * e));
		}
		for (int i = 0; i < f.labels().size(); i++) {
			Label a = f.labels().get(i);
			assertTrue(bounds.contains(a.box()), what + ": " + a.id() + "'s label is inside the map");
			for (int j = i + 1; j < f.labels().size(); j++) {
				assertFalse(a.box().intersects(f.labels().get(j).box()), what + ": " + a.id() + " and " + f.labels().get(j).id()
					+ " don't overlap");
			}
			for (Rectangle2D m : marks) assertFalse(a.box().intersects(m), what + ": " + a.id() + "'s label covers no mark");
		}
	}

	@Test
	void labelsNeverOverlapAtAnySizeOrTime() {
		Rectangle2D panel = new Rectangle2D.Double(0, 0, 380, 340);
		Rectangle2D big = new Rectangle2D.Double(0, 0, 900, 620);
		for (int n : new int[] { 0, 1, 5, 15, 40 }) {
			Model m = sample(n);
			for (double t : new double[] { 0, 37, 125, 333, 479 }) {
				assertTidy(OrbitLayout.layOut(m, Style.map(Palette.DARK, 175, true), panel, t, null, measure()), panel,
					n + " planets in the side panel at " + t + " s", n > 15);
				assertTidy(OrbitLayout.layOut(m, Style.map(Palette.DARK, 340, true), big, t, null, measure()), big,
					n + " planets on the big map at " + t + " s", n > 15);
			}
		}
	}

	@Test
	void fiveActiveThingsAllKeepTheirLabels() {
		Rectangle2D big = new Rectangle2D.Double(0, 0, 900, 620);
		Frame f = OrbitLayout.layOut(sample(15), Style.map(Palette.DARK, 340, false), big, 0, null, measure());
		for (String id : List.of("scout", "scribe", "relay", "ci-runner", "planner", "digest")) {
			assertTrue(f.labels().stream().anyMatch(l -> l.id().equals(id)), id + " is labelled");
		}
		Label relay = f.labels().stream().filter(l -> l.id().equals("relay")).findFirst().orElseThrow();
		assertEquals("waiting on you", relay.pill());
		assertTrue(relay.amber());
		Label refused = f.labels().stream().filter(l -> l.id().equals("ci-runner")).findFirst().orElseThrow();
		assertEquals("refused: social/room/post", refused.pill());
	}

	@Test
	void everyPlanetIsPlacedOnceAndAnOrbitHoldsTwentyFourThenCounts() {
		List<Planet> ps = new ArrayList<>();
		for (int i = 0; i < 30; i++) ps.add(Planet.of("a" + i, Kind.AGENT, "your identity", "a" + i, null));
		ps.add(Planet.of("room", Kind.ROOM, "private room", "room", null));
		Frame f = OrbitLayout.layOut(new Model(ps, List.of()), Style.map(Palette.DARK, 340, false),
			new Rectangle2D.Double(0, 0, 900, 620), 0, null, measure());
		assertEquals(25, f.placed().size());
		assertEquals(1, f.more().size());
		assertEquals(Kind.AGENT, f.more().get(0).kind());
		assertEquals(6, f.more().get(0).count());
	}

	@Test
	void beyondCapacityPlanetsAlternateInAndOut() {
		List<Planet> ps = new ArrayList<>();
		for (int i = 0; i < 10; i++) ps.add(Planet.of("a" + i, Kind.AGENT, null, "a" + i, null));
		double R = 120;
		int cap = OrbitLayout.capacity(OrbitLayout.AGENTS * R);
		assertTrue(10 > cap, "ten is beyond a small orbit's capacity of " + cap);
		Frame f = OrbitLayout.layOut(new Model(ps, List.of()), Style.map(Palette.DARK, R, false),
			new Rectangle2D.Double(0, 0, 300, 260), 0, null, measure());
		Placed a0 = f.placed("a0"), a1 = f.placed("a1");
		double r0 = Math.hypot(a0.x() - f.cx(), (a0.y() - f.cy()) / 0.6), r1 = Math.hypot(a1.x() - f.cx(), (a1.y() - f.cy()) / 0.6);
		assertEquals(14, r1 - r0, 0.01, "neighbours sit 7 points either side of the orbit");
	}

	@Test
	void planetsSitOnlyOnTheirOwnOrbitsAndNeverOnThePeersEdge() {
		Model m = sample(15);
		Frame f = OrbitLayout.layOut(m, Style.map(Palette.DARK, 340, false), new Rectangle2D.Double(0, 0, 900, 620), 0, null,
			measure());
		for (Placed q : f.placed()) {
			double r = Math.hypot(q.x() - f.cx(), (q.y() - f.cy()) / 0.6) / 340;
			assertEquals(OrbitLayout.fraction(q.planet().kind()), r, 0.001, q.planet().id() + " is on its own orbit");
			assertTrue(r < OrbitLayout.PEERS - 0.05, "nothing is on the peers edge");
		}
	}

	@Test
	void driftIsSlowAndSuspendedPlanetsStayStill() {
		Model m = sample(15);
		Rectangle2D b = new Rectangle2D.Double(0, 0, 900, 620);
		Frame a = OrbitLayout.layOut(m, Style.map(Palette.DARK, 340, true), b, 0, null, measure());
		Frame c = OrbitLayout.layOut(m, Style.map(Palette.DARK, 340, true), b, 120, null, measure());
		assertEquals(a.placed("digest").x(), c.placed("digest").x(), 1e-9);
		double turn = Math.abs(c.placed("scout").angle() - a.placed("scout").angle());
		assertEquals(2 * Math.PI / 4, turn, 1e-6, "an agent turns a quarter in two minutes");
		Frame still = OrbitLayout.layOut(m, Style.map(Palette.DARK, 340, false), b, 120, null, measure());
		assertEquals(a.placed("scout").x(), still.placed("scout").x(), 1e-9, "with motion off nothing drifts");
	}

	@Test
	void aCompactMapNamesOnlyAndShowsThePillForWaiting() {
		Frame f = OrbitLayout.layOut(sample(5), Style.map(Palette.DARK, 175, false), new Rectangle2D.Double(0, 0, 380, 340), 0,
			null, measure());
		for (Label l : f.labels()) {
			if (l.id().equals("relay")) assertEquals("waiting on you", l.pill());
			else assertNull(l.pill(), l.id() + " shows its name only");
		}
	}

	@Test
	void theBandLabelsTheFocusedPlanetAndAlwaysWhatWaitsOnYou() {
		Rectangle2D band = new Rectangle2D.Double(0, 0, 1100, 150);
		Style s = Style.band(Palette.DARK, 460, 150, false);
		// Waiting is never shown by colour and ring alone: its pill shows with nothing focused.
		List<Label> idle = OrbitLayout.layOut(sample(15), s, band, 0, null, measure()).labels();
		assertEquals(1, idle.size());
		assertEquals("relay", idle.get(0).id());
		assertEquals("waiting on you", idle.get(0).pill());
		for (Label l : idle) assertTrue(band.contains(l.box()), l.id() + "'s label is inside the band");
		Frame f = OrbitLayout.layOut(sample(15), s, band, 0, "scout", measure());
		assertEquals(List.of("scout", "relay"), f.labels().stream().map(Label::id).sorted(java.util.Comparator.reverseOrder()).toList());
		for (Placed q : f.placed()) assertTrue(band.contains(q.x(), q.y()), q.planet().id() + " is inside the band");
		assertNull(f.caption(), "the band has no caption");
	}

	@Test
	void aPlanetIsFoundUnderItsOwnCentre() {
		Frame f = OrbitLayout.layOut(sample(15), Style.map(Palette.DARK, 340, false), new Rectangle2D.Double(0, 0, 900, 620), 0,
			null, measure());
		for (Placed q : f.placed()) assertEquals(q.planet().id(), f.planetAt(q.x(), q.y()).id());
		assertNull(f.planetAt(f.cx(), f.cy()), "the core is not a planet");
		assertNotNull(f.caption());
	}
}
