package tau.ui.settings;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;
import java.util.function.Supplier;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.LAF;
import tau.ui.components.Labels;
import tau.ui.components.PressButton;
import tau.ui.components.Theme;

/**
 * One of Tau's own themes, as a small picture of the window in it over its
 * name. The one in use has the accent's edge round it and says so.
 */
@SuppressWarnings("serial")
final class ThemeTile extends PressButton {

	/**
	 * What the picture is painted in: a look's own colours, which are only
	 * loaded for the look in use, so they are kept here too and a test holds
	 * them to that look's properties.
	 */
	record Colours(Color sidebar, Color content, Color text, Color muted, Color line) {
	}

	static final Colours DARK = new Colours(new Color(0x0A0E1A), new Color(0x0E1322), new Color(0xEEF3FB),
		new Color(0x9EAAC2), new Color(0x26304E));
	static final Colours LIGHT = new Colours(new Color(0xFDF6E7), new Color(0xFFFFFF), new Color(0x1E2642),
		new Color(0x5A6072), new Color(0xE5E5E9));

	private static final int PICTURE_WIDTH = 168;
	private static final int PICTURE_HEIGHT = 76;
	private static final int ARC = 10;

	final LAF.Choice theme;
	private final JLabel use = Labels.small(" ");

	/** {@code accent}: the accent in use, read when painting. */
	ThemeTile(LAF.Choice theme, Supplier<Color> accent, Runnable choose) {
		super("");
		this.theme = theme;
		setLayout(new BorderLayout(0, UIScale.scale(6)));
		setMargin(new Insets(8, 8, 8, 8));
		add(new Picture(theme.dark() ? DARK : LIGHT, accent), BorderLayout.CENTER);
		JPanel words = new JPanel(new BorderLayout(UIScale.scale(8), 0));
		words.setOpaque(false);
		words.add(Labels.text(theme.name()), BorderLayout.CENTER);
		words.add(use, BorderLayout.EAST);
		add(words, BorderLayout.SOUTH);
		setInUse(false);
		onPress(choose);
	}

	/** Whether this theme is the one in use. */
	void setInUse(boolean inUse) {
		setSelected(inUse);
		use.setText(inUse ? "In use" : " ");
		getAccessibleContext().setAccessibleName(theme.name() + (inUse ? ", in use" : ""));
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			float w = UIScale.scale(isSelected() ? 2f : 1f);
			float arc = UIScale.scale((float) ARC);
			g2.setStroke(new BasicStroke(w));
			g2.setColor(isSelected() ? Theme.accentEdge() : Theme.cardEdge());
			g2.draw(new RoundRectangle2D.Float(w / 2, w / 2, getWidth() - w, getHeight() - w, arc, arc));
		} finally {
			g2.dispose();
		}
	}

	/** The window in miniature: the sidebar with a place open, some text, and the one filled button. */
	private static final class Picture extends JComponent {
		private final Colours c;
		private final Supplier<Color> accent;

		Picture(Colours c, Supplier<Color> accent) {
			this.c = c;
			this.accent = accent;
		}

		@Override
		public Dimension getPreferredSize() {
			return new Dimension(UIScale.scale(PICTURE_WIDTH), UIScale.scale(PICTURE_HEIGHT));
		}

		@Override
		public Dimension getMinimumSize() {
			return new Dimension(0, UIScale.scale(PICTURE_HEIGHT));
		}

		@Override
		protected void paintComponent(Graphics g) {
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g2);
				int w = getWidth();
				int h = getHeight();
				float arc = UIScale.scale(6f);
				Shape window = new RoundRectangle2D.Float(0, 0, w - 1, h - 1, arc, arc);
				Shape clip = g2.getClip();
				g2.clip(window);
				int side = w / 4;
				fill(g2, c.content(), 0, 0, w, h, 0);
				fill(g2, c.sidebar(), 0, 0, side, h, 0);
				int u = UIScale.scale(6);
				for (int i = 0; i < 4; i++) {
					fill(g2, i == 1 ? c.text() : c.muted(), 2 * u, 2 * u + i * 2 * u, side - 3 * u, u / 2, u / 2);
				}
				fill(g2, accent.get(), u / 2, 2 * u + 2 * u - u / 2, u / 2, u + u / 2, u / 2);
				int x = side + 2 * u;
				int room = w - x - 2 * u;
				fill(g2, c.text(), x, 2 * u, room * 2 / 5, u * 2 / 3, u / 2);
				fill(g2, c.muted(), x, 4 * u, room, u / 2, u / 2);
				fill(g2, c.muted(), x, 5 * u + u / 2, room * 4 / 5, u / 2, u / 2);
				fill(g2, accent.get(), w - 2 * u - 5 * u, h - 4 * u, 5 * u, 2 * u, 2 * u);
				g2.setClip(clip);
				g2.setColor(c.line());
				g2.draw(window);
			} finally {
				g2.dispose();
			}
		}

		private static void fill(Graphics2D g, Color colour, int x, int y, int w, int h, int arc) {
			g.setColor(colour);
			g.fillRoundRect(x, y, w, h, arc, arc);
		}
	}
}
