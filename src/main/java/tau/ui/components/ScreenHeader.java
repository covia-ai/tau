package tau.ui.components;

import java.util.List;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;
import tau.ui.nav.Crumb;
import tau.ui.nav.Navigator;

/**
 * The bar along the top of a screen: Back, then where this is, then anything
 * that qualifies it (a {@link Chip}: whose skills these are, that the map is a
 * preview), and the screen's own actions at the right, ruled off from the
 * content below. Where this is reads as breadcrumbs from the window's
 * {@link Navigator}: the open page as the title, after a link to each level
 * above it, with the middle of a deep place behind an ellipsis. Outside a
 * window it is the title alone.
 */
@SuppressWarnings("serial")
public final class ScreenHeader extends JPanel {

	/** The most levels shown above the open page: the first two, then the one it is in. */
	private static final int ABOVE = 3;

	private final JLabel title;
	/** The levels above the open page, each a link followed by a chevron. */
	private final JPanel above = new JPanel(new MigLayout("insets 0, gap 4, aligny center", "", ""));
	private final Runnable follow = this::follow;
	private Navigator nav;
	private boolean anyAction;

	public ScreenHeader(String title) {
		// The row is never shorter than an icon button, so a header with no
		// actions stands as tall as one with them.
		super(new MigLayout("insets 10 20 10 14, fillx, gapx 10, aligny center, hidemode 3", "", "[32::]"));
		setOpaque(false);
		setBorder(Borders.hairline(false, false, true, false));
		this.title = Labels.section(title);
		above.setOpaque(false);
		above.setVisible(false);
		add(new BackButton(), "gapright 4");
		// A long name is cut short before the levels above it are, and both before the actions.
		add(above, "gapright 0, wmin 0");
		add(this.title, "wmin 0, shrinkprio 200");
	}

	@Override
	public void addNotify() {
		super.addNotify();
		nav = Navigator.of(this);
		if (nav != null) {
			nav.addListener(follow);
			follow();
		}
	}

	@Override
	public void removeNotify() {
		if (nav != null) nav.removeListener(follow);
		nav = null;
		super.removeNotify();
	}

	private void follow() {
		List<Crumb> trail = nav.trail();
		above.removeAll();
		int levels = trail.size() - 1;
		for (int i = 0; i < levels; i++) {
			Crumb c = trail.get(i);
			if (levels <= ABOVE || i < ABOVE - 1 || i == levels - 1) level(c.name(), c);
			else if (i == levels - 2) level("…", c);
		}
		above.setVisible(trail.size() > 1);
		title.setText(trail.getLast().name());
		revalidate();
		repaint();
	}

	/** A level above, as a link: its name may be the owner's own, such as a folder's, so it is never markup. */
	private void level(String text, Crumb c) {
		PressButton link = Labels.plain(Buttons.quiet("", () -> nav.go(c.point())));
		link.setText(text);
		link.setToolTipText("To " + c.name());
		above.add(link);
		above.add(Labels.icon(Lucide.icon("chevron-right", 12, Theme::muted)));
	}

	/** Something beside the title that qualifies it, such as a chip. Add these before the actions. */
	public ScreenHeader detail(JComponent c) {
		add(c);
		return this;
	}

	/** One of the screen's actions, at the right, after those added before it. */
	public ScreenHeader action(JComponent c) {
		add(c, anyAction ? "gapx 2" : "gapx push");
		anyAction = true;
		return this;
	}

	/** An action that starts a new group, set a little apart from the one before. */
	public ScreenHeader group(JComponent c) {
		add(c, anyAction ? "gapx 12" : "gapx push");
		anyAction = true;
		return this;
	}
}
