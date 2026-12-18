package tau.ui.components;

import javax.swing.JButton;
import javax.swing.KeyStroke;

import com.formdev.flatlaf.FlatClientProperties;

import tau.ui.nav.Navigator;
import tau.ui.shell.Keys;

/**
 * Back to where the owner just was, or Forward again, which its tooltip names.
 * The two stand together, apart from the {@link Breadcrumbs}, since they follow
 * the history and not the levels. Out of sight outside a window that navigates
 * ({@link Navigator#of}), and waiting while there is nowhere to go.
 */
@SuppressWarnings("serial")
public final class HistoryButton extends JButton {

	private final boolean back;
	private final Runnable follow = this::follow;
	private Navigator nav;

	private HistoryButton(boolean back) {
		super(Lucide.icon(back ? "arrow-left" : "arrow-right", 16, Theme::muted));
		this.back = back;
		putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
		addActionListener(e -> {
			if (nav == null) return;
			if (back) nav.back();
			else nav.forward();
		});
		getAccessibleContext().setAccessibleName(word());
		setVisible(false);
	}

	public static HistoryButton back() {
		return new HistoryButton(true);
	}

	public static HistoryButton forward() {
		return new HistoryButton(false);
	}

	private String word() {
		return back ? "Back" : "Forward";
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
		setEnabled(back ? nav.canGoBack() : nav.canGoForward());
		String to = back ? nav.backName() : nav.forwardName();
		KeyStroke key = back ? Keys.back() : Keys.forward();
		setToolTipText(word() + (to == null ? "" : " to " + to) + " (" + Keys.text(key) + ")");
	}
}
