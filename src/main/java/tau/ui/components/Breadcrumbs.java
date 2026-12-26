package tau.ui.components;

import static tau.Tau.APP_NAME;

import java.awt.Component;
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
 * from the left: τ leads Home, followed by a link to each level
 * down to the open page. On Home it is τ alone. Where
 * there is no room for it all the open page's name is cut short first, and
 * then the middle of a deep place goes behind an ellipsis.
 */
@SuppressWarnings("serial")
public final class Breadcrumbs extends JPanel {

	/** The most levels above the open page when they do not all fit: the first two, then the one it is in. */
	private static final int ABOVE = 3;
	private static final int PREFIX = ABOVE - 1;
	/** What the open page's name keeps, if it is that long, before a level above it is hidden. */
	private static final int NAME = 120;

	private final Runnable follow = this::follow;
	private final MigLayout layout = new MigLayout("insets 0, gap 0, aligny center", "", "");
	private final Link root = new Link("τ", this::home);
	private final Runnable goHome;
	private Navigator nav;
	private List<Crumb> trail = List.of();
	/** While the middle is folded, the width at which the whole path fits again. */
	private int foldedBelow;

	/** {@code goHome}: what a press on τ does. */
	public Breadcrumbs(Runnable goHome) {
		this.goHome = goHome;
		setLayout(layout);
		setOpaque(false);
		Styles.classes(root, Styles.HOME);
		root.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
		root.setToolTipText("Home");
		root.getAccessibleContext().setAccessibleName(APP_NAME + ": Home");
		add(root, "wmin pref");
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

	private void home() {
		goHome.run();
	}

	private void to(NavPoint point) {
		if (nav != null) nav.go(point);
	}

	private void follow() {
		List<Crumb> next = nav.trail();
		// The τ button already represents Home.
		if (!next.isEmpty() && NavPoint.of(NavPoint.HOME).equals(next.getFirst().point())) next = next.subList(1, next.size());
		if (trail.equals(next)) return;

		// A press navigates before release. Removing the pressed button here clears
		// its rollover inside that press. Keep Home and every unchanged ancestor.
		int keep = 0;
		int limit = Math.min(next.size(), foldedBelow == 0 ? trail.size() : PREFIX);
		while (keep < limit && trail.get(keep).equals(next.get(keep))) keep++;
		trail = next;
		foldedBelow = 0;
		replaceAfter(keep);
		revalidate();
		repaint();
	}

	/** Each level is shown if there is room, so the path is settled once its width is known. */
	@Override
	public void doLayout() {
		if (foldedBelow > 0 && getWidth() >= foldedBelow) {
			foldedBelow = 0;
			replaceAfter(PREFIX);
		}
		if (foldedBelow == 0 && trail.size() - 1 > ABOVE) {
			int needed = needed();
			if (needed > getWidth()) {
				foldedBelow = needed;
				replaceAfter(PREFIX);
			}
		}
		super.doLayout();
	}

	/** The width the whole path takes, its open page's name cut to {@link #NAME}. */
	private int needed() {
		int width = 0;
		for (Component c : getComponents()) width += c.getPreferredSize().width;
		int name = getComponent(getComponentCount() - 1).getPreferredSize().width;
		return width - name + Math.min(name, UIScale.scale(NAME));
	}

	/** Keep the root and the first {@code keep} chevron and link pairs in place. */
	private void replaceAfter(int keep) {
		if (getComponentCount() > 1) layout.setComponentConstraints(getComponent(getComponentCount() - 1), "wmin 0");
		while (getComponentCount() > 1 + 2 * keep) remove(getComponentCount() - 1);
		int last = trail.size() - 1;
		for (int i = keep; i <= last; i++) {
			Crumb c = trail.get(i);
			if (foldedBelow == 0 || i >= last - 1) crumb(c.name(), c);
			else if (i == last - 2) crumb("…", c);
		}
		// Shorten the open page first, but keep a few letters visible after its chevron.
		if (!trail.isEmpty()) layout.setComponentConstraints(getComponent(getComponentCount() - 1), "wmin min(56,pref)");
		layout.setColumnConstraints(trail.isEmpty() ? "[]" : "[]".repeat(getComponentCount() - 1) + "[shrinkprio 200]");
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
		Styles.classes(link, Styles.BREADCRUMB);
		link.setToolTipText(c.name());
		add(link, "wmin 0");
	}

	/** Keep Home and room for one name before giving space to a long account name. */
	@Override
	public Dimension getMinimumSize() {
		Dimension home = root.getPreferredSize();
		if (trail.isEmpty()) return home;
		Dimension path = getPreferredSize();
		return new Dimension(Math.min(path.width, home.width + UIScale.scale(NAME + 40)), path.height);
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
			return new Dimension(d.width + d.width / 10, d.height);
		}
	}
}
