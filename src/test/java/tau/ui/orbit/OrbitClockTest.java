package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;
import tau.ui.character.Motion;

/** The orbit's one timer runs only while the window is shown, in front, motion is full, and something moves. Headless. */
@ReadsLook
class OrbitClockTest {

	static final class Win implements OrbitClock.WindowState {
		boolean showing = true, minimised, active = true;

		@Override
		public boolean showing() {
			return showing;
		}

		@Override
		public boolean minimised() {
			return minimised;
		}

		@Override
		public boolean active() {
			return active;
		}
	}

	/** A drawing that counts as showing, without a real window. */
	@SuppressWarnings("serial")
	static final class Shown extends JComponent {
		boolean shown = true;
		int repaints;

		@Override
		public void repaint() {
			repaints++;
		}

		@Override
		public boolean isShowing() {
			return shown;
		}
	}

	static void onEdt(Runnable r) throws Exception {
		SwingUtilities.invokeAndWait(r);
	}

	@Test
	void thirtyWhileLightTravelsFifteenWhileItOnlyDriftsAndNoneWhenStill() throws Exception {
		onEdt(() -> {
			Win w = new Win();
			OrbitClock c = new OrbitClock(w);
			c.motion = () -> Motion.FULL;
			AtomicInteger fps = new AtomicInteger(0);
			c.add(new Shown(), fps::get);
			assertEquals(0, c.wanted());
			assertFalse(c.running(), "nothing moves, so no timer");
			fps.set(15);
			c.poke();
			assertEquals(15, c.wanted());
			assertTrue(c.running());
			fps.set(30);
			c.poke();
			assertEquals(30, c.wanted());
			fps.set(0);
			c.poke();
			assertFalse(c.running());
		});
	}

	@Test
	void hiddenMinimisedOrMotionOffHoldsItStill() throws Exception {
		onEdt(() -> {
			Win w = new Win();
			OrbitClock c = new OrbitClock(w);
			c.motion = () -> Motion.FULL;
			c.add(new Shown(), () -> 30);
			assertTrue(c.running());
			w.showing = false;
			c.poke();
			assertFalse(c.running(), "hidden to the tray");
			w.showing = true;
			w.minimised = true;
			c.poke();
			assertFalse(c.running(), "minimised");
			w.minimised = false;
			c.poke();
			assertTrue(c.running());
			for (Motion m : Motion.values()) {
				if (m == Motion.FULL) continue;
				c.motion = () -> m;
				c.poke();
				assertFalse(c.running(), "motion " + m);
			}
		});
	}

	@Test
	void aMinuteAfterTheWindowLeftTheFrontItStops() throws Exception {
		onEdt(() -> {
			Win w = new Win();
			long[] now = { 1_000_000 };
			OrbitClock c = new OrbitClock(w);
			c.now = () -> now[0];
			c.motion = () -> Motion.FULL;
			c.add(new Shown(), () -> 15);
			assertTrue(c.running());
			w.active = false;
			now[0] += OrbitClock.AWAY_MS - 1;
			c.poke();
			assertTrue(c.running(), "still within the minute");
			now[0] += 1;
			c.poke();
			assertFalse(c.running(), "a minute away");
			w.active = true;
			c.poke();
			assertTrue(c.running(), "back in front");
		});
	}

	@Test
	void aDrawingOffScreenAsksForNothing() throws Exception {
		onEdt(() -> {
			OrbitClock c = new OrbitClock(new Win());
			c.motion = () -> Motion.FULL;
			Shown s = new Shown();
			c.add(s, () -> 30);
			assertTrue(c.running());
			s.shown = false;
			c.poke();
			assertFalse(c.running(), "on a screen not in view");
			s.shown = true;
			c.poke();
			c.remove(s);
			assertFalse(c.running());
		});
	}

	@Test
	void aDrawingComingIntoViewStartsTheClockWithNoOtherNudge() throws Exception {
		onEdt(() -> {
			OrbitClock c = new OrbitClock(new Win());
			c.motion = () -> Motion.FULL;
			Shown s = new Shown();
			s.shown = false;
			c.add(s, () -> 15);
			assertFalse(c.running(), "on a screen not in view");
			s.shown = true;
			s.dispatchEvent(new java.awt.event.HierarchyEvent(s, java.awt.event.HierarchyEvent.HIERARCHY_CHANGED, s, null,
				java.awt.event.HierarchyEvent.SHOWING_CHANGED));
			assertTrue(c.running(), "the screen switch alone starts it");
		});
	}

	@Test
	void aDrawingThatComesToRestGetsOneLastFrame() throws Exception {
		onEdt(() -> {
			OrbitClock c = new OrbitClock(new Win());
			c.motion = () -> Motion.FULL;
			AtomicInteger fps = new AtomicInteger(30);
			Shown s = new Shown();
			c.add(s, fps::get);
			c.tick();
			assertEquals(1, s.repaints);
			fps.set(0);
			c.tick();
			assertEquals(2, s.repaints, "one frame more, at rest");
			assertFalse(c.running());
			c.tick();
			assertEquals(2, s.repaints, "and then none");
		});
	}

	@Test
	void aFadeEndsFullyDrawn() throws Exception {
		onEdt(() -> {
			long[] now = { 5_000 };
			RingMap map = new RingMap();
			map.millis = () -> now[0];
			map.motion = () -> Motion.FULL;
			map.setModel(one(OrbitPainter.State.SUSPENDED));
			map.setModel(new OrbitPainter.Model(java.util.List.of(one(OrbitPainter.State.SUSPENDED).planets().get(0),
				new OrbitPainter.Planet("relay", "relay", OrbitPainter.Kind.AGENT, OrbitPainter.State.SUSPENDED, "your identity",
					"relay", null, null)), java.util.List.of()));
			now[0] += RingMap.FADE_MS / 2;
			assertEquals(0.5f, map.alpha("relay"), 0.01f);
			now[0] += RingMap.FADE_MS;
			assertEquals(1f, map.alpha("relay"), 0f, "the frame after the fade draws it whole");
		});
	}

	static OrbitPainter.Model one(OrbitPainter.State st) {
		return new OrbitPainter.Model(java.util.List.of(new OrbitPainter.Planet("scout", "scout", OrbitPainter.Kind.AGENT, st,
			"your identity", "scout", null, null)), java.util.List.of());
	}

	@Test
	void theMapAsksThirtyWhileBusyFifteenWhileDriftingAndNoneWhenStill() throws Exception {
		onEdt(() -> {
			RingMap map = new RingMap();
			map.motion = () -> Motion.FULL;
			assertEquals(0, map.framesPerSecond(), "nothing to draw");
			map.setModel(one(OrbitPainter.State.IDLE));
			assertEquals(15, map.framesPerSecond(), "an idle planet only drifts");
			map.setModel(one(OrbitPainter.State.WORKING));
			assertEquals(30, map.framesPerSecond());
			map.setModel(one(OrbitPainter.State.SUSPENDED));
			assertEquals(0, map.framesPerSecond(), "a suspended planet holds still");
			map.motion = () -> Motion.REDUCED;
			map.setModel(one(OrbitPainter.State.WAITING));
			assertEquals(0, map.framesPerSecond(), "reduced motion holds the map still");
		});
	}

	@Test
	void aPlanetThatJoinsFadesInForAFifthOfASecondUnderFullMotionOnly() throws Exception {
		onEdt(() -> {
			long[] now = { 5_000 };
			RingMap map = new RingMap();
			map.millis = () -> now[0];
			map.motion = () -> Motion.FULL;
			map.setModel(one(OrbitPainter.State.SUSPENDED));
			assertFalse(map.fading(), "the first planets are drawn at once");
			map.setModel(new OrbitPainter.Model(java.util.List.of(one(OrbitPainter.State.SUSPENDED).planets().get(0),
				new OrbitPainter.Planet("relay", "relay", OrbitPainter.Kind.AGENT, OrbitPainter.State.SUSPENDED, "your identity",
					"relay", null, null)), java.util.List.of()));
			assertTrue(map.fading());
			assertEquals(30, map.framesPerSecond());
			now[0] += RingMap.FADE_MS;
			assertFalse(map.fading());
			assertEquals(0, map.framesPerSecond());
		});
	}

	@Test
	void theStripAsksForFramesOnlyWhileSomethingMoves() throws Exception {
		onEdt(() -> {
			OrbitStrip strip = new OrbitStrip();
			strip.motion = () -> Motion.FULL;
			assertEquals(0, strip.framesPerSecond());
			strip.setNodes(java.util.List.of(OrbitStripTest.node("scout", null)));
			assertEquals(0, strip.framesPerSecond(), "an idle strip holds still");
			strip.setStates(n -> OrbitPainter.State.WORKING);
			assertEquals(30, strip.framesPerSecond());
			strip.motion = () -> Motion.OFF;
			assertEquals(0, strip.framesPerSecond());
		});
	}
}
