package tau.ui.components;

import java.awt.BorderLayout;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;

/**
 * One part of a page, on a card: a heading, beside it how many things the
 * part holds, and under it whatever is {@linkplain #row added}, one to a
 * line. What the heading means is on its tooltip, so the page itself stays
 * free of explanation.
 */
@SuppressWarnings("serial")
public final class Section extends Card {

	/** {@code tip}: what the heading means, or null; {@code count}: how many it holds, or a negative number to say nothing. */
	public Section(String heading, String tip, int count) {
		setLayout(new MigLayout("insets 12 14 12 14, fillx, wrap 1, gapy 6", "[grow,fill]", ""));
		JPanel top = new JPanel(new BorderLayout(8, 0));
		top.setOpaque(false);
		JLabel title = Labels.heading(heading);
		title.setToolTipText(tip);
		top.add(title, BorderLayout.WEST);
		if (count > 0) top.add(Labels.small(Integer.toString(count), Styles.MUTED), BorderLayout.EAST);
		add(top, "growx");
	}

	/** Adds {@code c} as the next line of this part. */
	public Section row(JComponent c) {
		add(c, "growx, wmin 0");
		return this;
	}

	/** A quiet line: what to say when the part holds nothing. */
	public Section note(String text) {
		return row(new SelectableText(text).muted().small());
	}
}
