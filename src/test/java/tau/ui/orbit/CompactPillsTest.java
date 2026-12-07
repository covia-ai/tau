package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.ReadsLook;
import tau.ui.character.Motion;
import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Model;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.shell.ShellLayout;

/**
 * The map's pills in a small window: the 150 point band at a 1200 window and
 * the 368 by 340 side panel at 1440, with several agents waiting on you and a
 * refused one marked by the keyboard. Every waiting agent keeps its pill,
 * the marked one shows its words, and no two labels ever overlap, at any
 * moment of the drift.
 */
@ReadsLook
class CompactPillsTest {

	/** The band's width in a 1200 point window: the main column less its margins. */
	static final int BAND_AT_1200 = 1200 - ShellLayout.RAIL - 40;

	private static Model crowd(int waiting) {
		List<Planet> planets = new ArrayList<>();
		String[] names = { "Scout", "Scribe", "Relay", "Courier", "Archivist", "Sentinel", "Herald", "Pilot" };
		for (int i = 0; i < names.length; i++) {
			State st = (i < waiting) ? State.WAITING : (i == names.length - 1 ? State.REFUSED : State.IDLE);
			planets.add(new Planet("agent:" + i, names[i], Kind.AGENT, st, "acts for you", "k" + i, null,
				st == State.REFUSED ? "secret/use" : null));
		}
		planets.add(Planet.of("client:notes-sync", Kind.CLIENT, "token notes-sync", "t", "notes-sync"));
		planets.add(Planet.of("room:launch-week", Kind.ROOM, "private room", "r", null));
		return new Model(planets, List.of());
	}

	private static RingMap map(RingMap.Placement placement, Model m, double t) {
		RingMap map = new RingMap();
		map.motion = () -> Motion.FULL;
		map.time = () -> t;
		map.setModel(m);
		map.setPlacement(placement);
		map.setSize(placement == RingMap.Placement.PANEL ? map.getPreferredSize().width : UIScale.scale(BAND_AT_1200),
			map.getPreferredSize().height);
		map.setMarked("agent:7");
		return map;
	}

	@Test
	void manyWaitingAndAMarkedRefusalNeverOverlapInTheBandOrThePanel() {
		for (RingMap.Placement placement : RingMap.Placement.values()) {
			for (int waiting = 1; waiting <= 4; waiting++) {
				Model m = crowd(waiting);
				for (double t = 0; t < 480; t += 20) {
					RingMap map = map(placement, m, t);
					OrbitLayout.Frame f = map.frame();
					String what = placement + ", " + waiting + " waiting, t=" + t;
					List<OrbitLayout.Label> labels = f.labels();
					for (int i = 0; i < labels.size(); i++) {
						for (int j = i + 1; j < labels.size(); j++) {
							Rectangle2D a = labels.get(i).box(), b = labels.get(j).box();
							assertFalse(a.intersects(b), what + ": " + labels.get(i).name() + " overlaps " + labels.get(j).name());
						}
					}
					Set<String> labelled = labels.stream().map(OrbitLayout.Label::id).collect(Collectors.toSet());
					for (Planet p : m.planets()) {
						if (p.state() == State.WAITING) assertTrue(labelled.contains(p.id()), what + ": " + p.name() + " keeps its pill");
					}
					assertTrue(labelled.contains("agent:7"), what + ": the marked planet shows its words");
					double u = UIScale.getUserScaleFactor();
					Rectangle2D inside = new Rectangle2D.Double(0, 0, map.getWidth() / u, map.getHeight() / u);
					for (OrbitLayout.Label l : labels) {
						assertTrue(inside.contains(l.box()), what + ": " + l.name() + " is inside the map");
					}
				}
			}
		}
	}
}
