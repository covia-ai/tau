package tau.ui.components;

import javax.swing.JButton;

import com.formdev.flatlaf.FlatClientProperties;

import tau.ui.nav.Navigator;
import tau.ui.shell.Keys;

/**
 * Back, in the same place on every screen: to where the owner just was,
 * which its tooltip names. Out of sight outside a window that navigates
 * ({@link Navigator#of}), and waiting while there is nowhere to return to.
 */
@SuppressWarnings("serial")
public final class BackButton extends JButton {

	private final Runnable follow = this::follow;
	private Navigator nav;

	public BackButton() {
		super(Lucide.icon("arrow-left", 16, Theme::muted));
		putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
		addActionListener(e -> {
			if (nav != null) nav.back();
		});
		getAccessibleContext().setAccessibleName("Back");
		setVisible(false);
	}

	@Override
	public void addNotify() {
		super.addNotify();
		nav = Navigator.of(this);
		if (nav != null) nav.addListener(follow);
		follow();
	}

	@Override
	public void removeNotify() {
		if (nav != null) nav.removeListener(follow);
		nav = null;
		super.removeNotify();
	}

	private void follow() {
		setVisible(nav != null);
		if (nav == null) return;
		setEnabled(nav.canGoBack());
		String to = nav.backName();
		setToolTipText((to == null ? "Back" : "Back to " + to) + " (" + Keys.text(Keys.back()) + ")");
	}
}
