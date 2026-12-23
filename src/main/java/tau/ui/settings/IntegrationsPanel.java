package tau.ui.settings;

import java.awt.BorderLayout;
import java.awt.Insets;

import javax.swing.JPanel;
import javax.swing.JTabbedPane;

import com.formdev.flatlaf.FlatClientProperties;

import tau.ui.nav.NavPage;
import tau.ui.nav.Navigator;

/**
 * The <b>Connections</b> settings page: one tab per way the assistant reaches
 * beyond this computer. <b>Platforms</b> comes first (the tools the owner
 * connects with a token: {@link ConnectionsPlatformsPanel}), then
 * <b>Discord</b> (the assistant as a bot the owner messages), <b>Moltbook</b>
 * (the assistant's account on the social network for AI agents) and
 * <b>Claude Code</b> (what a coding job handed to it can use). Each tab is
 * its own {@link SettingsPage} with its own action. The page opens on
 * Platforms unless something asks for another tab ({@link #show}).
 *
 * <p>The page was called Integrations; the class, {@code Tab.INTEGRATIONS}
 * and {@code Page.INTEGRATIONS} keep that name to limit churn, and the
 * screen's search still answers to it. <b>MCP servers</b> sits between
 * Platforms and Discord: the remote MCP servers the owner adds and the tools
 * of each their agents may use ({@link ConnectionsMcpPanel}). <b>Web
 * reading</b> follows it: the trusted sites, which search key is in use, and
 * the sites each chat was allowed ({@link ConnectionsWebPanel}).</p>
 */
@SuppressWarnings("serial")
public final class IntegrationsPanel extends JPanel implements NavPage {

	/** The tabs {@link #show} answers to, in order. */
	public static final String PLATFORMS = "platforms", DISCORD = "discord", MOLTBOOK = "moltbook",
		CLAUDE_CODE = "claude-code";
	/** The MCP servers tab, for {@link #show}. */
	public static final String MCP_SERVERS = "mcp-servers";
	/** The Web reading tab, for {@link #show}. */
	public static final String WEB_READING = "web-reading";
	static final String[] TABS = { PLATFORMS, MCP_SERVERS, WEB_READING, DISCORD, MOLTBOOK, CLAUDE_CODE };

	private final ConnectionsPlatformsPanel platforms;
	private final ConnectionsMcpPanel mcp;
	private final ConnectionsWebPanel web;
	private final DiscordPanel discord;
	private final MoltbookPanel moltbook;
	private final ClaudeCodePanel claudeCode;
	private final JTabbedPane tabs = new JTabbedPane();

	public IntegrationsPanel(ConnectionsPlatformsPanel.Host platformsHost, DiscordPanel.Host discordHost,
			MoltbookPanel.Host moltbookHost, ClaudeCodePanel.Host claudeCodeHost) {
		this(platformsHost, ConnectionsMcpPanel.Host.NONE, discordHost, moltbookHost, claudeCodeHost);
	}

	public IntegrationsPanel(ConnectionsPlatformsPanel.Host platformsHost, ConnectionsMcpPanel.Host mcpHost,
			DiscordPanel.Host discordHost, MoltbookPanel.Host moltbookHost, ClaudeCodePanel.Host claudeCodeHost) {
		this(platformsHost, mcpHost, ConnectionsWebPanel.Host.NONE, discordHost, moltbookHost, claudeCodeHost);
	}

	public IntegrationsPanel(ConnectionsPlatformsPanel.Host platformsHost, ConnectionsMcpPanel.Host mcpHost,
			ConnectionsWebPanel.Host webHost, DiscordPanel.Host discordHost, MoltbookPanel.Host moltbookHost,
			ClaudeCodePanel.Host claudeCodeHost) {
		super(new BorderLayout());
		platforms = new ConnectionsPlatformsPanel(platformsHost);
		mcp = new ConnectionsMcpPanel(mcpHost);
		web = new ConnectionsWebPanel(webHost);
		discord = new DiscordPanel(discordHost);
		moltbook = new MoltbookPanel(moltbookHost);
		claudeCode = new ClaudeCodePanel(claudeCodeHost);
		tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_AREA_INSETS, new Insets(8, 20, 0, 20));
		tabs.addTab("Platforms", platforms);
		tabs.addTab("MCP servers", mcp);
		tabs.addTab("Web reading", web);
		tabs.addTab("Discord", discord);
		tabs.addTab("Moltbook", moltbook);
		tabs.addTab("Claude Code", claudeCode);
		add(tabs, BorderLayout.CENTER);
		// What chats were allowed changes as they run: read afresh each time the tab is opened.
		tabs.addChangeListener(e -> {
			if (tabs.getSelectedComponent() == web) web.reload();
			Navigator.moved(this);
		});
	}

	/** Brings tab {@code name} ({@link #PLATFORMS}, {@link #DISCORD}, …) to the front; an unknown name opens Platforms. */
	public void show(String name) {
		int i = java.util.Arrays.asList(TABS).indexOf(name);
		tabs.setSelectedIndex(Math.max(i, 0));
	}

	/** The tab in front, by its name. */
	public String showing() {
		return TABS[tabs.getSelectedIndex()];
	}

	@Override
	public String at() {
		return showing();
	}

	@Override
	public void open(String step) {
		show(step);
	}

	@Override
	public String name(String step) {
		int i = steps().indexOf(step);
		return (i < 0) ? step : tabs.getTitleAt(i);
	}

	@Override
	public java.util.List<String> steps() {
		return java.util.List.of(TABS);
	}

	@Override
	public java.util.List<String> facts(String step) {
		return PLATFORMS.equals(step) ? platforms.facts() : MCP_SERVERS.equals(step) ? mcp.facts() : java.util.List.of();
	}

	@Override
	public NavPage inside(String step) {
		return MCP_SERVERS.equals(step) ? mcp : null;
	}

	public ConnectionsPlatformsPanel platforms() {
		return platforms;
	}

	public ConnectionsMcpPanel mcp() {
		return mcp;
	}

	public ConnectionsWebPanel web() {
		return web;
	}

	/** Opens the Platforms tab showing the cards that match {@code search}. */
	public void showPlatforms(String search) {
		show(PLATFORMS);
		platforms.search(search == null ? "" : search);
	}

	public DiscordPanel discord() {
		return discord;
	}

	public ClaudeCodePanel claudeCode() {
		return claudeCode;
	}

	public MoltbookPanel moltbook() {
		return moltbook;
	}

	/** Nothing to show on any tab (no venue or no user). */
	public void clearSensitive() {
		platforms.clearSensitive();
		mcp.clearSensitive();
		web.clearSensitive();
		discord.clearSensitive();
		moltbook.clearSensitive();
	}
}
