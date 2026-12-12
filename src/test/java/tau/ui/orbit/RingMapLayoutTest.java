package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.ReadsLook;
import tau.ui.character.Motion;

/**
 * The orbit map as a component at 0, 1, 5, and 15 planets, as a side panel and
 * as a band: every planet inside the map and found under its own centre, the
 * map painting without error, its name summarising what it shows, and the
 * band naming a planet only on hover.
 */
@ReadsLook
class RingMapLayoutTest {

	private static final int[] COUNTS = { 0, 1, 5, 15 };

	private static RingMap map(int n, RingMap.Placement placement, int width) {
		RingMap m = new RingMap();
		m.motion = () -> Motion.OFF;
		m.setModel(OrbitLayoutTest.sample(n));
		m.setPlacement(placement);
		m.setSize(placement == RingMap.Placement.PANEL ? m.getPreferredSize().width : UIScale.scale(width),
			m.getPreferredSize().height);
		return m;
	}

	@Test
	void everyPlanetIsInsideTheMapAndFoundUnderItsCentre() {
		for (int n : COUNTS) {
			for (RingMap m : new RingMap[] { map(n, RingMap.Placement.PANEL, 0), map(n, RingMap.Placement.BAND, 820),
				map(n, RingMap.Placement.BAND, 1240) }) {
				OrbitLayout.Frame f = m.frame();
				double u = UIScale.getUserScaleFactor();
				assertEquals(n, f.placed().size());
				for (OrbitLayout.Placed p : f.placed()) {
					assertTrue(p.x() - p.r() >= 0 && p.x() + p.r() <= m.getWidth() / u && p.y() - p.r() >= 0
						&& p.y() + p.r() <= m.getHeight() / u, p.planet().id() + " is inside the " + m.placement());
					assertEquals(p.planet().id(), f.planetAt(p.x(), p.y()).id());
				}
				assertNull(f.planetAt(f.cx(), f.cy()), "Tau's centre is no planet");
			}
		}
	}

	@Test
	void theMapPaintsAtEveryCountAndSaysWhatItShows() {
		for (int n : COUNTS) {
			RingMap m = map(n, RingMap.Placement.PANEL, 0);
			BufferedImage img = new BufferedImage(m.getWidth(), m.getHeight(), BufferedImage.TYPE_INT_ARGB);
			java.awt.Graphics2D g = img.createGraphics();
			try {
				m.paint(g);
			} finally {
				g.dispose();
			}
			assertEquals(OrbitLayoutTest.sample(n).summary() + " The table lists the same.",
				m.getAccessibleContext().getAccessibleName());
		}
	}

	@Test
	void theBandNamesAPlanetOnlyOnHoverAndAlwaysShowsWhatWaits() {
		RingMap m = map(5, RingMap.Placement.BAND, 1000);
		// Only the waiting planet's pill shows before any hover: waiting is never shown by colour and ring alone.
		assertEquals(List.of("relay"), m.frame().labels().stream().map(OrbitLayout.Label::id).toList());
		OrbitLayout.Placed scout = m.frame().placed("scout");
		double u = UIScale.getUserScaleFactor();
		for (var l : m.getMouseMotionListeners()) {
			l.mouseMoved(new java.awt.event.MouseEvent(m, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0,
				(int) Math.round(scout.x() * u), (int) Math.round(scout.y() * u), 0, false));
		}
		assertEquals(List.of("relay", "scout"), m.frame().labels().stream().map(OrbitLayout.Label::id).sorted().toList());
	}
}
