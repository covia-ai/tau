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
 * (or opens the room), and a click on "+N" shows the rest. The table beside
 * it carries everything the map shows and stays the accessible source. The
 * character never appears here.
 */
@SuppressWarnings("serial")
public final class RingMap extends JComponent {

	/** Where the map sits: beside the table, or as a band above it. */
	public enum Placement {
		PANEL, BAND
	}

	/** The side panel's size, and the band's height, in points. */
	public static final int PANEL_WIDTH = 380, PANEL_HEIGHT = 340, BAND_HEIGHT = 150;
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
		setFocusable(false);
		setToolTipText("");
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
		frame = null;
		updateName();
		OrbitClock.poke(this);
		repaint();
	}

	public Model model() {
		return model;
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

	private float alpha(String id) {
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
				frame = OrbitLayout.layOut(model, style(), area(), time.getAsDouble(), hover, OrbitPainter.measurer(g));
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
			frame = OrbitPainter.paint(g2, area(), model, style(), time.getAsDouble(), hover, this::alpha);
		} finally {
			g2.dispose();
		}
	}
}
