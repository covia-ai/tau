package tau.ui.settings;

import java.awt.Component;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.Function;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatClientProperties;

import net.miginfocom.swing.MigLayout;
import tau.TrustedSites;
import tau.WebGateway;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Dialogs;
import tau.ui.components.EmptyState;
import tau.ui.components.IconTile;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Times;
import tau.ui.components.Tone;

/**
 * The <b>Web reading</b> tab of Settings → Connections (docs/CONNECTIONS.md,
 * "Web reading"): how the owner's agents read the web through Tau.
 * <b>Trusted sites</b> lists the sites chats open without asking even after
 * using private data, with <b>Add site…</b> and Remove; <b>Web search</b> says
 * which search key is in use and leads to its card on Platforms; <b>Sites
 * allowed in chats</b> shows, read only, what each chat was allowed from an
 * approval card this run, with the pages it opened and the characters it sent,
 * and Forget, after which that chat asks again.
 *
 * <p>Every change goes through the app as the owner and is a job in the Record
 * ({@link WebGateway#changeAsOwner}); it applies at once. No agent can change
 * the list.</p>
 */
@SuppressWarnings("serial")
public final class ConnectionsWebPanel extends SettingsPage {

	/** What the tab needs from the app; every call blocks and is made off the event thread. */
	public interface Host {
		/** The trusted sites in force. */
		List<String> trustedSites();

		/** Adds {@code site}; null when done, else why not. */
		String addTrusted(String site);

		/** Removes {@code site}; null when done, else why not. */
		String removeTrusted(String site);

		/** The search provider in use ("Tavily", "Exa"), or null for none. */
		String searchProvider();

		/** What each chat was allowed from a card this run. */
		List<WebGateway.ChatSites> allowed();

		/** Forgets chat {@code chat}'s allowed sites; null when done, else why not. */
		String forget(String chat);

		/** Opens the Platforms tab at {@code provider}'s card (null: the web search cards). */
		default void openPlatforms(String provider) {
		}

		/** Nothing there: before the app is wired. */
		Host NONE = new Host() {
			public List<String> trustedSites() { return List.of(); }
			public String addTrusted(String site) { return "Your Home isn't running yet."; }
			public String removeTrusted(String site) { return "Your Home isn't running yet."; }
			public String searchProvider() { return null; }
			public List<WebGateway.ChatSites> allowed() { return List.of(); }
			public String forget(String chat) { return "Your Home isn't running yet."; }
		};
	}

	/** The one line under the Trusted sites heading. */
	static final String TRUSTED_LINE = "Chats can open these sites without asking, even after using your private data.";
	static final String TRUSTED_EMPTY = "Add a site your chats can always open, such as docs.python.org. "
		+ "A site covers its subdomains too.";
	static final String ADD_HINT = "The site name only, such as docs.python.org. It covers its subdomains too. "
		+ "A long or encoded address still asks.";
	static final String ALLOWED_LINE = "Sites a chat was allowed from an approval card, until the chat is closed or "
		+ "Tau restarts. Forget, and that chat asks again.";
	static final String ALLOWED_EMPTY = "No chat has been allowed a site yet.";

	private final Host host;
	private final JPanel body = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
	private List<String> trusted = List.of();
	private String provider;
	private List<WebGateway.ChatSites> allowed = List.of();
	private final Map<String, JButton> removes = new LinkedHashMap<>();
	private final Map<String, JButton> forgets = new LinkedHashMap<>();
	private volatile CompletableFuture<?> work = CompletableFuture.completedFuture(null);
	/**
	 * Bumped when the page is cleared (no venue or no user): work started
	 * before then lands for someone no longer acting, so it draws nothing.
	 */
	private final java.util.concurrent.atomic.AtomicInteger generation = new java.util.concurrent.atomic.AtomicInteger();

	/** Asks for a site to add; null when cancelled. A test answers instead of the dialog. */
	Function<Component, String> askSite = this::siteDialog;
	/** Asks before removing a site. */
	BiPredicate<Component, String> confirmRemove = (parent, site) -> Dialogs.confirmDanger(parent, "Remove " + site,
		Dialogs.message("Remove " + site + " from your trusted sites?", "Chats that have used your private data will "
			+ "ask again before opening it."), "Remove");

	/** Asks before forgetting a chat's allowed sites, by its title. */
	BiPredicate<Component, String> confirmForget = (parent, title) -> Dialogs.confirmDanger(parent, "Forget these sites",
		Dialogs.message("Forget the sites allowed in \"" + title + "\"?", "It asks again before opening them. The Record still "
			+ "lists what it opened."), "Forget");

	public ConnectionsWebPanel(Host host) {
		super("Add site…");
		this.host = host;
		primary.setIcon(Lucide.icon("plus", 14, Theme::primaryText));
		primary.getAccessibleContext().setAccessibleName("Add a trusted site");
		primary.setToolTipText("Add a site your chats can open without asking");
		onPrimary(this::openAdd);
		body.setOpaque(false);
		addSpan(body, "wmax 720");
		rebuild();
	}

	/** Reads the lists off the event thread and redraws. */
	public CompletableFuture<?> reload() {
		return run(() -> new Read(host.trustedSites(), host.searchProvider(), host.allowed()), got -> {
			trusted = got.trusted();
			provider = got.provider();
			allowed = got.allowed();
			rebuild();
		});
	}

	private record Read(List<String> trusted, String provider, List<WebGateway.ChatSites> allowed) {
	}

	/** Nothing to show: no venue or no user. Work started before now draws nothing when it lands. */
	public void clearSensitive() {
		generation.incrementAndGet();
		trusted = List.of();
		provider = null;
		allowed = List.of();
		rebuild();
		clearNote();
	}

	// ------------------------------------------------------------------
	// The page
	// ------------------------------------------------------------------

	private void rebuild() {
		body.removeAll();
		removes.clear();
		forgets.clear();
		body.add(Labels.heading("Trusted sites"), "gapbottom 2, gapleft 2");
		body.add(SelectableText.description(TRUSTED_LINE).small().muted(), "growx, wmin 0, w 10::, gapleft 2, gapbottom 8");
		if (trusted.isEmpty()) {
			body.add(new EmptyState("globe", Tone.ACCENT, "No trusted sites yet", TRUSTED_EMPTY), "gapbottom 4");
		} else {
			Card card = new Card();
			card.setLayout(new MigLayout("insets 4 16 4 16, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
			for (int i = 0; i < trusted.size(); i++) {
				if (i > 0) card.add(new JSeparator(), "growx");
				card.add(siteRow(trusted.get(i)), "growx, wmin 0");
			}
			body.add(card, "growx, wmin 0");
		}

		body.add(Labels.heading("Web search"), "gapbottom 6, gapleft 2, gaptop 20");
		body.add(searchCard(), "growx, wmin 0");

		body.add(Labels.heading("Sites allowed in chats"), "gapbottom 2, gapleft 2, gaptop 20");
		body.add(SelectableText.description(ALLOWED_LINE).small().muted(), "growx, wmin 0, w 10::, gapleft 2, gapbottom 8");
		if (allowed.isEmpty()) {
			body.add(Labels.small(ALLOWED_EMPTY), "gapleft 2");
		} else {
			for (int i = 0; i < allowed.size(); i++) {
				body.add(chatCard(allowed.get(i)), "growx, wmin 0" + (i > 0 ? ", gaptop 12" : ""));
			}
		}
		body.revalidate();
		body.repaint();
	}

	/** One trusted site: its name, what it covers, and Remove. */
	private JComponent siteRow(String site) {
		JPanel row = new JPanel(new MigLayout("insets 10 0 10 0, fillx, gapy 2", "[]12[grow,fill]12[]", "[]"));
		row.setOpaque(false);
		row.add(new IconTile("globe", IconTile.Family.NEUTRAL, 32), "spany, aligny top");
		JPanel text = column();
		text.add(Labels.heading(site));
		text.add(SelectableText.description(covers(site)).small().muted(), "growx, wmin 0, w 10::");
		row.add(text, "growx, wmin 0");
		JButton remove = Buttons.danger("Remove");
		remove.getAccessibleContext().setAccessibleName("Remove " + site);
		remove.addActionListener(e -> openRemove(site));
		removes.put(site, remove);
		row.add(remove, "aligny top");
		row.getAccessibleContext().setAccessibleName(site + ", trusted");
		return row;
	}

	/** What a trusted entry covers, in words. */
	static String covers(String site) {
		return site.contains(":") ? "This site at this port." : "This site and its subdomains.";
	}

	/** Which search key is in use, and the way to its card on Platforms. */
	private JComponent searchCard() {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 14 16 14 16, fillx", "[]12[grow,fill]12[]", "[]"));
		card.add(new IconTile("search", IconTile.Family.NEUTRAL, 32), "aligny top");
		JPanel text = column();
		text.add(Labels.heading(searchHeading(provider)));
		text.add(SelectableText.description(searchLine(provider)).small().muted(), "growx, wmin 0, w 10::");
		card.add(text, "growx, wmin 0");
		JButton open = Buttons.action(provider == null ? "Add a key on Platforms" : "Open on Platforms");
		open.getAccessibleContext().setAccessibleName(provider == null ? "Add a search key on Platforms"
			: "Open " + provider + " on Platforms");
		String to = provider;
		open.addActionListener(e -> host.openPlatforms(to));
		card.add(open, "aligny top");
		card.getAccessibleContext().setAccessibleName("Web search, " + searchHeading(provider));
		return card;
	}

	static String searchHeading(String provider) {
		return (provider == null) ? "No search key" : provider;
	}

	static String searchLine(String provider) {
		return (provider == null) ? "No Tavily or Exa key yet. Add one on Platforms."
			: "Searches go to " + provider + " with your key. Change or remove it on Platforms.";
	}

	/** One chat: who it is and since when, its allowed sites with what it sent to each, and Forget. */
	private JComponent chatCard(WebGateway.ChatSites c) {
		Card card = new Card();
		card.setLayout(new MigLayout("insets 4 16 8 16, fillx, wrap 1, gapy 0", "[grow,fill]", ""));
		JPanel head = new JPanel(new MigLayout("insets 10 0 10 0, fillx, gapy 2", "[]12[grow,fill]12[]", "[]"));
		head.setOpaque(false);
		head.add(new IconTile("message-square", IconTile.Family.NEUTRAL, 32), "spany, aligny top");
		JPanel text = column();
		text.add(Labels.heading(chatTitle(c)));
		text.add(SelectableText.description(chatLine(c)).small().muted(), "growx, wmin 0, w 10::");
		head.add(text, "growx, wmin 0");
		JButton forget = Buttons.danger("Forget");
		forget.getAccessibleContext().setAccessibleName("Forget the sites allowed in " + chatTitle(c));
		forget.setToolTipText("This chat asks again before opening these sites");
		forget.addActionListener(e -> {
			if (confirmForget.test(this, chatTitle(c))) forgetNow(c.chat());
		});
		forgets.put(c.chat(), forget);
		head.add(forget, "aligny top");
		card.add(head, "growx, wmin 0");
		for (WebGateway.SiteUse u : c.sites()) {
			card.add(new JSeparator(), "growx");
			JPanel row = new JPanel(new MigLayout("insets 8 0 8 0, fillx", "[grow,fill]12[]", "[]"));
			row.setOpaque(false);
			row.add(Labels.text(u.site()), "growx, wmin 0");
			row.add(Labels.small(usage(u)), "");
			row.getAccessibleContext().setAccessibleName(u.site() + ", " + usage(u));
			card.add(row, "growx, wmin 0");
		}
		card.getAccessibleContext().setAccessibleName(chatTitle(c));
		return card;
	}

	static String chatTitle(WebGateway.ChatSites c) {
		return c.agent() + (c.task() ? ", a task" : ", a chat");
	}

	static String chatLine(WebGateway.ChatSites c) {
		return "Reading the web since " + Times.absolute(c.since()) + ".";
	}

	/** "3 pages · 1,234 characters sent". */
	static String usage(WebGateway.SiteUse u) {
		return Times.plural(u.pages(), "page") + " · " + String.format(java.util.Locale.UK, "%,d", u.characters())
			+ (u.characters() == 1 ? " character sent" : " characters sent");
	}

	private static JPanel column() {
		JPanel p = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 3, hidemode 3", "[grow,fill]", ""));
		p.setOpaque(false);
		return p;
	}

	// ------------------------------------------------------------------
	// Add, remove, forget
	// ------------------------------------------------------------------

	private void openAdd() {
		String typed = askSite.apply(this);
		if (typed != null) addNow(typed);
	}

	/** Adds what was typed, after checking it: for the dialog and tests. */
	CompletableFuture<?> addNow(String typed) {
		String problem = TrustedSites.problem(typed);
		if (problem != null) {
			setNote(problem, true);
			return CompletableFuture.completedFuture(null);
		}
		String site = TrustedSites.normalise(typed);
		setNote("Adding " + site + "…", false);
		return run(() -> host.addTrusted(site), refused -> {
			if (refused != null) setNote(refused, true);
			else setNote(site + " is trusted. Chats can open it without asking.", false);
			reload();
		});
	}

	private void openRemove(String site) {
		if (confirmRemove.test(this, site)) removeNow(site);
	}

	/** Removes {@code site}: for the confirmation and tests. */
	CompletableFuture<?> removeNow(String site) {
		return run(() -> host.removeTrusted(site), refused -> {
			if (refused != null) setNote(refused, true);
			else setNote("Removed " + site + ". Chats that have used your private data ask before opening it.", false);
			reload();
		});
	}

	/** Forgets chat {@code chat}'s allowed sites: for the button and tests. */
	CompletableFuture<?> forgetNow(String chat) {
		return run(() -> host.forget(chat), refused -> {
			if (refused != null) setNote(refused, true);
			else setNote("Forgotten. That chat asks again before opening those sites.", false);
			reload();
		});
	}

	/** Runs {@code background} off the event thread, then {@code then} on it. */
	private <T> CompletableFuture<Void> run(java.util.function.Supplier<T> background, java.util.function.Consumer<T> then) {
		int gen = generation.get();
		CompletableFuture<Void> f = CompletableFuture.supplyAsync(background, w -> Thread.ofVirtual().start(w))
			.thenAcceptAsync(x -> {
				if (gen == generation.get()) then.accept(x);
			}, SwingUtilities::invokeLater)
			.exceptionally(e -> {
				SwingUtilities.invokeLater(() -> {
					if (gen == generation.get()) setNote("Something went wrong; nothing was changed. Try again.", true);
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
	// The Add dialog
	// ------------------------------------------------------------------

	/** The Add form: one field, its hint, and where a problem shows. */
	record Form(JPanel panel, JTextField field, SelectableText problem) {
	}

	static Form form() {
		JPanel panel = new JPanel(new MigLayout("insets 0, wrap 2, fillx, gapy 8, hidemode 3", "[]12[grow,fill]", ""));
		JTextField field = new JTextField(28);
		field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "docs.python.org");
		field.getAccessibleContext().setAccessibleName("Site");
		panel.add(Labels.text("Site"));
		panel.add(field, "wmin 280, wmax 400");
		panel.add(new JLabel());
		panel.add(SelectableText.description(ADD_HINT).small().muted().wrapAt(400), "wmin 0, wmax 400");
		// Why a site was refused can run to a few lines ("…for example…"): it wraps under the field.
		SelectableText problem = new SelectableText(" ").small().tone(Styles.ERROR).wrapAt(400);
		problem.setVisible(false);
		panel.add(problem, "skip 1, wmin 0, wmax 400");
		return new Form(panel, field, problem);
	}

	private String siteDialog(Component parent) {
		Form f = form();
		while (true) {
			if (!Dialogs.form(parent, "Add a trusted site", f.panel())) return null;
			String typed = f.field().getText();
			String problem = TrustedSites.problem(typed);
			if (problem == null) return typed;
			f.problem().setText(problem);
			f.problem().setVisible(true);
		}
	}

	// ------------------------------------------------------------------
	// For tests and captures
	// ------------------------------------------------------------------

	/** The Remove button for {@code site}, or null. */
	JButton removeFor(String site) {
		return removes.get(site);
	}

	/** The Forget button for chat {@code chat}, or null. */
	JButton forgetFor(String chat) {
		return forgets.get(chat);
	}

	/** Shows these lists as read: for captures and tests. */
	void show(List<String> trusted, String provider, List<WebGateway.ChatSites> allowed) {
		this.trusted = List.copyOf(trusted);
		this.provider = provider;
		this.allowed = List.copyOf(allowed);
		rebuild();
	}

	/** Every piece of text on the page. */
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

	/** The note's words. */
	String noteText() {
		return note.getText();
	}
}
