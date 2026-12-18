package tau.ui.shell;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;

import com.formdev.flatlaf.util.UIScale;

import net.miginfocom.swing.MigLayout;
import tau.ui.components.BackButton;
import tau.ui.components.Borders;
import tau.ui.components.Breadcrumbs;
import tau.ui.components.Lucide;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;

/**
 * The line across the top of the window, the only one: the TAU wordmark over
 * the sidebar, Back and the {@linkplain Breadcrumbs breadcrumbs} from where
 * the content starts, then at the right the count of requests waiting (a click
 * opens the Inbox), whether this computer's venue is running (its local
 * address on hover, a click copies it), search (the command palette), and in
 * the corner who you are acting as (a click opens the identity menu). On the
 * chrome ground: gold 200 in Light, a step up from the field in Dark.
 */
@SuppressWarnings("serial")
public final class TopBar extends JPanel {

	public interface Host {
		void showIdentityMenu(java.awt.Component from);

		void copyLocalAddress();

		void openInbox();

		void openPalette();
	}

	/** Below this window width the computer and search are icons alone. */
	static final int COMPACT_BELOW = 1000;

	/** This computer's venue. */
	public enum Venue {
		STARTING("Starting", Tone.MUTED), RUNNING("Running", Tone.SUCCESS), STOPPED("Stopped", Tone.MUTED);

		final String word;
		final Tone tone;

		Venue(String word, Tone tone) {
			this.word = word;
			this.tone = tone;
		}
	}

	private final Wordmark wordmark = new Wordmark();
	private final JButton acting = chip();
	private final JButton computer = chip();
	private final JButton waiting = chip();
	private final JButton search = chip();
	private Venue venue = Venue.STARTING;
	private String address;
	private boolean operator;
	private boolean compact;
	private String searchKey = "";

	public TopBar(Host host) {
		super(new MigLayout("insets 4 0 4 10, gapx 6, aligny center, hidemode 3", "", ""));
		setBorder(Borders.hairline(false, false, true, false));
		setOpaque(true);
		acting.addActionListener(e -> host.showIdentityMenu(acting));
		computer.addActionListener(e -> host.copyLocalAddress());
		waiting.addActionListener(e -> host.openInbox());
		search.addActionListener(e -> host.openPalette());
		search.setIcon(Lucide.icon("search", 14, Theme::muted));
		search.setText("Search");
		Styles.classes(search, Styles.SMALL, Styles.MUTED);
		search.getAccessibleContext().setAccessibleName("Search: open the command palette");
		wordmark.getAccessibleContext().setAccessibleName(tau.Tau.APP_NAME);
		add(wordmark);
		add(new BackButton());
		add(new Breadcrumbs(), "growx, pushx, wmin 0");
		add(waiting);
		add(computer);
		add(search);
		add(acting);
		fit(0, Integer.MAX_VALUE);
		setActing(null, false);
		setVenue(Venue.STARTING, null);
		setWaiting(0);
	}

	private static JButton chip() {
		JButton b = new JButton();
		b.putClientProperty("JButton.buttonType", "toolBarButton");
		b.setFocusable(true);
		Styles.classes(b, Styles.SMALL);
		return b;
	}

	@Override
	public Color getBackground() {
		return Theme.chrome();
	}

	@Override
	public Dimension getMaximumSize() {
		return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
	}

	/** Who you are acting as; {@code operator} when acting as the venue operator. */
	public void setActing(String name, boolean operator) {
		this.operator = operator;
		String who = (name == null) ? "Not signed in" : name;
		acting.setText(operator ? who + " (operator)" : who);
		acting.setIcon(Lucide.icon(operator ? "building-2" : "user-round", 14, () -> this.operator ? Theme.yours() : Theme.foreground()));
		acting.setToolTipText("Who " + tau.Tau.APP_NAME + " acts as: click to switch user, copy your identity, or lock");
		acting.getAccessibleContext().setAccessibleName("Identity menu: acting as " + acting.getText());
	}

	public void setVenue(Venue venue, String address) {
		this.venue = venue;
		this.address = address;
		String words = "This computer · " + venue.word;
		computer.setText(compact ? null : words);
		computer.setIcon(Lucide.icon("hard-drive", 14, () -> this.venue.tone.colour()));
		computer.setToolTipText((address != null) ? "Running locally at " + address + ": click to copy the address"
			: "This computer's " + tau.Tau.APP_NAME + ": " + venue.word.toLowerCase(java.util.Locale.ROOT));
		computer.getAccessibleContext().setAccessibleName(words);
	}

	public Venue venue() {
		return venue;
	}

	public String address() {
		return address;
	}

	public void setWaiting(int count) {
		waiting.setVisible(count > 0);
		waiting.setText((count > 99 ? "99+" : Integer.toString(count)) + " waiting");
		waiting.setIcon(Lucide.icon("hourglass", 14, Theme::foreground));
		waiting.setToolTipText("Requests waiting for your decision: open the Inbox");
		waiting.getAccessibleContext().setAccessibleName(count + " waiting: open the Inbox");
	}

	/** The search chip shows its shortcut once the window knows it. */
	public void setSearchKey(String keyText) {
		searchKey = keyText;
		search.setText(compact ? null : "Search  " + keyText);
		search.setToolTipText("Jump to any screen, chat, agent, setting, or action (" + keyText + ")");
	}

	/**
	 * Fits the line to a window {@code width} wide whose sidebar is
	 * {@code sidebar} wide (0 without one): the wordmark stands over the sidebar,
	 * so the breadcrumbs start where the content does, and on a narrow window the
	 * computer and search are icons, leaving the breadcrumbs the room.
	 */
	public void fit(int sidebar, int width) {
		wordmark.over(sidebar);
		compact = width < COMPACT_BELOW;
		setVenue(venue, address);
		setSearchKey(searchKey);
		revalidate();
	}

	/** τ TAU, or τ alone over a sidebar of icons. */
	private static final class Wordmark extends JLabel {
		private int width;

		void over(int sidebar) {
			width = sidebar;
			boolean icons = sidebar > 0 && sidebar <= ShellLayout.RAIL_ICONS;
			setText(icons ? "τ" : "τ  TAU");
			setHorizontalAlignment(icons ? CENTER : LEADING);
			setBorder(icons ? null : BorderFactory.createEmptyBorder(0, 16, 0, 8));
		}

		@Override
		public void updateUI() {
			super.updateUI();
			setFont(javax.swing.UIManager.getFont("Label.font").deriveFont(Font.BOLD, UIScale.scale(18f)));
		}

		@Override
		public Dimension getPreferredSize() {
			Dimension d = super.getPreferredSize();
			return (width > 0) ? new Dimension(width, d.height) : d;
		}

		@Override
		public Dimension getMinimumSize() {
			return getPreferredSize();
		}
	}
}
