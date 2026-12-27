package tau.ui.shell;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;

import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Labels;
import tau.ui.components.Styles;
import tau.ui.components.Theme;

/**
 * The status slot at the foot of the sidebar: there only while decisions wait
 * for the owner, and gone, space and all, when none do. It is the τ glyph with
 * an amber dot on a card, saying "Waiting on you" beside it. The count rides in
 * the tooltip and the accessible name ("Waiting on you · 1 decision");
 * collapsed, the words move there too. With character art, the 32 px character
 * stands in for the glyph, its hands clasped as for anything waiting on the
 * owner, except while a quiet screen is open ({@link #setQuietScreenOpen}): the
 * Record, the Vault, the Constellation or Rooms.
 */
@SuppressWarnings("serial")
public final class StatusSlot extends JPanel {

	/** Clear space around the card, part of the slot so that it goes when the slot does. */
	private static final Insets MARGIN = new Insets(6, 8, 8, 8);

	private static final String WAITING_WORDS = "Waiting on you";

	private final Glyph glyph = new Glyph();
	/** The character at 32 px, when there is art for it: it only crossfades and blinks. */
	private final tau.ui.character.CharacterView figure;
	private boolean showingFigure;
	private final JLabel label = Labels.small("");
	private int waiting;
	private boolean collapsed;
	private boolean quietScreenOpen;

	public StatusSlot() {
		this(tau.ui.character.CharacterArt.get());
	}

	/** With {@code art} for the character, or {@link tau.ui.character.CharacterArt#NONE} for the glyph alone. */
	StatusSlot(tau.ui.character.CharacterArt art) {
		super(new BorderLayout(UIScale.scale(8), 0));
		figure = art.present() ? tau.ui.character.CharacterView.withArt(32, art) : null;
		setOpaque(false);
		setBorder(BorderFactory.createEmptyBorder(MARGIN.top + 6, MARGIN.left + 8, MARGIN.bottom + 6, MARGIN.right + 8));
		Styles.classes(label, Styles.SMALL, Styles.STRONG);
		add(glyph, BorderLayout.WEST);
		add(label, BorderLayout.CENTER);
		update();
	}

	/** How many decisions wait for the owner; none hides the slot. */
	public void setWaiting(int count) {
		waiting = Math.max(0, count);
		update();
	}

	/** The words the slot shows, or carries as its tooltip when collapsed; null while nothing waits and it is hidden. */
	public String text() {
		return (waiting > 0) ? WAITING_WORDS + " · " + waiting + (waiting == 1 ? " decision" : " decisions") : null;
	}

	public void setCollapsed(boolean collapsed) {
		this.collapsed = collapsed;
		update();
	}

	/** A quiet screen is open: the slot shows the glyph alone. */
	public void setQuietScreenOpen(boolean open) {
		quietScreenOpen = open;
		update();
	}

	public boolean quietScreenOpen() {
		return quietScreenOpen;
	}

	/**
	 * Whether the slot shows anything beyond the τ glyph and its words: the
	 * character, at 32 px, when there is art for it, the slot is open, and no
	 * quiet screen is. Collapsed (below 32 px of room) it is the glyph alone.
	 */
	public boolean showsMoreThanGlyph() {
		return showingFigure;
	}

	private void update() {
		String t = text();
		// The words on the card; the count rides in the tooltip and the accessible name.
		boolean words = t != null && !collapsed;
		label.setText(words ? WAITING_WORDS : null);
		label.setVisible(words);
		boolean show = figure != null && !collapsed && !quietScreenOpen;
		java.awt.Component want = show ? figure : glyph;
		java.awt.Component now = ((BorderLayout) getLayout()).getLayoutComponent(BorderLayout.WEST);
		if (now != want) {
			if (now != null) remove(now);
			add(want, BorderLayout.WEST);
		}
		showingFigure = show;
		setToolTipText((t != null) ? APP_NAME + ": " + t : null);
		getAccessibleContext().setAccessibleName((t != null) ? APP_NAME + " is " + t.toLowerCase(java.util.Locale.ROOT) : APP_NAME);
		setVisible(waiting > 0);
		// At rest while hidden, so each time it comes back the beat begins afresh.
		if (figure != null) figure.setBeat((waiting > 0) ? tau.ui.character.Presence.Beat.WAITING : tau.ui.character.Presence.Beat.IDLE);
		revalidate();
		repaint();
	}

	@Override
	public Dimension getMaximumSize() {
		return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			g2.setColor(Theme.card());
			g2.fill(FlatUIUtils.createComponentRectangle(MARGIN.left, MARGIN.top,
				getWidth() - MARGIN.left - MARGIN.right, getHeight() - MARGIN.top - MARGIN.bottom, UIScale.scale(20f)));
		} finally {
			g2.dispose();
		}
		super.paintComponent(g);
	}

	/**
	 * The τ glyph, 28 px: navy on a light tile in Light, the glyph on its own
	 * in Dark. Plain type, never the logo's gradient. The waiting state adds
	 * the amber dot, which the label always names too.
	 */
	private final class Glyph extends JComponent {
		@Override
		public Dimension getPreferredSize() {
			int s = UIScale.scale(28);
			return new Dimension(s, s);
		}

		@Override
		protected void paintComponent(Graphics g) {
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g2);
				int s = Math.min(getWidth(), getHeight());
				int y0 = (getHeight() - s) / 2;
				Color tile = Theme.isDark() ? Theme.chrome() : Theme.warmSurface();
				g2.setColor(tile);
				g2.fillRoundRect(0, y0, s, s, s / 2, s / 2);
				g2.setColor(Theme.foreground());
				g2.setFont(getFont().deriveFont(Font.BOLD, s * 0.62f));
				FontMetrics fm = g2.getFontMetrics();
				g2.drawString("τ", (s - fm.stringWidth("τ")) / 2f, y0 + (s + fm.getAscent() - fm.getDescent()) / 2f);
				if (waiting > 0) {
					int d = UIScale.scale(8);
					g2.setColor(Theme.yours());
					g2.fillOval(s - d, y0, d, d);
				}
			} finally {
				g2.dispose();
			}
		}
	}
}
