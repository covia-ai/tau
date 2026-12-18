package tau.ui.components;

import java.awt.Dimension;
import java.util.List;

import javax.swing.JLabel;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;
import tau.ui.nav.Crumb;
import tau.ui.nav.Navigator;

/**
 * Where the owner is, from the window's {@link Navigator}: a link to each
 * level above, then the open page's name, reading from the left. The middle of
 * a deep place is behind an ellipsis, and a long name is cut short.
 */
@SuppressWarnings("serial")
public final class Breadcrumbs extends JPanel {

	/** The most levels shown above the open page: the first two, then the one it is in. */
	private static final int ABOVE = 3;

	private final Runnable follow = this::follow;
	private Navigator nav;

	public Breadcrumbs() {
		super(new MigLayout("insets 0, gap 4, aligny center", "", ""));
		setOpaque(false);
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
		removeAll();
		int levels = trail.size() - 1;
		for (int i = 0; i < levels; i++) {
			Crumb c = trail.get(i);
			if (levels <= ABOVE || i < ABOVE - 1 || i == levels - 1) level(c.name(), c);
			else if (i == levels - 2) level("…", c);
		}
		JLabel here = Labels.heading(trail.getLast().name());
		here.setToolTipText(nav.current().address());
		add(here, "wmin 0, shrinkprio 200"); // cut short before the levels above it are
		revalidate();
		repaint();
	}

	/** A level above, as a link: its name may be the owner's own, such as a folder's, so it is never markup. */
	private void level(String text, Crumb c) {
		PressButton link = Labels.plain(Buttons.quiet("", () -> nav.go(c.point())));
		link.setText(text);
		link.setToolTipText("To " + c.name());
		add(link, "wmin 0");
		add(Labels.icon(Lucide.icon("chevron-right", 12, Theme::muted)));
	}

	/** It gives way to whatever shares its line. */
	@Override
	public Dimension getMinimumSize() {
		return new Dimension(0, super.getMinimumSize().height);
	}
}
