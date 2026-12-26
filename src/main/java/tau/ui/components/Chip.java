package tau.ui.components;

import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import com.formdev.flatlaf.ui.FlatEmptyBorder;
import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.shell.Keys;

/**
 * A word or two on its tone's faint ground, rounded at the ends, with an
 * optional icon: how often an event repeats, that a view is a preview. Small
 * type; the text is shown literally.
 */
@SuppressWarnings("serial")
public class Chip extends StatusLabel {

	/** {@code icon}: a {@link Lucide} name, or null for none. */
	public Chip(String text, String icon, Tone tone) {
		super(text, icon, tone, 12);
		Styles.classes(this, Styles.SMALL);
		setIconTextGap(4);
		setBorder(new FlatEmptyBorder(2, (icon != null) ? 8 : 9, 2, 9));
		setOpaque(false);
	}

	/** An accent chip without an icon. */
	public Chip(String text) {
		this(text, null, Tone.ACCENT);
	}

	/** Makes the chip a way in: a click, or Enter or Space, runs {@code action}. */
	public Chip onPress(Runnable action) {
		setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				action.run();
			}
		});
		Keys.onPress(this, action);
		return this;
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			g2.setColor(tone().tint());
			g2.fill(FlatUIUtils.createComponentRectangle(0, 0, getWidth(), getHeight(), getHeight()));
			if (KeyFocus.shows(this)) {
				g2.setColor(KeyFocus.ring());
				FlatUIUtils.paintOutline(g2, 0, 0, getWidth(), getHeight(), UIScale.scale(1.5f), getHeight());
			}
		} finally {
			g2.dispose();
		}
		super.paintComponent(g);
	}
}
