package tau.ui.orbit;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.function.DoubleSupplier;

import javax.swing.JComponent;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Theme;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * The route at the head of a tool step where Tau asked another agent: Tau's
 * core, a curve, and the agent's planet (a ringed planet for one that came
 * through a token). While the step is live a comet runs on the curve, on the
 * window's orbit clock and only under full motion; once the step ends the
 * curve rests. Plain tool calls never draw one. The character never
 * appears here.
 */
@SuppressWarnings("serial")
public final class StepRoute extends JComponent {

	/** The mark's size, in points: 28 tall, as the step's row. */
	public static final int WIDTH = 76, HEIGHT = 28;
	static final double CORE = 12, PLANET = 8;

	private final Planet planet;
	private final boolean live;
	private final double since;
	java.util.function.Supplier<tau.ui.character.Motion> motion = tau.ui.character.Motion::get;
	DoubleSupplier time = () -> System.nanoTime() / 1e9;

	/**
	 * @param planet the asked agent, as the strip draws it
	 * @param live   whether the step is still going: the comet runs
	 */
	public StepRoute(Planet planet, boolean live) {
		this.planet = planet;
		this.live = live;
		this.since = time.getAsDouble();
		setOpaque(false);
		Dimension d = new Dimension(UIScale.scale(WIDTH), UIScale.scale(HEIGHT));
		setPreferredSize(d);
		setMinimumSize(d);
		setMaximumSize(d);
	}

	public Planet planet() {
		return planet;
	}

	public boolean live() {
		return live;
	}

	/** 30 frames a second while the step is live under full motion, else none. */
	int framesPerSecond() {
		return (live && motion.get() == tau.ui.character.Motion.FULL) ? 30 : 0;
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
	protected void paintComponent(Graphics g0) {
		Graphics2D g = (Graphics2D) g0.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g.scale(u, u);
			Style s = Style.strip(Palette.fromTheme().onGround(ground(this)), motion.get() == tau.ui.character.Motion.FULL);
			paint(g, planet, live, s, time.getAsDouble(), since);
		} finally {
			g.dispose();
		}
	}

	/** The route in a {@link #WIDTH} by {@link #HEIGHT} box at the origin. */
	static void paint(Graphics2D g, Planet planet, boolean live, Style s, double t, double since) {
		OrbitPainter.hints(g);
		Palette p = s.palette();
		double y = HEIGHT / 2.0, x0 = CORE + 1, x1 = WIDTH - PLANET - 4;
		double u = (live && s.motion()) ? OrbitPainter.progress(new OrbitPainter.Route(planet.id(), since, false), s, t) : Double.NaN;
		OrbitPainter.comet(g, x0 + CORE + 2, y, x1 - PLANET - 3, y, new Point2D.Double(0, -7), u, p, 0.8);
		OrbitPainter.core(g, x0, y, CORE, p, Double.NaN, false);
		OrbitPainter.planet(g, new OrbitLayout.Placed(planet, x1, y, PLANET, 1, 0), s, t);
	}

	static Color ground(JComponent c) {
		for (java.awt.Container k = c.getParent(); k != null; k = k.getParent()) {
			if (k.isOpaque()) return k.getBackground();
		}
		return Theme.panel();
	}

	/** A step's state pill: the amber "waiting on you", else the plain plate. */
	@SuppressWarnings("serial")
	public static final class Pill extends JComponent {

		private final String text;
		private final boolean amber;

		public Pill(String text, boolean amber) {
			this.text = text;
			this.amber = amber;
			setOpaque(false);
		}

		public String text() {
			return text;
		}

		public boolean amber() {
			return amber;
		}

		@Override
		public Dimension getPreferredSize() {
			FontMetrics fm = getFontMetrics(OrbitPainter.pillFont());
			return new Dimension(UIScale.scale((int) Math.ceil(fm.stringWidth(text) + 16)), UIScale.scale(20));
		}

		@Override
		public Dimension getMaximumSize() {
			return getPreferredSize();
		}

		@Override
		protected void paintComponent(Graphics g0) {
			Graphics2D g = (Graphics2D) g0.create();
			try {
				double u = UIScale.getUserScaleFactor();
				g.scale(u, u);
				OrbitPainter.hints(g);
				Palette p = Palette.fromTheme().onGround(ground(this));
				double w = getWidth() / u, h = getHeight() / u;
				OrbitPainter.pill(g, new Rectangle2D.Double(0.5, Math.max(0, (h - 18) / 2), w - 1, 18), text, p, amber, true);
			} finally {
				g.dispose();
			}
		}
	}
}
