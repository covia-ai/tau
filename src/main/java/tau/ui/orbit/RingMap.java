package tau.ui.orbit;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;

import javax.swing.JComponent;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Model;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * The Agents orbit map: Tau at the centre, your agents on the inner orbit,
 * tools connected with a token on the dashed middle orbit, your rooms on the
 * outer orbit, and the peers edge, labelled as coming, with nothing on it. A
 * side panel beside the table in a wide window ({@link Placement#PANEL}), and a
 * band above the table otherwise ({@link Placement#BAND}), so the table keeps
 * its width. Hovering names a planet; a click selects its row in the table
 * (or opens the room), and a click on "+N" shows the rest. The map is one
 * focus stop: the arrow keys mark each planet in turn by its angle around
 * Tau, keeping the table's row in step, Enter opens the marked planet as a
 * click would, and Esc moves on. A row chosen in the table marks its planet.
 * Each planet is an accessible child, announced as the mark moves; the table
 * beside it carries everything the map shows and stays the accessible
 * source. The character never appears here.
 */
@SuppressWarnings("serial")
public final class RingMap extends JComponent implements javax.accessibility.Accessible {

	/** Where the map sits: beside the table, or as a band above it. */
	public enum Placement {
		PANEL, BAND
	}

	/** The side panel's size, and the band's height, in points. */
	public static final int PANEL_WIDTH = 368, PANEL_HEIGHT = 340, BAND_HEIGHT = 150;
	/** The side panel's outer radius: a compact map. */
	static final double PANEL_RADIUS = 175;

	private Model model = Model.EMPTY;
	private Placement placement = Placement.PANEL;
	private Consumer<Planet> select = p -> {
	};
	private Consumer<Kind> more = k -> {
	};
	private Function<String, Color> colours = tau.ui.peers.Colours::of;
	private String hover;
	/** The planet the keyboard or the table has marked, ringed: or null. */
	private String marked;
	private Consumer<Planet> mark = p -> {
	};
	private Palette palette;
	private OrbitLayout.Frame frame;
	/** The motion setting, read as each frame is drawn: planets drift and light travels only under full motion. */
	java.util.function.Supplier<tau.ui.character.Motion> motion = tau.ui.character.Motion::get;
	/** The time a frame is drawn at, in seconds. */
	DoubleSupplier time = () -> System.nanoTime() / 1e9;
	/** The wall clock in milliseconds, for planets fading in as they join. */
	java.util.function.LongSupplier millis = System::currentTimeMillis;
	/** When each planet joined, by id: 0 for one drawn at once. */
	private final java.util.Map<String, Long> joined = new java.util.HashMap<>();
	static final int FADE_MS = 200;

	public RingMap() {
		setOpaque(false);
		setFocusable(true);
		setToolTipText("");
		bind(java.awt.event.KeyEvent.VK_RIGHT, "next", () -> step(1));
		bind(java.awt.event.KeyEvent.VK_DOWN, "next", () -> step(1));
		bind(java.awt.event.KeyEvent.VK_LEFT, "previous", () -> step(-1));
		bind(java.awt.event.KeyEvent.VK_UP, "previous", () -> step(-1));
		bind(java.awt.event.KeyEvent.VK_ENTER, "open", () -> {
			Planet p = (marked == null) ? null : model.planet(marked);
			if (p != null) select.accept(p);
		});
		bind(java.awt.event.KeyEvent.VK_ESCAPE, "leave", this::transferFocus);
		addFocusListener(new java.awt.event.FocusAdapter() {
			@Override
			public void focusGained(java.awt.event.FocusEvent e) {
				if (marked == null || model.planet(marked) == null) {
					java.util.List<Planet> order = order();
					if (!order.isEmpty()) setMarked(order.get(0).id(), true);
				}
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
				double u = UIScale.getUserScaleFactor();
				OrbitLayout.Frame f = frame();
				OrbitLayout.More m = f.moreAt(e.getX() / u, e.getY() / u);
				if (m != null) {
					more.accept(m.kind());
					return;
				}
				Planet p = f.planetAt(e.getX() / u, e.getY() / u);
				if (p != null) select.accept(p);
			}

			@Override
			public void mouseExited(MouseEvent e) {
				setHover(null);
			}
		});
		addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			@Override
			public void mouseMoved(MouseEvent e) {
				double u = UIScale.getUserScaleFactor();
				OrbitLayout.Frame f = frame();
				Planet p = f.planetAt(e.getX() / u, e.getY() / u);
				setHover(p == null ? null : p.id());
				boolean hand = p != null || f.moreAt(e.getX() / u, e.getY() / u) != null;
				setCursor(java.awt.Cursor.getPredefinedCursor(hand ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
			}
		});
		updateName();
	}

	/** What a click on a planet does: the screen selects its row, or opens the room. */
	public void onSelect(Consumer<Planet> select) {
		this.select = (select != null) ? select : p -> {
		};
	}

	/** What moving the keyboard's mark to a planet does: the screen selects its row, keeping the keyboard here. */
	public void onMark(Consumer<Planet> mark) {
		this.mark = (mark != null) ? mark : p -> {
		};
	}

	/** Marks the planet {@code id} (a row chosen in the table), or none; tells no one, so the table and the map never chase each other. */
	public void setMarked(String id) {
		setMarked(id, false);
	}

	/** The marked planet's id, or null. */
	public String marked() {
		return marked;
	}

	private void setMarked(String id, boolean tell) {
		String next = (id != null && model.planet(id) != null) ? id : null;
		if (java.util.Objects.equals(next, marked)) return;
		String before = marked;
		marked = next;
		frame = null;
		repaint();
		var ac = getAccessibleContext();
		ac.firePropertyChange(javax.accessibility.AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY, child(before),
			child(next));
		if (tell && next != null) mark.accept(model.planet(next));
	}

	/** The planets drawn, in the order the arrow keys visit them: by angle around Tau, inner orbit first at a tie. */
	java.util.List<Planet> order() {
		java.util.List<OrbitLayout.Placed> placed = new java.util.ArrayList<>(frame().placed());
		placed.sort(java.util.Comparator.comparingDouble((OrbitLayout.Placed q) -> {
			double a = q.angle() % (2 * Math.PI);
			return (a < 0) ? a + 2 * Math.PI : a;
		}).thenComparingDouble(q -> Math.hypot(q.x() - frame().cx(), q.y() - frame().cy())));
		java.util.List<Planet> out = new java.util.ArrayList<>();
		for (OrbitLayout.Placed q : placed) out.add(q.planet());
		return out;
	}

	private void step(int by) {
		java.util.List<Planet> order = order();
		if (order.isEmpty()) return;
		int at = -1;
		for (int i = 0; i < order.size(); i++) if (order.get(i).id().equals(marked)) at = i;
		int next = (at < 0) ? (by > 0 ? 0 : order.size() - 1) : Math.floorMod(at + by, order.size());
		setMarked(order.get(next).id(), true);
	}

	private void bind(int key, String name, Runnable r) {
		getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke(key, 0), name);
		getActionMap().put(name, new javax.swing.AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				r.run();
			}
		});
	}

	/** The planet ringed and labelled now: the one under the pointer, or else the marked one. */
	private String focusId() {
		return (hover != null) ? hover : marked;
	}

	/** What a click on an orbit's "+N" does: the screen shows that kind in full. */
	public void onMore(Consumer<Kind> more) {
		this.more = (more != null) ? more : k -> {
		};
	}

	/** Each planet's identity colour by its key; the window supplies the Peers map's. */
	public void setColours(Function<String, Color> colours) {
		this.colours = (colours != null) ? colours : tau.ui.peers.Colours::of;
		frame = null;
		repaint();
	}

	/** What the map shows. */
	public void setModel(Model next) {
		Model m = (next == null) ? Model.EMPTY : next;
		if (m.equals(model)) return;
		boolean animate = motion.get() == tau.ui.character.Motion.FULL && !model.planets().isEmpty();
		long now = millis.getAsLong();
		java.util.Set<String> ids = new java.util.HashSet<>();
		for (Planet p : m.planets()) {
			ids.add(p.id());
			joined.putIfAbsent(p.id(), animate ? now : 0L);
		}
		joined.keySet().retainAll(ids);
		model = m;
		if (hover != null && model.planet(hover) == null) hover = null;
		if (marked != null && model.planet(marked) == null) marked = null;
		frame = null;
		updateName();
		OrbitClock.poke(this);
		repaint();
	}

	public Model model() {
		return model;
	}

	/** Each planet's colour by its key, as the map draws it: for the launch stills. */
	public Function<String, Color> colours() {
		return colours;
	}

	/** Beside the table, or a band above it. */
	public void setPlacement(Placement next) {
		if (next == null || next == placement) return;
		placement = next;
		frame = null;
		revalidate();
		repaint();
	}

	public Placement placement() {
		return placement;
	}

	/** Whether there is anything to draw. */
	public boolean isEmpty() {
		return model.planets().isEmpty();
	}

	private void setHover(String id) {
		if (java.util.Objects.equals(id, hover)) return;
		hover = id;
		frame = null;
		repaint();
	}

	private void updateName() {
		getAccessibleContext().setAccessibleName(model.summary() + " The table lists the same.");
	}

	/** Whether a planet is fading in now. */
	boolean fading() {
		long now = millis.getAsLong();
		for (long t : joined.values()) if (t > 0 && now - t < FADE_MS) return true;
		return false;
	}

	float alpha(String id) {
		Long t = joined.get(id);
		if (t == null || t == 0) return 1f;
		return Math.max(0f, Math.min(1f, (millis.getAsLong() - t) / (float) FADE_MS));
	}

	/** The frames a second the map needs now: 30 while light travels, a glow breathes, or a planet fades in; 15 while planets only drift. */
	int framesPerSecond() {
		if (isEmpty()) return 0;
		return Math.max(OrbitPainter.framesPerSecond(model, style()), fading() ? 30 : 0);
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

	@Override
	public void updateUI() {
		super.updateUI();
		palette = null;
		frame = null;
	}

	@Override
	public void setBounds(int x, int y, int w, int h) {
		if (w != getWidth() || h != getHeight()) frame = null;
		super.setBounds(x, y, w, h);
	}

	/** The style a frame is drawn in, for the size the map is now. */
	Style style() {
		if (palette == null) palette = Palette.fromTheme();
		boolean moving = motion.get() == tau.ui.character.Motion.FULL;
		Style s = (placement == Placement.PANEL) ? Style.map(palette, PANEL_RADIUS, moving)
			: Style.band(palette, bandRadius(width()), BAND_HEIGHT, moving);
		return s.withColours(colours);
	}

	/** The band's outer radius at {@code width} points: wide and flat, never past 520. */
	static double bandRadius(double width) {
		return Math.min(520, 0.42 * width);
	}

	private double width() {
		return getWidth() / UIScale.getUserScaleFactor();
	}

	private Rectangle2D area() {
		double u = UIScale.getUserScaleFactor();
		return new Rectangle2D.Double(0, 0, getWidth() / u, getHeight() / u);
	}

	/** The last frame drawn, or one laid out now: where every planet and label is, in points. */
	public OrbitLayout.Frame frame() {
		if (frame == null) {
			Graphics2D g = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB).createGraphics();
			try {
				OrbitPainter.hints(g);
				frame = OrbitLayout.layOut(model, style(), area(), time.getAsDouble(), focusId(), OrbitPainter.measurer(g));
			} finally {
				g.dispose();
			}
		}
		return frame;
	}

	@Override
	public String getToolTipText(MouseEvent e) {
		double u = UIScale.getUserScaleFactor();
		OrbitLayout.Frame f = frame();
		OrbitLayout.More m = f.moreAt(e.getX() / u, e.getY() / u);
		if (m != null) return m.count() + " more " + m.kind().plural + ": click to see them all";
		Planet p = f.planetAt(e.getX() / u, e.getY() / u);
		return (p != null) ? p.spoken() : null;
	}

	@Override
	public javax.accessibility.AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) {
			accessibleContext = new AccessibleJComponent() {
				@Override
				public javax.accessibility.AccessibleRole getAccessibleRole() {
					return javax.accessibility.AccessibleRole.PANEL;
				}

				@Override
				public int getAccessibleChildrenCount() {
					return model.planets().size();
				}

				@Override
				public javax.accessibility.Accessible getAccessibleChild(int i) {
					return (i >= 0 && i < model.planets().size()) ? new PlanetAccessible(i) : null;
				}
			};
		}
		return accessibleContext;
	}

	@Override
	public Dimension getPreferredSize() {
		if (placement == Placement.PANEL) return new Dimension(UIScale.scale(PANEL_WIDTH), UIScale.scale(PANEL_HEIGHT));
		return new Dimension(UIScale.scale(PANEL_WIDTH), UIScale.scale(BAND_HEIGHT));
	}

	@Override
	public Dimension getMinimumSize() {
		return (placement == Placement.PANEL) ? getPreferredSize() : new Dimension(UIScale.scale(200), UIScale.scale(BAND_HEIGHT));
	}

	@Override
	public Dimension getMaximumSize() {
		return (placement == Placement.PANEL) ? getPreferredSize() : new Dimension(Integer.MAX_VALUE, UIScale.scale(BAND_HEIGHT));
	}

	@Override
	protected void paintComponent(Graphics g) {
		if (getWidth() <= 0 || getHeight() <= 0) return;
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g2.scale(u, u);
			frame = OrbitPainter.paint(g2, area(), model, style(), time.getAsDouble(), focusId(), this::alpha);
		} finally {
			g2.dispose();
		}
	}

	private javax.accessibility.Accessible child(String id) {
		if (id == null) return null;
		java.util.List<Planet> all = model.planets();
		for (int i = 0; i < all.size(); i++) if (all.get(i).id().equals(id)) return new PlanetAccessible(i);
		return null;
	}

	/** A planet as an accessible child of the map: its name, kind, state, and access, as the table gives them. */
	private final class PlanetAccessible extends javax.accessibility.AccessibleContext implements javax.accessibility.Accessible {

		private final int index;
		private final Planet planet;

		PlanetAccessible(int index) {
			this.index = index;
			this.planet = model.planets().get(index);
			setAccessibleParent(RingMap.this);
		}

		@Override
		public javax.accessibility.AccessibleContext getAccessibleContext() {
			return this;
		}

		@Override
		public String getAccessibleName() {
			return planet.spoken();
		}

		@Override
		public javax.accessibility.AccessibleRole getAccessibleRole() {
			return javax.accessibility.AccessibleRole.LABEL;
		}

		@Override
		public javax.accessibility.AccessibleStateSet getAccessibleStateSet() {
			javax.accessibility.AccessibleStateSet set = new javax.accessibility.AccessibleStateSet();
			set.add(javax.accessibility.AccessibleState.VISIBLE);
			set.add(javax.accessibility.AccessibleState.FOCUSABLE);
			if (planet.id().equals(marked)) {
				set.add(javax.accessibility.AccessibleState.SELECTED);
				if (RingMap.this.hasFocus()) set.add(javax.accessibility.AccessibleState.FOCUSED);
			}
			return set;
		}

		@Override
		public int getAccessibleIndexInParent() {
			return index;
		}

		@Override
		public int getAccessibleChildrenCount() {
			return 0;
		}

		@Override
		public javax.accessibility.Accessible getAccessibleChild(int i) {
			return null;
		}

		@Override
		public java.util.Locale getLocale() {
			return RingMap.this.getLocale();
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof PlanetAccessible other && other.planet.id().equals(planet.id());
		}

		@Override
		public int hashCode() {
			return planet.id().hashCode();
		}
	}
}
