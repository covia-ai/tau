package tau.ui.components;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;

import javax.swing.JLabel;

import com.formdev.flatlaf.ui.FlatEmptyBorder;
import com.formdev.flatlaf.ui.FlatUIUtils;

/**
 * Text in a {@link Tone}, with an optional icon before it in the same tone:
 * how a run went, whether a bot is connected. The colour is read when
 * painting, so it follows a theme change and a change of tone. Shows its text
 * literally, like every {@link Labels} label.
 */
@SuppressWarnings("serial")
public class StatusLabel extends JLabel {

	private Tone tone;
	private boolean pill;

	/** {@code icon}: a {@link Lucide} name, or null for none. */
	public StatusLabel(String text, String icon, Tone tone) {
		this(text, icon, tone, 14);
	}

	StatusLabel(String text, String icon, Tone tone, int iconSize) {
		super(text);
		Labels.plain(this);
		this.tone = tone;
		if (icon != null) setIcon(Lucide.icon(icon, iconSize, () -> this.tone.colour()));
		setIconTextGap(6);
	}

	public Tone tone() {
		return tone;
	}

	/** Moves the label to another tone, its icon with it. */
	public StatusLabel tone(Tone tone) {
		this.tone = tone;
		repaint();
		return this;
	}

	/**
	 * Sets the status on its tone's faint ground, rounded at the ends, so it
	 * reads as a status at a glance down a list and not as one more line of text.
	 */
	public StatusLabel pill() {
		pill = true;
		setBorder(new FlatEmptyBorder(3, 9, 3, 10));
		setOpaque(false);
		return this;
	}

	@Override
	protected void paintComponent(Graphics g) {
		if (pill && tone != null) {
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g2);
				g2.setColor(tone.tint());
				g2.fill(FlatUIUtils.createComponentRectangle(0, 0, getWidth(), getHeight(), getHeight()));
			} finally {
				g2.dispose();
			}
		}
		super.paintComponent(g);
	}

	@Override
	public Color getForeground() {
		// Null only while JLabel's constructor installs the defaults.
		return (tone != null) ? tone.colour() : super.getForeground();
	}
}
