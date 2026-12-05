package tau.ui.orbit;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.KeyStroke;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Theme;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * The orbit strip: Tau's core at the left and, along a gentle curve from it,
 * each agent Tau worked with, solid for your own agents and dashed for
 * anything that came through an access token, drawn by the same painter as
 * the Agents map. Each planet has its name under it and its state's words
 * under that: light travels the curve while Tau is asking an agent for help,
 * an agent at work glows, and an agent waiting on you wears the amber ring.
 * At most four are drawn, and the rest are counted. A click on a planet opens
 * that agent and hovering names it; from the keyboard the strip is one focus
 * stop, the arrow keys move between planets and Enter opens the one marked. A
 * planet that joins fades in over 200 ms, held still when motion is off or
 * reduced. The character never appears here.
 */
@SuppressWarnings("serial")
public final class OrbitStrip extends JComponent {

	/** The most agents drawn; any more are counted beside the last. */
	public static final int MOST = OrbitLayout.STRIP_MOST;
	static final int WIDTH = 600, HEIGHT = 84;
	private static final int FADE_MS = 200;

	private List<Orbit.Node> nodes = List.of();
	private int marked;
	private Consumer<Orbit.Node> open = n -> {
	};
	private Function<Orbit.Node, Color> colours = n -> Theme.muted();
	/** Each node's state as the window knows it (waiting on you, at work); the chat adds asking and refusals. */
	private Function<Orbit.Node, State> states = n -> State.IDLE;
	private Set<String> asking = Set.of();
	private Map<String, String> refused = Map.of();
	private final Map<String, Long> joined = new HashMap<>();
	private String label = "Agents";
	private OrbitLayout.Frame frame;
	/** The motion setting, read as nodes join and as each frame is drawn. */
	java.util.function.Supplier<tau.ui.character.Motion> motion = tau.ui.character.Motion::get;
	/** The time a frame is drawn at, in seconds. */
	DoubleSupplier time = () -> System.nanoTime() / 1e9;
	/** The wall clock in milliseconds, for nodes fading in as they join. */
	java.util.function.LongSupplier millis = System::currentTimeMillis;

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
		addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				updateName();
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

	/** Each node's state as the window knows it: waiting on you, or at work. Read as each frame is drawn. */
	public void setStates(Function<Orbit.Node, State> states) {
		this.states = (states != null) ? states : n -> State.IDLE;
		updateName();
		OrbitClock.poke(this);
		repaint();
	}

	/** The nodes Tau is asking for help now, and those whose request was refused (with the missing permission), by colour key. */
	public void setActivity(Set<String> asking, Map<String, String> refused) {
		Set<String> a = (asking == null) ? Set.of() : Set.copyOf(asking);
		Map<String, String> r = (refused == null) ? Map.of() : Map.copyOf(refused);
		if (a.equals(this.asking) && r.equals(this.refused)) return;
		this.asking = a;
		this.refused = r;
		updateName();
		OrbitClock.poke(this);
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
		long now = millis.getAsLong();
		boolean animate = motion.get() == tau.ui.character.Motion.FULL && !nodes.isEmpty();
		java.util.Set<String> keys = new java.util.HashSet<>();
		for (Orbit.Node n : fresh) {
			keys.add(n.colourKey());
			if (!joined.containsKey(n.colourKey())) joined.put(n.colourKey(), animate ? now : 0L);
		}
		joined.keySet().retainAll(keys);
		nodes = fresh;
		marked = Math.min(Math.max(marked, 0), Math.max(0, shown().size() - 1));
		updateName();
		OrbitClock.poke(this);
		revalidate();
		repaint();
	}

	public List<Orbit.Node> nodes() {
		return nodes;
	}

	/** The nodes drawn: as many as the strip's width has room for, at most {@link #MOST}. */
	List<Orbit.Node> shown() {
		// Before it is laid out, at its preferred width.
		double w = (getWidth() > 0) ? getWidth() / UIScale.getUserScaleFactor() : WIDTH;
		int fits = OrbitLayout.stripFits(w);
		return nodes.size() <= fits ? nodes : nodes.subList(0, fits);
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

	/** A node as drawn, in its state: waiting on you first, then asked for help, then at work, then refused. */
	Planet planet(Orbit.Node n) {
		State known = states.apply(n);
		State st;
		if (known == State.WAITING) st = State.WAITING;
		else if (asking.contains(n.colourKey())) st = State.ASKING;
		else if (known == State.WORKING) st = State.WORKING;
		else if (refused.containsKey(n.colourKey())) st = State.REFUSED;
		else st = (known == null) ? State.IDLE : known;
		return Orbit.planet(n, st, refused.get(n.colourKey()));
	}

	/** What the strip draws now. */
	OrbitPainter.Model model() {
		List<Planet> planets = new ArrayList<>();
		List<OrbitPainter.Route> routes = new ArrayList<>();
		for (Orbit.Node n : nodes) {
			Planet p = planet(n);
			planets.add(p);
			if (p.state() == State.ASKING) routes.add(new OrbitPainter.Route(p.id(), 0, false));
		}
		return new OrbitPainter.Model(planets, routes);
	}

	private void updateName() {
		List<Orbit.Node> s = shown();
		String name = label;
		if (!s.isEmpty()) {
			Orbit.Node n = s.get(Math.min(marked, s.size() - 1));
			Planet p = planet(n);
			String words = p.stateWords();
			name = label + ": " + n.spoken() + (words == null ? "" : ", " + words) + ", " + (marked + 1) + " of " + s.size()
				+ (nodes.size() > s.size() ? ", and " + (nodes.size() - s.size()) + " more" : "");
		}
		getAccessibleContext().setAccessibleName(name);
	}

	/** Whether a node is fading in now, for tests. */
	boolean fading() {
		long now = millis.getAsLong();
		for (long t : joined.values()) if (t > 0 && now - t < FADE_MS) return true;
		return false;
	}

	private float alpha(String colourKey) {
		Long t = joined.get(colourKey);
		if (t == null || t == 0) return 1f;
		return Math.max(0f, Math.min(1f, (millis.getAsLong() - t) / (float) FADE_MS));
	}

	/** The frames a second the strip needs now: 30 while light travels to an agent, a glow breathes, or a node fades in. */
	int framesPerSecond() {
		if (nodes.isEmpty()) return 0;
		return Math.max(OrbitPainter.framesPerSecond(model(), style()), fading() ? 30 : 0);
	}

	@Override
	public void addNotify() {
		super.addNotify();
		OrbitClock.follow(this, this::framesPerSecond, true);
	}

	@Override
	public void removeNotify() {
		OrbitClock.follow(this, this::framesPerSecond, false);
		super.removeNotify();
	}

	/** The style the strip is drawn in, on the screen behind it. */
	Style style() {
		Palette p = Palette.fromTheme().onGround(groundBehind());
		Map<String, Orbit.Node> byKey = new HashMap<>();
		for (Orbit.Node n : nodes) byKey.put(n.colourKey(), n);
		return Style.strip(p, motion.get() == tau.ui.character.Motion.FULL).withColours(k -> {
			Orbit.Node n = byKey.get(k);
			return (n != null) ? colours.apply(n) : Theme.muted();
		});
	}

	/** Where everything on the strip is, in points. */
	OrbitLayout.Frame frame() {
		Graphics2D g = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB).createGraphics();
		try {
			OrbitPainter.hints(g);
			return OrbitLayout.strip(model(), area(), OrbitPainter.measurer(g));
		} finally {
			g.dispose();
		}
	}

	private Rectangle2D area() {
		double u = UIScale.getUserScaleFactor();
		return new Rectangle2D.Double(0, 0, getWidth() / u, getHeight() / u);
	}

	/** Each drawn node's centre x, in device pixels. */
	float nodeX(int i) {
		OrbitLayout.Frame f = frame();
		return (i < f.placed().size()) ? (float) (f.placed().get(i).x() * UIScale.getUserScaleFactor()) : 0f;
	}

	int nodeAt(int x, int y) {
		double u = UIScale.getUserScaleFactor();
		OrbitLayout.Frame f = frame();
		Planet p = f.planetAt(x / u, y / u);
		if (p == null) return -1;
		List<Orbit.Node> s = shown();
		for (int i = 0; i < s.size(); i++) if (s.get(i).colourKey().equals(p.id())) return i;
		return -1;
	}

	@Override
	public String getToolTipText(MouseEvent e) {
		int i = nodeAt(e.getX(), e.getY());
		if (i < 0) return null;
		Orbit.Node n = shown().get(i);
		String words = planet(n).stateWords();
		return n.spoken() + (words == null ? "" : ", " + words);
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
		if (nodes.isEmpty()) return;
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g2.scale(u, u);
			List<Orbit.Node> s = shown();
			String focus = (hasFocus() && marked < s.size()) ? s.get(marked).colourKey() : null;
			frame = OrbitPainter.paintStrip(g2, area(), model(), style(), time.getAsDouble(), focus, this::alpha);
		} finally {
			g2.dispose();
		}
	}

	private Color groundBehind() {
		for (java.awt.Container c = getParent(); c != null; c = c.getParent()) {
			if (c.isOpaque()) return c.getBackground();
		}
		return Theme.panel();
	}

	/** The nodes' ids in drawing order, for tests. */
	List<String> drawnIds() {
		List<String> out = new ArrayList<>();
		for (Orbit.Node n : shown()) out.add(n.id());
		return out;
	}
}
