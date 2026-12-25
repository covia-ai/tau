package tau.ui.components;

import java.awt.Insets;

import javax.swing.JLabel;

import net.miginfocom.swing.MigLayout;

/**
 * A row that opens what it names: a plain mark on a tile, the thing's name
 * over one line about it, a few figures at the far end, and a chevron. A
 * press anywhere on it runs its action. The name and the line are shown
 * literally, never as HTML, and a line too long for the row is cut short:
 * the page it opens has it in full.
 */
@SuppressWarnings("serial")
public final class OpenRow extends PressButton {

	/**
	 * @param line   one line about the thing, or blank
	 * @param figure a few words at the far end, such as "3 tools", or null
	 * @param quiet  the name muted, for something that is named and not there
	 */
	public OpenRow(String icon, String name, String line, String figure, boolean quiet, Runnable open) {
		super("");
		setLayout(new MigLayout("insets 0, fillx, gapy 0", "[]10[grow,fill]12[]8[]", ""));
		setMargin(new Insets(6, 8, 6, 8));
		add(new IconTile(icon, IconTile.Family.NEUTRAL, 28), "spany 2, aligny center");
		JLabel title = Labels.plain(Labels.heading(name));
		if (quiet) Styles.classes(title, Styles.MUTED);
		add(title, "wmin 0");
		add(Labels.small((figure == null) ? "" : figure, Styles.MUTED), "spany 2, aligny center");
		add(Labels.icon(Lucide.icon("chevron-right", 14, Theme::muted)), "spany 2, aligny center, wrap");
		String about = (line == null) ? "" : line.replace('\n', ' ').strip();
		add(Labels.plain(Labels.small(about.isEmpty() ? " " : about, Styles.MUTED)), "wmin 0");
		listRow();
		onPress(open);
		getAccessibleContext().setAccessibleName(name);
	}
}
