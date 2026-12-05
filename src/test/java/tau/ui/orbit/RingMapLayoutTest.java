package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.ReadsLook;
import tau.ui.components.OrbitMarks;

/**
 * The ring map's layout for 0, 1, 5 and 15 agents on each ring: every node
 * inside the map, no two nodes overlapping, each node found under its own
 * centre, and the map painting without error.
 */
@ReadsLook
class RingMapLayoutTest {

	private static List<Orbit.Node> nodes(String prefix, int n, String token) {
		List<Orbit.Node> all = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			String id = prefix + i;
			all.add(new Orbit.Node(id, id, token == null ? "your agent" : "connected tool", token == null ? null : id,
				"did:key:zMe/g/" + id));
		}
		return all;
	}

	private static RingMap map(int yours, int connected) {
		RingMap m = new RingMap();
		m.setNodes(nodes("a", yours, null), nodes("t", connected, "token"));
		int s = UIScale.scale(RingMap.SIZE);
		m.setSize(s, s);
		return m;
	}

	private static final int[] COUNTS = { 0, 1, 5, 15 };

	@Test
	void nodesStayInsideTheMapAndApartFromEachOther() {
		for (int n : COUNTS) nodesStayInsideAndApart(n);
	}

	private void nodesStayInsideAndApart(int n) {
		RingMap m = map(n, n);
		List<Point2D.Float> at = new ArrayList<>();
		for (int i = 0; i < n; i++) at.add(m.at(i, n, RingMap.INNER, 0));
		for (int i = 0; i < n; i++) at.add(m.at(i, n, RingMap.OUTER, Math.PI / n));
		float half = UIScale.scale(OrbitMarks.NODE) / 2f;
		for (Point2D.Float p : at) {
			assertTrue(p.x - half >= 0 && p.y - half >= 0 && p.x + half <= m.getWidth() && p.y + half <= m.getHeight(),
				"a node runs off the map at " + p);
		}
		float apart = UIScale.scale(OrbitMarks.NODE);
		for (int i = 0; i < at.size(); i++) {
			for (int j = i + 1; j < at.size(); j++) {
				assertTrue(at.get(i).distance(at.get(j)) >= apart, "nodes " + i + " and " + j + " overlap with " + n + " per ring");
			}
		}
	}

	@Test
	void eachNodeIsFoundUnderItsOwnCentre() {
		for (int n : COUNTS) if (n > 0) foundUnderCentre(n);
	}

	private void foundUnderCentre(int n) {
		RingMap m = map(n, n);
		for (int i = 0; i < n; i++) {
			Point2D.Float p = m.at(i, n, RingMap.INNER, 0);
			assertEquals("a" + i, m.nodeAt(Math.round(p.x), Math.round(p.y)).id());
			Point2D.Float q = m.at(i, n, RingMap.OUTER, Math.PI / n);
			assertEquals("t" + i, m.nodeAt(Math.round(q.x), Math.round(q.y)).id());
		}
		assertNull(m.nodeAt(m.getWidth() / 2, m.getHeight() / 2), "Tau's centre is no agent's node");
	}

	@Test
	void theMapPaintsAtEveryCount() {
		for (int n : COUNTS) paints(n);
	}

	private void paints(int n) {
		RingMap m = map(n, n);
		BufferedImage img = new BufferedImage(m.getWidth(), m.getHeight(), BufferedImage.TYPE_INT_ARGB);
		java.awt.Graphics2D g = img.createGraphics();
		try {
			m.paint(g);
		} finally {
			g.dispose();
		}
		assertEquals("Map of your agents: Tau at the centre, " + (n == 0 ? "no" : n) + " agent" + (n == 1 ? "" : "s")
			+ " of yours and " + (n == 0 ? "no" : n) + " connected tool" + (n == 1 ? "" : "s"),
			m.getAccessibleContext().getAccessibleName());
	}
}
