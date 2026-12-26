package tau.ui.components;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleRole;
import javax.swing.SwingUtilities;

import net.miginfocom.swing.MigLayout;
import tau.ui.shell.Keys;

/**
 * One figure on a {@link Card}: a {@link Badge} for what it counts, a caption,
 * the figure itself and a line of detail — "Next up · In 5 minutes · Morning
 * check-in". Tiles sit side by side in a summary strip; one that leads to the
 * thing it counts is {@linkplain #onPress pressable}.
 */
@SuppressWarnings("serial")
public final class StatTile extends Card {

	private final String said;
	private boolean pressable;

	/** {@code detail}: a line under the figure, or null for none (the tile keeps its height). */
	public StatTile(String icon, Tone tone, String caption, String value, String detail) {
		super(12);
		said = caption + ": " + value + ((detail == null || detail.isBlank()) ? "" : ", " + detail);
		setLayout(new MigLayout("insets 12 14 12 14, wrap 2, gapy 1", "[]12[grow,fill]", ""));
		add(new Badge(icon, tone, 29), "spany 3, aligny center");
		add(Labels.small(caption), "wmin 0");
		add(Labels.lead(value), "wmin 0");
		add(Labels.small((detail == null || detail.isBlank()) ? " " : detail), "wmin 0");
	}

	private static final int GAP = 12;
	/** The least width, in pixels before scaling, at which a tile's words are read in full. */
	private static final int NARROWEST = 200;

	/** Tiles side by side at one width: what a page amounts to, before anything on it is read. */
	public static javax.swing.JComponent row(StatTile... tiles) {
		javax.swing.JPanel p = new javax.swing.JPanel(new java.awt.GridLayout(1, tiles.length, GAP, GAP));
		p.setOpaque(false);
		for (StatTile t : tiles) p.add(t);
		// Too narrow for every tile to be read side by side: one above another.
		p.addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentResized(java.awt.event.ComponentEvent e) {
				int columns = (p.getWidth() < tiles.length * com.formdev.flatlaf.util.UIScale.scale(NARROWEST)) ? 1 : tiles.length;
				java.awt.GridLayout grid = (java.awt.GridLayout) p.getLayout();
				if (grid.getColumns() == columns) return;
				p.setLayout(new java.awt.GridLayout(0, columns, GAP, GAP));
				p.revalidate();
			}
		});
		return p;
	}

	/**
	 * Makes the tile a way in to what it counts: a press runs {@code action},
	 * the pointer turns to a hand over it and an accent edge shows while it is
	 * there. {@code tooltip} says where it goes.
	 */
	public StatTile onPress(String tooltip, Runnable action) {
		setToolTipText(tooltip);
		setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		addMouseListener(new MouseAdapter() {
			@Override
			public void mouseEntered(MouseEvent e) {
				outline(() -> Theme.fade(Theme.accent(), 0.45f));
			}

			@Override
			public void mouseExited(MouseEvent e) {
				if (!contains(e.getPoint())) outline((Color) null);
			}

			@Override
			public void mousePressed(MouseEvent e) {
				if (SwingUtilities.isLeftMouseButton(e)) action.run();
			}
		});
		pressable = true;
		Keys.onPress(this, action);
		return this;
	}

	@Override
	protected Color outline() {
		return KeyFocus.shows(this) ? KeyFocus.ring() : super.outline();
	}

	/** A button when it is a way in, saying its caption, figure and detail. */
	@Override
	public AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) {
			accessibleContext = new AccessibleJPanel() {
				@Override
				public AccessibleRole getAccessibleRole() {
					return pressable ? AccessibleRole.PUSH_BUTTON : super.getAccessibleRole();
				}

				@Override
				public String getAccessibleName() {
					String name = super.getAccessibleName();
					return (name == null) ? said : name;
				}
			};
		}
		return accessibleContext;
	}
}
