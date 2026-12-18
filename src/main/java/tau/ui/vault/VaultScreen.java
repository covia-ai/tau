package tau.ui.vault;

import java.awt.BorderLayout;
import java.awt.Component;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;

import com.formdev.flatlaf.FlatClientProperties;

import tau.ui.components.ScreenHeader;
import tau.ui.nav.NavPage;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;

/**
 * The Vault: what is private to you on this computer, in one place. Secrets,
 * Access (named tokens and logins for other tools), and Passphrase (whether
 * it is stored here). The pages are the very panels Settings shows in the
 * classic layout, moved here in the sidebar layout, so every control and
 * detail is the same.
 */
@SuppressWarnings("serial")
public final class VaultScreen extends JPanel implements NavPage {

	/** The Vault's pages, in order. */
	public enum Page {
		SECRETS("Secrets"), ACCESS("Access"), PASSPHRASE("Passphrase");

		public final String label;

		Page(String label) {
			this.label = label;
		}

		/** The page's address within the Vault. */
		public String step() {
			return NavPoint.slug(label);
		}

		/** The page at {@code step}: the first for null, and null when there is none. */
		public static Page at(String step) {
			if (step == null) return SECRETS;
			for (Page p : values()) if (p.step().equals(step)) return p;
			return null;
		}
	}

	private final JTabbedPane tabs = new JTabbedPane();

	public VaultScreen() {
		super(new BorderLayout());
		ScreenHeader header = new ScreenHeader("Vault");
		tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_TYPE, FlatClientProperties.TABBED_PANE_TAB_TYPE_UNDERLINED);
		add(header, BorderLayout.NORTH);
		add(tabs, BorderLayout.CENTER);
		tabs.addChangeListener(e -> Navigator.moved(this));
	}

	/** Takes the three pages' panels (moving them from wherever they were). */
	public void adopt(Component secrets, Component access, Component passphrase) {
		tabs.removeAll();
		tabs.addTab(Page.SECRETS.label, secrets);
		tabs.addTab(Page.ACCESS.label, access);
		tabs.addTab(Page.PASSPHRASE.label, passphrase);
	}

	public void select(Page page) {
		if (page.ordinal() < tabs.getTabCount()) tabs.setSelectedIndex(page.ordinal());
	}

	/** The page on view, or null while the pages are elsewhere. */
	public Page selected() {
		int i = tabs.getSelectedIndex();
		return (i < 0) ? null : Page.values()[i];
	}

	@Override
	public String at() {
		Page p = selected();
		return (p == null) ? null : p.step();
	}

	@Override
	public void open(String step) {
		Page p = Page.at(step);
		if (p != null) select(p);
	}

	@Override
	public String name(String step) {
		Page p = Page.at(step);
		return (p == null) ? step : p.label;
	}

	@Override
	public java.util.List<String> steps() {
		return java.util.Arrays.stream(Page.values()).map(Page::step).toList();
	}
}
