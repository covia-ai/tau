package tau.ui.settings;

import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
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
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.Chip;
import tau.ui.components.Dialogs;
import tau.ui.components.EmptyState;
import tau.ui.components.IconTile;
import tau.ui.components.Labels;
import tau.ui.components.Links;
import tau.ui.components.Lucide;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.Theme;
import tau.ui.components.Tone;

/**
 * The <b>MCP servers</b> tab of Settings → Connections (docs/CONNECTIONS.md,
 * "MCP servers"): the remote MCP servers the owner added, each with its
 * tools and a switch for each, a way to add one (by hand, from a preset, or
 * from a pasted configuration), and Test, Replace token and Remove.
 *
 * <p>Everything a server says (its name, version and tool descriptions) is
 * shown as plain text and marked as the server's own words. A tool starts on
 * only when it reads; the owner's switches decide what the agents may run.
 * A server is added only after its Test passes; a failed add shows why, with
 * a way to try again, and keeps nothing.</p>
 */
@SuppressWarnings("serial")
public final class ConnectionsMcpPanel extends SettingsPage {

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

		/** Nothing there: before the app is wired, and for the old constructor. */
		Host NONE = of(() -> null, () -> false, () -> {
		});

		/** The app's actions, through {@code servers} (null before the venue is up). */
		static Host of(Supplier<McpServers> servers, BooleanSupplier unrestricted, Runnable safer) {
			return new Host() {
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
	public record AddRequest(String label, String url, String token) {
		@Override
		public String toString() {
			return "AddRequest[" + label + ", " + url + "]";
		}
	}

	/** A failed add, shown on the page with a way to try again (the token is not kept). */
	record Failed(String label, String url, McpProbe.Result test, String problem) {
	}

	static final String ADDRESS_HINT = "Use the server's https:// address. Plain http is only for a server on this "
		+ "computer, for testing your own: your assistant reaches one only if your Home allows local addresses, which "
		+ "it doesn't by default.";
	static final String LOCAL_NOTE = "A local address is for testing a server you run yourself. Tau can test it, but "
		+ "your assistant reaches it only if your Home allows local addresses, which it doesn't by default.";
	static final String HONEST = "Your assistant can use only the tools you switch on, with this token. Tools that "
		+ "change things start off.";
	static final String FROM_SERVER = "Tool names and descriptions are the server's own words, not Tau's.";
	static final String EMPTY_BODY = "Add a remote MCP server and choose which of its tools your assistant may use. "
		+ "Tools that only read start on; tools that change things stay off until you switch them on.";

	private final Host host;
	private final JPanel body = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
	private List<McpServer> servers = List.of();
	private final Map<String, McpProbe.Result> lastTests = new LinkedHashMap<>();
	private Failed failed;
	private volatile boolean unrestricted;
	private final Map<String, JCheckBox> switches = new LinkedHashMap<>();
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
		"Remove " + label(s) + "? Your agents can no longer use its tools, and its token is deleted from this computer. "
		+ "The token itself still works at the server until you revoke it there.");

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
		JPanel actions = new JPanel(new MigLayout("insets 0, gapx 8", "[][]push", ""));
		actions.setOpaque(false);
		actions.add(add);
		actions.add(paste);
		addSpan(actions, "wmax 720, gapbottom 16");
		body.setOpaque(false);
		addSpan(body, "wmax 720");
		rebuild();
	}

	/** Reads the servers off the event thread and redraws. */
	public void reload() {
		run(() -> Map.entry(host.assistantUnrestricted(), host.servers()), got -> {
			unrestricted = got.getKey();
			servers = got.getValue();
			lastTests.keySet().retainAll(servers.stream().map(McpServer::name).toList());
			rebuild();
		});
	}

	/** Nothing to show: no venue or no user. */
	public void clearSensitive() {
		servers = List.of();
		lastTests.clear();
		failed = null;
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
		if (servers.isEmpty()) {
			body.add(new EmptyState("cable", Tone.ACCENT, "Add the MCP servers you use", EMPTY_BODY), "gapbottom 4");
		} else {
			body.add(Labels.heading("Your servers"), "gapbottom 6, gapleft 2");
			for (int i = 0; i < servers.size(); i++) {
				body.add(serverCard(servers.get(i)), "growx, wmin 0" + (i > 0 ? ", gaptop 12" : ""));
			}
		}
		body.add(Labels.heading("Presets"), "gapbottom 6, gapleft 2, gaptop 20");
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
		safer.addActionListener(e -> {
			safer.setEnabled(false);
			run(() -> {
				host.useSaferPermissions();
				return null;
			}, x -> {
				setNote("Switching your assistant to the safer permissions…", false);
				reload();
			});
		});
		card.add(safer, "aligny top");
		card.getAccessibleContext().setAccessibleName("Use the safer permissions first");
		return card;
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
		buttons.add(Buttons.link("Dismiss", () -> {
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
		JPanel links = new JPanel(new MigLayout("insets 0, gapx 14", "", ""));
		links.setOpaque(false);
		links.add(Buttons.link(s.secret() == null ? "Add a token…" : "Replace token…", () -> openReplace(s)), "wmin pref");
		links.add(Buttons.link("Remove…", () -> openRemove(s)), "wmin pref");
		text.add(links, "gaptop 2");
		head.add(text, "growx, wmin 0");
		JButton test = Buttons.plain("Test");
		test.getAccessibleContext().setAccessibleName("Test " + label(s));
		test.addActionListener(e -> testNow(s.name(), test));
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
		box.setSelected(t.on());
		box.setOpaque(false);
		box.getAccessibleContext().setAccessibleName("Allow " + t.shown() + " from " + label(s));
		if (t.description() != null) box.getAccessibleContext().setAccessibleDescription("The server says: " + t.description());
		box.addActionListener(e -> toggle(s.name(), t.name(), box));
		switches.put(s.name() + "/" + t.name(), box);
		row.add(box, "spany, aligny top, gaptop 1");
		JLabel name = Labels.text(t.shown());
		Styles.classes(name, Styles.MONOSPACED);
		row.add(name, "split 2, growx 0");
		row.add(kindChip(t.kind()), "gapleft 8, growx 0, wrap");
		if (t.description() != null) {
			row.add(SelectableText.description(t.description()).small(), "skip 1, growx, wmin 0, w 10::");
		}
		return row;
	}

	static Chip kindChip(McpServer.Kind k) {
		return switch (k) {
			case READS -> new Chip("Reads", null, Tone.MUTED);
			case CHANGES -> new Chip("Changes things", null, Tone.WARNING);
			case UNKNOWN -> new Chip("Unclear", null, Tone.MUTED);
		};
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
			if (p.auth() == McpPresets.Auth.SIGN_IN) {
				row.add(new Chip("Sign-in coming soon", null, Tone.MUTED), "aligny center");
			} else if (added) {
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

	private void toggle(String server, String tool, JCheckBox box) {
		boolean on = box.isSelected();
		run(() -> host.setTool(server, tool, on), s -> {
			if (s == null) {
				box.setSelected(!on);
				setNote("Couldn't change that switch.", true);
				return;
			}
			replace(s);
			setNote((on ? "Your assistant may now use " : "Your assistant can no longer use ") + tool + ".", false);
		});
	}

	/** Switches a tool, for tests. */
	CompletableFuture<?> setSwitch(String server, String tool, boolean on) {
		JCheckBox box = switches.get(server + "/" + tool);
		box.setSelected(on);
		toggle(server, tool, box);
		return work;
	}

	private void replace(McpServer s) {
		List<McpServer> next = new ArrayList<>();
		for (McpServer o : servers) next.add(o.name().equals(s.name()) ? s : o);
		servers = next;
		rebuild();
	}

	/** Tests one server again: for the button and tests. */
	CompletableFuture<?> testNow(String name, JButton button) {
		if (button != null) {
			button.setEnabled(false);
			button.setText("Testing…");
		}
		return run(() -> host.test(name), out -> {
			if (out.test() != null) lastTests.put(name, out.test());
			if (out.server() != null) replace(out.server());
			else rebuild();
			setNote(out.problem() != null ? out.problem() : out.test().ok() ? out.test().words() : out.test().headline() + ".",
				!out.ok());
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
		CompletableFuture<Void> f = CompletableFuture.supplyAsync(background, w -> Thread.ofVirtual().start(w))
			.thenAcceptAsync(then, SwingUtilities::invokeLater)
			.exceptionally(e -> {
				SwingUtilities.invokeLater(() -> {
					primary.setEnabled(true);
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
		panel.add(Labels.text("Address"));
		panel.add(url, "wmin 280, wmax 400");
		panel.add(new JLabel());
		panel.add(SelectableText.description(ADDRESS_HINT).small().wrapAt(400), "wmin 0, wmax 400");
		panel.add(Labels.text("Token"));
		panel.add(token, "wmin 280, wmax 400");
		if (preset != null && preset.tokenHint() != null) {
			panel.add(new JLabel());
			panel.add(SelectableText.description(preset.tokenHint()).small().wrapAt(400), "wmin 0, wmax 400");
			if (preset.tokenUrl() != null) {
				panel.add(new JLabel());
				panel.add(Buttons.link("Create a token at " + preset.label(), () -> host.openLink(preset.tokenUrl())), "growx 0");
			}
		}
		JLabel alert = new JLabel(Lucide.icon("circle-alert", 14, Theme::warning));
		panel.add(alert, "aligny top, gaptop 8, align right");
		panel.add(SelectableText.description(HONEST).small().tone(Styles.WARNING).wrapAt(400), "wmin 0, wmax 400, gaptop 6");
		JLabel problem = Labels.small(" ", Styles.ERROR);
		problem.setVisible(false);
		panel.add(problem, "span 2, wmin 0, wmax 520");
		return new AddForm(panel, name, url, token, problem);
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
		JTextArea area = new JTextArea();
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
