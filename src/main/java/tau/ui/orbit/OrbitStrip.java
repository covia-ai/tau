package tau.ui.orbit;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;
import javax.swing.Timer;
import javax.swing.UIManager;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.OrbitMarks;
import tau.ui.components.Theme;

/**
 * The orbit strip: Tau's node, each related agent's node, and one curve from
 * Tau to each, solid for your own agents and dashed for anything that came
 * through an access token. At most 420 by 62 points. A click on a node opens
 * that agent and hovering names it; from the keyboard the strip is one focus
 * stop, the arrow keys move between nodes and Enter opens the one marked. A
 * node that joins fades in over 200 ms, held still when motion is off or
 * reduced. The character never appears here.
 */
@SuppressWarnings("serial")
public final class OrbitStrip extends JComponent {

	/** The most agents drawn; any more are counted beside the last. */
	public static final int MOST = 6;
	static final int WIDTH = 420, HEIGHT = 62;
	private static final int FADE_MS = 200;

	private List<Orbit.Node> nodes = List.of();
	private int marked;
	private Consumer<Orbit.Node> open = n -> {
	};
	private Function<Orbit.Node, Color> colours = n -> Theme.muted();
	private final Map<String, Long> joined = new HashMap<>();
	private final Timer fade = new Timer(16, e -> {
		repaint();
		if (!fading()) ((Timer) e.getSource()).stop();
	});
	private String label = "Agents";
	/** The motion setting, read as nodes join: a node fades in only under full motion. */
	java.util.function.Supplier<tau.ui.character.Motion> motion = tau.ui.character.Motion::get;

	public OrbitStrip() {
		setOpaque(false);
		setFocusable(true);
		setToolTipText("");
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0), "next");
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0), "previous");
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "open");
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "open");
		getActionMap().put("next", action(() -> mark(marked + 1)));
		getActionMap().put("previous", action(() -> mark(marked - 1)));
		getActionMap().put("open", action(() -> {
			if (marked >= 0 && marked < shown().size()) open.accept(shown().get(marked));
		}));
		addFocusListener(new java.awt.event.FocusAdapter() {
			@Override
			public void focusGained(java.awt.event.FocusEvent e) {
				updateName();
				repaint();
			}

			@Override
			public void focusLost(java.awt.event.FocusEvent e) {
				repaint();
			}
		});
		addMouseListener(new java.awt.event.MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				int i = nodeAt(e.getX(), e.getY());
				if (i >= 0) {
					mark(i);
					open.accept(shown().get(i));
				}
			}
		});
		addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			@Override
			public void mouseMoved(MouseEvent e) {
				setCursor(java.awt.Cursor.getPredefinedCursor(nodeAt(e.getX(), e.getY()) >= 0
					? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
			}
		});
	}

	private static AbstractAction action(Runnable r) {
		return new AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				r.run();
			}
		};
	}

	/** What a click or Enter on a node does. */
	public void onOpen(Consumer<Orbit.Node> open) {
		this.open = (open != null) ? open : n -> {
		};
	}

	/** Each node's identity colour; the window supplies the Peers map's. */
	public void setColours(Function<Orbit.Node, Color> colours) {
		this.colours = (colours != null) ? colours : n -> Theme.muted();
		repaint();
	}

	/** The strip's accessible name, before the marked node: what the nodes are. */
	public void setLabel(String label) {
		this.label = (label != null) ? label : "Agents";
		updateName();
	}

	/** Replaces the nodes; one not drawn before fades in. */
	public void setNodes(List<Orbit.Node> next) {
		List<Orbit.Node> fresh = (next == null) ? List.of() : List.copyOf(next);
		if (fresh.equals(nodes)) return;
		long now = System.currentTimeMillis();
		boolean animate = motion.get().loops() && !nodes.isEmpty();
		java.util.Set<String> keys = new java.util.HashSet<>();
		for (Orbit.Node n : fresh) {
			keys.add(n.colourKey());
			if (!joined.containsKey(n.colourKey())) joined.put(n.colourKey(), animate ? now : 0L);
		}
		joined.keySet().retainAll(keys);
		nodes = fresh;
		marked = Math.min(Math.max(marked, 0), Math.max(0, shown().size() - 1));
		updateName();
		if (fading()) fade.start();
		revalidate();
		repaint();
	}

	public List<Orbit.Node> nodes() {
		return nodes;
	}

	/** The nodes drawn: at most {@link #MOST}. */
	List<Orbit.Node> shown() {
		return nodes.size() <= MOST ? nodes : nodes.subList(0, MOST);
	}

	/** The node the keyboard has marked, for tests. */
	public int marked() {
		return marked;
	}

	private void mark(int i) {
		int n = shown().size();
		if (n == 0) return;
		marked = Math.floorMod(i, n);
		updateName();
		repaint();
	}

	private void updateName() {
		List<Orbit.Node> s = shown();
		String name = label;
		if (!s.isEmpty()) {
			Orbit.Node n = s.get(Math.min(marked, s.size() - 1));
			name = label + ": " + n.spoken() + ", " + (marked + 1) + " of " + s.size()
				+ (nodes.size() > s.size() ? ", and " + (nodes.size() - s.size()) + " more" : "");
		}
		getAccessibleContext().setAccessibleName(name);
	}

	/** Whether a node is fading in now, for tests. */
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

	private float cy() {
		return UIScale.scale(26f);
	}

	private float tauX() {
		return UIScale.scale(34f);
	}

	/** Each drawn node's centre x: from 150 points, 110 apart, closer together when there are many. */
	float nodeX(int i) {
		int n = shown().size();
		float first = UIScale.scale(130f), last = getWidth() - UIScale.scale(30f);
		float step = (n <= 1) ? 0 : Math.min(UIScale.scale(100f), (last - first) / (n - 1));
		return first + i * step;
	}

	int nodeAt(int x, int y) {
		float r = UIScale.scale(12f);
		List<Orbit.Node> s = shown();
		for (int i = 0; i < s.size(); i++) {
			float dx = x - nodeX(i), dy = y - cy();
			if (dx * dx + dy * dy <= r * r * 2.2f) return i;
		}
		return -1;
	}

	@Override
	public String getToolTipText(MouseEvent e) {
		int i = nodeAt(e.getX(), e.getY());
		return (i >= 0) ? shown().get(i).spoken() : null;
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
		return new Dimension(UIScale.scale(WIDTH), UIScale.scale(HEIGHT));
	}

	@Override
	public Dimension getMaximumSize() {
		return getPreferredSize();
	}

	@Override
	public Dimension getMinimumSize() {
		return new Dimension(UIScale.scale(240), UIScale.scale(HEIGHT));
	}

	@Override
	protected void paintComponent(Graphics g) {
		List<Orbit.Node> s = shown();
		if (s.isEmpty()) return;
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			Color ground = groundBehind();
			float cy = cy(), tx = tauX();
			float tauR = UIScale.scale(OrbitMarks.TAU_NODE / 2f), nodeR = UIScale.scale(OrbitMarks.NODE / 2f);
			for (int i = 0; i < s.size(); i++) {
				Orbit.Node n = s.get(i);
				g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(alpha(n)));
				float bend = -UIScale.scale(18f + Math.min(i, 3) * 8f);
				OrbitMarks.link(g2, tx + tauR, cy, nodeX(i) - nodeR - UIScale.scale(1f), cy, bend, n.dashed());
			}
			g2.setComposite(java.awt.AlphaComposite.SrcOver);
			OrbitMarks.tau(g2, tx, cy, OrbitMarks.TAU_NODE, ground);
			Font base = UIManager.getFont("Label.font");
			Font small = ((base != null) ? base : getFont()).deriveFont(Font.PLAIN, UIScale.scale(11f));
			g2.setFont(small);
			FontMetrics fm = g2.getFontMetrics();
			float labelY = cy + UIScale.scale(16f) + fm.getAscent();
			drawCentred(g2, "Tau", tx, labelY, UIScale.scale(60f), fm);
			float room = (s.size() <= 1) ? UIScale.scale(100f) : Math.max(UIScale.scale(40f), nodeX(1) - nodeX(0) - UIScale.scale(6f));
			for (int i = 0; i < s.size(); i++) {
				Orbit.Node n = s.get(i);
				g2.setComposite(java.awt.AlphaComposite.SrcOver.derive(alpha(n)));
				float x = nodeX(i);
				OrbitMarks.node(g2, x, cy, OrbitMarks.NODE, colours.apply(n), ground);
				drawCentred(g2, n.name(), x, labelY, room, fm);
				if (hasFocus() && i == marked) {
					g2.setColor(focusColour());
					float fr = nodeR + UIScale.scale(4f);
					g2.setStroke(new java.awt.BasicStroke(UIScale.scale(1.5f)));
					g2.draw(new java.awt.geom.Ellipse2D.Float(x - fr, cy - fr, 2 * fr, 2 * fr));
				}
			}
			g2.setComposite(java.awt.AlphaComposite.SrcOver);
			if (nodes.size() > s.size()) {
				g2.setColor(Theme.muted());
				g2.drawString("+" + (nodes.size() - s.size()), nodeX(s.size() - 1) + nodeR + UIScale.scale(6f),
					cy + (fm.getAscent() - fm.getDescent()) / 2f);
			}
		} finally {
			g2.dispose();
		}
	}

	private void drawCentred(Graphics2D g2, String text, float cx, float y, float room, FontMetrics fm) {
		String t = text;
		if (fm.stringWidth(t) > room) {
			while (t.length() > 1 && fm.stringWidth(t + "…") > room) t = t.substring(0, t.length() - 1);
			t = t + "…";
		}
		g2.setColor(Theme.muted());
		g2.drawString(t, cx - fm.stringWidth(t) / 2f, y);
	}

	private Color groundBehind() {
		for (java.awt.Container c = getParent(); c != null; c = c.getParent()) {
			if (c.isOpaque()) return c.getBackground();
		}
		return Theme.panel();
	}

	private static Color focusColour() {
		Color c = UIManager.getColor("Component.focusColor");
		return (c != null) ? c : Theme.accentEdge();
	}

	/** The nodes' ids in drawing order, for tests. */
	List<String> drawnIds() {
		List<String> out = new ArrayList<>();
		for (Orbit.Node n : shown()) out.add(n.id());
		return out;
	}
}
