package tau.ui.shell;

import java.awt.Color;
import java.awt.Dimension;

import javax.swing.JButton;
import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;
import tau.ui.components.Borders;
import tau.ui.components.Breadcrumbs;
import tau.ui.components.Buttons;
import tau.ui.components.HistoryButton;
import tau.ui.components.Lucide;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;

/**
 * The line across the top of the window, the only one: the
 * {@linkplain Breadcrumbs breadcrumbs} from τ TAU at the left, then at the
 * right Back and Forward, the count of requests waiting (a click opens the Inbox), whether this computer's venue is running (its local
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

	private final JButton acting = Buttons.toolbar();
	private final JButton computer = Buttons.toolbar();
	private final JButton waiting = Buttons.toolbar();
	private final JButton search = Buttons.toolbar();
	private Venue venue = Venue.STARTING;
	private String address;
	private boolean operator;
	private boolean compact;
	private String searchKey = "";

	public TopBar(Host host) {
		// A long path gives up space before the controls at the right lose any of their labels.
		super(new MigLayout("insets 4 10 4 10, gapx 6, aligny center, hidemode 3", "[shrinkprio 200][]", "[32::]"));
		setBorder(Borders.hairline(false, false, true, false));
		setOpaque(true);
		acting.addActionListener(e -> host.showIdentityMenu(acting));
		computer.addActionListener(e -> host.copyLocalAddress());
		waiting.addActionListener(e -> host.openInbox());
		search.addActionListener(e -> host.openPalette());
		search.setIcon(Lucide.icon("search", 14, Theme::muted));
		Styles.classes(search, Styles.SMALL, Styles.MUTED);
		search.getAccessibleContext().setAccessibleName("Search: open the command palette");
		add(new Breadcrumbs(), "growx, pushx");
		// Leave a draggable strip even when a long path fills the Windows title bar.
		add(HistoryButton.back(), ShellCommands.hasMenuBar() ? "" : "gapbefore 40");
		add(HistoryButton.forward(), "gapx 0 6");
		add(waiting);
		add(computer);
		add(search);
		add(acting, "wmin 48");
		setSearchKey("");
		setActing(null, false);
		setVenue(Venue.STARTING, null);
		setWaiting(0);
	}

	/** In the Windows title bar, let FlatLaf measure the caption buttons at the current scale. */
	public void reserveWindowButtons() {
		JPanel buttons = new JPanel();
		buttons.setOpaque(false);
		buttons.putClientProperty(com.formdev.flatlaf.FlatClientProperties.FULL_WINDOW_CONTENT_BUTTONS_PLACEHOLDER,
			"win horizontal");
		add(buttons, "wmin pref");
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
		acting.setToolTipText("Acting as " + acting.getText() + ". Click for the account menu.");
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
	 * Fits the line to a window {@code width} wide: on a narrow one the computer
	 * and search are icons, leaving the breadcrumbs the room.
	 */
	public void fit(int width) {
		boolean narrow = width < COMPACT_BELOW;
		if (compact == narrow) return;
		compact = narrow;
		setVenue(venue, address);
		setSearchKey(searchKey);
		revalidate();
	}
}
