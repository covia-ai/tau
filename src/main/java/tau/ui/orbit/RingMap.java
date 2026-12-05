package tau.ui.orbit;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.JComponent;
import javax.swing.Timer;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.OrbitMarks;
import tau.ui.components.Theme;

/**
 * The Agents ring map: Tau at the centre, your agents on the inner ring with
 * solid lines, and connected tools on the outer ring with dashed ones, each
 * in its identity colour. A click on a node selects that agent's row in the
 * table beside it; the table carries everything the map shows, so the map is
 * a picture of it and takes no focus. A node that joins fades in over 200 ms
 * under full motion only. The character never appears here.
 */
@SuppressWarnings("serial")
public final class RingMap extends JComponent {

	/** The map's width and height, in points. */
	public static final int SIZE = 240;
	static final float INNER = 50, OUTER = 92;
	private static final int FADE_MS = 200;

	private List<Orbit.Node> inner = List.of(), outer = List.of();
	private Consumer<Orbit.Node> select = n -> {
	};
	private Function<Orbit.Node, Color> colours = n -> Theme.muted();
	private final Map<String, Long> joined = new HashMap<>();
	private final Timer fade = new Timer(16, e -> {
		repaint();
		if (!fading()) ((Timer) e.getSource()).stop();
	});
	/** The motion setting, read as nodes join. */
	java.util.function.Supplier<tau.ui.character.Motion> motion = tau.ui.character.Motion::get;

	public RingMap() {
		setOpaque(false);
		setFocusable(false);
		setToolTipText("");
		addMouseListener(new java.awt.event.MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				Orbit.Node n = nodeAt(e.getX(), e.getY());
				if (n != null) select.accept(n);
			}
		});
		addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			@Override
			public void mouseMoved(MouseEvent e) {
				setCursor(java.awt.Cursor.getPredefinedCursor(nodeAt(e.getX(), e.getY()) != null
					? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
			}
		});
		updateName();
	}

	/** What a click on a node does: the screen selects its row. */
	public void onSelect(Consumer<Orbit.Node> select) {
		this.select = (select != null) ? select : n -> {
		};
	}

	public void setColours(Function<Orbit.Node, Color> colours) {
		this.colours = (colours != null) ? colours : n -> Theme.muted();
		repaint();
	}

	/** Your agents for the inner ring, connected tools for the outer one. */
	public void setNodes(List<Orbit.Node> yours, List<Orbit.Node> connected) {
		List<Orbit.Node> in = (yours == null) ? List.of() : List.copyOf(yours);
		List<Orbit.Node> out = (connected == null) ? List.of() : List.copyOf(connected);
		if (in.equals(inner) && out.equals(outer)) return;
		boolean animate = motion.get().loops() && !(inner.isEmpty() && outer.isEmpty());
		long now = System.currentTimeMillis();
		java.util.Set<String> keys = new java.util.HashSet<>();
		for (Orbit.Node n : concat(in, out)) {
			keys.add(n.colourKey());
			if (!joined.containsKey(n.colourKey())) joined.put(n.colourKey(), animate ? now : 0L);
		}
		joined.keySet().retainAll(keys);
		inner = in;
		outer = out;
		updateName();
		if (fading()) fade.start();
		repaint();
	}

	public List<Orbit.Node> inner() {
		return inner;
	}

	public List<Orbit.Node> outer() {
		return outer;
	}

	private static List<Orbit.Node> concat(List<Orbit.Node> a, List<Orbit.Node> b) {
		List<Orbit.Node> all = new ArrayList<>(a);
		all.addAll(b);
		return all;
	}

	private void updateName() {
		getAccessibleContext().setAccessibleName("Map of your agents: Tau at the centre, " + count(inner.size(), "agent of yours", "agents of yours")
			+ " and " + count(outer.size(), "connected tool", "connected tools"));
	}

	private static String count(int n, String one, String many) {
		return (n == 0 ? "no" : String.valueOf(n)) + " " + (n == 1 ? one : many);
	}

	boolean fading() {
		long now = System.currentTimeMillis();
		for (long t : joined.values()) if (t > 0 && now - t < FADE_MS) return true;
		return false;
	}

	private float alpha(Orbit.Node n) {
		Long t = joined.get(n.colourKey());
		if (t == null || t == 0) return 1f;
		return Math.min(1f, (System.currentTimeMillis() - t) / (float) FADE_MS);
	}

	// ---- geometry, in device pixels ----

	private Point2D.Float centre() {
		return new Point2D.Float(getWidth() / 2f, getHeight() / 2f);
	}

	/** Where node {@code i} of {@code n} sits on a ring of radius {@code r} points, starting at the top. */
	Point2D.Float at(int i, int n, float r, double turn) {
		Point2D.Float c = centre();
		double a = -Math.PI / 2 + turn + (n == 0 ? 0 : 2 * Math.PI * i / n);
		float rr = UIScale.scale(r);
		return new Point2D.Float((float) (c.x + rr * Math.cos(a)), (float) (c.y + rr * Math.sin(a)));
	}

	/** The outer ring starts half a step round, so its nodes sit between the inner ones. */
	private double outerTurn() {
		return outer.isEmpty() ? 0 : Math.PI / Math.max(outer.size(), 1);
	}

	Orbit.Node nodeAt(int x, int y) {
		float r = UIScale.scale(OrbitMarks.NODE / 2f + 3f);
		for (int i = 0; i < inner.size(); i++) {
			if (at(i, inner.size(), INNER, 0).distance(x, y) <= r) return inner.get(i);
		}
		for (int i = 0; i < outer.size(); i++) {
			if (at(i, outer.size(), OUTER, outerTurn()).distance(x, y) <= r) return outer.get(i);
		}
		return null;
	}

	@Override
	public String getToolTipText(MouseEvent e) {
		Orbit.Node n = nodeAt(e.getX(), e.getY());
		return (n != null) ? n.spoken() : null;
	}

	@Override
	public javax.accessibility.AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) {
			accessibleContext = new AccessibleJComponent() {
				@Override
				public javax.accessibility.AccessibleRole getAccessibleRole() {
					return javax.accessibility.AccessibleRole.PANEL;
				}
			};
		}
		return accessibleContext;
	}

	@Override
	public Dimension getPreferredSize() {
		return new Dimension(UIScale.scale(SIZE), UIScale.scale(SIZE));
	}

	@Override
	public Dimension getMinimumSize() {
		return getPreferredSize();
	}

	@Override
	public Dimension getMaximumSize() {
		return getPreferredSize();
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			Color ground = groundBehind();
			Point2D.Float c = centre();
			// The rings themselves: decorative hairlines.
			g2.setColor(Theme.line());
			g2.setStroke(new BasicStroke(UIScale.scale(1f)));
			for (float r : new float[] { INNER, OUTER }) {
				float rr = UIScale.scale(r);
				g2.draw(new Ellipse2D.Float(c.x - rr, c.y - rr, 2 * rr, 2 * rr));
			}
			float tauR = UIScale.scale(OrbitMarks.TAU_NODE / 2f), nodeR = UIScale.scale(OrbitMarks.NODE / 2f);
			paintRing(g2, inner, INNER, 0, false, c, tauR, nodeR, ground);
			paintRing(g2, outer, OUTER, outerTurn(), true, c, tauR, nodeR, ground);
			g2.setComposite(java.awt.AlphaComposite.SrcOver);
			OrbitMarks.tau(g2, c.x, c.y, OrbitMarks.TAU_NODE, ground);
		} finally {
			g2.dispose();
		}
	}

	private void paintRing(Graphics2D g2, List<Orbit.Node> nodes, float r, double turn, boolean dashed, Point2D.Float c,
			float tauR, float nodeR, Color ground) {
		for (int i = 0; i < nodes.size(); i++) {
			Orbit.Node n = nodes.get(i);
			Point2D.Float p = at(i, nodes.size(), r, turn);
			double d = p.distance(c);
			if (d <= tauR + nodeR) continue;
			float ux = (float) ((p.x - c.x) / d), uy = (float) ((p.y - c.y) / d);
			g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(alpha(n)));
			OrbitMarks.link(g2, c.x + ux * (tauR + 2), c.y + uy * (tauR + 2), p.x - ux * (nodeR + 2), p.y - uy * (nodeR + 2), 0f,
				dashed || n.dashed());
			OrbitMarks.node(g2, p.x, p.y, OrbitMarks.NODE, colours.apply(n), ground);
		}
	}

	private Color groundBehind() {
		for (java.awt.Container k = getParent(); k != null; k = k.getParent()) {
			if (k.isOpaque()) return k.getBackground();
		}
		return Theme.panel();
	}
}
