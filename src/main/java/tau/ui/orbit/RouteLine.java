package tau.ui.orbit;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.util.function.DoubleSupplier;
import java.util.function.Function;

import javax.swing.JComponent;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Theme;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.OrbitPainter.Style;
import tau.ui.peers.Colours;

/**
 * Where a request came from, drawn at the top of an open Inbox card by the
 * same painter as the Agents map: the asker at the left, drawn as itself
 * (Tau's core when Tau asks, the agent's planet otherwise), a curve, then you
 * at the right, a ring with a person inside, wearing the amber ring while the
 * request waits on you. No question pill: the card's heading sits below. Light travels the curve once as the card appears, then rests (held
 * still when motion is off or reduced). A line is dashed only when the asker
 * came through an access token, which a request does not record today.
 */
@SuppressWarnings("serial")
public final class RouteLine extends JComponent {

	static final int WIDTH = 340, HEIGHT = 60;

	private final Orbit.Node asker;
	/** Whether the asker is Tau, drawn as the core. */
	private final boolean main;
	private Function<Orbit.Node, Color> colours = n -> Colours.of(n.colourKey());
	/** The motion setting, read as each frame is drawn. */
	java.util.function.Supplier<tau.ui.character.Motion> motion = tau.ui.character.Motion::get;
	/** The time a frame is drawn at, in seconds. */
	DoubleSupplier time = () -> System.nanoTime() / 1e9;
	/** When the card appeared: the light's one run starts here. */
	private final double since;

	public RouteLine(Orbit.Node asker) {
		this.asker = asker;
		this.main = Orbit.isMain(asker);
		this.since = time.getAsDouble();
		setOpaque(false);
		setAlignmentX(LEFT_ALIGNMENT);
		setToolTipText("Asked by " + asker.spoken());
		getAccessibleContext().setAccessibleName("Asked by " + asker.spoken() + ", waiting on you");
	}

	/** Whether the asker is Tau, drawn as the core at the left. */
	public boolean askerIsTau() {
		return main;
	}

	public Orbit.Node asker() {
		return asker;
	}

	public void setColours(Function<Orbit.Node, Color> colours) {
		if (colours != null) this.colours = colours;
		repaint();
	}

	/** Whether the light is still on its one run, so the window keeps drawing frames. */
	public boolean travelling() {
		return motion.get() == tau.ui.character.Motion.FULL && time.getAsDouble() - since < OrbitPainter.ONCE;
	}

	@Override
	public void addNotify() {
		super.addNotify();
		OrbitClock.follow(this, () -> travelling() ? 30 : 0, true);
	}

	@Override
	public void removeNotify() {
		OrbitClock.follow(this, () -> 0, false);
		super.removeNotify();
	}

	@Override
	public javax.accessibility.AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) {
			accessibleContext = new AccessibleJComponent() {
				@Override
				public javax.accessibility.AccessibleRole getAccessibleRole() {
					return javax.accessibility.AccessibleRole.LABEL;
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
		return new Dimension(UIScale.scale(200), UIScale.scale(HEIGHT));
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g2.scale(u, u);
			Palette p = Palette.fromTheme().onGround(groundBehind());
			Planet planet = main ? null : Orbit.planet(asker, State.IDLE, null);
			Style s = Style.strip(p, motion.get() == tau.ui.character.Motion.FULL).withColours(k -> colours.apply(asker));
			OrbitPainter.paintRoute(g2, new Rectangle2D.Double(0, 0, getWidth() / u, getHeight() / u), planet, asker.name(), true, s,
				time.getAsDouble(), since);
		} finally {
			g2.dispose();
		}
	}

	private Color groundBehind() {
		for (java.awt.Container c = getParent(); c != null; c = c.getParent()) {
			if (c.isOpaque()) return c.getBackground();
		}
		return Theme.card();
	}
}
