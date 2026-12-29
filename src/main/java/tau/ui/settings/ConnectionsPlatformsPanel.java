package tau.ui.settings;

import java.awt.Component;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.Function;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatClientProperties;

import tau.connections.Catalogue;
import tau.connections.Platform;
import tau.connections.PlatformTest;
import tau.connections.Records;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Chip;
import tau.ui.components.Dialogs;
import tau.ui.components.Documents;
import tau.ui.components.EmptyState;
import tau.ui.components.IconTile;
import tau.ui.components.Labels;
import tau.ui.components.Links;
import tau.ui.components.Lucide;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Platforms</b> tab of Settings → Connections: one card per platform
 * in the {@link Catalogue}, grouped, with a search above them. A card says
 * what the agent can do with the platform and where it stands: not
 * connected (<b>Connect…</b>), connected (who as, after a good Test, and what
 * the token can do), needing a look (the plain reason and the fix), or, for
 * the platforms that sign in through the browser (Google's), <b>Sign in…</b>,
 * which opens the MCP servers tab where that sign-in lives. Whether a
 * platform is connected comes from the owner's secret names, so a key saved
 * earlier under the skill's name shows as connected with nothing to enter.
 *
 * <p>Connect asks for the platform's inputs with where to make a token and
 * the narrow scopes to choose, stores the secret through the app, writes the
 * platform's record, and tests at once. A saved token is never shown again:
 * Replace starts empty, and Test runs inside the app, which hands back only
 * the answer ({@link PlatformTest}). Remove deletes the secret and the
 * record after a warning.</p>
 */
@SuppressWarnings("serial")
public final class ConnectionsPlatformsPanel extends SettingsPage {

	/** What the tab needs from the app; every call blocks and is made off the event thread. */
	public interface Host {
		/** The names in the owner's secret store. */
		List<String> secretNames();

		/** {@code p}'s record, or null. */
		Records.Record record(Platform p);

		/** What connecting {@code p} would give the owner's Unrestricted agents, to accept first; null when there are none. */
		default String connectWarning(Platform p) {
			return null;
		}

		/**
		 * Stores what the owner typed as {@code p}'s secrets, and its record; null when done, else why not.
		 * {@code accepted}: the {@link #connectWarning} they said yes to, null when there was none.
		 */
		String connect(Platform p, Map<String, String> inputs, String accepted);

		/** Where {@code p}'s key is kept to for every agent, Unrestricted ones included; null when nowhere. */
		default String keptTo(Platform p) {
			return null;
		}

		/** Stops keeping {@code p}'s key to its site; false when that couldn't be done. */
		default boolean stopKeeping(Platform p) {
			return false;
		}

		/** Tests {@code p} with what is stored for it. */
		PlatformTest.Result test(Platform p);

		/** Deletes {@code p}'s secrets and record. */
		boolean remove(Platform p);

		/** Opens another tab of Connections (Discord's card). */
		default void openTab(String tab) {
		}

		/** Whether the owner's assistant is Unrestricted, so it can use whatever is connected without asking. */
		default boolean assistantUnrestricted() {
			return false;
		}

		/** Whether the assistant may use {@code p}'s stored token, bound to the platform's address. */
		default boolean usable(Platform p) {
			return true;
		}

		/** Moves the assistant onto the safer, scoped permissions, returning once that is written or refused; the page reloads afterwards. */
		default void useSaferPermissions() {
		}

		/** Opens a web page. */
		default void openLink(String url) {
			Links.open(url);
		}
	}

	/**
	 * Where one platform stands: stored or not, its record, this run's last
	 * Test, whether the assistant may use it (its token bound to the
	 * platform's address), and the site its token is kept to for every agent
	 * (null: none).
	 */
	record State(boolean connected, Records.Record record, PlatformTest.Result last, boolean usable, String kept) {
		static final State NONE = new State(false, null, null, true);

		State(boolean connected, Records.Record record, PlatformTest.Result last) {
			this(connected, record, last, true);
		}

		State(boolean connected, Records.Record record, PlatformTest.Result last, boolean usable) {
			this(connected, record, last, usable, null);
		}

		State with(PlatformTest.Result r) {
			return new State(connected, record, r, usable, kept);
		}
	}

	/** The words on a card whose token the assistant may not use yet. */
	static final String UNUSABLE = "Saved, but your assistant can't use it yet. Connect it again to fix that.";
	/** The link that lets a token be used away from its site again. */
	static final String STOP_KEEPING = "Stop keeping it there…";
	/** The notice over the cards while the assistant is Unrestricted. */
	static final String UNRESTRICTED = "It can use anything you connect here without asking you, and could delete a token. "
		+ "The safer permissions let it use only what each skill needs, and it asks before it changes or deletes things.";

	/** The message under every Connect form. */
	/** The tab's line when the switch to the safer permissions was refused; the chat says why. */
	static final String SAFER_REFUSED = "Couldn't switch to the safer permissions; see the chat.";
	static final String HONEST = "Your assistant can do whatever this token allows. Pick read-only unless you want it to make changes.";

	private final Host host;
	private final Catalogue catalogue = Catalogue.get();
	private final JTextField search = new JTextField();
	private final JPanel body = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
	private final Map<String, State> states = new HashMap<>();
	/** Whether the assistant is Unrestricted, as last read. */
	private volatile boolean unrestricted;
	/** The platform each card's primary button belongs to, for tests. */
	private final Map<String, JButton> primaries = new LinkedHashMap<>();
	private final Map<String, Chip> chips = new LinkedHashMap<>();
	/** The platforms whose Test is running, so a redraw keeps their Test button waiting. Event thread. */
	private final java.util.Set<String> testing = new java.util.HashSet<>();
	/** Whether the move to the safer permissions is under way, so a redraw keeps its button waiting. Event thread. */
	private boolean switching;
	/** The latest work started: a reload, a connect, a test or a remove. Tests wait on it. */
	private volatile CompletableFuture<?> work = CompletableFuture.completedFuture(null);
	/**
	 * Bumped when the page is cleared (no venue or no user): work started
	 * before then lands for someone no longer acting, so it draws nothing.
	 */
	private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();

	/** Asks for {@code p}'s inputs; null when cancelled. A test answers instead of the dialog. */
	Function<Platform, Map<String, String>> askConnect = this::connectDialog;
	/** Asks before removing; a test answers instead of the dialog. */
	BiPredicate<Component, Platform> confirmRemove = (parent, p) -> Dialogs.confirmDanger(parent, "Remove " + p.name(),
		Dialogs.message("Remove your " + p.name() + " connection?", "Its token is deleted from this computer and your "
			+ "agent can no longer use " + p.name() + ". The token itself still works at " + p.name() + " until you "
			+ "revoke it there."), "Remove");

	public ConnectionsPlatformsPanel(Host host) {
		super("Test connections");
		this.host = host;
		search.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Search platforms");
		search.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, Lucide.icon("search", 14, Theme::muted));
		search.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
		search.getAccessibleContext().setAccessibleName("Search platforms");
		Documents.onChange(search, this::rebuild);
		addSpan(search, "wmax 720, gapbottom 16");
		body.setOpaque(false);
		addSpan(body, "wmax 720");
		primary.setToolTipText("Test every connected platform again");
		onPrimary(this::testAll);
		rebuild();
	}

	/** Reads which platforms are connected, off the event thread, and redraws the cards. */
	public void reload() {
		run(this::read, got -> {
			apply(got);
			rebuild();
		});
	}

	/** Which platforms are connected and whether the assistant is Unrestricted, as read off the event thread. */
	private record Read(boolean unrestricted, Map<String, State> states) {
	}

	/** Reads where each platform stands; blocks, off the event thread. */
	private Read read() {
		List<String> names = host.secretNames();
		Map<String, State> read = new HashMap<>();
		boolean wide = host.assistantUnrestricted();
		for (Platform p : catalogue.platforms()) {
			boolean on = p.secretNames().stream().anyMatch(names::contains);
			boolean token = on && p.pastes();
			read.put(p.id(), new State(on, token ? host.record(p) : null, null, !token || wide || host.usable(p),
				token ? host.keptTo(p) : null));
		}
		return new Read(wide, read);
	}

	/** Takes in what was read, on the event thread. */
	private void apply(Read got) {
		unrestricted = got.unrestricted();
		for (Map.Entry<String, State> e : got.states().entrySet()) {
			State old = states.get(e.getKey());
			State now = e.getValue();
			// This run's Test stays while the platform stays connected.
			PlatformTest.Result last = (old != null && now.connected()) ? old.last() : null;
			states.put(e.getKey(), now.with(last));
		}
	}

	/** Nothing to show: no venue or no user. Work started before now draws nothing when it lands. */
	public void clearSensitive() {
		generation.incrementAndGet();
		states.clear();
		testing.clear();
		switching = false;
		unrestricted = false;
		primary.setEnabled(true);
		rebuild();
		clearNote();
	}

	// ------------------------------------------------------------------
	// Cards
	// ------------------------------------------------------------------

	/** Each connected platform and how its last test went, and any error shown. */
	List<String> facts() {
		List<String> out = new ArrayList<>();
		if (unrestricted) out.add(UNRESTRICTED);
		for (Platform p : catalogue.platforms()) {
			State s = state(p);
			if (!s.connected()) continue;
			String how = !s.usable() ? UNUSABLE : (s.last() == null) ? "Connected, not tested since Tau started."
				: s.last().ok() ? "Connected, and the last test passed." : "The last test failed. " + s.last().words();
			out.add(p.name() + ": " + how);
		}
		out.addAll(shownError());
		return out;
	}

	State state(Platform p) {
		return states.getOrDefault(p.id(), State.NONE);
	}

	private void rebuild() {
		body.removeAll();
		primaries.clear();
		chips.clear();
		String q = search.getText().strip().toLowerCase(Locale.ROOT);
		List<Platform> all = catalogue.platforms();
		if (unrestricted) body.add(unrestrictedNotice(), "growx, wmin 0, gapbottom 4");
		if (!q.isEmpty()) {
			List<Platform> hits = all.stream().filter(p -> matches(p, q)).toList();
			if (hits.isEmpty()) body.add(Labels.small("No platform matches that search."), "gapleft 4");
			groups(hits);
		} else {
			List<Platform> connected = all.stream().filter(p -> state(p).connected()).toList();
			List<Platform> rest = new ArrayList<>(all);
			if (connected.isEmpty()) {
				body.add(new EmptyState("plug", Tone.ACCENT, "Connect the tools you already use",
					"Paste a token once and your assistant can work with it. " + tau.Tau.APP_NAME
					+ " tests it and never shows it again."), "gapbottom 4");
				section("Most used", catalogue.popular());
				rest.removeAll(catalogue.popular());
			} else {
				section("Connected", connected);
				rest.removeAll(connected);
			}
			groups(rest);
		}
		body.revalidate();
		body.repaint();
	}

	/** The notice while the assistant is Unrestricted, with the action that ends it for an owner who wants to. */
	private JComponent unrestrictedNotice() {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 14 16 14 16, fillx", "[]12[grow,fill]12[]", "[]"));
		card.add(new IconTile("lock", IconTile.Family.NEUTRAL, 32), "aligny top");
		JPanel text = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 3", "[grow,fill]", ""));
		text.setOpaque(false);
		text.add(Labels.heading("Your assistant is Unrestricted"));
		text.add(SelectableText.description(UNRESTRICTED).small().muted(), "growx, wmin 0, w 10::");
		card.add(text, "growx, wmin 0");
		JButton safer = Buttons.plain("Use the safer permissions");
		safer.setEnabled(!switching);
		safer.addActionListener(e -> useSafer());
		card.add(safer, "aligny top");
		card.getAccessibleContext().setAccessibleName("Your assistant is Unrestricted");
		return card;
	}

	/**
	 * Moves the assistant to the safer permissions: the host blocks until the
	 * change is written or refused, then the page reads where it ended, with a
	 * line saying so if the assistant is still Unrestricted. The
	 * button waits meanwhile, through any redraw (a search, say).
	 */
	CompletableFuture<?> useSafer() {
		if (switching) return CompletableFuture.completedFuture(null);
		switching = true;
		rebuild();
		setNote("Switching your assistant to the safer permissions…", false);
		return run(() -> {
			host.useSaferPermissions();
			return host.assistantUnrestricted(); // still Unrestricted: the switch was refused, and the chat says why
		}, refused -> {
			switching = false;
			if (refused) setNote(SAFER_REFUSED, true);
			else clearNote();
			reload();
		}, () -> {
			switching = false;
			rebuild();
		});
	}

	/** Whether the assistant is Unrestricted, as the page last read it: for tests. */
	boolean unrestricted() {
		return unrestricted;
	}

	/** The note under the page, for tests. */
	String noteText() {
		return note.getText();
	}

	static boolean matches(Platform p, String q) {
		String group = Catalogue.get().group(p.group()).name();
		return (p.name() + " " + p.id() + " " + group + " " + p.does()).toLowerCase(Locale.ROOT).contains(q);
	}

	private void groups(List<Platform> platforms) {
		for (Catalogue.Group g : catalogue.groups()) {
			List<Platform> in = platforms.stream().filter(p -> p.group().equals(g.id())).toList();
			if (!in.isEmpty()) section(g.name(), in);
		}
	}

	/** A heading and one card holding {@code platforms}, each row ruled off from the one above. */
	private void section(String title, List<Platform> platforms) {
		boolean first = body.getComponentCount() == 0;
		body.add(Labels.heading(title), "gapbottom 6, gapleft 2" + (first ? "" : ", gaptop 20"));
		Card card = new Card();
		card.setLayout(new MigLayout("insets 4 16 4 16, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
		for (int i = 0; i < platforms.size(); i++) {
			if (i > 0) card.add(new JSeparator(), "growx");
			card.add(row(platforms.get(i)), "growx, wmin 0");
		}
		body.add(card, "growx, wmin 0");
	}

	/** One platform's row: its tile, name and status, what it does, where it stands, and its actions. */
	private JComponent row(Platform p) {
		State s = state(p);
		JPanel row = new JPanel(new MigLayout("insets 10 0 10 0, fillx, hidemode 3, gapy 2",
			"[]12[grow,fill]12[]", "[]"));
		row.setOpaque(false);
		Catalogue.Group g = catalogue.group(p.group());
		row.add(new IconTile(g.icon(), IconTile.Family.NEUTRAL, 32), "spany, aligny top");

		JPanel text = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 3, hidemode 3", "[grow,fill]", ""));
		text.setOpaque(false);
		JLabel name = Labels.heading(p.name());
		Chip chip = chip(p, s);
		if (chip != null) {
			// The chip sits just after the name, in a line of its own, so it
			// never drifts right and under the card's button.
			JPanel title = new JPanel(new MigLayout("insets 0, gapx 8", "[][]", "[]"));
			title.setOpaque(false);
			title.add(name);
			title.add(chip, "aligny center");
			text.add(title, "growx 0, align left");
			chips.put(p.id(), chip);
		} else {
			text.add(name);
		}
		text.add(SelectableText.description(p.does()).small().muted(), "growx, wmin 0, w 10::");
		String words = words(p, s);
		if (words != null) {
			SelectableText line = SelectableText.description(words).small();
			if (!s.usable() || (s.last() != null && !s.last().ok())) line.tone(Styles.WARNING);
			text.add(line, "growx, wmin 0, w 10::, gaptop 2");
		}
		if (s.connected() && s.kept() != null) {
			text.add(SelectableText.description("Its token works only at " + s.kept() + ", whichever agent uses it.").small().muted(),
				"growx, wmin 0, w 10::, gaptop 2");
		}
		JComponent links = links(p, s);
		if (links != null) text.add(links, "growx, wmin 0, gaptop 2");
		row.add(text, "growx, wmin 0");

		JButton action = action(p, s);
		if (action != null) {
			primaries.put(p.id(), action);
			row.add(action, "aligny top");
		}
		row.getAccessibleContext().setAccessibleName(p.name() + ((chip != null) ? ", " + chip.getText() : ", not connected"));
		return row;
	}

	/** The status chip: who it is connected as, a warning, or none. */
	static Chip chip(Platform p, State s) {
		if (p.route() == Platform.Route.SIGN_IN) return null; // signed in on the MCP servers tab, which says so
		if (!s.connected()) return null;
		if (p.route() == Platform.Route.TAB) return new Chip("Connected", "circle-check", Tone.SUCCESS);
		String text = s.usable() ? chipText(s) : "Check this";
		boolean ok = !"Check this".equals(text);
		return new Chip(text, ok ? "circle-check" : "circle-alert", ok ? Tone.SUCCESS : Tone.WARNING);
	}

	/** The chip's words for a connected token platform: from this run's Test, else the record's, else Connected. */
	static String chipText(State s) {
		if (s.last() != null) return (s.last().chip() != null) ? s.last().chip() : "Check this";
		Records.Record r = s.record();
		if (r != null && r.ok() != null) {
			if (!r.ok()) return "Check this";
			return (r.account() != null) ? "Connected as " + r.account() : "Connected";
		}
		return "Connected";
	}

	/** The line under what it does: this run's Test, the last one's outcome, or a hint to test. */
	static String words(Platform p, State s) {
		if (!s.connected() || p.route() != Platform.Route.TOKEN) return null;
		if (!s.usable()) return UNUSABLE;
		if (s.last() != null) return s.last().words();
		Records.Record r = s.record();
		if (r != null && Boolean.FALSE.equals(r.ok())) return "The last test didn't pass. Test it to see why.";
		if (r == null || r.ok() == null) return "Saved. Test it to check it works.";
		return null;
	}

	/** The quiet actions beside the main one: Replace token… and Remove…, a renew link after a failure, prompts to try. */
	private JComponent links(Platform p, State s) {
		if (!s.connected() || p.route() != Platform.Route.TOKEN) return null;
		List<JComponent> actions = new ArrayList<>();
		if (s.last() != null && s.last().link() != null) {
			actions.add(Buttons.web(p.createsTokens() ? "Create a new token" : p.tokenLinkText(), () -> host.openLink(s.last().link())));
		}
		actions.add(Buttons.action("Replace token…", () -> openConnect(p)));
		if (s.kept() != null) actions.add(Buttons.action(STOP_KEEPING, () -> openStopKeeping(p, s.kept())));
		actions.add(Buttons.danger("Remove…", () -> openRemove(p)));
		JPanel links = Buttons.linkRow(actions);
		// The prompts wrap, so a narrow window never pushes the card's text
		// under its Test button (and over the Connected chip beside the name).
		JPanel column = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 4", "[grow,fill]", ""));
		column.setOpaque(false);
		column.add(links, Buttons.flush(actions.get(0)) + ", growx 0");
		if (s.last() != null && s.last().ok() && !p.prompts().isEmpty()) {
			column.add(SelectableText.description("Try asking: "
				+ String.join(" · ", p.prompts().subList(0, Math.min(2, p.prompts().size())))).small(), "growx, wmin 0, w 10::");
		}
		return column;
	}

	/** The card's one action. */
	private JButton action(Platform p, State s) {
		switch (p.route()) {
			case SIGN_IN: {
				// Google signs in once, with the owner's own client, on the MCP servers tab.
				JButton b = Buttons.plain("Sign in…");
				b.getAccessibleContext().setAccessibleName("Sign in to " + p.name() + " on the MCP servers tab");
				b.addActionListener(e -> host.openTab(IntegrationsPanel.MCP_SERVERS));
				return b;
			}
			case TAB: {
				JButton b = Buttons.action("Open " + p.name() + " settings");
				b.addActionListener(e -> host.openTab(p.tab()));
				return b;
			}
			default: {
				boolean busy = testing.contains(p.id());
				JButton b = Buttons.plain(busy ? "Testing…" : s.connected() ? "Test" : "Connect…");
				b.setEnabled(!busy);
				b.getAccessibleContext().setAccessibleName((s.connected() ? "Test " : "Connect ") + p.name());
				b.addActionListener(e -> {
					if (state(p).connected()) testNow(p);
					else openConnect(p);
				});
				return b;
			}
		}
	}

	// ------------------------------------------------------------------
	// Connect, test, remove
	// ------------------------------------------------------------------

	/**
	 * Opens {@code id}'s Connect dialog: for the palette. False when there is
	 * no such card to connect. The page reads where things stand first, since
	 * the palette may open the tab and ask at once.
	 */
	public boolean openConnect(String id) {
		Platform p = catalogue.byId(id);
		if (p == null) return false;
		if (p.route() == Platform.Route.TAB) {
			host.openTab(p.tab());
			return true;
		}
		if (!p.pastes()) return false;
		run(this::read, got -> {
			apply(got);
			rebuild();
			SwingUtilities.invokeLater(() -> openConnect(p)); // the dialog waits after this work, not inside it
		});
		return true;
	}

	private void openConnect(Platform p) {
		Map<String, String> inputs = askConnect.apply(p);
		if (inputs != null) connectChecked(p, inputs);
	}

	/** Connects {@code p}, once the owner has accepted what it gives their Unrestricted agents, if they have any. */
	CompletableFuture<?> connectChecked(Platform p, Map<String, String> inputs) {
		return run(() -> host.connectWarning(p), warning -> SwingUtilities.invokeLater(() -> {
			if (warning == null || accept.test(p, warning)) connectNow(p, inputs, warning);
		}));
	}

	/** Asks the owner to accept what connecting a platform would give their Unrestricted agents; replaced by tests. */
	java.util.function.BiPredicate<Platform, String> accept = (p, warning) -> accepts(this, p, warning);

	/** Whether the owner accepts {@code warning}, asked over {@code parent}. Event thread. */
	public static boolean accepts(java.awt.Component parent, Platform p, String warning) {
		return Dialogs.confirmDanger(parent, "Connect " + p.name(),
			Dialogs.message("Connect " + p.name() + " beside an Unrestricted agent?", warning), "Connect it");
	}

	/** Asks whether to stop keeping {@code p}'s token to {@code site}, then does. */
	private void openStopKeeping(Platform p, String site) {
		if (Dialogs.confirmDanger(this, p.name(), Dialogs.message("Stop keeping " + p.name() + "'s token to " + site + "?",
			"An Unrestricted agent could then send the token to any address. Your other agents stay bound by their own permissions."),
			"Stop keeping it there")) stopKeepingNow(p);
	}

	/** Stops keeping {@code p}'s token to its site, then reads the page again: for the dialog and tests. */
	CompletableFuture<?> stopKeepingNow(Platform p) {
		return run(() -> host.stopKeeping(p), done -> {
			setNote(done ? p.name() + "'s token is no longer kept to its site by a rule." : "Couldn't change that for " + p.name() + ".", !done);
			reload();
		});
	}

	/** Stores what was typed for {@code p}, then tests it: for the dialog and tests. */
	CompletableFuture<?> connectNow(Platform p, Map<String, String> inputs) {
		return connectNow(p, inputs, null);
	}

	private CompletableFuture<?> connectNow(Platform p, Map<String, String> inputs, String accepted) {
		setNote("Saving and testing " + p.name() + "…", false);
		return run(() -> {
			String problem = host.connect(p, inputs, accepted);
			if (problem != null) return new Object[] { problem, null, false, null };
			return new Object[] { null, host.test(p), host.usable(p), host.keptTo(p) };
		}, got -> {
			if (got[0] != null) {
				setNote((String) got[0], true);
				reload(); // what was saved before the stop shows as it is
				return;
			}
			PlatformTest.Result r = (PlatformTest.Result) got[1];
			states.put(p.id(), new State(true, null, r, (Boolean) got[2], (String) got[3]));
			setNote(r.ok() ? p.name() + " is connected." : p.name() + " is saved, but needs a look.", !r.ok());
			rebuild();
		});
	}

	/**
	 * Tests {@code p} again with what is stored: for the button and tests.
	 * While it runs its Test button waits, through any redraw, and a second
	 * press does nothing; it comes back however the test ends.
	 */
	CompletableFuture<?> testNow(Platform p) {
		if (!testing.add(p.id())) return CompletableFuture.completedFuture(null);
		rebuild();
		return run(() -> host.test(p), r -> {
			testing.remove(p.id());
			State old = state(p);
			states.put(p.id(), new State(r.outcome() != PlatformTest.Outcome.NOT_CONNECTED || old.connected(), old.record(), r,
				old.usable(), old.kept()));
			setNote(r.headline(), !r.ok());
			rebuild();
		}, () -> {
			testing.remove(p.id());
			rebuild();
		});
	}

	/**
	 * Tests every connected platform, one after another, reading which are
	 * connected first (the palette may open the tab and ask at once).
	 */
	public CompletableFuture<?> testAll() {
		CompletableFuture<CompletableFuture<?>> tests = new CompletableFuture<>();
		CompletableFuture<?> none = CompletableFuture.completedFuture(null);
		primary.setEnabled(false); // from the read on, so a second press doesn't start a second run
		return run(this::read, got -> {
			apply(got);
			rebuild();
			tests.complete(testConnected());
		}).thenCompose(x -> tests.getNow(none).thenApply(y -> (Object) y)); // none when the page was cleared meanwhile
	}

	/** Tests every platform the page shows connected. */
	private CompletableFuture<?> testConnected() {
		List<Platform> connected = catalogue.platforms().stream()
			.filter(p -> p.pastes() && state(p).connected()).toList();
		if (connected.isEmpty()) {
			primary.setEnabled(true);
			setNote("Nothing is connected yet.", false);
			return CompletableFuture.completedFuture(null);
		}
		primary.setEnabled(false);
		setNote("Testing " + connected.size() + (connected.size() == 1 ? " connection…" : " connections…"), false);
		return run(() -> {
			Map<String, PlatformTest.Result> out = new LinkedHashMap<>();
			for (Platform p : connected) out.put(p.id(), host.test(p));
			return out;
		}, out -> {
			primary.setEnabled(true);
			int good = 0;
			for (Map.Entry<String, PlatformTest.Result> e : out.entrySet()) {
				State old = states.getOrDefault(e.getKey(), State.NONE);
				states.put(e.getKey(), old.with(e.getValue()));
				if (e.getValue().ok()) good++;
			}
			int bad = out.size() - good;
			setNote(bad == 0 ? "All " + plural(out.size()) + " working." : good + " working, " + bad + " need"
				+ (bad == 1 ? "s" : "") + " a look.", bad > 0);
			rebuild();
		});
	}

	private static String plural(int n) {
		return (n == 1) ? "1 connection" : n + " connections";
	}

	/** Asks before removing {@code p}, then removes it: the Remove link, and tests. */
	void requestRemove(Platform p) {
		openRemove(p);
	}

	private void openRemove(Platform p) {
		if (confirmRemove.test(this, p)) removeNow(p);
	}

	/** Deletes {@code p}'s secret and record: for the dialog and tests. */
	CompletableFuture<?> removeNow(Platform p) {
		return run(() -> host.remove(p), removed -> {
			states.put(p.id(), State.NONE);
			setNote(removed ? "Removed your " + p.name() + " connection." : p.name() + " wasn't connected.", false);
			rebuild();
		});
	}

	/** Runs {@code background} off the event thread, then {@code then} on it. */
	private <T> CompletableFuture<Void> run(java.util.function.Supplier<T> background, java.util.function.Consumer<T> then) {
		return run(background, then, () -> {
		});
	}

	/**
	 * As above; when either fails, {@code failed} puts back on the event
	 * thread what the action held (a button waiting, say) and the note says so.
	 */
	private <T> CompletableFuture<Void> run(java.util.function.Supplier<T> background, java.util.function.Consumer<T> then,
			Runnable failed) {
		int gen = generation.get();
		CompletableFuture<Void> f = CompletableFuture.supplyAsync(background, w -> Thread.ofVirtual().start(w))
			.thenAcceptAsync(x -> {
				if (gen == generation.get()) then.accept(x);
			}, SwingUtilities::invokeLater)
			.exceptionally(e -> {
				SwingUtilities.invokeLater(() -> {
					if (gen != generation.get()) return;
					primary.setEnabled(true);
					failed.run();
					setNote("Something went wrong; nothing was shown. Try again.", true);
				});
				return null;
			});
		work = f;
		return f;
	}

	/** The latest work started, for tests. */
	CompletableFuture<?> work() {
		return work;
	}

	// ------------------------------------------------------------------
	// The Connect dialog
	// ------------------------------------------------------------------

	/** The Connect form for {@code p}, its fields by input id; every field starts empty. */
	record Form(JPanel panel, Map<String, JTextComponent> fields, JLabel problem) {
		Map<String, String> values() {
			Map<String, String> out = new LinkedHashMap<>();
			fields.forEach((id, f) -> out.put(id, (f instanceof JPasswordField pw) ? new String(pw.getPassword()) : f.getText()));
			return out;
		}

		/** Empties every field, so nothing typed outlives the dialog. */
		void clear() {
			fields.values().forEach(f -> f.setText(""));
		}
	}

	Form form(Platform p) {
		JPanel panel = new JPanel(new MigLayout("insets 0, wrap 2, fillx, gapy 8, hidemode 3", "[]12[grow,fill]", ""));
		Map<String, JTextComponent> fields = new LinkedHashMap<>();
		for (Platform.Field f : p.fields()) {
			JTextComponent field = f.secret() ? new JPasswordField(28) : new JTextField(28);
			if (f.placeholder() != null) field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, f.placeholder());
			field.getAccessibleContext().setAccessibleName(f.label());
			panel.add(Labels.text(f.label()));
			panel.add(field, "wmin 280, wmax 400");
			fields.put(f.id(), field);
		}
		panel.add(new JLabel());
		panel.add(Buttons.web(p.tokenLinkText(), () -> host.openLink(p.tokenUrl())), "growx 0, gaptop 2");
		JLabel scopesLabel = Labels.text("Choose");
		panel.add(scopesLabel, "aligny top, gaptop 10");
		panel.add(SelectableText.description(p.scopes()).small().wrapAt(400), "wmin 0, wmax 400, gaptop 10");
		JLabel alert = new JLabel(Lucide.icon("circle-alert", 14, Theme::warning));
		panel.add(alert, "aligny top, gaptop 8, align right");
		panel.add(SelectableText.description(HONEST).small().tone(Styles.WARNING).wrapAt(400), "wmin 0, wmax 400, gaptop 6");
		JLabel problem = Labels.small(" ", Styles.ERROR);
		problem.setVisible(false);
		panel.add(problem, "span 2, wmin 0, wmax 520");
		return new Form(panel, fields, problem);
	}

	/** Why what was typed won't do, or null when it will: an empty field, or a site that isn't the platform's. */
	static String problem(Platform p, Map<String, String> values) {
		try {
			for (Platform.Field f : p.fields()) {
				String v = values.get(f.id());
				if (v == null || v.isBlank()) return "Fill in " + f.label() + ".";
				if (f.site()) p.siteHost(v);
			}
			p.secretValues(values);
			return null;
		} catch (IllegalArgumentException e) {
			return e.getMessage();
		}
	}

	private Map<String, String> connectDialog(Platform p) {
		Form form = form(p);
		try {
			while (true) {
				if (!Dialogs.form(this, (state(p).connected() ? "Replace your " : "Connect ") + p.name() + " token", form.panel())) {
					return null;
				}
				Map<String, String> values = form.values();
				String problem = problem(p, values);
				if (problem == null) return values;
				form.problem().setText(problem);
				form.problem().setVisible(true);
			}
		} finally {
			form.clear();
		}
	}

	// ------------------------------------------------------------------
	// For tests and captures
	// ------------------------------------------------------------------

	/** The card's primary button for {@code id}, or null. */
	JButton primaryFor(String id) {
		return primaries.get(id);
	}

	/** The chip's words for {@code id}, or null when it has none. */
	String chipFor(String id) {
		Chip c = chips.get(id);
		return (c == null) ? null : c.getText();
	}

	/** The platforms whose cards are on the page now, in order. */
	List<String> shown() {
		List<String> out = new ArrayList<>();
		collect(body, out);
		return out;
	}

	private static void collect(Component c, List<String> out) {
		if (c instanceof JPanel panel) {
			String name = panel.getAccessibleContext().getAccessibleName();
			if (name != null && panel.getLayout() instanceof MigLayout && name.contains(",")) {
				out.add(name.substring(0, name.indexOf(',')));
				return;
			}
			for (Component k : panel.getComponents()) collect(k, out);
		}
	}

	/** Types into the search, for tests. */
	void search(String text) {
		search.setText(text);
	}

	/** Shows {@code p} as having been tested with {@code r}: for captures. */
	void showResult(Platform p, PlatformTest.Result r) {
		states.put(p.id(), new State(true, null, r));
		rebuild();
	}

	/** Every piece of text on the page, for tests that nothing shows a token. */
	String allText() {
		StringBuilder b = new StringBuilder();
		text(this, b);
		return b.toString();
	}

	private static void text(Component c, StringBuilder b) {
		if (c instanceof JLabel l && l.getText() != null) b.append(l.getText()).append('\n');
		if (c instanceof javax.swing.AbstractButton a && a.getText() != null) b.append(a.getText()).append('\n');
		if (c instanceof JTextComponent t) b.append(t.getText()).append('\n');
		if (c instanceof java.awt.Container k) for (Component x : k.getComponents()) text(x, b);
	}
}
