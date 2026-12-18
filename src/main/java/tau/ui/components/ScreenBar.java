package tau.ui.components;

import java.awt.Component;
import java.awt.Dimension;

import javax.swing.Box;
import javax.swing.JComponent;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;

/**
 * The bar a screen has when it has something to put in one: what qualifies
 * the screen at the left (a {@link Chip}: whose skills these are, that the map
 * is a preview), and its own actions at the right, ruled off from the content
 * below. Which screen it is, the window's top line says ({@link Breadcrumbs}).
 * With nothing in it on view it takes no room.
 */
@SuppressWarnings("serial")
public final class ScreenBar extends JPanel {

	private boolean anyAction;

	public ScreenBar() {
		// The row is never shorter than an icon button, so a bar with a chip alone stands as tall as one with actions.
		super(new MigLayout("insets 8 16 8 14, gapx 10, aligny center, hidemode 3", "", "[32::]"));
		setOpaque(false);
		setBorder(Borders.hairline(false, false, true, false));
	}

	/** Something at the left that qualifies the screen, such as a chip. Add these before the actions. */
	public ScreenBar detail(JComponent c) {
		add(c);
		return this;
	}

	/** One of the screen's actions, at the right, after those added before it. */
	public ScreenBar action(JComponent c) {
		return action(c, "gapx 2");
	}

	/** An action that starts a new group, set a little apart from the one before. */
	public ScreenBar group(JComponent c) {
		return action(c, "gapx 12");
	}

	private ScreenBar action(JComponent c, String gap) {
		// The room between the details and the actions is all in one place, so each side keeps to its edge.
		if (!anyAction) add(Box.createGlue(), "growx, pushx, wmin 0");
		add(c, anyAction ? gap : "");
		anyAction = true;
		return this;
	}

	private boolean empty() {
		for (Component c : getComponents()) if (c.isVisible() && !(c instanceof Box.Filler)) return false;
		return true;
	}

	@Override
	public Dimension getPreferredSize() {
		return empty() ? new Dimension(0, 0) : super.getPreferredSize();
	}

	@Override
	public Dimension getMinimumSize() {
		return empty() ? new Dimension(0, 0) : super.getMinimumSize();
	}
}
