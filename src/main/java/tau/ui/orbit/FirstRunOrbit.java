package tau.ui.orbit;

import java.awt.BasicStroke;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.geom.RoundRectangle2D;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import javax.swing.JComponent;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.character.Motion;
import tau.ui.orbit.OrbitPainter.Palette;

/**
 * The orbit as onboarding builds it: each step adds one mark, drawn in place
 * over a quarter of a second. Welcome shows the field and a dashed circle
 * where the core will be; the passphrase closes the outer ring; the identity
 * lights the core; the name appears under it as it is typed. With reduced
 * motion each mark is simply there. No planet is ever drawn: there are none
 * until the first agent or token exists.
 */
@SuppressWarnings("serial")
public final class FirstRunOrbit extends JComponent {

	/** Its size beside a step's form, and under the character on Welcome. */
	public static final int WIDTH = 240, HEIGHT = 170, SMALL_WIDTH = 168, SMALL_HEIGHT = 119;
	/** How long a new mark takes to draw. */
	static final long DRAW_MS = 250;
	static final double TILT = 0.60;

	/** What the orbit holds so far, in the order onboarding adds it. */
	public enum Stage {
		/** Welcome: the field, and a dashed circle where the core will be. */
		FIELD,
		/** The passphrase is set: the outer ring is closed. */
		RING,
		/** There is an identity: the core is lit. */
		CORE,
		/** The name, under the core. */
		NAME
	}

	private Stage stage = Stage.FIELD;
	private long since = Long.MIN_VALUE;
	private String name = "";
	private boolean small;
	LongSupplier clock = System::currentTimeMillis;
	BooleanSupplier moving = () -> Motion.get() == Motion.FULL;

	public FirstRunOrbit() {
		setOpaque(false);
		updateName();
	}

	/**
	 * Moves to {@code next}. A step forward draws its mark in over a quarter
	 * second; a step back shows the earlier state straight away.
	 */
	public void setStage(Stage next) {
		if (next == null || next == stage) return;
		boolean forward = next.ordinal() > stage.ordinal();
		stage = next;
		since = (forward && moving.getAsBoolean()) ? clock.getAsLong() : Long.MIN_VALUE;
		updateName();
		repaint();
		OrbitClock.poke(this);
	}

	public Stage stage() {
		return stage;
	}

	/** The name typed so far: shown under the core from the Name step on, live. */
	public void setName(String typed) {
		String n = (typed == null) ? "" : typed.strip();
		if (n.equals(name)) return;
		name = n;
		updateName();
		if (stage == Stage.NAME) repaint();
	}

	/** The name as the orbit shows it, or "" before the Name step. */
	public String shownName() {
		return (stage == Stage.NAME) ? name : "";
	}

	/** Smaller, for Welcome, where it sits under the character. */
	public void setSmall(boolean small) {
		if (this.small == small) return;
		this.small = small;
		revalidate();
		repaint();
	}

	/** How far the newest mark is drawn, 0 to 1, eased out. */
	double drawn() {
		if (since == Long.MIN_VALUE) return 1;
		double u = (clock.getAsLong() - since) / (double) DRAW_MS;
		if (u >= 1) {
			since = Long.MIN_VALUE;
			return 1;
		}
		u = Math.max(0, u);
		return 1 - (1 - u) * (1 - u) * (1 - u);
	}

	/** Frames a second while a mark is drawing in, else none. */
	int fps() {
		return (since != Long.MIN_VALUE && moving.getAsBoolean() && clock.getAsLong() - since < DRAW_MS) ? 30 : 0;
	}

	@Override
	public void addNotify() {
		super.addNotify();
		OrbitClock.follow(this, this::fps, true);
	}

	@Override
	public void removeNotify() {
		OrbitClock.follow(this, this::fps, false);
		super.removeNotify();
	}

	private void updateName() {
		String s = switch (stage) {
			case FIELD -> "Your orbit, empty for now: Tau's place is marked.";
			case RING -> "Your orbit: the ring is closed, so what's yours is locked to you.";
			case CORE -> "Your orbit: the ring is closed and Tau's core is lit with your identity.";
			case NAME -> "Your orbit: Tau's core is lit" + (name.isEmpty() ? "." : ", named " + name + ".");
		};
		getAccessibleContext().setAccessibleName(s);
	}

	@Override
	public javax.accessibility.AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) accessibleContext = new AccessibleJComponent() {
			@Override
			public javax.accessibility.AccessibleRole getAccessibleRole() {
				return javax.accessibility.AccessibleRole.LABEL;
			}
		};
		return accessibleContext;
	}

	@Override
	public Dimension getPreferredSize() {
		return new Dimension(UIScale.scale(small ? SMALL_WIDTH : WIDTH), UIScale.scale(small ? SMALL_HEIGHT : HEIGHT));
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
	protected void paintComponent(Graphics g0) {
		Graphics2D g = (Graphics2D) g0.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g.scale(u, u);
			paint(g, Palette.fromTheme(), getWidth() / u, getHeight() / u, stage, drawn(), shownName());
		} finally {
			g.dispose();
		}
	}

	/**
	 * Draws the orbit at {@code stage}, its newest mark {@code drawn} of the
	 * way in (0 to 1), into {@code w} by {@code h} points.
	 */
	static void paint(Graphics2D g, Palette p, double w, double h, Stage stage, double drawn, String name) {
		OrbitPainter.hints(g);
		double k = w / WIDTH;
		RoundRectangle2D plate = new RoundRectangle2D.Double(0, 0, w, h, 14 * k, 14 * k);
		g.setColor(p.field());
		g.fill(plate);
		double cx = w / 2, cy = h * 0.44;
		g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), (float) (Math.max(w, h) * 0.7), new float[] { 0f, 1f },
			new java.awt.Color[] { p.field2(), p.field() }));
		g.fill(plate);
		g.setColor(p.ring());
		g.setStroke(new BasicStroke(1f));
		g.draw(plate);

		double R = w * 0.40, core = 17 * k;
		int at = stage.ordinal();
		// The outer ring: closing as the passphrase is set, whole after.
		if (at >= Stage.RING.ordinal()) {
			double sweep = (at == Stage.RING.ordinal()) ? 360 * drawn : 360;
			g.setColor(OrbitPainter.alpha(p.ink(), p.dark() ? 0.42f : 0.36f));
			g.setStroke(new BasicStroke((float) (1.4 * k), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.draw(new Arc2D.Double(cx - R, cy - R * TILT, 2 * R, 2 * R * TILT, 90, -sweep, Arc2D.OPEN));
		}
		// The core: a dashed place for it until there is an identity, then lit.
		double lit = (at < Stage.CORE.ordinal()) ? 0 : (at == Stage.CORE.ordinal()) ? drawn : 1;
		if (lit < 1) {
			g.setColor(OrbitPainter.alpha(p.muted(), (float) (1 - lit)));
			g.setStroke(OrbitPainter.dashes((float) (1.4 * k), (float) (3 * k), (float) (4 * k)));
			g.draw(new Ellipse2D.Double(cx - core, cy - core, 2 * core, 2 * core));
		}
		if (lit > 0) {
			java.awt.Composite was = g.getComposite();
			g.setComposite(java.awt.AlphaComposite.SrcOver.derive((float) lit));
			OrbitPainter.core(g, cx, cy, core * (0.7 + 0.3 * lit), p, Double.NaN, true);
			g.setComposite(was);
		}
		// The name, under the core, as it is typed.
		if (at == Stage.NAME.ordinal() && name != null && !name.isEmpty()) {
			g.setFont(OrbitPainter.nameFont().deriveFont((float) (13 * Math.max(0.85, k))));
			FontMetrics fm = g.getFontMetrics();
			String text = OrbitPainter.fit(name, fm, g, w - 24 * k);
			double tw = fm.getStringBounds(text, g).getWidth();
			g.setColor(OrbitPainter.alpha(p.ink(), (float) drawn));
			g.drawString(text, (float) (cx - tw / 2), (float) (cy + core + 8 * k + fm.getAscent()));
		}
	}
}
