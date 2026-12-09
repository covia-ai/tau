package tau.ui.components;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Stroke;
import java.awt.geom.Ellipse2D;
import java.awt.geom.QuadCurve2D;

import javax.swing.UIManager;

import com.formdev.flatlaf.util.UIScale;

/**
 * The marks Tau draws coordination with, shared by the sidebar's "With you"
 * rows, the orbit strip on Home and Rooms, the route line on Inbox cards and
 * the Agents ring map, so each reads the same everywhere: an agent is a small
 * node in its identity colour; Tau is a larger node in the accent with a τ on
 * it; a line from Tau to an agent is solid for your own agents and dashed (4
 * on, 4 off) for anything that came through an access token. Sizes are in
 * points before scaling; colours are read when painting.
 *
 * <p>Nodes carry a hairline ring moved to 3:1 on the ground behind them, so a
 * pale identity colour still shows as a boundary on a white card.
 */
public final class OrbitMarks {

	/** An agent's node on the strip and the route line: radius 7, so 14 points across. */
	public static final float NODE = 14;
	/** Tau's node on the strip: radius 12, so 24 points across. */
	public static final float TAU_NODE = 24;
	/** An agent's node in the sidebar's "With you" rows, 10 points across. */
	public static final float ROW_NODE = 10;

	private OrbitMarks() {
	}

	/** An agent's node: {@code diameter} points across, centred at ({@code cx}, {@code cy}) in device pixels. */
	public static void node(Graphics2D g, float cx, float cy, float diameter, Color fill, Color ground) {
		float d = UIScale.scale(diameter);
		Ellipse2D.Float disc = new Ellipse2D.Float(cx - d / 2, cy - d / 2, d, d);
		g.setColor(fill);
		g.fill(disc);
		if (Theme.contrast(fill, ground) < Theme.NON_TEXT_CONTRAST) {
			Stroke was = g.getStroke();
			g.setStroke(new BasicStroke(UIScale.scale(1f)));
			g.setColor(Theme.readableOn(fill, Theme.NON_TEXT_CONTRAST, ground));
			g.draw(disc);
			g.setStroke(was);
		}
	}

	/** Tau's node: the accent with a τ on it in the primary button's text colour. */
	public static void tau(Graphics2D g, float cx, float cy, float diameter, Color ground) {
		node(g, cx, cy, diameter, Theme.accent(), ground);
		float d = UIScale.scale(diameter);
		Font base = UIManager.getFont("Label.font");
		g.setFont(((base != null) ? base : g.getFont()).deriveFont(Font.BOLD, d * 0.62f));
		FontMetrics fm = g.getFontMetrics();
		g.setColor(Theme.primaryText());
		g.drawString("τ", cx - fm.stringWidth("τ") / 2f, cy + (fm.getAscent() - fm.getDescent()) / 2f);
	}

	/**
	 * A line from ({@code x1}, {@code y1}) to ({@code x2}, {@code y2}) bowed by
	 * {@code bend} device pixels (0 for straight; negative bows upwards), solid
	 * or dashed, in the accent edge.
	 */
	public static void link(Graphics2D g, float x1, float y1, float x2, float y2, float bend, boolean dashed) {
		float w = UIScale.scale(1.5f);
		float dash = UIScale.scale(4f);
		Stroke was = g.getStroke();
		g.setStroke(dashed ? new BasicStroke(w, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[] { dash, dash }, 0f)
			: new BasicStroke(w, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
		g.setColor(Theme.accentEdge());
		g.draw(new QuadCurve2D.Float(x1, y1, (x1 + x2) / 2f, (y1 + y2) / 2f + bend, x2, y2));
		g.setStroke(was);
	}
}
