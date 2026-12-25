package tau.ui.components;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.util.function.Supplier;

import javax.swing.JPanel;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

/**
 * A rounded surface for content: a message bubble, an inbox card, a word chip,
 * the welcome panel. Fills with the theme's elevated {@linkplain Theme#surface
 * surface} unless told otherwise, and can carry a hairline outline. The arc and
 * outline scale with the UI like FlatLaf's own components.
 *
 * <p>A card on the theme's own surface reads as raised, not as a patch of
 * colour: it is lit from above, a shade lighter at the top than further
 * down, and carries a faint {@linkplain Theme#cardEdge edge} unless it is
 * given an outline of its own. A card with a fill of its own is painted as
 * given, since its text was chosen to read on that fill.
 *
 * <p>Colours are read when painting — override {@link #fill()} and
 * {@link #outline()} for a card whose look depends on its state.
 */
@SuppressWarnings("serial")
public class Card extends JPanel {

	/** The arc used by bubbles, cards and chips unless one is given. */
	public static final int ARC = 14;

	private final int arc;
	private Supplier<Color> fill;
	private Supplier<Color> outline;

	public Card() {
		this(ARC);
	}

	public Card(int arc) {
		this.arc = arc;
		setOpaque(false);
	}

	/** A fixed fill colour; null (the default) paints the theme's surface. */
	public Card fill(Color colour) {
		return fill(colour == null ? null : () -> colour);
	}

	/** A fill read when painting — a {@link Theme} accessor such as {@code Theme::accent} follows a theme change. */
	public Card fill(Supplier<Color> colour) {
		if (colour == fill) return this; // a renderer sets the same one cell after cell
		this.fill = colour;
		repaint();
		return this;
	}

	/** A hairline around the card; null (the default) for none. */
	public Card outline(Color colour) {
		return outline(colour == null ? null : () -> colour);
	}

	/** An outline read when painting, so it follows a theme change. */
	public Card outline(Supplier<Color> colour) {
		if (colour == outline) return this;
		this.outline = colour;
		repaint();
		return this;
	}

	protected Color fill() {
		return (fill != null) ? fill.get() : Theme.surface();
	}

	/** The outline given, or for a card on the theme's own surface its faint edge; none on a fill of its own. */
	protected Color outline() {
		if (outline != null) return outline.get();
		return (fill == null) ? Theme.cardEdge() : null;
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			float a = UIScale.scale((float) arc);
			int w = getWidth();
			int h = getHeight();
			Color f = fill();
			if (f != null) {
				// A fill of its own (the user's bubble, a tint) is painted as given: its text was chosen to read on it.
				if (fill == null) g2.setPaint(Theme.lit(f, h));
				else g2.setColor(f);
				g2.fill(FlatUIUtils.createComponentRectangle(0, 0, w, h, a));
			}
			Color o = outline();
			if (o != null) {
				g2.setColor(o);
				FlatUIUtils.paintOutline(g2, 0, 0, w, h, UIScale.scale(1f), a);
			}
		} finally {
			g2.dispose();
		}
		super.paintComponent(g);
	}
}
