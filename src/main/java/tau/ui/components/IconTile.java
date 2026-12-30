package tau.ui.components;

import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;

import javax.swing.Icon;
import javax.swing.JLabel;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

/**
 * One concept, one Lucide icon: the house pattern for a screen, a settings
 * page, or a kind of thing. The icon is plain, in the text colour, never
 * tinted by its concept. From {@value #RAISED_FROM} px up (32 px in lists,
 * 40 px in headers) it stands on a small raised tile, the same for every
 * concept, so a row of them reads as a row of things and not as a column of
 * text; smaller, beside a navigation label, it is the icon alone. The icon
 * takes 18 px of 32. Colours are read when painting, so both follow a theme
 * change.
 */
@SuppressWarnings("serial")
public final class IconTile extends JLabel {

	/**
	 * The groups the concepts fall into. Kept as a name for each concept's
	 * kind; every group paints its icon in the text colour, so an icon is
	 * never coloured by its concept.
	 */
	public enum Family {
		PRIMARY, CERULEAN, VIOLET, INDIGO, NAVY, AMBER, NEUTRAL;

		/** The icon's colour: the text colour, whatever the group. */
		public Color colour() {
			return Theme.foreground();
		}
	}

	/** The concepts with a fixed icon and family, the same everywhere in the app. */
	public enum Concept {
		HOME("house", Family.PRIMARY),
		AGENT("user-round", Family.PRIMARY),
		// Agents never get a face, so Agents is a network.
		AGENTS("network", Family.PRIMARY),
		FILES("hard-drive", Family.PRIMARY),
		CHATS("message-square-text", Family.CERULEAN),
		INBOX("inbox", Family.CERULEAN),
		CONSTELLATION("orbit", Family.CERULEAN),
		INTEGRATIONS("plug", Family.CERULEAN),
		CONNECTED("cable", Family.CERULEAN),
		VENUE("building-2", Family.CERULEAN),
		FEED("rss", Family.CERULEAN),
		SKILLS("book-open-check", Family.VIOLET),
		MODEL("cpu", Family.VIOLET),
		CAPABILITY("badge-check", Family.VIOLET),
		INSTRUCTIONS("pen-line", Family.VIOLET),
		KNOWS("notebook-text", Family.VIOLET),
		TOOLS("wrench", Family.VIOLET),
		ADDRESS("globe", Family.CERULEAN),
		JOBS("scroll-text", Family.NAVY),
		RECORD("file-check", Family.NAVY),
		SCHEDULE("calendar-clock", Family.NAVY),
		SECRETS("key-round", Family.AMBER),
		VAULT("lock", Family.AMBER),
		ACCESS("ticket", Family.AMBER),
		TREASURY("credit-card", Family.AMBER),
		PLAN("wallet", Family.NEUTRAL),
		IDENTITY("fingerprint", Family.NEUTRAL),
		VERIFIED("user-check", Family.NEUTRAL),
		SETTINGS("settings", Family.NEUTRAL);

		public final String icon;
		public final Family family;

		Concept(String icon, Family family) {
			this.icon = icon;
			this.family = family;
		}
	}

	/** The size, unscaled, from which the icon stands on a tile. */
	static final int RAISED_FROM = 28;
	private static final int ARC = 9;

	private final int size;
	private final Family family;

	public IconTile(Concept concept, int size) {
		this(concept.icon, concept.family, size);
	}

	/** {@code icon}: a {@link Lucide} name. */
	public IconTile(String icon, Family family, int size) {
		super(Lucide.icon(icon, Math.round(size * 18 / 32f), family::colour), CENTER);
		this.size = size;
		this.family = family;
		setOpaque(false);
	}

	/** Changes the icon the tile shows: for a list's one tile, which paints every row. */
	public void show(String icon) {
		setIcon(Lucide.icon(icon, Math.round(size * 18 / 32f), family::colour));
	}

	/** The tile as an {@link Icon}, for a button or a list row that takes one beside its text. */
	public Icon asIcon() {
		Icon glyph = getIcon();
		return new Icon() {
			@Override
			public void paintIcon(Component c, Graphics g, int x, int y) {
				glyph.paintIcon(c, g, x + (getIconWidth() - glyph.getIconWidth()) / 2,
					y + (getIconHeight() - glyph.getIconHeight()) / 2);
			}

			@Override
			public int getIconWidth() {
				return UIScale.scale(size);
			}

			@Override
			public int getIconHeight() {
				return getIconWidth();
			}
		};
	}

	/** True when this tile paints its raised ground: a tile of list or header size. */
	boolean raised() {
		return size >= RAISED_FROM;
	}

	@Override
	protected void paintComponent(Graphics g) {
		if (raised()) {
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g2);
				int w = getWidth();
				int h = getHeight();
				float arc = UIScale.scale((float) ARC);
				// A step off whatever it stands on, panel or card: the text colour, faintly, lit from above.
				g2.setPaint(new java.awt.GradientPaint(0, 0, Theme.fade(Theme.foreground(), 0.11f), 0, h,
					Theme.fade(Theme.foreground(), 0.05f)));
				g2.fill(FlatUIUtils.createComponentRectangle(0, 0, w, h, arc));
				g2.setColor(Theme.fade(Theme.foreground(), 0.12f));
				FlatUIUtils.paintOutline(g2, 0, 0, w, h, UIScale.scale(1f), arc);
			} finally {
				g2.dispose();
			}
		}
		super.paintComponent(g);
	}

	@Override
	public Dimension getPreferredSize() {
		int s = UIScale.scale(size);
		return new Dimension(s, s);
	}

	@Override
	public Dimension getMinimumSize() {
		return getPreferredSize();
	}

	@Override
	public Dimension getMaximumSize() {
		return getPreferredSize();
	}
}
