package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.util.List;
import java.util.function.Consumer;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingWorker;

import tau.TokenPreset;
import tau.Tokens;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.Clipboard;
import tau.ui.components.Dialogs;
import tau.ui.components.EyeButton;
import tau.ui.components.Fields;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Theme;
import tau.ui.components.Times;
import tau.ui.components.Toast;
import tau.ui.components.Tone;
import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.util.JSON;
import convex.lattice.ALatticeComponent;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Access</b> settings page: every way another program reaches this
 * venue, each saying how it appears there. Its list is the owner's named
 * tokens ({@link Tokens}), followed live from the venue's token store, each
 * with its key (behind the passphrase, as a secret is), a new key and revoke.
 * <b>New access</b> starts with the kind: a named token for a tool, whose turns
 * name the token; a login as the owner, whose turns are the owner's; or a
 * login as the venue operator. A named token's key is kept by the venue and
 * shown again from the list; a login is shown once and kept nowhere. Below,
 * the login for local tools that {@link tau.ToolToken} keeps fresh.
 */
@SuppressWarnings("serial")
public final class AccessPanel extends SettingsPage {

	/** One of the owner's tokens, as the list shows it; {@code unrestricted} when it can do all the owner can. */
	/** A named token as listed; {@code expires} is in milliseconds since the epoch, or null for until revoked. */
	public record Row(String name, String scope, long created, String madeBy, boolean unrestricted, Long expires) {
		/** Whether it has stopped working by {@code now}, as the venue judges a key ({@code expires} is when it stops). */
		public boolean expired(long now) {
			return expires != null && now >= expires;
		}

		/** The lifetime it was made with, in milliseconds, which a new key starts again; null for until revoked. */
		public Long lifetime() {
			Long seconds = Tokens.lifetimeSeconds(expires, created);
			return (seconds == null) ? null : seconds * 1000;
		}
	}

	/** What the page can do; calls that may fail throw with a message fit to show. */
	public interface Host {
		/** The owner's tokens; empty while the venue is not up. */
		List<Row> tokens();

		/** Whether token {@code name} reaches collaboration rooms, as the Collaborate preset does. */
		default boolean reachesRooms(String name) {
			return false;
		}

		/**
		 * Each named token's tools and permissions, by name, for the reach
		 * map; a token accepted beyond the MCP endpoint maps to null.
		 */
		default java.util.Map<String, Tokens.Scope> tokenScopes() {
			return java.util.Map.of();
		}

		/** Where the page remembers whether its reach map was left open; nothing by default. */
		default tau.ui.components.Reveal.Memory memory() {
			return tau.ui.components.Reveal.Memory.NONE;
		}

		/** One of your agents' display names, by its id. */
		default String agentName(String id) {
			return id;
		}

		/** Opens the Rooms screen. */
		default void openRooms() {
		}

		/** The token store to follow, or null while the venue is not up. */
		ALatticeComponent<?> tokenStore();

		/** The owner's chat agent, which the presets name. */
		String chatAgentId();

		/** Makes a named token lasting {@code lifetimeSeconds}, or until revoked when null; returns its key. */
		String createToken(String name, Tokens.Scope scope, Long lifetimeSeconds) throws Exception;

		/** Gives a token a new key, starting its lifetime again, and returns the key. */
		String newTokenKey(String name) throws Exception;

		void revokeToken(String name) throws Exception;

		/** A token's key, after re-authenticating with the passphrase, which is wiped. */
		String revealTokenKey(String name, char[] passphrase) throws Exception;

		/** The passphrase remembered in plaintext on this computer, a fresh copy (null: none); the page wipes it. */
		char[] rememberedPassphrase();

		/** A login for {@code seconds}, as the owner or the venue operator, or null when none can be made. */
		String mintLogin(long seconds, boolean asOperator);

		boolean keepingToolToken();

		void keepToolToken(boolean keep);

		boolean keepingOperatorToken();

		void keepOperatorToken(boolean keep);

		/** The MCP endpoint a tool connects to, or null while the venue is not up. */
		default String mcpUrl() {
			return null;
		}

		/** Whether {@code key} works at the MCP endpoint, as a client would find. */
		default tau.ConnectTool.Test testConnection(String key) {
			String url = mcpUrl();
			return (url == null) ? new tau.ConnectTool.Test(tau.ConnectTool.Outcome.NOT_RUNNING, 0)
				: tau.ConnectTool.test(url, key);
		}
	}

	/** A kind of access, with how it appears to the venue. */
	private enum Kind {
		TOKEN("Named token for a tool (MCP)", "A key for one tool, with the tools and access you choose. "
			+ "What it does is shown under the token's name, so you can tell tools apart. It stops working when it expires, or when you revoke it."),
		LOGIN("Login as you", "A login that appears as you, with everything you can do. "
			+ "Shown once and kept nowhere; it stops working when it expires."),
		OPERATOR("Venue operator login (advanced)", "A login as the operator, the identity that runs your Home, for administration only. "
			+ "Shown once and kept nowhere; it stops working when it expires.");

		final String label;
		final String hint;

		Kind(String label, String hint) {
			this.label = label;
			this.hint = hint;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	/** A lifetime choice; {@code seconds} is null for until revoked, which only named tokens offer. */
	private record Exp(String label, Long seconds) {
		@Override
		public String toString() {
			return label;
		}
	}

	/** The scope picker's entries: the presets, then custom. */
	private static final String CUSTOM = "Custom…";
	private static final String MASK = "••••••••••••";

	private final Host host;
	/** What the named tokens reach, above their list. */
	private final tau.ui.orbit.ReachMap reachMap = new tau.ui.orbit.ReachMap();
	/** The quiet row that shows or hides the map: closed until opened, and remembered. */
	private final tau.ui.components.Reveal reach = new tau.ui.components.Reveal("reach", reachMap);
	/** The row and the map together, shown only while there are named tokens to draw. */
	private final JPanel reachSection = tau.ui.components.Panels.column();
	/** Each listed token's name label, so the map and the list mark the same token. */
	private final java.util.Map<String, JLabel> rowLabels = new java.util.HashMap<>();
	private final JPanel tokenList = new JPanel(new MigLayout(
		"insets 0, fillx, wrap 6, gapy 4", "[grow 25,fill]12[grow 75,fill]8[]2[]6[]4[]", ""));
	private final JComboBox<Kind> kind = new JComboBox<>(Kind.values());
	private final JLabel kindHint = Labels.allowHtml(Labels.small(" ")); // wraps its escaped hint
	private final JTextField name = new JTextField(16);
	private final JComboBox<Object> preset = new JComboBox<>();
	private final JLabel presetHint = Labels.allowHtml(Labels.small(" ")); // wraps its escaped hint
	private final TextArea tools = new TextArea(4, 34).placeholder("One operation per line, such as v/ops/covia/read");
	private final TextArea caps = new TextArea(4, 34).placeholder("A list of permissions, each {\"with\": a path, \"can\": an ability}");
	private final JComboBox<Exp> expiry = new JComboBox<>();
	/** A named token's lifetime; seconds null means until revoked. */
	private final JComboBox<Exp> tokenExpiry = new JComboBox<>();
	private final TextArea issued = new TextArea(3, 34).placeholder("The new key or login appears here");
	private final JButton copy = Buttons.small("Copy");
	private final JCheckBox keepToolToken = new JCheckBox("Keep a login as you for local tools");
	private final JCheckBox keepOperatorToken = new JCheckBox("Keep a venue operator login for local tools");
	// Connect a tool
	private final JComboBox<tau.ConnectTool.Client> client = new JComboBox<>(tau.ConnectTool.Client.values());
	private final JComboBox<TokenPreset> connectPreset = new JComboBox<>(TokenPreset.scoped().toArray(TokenPreset[]::new));
	private final JLabel connectPresetHint = Labels.allowHtml(Labels.small(" "));
	private final JComboBox<Exp> connectExpiry = new JComboBox<>();
	private final JButton connect = Buttons.primary("Make a token and its settings");
	private final JLabel connectWhere = Labels.small(" ");
	private final TextArea connectConfig = new TextArea(7, 34).placeholder("The settings for the tool appear here");
	private final JButton connectCopy = Buttons.small("Copy settings");
	private final JButton connectTest = Buttons.small("Test connection");
	private final JLabel connectResult = Labels.small(" ");
	private String connectKey;
	private Rows connectOutput;
	// Advanced
	private boolean advanced;
	private Rows advancedRows;
	private final JButton showAdvanced = Buttons.plain("Show advanced options…");
	/** The names of the tokens listed now, so a new token's name doesn't clash. */
	private java.util.Set<String> listed = java.util.Set.of();
	/** The form's parts for each kind, shown and hidden as one. */
	private Rows tokenRows, customRows, loginRows;
	private Watcher.Watch<?> watch;
	/** Bumped on every rebuild of the list, so a slow reveal never lands on replaced rows. */
	private long version;

	public AccessPanel(Host host) {
		super("Create");
		this.host = host;
		build();
		if (host.keepingToolToken() || host.keepingOperatorToken()) showAdvanced(); // a choice made already stays in view
		keepToolToken.setSelected(host.keepingToolToken());
		keepToolToken.addActionListener(e -> host.keepToolToken(keepToolToken.isSelected()));
		keepOperatorToken.setSelected(host.keepingOperatorToken());
		keepOperatorToken.addActionListener(e -> host.keepOperatorToken(keepOperatorToken.isSelected()));
	}

	private void build() {
		buildConnect();
		tokenList.setOpaque(false);
		group("Named tokens");
		reachMap.onSelect(this::markRow);
		reach.setToolTipText("What each named token's tools may reach");
		reach.remembered(host.memory(), "access.reach");
		reachSection.add(reach);
		reachSection.add(reach.body());
		reachSection.setVisible(false);
		addSpan(reachSection);
		addSpan(tokenList);

		group("New access");
		kind.setModel(new DefaultComboBoxModel<>(new Kind[] { Kind.TOKEN }));
		kind.addActionListener(e -> showKind());
		addField("Kind", kind);
		addSpan(kindHint);

		preset.addActionListener(e -> showPreset());
		tokenRows = rows(() -> {
			addField("Name", "Lower-case letters, digits and hyphens, such as claude-code. What the tool does is shown under this name.", name);
			addField("Access", "What the token's tools are, and what they may reach", preset);
			addSpan(presetHint);
			addField("Expires in", "How long the token works; a new key starts it again, and revoking ends it sooner", tokenExpiry);
		});
		JScrollPane toolsScroll = new JScrollPane(tools);
		JScrollPane capsScroll = new JScrollPane(caps);
		customRows = rows(() -> {
			addFieldTop("Tools", toolsScroll);
			addFieldTop("Permissions", capsScroll);
		});
		Styles.classes(tools, Styles.MONOSPACED);
		Styles.classes(caps, Styles.MONOSPACED);

		expiry.setModel(new DefaultComboBoxModel<>(new Exp[] {
			new Exp("5 minutes", 300L),
			new Exp("1 hour", 3600L),
			new Exp("1 day", 86_400L),
			new Exp("30 days", 2_592_000L),
		}));
		expiry.setSelectedIndex(1);
		tokenExpiry.setModel(new DefaultComboBoxModel<>(new Exp[] {
			new Exp("1 day", 86_400L),
			new Exp("7 days", 604_800L),
			new Exp("30 days", Tokens.DEFAULT_LIFETIME_SECONDS),
			new Exp("90 days", 7_776_000L),
			new Exp("Until revoked", null),
		}));
		tokenExpiry.setSelectedIndex(2);
		loginRows = rows(() -> addField("Expires in", "How long the login stays valid", expiry));

		issued.setEditable(false);
		issued.setLineWrap(true);
		Styles.classes(issued, Styles.MONOSPACED);
		JScrollPane issuedScroll = new JScrollPane(issued);
		addSpan(issuedScroll, "h 72!, gaptop 6");
		JPanel issuedRow = new JPanel(new MigLayout("insets 0", "[]8[]", ""));
		issuedRow.setOpaque(false);
		issuedRow.add(copy);
		issuedRow.add(primary);
		addSpanLeft(issuedRow);
		copy.setEnabled(false);
		copy.setToolTipText("Copy it to the clipboard");
		copy.addActionListener(e -> Clipboard.copy(issued.getText(), copy));
		primary.setToolTipText("Create the access chosen above");
		onPrimary(this::onCreate);

		group("Advanced");
		JLabel advancedWarning = Labels.allowHtml(new JLabel());
		warn(advancedWarning, "Anyone holding one of these acts as you in all but name");
		advancedWarning.setText("<html>" + Labels.escape("Logins as you or as the venue, and the Unrestricted preset, "
			+ "can do everything you can. Give a tool a named token above instead whenever it will do.") + "</html>");
		addSpan(advancedWarning);
		showAdvanced.addActionListener(e -> {
			if (Dialogs.confirmDanger(this, "Show advanced options",
				"These give a tool everything you can do: a login as you, a login as the venue operator, and the "
				+ "Unrestricted preset. Anyone with one can read your secrets and act as you. Show them?")) showAdvanced();
		});
		addSpanLeft(showAdvanced);
		endGroup();
		advancedRows = section(this::buildLocalTools);
		advancedRows.setVisible(false);

		fillPresets();
		showKind();
	}

	private void buildLocalTools() {
		keepToolToken.setOpaque(false);
		keepToolToken.setToolTipText("Renewed every hour while " + APP_NAME + " runs, and removed when it quits");
		group("Local tools");
		addField("Login", "While " + APP_NAME + " runs, keeps a login as you, valid for a day, in tool-token.json in "
			+ "your data folder, for tools on this computer such as Claude Code to read when they connect. Their turns "
			+ "show as you. Like a remembered passphrase, anyone who can read your files can use it.", keepToolToken);
		keepOperatorToken.setOpaque(false);
		keepOperatorToken.setToolTipText("Renewed every hour while " + APP_NAME + " runs, and removed when it quits");
		addField("Operator", "While " + APP_NAME + " runs, keeps a venue operator login, valid for a day, in "
			+ "operator-token.json in your data folder. A tool that reads it can do whatever the venue itself may: "
			+ "manage users, adapters and the venue's secrets, and relaunch " + APP_NAME + ", as the daily "
			+ "self-improvement loop does.", keepOperatorToken);
		JLabel operatorWarning = new JLabel("Acts as the venue itself: anyone who can read your files can use it");
		warn(operatorWarning, "Keep it only on a computer nobody else signs in to");
		addSpan(operatorWarning);
		endGroup();
	}

	/** Reveals the advanced kinds, the Unrestricted preset, and the local-tool logins, after the warning. */
	void showAdvanced() {
		if (advanced) return;
		advanced = true;
		kind.setModel(new DefaultComboBoxModel<>(Kind.values()));
		Object chosen = preset.getSelectedItem();
		fillPresets();
		if (chosen != null) preset.setSelectedItem(chosen);
		showAdvanced.setVisible(false);
		advancedRows.setVisible(true);
		showKind();
	}

	/** Whether the advanced options show, for tests. */
	boolean advancedShown() {
		return advanced;
	}

	/** The kinds of access and the presets offered now, by their constants' names, for tests. */
	java.util.List<String> offered() {
		java.util.List<String> out = new java.util.ArrayList<>();
		for (int i = 0; i < kind.getItemCount(); i++) out.add(kind.getItemAt(i).name());
		for (int i = 0; i < preset.getItemCount(); i++) {
			if (preset.getItemAt(i) instanceof TokenPreset p) out.add(p.name());
		}
		return out;
	}

	// ------------------------------------------------------------------
	// Connect a tool
	// ------------------------------------------------------------------

	private void buildConnect() {
		group("Connect a tool");
		addSpan(Labels.allowHtml(Labels.small("<html>" + Labels.escape("Pick the tool. " + APP_NAME + " makes it a "
			+ "named token with only the access you choose, and gives you its settings to paste.") + "</html>")));
		addField("Tool", client);
		connectPreset.setSelectedItem(tau.ConnectTool.DEFAULT_PRESET);
		connectPreset.addActionListener(e -> showConnectPreset());
		addField("Access", "What the token's tools are, and what they may reach", connectPreset);
		addSpan(connectPresetHint);
		connectExpiry.setModel(new DefaultComboBoxModel<>(new Exp[] {
			new Exp("1 day", 86_400L),
			new Exp("7 days", 604_800L),
			new Exp("30 days", Tokens.DEFAULT_LIFETIME_SECONDS),
			new Exp("90 days", 7_776_000L),
		}));
		connectExpiry.setSelectedIndex(2);
		addField("Expires in", "How long the token works before you make a new one; revoking ends it sooner", connectExpiry);
		connect.addActionListener(e -> onConnect());
		addSpanLeft(connect);
		connectConfig.setEditable(false);
		connectConfig.setLineWrap(true);
		Styles.classes(connectConfig, Styles.MONOSPACED);
		connectCopy.addActionListener(e -> Clipboard.copy(connectConfig.getText(), connectCopy));
		connectTest.addActionListener(e -> onTestConnection());
		connectOutput = rows(() -> {
			addSpan(connectWhere);
			addSpan(new JScrollPane(connectConfig), "h 150!");
			JPanel buttons = new JPanel(new MigLayout("insets 0", "[]8[]12[grow,fill]", ""));
			buttons.setOpaque(false);
			buttons.add(connectCopy);
			buttons.add(connectTest);
			buttons.add(connectResult, "wmin 0");
			addSpan(buttons);
		});
		connectOutput.setVisible(false);
		showConnectPreset();
	}

	private void showConnectPreset() {
		TokenPreset p = (TokenPreset) connectPreset.getSelectedItem();
		if (p == null) return;
		String words = p.description() + (p.asksTheAssistant() ? ". " + TokenPreset.RUNS_COMMANDS : ".");
		connectPresetHint.setText("<html>" + Labels.escape(words) + "</html>");
		Styles.classes(connectPresetHint, Styles.SMALL, Styles.MUTED);
		connectPresetHint.setIcon(null);
		if (p.asksTheAssistant()) warn(connectPresetHint, TokenPreset.RUNS_COMMANDS);
	}

	/** A name for {@code c}'s token that no listed token has: its own, then -2, -3… */
	String connectName(tau.ConnectTool.Client c) {
		String base = c.tokenName;
		if (!listed.contains(base)) return base;
		for (int i = 2;; i++) if (!listed.contains(base + "-" + i)) return base + "-" + i;
	}

	/** Chooses a tool to connect, for tests and screenshots. */
	void chooseClient(tau.ConnectTool.Client c) {
		client.setSelectedItem(c);
	}

	private void onConnect() {
		tau.ConnectTool.Client c = (tau.ConnectTool.Client) client.getSelectedItem();
		TokenPreset p = (TokenPreset) connectPreset.getSelectedItem();
		Exp lifetime = (Exp) connectExpiry.getSelectedItem();
		String url = host.mcpUrl();
		if (url == null) {
			setNote("Couldn't make a token: your Home isn't running yet. Nothing was made; try again in a moment.", true);
			return;
		}
		String tokenName = connectName(c);
		Tokens.Scope scope = p.scope(host.chatAgentId());
		connect.setEnabled(false);
		new SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() throws Exception {
				return host.createToken(tokenName, scope, lifetime.seconds());
			}

			@Override
			protected void done() {
				connect.setEnabled(true);
				try {
					showConnected(c, tokenName, url, get());
				} catch (java.util.concurrent.ExecutionException e) {
					problem(null, e);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				reload();
			}
		}.execute();
	}

	/** Shows {@code c}'s settings for the token just made. */
	void showConnected(tau.ConnectTool.Client c, String tokenName, String url, String key) {
		connectKey = key;
		connectConfig.setText(tau.ConnectTool.config(c, url, key, tau.ConnectTool.javaPath(), tau.ConnectTool.jarPath()));
		connectConfig.setCaretPosition(0);
		connectWhere.setText(c.where + ". What it does is shown as " + tokenName + ".");
		connectResult.setText(" ");
		connectOutput.setVisible(true);
		setNote("Made " + tokenName + ". The settings carry its key: keep them out of shared files.", false);
		revalidate();
		repaint();
	}

	/** Connects the chosen tool as the button does: for tests and screenshots. */
	void connectNow() {
		onConnect();
	}

	/** Tests the connection as the button does: for screenshots. */
	void testNow() {
		onTestConnection();
	}

	/** The settings shown for the last tool connected, for tests. */
	String connectSettings() {
		return connectConfig.getText();
	}

	private void onTestConnection() {
		String key = connectKey;
		if (key == null) return;
		connectTest.setEnabled(false);
		connectResult.setText("Testing…");
		new SwingWorker<tau.ConnectTool.Test, Void>() {
			@Override
			protected tau.ConnectTool.Test doInBackground() {
				return host.testConnection(key);
			}

			@Override
			protected void done() {
				connectTest.setEnabled(true);
				try {
					tau.ConnectTool.Test t = get();
					connectResult.setText(t.words());
					Styles.classes(connectResult, Styles.SMALL,
						t.outcome() == tau.ConnectTool.Outcome.WORKS ? Styles.SUCCESS : Styles.ERROR);
				} catch (Exception e) {
					connectResult.setText(tau.ui.Problems.describe(e).line());
				}
			}
		}.execute();
	}

	private void fillPresets() {
		DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<>();
		for (TokenPreset p : advanced ? java.util.List.of(TokenPreset.values()) : TokenPreset.scoped()) model.addElement(p);
		model.addElement(CUSTOM);
		preset.setModel(model);
		preset.setRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index,
					boolean selected, boolean focused) {
				super.getListCellRendererComponent(list, value, index, selected, focused);
				setIcon((value instanceof TokenPreset p && p.dangerous()) ? warningIcon() : null);
				return this;
			}
		});
		preset.setSelectedIndex(0);
	}

	private static javax.swing.Icon warningIcon() {
		return Lucide.icon("circle-alert", 14, Theme::warning);
	}

	/** Marks {@code label} as a warning: the warning sign, its colour, and why in its tooltip. */
	private static void warn(JLabel label, String why) {
		label.setIcon(warningIcon());
		Styles.classes(label, Styles.SMALL, Styles.WARNING);
		label.setToolTipText(why);
	}

	private void showKind() {
		Kind k = (Kind) kind.getSelectedItem();
		kindHint.setText("<html>" + Labels.escape(k.hint) + "</html>");
		boolean token = k == Kind.TOKEN;
		tokenRows.setVisible(token);
		loginRows.setVisible(!token);
		showPreset();
	}

	/** Shows the chosen preset's line; choosing custom opens its tools and caps, starting from the last preset. */
	private void showPreset() {
		boolean token = kind.getSelectedItem() == Kind.TOKEN;
		Object chosen = preset.getSelectedItem();
		boolean custom = CUSTOM.equals(chosen);
		presetHint.setIcon(null);
		Styles.classes(presetHint, Styles.SMALL, Styles.MUTED);
		presetHint.setToolTipText(null);
		if (chosen instanceof TokenPreset p) {
			String words = p.description() + (p.asksTheAssistant() ? ". " + TokenPreset.RUNS_COMMANDS : "");
			presetHint.setText("<html>" + Labels.escape(words) + "</html>");
			if (p.dangerous() || p.asksTheAssistant()) warn(presetHint, null);
			Tokens.Scope scope = p.scope(host.chatAgentId());
			tools.setText(String.join("\n", scope.tools().stream().map(String::valueOf).toList()));
			caps.setText(JSON.toStringPretty(scope.caps()));
		} else {
			presetHint.setText("Any tools, within the permissions you write; it starts from the preset you last chose.");
		}
		customRows.setVisible(token && custom);
		revalidate();
		repaint();
	}

	/** Follows the token store while the page shows, re-reading the list off the event thread on each change. */
	public void bind() {
		if (watch != null) watch.close();
		ALatticeComponent<?> store = host.tokenStore();
		watch = (store == null) ? null : Watcher.watch(tokenList, store, value -> reload());
		reload();
	}

	private void reload() {
		new SwingWorker<Object[], Void>() {
			@Override
			protected Object[] doInBackground() {
				List<Row> rows = host.tokens();
				java.util.Map<String, Tokens.Scope> scopes = rows.isEmpty() ? java.util.Map.of() : host.tokenScopes();
				return new Object[] { rows, reachModel(rows, scopes, host::agentName) };
			}

			@Override
			@SuppressWarnings("unchecked")
			protected void done() {
				try {
					Object[] got = get();
					show((List<Row>) got[0]);
					reachMap.setModel((tau.ui.orbit.ReachMap.Model) got[1]);
				} catch (Exception e) {
					show(List.of());
					reachMap.setModel(tau.ui.orbit.ReachMap.Model.EMPTY);
				}
				reachSection.setVisible(!reachMap.model().tokens().isEmpty());
				markRow(reachMap.marked());
			}
		}.execute();
	}

	/**
	 * The reach map for the named tokens listed: each token's lines from its
	 * own tools and permissions alone. A token accepted beyond the MCP
	 * endpoint has one solid line, to "Beyond MCP"; a token with nothing
	 * known about it is left off, never drawn with no lines. Only the named
	 * tokens are drawn; a login is never kept, so it is never among them.
	 */
	static tau.ui.orbit.ReachMap.Model reachModel(List<Row> rows, java.util.Map<String, Tokens.Scope> scopes,
			java.util.function.Function<String, String> agentName) {
		List<tau.ui.orbit.ReachMap.Token> tokens = new java.util.ArrayList<>();
		for (Row r : rows) {
			if (!scopes.containsKey(r.name())) continue;
			Tokens.Scope scope = scopes.get(r.name());
			List<tau.ui.orbit.ReachMap.Line> lines = (scope == null) ? tau.ui.orbit.ReachMap.beyond()
				: tau.ui.orbit.ReachMap.reach(scope, agentName);
			if (lines.isEmpty()) continue;
			tokens.add(new tau.ui.orbit.ReachMap.Token(r.name(), r.expires(), lines));
		}
		return tau.ui.orbit.ReachMap.Model.of(tokens);
	}

	/** Marks token {@code name}'s row, a token chosen in the map, and brings it into view. */
	private void markRow(String name) {
		for (java.util.Map.Entry<String, JLabel> e : rowLabels.entrySet()) {
			boolean on = e.getKey().equals(name);
			Styles.classes(e.getValue(), Styles.MONOSPACED, on ? Styles.STRONG : Styles.MONOSPACED);
			if (on) e.getValue().scrollRectToVisible(new java.awt.Rectangle(0, 0, e.getValue().getWidth(), e.getValue().getHeight() * 3));
		}
	}

	/** The reach map, for tests. */
	tau.ui.orbit.ReachMap reachMap() {
		return reachMap;
	}

	/** The row that shows or hides the reach map, for tests and captures. */
	public tau.ui.components.Reveal reach() {
		return reach;
	}

	/** Whether the row and its map are on the page at all: only with named tokens to draw. For tests. */
	boolean reachOffered() {
		return reachSection.isVisible();
	}

	private void show(List<Row> tokens) {
		version++;
		listed = tokens.stream().map(Row::name).collect(java.util.stream.Collectors.toSet());
		tokenList.removeAll();
		rowLabels.clear();
		if (tokens.isEmpty()) {
			tokenList.add(Labels.small("No named tokens yet: make one below, under New access."), "span 6");
		} else {
			for (Row row : tokens) addRow(row);
		}
		tokenList.revalidate();
		tokenList.repaint();
	}

	private void addRow(Row row) {
		JLabel label = Styles.classes(new JLabel(row.name()), Styles.MONOSPACED);
		rowLabels.put(row.name(), label);
		label.setToolTipText("Mark its reach in the map, when the map is shown");
		label.addMouseListener(new java.awt.event.MouseAdapter() {
			@Override
			public void mouseClicked(java.awt.event.MouseEvent e) {
				reachMap.setMarked(row.name());
				markRow(row.name());
			}
		});
		boolean expired = row.expired(System.currentTimeMillis());
		JLabel details = Labels.small(row.scope() + " · made " + Times.absolute(row.created()) + " by " + row.madeBy()
			+ " · " + (row.expires() == null ? "until revoked"
				: (expired ? "expired " : "expires ") + Times.absolute(row.expires())));
		if (row.unrestricted()) warn(details, "It can do everything you can: keep its key like your passphrase");
		if (host.reachesRooms(row.name())) {
			// A token on the Collaborate preset reads and posts in every room: say so, a step from Rooms.
			details.setText(details.getText() + " · reaches every room");
		}
		SelectableText key = new SelectableText(MASK).mono().muted();
		EyeButton eye = new EyeButton("Show the key (asks for your passphrase)", "Hide the key", 16);
		JButton copyKey = Buttons.icon(Lucide.icon("copy", 16, Theme::muted),
			"Copy the key (asks for your passphrase while it is hidden)");
		// A new key makes the token afresh: its lifetime starts again, expired or not.
		String lasts = (row.lifetime() == null) ? "lasting until you revoke it"
			: "working for " + Times.elapsed(row.lifetime()) + " from now";
		JButton renew = Buttons.small("New key");
		renew.setToolTipText("A new key for this token, " + lasts + ". The old key, and work it started, stop at once, so the tool needs the new one.");
		JButton revoke = Buttons.small("Revoke");
		revoke.setToolTipText("Stop this token working, on work it already started too");
		final String[] shown = { null };

		eye.addActionListener(e -> {
			if (shown[0] != null) {
				shown[0] = null;
				key.setText(MASK);
				eye.setShown(false);
				return;
			}
			fetchGated(row.name(), "show the key of", eye, k -> {
				shown[0] = k;
				key.setText(k);
				eye.setShown(true);
				setNote("Shown until you hide it or leave this page.", false);
			});
		});
		copyKey.addActionListener(e -> {
			if (shown[0] != null) {
				Clipboard.copy(shown[0], copyKey);
				return;
			}
			fetchGated(row.name(), "copy the key of", copyKey, k -> {
				Clipboard.copy(k);
				clearNote();
				Toast.show(copyKey, "Copied without showing it", "check", Tone.SUCCESS);
			});
		});
		renew.addActionListener(e -> {
			if (!Dialogs.confirmDanger(this, "New key", "Give \"" + row.name() + "\" a new key, " + lasts + "? "
				+ "The old key stops working at once, and so does work it started: paste the new one into the tool using it.")) return;
			act(() -> host.newTokenKey(row.name()), k -> showIssued(k,
				"New key for " + row.name() + ", " + lasts + ". Paste it into the tool in place of the old one."));
		});
		revoke.addActionListener(e -> {
			if (!Dialogs.confirmDanger(this, "Revoke token", "Revoke \"" + row.name() + "\"? "
				+ "Its key stops working at once, on work it already started too.")) return;
			act(() -> {
				host.revokeToken(row.name());
				return null;
			}, k -> setNote("Revoked " + row.name() + ".", false));
		});

		tokenList.add(label, "wmin 0");
		tokenList.add(key, "growx, wmin 0");
		tokenList.add(eye);
		tokenList.add(copyKey);
		tokenList.add(renew);
		tokenList.add(revoke);
		if (host.reachesRooms(row.name())) {
			tokenList.add(details, "span 6, split 2, gaptop 0, gapbottom 8, wmin 0");
			// The link keeps its whole width; the line beside it gives way.
			tokenList.add(Buttons.link("Open Rooms", host::openRooms), "gapbottom 8, growx 0, wmin pref");
		} else {
			tokenList.add(details, "span 6, gaptop 0, gapbottom 8, wmin 0");
		}
	}

	private void onCreate() {
		Kind k = (Kind) kind.getSelectedItem();
		if (k != Kind.TOKEN) {
			Exp sel = (Exp) expiry.getSelectedItem();
			String jwt = host.mintLogin(sel.seconds(), k == Kind.OPERATOR);
			if (jwt == null) {
				clearIssued();
				setNote("Couldn't make a login: your Home isn't running yet. Nothing was made; try again in a moment.", true);
				return;
			}
			showIssued(jwt, "A login " + (k == Kind.OPERATOR ? "as the venue operator" : "as you")
				+ ", valid for " + sel.label() + ". Treat it like a password: it isn't kept.");
			return;
		}
		String tokenName = name.getText().trim();
		if (!tokenName.matches("[a-z0-9-]{1,64}")) {
			setNote("A token's name is lower-case letters, digits, and hyphens.", true);
			Fields.flag(name);
			return;
		}
		Tokens.Scope scope;
		try {
			scope = chosenScope();
		} catch (IllegalArgumentException e) {
			setNote(e.getMessage(), true);
			return;
		}
		Exp lifetime = (Exp) tokenExpiry.getSelectedItem();
		act(() -> host.createToken(tokenName, scope, lifetime.seconds()), key -> {
			name.setText("");
			showIssued(key, "Made " + tokenName + ". Paste the key into the tool's MCP settings as "
				+ "Authorization: Bearer; it is shown again from the list.");
		});
	}

	/** The scope chosen: a preset's, or the custom tools and caps as written. */
	private Tokens.Scope chosenScope() {
		Object chosen = preset.getSelectedItem();
		if (chosen instanceof TokenPreset p) return p.scope(host.chatAgentId());
		AVector<ACell> ops = Vectors.empty();
		for (String line : tools.getText().split("\\R")) {
			if (!line.isBlank()) ops = ops.conj(Strings.create(line.trim()));
		}
		if (ops.isEmpty()) throw new IllegalArgumentException("A custom token needs at least one tool.");
		ACell parsed;
		try {
			parsed = JSON.parse(caps.getText().trim());
		} catch (RuntimeException e) {
			throw new IllegalArgumentException("The permissions aren't valid JSON: " + "check the brackets and quotes.", e);
		}
		if (parsed == null) throw new IllegalArgumentException("A custom token needs its permissions: \"unrestricted\" or a list.");
		return new Tokens.Scope(ops, parsed);
	}

	/** Runs {@code call} off the event thread, then hands its result to {@code then}, or shows its failure. */
	private void act(java.util.concurrent.Callable<String> call, Consumer<String> then) {
		primary.setEnabled(false);
		new SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() throws Exception {
				return call.call();
			}

			@Override
			protected void done() {
				primary.setEnabled(true);
				try {
					then.accept(get());
				} catch (java.util.concurrent.ExecutionException e) {
					problem("Couldn't make that change.", e);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				reload();
			}
		}.execute();
	}

	private void showIssued(String key, String what) {
		issued.setText(key);
		issued.setCaretPosition(0);
		copy.setEnabled(true);
		setNote(what, false);
	}

	private void clearIssued() {
		issued.setText("");
		copy.setEnabled(false);
	}

	/**
	 * The passphrase gate for a token's key, as for a secret: prompts unless
	 * the passphrase is remembered on this computer, re-authenticates off the
	 * event thread, and hands the key to {@code use}.
	 */
	private void fetchGated(String token, String verb, JButton trigger, Consumer<String> use) {
		char[] entered = host.rememberedPassphrase();
		if (entered == null) {
			JPasswordField pass = new JPasswordField(24);
			if (!Dialogs.confirmDanger(this,
				"Enter your " + APP_NAME + " passphrase to " + verb + " \"" + token + "\"", pass)) return;
			entered = pass.getPassword();
			pass.setText("");
			if (entered.length == 0) return;
		}
		char[] passphrase = entered;
		long v = version;
		trigger.setEnabled(false);
		setNote("Checking your passphrase…", false);
		new SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() throws Exception {
				return host.revealTokenKey(token, passphrase);
			}

			@Override
			protected void done() {
				java.util.Arrays.fill(passphrase, '\0');
				trigger.setEnabled(true);
				if (version != v) return; // the list was rebuilt meanwhile
				try {
					use.accept(get());
				} catch (java.util.concurrent.ExecutionException ex) {
					problem("Couldn't read the key.", ex);
				} catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}
		}.execute();
	}

	/**
	 * Shows a failure in the note: {@code lead} when nothing more specific is
	 * known (and given), else what happened and what to try. A refusal is calm,
	 * never in the error colour.
	 */
	private void problem(String lead, Throwable e) {
		tau.ui.Problems.Problem p = tau.ui.Problems.describe(e);
		String text = (lead != null && p.kind() == tau.ui.Problems.Kind.OTHER) ? lead + " " + p.tryThis() : p.line();
		setNote(text, !p.calm());
	}

	/** Drops every key or login shown, and stops following the store, when the user logs out or switches. */
	public void clearSensitive() {
		if (watch != null) watch.close();
		watch = null;
		version++;
		tokenList.removeAll();
		tokenList.revalidate();
		tokenList.repaint();
		clearIssued();
		clearNote();
	}
}
