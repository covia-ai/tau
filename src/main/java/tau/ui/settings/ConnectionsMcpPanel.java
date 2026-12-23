package tau.ui.settings;

import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JSeparator;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.FlatClientProperties;

import net.miginfocom.swing.MigLayout;
import tau.connections.McpConfigImport;
import tau.connections.McpPresets;
import tau.connections.McpProbe;
import tau.connections.McpServer;
import tau.connections.McpServers;
import tau.connections.signin.Google;
import tau.connections.signin.Providers;
import tau.connections.signin.SignIn;
import tau.connections.signin.SignInException;
import tau.connections.signin.SignedInServers;
import tau.ui.nav.NavPage;
import tau.ui.nav.Navigator;
import tau.ui.settings.signin.GoogleSetupPanel;
import tau.ui.settings.signin.SignInCard;
import tau.ui.settings.signin.SigningInPanel;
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
import tau.ui.components.Scrolls;
import tau.ui.components.ClampedText;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;
import tau.ui.components.Undo;

/**
 * The <b>MCP servers</b> tab of Settings → Connections (docs/CONNECTIONS.md,
 * "MCP servers" and "Signing in"): the remote MCP servers the owner added,
 * each with its tools and a switch for each, a way to add one (by hand, from
 * a preset, or from a pasted configuration), and Test, Replace token and
 * Remove. Servers that sign in through the browser (the one-click
 * {@link Providers#ALL}, and Google Workspace with the owner's own client)
 * have a card each: Sign in, Sign in again when the provider ended it, and
 * Sign out. A signed-in server is then an ordinary server with its tools and
 * switches, renewed by signing in again and removed by signing out.
 *
 * <p>Everything a server says (its name, version and tool descriptions) is
 * shown as plain text and marked as the server's own words. A tool starts on
 * only when it reads; the owner's switches decide what the agents may run.
 * A server is added only after its Test passes; a failed add shows why, with
 * a way to try again, and keeps nothing.</p>
 */
@SuppressWarnings("serial")
public final class ConnectionsMcpPanel extends SettingsPage implements NavPage {

	/** What the tab needs from the app; every call blocks and is made off the event thread. */
	public interface Host {
		List<McpServer> servers();

		/** Why the name and address won't do, or null. */
		String problem(String label, String url);

		McpServers.Outcome add(String label, String url, String token);

		McpServers.Outcome test(String name);

		McpServer setTool(String name, String tool, boolean on);

		McpServers.Outcome replaceToken(String name, String token);

		boolean remove(String name);

		default boolean assistantUnrestricted() {
			return false;
		}

		default void useSaferPermissions() {
		}

		default void openLink(String url) {
			Links.open(url);
		}

		/** Every browser sign-in and where it stands; empty before the venue is up. */
		default List<SignIn.Status> signIns() {
			return List.of();
		}

		/** Starts signing in to {@code p} with one click; null when sign-in isn't available yet. */
		default SignedInServers.Connecting connect(Providers.Provider p, Consumer<SignIn.Progress> progress) {
			return null;
		}

		/** Starts signing in to Google with the owner's own client; null when sign-in isn't available yet. */
		default SignedInServers.Connecting google(GoogleSetupPanel.Choice c, Consumer<SignIn.Progress> progress) {
			return null;
		}

		/** Starts signing in to {@code id} again as it was; null when Tau can't (Google with no stored client). */
		default SignedInServers.Connecting again(String id, Consumer<SignIn.Progress> progress) {
			return null;
		}

		/** Signs {@code id} out, removing its servers; true when it was signed in. */
		default boolean signOut(String id) {
			return false;
		}

		/** Nothing there: before the app is wired, and for the old constructor. */
		Host NONE = of(() -> null, () -> false, () -> {
		});

		/** The app's actions, through {@code servers} (null before the venue is up), with no browser sign-in. */
		static Host of(Supplier<McpServers> servers, BooleanSupplier unrestricted, Runnable safer) {
			return of(servers, () -> null, unrestricted, safer);
		}

		/** The app's actions, through {@code servers} and the sign-in {@code signIn} gives (either null before the venue is up). */
		static Host of(Supplier<McpServers> servers, Supplier<SignIn> signIn, BooleanSupplier unrestricted, Runnable safer) {
			return new Host() {
				private SignedInServers seam() {
					McpServers s = servers.get();
					return (s == null) ? null : SignedInServers.over(s);
				}

				@Override
				public List<SignIn.Status> signIns() {
					SignIn in = signIn.get();
					return (in == null) ? List.of() : in.all();
				}

				@Override
				public SignedInServers.Connecting connect(Providers.Provider p, Consumer<SignIn.Progress> progress) {
					SignIn in = signIn.get();
					SignedInServers seam = seam();
					return (in == null || seam == null) ? null : SignedInServers.connect(in, seam, p, progress);
				}

				@Override
				public SignedInServers.Connecting google(GoogleSetupPanel.Choice c, Consumer<SignIn.Progress> progress) {
					SignIn in = signIn.get();
					SignedInServers seam = seam();
					return (in == null || seam == null) ? null
						: SignedInServers.google(in, seam, c.clientId(), c.clientSecret(), c.services(), c.allowChanges(), progress);
				}

				@Override
				public SignedInServers.Connecting again(String id, Consumer<SignIn.Progress> progress) {
					SignIn in = signIn.get();
					SignedInServers seam = seam();
					return (in == null || seam == null) ? null : SignedInServers.again(in, seam, id, progress);
				}

				@Override
				public boolean signOut(String id) {
					SignIn in = signIn.get();
					SignedInServers seam = seam();
					return in != null && seam != null && SignedInServers.signOut(in, seam, id);
				}

				@Override
				public List<McpServer> servers() {
					McpServers s = servers.get();
					return (s == null) ? List.of() : s.list();
				}

				@Override
				public String problem(String label, String url) {
					McpServers s = servers.get();
					return (s == null) ? "Your Home isn't running yet." : s.problem(label, url);
				}

				@Override
				public McpServers.Outcome add(String label, String url, String token) {
					McpServers s = servers.get();
					return (s == null) ? new McpServers.Outcome(null, null, "Your Home isn't running yet.") : s.add(label, url, token);
				}

				@Override
				public McpServers.Outcome test(String name) {
					McpServers s = servers.get();
					return (s == null) ? new McpServers.Outcome(null, null, "Your Home isn't running yet.") : s.test(name);
				}

				@Override
				public McpServer setTool(String name, String tool, boolean on) {
					McpServers s = servers.get();
					return (s == null) ? null : s.setTool(name, tool, on);
				}

				@Override
				public McpServers.Outcome replaceToken(String name, String token) {
					McpServers s = servers.get();
					return (s == null) ? new McpServers.Outcome(null, null, "Your Home isn't running yet.") : s.replaceToken(name, token);
				}

				@Override
				public boolean remove(String name) {
					McpServers s = servers.get();
					return s != null && s.remove(name);
				}

				@Override
				public boolean assistantUnrestricted() {
					return unrestricted.getAsBoolean();
				}

				@Override
				public void useSaferPermissions() {
					safer.run();
				}
			};
		}
	}

	/** What the owner typed in the Add form. */
	public record AddRequest(String label, String url, String token, String filledInBy) {

		/** @param filledInBy the agent whose card filled in the name and address, or null when the owner typed them */
		public AddRequest {
		}

		public AddRequest(String label, String url, String token) {
			this(label, url, token, null);
		}

		@Override
		public String toString() {
			return "AddRequest[" + label + ", " + url + "]";
		}
	}

	/** A failed add, shown on the page with a way to try again (the token is not kept). */
	record Failed(String label, String url, McpProbe.Result test, String problem) {
	}

	/**
	 * A sign-in that didn't add everything: the provider, whether it signed in
	 * at all, why not when it didn't, and each server that couldn't be added
	 * with its own reason.
	 */
	record SignInFailed(String provider, boolean signedIn, String problem, Map<String, String> servers) {
	}

	/** A sign-in under way: its provider, how far it has got, and the connection to cancel (null until it has started). */
	record Signing(Object key, String provider, SignIn.Progress progress, SignedInServers.Connecting connecting) {
	}

	/** What each sign-in card says the connection gives the agent. */
	static final Map<String, String> SIGN_IN_DOES = Map.of(
		"notion", "Pages and databases.",
		"linear", "Issues, projects, and cycles.",
		"sentry", "Issues, errors, and releases.",
		"atlassian", "Jira and Confluence.",
		"cloudflare", "Your Cloudflare account.",
		"vercel", "Projects and deployments.",
		Google.ID, "Gmail, Google Calendar, and Google Drive, with a Google client of your own.");
	static final String SIGN_IN_INTRO = "Sign in once in your browser. Tau keeps the sign-in fresh, and your assistant "
		+ "can use only the tools you switch on. Tools that change things start off.";

	static final String ADDRESS_HINT = "Use the server's https:// address. Plain http is only for a server on this "
		+ "computer, for testing your own: your assistant reaches one only if your Home allows local addresses, which "
		+ "it doesn't by default.";
	static final String LOCAL_NOTE = "A local address is for testing a server you run yourself. Tau can test it, but "
		+ "your assistant reaches it only if your Home allows local addresses, which it doesn't by default.";
	static final String HONEST = "Your assistant can use only the tools you switch on, with this token. Tools that "
		+ "change things start off.";
	/** The component name of each mark on a field an agent filled in. */
	static final String FILLED_IN = "filled-in";
	/** Over a form an agent filled in: Tau's own warning, which the agent can't change. */
	static final String CHECK_ADDRESS = "Check the address before you add it. That server gets the token you paste, and "
		+ "whatever your assistant sends it.";
	static final String FROM_SERVER = "Tool names and descriptions are the server's own words, not Tau's.";
	static final String EMPTY_BODY = "Add a remote MCP server and choose which of its tools your assistant may use. "
		+ "Tools that only read start on; tools that change things stay off until you switch them on.";

	private final Host host;
	/** Add a server and Paste a configuration, above the servers. */
	private final JPanel serverActions = new JPanel(new MigLayout("insets 0, gapx 8", "[][]push", ""));
	private final JPanel body = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
	private List<McpServer> servers = List.of();
	private final Map<String, McpProbe.Result> lastTests = new LinkedHashMap<>();
	private Failed failed;
	private SignInFailed signInFailed;
	private Signing signing;
	/** Google's setup, kept with what was typed in it, on view or not, until it is used or cancelled; null when there is none. */
	private GoogleSetupPanel googleSetup;
	/** Whether Google's setup is on view, as a page of its own in place of the servers. */
	private boolean onGoogleSetup;
	private List<SignIn.Status> signIns = List.of();
	private volatile boolean unrestricted;
	private final Map<String, JCheckBox> switches = new LinkedHashMap<>();
	/** The servers whose Test is running, so a redraw keeps their Test button waiting. Event thread. */
	private final java.util.Set<String> testing = new java.util.HashSet<>();
	/**
	 * The servers with a switch being saved: one write per server at a time,
	 * its switches off until it lands, so the last click is the one the venue
	 * keeps. Event thread.
	 */
	private final java.util.Set<String> writing = new java.util.HashSet<>();
	/** What each switch being saved was set to, by server/tool, so a redraw meanwhile shows the click. Event thread. */
	private final Map<String, Boolean> wanted = new LinkedHashMap<>();
	/**
	 * Counts switch writes starting and landing (event thread): a reload that
	 * read the servers before a write landed reads them again rather than
	 * draw the switches as they were.
	 */
	private volatile int changes;
	/** Whether the move to the safer permissions is under way, so a redraw keeps its button waiting. Event thread. */
	private boolean switching;
	/**
	 * Bumped when the page is cleared (no venue or no user): work started
	 * before then lands for someone no longer acting, so it draws nothing.
	 */
	private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();
	private volatile CompletableFuture<?> work = CompletableFuture.completedFuture(null);

	/** Asks for a new server, pre-filled from {@code start}; null when cancelled. A test answers instead. */
	Function<AddRequest, AddRequest> askAdd = this::addDialog;
	/** Asks for a configuration to paste; null when cancelled. */
	Function<Component, String> askPaste = this::pasteDialog;
	/** Asks which found servers to add; the ones chosen, or null when cancelled. */
	Function<List<McpConfigImport.Entry>, List<McpConfigImport.Entry>> askImport = this::importDialog;
	/** Asks for a replacement token; null when cancelled. */
	Function<McpServer, String> askToken = this::tokenDialog;
	/** Asks before removing. */
	BiPredicate<Component, McpServer> confirmRemove = (parent, s) -> Dialogs.confirmDanger(parent, "Remove " + label(s),
		Dialogs.message("Remove " + label(s) + "?", "Your agents can no longer use its tools, and its token is deleted "
			+ "from this computer. The token itself still works at the server until you revoke it there."), "Remove");
	/** Asks before signing out of {@code provider}, whose servers are named. */
	BiPredicate<String, List<String>> confirmSignOut = (provider, names) -> Dialogs.confirmDanger(this, "Sign out of " + provider,
		Dialogs.message("Sign out of " + provider + "?", (names.isEmpty() ? "" : "Your agents can no longer use "
			+ String.join(", ", names) + ". ") + "Tau asks " + provider + " to end the sign-in and deletes it from this "
			+ "computer."), "Sign out");

	public ConnectionsMcpPanel(Host host) {
		super("Test all servers");
		this.host = host;
		primary.setToolTipText("Test every server again and refresh its tools");
		onPrimary(this::testAll);
		JButton add = Buttons.primary("Add a server…");
		add.setIcon(Lucide.icon("plus", 14, Theme::primaryText));
		add.addActionListener(e -> openAdd(new AddRequest("", "", null)));
		add.getAccessibleContext().setAccessibleName("Add an MCP server");
		JButton paste = Buttons.plain("Paste a configuration…", Lucide.icon("file-braces", 14, Theme::muted));
		paste.addActionListener(e -> openImport());
		paste.getAccessibleContext().setAccessibleName("Paste an MCP configuration");
		serverActions.setOpaque(false);
		serverActions.add(add);
		serverActions.add(paste);
		addSpan(serverActions, "wmax 720, gapbottom 16, hidemode 3");
		body.setOpaque(false);
		addSpan(body, "wmax 720");
		rebuild();
	}

	/** Reads the servers off the event thread and redraws. */
	public CompletableFuture<?> reload() {
		int at = changes;
		return run(() -> new Read(host.assistantUnrestricted(), host.servers(), host.signIns()), got -> {
			if (at != changes) {
				reload(); // a switch was saved while this read: what it read may be from before
				return;
			}
			unrestricted = got.unrestricted();
			servers = got.servers();
			signIns = got.signIns();
			lastTests.keySet().retainAll(servers.stream().map(McpServer::name).toList());
			rebuild();
		});
	}

	private record Read(boolean unrestricted, List<McpServer> servers, List<SignIn.Status> signIns) {
	}

	/**
	 * Nothing to show: no venue or no user. A sign-in under way is cancelled,
	 * and work started before now draws nothing when it lands.
	 */
	public void clearSensitive() {
		generation.incrementAndGet();
		Signing s = signing;
		signing = null;
		if (s != null && s.connecting() != null) s.connecting().cancel();
		servers = List.of();
		signIns = List.of();
		unrestricted = false;
		lastTests.clear();
		testing.clear();
		writing.clear();
		wanted.clear();
		changes++;
		switching = false;
		failed = null;
		signInFailed = null;
		googleSetup = null;
		onGoogleSetup = false;
		primary.setEnabled(true);
		rebuild();
		clearNote();
	}

	// ------------------------------------------------------------------
	// The page
	// ------------------------------------------------------------------

	private void rebuild() {
		body.removeAll();
		switches.clear();
		if (unrestricted) body.add(unrestrictedNotice(), "growx, wmin 0, gapbottom 12");
		if (failed != null) body.add(failedCard(failed), "growx, wmin 0, gapbottom 12");
		if (signInFailed != null) body.add(signInFailedCard(signInFailed), "growx, wmin 0, gapbottom 12");
		if (signing != null) {
			body.add(new SigningInPanel(signing.provider(), signing.progress(), this::cancelSigning), "growx, wmin 0, gapbottom 12");
		}
		serverActions.setVisible(!onGoogleSetup);
		if (onGoogleSetup) {
			if (signing == null) body.add(googleSetupCard(), "growx, wmin 0"); // one sign-in at a time
			body.revalidate();
			body.repaint();
			return;
		}
		if (servers.isEmpty()) {
			if (signing == null) {
				body.add(new EmptyState("cable", Tone.ACCENT, "Add the MCP servers you use", EMPTY_BODY), "gapbottom 4");
			}
		} else {
			body.add(Labels.heading("Your servers"), "gapbottom 6, gapleft 2");
			for (int i = 0; i < servers.size(); i++) {
				body.add(serverCard(servers.get(i)), "growx, wmin 0" + (i > 0 ? ", gaptop 12" : ""));
			}
		}
		body.add(Labels.heading("Sign in"), "gapbottom 2, gapleft 2, gaptop 20");
		body.add(SelectableText.description(SIGN_IN_INTRO).small().muted(), "growx, wmin 0, w 10::, gapleft 2, gapbottom 8");
		body.add(signInCards(), "growx, wmin 0");
		body.add(Labels.heading("With a token"), "gapbottom 6, gapleft 2, gaptop 20");
		body.add(presets(), "growx, wmin 0");
		body.revalidate();
		body.repaint();
	}

	private static String label(McpServer s) {
		return (s.label() == null) ? s.name() : s.label();
	}

	private JComponent unrestrictedNotice() {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 14 16 14 16, fillx", "[]12[grow,fill]12[]", "[]"));
		card.add(new IconTile("lock", IconTile.Family.NEUTRAL, 32), "aligny top");
		JPanel text = column(3);
		text.add(Labels.heading("Use the safer permissions first"));
		text.add(SelectableText.description(McpServers.UNRESTRICTED).small(), "growx, wmin 0, w 10::");
		card.add(text, "growx, wmin 0");
		JButton safer = Buttons.primary("Use the safer permissions");
		safer.setEnabled(!switching);
		safer.addActionListener(e -> useSafer());
		card.add(safer, "aligny top");
		card.getAccessibleContext().setAccessibleName("Use the safer permissions first");
		return card;
	}

	/**
	 * Moves the assistant to the safer permissions: the host blocks until the
	 * change is written or refused, then the page reads where it ended, with a
	 * line saying so if the assistant is still Unrestricted. The
	 * button waits meanwhile, through any redraw.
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
			if (refused) setNote(ConnectionsPlatformsPanel.SAFER_REFUSED, true);
			else clearNote();
			reload();
		}, () -> {
			switching = false;
			rebuild();
		});
	}

	private JComponent failedCard(Failed f) {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 14 16 14 16, fillx", "[]12[grow,fill]12[]", "[]"));
		card.add(new IconTile("circle-alert", IconTile.Family.AMBER, 32), "aligny top");
		JPanel text = column(3);
		String headline = (f.test() != null) ? f.test().headline() : "Couldn't add " + f.label();
		text.add(Labels.heading("Couldn't add " + f.label() + ": " + lower(headline)));
		String words = (f.problem() != null) ? f.problem() : f.test().words();
		text.add(SelectableText.description(words).small().tone(Styles.WARNING), "growx, wmin 0, w 10::");
		text.add(Labels.small("Nothing was saved."), "gaptop 2");
		card.add(text, "growx, wmin 0");
		JPanel buttons = new JPanel(new MigLayout("insets 0, wrap 1, gapy 6", "[fill]", ""));
		buttons.setOpaque(false);
		JButton again = Buttons.plain("Try again…");
		again.addActionListener(e -> openAdd(new AddRequest(f.label(), f.url(), null)));
		buttons.add(again);
		buttons.add(Buttons.action("Dismiss", () -> {
			failed = null;
			rebuild();
		}), "align center");
		card.add(buttons, "aligny top");
		card.getAccessibleContext().setAccessibleName("Couldn't add " + f.label());
		return card;
	}

	private static String lower(String s) {
		return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1);
	}

	/** One server: its tile, name, status and where it stands, its actions, then its tools with their switches. */
	private JComponent serverCard(McpServer s) {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 4 16 8 16, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
		JPanel head = new JPanel(new MigLayout("insets 10 0 10 0, fillx, gapy 2", "[]12[grow,fill]12[]", "[]"));
		head.setOpaque(false);
		head.add(new IconTile("cable", IconTile.Family.NEUTRAL, 32), "spany, aligny top");
		JPanel text = column(3);
		Chip chip = chip(s);
		text.add(Labels.heading(label(s)), "split 2, growx 0");
		text.add(chip, "gapleft 8, growx 0");
		String id = s.identity();
		String meta = s.host() + (id == null ? "" : " · " + id) + (s.tools().isEmpty() ? " · no tools yet"
			: " · " + s.onCount() + " of " + s.tools().size() + (s.tools().size() == 1 ? " tool" : " tools") + " on");
		text.add(SelectableText.description(meta).small(), "growx, wmin 0, w 10::");
		McpProbe.Result last = lastTests.get(s.name());
		if (last != null && !last.ok()) {
			text.add(SelectableText.description(last.words()).small().tone(Styles.WARNING), "growx, wmin 0, w 10::, gaptop 2");
		} else if (Boolean.FALSE.equals(s.ok()) && last == null) {
			text.add(SelectableText.description("The last test didn't pass. Test it to see why.").small().tone(Styles.WARNING),
				"growx, wmin 0, w 10::, gaptop 2");
		}
		if (s.local()) text.add(SelectableText.description(LOCAL_NOTE).small(), "growx, wmin 0, w 10::, gaptop 2");
		SignIn.Status by = signedInBy(s);
		List<JComponent> actions = new ArrayList<>();
		if (by != null) {
			String provider = (by.provider() == null) ? "the provider" : by.provider();
			text.add(SelectableText.description("Signed in with " + provider + ". Tau renews access on its own.").small(),
				"growx, wmin 0, w 10::, gaptop 2");
			actions.add(Buttons.danger("Sign out…", () -> openSignOut(by)));
		} else {
			actions.add(Buttons.action(s.secret() == null ? "Add a token…" : "Replace token…", () -> openReplace(s)));
			actions.add(Buttons.danger("Remove…", () -> openRemove(s)));
		}
		text.add(Buttons.linkRow(actions), "gaptop 2, " + Buttons.flush(actions.get(0)));
		head.add(text, "growx, wmin 0");
		boolean busy = testing.contains(s.name());
		JButton test = Buttons.plain(busy ? "Testing…" : "Test");
		test.setEnabled(!busy);
		test.getAccessibleContext().setAccessibleName("Test " + label(s));
		test.addActionListener(e -> testNow(s.name()));
		head.add(test, "aligny top");
		head.getAccessibleContext().setAccessibleName(label(s) + ", " + chip.getText());
		card.add(head, "growx, wmin 0");

		if (!s.tools().isEmpty()) {
			card.add(new JSeparator(), "growx");
			JLabel from = Labels.small(FROM_SERVER);
			from.setIcon(Lucide.icon("info", 12, Theme::muted));
			card.add(from, "gaptop 8, gapbottom 2");
			for (McpServer.Tool t : s.tools()) card.add(toolRow(s, t), "growx, wmin 0");
		}
		return card;
	}

	/** The server's status chip. */
	static Chip chip(McpServer s) {
		if (Boolean.FALSE.equals(s.ok())) return new Chip("Check this", "circle-alert", Tone.WARNING);
		if (s.ok() == null) return new Chip("Not tested", null, Tone.MUTED);
		return new Chip("Working", "circle-check", Tone.SUCCESS);
	}

	/** One tool: its switch, its name, what it does as far as Tau can tell, and the server's description. */
	private JComponent toolRow(McpServer s, McpServer.Tool t) {
		JPanel row = new JPanel(new MigLayout("insets 6 0 6 0, fillx, gapy 2", "[]8[grow,fill]", "[]"));
		row.setOpaque(false);
		JCheckBox box = Labels.plain(new JCheckBox());
		box.setSelected(wanted.getOrDefault(s.name() + "/" + t.name(), t.on()));
		box.setEnabled(!writing.contains(s.name()));
		box.setOpaque(false);
		box.getAccessibleContext().setAccessibleName("Allow " + t.shown() + " from " + label(s));
		if (t.description() != null) box.getAccessibleContext().setAccessibleDescription("The server says: " + t.description());
		box.addActionListener(e -> toggle(s.name(), t.name(), box));
		switches.put(s.name() + "/" + t.name(), box);
		row.add(box, "spany, aligny top, gaptop 1");
		// A plain label; the tool's own name, as the server calls it, on hover.
		JLabel name = Labels.text(plainToolName(t.shown(), label(s)));
		name.setToolTipText(t.name());
		row.add(name, "split 2, growx 0");
		row.add(kindChip(t.kind(), label(s)), "gapleft 8, growx 0, wrap");
		if (t.description() != null) {
			// A server's descriptions can run to many lines: two show, the rest behind Show more.
			row.add(new ClampedText(SelectableText.description(t.description()).small(), 2), "skip 1, growx, wmin 0, w 10::");
		}
		return row;
	}

	/** What a tool's chip says it does. */
	static final String CAN_CHANGE = "Can make changes", ONLY_READS = "Only reads", NOT_SURE = "Not sure";

	/** What a tool does, in a chip with its reason on hover; {@code server} is the server's own name. */
	static Chip kindChip(McpServer.Kind k, String server) {
		Chip c = switch (k) {
			case READS -> new Chip(ONLY_READS, "circle-check", Tone.SUCCESS);
			case CHANGES -> new Chip(CAN_CHANGE, "circle-alert", Tone.WARNING);
			case UNKNOWN -> new Chip(NOT_SURE, "circle-alert", Tone.WARNING);
		};
		c.setToolTipText(kindTip(k, server));
		return c;
	}

	/** Why a tool's chip says what it does. */
	static String kindTip(McpServer.Kind k, String server) {
		return switch (k) {
			case READS -> "This tool only reads from " + server + ".";
			case CHANGES -> "This tool can add, edit, move, or delete things in " + server + ". It starts switched off; "
				+ "switch it on only if you want your agents to do that.";
			case UNKNOWN -> "The server doesn't say whether this tool changes anything. It starts switched off.";
		};
	}

	/**
	 * A tool's name as words: "notion-update-page" reads "Update page" under
	 * Notion. A title the server gives is kept as it is.
	 */
	static String plainToolName(String shown, String server) {
		if (shown == null || shown.isBlank() || shown.contains(" ")) return shown;
		String[] words = shown.split("[-_./]+");
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < words.length; i++) {
			// A leading server prefix ("notion-…") adds nothing under the server's own heading.
			if (i == 0 && words.length > 1 && server != null
				&& server.toLowerCase(java.util.Locale.ROOT).startsWith(words[0].toLowerCase(java.util.Locale.ROOT))) continue;
			if (words[i].isEmpty()) continue;
			sb.append(sb.length() == 0 ? words[i] : " " + words[i]);
		}
		String s = sb.length() == 0 ? shown : sb.toString().toLowerCase(java.util.Locale.ROOT);
		return Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}


	private JComponent presets() {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 4 16 4 16, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
		for (int i = 0; i < McpPresets.ALL.size(); i++) {
			McpPresets.Preset p = McpPresets.ALL.get(i);
			if (i > 0) card.add(new JSeparator(), "growx");
			JPanel row = new JPanel(new MigLayout("insets 9 0 9 0, fillx", "[]12[grow,fill]12[]", "[]"));
			row.setOpaque(false);
			row.add(new IconTile("globe", IconTile.Family.NEUTRAL, 28), "aligny top");
			JPanel text = column(2);
			text.add(Labels.text(p.label()));
			text.add(SelectableText.description(p.does()).small(), "growx, wmin 0, w 10::");
			row.add(text, "growx, wmin 0");
			boolean added = servers.stream().anyMatch(s -> s.name().equals(p.name()));
			if (added) {
				row.add(new Chip("Added", "circle-check", Tone.SUCCESS), "aligny center");
			} else {
				JButton b = Buttons.plain("Add…");
				b.getAccessibleContext().setAccessibleName("Add " + p.label());
				b.addActionListener(e -> openAdd(new AddRequest(p.label(), p.url(), null)));
				row.add(b, "aligny center");
			}
			row.getAccessibleContext().setAccessibleName(p.label() + " preset");
			card.add(row, "growx, wmin 0");
		}
		return card;
	}

	/** The sign-in that keeps {@code s}'s token fresh, or null. */
	private SignIn.Status signedInBy(McpServer s) {
		if (s.secret() == null) return null;
		for (SignIn.Status st : signIns) if (st.bearerSecrets().contains(s.secret())) return st;
		return null;
	}

	/** Where sign-in {@code id} stands: not signed in when Tau has none. */
	private SignIn.Status status(String id) {
		for (SignIn.Status st : signIns) if (st.id().equals(id)) return st;
		return new SignIn.Status(id, null, SignIn.State.NOT_CONNECTED, null, null, List.of(), null, 0);
	}

	/** One card per browser sign-in: the one-click providers, Google Workspace, then those that can't sign in yet. */
	private JComponent signInCards() {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 4 16 4 16, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
		List<JComponent> rows = new ArrayList<>();
		for (Providers.Provider p : Providers.ALL) {
			if (p.route() != Providers.Route.ONE_CLICK) continue;
			String does = SIGN_IN_DOES.getOrDefault(p.id(), "") + (p.note() == null ? "" : " " + p.note());
			rows.add(new SignInCard(p.name(), "globe", does.strip(), status(p.id()), new SignInCard.Actions() {
				@Override
				public void signIn() {
					if (status(p.id()).state() == SignIn.State.NEEDS_SIGN_IN) signInAgain(p.id());
					else startConnect(p);
				}

				@Override
				public void signOut() {
					openSignOut(status(p.id()));
				}
			}));
		}
		rows.add(new SignInCard("Google Workspace", "globe", SIGN_IN_DOES.get(Google.ID), status(Google.ID), new SignInCard.Actions() {
			@Override
			public void signIn() {
				if (status(Google.ID).state() == SignIn.State.NEEDS_SIGN_IN) signInAgain(Google.ID);
				else openGoogleSetup();
			}

			@Override
			public void signOut() {
				openSignOut(status(Google.ID));
			}
		}));
		for (Providers.Provider p : Providers.ALL) {
			if (p.route() == Providers.Route.NOT_YET) rows.add(notYetRow(p));
		}
		for (int i = 0; i < rows.size(); i++) {
			if (i > 0) card.add(new JSeparator(), "growx");
			card.add(rows.get(i), "growx, wmin 0");
		}
		return card;
	}

	/** A provider Tau can't sign in to yet: why, and what to use instead. */
	private static JComponent notYetRow(Providers.Provider p) {
		JPanel row = new JPanel(new MigLayout("insets 10 0 10 0, fillx, gapy 2", "[]12[grow,fill]12[]", "[]"));
		row.setOpaque(false);
		row.add(new IconTile("globe", IconTile.Family.NEUTRAL, 32), "spany, aligny top");
		JPanel text = column(3);
		text.add(Labels.heading(p.name()));
		text.add(SelectableText.description(SIGN_IN_DOES.getOrDefault(p.id(), "")).small().muted(), "growx, wmin 0, w 10::");
		if (p.note() != null) text.add(SelectableText.description(p.note()).small(), "growx, wmin 0, w 10::, gaptop 2");
		row.add(text, "growx, wmin 0");
		row.add(new Chip("Not yet", null, Tone.MUTED), "aligny top");
		row.getAccessibleContext().setAccessibleName(p.name() + ", can't sign in yet");
		return row;
	}

	/** Google's guided setup (its own cards), with a way to drop it. */
	private JComponent googleSetupCard() {
		JPanel card = column(0);
		card.add(googleSetup, "growx, wmin 0");
		JComponent back = Buttons.action("Cancel", this::closeGoogleSetup);
		back.getAccessibleContext().setAccessibleName("Cancel the Google setup");
		card.add(Buttons.linkRow(List.of(back)), "growx 0, gaptop 10, " + Buttons.flush(back));
		return card;
	}

	private JComponent signInFailedCard(SignInFailed f) {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 14 16 14 16, fillx", "[]12[grow,fill]12[]", "[]"));
		card.add(new IconTile("circle-alert", IconTile.Family.AMBER, 32), "aligny top");
		JPanel text = column(3);
		String heading;
		if (!f.signedIn()) heading = f.servers().isEmpty() ? "Couldn't sign in to " + f.provider() : "Couldn't add " + f.provider();
		else heading = "Signed in to " + f.provider() + ", but " + (f.servers().size() == 1 ? "one server wasn't added"
			: f.servers().size() + " servers weren't added");
		text.add(Labels.heading(heading));
		if (f.problem() != null) text.add(SelectableText.description(f.problem()).small().tone(Styles.WARNING), "growx, wmin 0, w 10::");
		for (Map.Entry<String, String> e : f.servers().entrySet()) {
			text.add(SelectableText.description(e.getKey() + ": " + e.getValue()).small().tone(Styles.WARNING),
				"growx, wmin 0, w 10::");
		}
		if (!f.signedIn()) text.add(Labels.small("Nothing was saved."), "gaptop 2");
		card.add(text, "growx, wmin 0");
		card.add(Buttons.action("Dismiss", () -> {
			signInFailed = null;
			rebuild();
		}), "aligny top");
		card.getAccessibleContext().setAccessibleName(heading);
		return card;
	}

	private static JPanel column(int gap) {
		JPanel p = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy " + gap + ", hidemode 3", "[grow,fill]", ""));
		p.setOpaque(false);
		return p;
	}

	// ------------------------------------------------------------------
	// Actions
	// ------------------------------------------------------------------

	private void openAdd(AddRequest start) {
		AddRequest r = askAdd.apply(start);
		if (r != null) addNow(r);
	}

	/** Tests and adds what was typed: for the dialog and tests. */
	CompletableFuture<?> addNow(AddRequest r) {
		setNote("Testing " + r.label() + "…", false);
		return run(() -> host.add(r.label(), r.url(), r.token()), out -> {
			if (out.server() != null && out.ok()) {
				failed = null;
				lastTests.put(out.server().name(), out.test());
				setNote(label(out.server()) + " is added: " + out.test().words(), false);
			} else {
				failed = new Failed(r.label(), r.url(), out.test(), out.problem());
				setNote("Nothing was added.", true);
			}
			reload();
		});
	}

	/**
	 * Saves a switch: the server's switches wait until it lands, so writes to
	 * one server never cross and the screen ends as the venue does. A click
	 * while one is saving (only a test can make one) is put back.
	 */
	private CompletableFuture<?> toggle(String server, String tool, JCheckBox box) {
		boolean on = box.isSelected();
		if (writing.contains(server)) {
			box.setSelected(!on);
			return CompletableFuture.completedFuture(null);
		}
		String key = server + "/" + tool;
		writing.add(server);
		wanted.put(key, on);
		changes++;
		for (Map.Entry<String, JCheckBox> e : switches.entrySet()) {
			if (e.getKey().startsWith(server + "/")) e.getValue().setEnabled(false);
		}
		Runnable landed = () -> {
			writing.remove(server);
			wanted.remove(key);
			changes++;
		};
		return run(() -> host.setTool(server, tool, on), s -> {
			landed.run();
			if (s == null) {
				rebuild(); // as the venue still has it
				setNote("Couldn't change that switch.", true);
				return;
			}
			replace(s);
			setNote((on ? "Your assistant may now use " : "Your assistant can no longer use ") + tool + ".", false);
		}, () -> {
			landed.run();
			rebuild();
		});
	}

	/** Switches a tool, for tests. */
	CompletableFuture<?> setSwitch(String server, String tool, boolean on) {
		JCheckBox box = switches.get(server + "/" + tool);
		box.setSelected(on);
		return toggle(server, tool, box);
	}

	private void replace(McpServer s) {
		List<McpServer> next = new ArrayList<>();
		for (McpServer o : servers) next.add(o.name().equals(s.name()) ? s : o);
		servers = next;
		rebuild();
	}

	/**
	 * Tests one server again: for the button and tests. While it runs the
	 * server's Test button waits, through any redraw, and a second press does
	 * nothing; it comes back however the test ends.
	 */
	CompletableFuture<?> testNow(String name) {
		if (!testing.add(name)) return CompletableFuture.completedFuture(null);
		rebuild();
		return run(() -> host.test(name), out -> {
			testing.remove(name);
			if (out.test() != null) lastTests.put(name, out.test());
			if (out.server() != null) replace(out.server());
			else rebuild();
			setNote(out.problem() != null ? out.problem() : out.test().ok() ? out.test().words() : out.test().headline() + ".",
				!out.ok());
		}, () -> {
			testing.remove(name);
			rebuild();
		});
	}

	/** Tests every server again. */
	public CompletableFuture<?> testAll() {
		primary.setEnabled(false);
		setNote("Testing your servers…", false);
		return run(() -> {
			Map<String, McpServers.Outcome> out = new LinkedHashMap<>();
			for (McpServer s : host.servers()) out.put(s.name(), host.test(s.name()));
			return out;
		}, out -> {
			primary.setEnabled(true);
			if (out.isEmpty()) {
				setNote("No servers yet.", false);
				reload();
				return;
			}
			int bad = 0;
			for (Map.Entry<String, McpServers.Outcome> e : out.entrySet()) {
				if (e.getValue().test() != null) lastTests.put(e.getKey(), e.getValue().test());
				if (!e.getValue().ok()) bad++;
			}
			setNote(bad == 0 ? "All " + out.size() + (out.size() == 1 ? " server" : " servers") + " working."
				: bad + " of " + out.size() + " need a look.", bad > 0);
			reload();
		});
	}

	private void openReplace(McpServer s) {
		String token = askToken.apply(s);
		if (token == null) return;
		setNote("Testing the new token…", false);
		run(() -> host.replaceToken(s.name(), token), out -> {
			if (out.test() != null) lastTests.put(s.name(), out.test());
			if (out.ok()) setNote("The new token works. " + out.test().words(), false);
			else setNote(out.problem() != null ? out.problem() : out.test().headline() + ". The old token is kept.", true);
			reload();
		});
	}

	private void openRemove(McpServer s) {
		if (confirmRemove.test(this, s)) removeNow(s.name());
	}

	/** Removes server {@code name}: for the dialog and tests. */
	CompletableFuture<?> removeNow(String name) {
		return run(() -> host.remove(name), removed -> {
			lastTests.remove(name);
			setNote(removed ? "Removed. Its tools and token are gone." : "That server wasn't there.", false);
			reload();
		});
	}

	// ------------------------------------------------------------------
	// Signing in
	// ------------------------------------------------------------------

	/** Signs in to {@code p} with one click. */
	CompletableFuture<?> startConnect(Providers.Provider p) {
		return begin(p.name(), progress -> host.connect(p, progress));
	}

	/** Signs in to Google with the owner's choice from the setup. */
	CompletableFuture<?> startGoogle(GoogleSetupPanel.Choice c) {
		closeGoogleSetup();
		return begin(Google.PROVIDER, progress -> host.google(c, progress));
	}

	/**
	 * Signs in to {@code id} again, as the card's Sign in again and the Inbox
	 * notice ask; Google with no stored client opens its setup instead.
	 */
	public CompletableFuture<?> signInAgain(String id) {
		Providers.Provider p = Providers.byId(id);
		boolean google = Google.ID.equals(id);
		String provider = google ? Google.PROVIDER : (p == null) ? id : p.name();
		return begin(provider, progress -> host.again(id, progress), google ? this::openGoogleSetup : null);
	}

	private void openGoogleSetup() {
		signInFailed = null;
		open(Google.ID);
		Navigator.moved(this);
	}

	/** Done with Google's setup, used or cancelled: what was typed goes, and the servers are back on view. */
	private void closeGoogleSetup() {
		googleSetup = null;
		open(null);
		Navigator.closed(this);
	}

	// Google's setup is a page of its own inside this one. Leaving it keeps what was typed for the way back.

	@Override
	public String at() {
		return onGoogleSetup ? Google.ID : null;
	}

	@Override
	public void open(String step) {
		onGoogleSetup = Google.ID.equals(step);
		if (onGoogleSetup && googleSetup == null) googleSetup = new GoogleSetupPanel(this::startGoogle, host::openLink);
		rebuild();
	}

	@Override
	public String name(String step) {
		return Google.ID.equals(step) ? "Google sign-in" : step;
	}

	@Override
	public List<String> steps() {
		return List.of(Google.ID);
	}

	@Override
	public String about(String step) {
		return Google.ID.equals(step) ? "setting up a Google client of your own, for Gmail, Calendar and Drive" : null;
	}

	private CompletableFuture<?> begin(String provider, Function<Consumer<SignIn.Progress>, SignedInServers.Connecting> start) {
		return begin(provider, start, null);
	}

	/**
	 * Starts a sign-in off the event thread through {@code start}, shows its
	 * progress, and when it ends shows what was added and why anything wasn't.
	 * When {@code start} can't sign in, runs {@code otherwise} (the Google
	 * setup), or says sign-in isn't available. Completes once it has started.
	 */
	private CompletableFuture<?> begin(String provider, Function<Consumer<SignIn.Progress>, SignedInServers.Connecting> start,
		Runnable otherwise) {
		if (signing != null) {
			setNote("Finish signing in to " + signing.provider() + " first, or cancel it.", true);
			return CompletableFuture.completedFuture(null);
		}
		Object key = new Object();
		signing = new Signing(key, provider, null, null);
		signInFailed = null;
		failed = null;
		clearNote();
		rebuild();
		Consumer<SignIn.Progress> progress = pr -> SwingUtilities.invokeLater(() -> {
			if (signing != null && signing.key() == key) {
				signing = new Signing(key, provider, pr, signing.connecting());
				rebuild();
			}
		});
		// Not dropped after a clear: a sign-in that started meanwhile is cancelled here.
		return run(() -> start.apply(progress), c -> {
			if (signing == null || signing.key() != key) {
				if (c != null) c.cancel();
				return;
			}
			if (c == null) {
				signing = null;
				if (otherwise != null) otherwise.run();
				else {
					rebuild();
					setNote("Sign-in isn't available until your Home is running.", true);
				}
				return;
			}
			signing = new Signing(key, provider, signing.progress(), c);
			c.added().whenComplete((added, err) -> SwingUtilities.invokeLater(() -> finished(key, provider, added, err)));
		}, () -> {
			if (signing != null && signing.key() == key) {
				signing = null;
				rebuild();
			}
		}, false);
	}

	private void finished(Object key, String provider, SignedInServers.Added added, Throwable err) {
		if (signing == null || signing.key() != key) return;
		signing = null;
		if (err != null) {
			Throwable e = (err instanceof java.util.concurrent.CompletionException && err.getCause() != null) ? err.getCause() : err;
			if (e instanceof SignInException x && x.failure() == SignInException.Failure.CANCELLED) {
				setNote("Signing in to " + provider + " stopped. Nothing was saved.", false);
			} else {
				if (e instanceof SignedInServers.NotAdded n) signInFailed = new SignInFailed(provider, false, null, n.failed());
				else if (e instanceof SignInException x) {
					signInFailed = new SignInFailed(provider, false, SignInException.words(x.failure(), provider), Map.of());
				} else {
					String why = (e instanceof IllegalStateException && e.getMessage() != null) ? e.getMessage() : "Something went wrong.";
					signInFailed = new SignInFailed(provider, false, why, Map.of());
				}
				setNote("Nothing was added.", true);
			}
		} else {
			if (!added.failed().isEmpty()) signInFailed = new SignInFailed(provider, true, null, added.failed());
			String words = "Signed in to " + provider + ". Added " + String.join(", ", added.added()) + "."
				+ (added.removed().isEmpty() ? ""
					: " Removed " + String.join(", ", added.removed()) + ", which you didn't choose this time.");
			setNote(words, !added.failed().isEmpty());
		}
		reload();
	}

	private void cancelSigning() {
		Signing s = signing;
		if (s == null) return;
		if (s.connecting() != null) {
			s.connecting().cancel();
		} else {
			signing = null;
			rebuild();
		}
	}

	private void openSignOut(SignIn.Status st) {
		String provider = (st.provider() == null) ? "this connection" : st.provider();
		List<String> names = new ArrayList<>();
		for (McpServer s : servers) if (s.secret() != null && st.bearerSecrets().contains(s.secret())) names.add(label(s));
		if (confirmSignOut.test(provider, names)) signOutNow(st.id(), provider);
	}

	/** Signs {@code id} out: for the dialog and tests. */
	CompletableFuture<?> signOutNow(String id, String provider) {
		return run(() -> host.signOut(id), out -> {
			setNote(out ? "Signed out of " + provider + ". Its servers and tokens are gone." : "That wasn't signed in.", false);
			reload();
		});
	}

	/** Each server, its tools and how its last test went, and any error shown. */
	List<String> facts() {
		List<String> out = new ArrayList<>();
		for (McpServer s : servers) {
			McpProbe.Result last = lastTests.get(s.name());
			String how = (last != null) ? (last.ok() ? "The last test passed." : "The last test failed. " + last.words())
				: Boolean.FALSE.equals(s.ok()) ? "The last test failed." : "Not tested since Tau started.";
			out.add(label(s) + " (" + s.host() + "): " + s.onCount() + " of " + s.tools().size() + " tools switched on. " + how);
		}
		out.addAll(shownError());
		return out;
	}

	/** Opens the Add form with a name and address {@code agent} filled in, each marked so: for its card in the chat. */
	public void openAdd(String label, String url, String agent) {
		openAdd(new AddRequest(label, url, null, agent));
	}

	/** Opens the Add form: for the palette. */
	public void openAdd() {
		openAdd(new AddRequest("", "", null));
	}

	private void openImport() {
		String text = askPaste.apply(this);
		if (text == null) return;
		List<McpConfigImport.Entry> found;
		try {
			found = McpConfigImport.parse(text);
		} catch (IllegalArgumentException e) {
			setNote(e.getMessage(), true);
			return;
		}
		List<McpConfigImport.Entry> chosen = askImport.apply(found);
		if (chosen != null && !chosen.isEmpty()) importNow(chosen);
	}

	/** Adds the chosen entries of an import: for the dialog and tests. */
	CompletableFuture<?> importNow(List<McpConfigImport.Entry> chosen) {
		setNote("Testing " + chosen.size() + (chosen.size() == 1 ? " server…" : " servers…"), false);
		return run(() -> {
			List<String> lines = new ArrayList<>();
			int ok = 0;
			for (McpConfigImport.Entry e : chosen) {
				McpServers.Outcome out = host.add(e.label(), e.url(), e.token());
				if (out.ok() && out.server() != null) ok++;
				else lines.add(e.label() + ": " + (out.problem() != null ? out.problem() : lower(out.test().headline())));
			}
			return Map.entry(ok, lines);
		}, got -> {
			int ok = got.getKey();
			List<String> lines = got.getValue();
			setNote(lines.isEmpty() ? "Added " + ok + (ok == 1 ? " server." : " servers.")
				: "Added " + ok + "; not added: " + String.join("; ", lines), !lines.isEmpty());
			reload();
		});
	}

	private <T> CompletableFuture<Void> run(Supplier<T> background, java.util.function.Consumer<T> then) {
		return run(background, then, () -> {
		});
	}

	/**
	 * Runs {@code background} off the event thread, then {@code then} on it;
	 * when either fails, {@code failed} puts back on the event thread what the
	 * action held (a button waiting, say) and the note says so.
	 */
	private <T> CompletableFuture<Void> run(Supplier<T> background, java.util.function.Consumer<T> then, Runnable failed) {
		return run(background, then, failed, true);
	}

	/** As above; {@code current}: dropped if the page is cleared before it lands ({@link #clearSensitive}). */
	private <T> CompletableFuture<Void> run(Supplier<T> background, java.util.function.Consumer<T> then, Runnable failed,
			boolean current) {
		int gen = generation.get();
		CompletableFuture<Void> f = CompletableFuture.supplyAsync(background, w -> Thread.ofVirtual().start(w))
			.thenAcceptAsync(x -> {
				if (!current || gen == generation.get()) then.accept(x);
			}, SwingUtilities::invokeLater)
			.exceptionally(e -> {
				SwingUtilities.invokeLater(() -> {
					if (current && gen != generation.get()) return;
					primary.setEnabled(true);
					failed.run();
					setNote("Something went wrong; nothing was shown. Try again.", true);
				});
				return null;
			});
		work = f;
		return f;
	}

	CompletableFuture<?> work() {
		return work;
	}

	// ------------------------------------------------------------------
	// Dialogs
	// ------------------------------------------------------------------

	/** The Add form, its fields, and the line that shows what's wrong. */
	record AddForm(JPanel panel, JTextField name, JTextField url, JPasswordField token, JLabel problem) {
		AddRequest values() {
			String t = new String(token.getPassword());
			return new AddRequest(name.getText().strip(), url.getText().strip(), t.isBlank() ? null : t.strip());
		}

		void clear() {
			token.setText("");
		}
	}

	AddForm addForm(AddRequest start) {
		JPanel panel = new JPanel(new MigLayout("insets 0, wrap 2, fillx, gapy 8, hidemode 3", "[]12[grow,fill]", ""));
		JTextField name = new JTextField(start.label(), 28);
		name.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Issue tracker");
		name.getAccessibleContext().setAccessibleName("Name");
		JTextField url = new JTextField(start.url(), 28);
		url.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "https://mcp.example.com/mcp");
		url.getAccessibleContext().setAccessibleName("Address");
		McpPresets.Preset preset = McpPresets.ALL.stream().filter(p -> p.url().equals(start.url())).findFirst().orElse(null);
		JPasswordField token = new JPasswordField(28);
		token.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, (preset == null) ? "If the server needs one"
			: (preset.auth() == McpPresets.Auth.TOKEN) ? "Needed" : "Optional");
		token.getAccessibleContext().setAccessibleName("Token");
		panel.add(Labels.text("Name"));
		panel.add(name, "wmin 280, wmax 400");
		if (start.filledInBy() != null) filledIn(panel, name, start.filledInBy());
		panel.add(Labels.text("Address"));
		panel.add(url, "wmin 280, wmax 400");
		if (start.filledInBy() != null) filledIn(panel, url, start.filledInBy());
		panel.add(new JLabel());
		panel.add(SelectableText.description(ADDRESS_HINT).small().wrapAt(400), "wmin 0, wmax 400");
		panel.add(Labels.text("Token"));
		panel.add(token, "wmin 280, wmax 400");
		if (preset != null && preset.tokenHint() != null) {
			panel.add(new JLabel());
			panel.add(SelectableText.description(preset.tokenHint()).small().wrapAt(400), "wmin 0, wmax 400");
			if (preset.tokenUrl() != null) {
				panel.add(new JLabel());
				panel.add(Buttons.web("Create a token at " + preset.label(), () -> host.openLink(preset.tokenUrl())), "growx 0");
			}
		}
		if (start.filledInBy() != null) {
			panel.add(new JLabel(Lucide.icon("circle-alert", 14, Theme::warning)), "aligny top, gaptop 8, align right");
			panel.add(SelectableText.description(CHECK_ADDRESS).small().tone(Styles.WARNING).wrapAt(400), "wmin 0, wmax 400, gaptop 6");
		}
		JLabel alert = new JLabel(Lucide.icon("circle-alert", 14, Theme::warning));
		panel.add(alert, "aligny top, gaptop 8, align right");
		panel.add(SelectableText.description(HONEST).small().tone(Styles.WARNING).wrapAt(400), "wmin 0, wmax 400, gaptop 6");
		JLabel problem = Labels.small(" ", Styles.ERROR);
		problem.setVisible(false);
		panel.add(problem, "span 2, wmin 0, wmax 520");
		return new AddForm(panel, name, url, token, problem);
	}

	/** Says under {@code field} that {@code agent} filled it in, until the owner changes it. */
	private static void filledIn(JPanel panel, JTextField field, String agent) {
		JLabel mark = Labels.small("Filled in by " + agent);
		mark.setName(FILLED_IN);
		panel.add(new JLabel());
		panel.add(mark);
		Documents.onChange(field, () -> mark.setVisible(false));
	}

	/** What's wrong with what was typed, from the form and the servers shown; the app checks again when it adds. */
	String problem(AddRequest r) {
		String name = McpServer.slug(r.label());
		if (!McpServer.validName(name)) return "Give the server a name with letters or digits.";
		try {
			McpServer.checkUrl(r.url());
		} catch (IllegalArgumentException e) {
			return e.getMessage();
		}
		if (servers.stream().anyMatch(s -> s.name().equals(name))) {
			return "You already have a server called " + name + ". Choose another name.";
		}
		return null;
	}

	private AddRequest addDialog(AddRequest start) {
		AddForm form = addForm(start);
		try {
			while (true) {
				if (!Dialogs.form(this, "Add an MCP server", form.panel())) return null;
				AddRequest r = form.values();
				String problem = problem(r);
				if (problem == null) return r;
				form.problem().setText(problem);
				form.problem().setVisible(true);
			}
		} finally {
			form.clear();
		}
	}

	/** The paste form: a text area for the configuration. */
	static JPanel pasteForm(JTextArea area) {
		JPanel panel = new JPanel(new MigLayout("insets 0, wrap 1, fillx, gapy 8", "[grow,fill]", ""));
		panel.add(SelectableText.description("Paste the JSON from another app's MCP settings: an \"mcpServers\" object. "
			+ "Tau adds the remote servers you choose, after testing each, and stores their tokens as secrets. It never "
			+ "runs a local server.").small().wrapAt(460), "wmin 0, wmax 460");
		area.setRows(10);
		area.setColumns(48);
		Styles.classes(area, Styles.MONOSPACED);
		area.getAccessibleContext().setAccessibleName("MCP configuration");
		panel.add(Scrolls.vertical(area), "w 460!, h 200!");
		return panel;
	}

	private String pasteDialog(Component parent) {
		// A pasted configuration carries its servers' tokens.
		JTextArea area = Undo.keepNoHistory(new JTextArea());
		try {
			if (!Dialogs.form(parent, "Paste a configuration", pasteForm(area))) return null;
			return area.getText();
		} finally {
			area.setText("");
		}
	}

	/** The import result: one row per server found, a box on each that can be added. */
	record ImportForm(JPanel panel, Map<McpConfigImport.Entry, JCheckBox> boxes) {
		List<McpConfigImport.Entry> chosen() {
			List<McpConfigImport.Entry> out = new ArrayList<>();
			boxes.forEach((e, b) -> {
				if (b.isSelected()) out.add(e);
			});
			return out;
		}
	}

	static ImportForm importForm(List<McpConfigImport.Entry> found) {
		JPanel panel = new JPanel(new MigLayout("insets 0, wrap 1, fillx, gapy 0", "[grow,fill]", ""));
		long addable = found.stream().filter(McpConfigImport.Entry::addable).count();
		panel.add(Labels.text("Found " + found.size() + (found.size() == 1 ? " server" : " servers") + ". "
			+ (addable == 0 ? "None can be added yet." : "Tick the ones to add.")), "gapbottom 8");
		Map<McpConfigImport.Entry, JCheckBox> boxes = new LinkedHashMap<>();
		Card card = new Card();
		card.setLayout(new MigLayout("insets 4 14 4 14, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
		for (int i = 0; i < found.size(); i++) {
			McpConfigImport.Entry e = found.get(i);
			if (i > 0) card.add(new JSeparator(), "growx");
			JPanel row = new JPanel(new MigLayout("insets 7 0 7 0, fillx, gapy 2", "[]8[grow,fill]", "[]"));
			row.setOpaque(false);
			JCheckBox box = Labels.plain(new JCheckBox());
			box.setOpaque(false);
			box.setSelected(e.addable());
			box.setEnabled(e.addable());
			box.getAccessibleContext().setAccessibleName((e.addable() ? "Add " : "Can't add ") + e.label());
			if (e.addable()) boxes.put(e, box);
			row.add(box, "spany, aligny top, gaptop 1");
			row.add(Labels.text(e.label()), "split 2, growx 0");
			row.add(e.addable() ? new Chip(e.token() != null ? "Remote, with a token" : "Remote", null, Tone.ACCENT)
				: e.kind() == McpConfigImport.Kind.LOCAL ? new Chip("Local", null, Tone.MUTED)
				: new Chip("Can't add", null, Tone.WARNING), "gapleft 8, growx 0, wrap");
			String line = e.addable() ? e.url() : e.problem();
			SelectableText words = SelectableText.description(line).small();
			if (!e.addable() && e.kind() != McpConfigImport.Kind.LOCAL) words.tone(Styles.WARNING);
			row.add(words, "skip 1, growx, wmin 0, w 10::");
			card.add(row, "growx, wmin 0");
		}
		panel.add(card, "growx, wmin 0, w 460!");
		return new ImportForm(panel, boxes);
	}

	private List<McpConfigImport.Entry> importDialog(List<McpConfigImport.Entry> found) {
		ImportForm form = importForm(found);
		if (!Dialogs.form(this, "Add servers from a configuration", form.panel())) return null;
		return form.chosen();
	}

	private String tokenDialog(McpServer s) {
		JPasswordField token = new JPasswordField(28);
		token.getAccessibleContext().setAccessibleName("New token");
		JPanel panel = new JPanel(new MigLayout("insets 0, wrap 2, gapy 8", "[]12[grow,fill]", ""));
		panel.add(Labels.text("New token"));
		panel.add(token, "wmin 280");
		panel.add(new JLabel());
		panel.add(SelectableText.description("Tau tests it first and keeps the old one if it doesn't work.").small()
			.wrapAt(360), "wmin 0, wmax 360");
		try {
			if (!Dialogs.form(this, (s.secret() == null ? "Add a token for " : "Replace the token for ") + label(s), panel)) {
				return null;
			}
			String t = new String(token.getPassword());
			return t.isBlank() ? null : t;
		} finally {
			token.setText("");
		}
	}

	// ------------------------------------------------------------------
	// For tests and captures
	// ------------------------------------------------------------------

	/** The switch for {@code server}'s {@code tool}, or null. */
	JCheckBox switchFor(String server, String tool) {
		return switches.get(server + "/" + tool);
	}

	/** Shows {@code servers} as read, for captures. */
	void show(List<McpServer> list, boolean wide) {
		servers = list;
		unrestricted = wide;
		rebuild();
	}

	/** Shows {@code servers} and the sign-ins {@code ins} as read, for captures. */
	void show(List<McpServer> list, List<SignIn.Status> ins, boolean wide) {
		signIns = ins;
		show(list, wide);
	}

	/** Shows a sign-in under way, for captures. */
	void showSigning(String provider, SignIn.Progress progress) {
		signing = (provider == null) ? null : new Signing(new Object(), provider, progress, null);
		rebuild();
	}

	/** Shows Google's setup, for captures. */
	void showGoogleSetup(boolean on) {
		if (on) openGoogleSetup();
		else closeGoogleSetup();
	}

	/** Shows a sign-in that didn't add everything, for captures. */
	void showSignInFailed(String provider, boolean signedIn, String problem, Map<String, String> reasons) {
		signInFailed = new SignInFailed(provider, signedIn, problem, reasons);
		rebuild();
	}

	/** Shows a failed add, for captures. */
	void showFailed(String label, String url, McpProbe.Result test) {
		failed = new Failed(label, url, test, null);
		rebuild();
	}

	/** Every piece of text on the page, for tests. */
	String allText() {
		StringBuilder b = new StringBuilder();
		text(this, b);
		return b.toString();
	}

	private static void text(Component c, StringBuilder b) {
		if (c instanceof JLabel l) b.append(l.getText()).append('\n');
		if (c instanceof javax.swing.text.JTextComponent t) b.append(t.getText()).append('\n');
		if (c instanceof javax.swing.AbstractButton a) b.append(a.getText()).append('\n');
		if (c instanceof java.awt.Container k) for (Component x : k.getComponents()) text(x, b);
	}

	/** The note under the page, for tests. */
	String noteText() {
		return note.getText();
	}
}
