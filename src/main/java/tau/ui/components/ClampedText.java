package tau.ui.components;

import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;

/**
 * A run of {@link SelectableText} that shows its first few lines and a
 * <em>Show more</em> link, for text that can run long and is rarely read in
 * full (an outside server's description of each of its tools, say). The link
 * appears only when the text wraps to more lines than are shown at the width
 * it is given, and reads <em>Show less</em> once opened. The whole text is
 * always there for selection, copying and screen readers.
 */
@SuppressWarnings("serial")
public final class ClampedText extends JPanel {

	/** The link's words, closed and open. */
	public static final String MORE = "Show more", LESS = "Show less";

	private final int lines;
	private final SelectableText text;
	private final PressButton toggle;
	private final JPanel toggleRow;
	private boolean open;

	/** {@code text} shown in {@code lines} lines until opened. */
	public ClampedText(SelectableText text, int lines) {
		super(new MigLayout("insets 0, fillx, wrap 1, gapy 0", "[grow,fill]", "[]"));
		setOpaque(false);
		this.lines = Math.max(1, lines);
		this.text = text.clampLines(this.lines);
		this.toggle = Buttons.inlineQuiet(MORE, this::flip);
		add(text, "growx, wmin 0, w 10::");
		// In a row of its own, sized to its words as card links are, so it is
		// never measured while hidden and drawn cut short.
		this.toggleRow = Buttons.linkRow(java.util.List.of(toggle));
		add(toggleRow, Buttons.flush(toggle) + ", growx 0, hidemode 3");
		toggleRow.setVisible(false);
	}

	/** Whether the whole text is shown. */
	public boolean isOpen() {
		return open;
	}

	/** Whether the text runs past the lines shown at its current width, so the link is offered. */
	public boolean clamps() {
		return toggleRow.isVisible();
	}

	/** The link, for tests and keyboard order. */
	PressButton toggle() {
		return toggle;
	}

	/** Opens or closes the text, as the link does. */
	public void flip() {
		open = !open;
		toggle.setText(open ? LESS : MORE);
		text.clampLines(open ? 0 : lines);
		revalidate();
		repaint();
	}

	@Override
	public void doLayout() {
		super.doLayout();
		// Only once the text has a width can it tell how many lines it wraps to.
		boolean longer = text.fullHeight() > text.linesHeight(lines) + 1;
		if (longer != toggleRow.isVisible()) {
			toggleRow.setVisible(longer);
			revalidate();
		}
	}
}
