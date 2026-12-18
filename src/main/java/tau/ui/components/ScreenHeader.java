package tau.ui.components;

import java.awt.FlowLayout;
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
 * above it. Outside a window it is the title alone.
 */
@SuppressWarnings("serial")
public final class ScreenHeader extends JPanel {

	private final JLabel title;
	/** The levels above the open page, each a link followed by a chevron. */
	private final JPanel above = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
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
		add(above, "gapright 0");
		add(this.title);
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
		for (Crumb c : trail.subList(0, trail.size() - 1)) {
			above.add(Buttons.quiet(c.name(), () -> nav.go(c.point())));
			above.add(Labels.icon(Lucide.icon("chevron-right", 12, Theme::muted)));
		}
		above.setVisible(trail.size() > 1);
		title.setText(trail.getLast().name());
		revalidate();
		repaint();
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
