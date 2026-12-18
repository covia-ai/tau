package tau.ui.components;

import static tau.Tau.APP_NAME;

import java.awt.Dimension;
import java.util.List;

import javax.swing.JLabel;
import javax.swing.JPanel;

import com.formdev.flatlaf.util.UIScale;

import net.miginfocom.swing.MigLayout;
import tau.ui.nav.Crumb;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;

/**
 * Where the owner is, from the window's {@link Navigator}, as one path read
 * from the left: τ TAU, the root, which is Home; a link to each level above;
 * then the open page's name. On Home it is τ TAU alone. The middle of a deep
 * place is behind an ellipsis, and where there is no room for it all the open
 * page's name is cut short first.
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
		// Room is found column by column: the open page's name takes what is over and gives way first.
		StringBuilder columns = new StringBuilder("[]");
		int levels = trail.size() - 1;
		for (int i = 0; i < levels; i++) {
			Crumb c = trail.get(i);
			if (levels <= ABOVE || i < ABOVE - 1 || i == levels - 1) level(c.name(), c, columns);
			else if (i == levels - 2) level("…", c, columns);
		}
		if (!trail.isEmpty()) {
			chevron(columns);
			JLabel here = Labels.text(trail.getLast().name());
			Styles.style(here, "border: 4,4,4,4");
			here.setToolTipText(trail.getLast().name());
			add(here, "growx, wmin 0");
			columns.append("[grow, shrinkprio 200]");
		}
		layout.setColumnConstraints(columns.toString());
		revalidate();
		repaint();
	}

	private void chevron(StringBuilder columns) {
		add(Labels.icon(Lucide.icon("chevron-right", 12, Theme::muted)));
		columns.append("[]");
	}

	/** A level above, as a link: its name may be the owner's own, such as a folder's, so it is never markup. */
	private void level(String text, Crumb c, StringBuilder columns) {
		chevron(columns);
		Link link = new Link(text, () -> to(c.point()));
		Styles.classes(link, Styles.MUTED);
		Styles.style(link, "toolbar.margin: 4,4,4,4");
		link.setToolTipText("To " + c.name());
		add(link, "wmin 0");
		columns.append("[]");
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
			onPress(action);
		}

		@Override
		public Dimension getPreferredSize() {
			Dimension d = super.getPreferredSize();
			return new Dimension(d.width + UIScale.scale(4) + d.width / 10, d.height);
		}
	}
}
