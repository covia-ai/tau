package tau.ui.components;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;

/**
 * What a page is about, at its top: a plain mark on a tile, the thing's name,
 * and under it a quiet line saying where it is kept or what kind of thing it
 * is. Every page that shows one thing the owner has opened (a skill, a
 * directory) leads with this, so they all read alike. The name is shown
 * literally, never as HTML.
 */
@SuppressWarnings("serial")
public final class PageHeader extends JPanel {

	private final JLabel title;

	/** {@code under}: the quiet line, shown as an address when {@code technical}; {@code aside}: a chip at the far end, or null. */
	public PageHeader(String icon, String name, String under, boolean technical, JComponent aside) {
		super(new MigLayout("insets 0, fillx, gapy 2", "[]12[grow,fill][]", ""));
		setOpaque(false);
		add(new IconTile(icon, IconTile.Family.NEUTRAL, 40), "spany 2, aligny top");
		title = Labels.plain(Labels.title(name));
		add(title, "wmin 0");
		if (aside != null) add(aside, "aligny center");
		SelectableText line = new SelectableText(under).muted().small();
		add(technical ? line.mono() : line, "newline, skip 1, spanx 2, growx, wmin 0");
	}

	/** The name shown. */
	public String title() {
		return title.getText();
	}
}
