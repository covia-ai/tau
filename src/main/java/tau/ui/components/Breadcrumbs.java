package tau.ui.components;

import static tau.Tau.APP_NAME;

import java.awt.Dimension;
import java.util.List;

import javax.swing.JPanel;

import com.formdev.flatlaf.util.UIScale;

import net.miginfocom.swing.MigLayout;
import tau.ui.nav.Crumb;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;

/**
 * Where the owner is, from the window's {@link Navigator}, as one path read
 * from the left: τ TAU, the root, which is Home, then a link to each level
 * down to the open page, all drawn alike. On Home it is τ TAU alone. The
 * middle of a deep place is behind an ellipsis, and where there is no room for
 * it all the open page's name is cut short first.
 */
@SuppressWarnings("serial")
public final class Breadcrumbs extends JPanel {

	/** The most levels shown above the open page: the first two, then the one it is in. */
	private static final int ABOVE = 3;

	private final Runnable follow = this::follow;
	private final MigLayout layout = new MigLayout("insets 0, gap 0, aligny center", "", "");
	private final Link root = new Link("τ  " + APP_NAME.toUpperCase(java.util.Locale.ROOT), () -> to(NavPoint.of(NavPoint.HOME)));
	private Navigator nav;

	public Breadcrumbs() {
		setLayout(layout);
		setOpaque(false);
		Styles.style(root, "font: bold +5; toolbar.margin: 2,6,2,6");
		root.setToolTipText("Home");
		root.getAccessibleContext().setAccessibleName(APP_NAME + ": Home");
		add(root);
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

	private void to(NavPoint point) {
		if (nav != null) nav.go(point);
	}

	private void follow() {
		List<Crumb> trail = nav.trail();
		// Home is the root, which τ TAU already names.
		if (!trail.isEmpty() && NavPoint.of(NavPoint.HOME).equals(trail.getFirst().point())) trail = trail.subList(1, trail.size());
		removeAll();
		add(root);
		// Room is found column by column, and the open page's name gives way first.
		StringBuilder columns = new StringBuilder("[]");
		int last = trail.size() - 1;
		for (int i = 0; i <= last; i++) {
			Crumb c = trail.get(i);
			if (last <= ABOVE || i < ABOVE - 1 || i >= last - 1) crumb(c.name(), c);
			else if (i == last - 2) crumb("…", c);
			else continue;
			columns.append((i == last) ? "[][shrinkprio 200]" : "[][]");
		}
		layout.setColumnConstraints(columns.toString());
		revalidate();
		repaint();
	}

	/**
	 * One step of the path after its chevron. The open page is drawn as the
	 * levels above it are, so going further in adds to the end of the line and
	 * changes nothing before it. A name may be the owner's own, such as a
	 * folder's, so it is never markup.
	 */
	private void crumb(String text, Crumb c) {
		add(Labels.icon(Lucide.icon("chevron-right", 12, Theme::muted)));
		Link link = new Link(text, () -> to(c.point()));
		Styles.style(link, "toolbar.margin: 4,4,4,4");
		link.setToolTipText(c.name());
		add(link, "wmin 0");
	}

	/** It gives way to whatever shares its line. */
	@Override
	public Dimension getMinimumSize() {
		return new Dimension(0, super.getMinimumSize().height);
	}

	/**
	 * A link with a little width to spare: on a scaled screen text draws wider
	 * than it was measured, and would be cut to "Jo…" with room all around it.
	 */
	private static final class Link extends PressButton {
		Link(String text, Runnable action) {
			super("");
			Labels.plain(this);
			setText(text);
			setHorizontalAlignment(LEADING); // the width to spare is all after the name
			onPress(action);
		}

		@Override
		public Dimension getPreferredSize() {
			Dimension d = super.getPreferredSize();
			return new Dimension(d.width + UIScale.scale(4) + d.width / 10, d.height);
		}
	}
}
