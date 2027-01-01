package tau.ui.shell;

import static tau.Tau.APP_NAME;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

import javax.swing.KeyStroke;

/**
 * Everything the window can do, registered once: the menu bar, the command
 * palette, and the reachability tests all read the same {@link Commands}.
 * Moved pages answer to their old names in the palette (Secrets, Access,
 * Jobs, Schedule, Model, and Integrations for Connections). The window implements {@link Actions}; tests pass
 * a recording one.
 */
public final class ShellCommands {

	/** Settings pages, by the names the Settings screen uses. */
	public enum Page {
		PROFILE("Identity"), MODEL("Models"), PEERS("Peers"), TREASURY("Treasury"), GENERAL("General"), THEME("Theme"),
		/** Settings → Connections, which was Integrations: the constant keeps the old name. */
		INTEGRATIONS("Connections"),
		SCHEDULE("Schedule"), FEEDBACK("Skill feedback"), JOBS("Jobs"), SECRETS("Secrets"), VAULT("Vault"), ACCESS("Access"),
		DEVELOPER("Developer"),
		/** Only while the plan is on: see {@link #plan}. */
		PLAN("Plan");

		public final String label;

		Page(String label) {
			this.label = label;
		}
	}

	/** What the commands do, implemented by the window. */
	public interface Actions {
		/** To where the owner just was. */
		void back();

		/** Forward again after {@link #back}. */
		void forward();

		void go(Destination d);

		void settings(Page page);

		/** Settings → Connections with tab {@code tab} in front: platforms, mcp-servers, discord, moltbook, web-reading or claude-code. */
		void connections(String tab);

		/** Settings → Connections → Platforms, with platform {@code id}'s Connect dialog open. */
		void connectPlatform(String id);

		/** Settings → Connections → Platforms, testing every connected platform. */
		void testConnections();

		/** Settings → Connections → MCP servers, with the Add form open. */
		default void addMcpServer() {
			connections("mcp-servers");
		}

		/** Settings → Connections → MCP servers, testing every server. */
		default void testMcpServers() {
			connections("mcp-servers");
		}

		void openSettings();

		void newChat();

		void newAgent();

		/** The New room sheet. */
		void newRoom();

		/** The open room's settings, or its details for a room you don't own. */
		void roomSettings();

		void refresh();

		boolean hasTray();

		void hideToTray();

		void lock();

		void relaunch();

		void quit();

		void about();

		void openPalette();

		void toggleRail();

		void toggleChatsList();

		/** Shows or folds away the steps from Home in every chat, and remembers the choice. */
		void toggleHomeSteps();

		void setDensity(boolean compact);

		void setMode(boolean dark);

		/** Dark or Light, as the operating system is set. */
		void matchSystem();

		void setShell(boolean rail);

		void openDashboard();

		void openSettingsFile();

		void openLogsFolder();

		void copyLocalAddress();

		void copyMyIdentity();

		void showShortcuts();

		/** The open chat's inspect views: Overview, Context, and Agent. */
		void inspect();

		/** The open chat's Context → Raw. */
		void inspectRaw();
	}

	public static final String TAU = APP_NAME, FILE = "File", EDIT = "Edit", VIEW = "View", DEVELOPER = "Developer",
		HELP = "Help";
	/**
	 * The Tau menu's commands that macOS shows at the foot of File, since there the
	 * system's application menu takes About, Settings… and Quit.
	 */
	public static final java.util.Set<String> MAC_FILE_EXTRAS = java.util.Set.of("lock", "hide", "relaunch");
	/** The menus in order. */
	public static final String[] MENUS = { TAU, FILE, EDIT, VIEW, DEVELOPER, HELP };

	private ShellCommands() {
	}

	/** Windows uses the top line and Search. Keep the system menu on macOS and the menu bar on Linux. */
	public static boolean hasMenuBar() {
		return !com.formdev.flatlaf.util.SystemInfo.isWindows;
	}

	public static Commands build(Actions a) {
		int cmd = Keys.menu();
		boolean mac = Keys.mac();
		Commands c = new Commands();
		String advanced = "Settings → General → Advanced";

		// The app.
		c.add("about", "About " + APP_NAME, advanced, TAU, null, a::about);
		c.add("settings", "Settings…", "Settings, at the foot of the sidebar", TAU,
			KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, cmd), a::openSettings, "Preferences");
		c.add("lock", "Lock", "Settings → General → Account", TAU, KeyStroke.getKeyStroke(KeyEvent.VK_L, cmd), a::lock);
		if (a.hasTray()) {
			c.add("hide", "Hide to tray", "Settings → General → System tray", TAU,
				KeyStroke.getKeyStroke(KeyEvent.VK_H, cmd), a::hideToTray);
		}
		c.add("relaunch", "Relaunch " + APP_NAME + "…", "Your name at the top right", TAU, null, a::relaunch, "Restart");
		c.add("quit", "Quit " + APP_NAME, "Settings → General → Application", TAU,
			KeyStroke.getKeyStroke(KeyEvent.VK_Q, cmd), a::quit, "Exit");

		// File.
		c.add("new-chat", "New chat", "Home", FILE, KeyStroke.getKeyStroke(KeyEvent.VK_N, cmd), a::newChat,
			"New conversation");
		c.add("new-agent", "New agent", "Agents → + Agent", FILE, null, a::newAgent, "+ Agent", "Create an agent");
		c.add("schedule", "Schedule…", "Settings → Schedule", FILE, null, () -> a.settings(Page.SCHEDULE),
			"Schedules", "New event");
		c.add("add-folder", "Add a folder or drive", "Files", FILE, null, () -> a.go(Destination.FILES),
			"Personal drive", "Folder");
		c.add("new-room", "New room", "Rooms", FILE, null, a::newRoom, "Create a room");
		c.add("room-settings", "Room settings", "Rooms → the open room", null, null, a::roomSettings, "About this room");
		c.add("refresh", "Refresh", "Everywhere", FILE, KeyStroke.getKeyStroke(KeyEvent.VK_R, cmd), a::refresh);

		// Edit.
		c.add("copy-identity", "Copy my identity", "The identity menu at the top right", EDIT, null,
			a::copyMyIdentity, "Copy my DID", "DID");

		// View: the way back, every destination, then the panes and looks.
		c.add("back", "Back", "The left arrow at the top right", VIEW, Keys.back(), a::back, "Previous screen", "Return");
		c.add("forward", "Forward", "The right arrow at the top right", VIEW, Keys.forward(), a::forward, "Next screen");
		for (Destination d : Destination.values()) {
			c.add("go:" + d.name().toLowerCase(java.util.Locale.ROOT), d.label, "Sidebar", VIEW,
				d.keyStroke(cmd), () -> a.go(d), aliases(d));
		}
		// macOS's own Show Sidebar; elsewhere Ctrl+B, since Ctrl+Alt is AltGr on Windows and types letters.
		c.add("toggle-rail", "Sidebar: collapse or expand", "Sidebar", VIEW,
			mac ? KeyStroke.getKeyStroke(KeyEvent.VK_S, cmd | InputEvent.CTRL_DOWN_MASK) : KeyStroke.getKeyStroke(KeyEvent.VK_B, cmd),
			a::toggleRail, "Collapse sidebar", "Expand sidebar");
		c.add("toggle-chats", "Chats list", "Home and Agents", VIEW, KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SLASH, cmd),
			a::toggleChatsList, "Sessions", "Conversations");
		c.add("toggle-home-steps", "Steps from Home: show or hide", "Every chat", VIEW,
			KeyStroke.getKeyStroke(KeyEvent.VK_PERIOD, cmd | InputEvent.SHIFT_DOWN_MASK), a::toggleHomeSteps,
			"Show steps from Home", "Hide steps from Home", "Memory steps", "Venue steps");
		c.add("density-comfortable", "Density: Comfortable", "Settings → Theme", VIEW, null, () -> a.setDensity(false));
		c.add("density-compact", "Density: Compact", "Settings → Theme", VIEW, null, () -> a.setDensity(true));
		c.add("theme-dark", "Theme: Dark", "Settings → Theme", VIEW, null, () -> a.setMode(true));
		c.add("theme-light", "Theme: Light", "Settings → Theme", VIEW, null, () -> a.setMode(false));
		c.add("theme-system", "Theme: Match the system", "Settings → Theme", VIEW, null, a::matchSystem, "System theme");
		c.add("shell-rail", "Layout: Sidebar", "Settings → Theme", VIEW, null, () -> a.setShell(true));
		c.add("shell-classic", "Layout: Bottom bar", "Settings → Theme", VIEW, null, () -> a.setShell(false),
			"Classic layout");
		c.add("inspect", "Inspect this chat", "Home → the chat's Overview, Context, and Agent tabs", VIEW,
			KeyStroke.getKeyStroke(KeyEvent.VK_I, cmd), a::inspect, "Overview", "Context", "Agent info", "Inspector");
		c.add("inspect-raw", "Show Context → Raw", "Home → the chat's Context tab", DEVELOPER,
			KeyStroke.getKeyStroke(KeyEvent.VK_I, cmd | InputEvent.SHIFT_DOWN_MASK), a::inspectRaw, "Raw");
		c.add("palette", "Command palette", "The search at the top right", VIEW,
			KeyStroke.getKeyStroke(KeyEvent.VK_K, cmd), a::openPalette, "Search");

		// Developer: all already in Settings → General → Advanced, which stays.
		c.add("dashboard", "Open dashboard in browser", advanced, DEVELOPER, null, a::openDashboard, "Dashboard");
		c.add("settings-file", "Open settings file", advanced, DEVELOPER, null, a::openSettingsFile, "config.json");
		c.add("logs", "Open logs folder", advanced, DEVELOPER, null, a::openLogsFolder, "Logs");
		c.add("copy-address", "Copy local address", "Settings → Developer → Venue", DEVELOPER, null,
			a::copyLocalAddress, "Address", "URL");
		c.add("copy-did", "Copy my DID", "Settings → Identity → Advanced", DEVELOPER, null, a::copyMyIdentity);

		// Settings pages, by their names, including the moved ones' old names.
		for (Page p : Page.values()) {
			if (p == Page.PLAN) continue;
			String[] aliases = (p == Page.INTEGRATIONS) ? new String[] { p.label, "Integrations", "Platforms" }
				: new String[] { p.label };
			c.add("settings:" + p.name().toLowerCase(java.util.Locale.ROOT), "Settings: " + p.label, "Settings → " + p.label, null, null,
				() -> a.settings(p), aliases);
		}
		c.add("integrations-web-reading", "Web reading", "Settings → Connections → Web reading", null, null,
			() -> a.connections("web-reading"), "Read web pages");
		c.add("new-access", "New access token", "Settings → Access", null, null, () -> a.settings(Page.ACCESS),
			"Token", "MCP token");
		c.add("integrations-discord", "Discord", "Settings → Connections → Discord", null, null,
			() -> a.connections("discord"), "Integrations Discord");
		c.add("integrations-moltbook", "Moltbook", "Settings → Connections → Moltbook", null, null,
			() -> a.connections("moltbook"), "Integrations Moltbook");
		c.add("integrations-claude-code", "Claude Code settings", "Settings → Connections → Claude Code", null, null,
			() -> a.connections("claude-code"), "Integrations Claude Code");
		c.add("test-connections", "Test connections", "Settings → Connections → Platforms", null, null,
			a::testConnections, "Check connections", "Test platforms");
		c.add("add-mcp-server", "Add an MCP server…", "Settings → Connections → MCP servers", null, null,
			a::addMcpServer, "MCP server", "Add MCP server", "Remote MCP");
		c.add("test-mcp-servers", "Test MCP servers", "Settings → Connections → MCP servers", null, null,
			a::testMcpServers, "Check MCP servers");
		// Connect <Platform>…, for every card that has a Connect (Discord's opens its own tab).
		for (tau.connections.Platform p : tau.connections.Catalogue.get().platforms()) {
			if (p.route() == tau.connections.Platform.Route.SIGN_IN) continue;
			c.add("connect:" + p.id(), "Connect " + p.name() + "…", "Settings → Connections → Platforms", null, null,
				() -> a.connectPlatform(p.id()), p.name(), "Connect " + p.name());
		}

		// Help.
		c.add("shortcuts", "Keyboard shortcuts", hasMenuBar() ? "Help" : "Your name at the top right", HELP, null,
			a::showShortcuts, "Keys");
		return c;
	}

	/** Settings → Plan, for {@link Commands#extras}: it is there only while the plan is on. */
	public static Commands.Command plan(Actions a) {
		return new Commands.Command("settings:plan", "Settings: " + Page.PLAN.label, "Settings → " + Page.PLAN.label, null, null,
			java.util.List.of(Page.PLAN.label), () -> a.settings(Page.PLAN));
	}

	private static String[] aliases(Destination d) {
		return switch (d) {
			case AGENTS -> new String[] { "Roster", "Add an agent" };
			case JOBS -> new String[] { "Settings Jobs", "Tasks" };
			case VAULT -> new String[] { "Secrets", "Access", "Passphrase" };
			case PEERS -> new String[] { "Constellation", "Map" };
			case INBOX -> new String[] { "Requests", "Approvals" };
			case ROOMS -> new String[] { "Collaboration rooms", "Shared conversations" };
			default -> new String[0];
		};
	}
}
