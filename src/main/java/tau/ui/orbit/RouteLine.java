package tau.ui.orbit;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.function.Function;

import javax.swing.JComponent;
import javax.swing.UIManager;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.OrbitMarks;
import tau.ui.components.Theme;
import tau.ui.peers.Colours;

/**
 * Where a request came from, drawn at the top of an open Inbox card: the
 * asker's node, a line, then your node (the accent with a τ), with the
 * asker's name below its node. The marks are the orbit strip's, so a request
 * reads as one more line in the same drawing. A line is dashed only when the
 * asker came through an access token, which a request does not record today.
 */
@SuppressWarnings("serial")
public final class RouteLine extends JComponent {

	static final int WIDTH = 260, HEIGHT = 44;

	private final Orbit.Node asker;
	private Function<Orbit.Node, Color> colours = n -> Colours.of(n.colourKey());

	public RouteLine(Orbit.Node asker) {
		this.asker = asker;
		setOpaque(false);
		setAlignmentX(LEFT_ALIGNMENT);
		setToolTipText("Asked by " + asker.spoken());
		getAccessibleContext().setAccessibleName("Asked by " + asker.spoken());
	}

	public Orbit.Node asker() {
		return asker;
	}

	public void setColours(Function<Orbit.Node, Color> colours) {
		if (colours != null) this.colours = colours;
		repaint();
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
		return getPreferredSize();
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			Color ground = groundBehind();
			float cy = UIScale.scale(14f);
			float ax = UIScale.scale(14f);
			float tx = getWidth() - UIScale.scale(16f);
			float nodeR = UIScale.scale(OrbitMarks.NODE / 2f), tauR = UIScale.scale(10f);
			OrbitMarks.link(g2, ax + nodeR + UIScale.scale(2f), cy, tx - tauR - UIScale.scale(2f), cy, 0f, asker.dashed());
			OrbitMarks.node(g2, ax, cy, OrbitMarks.NODE, colours.apply(asker), ground);
			OrbitMarks.tau(g2, tx, cy, 20f, ground);
			Font base = UIManager.getFont("Label.font");
			g2.setFont(((base != null) ? base : getFont()).deriveFont(Font.PLAIN, UIScale.scale(11f)));
			FontMetrics fm = g2.getFontMetrics();
			String name = asker.name();
			float room = getWidth() - UIScale.scale(48f);
			while (name.length() > 1 && fm.stringWidth(name) > room) name = name.substring(0, name.length() - 2) + "…";
			g2.setColor(Theme.muted());
			g2.drawString(name, Math.max(0f, ax - nodeR), cy + nodeR + UIScale.scale(4f) + fm.getAscent());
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
