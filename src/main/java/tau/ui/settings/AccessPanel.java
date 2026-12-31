package tau.ui.settings;

import static tau.Tau.APP_NAME;

import java.util.List;
import java.util.function.Consumer;

import javax.swing.ButtonGroup;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

import tau.ConnectTool;
import tau.Privilege;
import tau.PrivilegeWords;
import tau.TokenPreset;
import tau.Tokens;
import tau.ui.binding.Watcher;
import tau.ui.components.Buttons;
import tau.ui.components.Clipboard;
import tau.ui.components.Dialogs;
import tau.ui.components.EyeButton;
import tau.ui.components.HintLabel;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Theme;
import tau.ui.components.Times;
import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.util.JSON;
import convex.lattice.ALatticeComponent;
import net.miginfocom.swing.MigLayout;

/**
 * The <b>Access</b> settings page: every tool that reaches this venue with a
 * named token ({@link Tokens}), listed first and followed live from the
 * venue's token store, each with its key (behind the passphrase, as a secret
 * is), a new key and revoke, and their reach folded beneath. The page's one
 * action, <b>Connect a tool…</b>, asks for the tool, its access, its lifetime
 * and its name, makes the named token, and shows the settings to paste with a
 * connection test. Custom tools and permissions are one of its access
 * choices. Below them is who may do the privileged things agents do through
 * Tau, one choice each ({@link Privilege}). Logins (as the owner or as the venue operator), the Unrestricted
 * preset, keys that last until revoked, and the logins kept for local tools
 * ({@link tau.ToolToken}) are behind <b>Show advanced options…</b>, with its
 * warning and confirmation. A key or login just made shows on a card at the
 * top of the page until dismissed; a login is kept nowhere.
 */
@SuppressWarnings("serial")
public final class AccessPanel extends SettingsPage {

	/**
	 * A named token as listed; {@code expires} is in milliseconds since the
	 * epoch, or null for until revoked, and {@code everyRoom} is whether it
	 * reaches every collaboration room of the owner's.
	 */
	public record Row(String name, String scope, long created, String madeBy, boolean unrestricted, Long expires, boolean everyRoom, String fingerprint) {
		public Row(String name, String scope, long created, String madeBy, boolean unrestricted, Long expires) {
			this(name, scope, created, madeBy, unrestricted, expires, false, null);
		}

		/** Whether it has stopped working by {@code now}, as the venue judges a key ({@code expires} is when it stops). */
		public boolean expired(long now) {
			return expires != null && now >= expires;
		}

		/** The lifetime it was made with, in milliseconds, which a new key starts again; null for until revoked. */
		public Long lifetime() {
			Long seconds = Tokens.lifetimeSeconds(expires, created);
			return (seconds == null) ? null : seconds * 1000;
		}

		/** Whether the owner made it, so can give it a new key: a token an agent made is the agent's to renew. */
		public boolean madeByOwner() {
			return "you".equals(madeBy);
		}
	}

	/** Who the owner lets do one privileged thing, and the agents granted it, by name. */
	public record Permission(Privilege privilege, Privilege.Who who, List<String> holders) {
	}

	/** What the page can do; calls that may fail throw with a message fit to show. */
	public interface Host {
		/** The owner's tokens; empty while the venue is not up. */
		List<Row> tokens();

		default List<tau.rooms.Rooms.Room> collaborationRooms() {
			return List.of();
		}

		/**
		 * Each named token's tools and permissions, by name, for the reach
		 * map; a token accepted beyond the MCP endpoint maps to null.
		 */
		default java.util.Map<String, Tokens.Scope> tokenScopes() {
			return java.util.Map.of();
		}

		/** Each privileged thing agents may do, as it stands; empty while the venue is not up. */
		default List<Permission> permissions() {
			return List.of();
		}

		/** Sets who may do a privileged thing. */
		default void setPermission(Privilege privilege, Privilege.Who who) throws Exception {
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

		/** The per-agent A2A endpoint for the owner's assistant, or null while the venue is not up. */
		default String a2aUrl() {
			String mcp = mcpUrl();
			return (mcp == null) ? null : mcp.replaceAll("/mcp$", "/a2a");
		}

		/** Whether {@code key} works at the MCP endpoint, as a client would find. */
		default ConnectTool.Test testConnection(String key) {
			String url = mcpUrl();
			return (url == null) ? new ConnectTool.Test(ConnectTool.Outcome.NOT_RUNNING, 0)
				: ConnectTool.test(url, key);
		}
	}

	/** A lifetime choice; {@code seconds} is null for until revoked, which only the advanced options offer. */
	private record Exp(String label, Long seconds) {
		@Override
		public String toString() {
			return label;
		}
	}

	/** The access picker's last entry: write the tools and permissions. */
	private static final String CUSTOM = "Custom…";
	private static final String MASK = "••••••••••••";
	/** A token's name, as the venue accepts it. */
	private static final String NAME_PATTERN = "[a-z0-9-]{1,64}";
	/** The tools the Tool list offers by name; any other MCP client is one of the two generic entries. */
	private static final ConnectTool.Client[] TOOLS = { ConnectTool.Client.ANTIGRAVITY, ConnectTool.Client.CLAUDE_CODE,
		ConnectTool.Client.CLAUDE_DESKTOP, ConnectTool.Client.A2A, ConnectTool.Client.OTHER_HTTP,
		ConnectTool.Client.OTHER_STDIO };
	private static final String JSON_FORMAT = "JSON (most clients)";
	private static final String TOML_FORMAT = "TOML (clients set up in a .toml file)";
	private static final Exp UNTIL_REVOKED = new Exp("Until revoked", null);

	private final Host host;
	/** What the named tokens reach, below their list. */
	private final tau.ui.orbit.ReachMap reachMap = new tau.ui.orbit.ReachMap();
	/** The quiet row that shows or hides the map: closed until opened, and remembered. */
	private final tau.ui.components.Reveal reach = new tau.ui.components.Reveal("reach", reachMap);
	/** The row and the map together, shown only while there are named tokens to draw. */
	private final JPanel reachSection = tau.ui.components.Panels.column();
	/** Each listed token's name label, so the map and the list mark the same token. */
	private final java.util.Map<String, JLabel> rowLabels = new java.util.HashMap<>();
	private final JPanel tokenList = new JPanel(new MigLayout(
		"insets 0, fillx, wrap 6, gapy 4", "[grow 25,fill]12[grow 75,fill]8[]2[]6[]4[]", ""));

	// What was just made: a card at the top until dismissed
	private final tau.ui.components.Card made = new tau.ui.components.Card();
	private final JLabel madeTitle = Labels.allowHtml(Labels.text(" "));
	private final SelectableText madeWhere = SelectableText.description(" ").small();
	private final TextArea madeText = new TextArea(5, 34);
	private final JButton madeCopy = Buttons.small("Copy");
	private final JButton madeTest = Buttons.small("Test connection");
	private final JLabel madeResult = Labels.small(" ");
	private final JButton madeDone = Buttons.small("Done");
	/** The key the card's connection test uses: the token just made, or null when the card shows a login. */
	private String madeKey;

	// Connect a tool: the dialog's form
	private final JPanel connectForm = new JPanel(new MigLayout("insets 0, wrap 2, fillx, hidemode 3, gapy 6",
		"[]12[grow,fill]", ""));
	private final JComboBox<ConnectTool.Client> client = new JComboBox<>(TOOLS);
	private final JComboBox<String> format = new JComboBox<>(new String[] { JSON_FORMAT, TOML_FORMAT });
	private final JLabel formatLabel = Labels.text("Format");
	private final JLabel clientHint = Labels.allowHtml(Labels.small(" "));
	private final JComboBox<Object> connectPreset = new JComboBox<>();
	private final JLabel roomLabel = Labels.text("Room");
	private final JComboBox<tau.rooms.Rooms.Room> connectRoom = new JComboBox<>();
	private final JLabel connectPresetHint = Labels.allowHtml(Labels.small(" "));
	private final TextArea tools = new TextArea(4, 34).placeholder("One operation per line, such as v/ops/covia/read");
	private final TextArea caps = new TextArea(4, 34).placeholder("A list of permissions, each {\"with\": a path, \"can\": an ability}");
	private final JLabel toolsLabel = Labels.text("Tools");
	private final JLabel capsLabel = Labels.text("Permissions");
	private JScrollPane toolsScroll;
	private JScrollPane capsScroll;
	private final JComboBox<Exp> connectExpiry = new JComboBox<>();
	private final JTextField connectName = new JTextField(16);
	private final JLabel nameCheck = Labels.small(" ");
	/** Whether the owner typed a name, so choosing another tool leaves it alone. */
	private boolean nameTyped;
	/** Set while the page itself fills the name, so that doesn't count as typing. */
	private boolean fillingName;

	// What agents may do: a choice and its hint for each privileged thing
	private final java.util.Map<Privilege, JComboBox<PrivilegeWords.Choice>> permissions = new java.util.EnumMap<>(Privilege.class);
	private final java.util.Map<Privilege, HintLabel> permissionLabels = new java.util.EnumMap<>(Privilege.class);
	/** Set while the page itself shows the settings, so that doesn't count as choosing. */
	private boolean showingPermissions;
	/** What stands for each, and who has been allowed it, as last shown. */
	private final java.util.Map<Privilege, Privilege.Who> permissionsNow = new java.util.EnumMap<>(Privilege.class);
	private final java.util.Map<Privilege, List<String>> holdersNow = new java.util.EnumMap<>(Privilege.class);
	/** Asks the owner before a choice that lets others do more without them; tests answer it. */
	java.util.function.Predicate<PrivilegeWords.Choice> confirmOpening = chosen -> Dialogs.confirmDanger(this,
		PrivilegeWords.label(chosen.privilege()), Dialogs.message(chosen + "?", PrivilegeWords.opens(chosen.privilege())), "Allow it");

	// Advanced
	private boolean advanced;
	private Rows advancedRows;
	private final JButton showAdvanced = Buttons.plain("Show advanced options…");
	private final JButton makeLogin = Buttons.plain("Make a login…");
	private final JCheckBox keepToolToken = new JCheckBox("Keep a login as you for local tools");
	private final JCheckBox keepOperatorToken = new JCheckBox("Keep a venue operator login for local tools");
	/** The names of the tokens listed now, so a new token's name doesn't clash. */
	private java.util.Set<String> listed = java.util.Set.of();
	private Watcher.Watch<?> watch;
	/** Bumped on every rebuild of the list, so a slow reveal never lands on replaced rows. */
	private long version;
	private final ShownSecrets shownKeys = new ShownSecrets(this);

	public AccessPanel(Host host) {
		super("Connect a tool…");
		this.host = host;
		build();
		if (host.keepingToolToken() || host.keepingOperatorToken()) showAdvanced(); // a choice made already stays in view
		keepToolToken.setSelected(host.keepingToolToken());
		keepToolToken.addActionListener(e -> host.keepToolToken(keepToolToken.isSelected()));
		keepOperatorToken.setSelected(host.keepingOperatorToken());
		keepOperatorToken.addActionListener(e -> host.keepOperatorToken(keepOperatorToken.isSelected()));
	}

	private void build() {
		buildMade();

		tokenList.setOpaque(false);
		group("Connected tools");
		addSpan(tokenList);
		reachMap.onSelect(this::markRow);
		reach.setToolTipText("What each named token's tools may reach");
		reach.remembered(host.memory(), "access.reach");
		reachSection.add(reach);
		reachSection.add(reach.body());
		reachSection.setVisible(false);
		addSpan(reachSection);

		buildPermissions();

		group("Advanced");
		JLabel advancedWarning = Labels.allowHtml(new JLabel());
		warn(advancedWarning, "Anyone holding one of these acts as you in all but name");
		advancedWarning.setText("<html>" + Labels.escape("Logins as you or as the venue, the Unrestricted preset, "
			+ "and keys that last until revoked. A login or Unrestricted can do everything you can: "
			+ "connect a tool with a named token instead whenever it will do.") + "</html>");
		addSpan(advancedWarning);
		showAdvanced.addActionListener(e -> {
			if (Dialogs.confirmDanger(this, "Show advanced options",
				"These give a tool everything you can do: a login as you, a login as the venue operator, and the "
				+ "Unrestricted preset. Anyone with one can read your secrets and act as you. Show them?")) showAdvanced();
		});
		addSpanLeft(showAdvanced);
		endGroup();
		advancedRows = section(this::buildAdvanced);
		advancedRows.setVisible(false);

		buildConnectForm();
		primary.setToolTipText("Make a named token for a tool, with only the access you choose, and get its settings");
		onPrimary(this::openConnect);
	}

	/** The card for what was just made: its key or login, copy, and for a tool its connection test. */
	private void buildMade() {
		made.setLayout(new MigLayout("insets 12 16 12 16, fillx, wrap 1, gapy 8", "[grow,fill]", ""));
		made.add(madeTitle, "wmin 0");
		made.add(madeWhere, "growx, wmin 0, w 10::");
		madeText.setEditable(false);
		madeText.setLineWrap(true);
		Styles.classes(madeText, Styles.MONOSPACED);
		made.add(new JScrollPane(madeText), "h 130!, wmin 0");
		JPanel buttons = new JPanel(new MigLayout("insets 0, hidemode 3", "[]8[]12[grow,fill]12[]", ""));
		buttons.setOpaque(false);
		buttons.add(madeCopy);
		buttons.add(madeTest);
		buttons.add(madeResult, "wmin 0");
		buttons.add(madeDone);
		made.add(buttons, "growx");
		madeCopy.setToolTipText("Copy it; the clipboard is cleared after " + Clipboard.SECRET_SECONDS + " seconds");
		madeCopy.addActionListener(e -> Clipboard.copySecret(madeText.getText(), madeCopy));
		madeTest.addActionListener(e -> onTestConnection());
		madeDone.setToolTipText("Hide it from this page");
		madeDone.addActionListener(e -> clearMade());
		made.setVisible(false);
		// Hidden, it takes no room at the top of the page.
		addSpan(made, "hidemode 3, wmax 720, gapbottom 20");
	}

	private void buildPermissions() {
		group("What agents may do");
		addSpan(SelectableText.description("An agent does these only once it's been allowed to, and only as you choose here. You can always do them yourself. "
				+ "A tool with full access can still do some of them another way, so give that only to one you trust as yourself.")
			.small());
		for (Privilege p : Privilege.values()) {
			JComboBox<PrivilegeWords.Choice> who = new JComboBox<>(p.choices().stream()
				.map(w -> new PrivilegeWords.Choice(p, w)).toArray(PrivilegeWords.Choice[]::new));
			who.addActionListener(e -> choosePermission(p));
			who.setEnabled(false); // until it shows what is set
			permissions.put(p, who);
			permissionLabels.put(p, addField(PrivilegeWords.label(p), PrivilegeWords.granted(p.starting, List.of()), who));
		}
		endGroup();
	}

	private void showPermissions(List<Permission> now) {
		showingPermissions = true;
		try {
			for (Permission p : now) {
				JComboBox<PrivilegeWords.Choice> who = permissions.get(p.privilege());
				who.setSelectedItem(new PrivilegeWords.Choice(p.privilege(), p.who()));
				permissionsNow.put(p.privilege(), p.who());
				who.setEnabled(true);
				holdersNow.put(p.privilege(), p.holders());
				permissionLabels.get(p.privilege()).setHint(PrivilegeWords.granted(p.who(), p.holders()));
			}
		} finally {
			showingPermissions = false;
		}
	}

	/**
	 * Keeps the owner's choice, or puts back what stands and says why it
	 * couldn't. One that lets others do more without them says first what that
	 * opens up.
	 */
	private void choosePermission(Privilege p) {
		if (showingPermissions) return;
		PrivilegeWords.Choice chosen = (PrivilegeWords.Choice) permissions.get(p).getSelectedItem();
		Privilege.Who who = chosen.who(), now = permissionsNow.get(p);
		if (who == now) return;
		clearNote();
		if (who.withoutOwner() && who.compareTo(now) > 0 && !confirmOpening.test(chosen)) {
			showPermissions(List.of(new Permission(p, now, holdersNow.getOrDefault(p, List.of()))));
			return;
		}
		new SwingWorker<List<Permission>, Void>() {
			private Exception failed;

			@Override
			protected List<Permission> doInBackground() {
				try {
					host.setPermission(p, who);
				} catch (Exception e) {
					failed = e;
				}
				return host.permissions();
			}

			@Override
			protected void done() {
				try {
					showPermissions(get());
				} catch (Exception e) {
					if (failed == null) failed = e;
				}
				if (failed != null) problem("Couldn't change that.", failed);
			}
		}.execute();
	}

	/** The choice shown for {@code p}, for tests. */
	JComboBox<PrivilegeWords.Choice> permission(Privilege p) {
		return permissions.get(p);
	}

	private void buildAdvanced() {
		group("Logins");
		addField("Login", "A login as you, or as the venue operator, for a tool that needs everything you can do. "
			+ "Shown once and kept nowhere; it stops working when it expires.", makeLogin);
		makeLogin.addActionListener(e -> openLogin());
		endGroup();
		keepToolToken.setOpaque(false);
		keepToolToken.setToolTipText("Renewed every hour while " + APP_NAME + " runs, and removed when it quits");
		group("Local tools");
		addField("Login", "While " + APP_NAME + " runs, keeps a login as you, valid for a day, in tool-token.json in "
			+ "your data folder, for tools on this computer such as Claude Code to read when they connect. Their turns "
			+ "show as you. Like a remembered passphrase, anyone who can read your files can use it.", keepToolToken);
		keepOperatorToken.setOpaque(false);
		keepOperatorToken.setToolTipText("Renewed every hour while " + APP_NAME + " runs, and removed when it quits");
		addField("Operator", "While " + APP_NAME + " runs, keeps a venue operator login, valid for a day, in "
			+ "operator-token.json in your data folder. A tool that reads it can do whatever the venue itself may, "
			+ "such as managing users, connections, and the venue's secrets. It can also relaunch " + APP_NAME
			+ ", as the daily self-improvement loop does.", keepOperatorToken);
		JLabel operatorWarning = new JLabel("Acts as the venue itself: anyone who can read your files can use it");
		warn(operatorWarning, "Keep it only on a computer nobody else signs in to");
		addSpan(operatorWarning);
		endGroup();
	}

	/** Reveals logins, the Unrestricted preset, keys until revoked, and the local-tool logins, after the warning. */
	void showAdvanced() {
		if (advanced) return;
		advanced = true;
		Object chosen = connectPreset.getSelectedItem();
		fillPresets();
		if (chosen != null) connectPreset.setSelectedItem(chosen);
		fillExpiries();
		showAdvanced.setVisible(false);
		advancedRows.setVisible(true);
		revalidate();
		repaint();
	}

	/** Whether the advanced options show, for tests. */
	boolean advancedShown() {
		return advanced;
	}

	/**
	 * What the page offers now, for tests: each access preset Connect offers,
	 * by its constant's name, then LOGIN and OPERATOR while logins can be made.
	 */
	java.util.List<String> offered() {
		java.util.List<String> out = new java.util.ArrayList<>();
		for (int i = 0; i < connectPreset.getItemCount(); i++) {
			if (connectPreset.getItemAt(i) instanceof TokenPreset p) out.add(p.name());
		}
		if (advanced) out.addAll(List.of("LOGIN", "OPERATOR"));
		return out;
	}

	/** Whether Connect offers keys that last until revoked, for tests. */
	boolean offersUntilRevoked() {
		for (int i = 0; i < connectExpiry.getItemCount(); i++) {
			if (connectExpiry.getItemAt(i).seconds() == null) return true;
		}
		return false;
	}

	// ------------------------------------------------------------------
	// Connect a tool
	// ------------------------------------------------------------------

	private void buildConnectForm() {
		connectForm.add(Labels.text("Tool"));
		client.getAccessibleContext().setAccessibleName("Tool");
		connectForm.add(client, "wmax 400");
		connectForm.add(new JLabel());
		connectForm.add(clientHint, "wmin 0, wmax 400");
		connectForm.add(formatLabel);
		format.getAccessibleContext().setAccessibleName("Format");
		connectForm.add(format, "wmax 400");
		client.addActionListener(e -> showClient());
		format.addActionListener(e -> showClient());

		connectForm.add(Labels.text("Access"));
		connectPreset.getAccessibleContext().setAccessibleName("Access");
		connectForm.add(connectPreset, "wmax 400");
		connectForm.add(new JLabel());
		connectForm.add(connectPresetHint, "wmin 0, wmax 400");
		connectPreset.addActionListener(e -> showConnectPreset());
		connectForm.add(roomLabel);
		connectRoom.setRenderer((list, value, index, selected, focus) -> {
			var label = tau.ui.rooms.PlainText.label(value == null ? "" : value.label());
			label.setOpaque(selected);
			if (selected) {
				label.setForeground(list.getSelectionForeground());
				label.setBackground(list.getSelectionBackground());
			}
			return label;
		});
		connectRoom.getAccessibleContext().setAccessibleName("Room");
		connectForm.add(connectRoom, "wmax 400");
		connectRoom.addActionListener(e -> {
			if (connectPreset.getSelectedItem() == TokenPreset.COLLABORATE) showConnectPreset();
		});
		toolsScroll = new JScrollPane(tools);
		capsScroll = new JScrollPane(caps);
		Styles.classes(tools, Styles.MONOSPACED);
		Styles.classes(caps, Styles.MONOSPACED);
		connectForm.add(toolsLabel, "aligny top, gaptop 3");
		tools.getAccessibleContext().setAccessibleName("Tools");
		caps.getAccessibleContext().setAccessibleName("Permissions");
		connectForm.add(toolsScroll, "wmin 0, wmax 400");
		connectForm.add(capsLabel, "aligny top, gaptop 3");
		connectForm.add(capsScroll, "wmin 0, wmax 400");

		connectForm.add(Labels.text("Expires in"));
		connectExpiry.getAccessibleContext().setAccessibleName("Expires in");
		connectForm.add(connectExpiry, "wmax 400");
		fillExpiries();

		connectForm.add(Labels.text("Name"));
		connectName.getAccessibleContext().setAccessibleName("Name");
		connectForm.add(connectName, "wmax 400");
		connectForm.add(new JLabel());
		connectForm.add(nameCheck, "wmin 0, wmax 400");
		connectName.setToolTipText("Lower-case letters, digits, and hyphens. What the tool does is shown under this name.");
		connectName.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
			public void insertUpdate(javax.swing.event.DocumentEvent e) { typed(); }
			public void removeUpdate(javax.swing.event.DocumentEvent e) { typed(); }
			public void changedUpdate(javax.swing.event.DocumentEvent e) { typed(); }
		});

		fillPresets();
		connectPreset.setSelectedItem(ConnectTool.DEFAULT_PRESET);
		showClient();
		showConnectPreset();
	}

	private void typed() {
		if (!fillingName) nameTyped = true;
		checkName();
	}

	/** Says under the name whether it will do: the venue's pattern, and no clash with a token listed. */
	private void checkName() {
		String problem = nameProblem(connectName.getText().trim());
		nameCheck.setIcon(null);
		nameCheck.setText(problem == null ? "What the tool does is shown under this name." : problem);
		Styles.classes(nameCheck, Styles.SMALL, problem == null ? Styles.MUTED : Styles.ERROR);
	}

	/** Why {@code name} won't do as a new token's name, or null when it will. */
	String nameProblem(String name) {
		if (name.isEmpty()) return "Give it a name, such as claude-code.";
		if (!name.matches(NAME_PATTERN)) return "Lower-case letters, digits, and hyphens only, up to 64.";
		if (listed.contains(name)) return "A token already has this name: choose another, or revoke that one first.";
		return null;
	}

	private void fillPresets() {
		DefaultComboBoxModel<Object> model = new DefaultComboBoxModel<>();
		for (TokenPreset p : advanced ? java.util.List.of(TokenPreset.values()) : TokenPreset.scoped()) model.addElement(p);
		model.addElement(CUSTOM);
		connectPreset.setModel(model);
		connectPreset.setRenderer(new javax.swing.DefaultListCellRenderer() {
			@Override
			public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index,
					boolean selected, boolean focused) {
				super.getListCellRendererComponent(list, value, index, selected, focused);
				setIcon((value instanceof TokenPreset p && p.dangerous()) ? warningIcon() : null);
				return this;
			}
		});
		connectPreset.setSelectedIndex(0);
	}

	private void fillExpiries() {
		Exp chosen = (Exp) connectExpiry.getSelectedItem();
		DefaultComboBoxModel<Exp> model = new DefaultComboBoxModel<>(new Exp[] {
			new Exp("1 day", 86_400L),
			new Exp("7 days", 604_800L),
			new Exp("30 days", Tokens.DEFAULT_LIFETIME_SECONDS),
			new Exp("90 days", 7_776_000L),
		});
		if (advanced) model.addElement(UNTIL_REVOKED);
		connectExpiry.setModel(model);
		connectExpiry.setSelectedIndex(2);
		if (chosen != null) {
			for (int i = 0; i < model.getSize(); i++) {
				if (model.getElementAt(i).label().equals(chosen.label())) connectExpiry.setSelectedIndex(i);
			}
		}
	}

	/** The client whose settings to write: a generic HTTP client in TOML writes them as Codex reads them. */
	ConnectTool.Client chosenClient() {
		ConnectTool.Client c = (ConnectTool.Client) client.getSelectedItem();
		return (c == ConnectTool.Client.OTHER_HTTP && TOML_FORMAT.equals(format.getSelectedItem()))
			? ConnectTool.Client.CODEX : c;
	}

	/** Where {@code c}'s settings go, in words that name no tool the list doesn't name. */
	private static String where(ConnectTool.Client c) {
		return switch (c) {
			case CODEX -> "Add this to the client's TOML settings file, then restart it";
			case CURSOR -> ConnectTool.Client.OTHER_HTTP.where;
			default -> c.where;
		};
	}

	/** The name a tool's token starts with: the generic clients share one. */
	private static String baseName(ConnectTool.Client c) {
		return switch (c) {
			case CODEX, CURSOR -> ConnectTool.Client.OTHER_HTTP.tokenName;
			default -> c.tokenName;
		};
	}

	private void showClient() {
		ConnectTool.Client c = (ConnectTool.Client) client.getSelectedItem();
		boolean generic = c == ConnectTool.Client.OTHER_HTTP || c == ConnectTool.Client.OTHER_STDIO;
		clientHint.setText("<html>" + Labels.escape(generic
			? "Any tool that supports MCP, for example coding agents and editors."
			+ (c == ConnectTool.Client.OTHER_STDIO ? " It starts " + APP_NAME + "'s bridge on this computer." : "")
			: "You get its settings to paste once the token is made.") + "</html>");
		Styles.classes(clientHint, Styles.SMALL, Styles.MUTED);
		boolean http = c == ConnectTool.Client.OTHER_HTTP;
		formatLabel.setVisible(http);
		format.setVisible(http);
		if (!nameTyped) {
			fillingName = true;
			connectName.setText(connectName(chosenClient()));
			fillingName = false;
		}
		checkName();
		packForm();
	}

	private void showConnectPreset() {
		Object chosen = connectPreset.getSelectedItem();
		boolean collaborate = chosen == TokenPreset.COLLABORATE;
		roomLabel.setVisible(collaborate);
		connectRoom.setVisible(collaborate);
		boolean custom = CUSTOM.equals(chosen);
		connectPresetHint.setIcon(null);
		connectPresetHint.setToolTipText(null);
		Styles.classes(connectPresetHint, Styles.SMALL, Styles.MUTED);
		if (chosen instanceof TokenPreset p) {
			String words = p.description() + (p.asksTheAssistant() ? ". " + TokenPreset.RUNS_COMMANDS : ".");
			connectPresetHint.setText("<html>" + Labels.escape(words) + "</html>");
			if (p.dangerous() || p.asksTheAssistant()) warn(connectPresetHint, p.asksTheAssistant() ? TokenPreset.RUNS_COMMANDS : null);
			if (collaborate && connectRoom.getSelectedItem() == null) {
				if (connectRoom.getItemCount() == 0) connectPresetHint.setText("Create a room in Rooms first.");
				tools.setText("");
				caps.setText("");
			} else {
				Tokens.Scope scope = chosenScope();
				tools.setText(String.join("\n", scope.tools().stream().map(String::valueOf).toList()));
				caps.setText(JSON.toStringPretty(scope.caps()));
			}
		} else {
			connectPresetHint.setText("<html>" + Labels.escape(
				"Any tools, within the permissions you write; it starts from the preset you last chose.") + "</html>");
		}
		toolsLabel.setVisible(custom);
		toolsScroll.setVisible(custom);
		capsLabel.setVisible(custom);
		capsScroll.setVisible(custom);
		packForm();
	}

	/** Fits the Connect dialog to the form after a part shows or hides. */
	private void packForm() {
		connectForm.revalidate();
		java.awt.Window w = SwingUtilities.getWindowAncestor(connectForm);
		if (w != null) w.pack();
	}

	/** A name for {@code c}'s token that no listed token has: its own, then -2, -3… */
	String connectName(ConnectTool.Client c) {
		String base = baseName(c);
		if (!listed.contains(base)) return base;
		for (int i = 2;; i++) if (!listed.contains(base + "-" + i)) return base + "-" + i;
	}

	/** Chooses a tool to connect, for tests and screenshots; Codex and Cursor are the generic HTTP client. */
	void chooseClient(ConnectTool.Client c) {
		switch (c) {
			case CODEX -> {
				client.setSelectedItem(ConnectTool.Client.OTHER_HTTP);
				format.setSelectedItem(TOML_FORMAT);
			}
			case CURSOR -> {
				client.setSelectedItem(ConnectTool.Client.OTHER_HTTP);
				format.setSelectedItem(JSON_FORMAT);
			}
			default -> client.setSelectedItem(c);
		}
	}

	/** Opens Connect a tool: the form in a dialog, asked again until what's in it will do, then makes the token. */
	private void openConnect() {
		DefaultComboBoxModel<tau.rooms.Rooms.Room> rooms = new DefaultComboBoxModel<>(host.collaborationRooms().toArray(tau.rooms.Rooms.Room[]::new));
		rooms.setSelectedItem(null);
		connectRoom.setModel(rooms);
		showConnectPreset();
		nameTyped = false;
		showClient();
		while (true) {
			if (!Dialogs.form(this, "Connect a tool", connectForm)) return;
			String problem = connectProblem();
			if (problem == null) break;
			nameCheck.setText(problem);
			Styles.classes(nameCheck, Styles.SMALL, Styles.ERROR);
		}
		connectNow();
	}

	/** Why the form won't make a token as it stands, or null when it will. */
	private String connectProblem() {
		String problem = nameProblem(connectName.getText().trim());
		if (problem != null) return problem;
		try {
			chosenScope();
			return null;
		} catch (IllegalArgumentException e) {
			return e.getMessage();
		}
	}

	/** Makes the token the form describes and shows its settings: for the dialog, tests and screenshots. */
	void connectNow() {
		ConnectTool.Client c = chosenClient();
		Exp lifetime = (Exp) connectExpiry.getSelectedItem();
		String url = host.mcpUrl();
		if (url == null) {
			setNote("Couldn't make a token: your Home isn't running yet. Nothing was made; try again in a moment.", true);
			return;
		}
		String tokenName = connectName.getText().trim();
		if (nameProblem(tokenName) != null) tokenName = connectName(c);
		Tokens.Scope scope;
		try {
			scope = chosenScope();
		} catch (IllegalArgumentException e) {
			setNote(e.getMessage(), true);
			return;
		}
		String name = tokenName;
		primary.setEnabled(false);
		new SwingWorker<String, Void>() {
			@Override
			protected String doInBackground() throws Exception {
				return host.createToken(name, scope, lifetime.seconds());
			}

			@Override
			protected void done() {
				primary.setEnabled(true);
				try {
					showConnected(c, name, url, get());
				} catch (java.util.concurrent.ExecutionException e) {
					problem("Couldn't make the token.", e);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
				reload();
			}
		}.execute();
	}

	/** Shows {@code c}'s settings for the token just made, on the card at the top. */
	void showConnected(ConnectTool.Client c, String tokenName, String url, String key) {
		String endpoint = (c == ConnectTool.Client.A2A && host.a2aUrl() != null) ? host.a2aUrl() : url;
		showMade("Made " + tokenName, where(c) + ". What it does is shown as " + tokenName
			+ ". The settings carry its key: keep them out of shared files.",
			ConnectTool.config(c, endpoint, key, ConnectTool.javaPath(), ConnectTool.jarPath()), key);
		setNote("Made " + tokenName + ". Paste its settings into the tool, then test the connection.", false);
	}

	/** Tests the connection as the button does: for screenshots. */
	void testNow() {
		onTestConnection();
	}

	/** The settings, key or login on the card now, for tests. */
	String connectSettings() {
		return madeText.getText();
	}

	/** Whether the card for what was just made shows, for tests. */
	boolean madeShown() {
		return !madeText.getText().isEmpty();
	}

	private void onTestConnection() {
		String key = madeKey;
		if (key == null) return;
		madeTest.setEnabled(false);
		madeResult.setText("Testing…");
		Styles.classes(madeResult, Styles.SMALL, Styles.MUTED);
		new SwingWorker<ConnectTool.Test, Void>() {
			@Override
			protected ConnectTool.Test doInBackground() {
				return host.testConnection(key);
			}

			@Override
			protected void done() {
				madeTest.setEnabled(true);
				try {
					ConnectTool.Test t = get();
					madeResult.setText(t.words());
					Styles.classes(madeResult, Styles.SMALL,
						t.outcome() == ConnectTool.Outcome.WORKS ? Styles.SUCCESS : Styles.ERROR);
				} catch (Exception e) {
					madeResult.setText(tau.ui.Problems.describe(e).line());
				}
			}
		}.execute();
	}

	/** The scope chosen: a preset's, or the custom tools and caps as written. */
	private Tokens.Scope chosenScope() {
		Object chosen = connectPreset.getSelectedItem();
		if (chosen == TokenPreset.COLLABORATE) return TokenPreset.COLLABORATE.scope(connectRoom.getSelectedItem() instanceof tau.rooms.Rooms.Room r ? r.id() : null);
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
			throw new IllegalArgumentException("The permissions aren't valid JSON: check the brackets and quotes.", e);
		}
		if (parsed == null) throw new IllegalArgumentException("A custom token needs its permissions: \"unrestricted\" or a list.");
		return new Tokens.Scope(ops, parsed);
	}

	// ------------------------------------------------------------------
	// Logins (advanced)
	// ------------------------------------------------------------------

	private void openLogin() {
		JRadioButton asYou = new JRadioButton("As you", true);
		JRadioButton asOperator = new JRadioButton("As the venue operator");
		ButtonGroup who = new ButtonGroup();
		who.add(asYou);
		who.add(asOperator);
		asYou.setOpaque(false);
		asOperator.setOpaque(false);
		JComboBox<Exp> expiry = new JComboBox<>(new Exp[] {
			new Exp("5 minutes", 300L),
			new Exp("1 hour", 3600L),
			new Exp("1 day", 86_400L),
			new Exp("30 days", 2_592_000L),
		});
		expiry.setSelectedIndex(1);
		JLabel warning = Labels.allowHtml(new JLabel());
		warn(warning, null);
		warning.setText("<html>" + Labels.escape("A login can do everything you can, and an operator login whatever "
			+ "the venue itself may. It is shown once and kept nowhere.") + "</html>");
		JPanel form = new JPanel(new MigLayout("insets 0, wrap 2, fillx, gapy 6", "[]12[grow,fill]", ""));
		form.add(Labels.text("Login"));
		form.add(asYou, "split 2");
		form.add(asOperator);
		form.add(Labels.text("Expires in"));
		expiry.getAccessibleContext().setAccessibleName("Expires in");
		form.add(expiry);
		form.add(warning, "span 2, wmin 0, wmax 440");
		if (!Dialogs.confirmDanger(this, "Make a login", form)) return;
		Exp sel = (Exp) expiry.getSelectedItem();
		makeLogin(asOperator.isSelected(), sel.seconds(), sel.label());
	}

	/** Makes a login and shows it on the card: for the dialog and tests. */
	void makeLogin(boolean asOperator, long seconds, String lasting) {
		String jwt = host.mintLogin(seconds, asOperator);
		if (jwt == null) {
			setNote("Couldn't make a login: your Home isn't running yet. Nothing was made; try again in a moment.", true);
			return;
		}
		showMade("Login " + (asOperator ? "as the venue operator" : "as you") + ", valid for " + lasting,
			"Treat it like a password: it isn't kept, and it can't be shown again.", jwt, null);
		clearNote();
	}

	// ------------------------------------------------------------------
	// The card for what was just made
	// ------------------------------------------------------------------

	/** Shows {@code text} on the card with its title and where it goes; {@code testKey} offers a connection test. */
	private void showMade(String title, String where, String text, String testKey) {
		madeKey = testKey;
		madeTitle.setText(title);
		madeWhere.setText(where);
		madeText.setText(text);
		madeText.setCaretPosition(0);
		madeTest.setVisible(testKey != null);
		madeResult.setText(" ");
		made.setVisible(true);
		revalidate();
		repaint();
	}

	private void clearMade() {
		madeKey = null;
		madeText.setText("");
		madeResult.setText(" ");
		made.setVisible(false);
		clearNote();
		revalidate();
		repaint();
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

	// ------------------------------------------------------------------
	// The list
	// ------------------------------------------------------------------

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
				return new Object[] { rows, reachModel(rows, scopes, host::agentName), host.permissions() };
			}

			@Override
			@SuppressWarnings("unchecked")
			protected void done() {
				try {
					Object[] got = get();
					show((List<Row>) got[0]);
					reachMap.setModel((tau.ui.orbit.ReachMap.Model) got[1]);
					showPermissions((List<Permission>) got[2]);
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

	/** The names of the rows that offer a new key, for tests: the tokens the owner made. */
	java.util.Set<String> renewable() {
		java.util.Set<String> out = new java.util.HashSet<>();
		for (java.awt.Component c : tokenList.getComponents()) {
			if (c instanceof JButton b && "New key".equals(b.getText()) && b.getClientProperty("token") != null) {
				out.add((String) b.getClientProperty("token"));
			}
		}
		return out;
	}

	private void show(List<Row> tokens) {
		version++;
		listed = tokens.stream().map(Row::name).collect(java.util.stream.Collectors.toSet());
		shownKeys.clear();
		tokenList.removeAll();
		rowLabels.clear();
		if (tokens.isEmpty()) {
			tokenList.add(Labels.small("No tools connected yet. Connect one to use your Home from Claude Code "
				+ "or any tool that supports MCP."), "span 6, split 2, wmin 0");
			tokenList.add(Buttons.action("Connect a tool…", this::openConnect), "growx 0, wmin pref");
		} else {
			for (Row row : tokens) addRow(row);
		}
		tokenList.revalidate();
		tokenList.repaint();
		checkName();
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
		else if (expired) warn(details, "Its key no longer works: give it a new key, or revoke it");
		if (row.everyRoom()) {
			// Wider than the Collaborate preset, which names one room: say so.
			details.setText(details.getText() + " · reaches every room");
		}
		SelectableText key = new SelectableText(MASK).mono().muted();
		EyeButton eye = new EyeButton("Show the key (asks for your passphrase)", "Hide the key", 16);
		JButton copyKey = Buttons.icon(Lucide.icon("copy", 16, Theme::muted),
			"Copy the key (asks for your passphrase while it is hidden); the clipboard is cleared after "
			+ Clipboard.SECRET_SECONDS + " seconds");
		// A new key makes the token afresh: its lifetime starts again, expired or not.
		String lasts = (row.lifetime() == null) ? "lasting until you revoke it"
			: "working for " + Times.elapsed(row.lifetime()) + " from now";
		JButton renew = Buttons.small("New key");
		renew.putClientProperty("token", row.name());
		renew.setToolTipText("A new key for this token, " + lasts + ". The old key, and work it started, stop at once, so the tool needs the new one.");
		JButton revoke = Buttons.danger("Revoke");
		revoke.setToolTipText("Stop this token working, on work it already started too");
		final String[] shown = { null };

		Runnable mask = () -> {
			shown[0] = null;
			key.setText(MASK);
			eye.setShown(false);
		};
		shownKeys.add(() -> {
			if (shown[0] == null) return;
			mask.run();
			clearNote(); // which says it is shown
		});

		eye.addActionListener(e -> {
			if (shown[0] != null) {
				mask.run();
				return;
			}
			int visit = shownKeys.visit();
			fetchGated(row.name(), "show the key of", eye, k -> {
				if (visit != shownKeys.visit()) {
					clearNote();
					return;
				}
				shown[0] = k;
				key.setText(k);
				eye.setShown(true);
				setNote("Shown until you hide it or leave this page.", false);
			});
		});
		copyKey.addActionListener(e -> {
			if (shown[0] != null) {
				Clipboard.copySecret(shown[0], copyKey);
				return;
			}
			fetchGated(row.name(), "copy the key of", copyKey, k -> {
				clearNote();
				Clipboard.copySecret(k, copyKey);
			});
		});
		renew.addActionListener(e -> {
			if (!Dialogs.confirmDanger(this, "New key", Dialogs.message("Give \"" + row.name() + "\" a new key, " + lasts
				+ "?", "The old key stops working at once, and so does work it started: paste the new one into the tool "
				+ "using it."), "Make a new key")) return;
			act(() -> host.newTokenKey(row.name()), k -> showMade("New key for " + row.name(),
				"It works " + lasts.replaceFirst("^(lasting|working) ", "") + ". Paste it into the tool in place of the old one.", k, k));
		});
		revoke.addActionListener(e -> {
			if (!Dialogs.confirmDanger(this, "Revoke token", Dialogs.message("Revoke \"" + row.name() + "\"?",
				"Its key stops working at once, on work it already started too."), "Revoke")) return;
			act(() -> {
				host.revokeToken(row.name());
				return null;
			}, k -> setNote("Revoked " + row.name() + ".", false));
		});

		tokenList.add(label, "wmin 0");
		tokenList.add(key, "growx, wmin 0");
		tokenList.add(eye);
		tokenList.add(copyKey);
		if (row.madeByOwner()) {
			tokenList.add(renew);
		} else {
			// The agent that made it renews it; here it can only be revoked.
			tokenList.add(new JLabel());
		}
		tokenList.add(revoke);
		if (row.everyRoom()) {
			tokenList.add(details, "span 6, split 2, gaptop 0, gapbottom 8, wmin 0");
			// The link keeps its whole width; the line beside it gives way.
			tokenList.add(Buttons.action("Open Rooms", host::openRooms), "gapbottom 8, growx 0, wmin pref");
		} else {
			tokenList.add(details, "span 6, gaptop 0, gapbottom 8, wmin 0");
		}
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
		shownKeys.clear();
		tokenList.removeAll();
		tokenList.revalidate();
		tokenList.repaint();
		clearMade();
	}
}
