package tau.ui;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.Toolkit;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JFrame;
import javax.swing.JSplitPane;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.WindowConstants;

import tau.Tau;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.KeyCheck;
import tau.SessionHistory;
import tau.Sizes;
import tau.StoreSpace;
import tau.chat.ChatSession;
import tau.ui.agents.AgentsScreen.RoomRef;
import tau.ui.chat.ChatPanel;
import tau.ui.chat.ConversationList;
import tau.ui.chat.NewAgentPanel;
import tau.ui.components.Dialogs;
import tau.ui.components.Later;
import tau.ui.components.SelectableText;
import tau.ui.components.Undo;
import tau.ui.inspect.SessionViews;
import tau.ui.settings.AccessPanel;
import tau.ui.settings.DiscordPanel;
import tau.ui.settings.GeneralPanel;
import tau.ui.settings.IntegrationsPanel;
import tau.ui.settings.ModelPanel;
import tau.ui.settings.MoltbookPanel;
import tau.ui.settings.ProfilePanel;
import tau.ui.settings.SchedulePanel;
import tau.ui.settings.SecretsPanel;
import tau.ui.settings.SettingsScreen;
import tau.ui.settings.ThemePanel;
import tau.ui.settings.VaultPanel;
import tau.ui.nav.NavPage;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Navigator;
import tau.ui.nav.Seen;
import tau.ui.shell.CommandPalette;
import tau.ui.shell.Commands;
import tau.ui.shell.Destination;
import tau.ui.shell.Rail;
import tau.ui.shell.ShellCommands;
import tau.ui.shell.ShellLayout;
import tau.ui.shell.TopBar;

/**
 * The Tau window. Two full-window screens on a {@link tau.ui.components.Deck}: the
 * friendly {@link WelcomePanel} ("What should I call you?") and the chat. All
 * technical detail (the local address, the identity behind {@code u:<name>})
 * lives in Settings and the About box, never in the main flow.
 */
@SuppressWarnings("serial")
public final class MainWindow extends JFrame {

	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MainWindow.class);
	private static final String CARD_ONBOARD = "onboarding";
	private static final String CARD_WELCOME = "welcome";
	private static final String CARD_CHAT = "chat";

	private static final int SIDEBAR_WIDTH = 400; // agents pane + sessions list
	private static final String MAIN_CHAT = "chat-main";
	private static final String MAIN_SETTINGS = "settings";
	private static final String MAIN_INBOX = "inbox";
	private static final String MAIN_SKILLS = "skills";
	private static final String MAIN_PEERS = "peers";
	private static final String MAIN_FILES = "files";

	private final Tau app;
	private final tau.ui.components.Deck deck = new tau.ui.components.Deck();

	// The bottom-nav content area: the chat (with an optional sessions bar) or settings.
	private JSplitPane split;
	private tau.ui.components.Deck mainDeck;
	private JPanel sessionsPane; // agents + sessions, the split's left side
	private SessionViews views; // the chat and its tabs, the split's right side
	/** Read by watches on their own thread as well as here. */
	private volatile String currentAgentId;
	private NavBar navBar;
	private String filesOwner;
	private EmbeddedVenue filesVenue;
	private tau.ui.chat.AgentList agentList;
	private int sidebarWidth = SIDEBAR_WIDTH;
	private final List<String> pendingNotices = new ArrayList<>(); // start-up notices not yet shown
	private final ChatPanel chatPanel = new ChatPanel();
	private final ConversationList conversations;
	private NavBar.Tab activeTab = NavBar.Tab.HOME;

	// The Workbench shell (ui.shell = rail, the default; classic keeps the bottom bar):
	// the sidebar, the line across the top, the menu bar and the command palette.
	private static final String MAIN_FEED = "feed";
	private static final String MAIN_AGENTS = "agents";
	private static final String MAIN_JOBS = "jobs";
	private static final String MAIN_RECORD = "record";
	private static final String MAIN_ROOMS = "rooms";
	private static final String MAIN_VAULT = "vault";
	/** In the sidebar layout Jobs and the Vault's pages are screens of their own, holding Settings' own panels. */
	private final JPanel jobsHolder = new JPanel(new BorderLayout());

	// The window shows with its chat; every other screen, and each page of Settings, is built when it is first
	// asked for, or before then once the window is up (buildTheRest).
	private final Later<GeneralPanel> generalPanel = new Later<>(this::makeGeneral);
	private final Later<ThemePanel> themePanel = new Later<>(this::makeTheme);
	private final Later<ModelPanel> modelPanel = new Later<>(this::makeModel);
	private final Later<ProfilePanel> profilePanel = new Later<>(this::makeProfile);
	private final Later<IntegrationsPanel> integrationsPanel = new Later<>(this::makeIntegrations);
	private final Later<SecretsPanel> secretsPanel = new Later<>(this::makeSecrets);
	private final Later<SchedulePanel> schedulePanel = new Later<>(this::makeSchedule);
	private final Later<tau.ui.jobs.JobsScreen> jobsScreen = new Later<>(this::makeJobs);
	private final Later<VaultPanel> passphrasePanel = new Later<>(this::makePassphrase);
	private final Later<AccessPanel> accessPanel = new Later<>(this::makeAccess);
	private final Later<SettingsScreen> settingsScreen = new Later<>(this::makeSettings, this::placeSettings);
	private final Later<tau.ui.inbox.InboxScreen> inboxScreen = page(MAIN_INBOX, this::makeInbox);
	private final Later<tau.ui.skills.SkillsScreen> skillsScreen = page(MAIN_SKILLS, this::makeSkills);
	private final Later<tau.ui.files.FileBrowser> fileBrowser = page(MAIN_FILES, this::makeFiles);
	private final Later<tau.ui.peers.PeersScreen> peersScreen = page(MAIN_PEERS, this::makePeers);
	private final Later<FeedScreen> feedScreen = page(MAIN_FEED, FeedScreen::new);
	private final Later<tau.ui.agents.AgentsScreen> agentsScreen = page(MAIN_AGENTS, this::makeAgents);
	private final Later<tau.ui.vault.VaultScreen> vaultScreen = page(MAIN_VAULT, tau.ui.vault.VaultScreen::new);
	private final Later<tau.ui.record.RecordScreen> recordScreen = page(MAIN_RECORD, this::makeRecord);
	private final Later<tau.ui.rooms.RoomsScreen> roomsScreen = page(MAIN_ROOMS, () -> new tau.ui.rooms.RoomsScreen(new RoomsHost()));
	/** The Inbox panel, docked beside Home and Jobs from 1440 while requests wait. */
	private final Later<tau.ui.inbox.InboxPanel> inboxPanel = new Later<>(this::makeInboxPanel);
	private final Later<tau.ui.onboarding.OnboardingWizard> onboarding = new Later<>(this::makeOnboarding, p -> deck.add(p, CARD_ONBOARD));
	private final Later<WelcomePanel> welcomePanel = new Later<>(this::makeWelcome, p -> deck.add(p, CARD_WELCOME));
	/** The screens beside the chat, by their names in {@link #mainDeck}. Jobs is Settings' own page, held by {@link #jobsHolder}. */
	private final Map<String, Later<?>> pages = Map.ofEntries(Map.entry(MAIN_SETTINGS, settingsScreen), Map.entry(MAIN_JOBS, settingsScreen),
		Map.entry(MAIN_INBOX, inboxScreen), Map.entry(MAIN_SKILLS, skillsScreen), Map.entry(MAIN_FILES, fileBrowser),
		Map.entry(MAIN_PEERS, peersScreen), Map.entry(MAIN_FEED, feedScreen), Map.entry(MAIN_AGENTS, agentsScreen),
		Map.entry(MAIN_VAULT, vaultScreen), Map.entry(MAIN_RECORD, recordScreen), Map.entry(MAIN_ROOMS, roomsScreen));

	/** The venue and principal whose rooms the Rooms screen follows. */
	private EmbeddedVenue roomsVenue;
	private String roomsOwner;
	private tau.ui.settings.TreasuryPanel treasuryPanel;
	private tau.ui.settings.SkillFeedbackPanel skillFeedbackPanel;
	private JPanel railContent;
	private int waitingCount;
	/** The agents as last reported, for the Agents roster. */
	private List<tau.model.AgentRef> lastAgents = List.of();
	/** A message from the check-before-you-send card, waiting for the chat to reach the private agent. */
	private final tau.ui.chat.PrivateHandoff privateHandoff = new tau.ui.chat.PrivateHandoff();
	/** Bumped by each refresh of the Agents roster, so only the latest one's token read lands. */
	private long agentsVersion;
	/** Whether the connected tools' rows are being read, and whether what they are read from has changed since. */
	private boolean toolsReading, toolsStale;
	private String lastDefaultAgent;
	/** The window opens at about this size the first time; a remembered size always wins. */
	static final int DEFAULT_WIDTH = 1200, DEFAULT_HEIGHT = 800;
	private Rail rail;
	private TopBar topBar;
	private CommandPalette palette;
	private Commands commands;
	private JPanel chatCard;
	private boolean railShell;
	private boolean railCollapsedByChoice;
	/** On Agents, whether the person wants the agents and Chats list; it docks where there is room. */
	private boolean chatsListOpen = true;
	private Destination destination = Destination.HOME;

	private EmbeddedVenue venue; // set once ready
	private Identity identity;
	/** What the venue last reported each provider serving, for the new-agent dialog. */
	private Map<String, List<String>> servedModels = Map.of();
	/** The model picker of the form that is up, New agent or Change model; null otherwise. */
	private tau.ui.components.ModelSelector openPicker;
	/** What Ollama has on this computer, as the venue last reported it: for the private template. */
	private tau.model.PrivateAgent.Ollama ollama = tau.model.PrivateAgent.Ollama.UNKNOWN;
	private String currentCard;

	/**
	 * Starts on what the window shows first and is slow to read, on a thread of
	 * its own while the window is made: once the look is installed.
	 */
	public static void prepare() {
		Thread.ofPlatform().name("tau-art").daemon().start(() -> {
			tau.connections.Catalogue.get();
			tau.ui.character.CharacterArt.get().pose(tau.ui.character.Presence.POSES.getFirst());
			java.awt.Graphics2D g = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB).createGraphics();
			for (Destination d : Destination.values()) {
				tau.ui.components.PlaceIcons.of(Places.step(d), d.icon, 16, tau.ui.components.Theme::muted).paintIcon(null, g, 0, 0);
			}
			g.dispose();
		});
	}

	public MainWindow(Tau app) {
		super(Tau.APP_NAME);
		this.app = app;
		tau.ui.components.KeyFocus.follow();
		setIconImages(Icons.appIcons());
		setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);

		conversations = new ConversationList(new ConversationList.Listener() {
			@Override
			public void onNewConversation() {
				if (newChatIsComing()) return;
				// From another tab of the chat too, such as Agent, where a new chat behind it would look like nothing
				showCurrentChat();
				inThisChat(views::newConversation);
			}

			@Override
			public void onSelectSession(String sessionId) {
				inThisChat(() -> views.openSession(sessionId));
			}

			@Override
			public void onRenameSession(String sessionId, String newTitle) {
				views.renameSession(sessionId, newTitle);
			}

			@Override
			public void onCopyTranscript(String sessionId) {
				views.copyTranscript(sessionId);
			}

			@Override
			public void onSummariseSession(String sessionId) {
				views.summariseSession(sessionId);
			}

			@Override
			public void onCompactSession(String sessionId) {
				views.compactSession(sessionId);
			}

			@Override
			public void onInspectSession(String sessionId) {
				showSessionView(sessionId, SessionViews.View.OVERVIEW);
			}

			@Override
			public void onDeleteSession(String sessionId) {
				views.deleteSession(sessionId);
			}
		});

		// Replies are read aloud only when the owner has chosen it (Settings → General).
		chatPanel.holdSendingWhile(app::switchingChat);
		chatPanel.readRepliesAloudWhen(app::readRepliesAloud);
		chatPanel.sendAfterPause(app::sendAfterPauseSeconds);

		// The conversation menu beside Send acts on the conversation on screen.
		chatPanel.orbitFor(app::actingPrincipal, () -> currentAgentId, this::openOrbitNode);
		// A linked agent runs elsewhere: when it is slow the chat says what that may mean.
		chatPanel.noteSlowReplies(agent -> tau.model.LinkedAgent.of(app.agentRecord(agent)) != null);
		// A reply that comes while the owner isn't looking at its chat is told of.
		chatPanel.onReplied(r -> {
			boolean open = r.onScreen() || (r.agent().equals(currentAgentId) && views.shows(r.session()));
			boolean inTau = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow() != null; // a dialog of Tau's too
			if (!(open && inTau && chatPanel.isShowing())) app.repliedElsewhere(r.agent(), r.session(), r.failed(), r.millis());
		});
		chatPanel.onAsking(ids -> {
			lastAsking = ids;
			showAgentsActivity();
		});
		chatPanel.onRefused(keys -> {
			lastRefused = keys;
			showAgentsActivity();
		});
		chatPanel.setHost(new ChatPanel.Host() {
			@Override
			public tau.ui.components.Reveal.Memory memory() {
				return reveals();
			}

			@Override
			public boolean platformConnected(tau.connections.Platform p) {
				return p.secretNames().stream().anyMatch(app.listSecretNames()::contains);
			}

			@Override
			public tau.connections.PlatformTest.Result connectPasted(tau.connections.Platform p, String value) {
				String problem = app.connectPlatform(p, Map.of(p.fields().get(0).id(), value));
				if (problem != null) {
					return new tau.connections.PlatformTest.Result(tau.connections.PlatformTest.Outcome.FAILED, null, problem,
						null, null, null, null);
				}
				tau.connections.PlatformTest.Result r = app.testPlatform(p);
				javax.swing.SwingUtilities.invokeLater(() -> settingsScreen.get().integrations().platforms().reload());
				return r;
			}

			@Override
			public String storeNewSecret(String name, String value) {
				String stored = app.storeNewSecret(name, value);
				javax.swing.SwingUtilities.invokeLater(() -> { // it may be the model's key
					updateModelChip();
					app.keyStored(stored);
				});
				return stored;
			}

			@Override
			public void newConversation() {
				inThisChat(views::newConversation);
			}

			@Override
			public void inspectConversation(String sessionId) {
				showSessionView(sessionId, SessionViews.View.OVERVIEW);
			}

			@Override
			public void showInSessions(String sessionId) {
				nav.go(INSPECT);
				conversations.reveal(sessionId);
			}

			@Override
			public void stopReply(ChatSession session, boolean waiting) {
				app.stopReply(session, waiting);
			}

			@Override
			public void stopStep(ChatSession session, tau.chat.LiveTurn.Running step, Runnable notStopped) {
				app.stopStep(session, step, notStopped);
			}

			@Override
			public String privateAgentId() {
				return tau.ui.chat.PrivateHandoff.choose(lastAgents, app::agentRecord, currentAgentId);
			}

			@Override
			public List<tau.Inbox.Request> openRequests() {
				List<tau.Inbox.Request> out = new ArrayList<>();
				for (tau.Inbox.Request r : lastRequests) {
					covia.venue.AgentAddress from = r.open() ? r.askingAgent() : null;
					if (from != null && from.agentId().toString().equals(currentAgentId)
						&& from.owner().toString().equals(app.actingPrincipal())) out.add(r);
				}
				return out;
			}

			@Override
			public void showRequest(tau.Inbox.Request request) {
				go(Destination.INBOX);
				inboxScreen.get().focus(request);
			}

			@Override
			public void openAgentInfo() {
				onceStarted(() -> showAgentView(currentAgentId));
			}

			@Override
			public boolean chatUsedPrivateData(String agentId, String sessionId) {
				return app.chatIsPrivate(agentId, sessionId);
			}

			@Override
			public String placeNames(NavPoint point) {
				return (tau.Offer.names(nav.places(), point) == null) ? null
					: String.join(" → ", nav.trail(point).stream().map(tau.ui.nav.Crumb::name).toList());
			}

			@Override
			public void take(tau.Offer offer, String agent) {
				if (offer.place() != null) {
					nav.go(offer.place());
				} else if (offer.connect() != null) {
					showConnections(IntegrationsPanel.PLATFORMS);
					settingsScreen.get().integrations().platforms().openConnect(offer.connect());
				} else {
					showConnections(IntegrationsPanel.MCP_SERVERS);
					javax.swing.SwingUtilities.invokeLater(() -> settingsScreen.get().integrations().mcp()
						.openAdd(offer.server().name(), offer.server().address(), agent));
				}
			}

			@Override
			public void openWebReading() {
				showConnections(IntegrationsPanel.WEB_READING);
			}

			@Override
			public void askPrivateAgent(String agentId, String text) {
				privateHandoff.ask(agentId, text, currentAgentId, app::switchAgent, chatPanel::sendAsOwner);
			}
		});

		chatPanel.setOpenModels(() -> showSettings(SettingsScreen.Tab.MODEL));

		// Agents pane (left) beside the sessions list — together the split's left
		// side. Each agent has its own sessions; selecting one switches the chat.
		agentList = new tau.ui.chat.AgentList(new tau.ui.chat.AgentList.Listener() {
			@Override
			public void onSelectAgent(String agentId) {
				if (stay(agentId)) chatPanel.focusInput();
				else app.switchAgent(agentId); // which puts the cursor there once it is ready
			}

			@Override
			public void onNewAgent() {
				newAgent();
			}

			@Override
			public JPopupMenu agentMenu(String id) {
				return MainWindow.this.agentMenu(id);
			}
		});
		// Each agent's mini moon in the colour the Peers map draws it.
		agentList.setColours(aid -> {
			String owner = app.actingPrincipal();
			if (owner == null) return tau.ui.components.Theme.muted();
			boolean main = !app.actingAsOperator() && aid.equals(app.mainAgentId());
			return tau.ui.peers.Colours.agent(owner, aid, main);
		});
		agentList.setIdentities(this::agentDID);
		sessionsPane = new JPanel(new BorderLayout());
		sessionsPane.add(agentList, BorderLayout.WEST);
		sessionsPane.add(conversations, BorderLayout.CENTER);

		// The chat with, on Sessions, tabs above it for the conversation's context
		// and its agent. Their reads are the app's, off the event thread.
		views = new SessionViews(chatPanel, new SessionViews.Host() {
			@Override
			public void loadSession(String sessionId, int version) {
				app.showSessionInfo(sessionId, version);
			}

			@Override
			public void loadAgent(String agentId, int version) {
				app.showAgentInfo(agentId, version);
			}

			@Override
			public void saveInstructions(String agentId, String instructions) {
				app.setAgentInstructions(agentId, instructions);
			}

			@Override
			public void saveTurnLimit(String agentId, Long limit) {
				app.setAgentTurnLimit(agentId, limit);
			}

			@Override
			public void restorePart(String agentId, tau.chat.SetupDefaults.Part part) {
				app.restoreAgentPart(agentId, part);
			}

			@Override
			public void changeSetup(String agentId, convex.core.data.ACell from, convex.core.data.AMap<convex.core.data.AString, convex.core.data.ACell> change) {
				app.changeAgentSetup(agentId, from, change);
			}

			@Override
			public void changeModel(String agentId) {
				MainWindow.this.changeModel(agentId);
			}

			@Override
			public void setLinkAccepts(String agentId, tau.model.LinkedAgent.Accepts who) {
				app.setLinkAccepts(agentId, who);
			}

			@Override
			public void replaceLinkKey(String agentId, String secret) {
				javax.swing.JPasswordField key = tau.ui.components.Fields.secret(new javax.swing.JPasswordField(28));
				JPanel form = new JPanel(new net.miginfocom.swing.MigLayout("insets 8, fillx, wrap 1", "[grow,fill]"));
				form.setOpaque(false);
				form.add(tau.ui.components.SelectableText.description("The new key replaces the one kept in your Secrets as "
					+ secret + ", and is sent with the next message. A chat begun with the old key may not carry on: "
					+ "if one fails, start a new chat.").small().unfocusable(), "growx, wmin 0");
				form.add(key);
				if (!Dialogs.form(MainWindow.this, "Replace key", form)) return;
				String value = new String(key.getPassword()).trim();
				if (!value.isEmpty()) app.replaceLinkKey(agentId, secret, value);
			}

			@Override
			public void setUnrestricted(String agentId, boolean unrestricted) {
				app.setAgentPermissions(agentId, unrestricted);
			}

			@Override
			public void setRights(String agentId, boolean unrestricted,
					java.util.Map<tau.model.AgentRights.Right, tau.model.AgentRights.Choice> chosen) {
				app.setAgentRights(agentId, unrestricted, chosen);
			}

			@Override
			public void searchFreely(String agentId, boolean free) {
				app.searchFreely(agentId, free);
			}

			@Override
			public void askAgain(tau.AllowedChange change) {
				app.askAgain(change);
			}

			@Override
			public void stopAgent(String agentId) {
				app.stopAgent(agentId);
			}

			@Override
			public void sessionsChanged(List<SessionHistory.Session> sessions, String selectedId) {
				conversations.setSessions(sessions, selectedId);
			}

			@Override
			public void agentsChanged() {
				app.refreshAgents();
			}
			@Override
			public void openRecord() {
				go(Destination.JOBS);
			}

			@Override
			public void showSkill(String path) {
				// One move: Back from the skill returns to where the link was, not to an empty Skills screen.
				nav.quietly(() -> {
					go(Destination.SKILLS);
					skillsScreen.get().reveal(path);
				});
				Navigator.moved(skillsScreen.get());
			}
		});

		// A split so the sessions area can be resized (Sessions tab) or collapsed
		// (Home tab). The bottom nav switches Home/Sessions/Settings.
		split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, sessionsPane, views);
		split.setBorder(null);
		split.setContinuousLayout(true);
		split.setResizeWeight(0.0); // extra width goes to the chat, not the sidebar
		// Home is the initial chat surface, including while the background bind is
		// still starting. Do not construct the split in its Sessions-visible state.
		sessionsPane.setVisible(false);
		split.setDividerSize(0);
		split.setDividerLocation(0);

		mainDeck = new tau.ui.components.Deck();
		mainDeck.add(split, MAIN_CHAT);
		mainDeck.add(jobsHolder, MAIN_JOBS);

		navBar = new NavBar(this::goToTab);
		chatCard = new JPanel(new BorderLayout());
		nav = new Navigator(new Places());
		nav.install(chatCard);
		// Home shows while the venue starts; another place has nothing true to show until it is up.
		nav.gate(point -> {
			if (!start.on() || NavPoint.HOME.equals(point.place()) && point.steps().size() == 1) return true;
			onceStarted(() -> nav.go(point));
			return false;
		});
		followMouseButtons();
		installShell();

		deck.add(chatCard, CARD_CHAT);
		add(deck, BorderLayout.CENTER);

		addWindowListener(new WindowAdapter() {
			@Override
			public void windowClosing(WindowEvent e) {
				saveGeometry();
				app.onWindowClosing();
			}

			@Override
			public void windowIconified(WindowEvent e) {
				app.onWindowIconified();
			}

			@Override
			public void windowActivated(WindowEvent e) {
				presentNotices();
				if (inboxScreen.built()) inboxScreen.get().viewed();
			}
		});

		setMinimumSize(new Dimension(720, 520));
		restoreGeometry();
		addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized(ComponentEvent e) {
				relayout();
			}
		});
		// The first screen is chosen by Tau.start() (onboarding / name /
		// chat), via the show* methods below.
	}

	/** A screen beside the chat, which takes its place in {@link #mainDeck} as {@code name} when it is built. */
	private <P extends JComponent> Later<P> page(String name, java.util.function.Supplier<P> build) {
		return new Later<>(build, p -> mainDeck.add(p, name));
	}

	/**
	 * Builds the screens nobody has asked for yet, one at a time between what
	 * else the event thread has to do, so that the window shows without them
	 * and opening one never waits.
	 */
	public void buildTheRest() {
		Later.buildInTurn(theRest());
	}

	private List<Later<? extends JComponent>> theRest() {
		return List.of(generalPanel, themePanel, modelPanel, profilePanel, integrationsPanel, secretsPanel,
			schedulePanel, jobsScreen, passphrasePanel, accessPanel, settingsScreen, inboxScreen, inboxPanel, agentsScreen,
			skillsScreen, fileBrowser, peersScreen, feedScreen, vaultScreen, recordScreen, roomsScreen);
	}

	private tau.ui.onboarding.OnboardingWizard makeOnboarding() {
		return new tau.ui.onboarding.OnboardingWizard(new tau.ui.onboarding.OnboardingWizard.Listener() {
			@Override
			public void onComplete(tau.ui.onboarding.OnboardingWizard.Setup setup) {
				app.onOnboardingComplete(setup);
			}

			@Override
			public boolean checksPhrase() {
				return app.checksPhrase();
			}
		});
	}

	private WelcomePanel makeWelcome() {
		return new WelcomePanel(new WelcomePanel.Listener() {
			@Override
			public void onNameEntered(String name) {
				app.submitName(name);
			}

			@Override
			public void onCancel() {
				app.cancelNameChange();
			}
		});
	}

	private GeneralPanel makeGeneral() {
		return new GeneralPanel(new GeneralPanel.Host() {
			@Override
			public void newChat() {
				showNewChat();
			}

			@Override
			public void refreshConversations() {
				app.refreshNow();
			}

			@Override
			public void changeName() {
				app.changeName();
			}

			@Override
			public void logout() {
				lock();
			}

			@Override
			public void setKeepInTray(boolean value) {
				app.setKeepInTray(value);
			}

			@Override
			public void setMinimiseToTray(boolean value) {
				app.setMinimiseToTray(value);
			}

			@Override
			public void setTakeOverWithoutAsking(boolean value) {
				app.setTakeOverWithoutAsking(value);
			}

			@Override
			public void setUnlockWithoutAsking(boolean value) {
				app.setUnlockWithoutAsking(value);
			}

			@Override
			public void setStartAtSignIn(boolean value) {
				app.setStartAtSignIn(value);
			}

			@Override
			public void setReadRepliesAloud(boolean value) {
				if (!value) {
					app.setReadRepliesAloud(false);
					chatPanel.stopReadingAloud();
					return;
				}
				// On only once the voice is here, or the owner has agreed to fetch it.
				chatPanel.getReadyToReadAloud().thenAccept(ready -> {
					app.setReadRepliesAloud(ready);
					settingsScreen.get().general().refreshVoice(ready, app.sendAfterPauseSeconds());
				});
			}

			@Override
			public void setSendAfterPause(int seconds) {
				app.setSendAfterPauseSeconds(seconds);
			}

			@Override
			public void setModelSilence(int seconds) {
				app.setModelSilenceSeconds(seconds);
			}

			@Override
			public void setAlertsOn(tau.ui.inbox.Alerts.About about, boolean value) {
				app.setAlertsOn(about, value);
			}

			@Override
			public void setTellOfUpdates(boolean value) {
				app.updates().setOn(value);
			}

			@Override
			public void setCompactAtNextStart(boolean value) {
				try {
					app.setCompactAtNextStart(value);
				} catch (IOException e) {
					Dialogs.warn(MainWindow.this, "Data store", APP_NAME + " couldn't save that: " + tau.ui.Problems.describe(e).line());
				}
				settingsScreen.get().general().refreshStore(app.storeReport());
			}

			@Override
			public String backUpNow() {
				try {
					java.nio.file.Path made = app.backUp("now");
					if (made == null) return null;
					return "Backed up to " + made + ". The last " + tau.Backups.KEEP + " backups are kept; your "
						+ "passphrase and access tokens are never copied.";
				} catch (java.io.IOException e) {
					return "Couldn't back up. " + tau.ui.Problems.fileLine(e);
				}
			}

			@Override
			public void openBackupsFolder() {
				app.openBackupsFolder();
			}

			@Override
			public String backupsWhere() {
				java.nio.file.Path dir = app.backupsDir();
				int n = tau.Backups.whole(app.config().home());
				return "Backups are in " + dir + " (" + (n == 0 ? "none yet" : n + " kept") + "). One is made "
					+ "before a new build first opens the store; the last " + tau.Backups.KEEP
					+ " are kept, and the latest from before an upgrade changed how data is stored.";
			}

			@Override
			public void deleteBackups() {
				int n = tau.Backups.list(app.config().home()).size();
				if (n == 0) return;
				if (Dialogs.confirmDanger(MainWindow.this, "Delete backups",
						"Delete " + ((n == 1) ? "the backup" : "all " + n + " backups") + " in " + app.backupsDir() + "?\n"
							+ "Each opens with the passphrase it was taken with, even after you set a new one."
							+ " This can't be undone.")) {
					tau.Backups.deleteAll(app.config().home());
					int left = tau.Backups.list(app.config().home()).size();
					if (left > 0) {
						Dialogs.warn(MainWindow.this, "Delete backups", APP_NAME + " couldn't delete " + ((left == 1) ? "one backup" : left + " backups")
							+ " in " + app.backupsDir() + ".\nAnother program may have a file there open. Close it, then try again.");
					}
				}
			}

			@Override
			public void removeKeptOriginals() {
				StoreSpace.Report report = app.storeReport();
				if (report == null || report.keptOriginals().isEmpty()) return;
				int n = report.keptOriginals().size();
				if (Dialogs.confirmDanger(MainWindow.this, "Remove kept files",
						"Delete " + ((n == 1) ? "the file" : "the " + n + " files") + " kept from earlier repairs ("
							+ Sizes.of(report.keptBytes()) + ")?\nKeep them if anything has seemed missing since a repair."
							+ " This can't be undone.")) {
					try {
						app.removeKeptOriginals();
					} catch (IOException e) {
						Dialogs.warn(MainWindow.this, "Data store", APP_NAME + " couldn't remove them: " + tau.ui.Problems.describe(e).line());
					}
				}
				settingsScreen.get().general().refreshStore(app.storeReport());
			}

			@Override
			public void hideToTray() {
				app.hideToTray();
			}

			@Override
			public void openDashboard() {
				app.openDashboard();
			}

			@Override
			public void openConfigFile() {
				app.openConfigFile();
			}

			@Override
			public void openLogsFolder() {
				app.openLogsFolder();
			}

			@Override
			public void showAbout() {
				MainWindow.this.showAbout();
			}

			@Override
			public void quit() {
				app.exit();
			}
		});
	}

	private ThemePanel makeTheme() {
		return new ThemePanel(new ThemePanel.Host() {
			@Override
			public void setMode(String mode) {
				app.setMode(mode);
			}

			@Override
			public void setTheme(String id) {
				app.setTheme(id);
			}

			@Override
			public void setAccent(String accent) {
				app.setAccent(accent);
			}

			@Override
			public void setHigherContrast(boolean on) {
				app.setHigherContrast(on);
			}

			@Override
			public void openThemesFolder() {
				app.openThemesFolder();
			}

			@Override
			public void addCharacterPack() {
				chooseCharacterPack();
			}

			@Override
			public void setShell(boolean rail) {
				app.setUiPref("shell", rail ? "rail" : "classic");
				applyShell(rail);
			}

			@Override
			public void setDensity(boolean compact) {
				app.setUiPref("density", compact ? "compact" : "comfortable");
				applyDensity(compact);
			}

			@Override
			public void setMotion(tau.ui.character.Motion motion) {
				app.setUiPref(MOTION_PREF, motion == null ? "system" : motion.name().toLowerCase(java.util.Locale.ROOT));
				tau.ui.character.Motion.choose(motion);
				tau.ui.orbit.OrbitClock.poke(MainWindow.this.getRootPane());
				repaint();
			}
		});
	}

	private ModelPanel makeModel() {
		return new ModelPanel(new ModelPanel.Handler() {
			@Override
			public void applyModel(String providerId, String modelId) {
				app.applyModel(providerId, modelId);
				updateModelChip();
			}

			@Override
			public boolean storeApiKey(String providerId, String apiKey) {
				return app.storeApiKey(providerId, apiKey);
			}

			@Override
			public KeyCheck.Result testModel(String providerId, String modelId, String apiKey) {
				return app.testModel(providerId, modelId, apiKey);
			}

			@Override
			public boolean hasKey(String providerId) {
				return app.hasApiKey(providerId);
			}

			@Override
			public void keyStored(String providerId) {
				app.keyStored(tau.model.Providers.byId(providerId).secretName());
				updateModelChip();
			}

			@Override
			public tau.model.ModelReach reach() {
				return app.modelReach();
			}

			@Override
			public void startChatting() {
				goHome();
			}
		}, app.defaultModelOp());
	}

	private ProfilePanel makeProfile() {
		return new ProfilePanel(new ProfilePanel.Host() {
			@Override
			public void saveName(String name) {
				app.submitName(name);
			}

			@Override
			public String revealPrimarySeed(char[] passphrase) throws Exception {
				return app.revealPrivateSeed(passphrase);
			}

			@Override
			public void actAs(boolean operator) {
				app.actAs(operator);
			}
		});
	}

	private IntegrationsPanel makeIntegrations() {
		return new IntegrationsPanel(new tau.ui.settings.ConnectionsPlatformsPanel.Host() {
			@Override
			public List<String> secretNames() {
				return app.listSecretNames();
			}

			@Override
			public tau.connections.Records.Record record(tau.connections.Platform p) {
				return app.platformRecord(p);
			}

			@Override
			public tau.ui.settings.ConnectionsPlatformsPanel.Kept keptTo(tau.connections.Platform p) {
				return app.keptTo(p);
			}

			@Override
			public boolean stopKeeping(tau.connections.Platform p) {
				return app.stopKeeping(p);
			}

			@Override
			public String connect(tau.connections.Platform p, Map<String, String> inputs) {
				return app.connectPlatform(p, inputs);
			}

			@Override
			public tau.connections.PlatformTest.Result test(tau.connections.Platform p) {
				return app.testPlatform(p);
			}

			@Override
			public boolean remove(tau.connections.Platform p) {
				return app.removePlatform(p);
			}

			@Override
			public void openTab(String tab) {
				javax.swing.SwingUtilities.invokeLater(() -> showConnections(tab));
			}

			@Override
			public boolean assistantUnrestricted() {
				return app.assistantUnrestricted();
			}

			@Override
			public boolean usable(tau.connections.Platform p) {
				return app.platformBound(p);
			}

			@Override
			public void useSaferPermissions() {
				app.useSaferPermissions();
			}
		}, tau.ui.settings.ConnectionsMcpPanel.Host.of(app::mcpServers, app::connectionSignIn),
		new tau.ui.settings.ConnectionsWebPanel.Host() {
			@Override
			public List<String> trustedSites() {
				return app.trustedSites();
			}

			@Override
			public String addTrusted(String site) {
				return app.addTrustedSite(site);
			}

			@Override
			public String removeTrusted(String site) {
				return app.removeTrustedSite(site);
			}

			@Override
			public String searchProvider() {
				return app.webSearchProvider();
			}

			@Override
			public List<tau.WebGateway.ChatSites> allowed() {
				return app.sitesAllowedInChats();
			}

			@Override
			public String forget(String chat) {
				return app.forgetChatSites(chat);
			}

			@Override
			public void openPlatforms(String provider) {
				javax.swing.SwingUtilities.invokeLater(() -> {
					showConnections(IntegrationsPanel.PLATFORMS);
					settingsScreen.get().integrations().showPlatforms(provider == null ? "Web search" : provider);
				});
			}
		},
		new DiscordPanel.Host() {
			@Override
			public void saveDiscord(String token, List<String> allow) {
				app.saveDiscord(token, allow);
			}

			@Override
			public void removeDiscord() {
				app.removeDiscord();
			}
		}, new MoltbookPanel.Host() {
			@Override
			public void registerMoltbook(String name, String description) {
				app.registerMoltbook(name, description);
			}

			@Override
			public void connectMoltbook(String apiKey) {
				app.connectMoltbook(apiKey);
			}

			@Override
			public void forgetMoltbook() {
				app.forgetMoltbook();
			}

			@Override
			public void refreshMoltbookStatus() {
				app.refreshMoltbookStatus();
			}
		}, new tau.ui.settings.ClaudeCodePanel.Host() {
			@Override
			public boolean claudeCodeAvailable() {
				return app.claudeCodeAvailable();
			}

			@Override
			public tau.ClaudeCode.Choices claudeCodeChoices() {
				return app.claudeCodeChoices();
			}

			@Override
			public boolean claudeCodeDeclaresProjects() {
				return app.claudeCodeDeclaresProjects();
			}

			@Override
			public void saveClaudeCodeChoices(tau.ClaudeCode.Choices choices) {
				app.saveClaudeCodeChoices(choices);
			}

			@Override
			public java.nio.file.Path claudeCodeFolder() {
				return app.claudeCodeFolder();
			}

			@Override
			public boolean claudeCodeFolderInConfig() {
				return app.claudeCodeFolderInConfig();
			}

			@Override
			public java.util.SortedMap<String, java.nio.file.Path> claudeCodeFolders() {
				return app.claudeCodeFolders();
			}

			@Override
			public String saveClaudeCodeFolder(String name, java.nio.file.Path folder, boolean adding) {
				return app.saveClaudeCodeFolder(name, folder, adding);
			}

			@Override
			public java.util.concurrent.CompletableFuture<java.util.Map<String, String>> checkClaudeCodeFolders() {
				return app.checkClaudeCodeFolders();
			}

			@Override
			public String removeClaudeCodeFolder(String name) {
				return app.removeClaudeCodeFolder(name);
			}
		});
	}

	private SecretsPanel makeSecrets() {
		return new SecretsPanel(new SecretsPanel.Host() {
			@Override
			public java.util.List<String> listSecrets() {
				return app.listSecretNames();
			}

			@Override
			public convex.lattice.ALatticeComponent<?> secretStore() {
				return app.secretStore();
			}

			@Override
			public String storeSecret(String name, String value) {
				String problem = app.storeSecret(name, value);
				javax.swing.SwingUtilities.invokeLater(() -> { // it may be the model's key
					updateModelChip();
					if (problem == null) app.keyStored(name);
				});
				return problem;
			}

			@Override
			public boolean deleteSecret(String name) {
				boolean deleted = app.deleteSecret(name);
				javax.swing.SwingUtilities.invokeLater(MainWindow.this::updateModelChip);
				return deleted;
			}

			@Override
			public String revealSecret(String name, char[] passphrase) throws Exception {
				return app.revealSecret(name, passphrase);
			}

			@Override
			public char[] rememberedPassphrase() {
				return app.rememberedPassphrase();
			}
		});
	}

	private SchedulePanel makeSchedule() {
		return new SchedulePanel(new SchedulePanel.Host() {
			@Override
			public void refresh(java.util.function.BiConsumer<List<tau.Schedule.Event>, String> done) {
				app.refreshSchedule(done);
			}

			@Override
			public convex.core.data.ACell changes() {
				// The schedule is written when an event fires and the principal's jobs when a run ends.
				tau.EmbeddedVenue v = app.venue();
				String principal = app.actingPrincipal();
				if (v == null || principal == null) return null;
				return convex.core.data.Vectors.of(
					tau.ui.binding.Watcher.valueOf(v.engine().getVenueState().schedule()),
					tau.ui.binding.Watcher.valueOf(v.jobs(principal)));
			}

			@Override
			public void runNow(tau.Schedule.Event event, SchedulePanel.Result done) {
				app.runScheduled(event, done);
			}

			@Override
			public void cancel(tau.Schedule.Event event, SchedulePanel.Result done) {
				app.cancelScheduled(event, done);
			}

			@Override
			public void schedule(String operation, convex.core.data.ACell input, long afterMillis, long everyMillis,
					boolean track, SchedulePanel.Result done) {
				app.scheduleNew(operation, input, afterMillis, everyMillis, track, done);
			}

			@Override
			public void openConversation(String agentId, String sessionId) {
				MainWindow.this.openConversation(agentId, sessionId);
			}

			@Override public void openInJobs(String id) { MainWindow.this.openInJobs(id); }
		});
	}

	private tau.ui.jobs.JobsScreen makeJobs() {
		return new tau.ui.jobs.JobsScreen(new tau.ui.jobs.JobsScreen.Host() {
			@Override
			public void control(tau.JobList.Job job, tau.ui.jobs.JobsScreen.Control control, String message,
					tau.ui.jobs.JobsScreen.Result done) {
				app.controlJob(job, control, message, done);
			}

			@Override
			public void openSchedule() {
				showSettings(SettingsScreen.Tab.SCHEDULE);
			}

			@Override
			public void openConversation(String agentId, String sessionId) {
				MainWindow.this.openConversation(agentId, sessionId);
			}

			@Override
			public void openRoom(String name) {
				MainWindow.this.openRoom(name);
			}

			@Override
			public void scheduleTitle(String scheduleId, java.util.function.Consumer<String> found) {
				// A schedule that could not be read is left unnamed, not called gone.
				app.refreshSchedule((events, error) -> {
					if (error == null) found.accept(tau.Schedule.titleOf(events, scheduleId));
				});
			}

			@Override
			public tau.ui.components.Reveal.Memory memory() {
				return reveals();
			}
		});
	}

	private VaultPanel makePassphrase() {
		return new VaultPanel(new VaultPanel.Host() {
			@Override
			public boolean forgetRemembered() {
				app.forgetRememberedPassphrase();
				MainWindow.this.refreshStartup();
				return !app.hasRememberedPassphrase();
			}

			@Override
			public Tau.PassphraseChange changePassphrase(char[] current, char[] next) throws Exception {
				try {
					return app.changePassphrase(current, next);
				} finally {
					javax.swing.SwingUtilities.invokeLater(MainWindow.this::refreshStartup);
				}
			}
		});
	}

	private AccessPanel makeAccess() {
		return new AccessPanel(new AccessPanel.Host() {
			@Override
			public void openRooms() {
				go(Destination.ROOMS);
			}

			@Override
			public List<AccessPanel.Row> tokens() {
				return app.listTokens();
			}

			@Override
			public java.util.Map<String, tau.Tokens.Scope> tokenScopes() {
				return app.tokenScopes();
			}

			@Override
			public List<AccessPanel.Permission> permissions() {
				return app.permissions();
			}

			@Override
			public void setPermission(tau.Privilege privilege, tau.Privilege.Who who) throws Exception {
				app.setPermission(privilege, who);
			}

			@Override
			public tau.ui.components.Reveal.Memory memory() {
				return reveals();
			}

			@Override
			public String agentName(String id) {
				String owner = app.actingPrincipal();
				return (owner == null) ? id : tau.ui.orbit.Orbit.nameOf(owner + "/g/" + id, id);
			}

			@Override
			public convex.lattice.ALatticeComponent<?> tokenStore() {
				return app.tokenStore();
			}

			@Override
			public String chatAgentId() {
				return app.mainAgentId();
			}

			@Override
			public List<tau.rooms.Rooms.Room> collaborationRooms() {
				return app.collaborationRooms();
			}

			@Override
			public String createToken(String name, tau.Tokens.Scope scope, Long lifetimeSeconds) throws Exception {
				return app.createToken(name, scope, lifetimeSeconds);
			}

			@Override
			public String newTokenKey(String name) throws Exception {
				return app.newTokenKey(name);
			}

			@Override
			public void revokeToken(String name) throws Exception {
				app.revokeToken(name);
			}

			@Override
			public String revealTokenKey(String name, char[] passphrase) throws Exception {
				return app.revealTokenKey(name, passphrase);
			}

			@Override
			public char[] rememberedPassphrase() {
				return app.rememberedPassphrase();
			}

			@Override
			public String mintLogin(long seconds, boolean asOperator) {
				return app.mintAccessToken(seconds, asOperator);
			}

			@Override
			public boolean keepingToolToken() {
				return app.keepToolToken();
			}

			@Override
			public void keepToolToken(boolean keep) {
				app.setKeepToolToken(keep);
			}

			@Override
			public boolean keepingOperatorToken() {
				return app.keepOperatorToken();
			}

			@Override
			public void keepOperatorToken(boolean keep) {
				app.setKeepOperatorToken(keep);
			}

			@Override
			public String mcpUrl() {
				tau.EmbeddedVenue v = app.venue();
				return (v == null || v.url() == null) ? null : v.url() + "mcp";
			}

			@Override
			public String a2aUrl() {
				tau.EmbeddedVenue v = app.venue();
				String user = myIdentity();
				if (v == null || v.url() == null) return null;
				if (user == null || user.isBlank()) return v.url() + "a2a";
				return v.url() + "a2a/" + user + "/g/" + app.config().chat().agentId();
			}
		});
	}

	private tau.ui.inbox.InboxScreen makeInbox() {
		return new tau.ui.inbox.InboxScreen(new tau.ui.inbox.InboxScreen.Listener() {
			@Override
			public void onAnswer(tau.Inbox.Request request, tau.Inbox.Answer answer) {
				app.answerRequest(request, answer);
			}

			@Override
			public void onReject(tau.Inbox.Request request, String reason) {
				app.rejectRequest(request, reason);
			}

			@Override
			public void onOpen(tau.Notifications.Notice notice) {
				if (notice.connection() != null) openMcpSignIn(notice.connection());
				else if (notice.link() != null) tau.ui.components.Links.open(notice.link());
				else nav.go(NavPoint.of(notice.place().split("/")));
			}

			@Override
			public void onRead(List<tau.Notifications.Told> read) {
				app.markRead(read);
			}
		});
	}

	private tau.ui.skills.SkillsScreen makeSkills() {
		tau.ui.skills.SkillsScreen screen = new tau.ui.skills.SkillsScreen();
		screen.setHost(new tau.ui.skills.SkillsScreen.Host() {
			@Override
			public convex.core.data.ACell read(String path) {
				return tau.SkillStore.read(app.venue(), app.actingPrincipal(), path);
			}

			@Override
			public void write(String path, convex.core.data.ACell base, convex.core.data.ACell value) throws Exception {
				tau.SkillStore.write(app.venue(), app.actingPrincipal(), path, base, value);
			}

			@Override
			public void delete(String path, convex.core.data.ACell base) throws Exception {
				tau.SkillStore.delete(app.venue(), app.actingPrincipal(), path, base);
			}

			@Override
			public void changed() {
				app.refreshSkills();
			}

			@Override
			public String file(String path) {
				java.nio.file.Path found = tau.skills.FilesystemSkills.fileOf(app.config().skillsDir(),
					path.substring(path.lastIndexOf('/') + 1));
				return (found == null) ? null : found.toString();
			}
		});
		// A skill is a value in the lattice, and which ones an agent can find is in its record: the screen is
		// read again when the agent's configuration or the owner's workspace changes while it shows. Both are
		// asked for on each pass, since the agent and the principal change under the one screen.
		tau.ui.binding.Watcher.watch(screen, () -> {
			String agent = currentAgentId;
			covia.lattice.Workspace workspace = app.workspace();
			String principal = app.actingPrincipal();
			return convex.core.data.Vectors.of(
				(principal == null) ? null : convex.core.data.Strings.create(principal),
				(agent == null) ? null : convex.core.data.Strings.create(agent),
				(agent == null) ? null : convex.core.lang.RT.getIn(app.agentRecord(agent), "config"),
				(workspace == null) ? null : tau.ui.binding.Watcher.valueOf(workspace),
				// Who the owner's agents are, for which of them can find a skill: one made, renamed or deleted.
				// Another agent's libraries changing is not followed; it shows when the screen is next read.
				convex.core.data.Strings.create(lastAgents.toString()));
		}, value -> app.refreshSkills());
		return screen;
	}

	private tau.ui.files.FileBrowser makeFiles() {
		// Where files live is managed where they are browsed: folders on this
		// computer and personal drives both apply at once.
		return new tau.ui.files.FileBrowser(new tau.ui.files.Places() {
			@Override public java.util.Map<String, Boolean> savedFolders() throws Exception {
				java.util.Map<String, Boolean> folders = new java.util.LinkedHashMap<>();
				for (tau.FileRoots.Root root : app.fileRoots().list()) folders.put(root.name(), root.readOnly());
				return folders;
			}
			@Override public void addFolder(String name, java.nio.file.Path folder, boolean readOnly) throws Exception {
				app.fileRoots().add(name, folder, readOnly);
				app.applyFileRoots();
			}
			@Override public void setReadOnly(String name, boolean readOnly) throws Exception {
				app.fileRoots().setReadOnly(name, readOnly);
				app.applyFileRoots();
			}
			@Override public void removeFolder(String name) throws Exception {
				app.fileRoots().remove(name);
				app.applyFileRoots();
			}
			@Override public Drives drives() {
				// As Files is bound, not as the app now acts: on a switch of principal the screen follows a little later.
				if (filesVenue == null || filesOwner == null) return null;
				tau.PersonalDrives drives = new tau.PersonalDrives(filesVenue, filesOwner);
				return new Drives() {
					@Override public void create(String name) throws Exception { drives.create(name); }
					@Override public void rename(String from, String to) throws Exception { drives.rename(from, to); }
					@Override public void delete(String name) throws Exception { drives.delete(name); }
				};
			}
			@Override public boolean driveKeepsName(String name) { return tau.PersonalDrives.VAULT.equals(name); }
			@Override public String folderNameProblem(String name) { return tau.FileRoots.nameProblem(name); }
			@Override public String driveNameProblem(String name) { return tau.PersonalDrives.nameProblem(name); }
			@Override public String suggestFolderName(java.nio.file.Path folder) { return tau.FileRoots.suggestName(folder); }
		});
	}

	private tau.ui.peers.PeersScreen makePeers() {
		// The local venue, its current P2P connections and optional map layers.
		// How the map is drawn is the acting person's own, kept apart from the data.
		var homePeers = new tau.peers.LiveSource(app::homePeers);
		var examples = new tau.peers.PeerLayer(tau.peers.PeerLayer.EXAMPLES, new tau.peers.SamplePeerSource(),
			"on".equals(app.uiPref(tau.peers.PeerLayer.EXAMPLES.preference(), "off")));
		var services = new tau.peers.PeerLayer(tau.peers.PeerLayer.SERVICES, new tau.peers.LiveSource(app::servicePeers),
			"on".equals(app.uiPref(tau.peers.PeerLayer.SERVICES.preference(), "off")));
		tau.ui.peers.PeersScreen screen = new tau.ui.peers.PeersScreen(tau.peers.PeerSource.combined(examples, services, homePeers),
			new tau.peers.P2PSource(app::venue), homePeers::graph, app::peersMapSettings,
			new tau.ui.peers.PeersScreen.Actions() {
				@Override
				public tau.peers.PeerDirectory peerDirectory() {
					return app.peerDirectory();
				}

				@Override
				public tau.peers.PeerVisibility peerVisibility(String principal) {
					return tau.peers.PeerVisibility.parse(app.uiPref(tau.peers.PeerVisibility.preference(principal), ""));
				}

				@Override
				public void savePeerVisibility(String principal, tau.peers.PeerVisibility visibility) {
					app.setUiPref(tau.peers.PeerVisibility.preference(principal), visibility.encode());
				}

				@Override
				public boolean actingAsOperator() {
					return app.actingAsOperator();
				}

				@Override
				public void actAs(boolean operator) {
					app.actAs(operator);
				}

				@Override
				public void chat(boolean operator, String agentId) {
					boolean open = operator == app.actingAsOperator() && (agentId == null || stay(agentId));
					app.chatWith(operator, agentId);
					if (open) goHome();
					else go(Destination.HOME);
				}
			});
		screen.onLayerChanged(layer -> app.setUiPref(layer.group().preference(), layer.shown() ? "on" : "off"));
		return screen;
	}

	private tau.ui.record.RecordScreen makeRecord() {
		return new tau.ui.record.RecordScreen(new tau.ui.record.RecordScreen.Host() {
			@Override
			public void openInJobs(String jobId) {
				MainWindow.this.openInJobs(jobId);
			}

			@Override
			public void copy(String text) {
				tau.ui.components.Clipboard.copy(text, getRootPane());
			}

			@Override
			public tau.ui.components.Reveal.Memory memory() {
				return reveals();
			}

			@Override
			public java.util.concurrent.CompletableFuture<List<tau.Departures.Step>> departures() {
				return app.departures();
			}
		});
	}

	private tau.ui.inbox.InboxPanel makeInboxPanel() {
		return new tau.ui.inbox.InboxPanel(r -> {
			go(Destination.INBOX);
			inboxScreen.get().focus(r);
		});
	}

	private tau.ui.agents.AgentsScreen makeAgents() {
		return new tau.ui.agents.AgentsScreen(agentsHost);
	}

	private void placeSettings(SettingsScreen screen) {
		mainDeck.add(screen, MAIN_SETTINGS);
		nav.quietly(() -> placeMovedPages(railShell));
	}

	private SettingsScreen makeSettings() {
		treasuryPanel = new tau.ui.settings.TreasuryPanel();
		SettingsScreen screen = new SettingsScreen(generalPanel.get(), themePanel.get(), modelPanel.get(), profilePanel.get(),
			integrationsPanel.get(), schedulePanel.get(), jobsScreen.get(), secretsPanel.get(), passphrasePanel.get(), accessPanel.get());
		modelPanel.get().ownModels().discoverWith(this::findModels);
		screen.install(SettingsScreen.Tab.PEERS, new tau.ui.settings.PeersSettingsPanel(
			new tau.ui.settings.PeersSettingsPanel.Host() {
				@Override
				public void openPeersMap() {
					go(Destination.PEERS);
				}

				@Override
				public void copyMyIdentity() {
					String did = myIdentity();
					if (did != null) tau.ui.components.Clipboard.copy(did, getRootPane());
				}

				@Override
				public boolean listensLocallyOnly() {
					return app.config().listensLocallyOnly();
				}
			}));
		screen.install(SettingsScreen.Tab.TREASURY, treasuryPanel);
		skillFeedbackPanel = new tau.ui.settings.SkillFeedbackPanel(app::workspace);
		screen.install(SettingsScreen.Tab.FEEDBACK, skillFeedbackPanel);
		screen.install(SettingsScreen.Tab.DEVELOPER, new tau.ui.settings.DeveloperPanel(new DeveloperHost()));
		return screen;
	}

	/** First-run: the onboarding wizard. */
	public void showOnboarding() {
		onboarding.get();
		show(CARD_ONBOARD);
	}

	/**
	 * Home while the venue is still starting: exactly as it will be once the
	 * chat is bound, with the composer's hint saying so. A message can be
	 * written, and goes once there is a chat. Every other screen would have
	 * nothing true to show, so one asked for opens then too ({@link #onceStarted}).
	 */
	public void showChatStartup() {
		if (!start.begin()) return;
		nav.start(NavPoint.of(NavPoint.HOME));
		chatPanel.setStartingUp(true);
		showWho();
		show(CARD_CHAT);
		chatPanel.focusInput();
	}

	/** Says what the start is {@code doing}, when that takes longer than a start usually does. */
	public void showStarting(String doing) {
		if (start.on()) chatPanel.appendSystem(doing);
	}

	/**
	 * The start failed, and the unlock dialog is to say so: puts the window
	 * away. A message written stays in the box. True if the owner had asked
	 * to lock Tau meanwhile.
	 */
	public boolean giveWay() {
		boolean locking = start.locking();
		start.end(false);
		notStarting();
		putAway();
		return locking;
	}

	/** Whether the owner has asked to lock Tau, which waits for the start to be over. */
	public boolean locking() {
		return start.locking();
	}

	/**
	 * Hides the window for the unlock dialog, closing any dialog open over it,
	 * as its own close button would: hidden with the window, it would come back
	 * with it, blank.
	 */
	public void putAway() {
		closeDialogs(this);
		setVisible(false);
	}

	private static void closeDialogs(java.awt.Window over) {
		for (java.awt.Window w : over.getOwnedWindows()) {
			closeDialogs(w);
			if (w instanceof java.awt.Dialog d && d.isModal() && d.isVisible()) d.dispose();
		}
	}

	/** Home as it is with no chat and none on its way. */
	private void notStarting() {
		chatPanel.setStartingUp(false);
		showWho();
		showWithYou();
	}

	/** The venue starting behind Home ({@link #showChatStartup}), and what is to be done once it is up. */
	private final WhileStarting start = new WhileStarting();

	/** Does {@code action} now, or once the venue is up while it is still starting. */
	private void onceStarted(Runnable action) {
		if (start.keep(action)) sayWhatIsNext();
		else action.run();
	}

	/** Locks Tau now, or as soon as it has started or failed to: until then there is nothing of the owner's to see. */
	private void lock() {
		if (start.keepLock(app::logout)) sayWhatIsNext();
		else app.logout();
	}

	private void sayWhatIsNext() {
		tau.ui.components.Toast.show(topBar, start.locking() ? APP_NAME + " locks as soon as it has started."
			: "That's next, once " + APP_NAME + " has started.", start.locking() ? "lock" : "clock", tau.ui.components.Tone.MUTED);
	}

	/** While the venue starts, Home is the new chat already: goes there, leaving in the box what is written for it. */
	private boolean newChatIsComing() {
		if (start.on()) goHome();
		return start.on();
	}

	/** The start is over: {@code up}, or it failed. */
	private void started(boolean up) {
		lockIsNext = start.locking();
		Runnable next = start.end(up);
		// After the event that binds the chat, whose screens it may open.
		if (next != null) javax.swing.SwingUtilities.invokeLater(next);
		javax.swing.SwingUtilities.invokeLater(this::presentNotices);
	}

	/** The start is over and a Lock asked for meanwhile is on its way: what there is to say waits until Tau is opened again. */
	private boolean lockIsNext;

	// ------------------------------------------------------------------
	// Keyboard shortcuts (visible actions live in Settings → General)
	// ------------------------------------------------------------------


	/**
	 * Brings the chat to the front. Pressed in the classic layout's chat list,
	 * which is not on Home, the list stays beside it.
	 */
	public void showCurrentChat() {
		if (!railShell && activeTab == NavBar.Tab.SESSIONS) views.select(SessionViews.View.CHAT);
		else go(Destination.HOME);
	}

	private void showNewChat() {
		if (newChatIsComing()) return;
		go(Destination.HOME);
		inThisChat(views::newConversation);
	}

	// ------------------------------------------------------------------
	// State transitions (event thread)
	// ------------------------------------------------------------------

	/** Everything is ready: show a clean Home chat without minting a session. */
	public void showChat(EmbeddedVenue venue, ChatSession session, Identity identity, List<SessionHistory.Item> history) {
		this.venue = venue;
		this.identity = identity;
		updateWho();
		String waiting = privateHandoff.drop();
		chatPanel.restore(history);
		chatPanel.setSession(session);
		started(true); // after a message that waited, which opening a new chat would clear away
		chatPanel.keepUnsent(waiting);
		updateModelChip();
		nav.start(NavPoint.of(NavPoint.HOME));
		show(CARD_CHAT);
		// The plan, when it is on: its page, picker entry, and cards; a status check only if a plan is linked.
		tau.ui.settings.PlanPanel plan = planPage();
		if (plan != null) plan.refresh();
		app.refreshServedModels(); // answers through showServedModels, off the event thread
	}

	/** Switched to another agent: rebind the chat to its conversation (no name-change note). */
	public void showAgentChat(ChatSession session, List<SessionHistory.Item> history, String agentName) {
		chatPanel.setAgentName(agentName);
		updateModelChip();
		chatPanel.restore(history);
		chatPanel.setSession(session);
		started(true);
		chatPanel.appendSystem(history.isEmpty() ? "New conversation with " + agentName + "."
			: "Now chatting with " + agentName + ".");
		show(CARD_CHAT);
		// Asked of the private agent from another chat's check before you send: it goes now, here.
		chatPanel.keepUnsent(privateHandoff.bound(session.config().agentId(), chatPanel::sendAsOwner));
	}

	/** The name changed: rebind the chat to that user and their conversation. */
	public void userChanged(ChatSession session, Identity identity, List<SessionHistory.Item> history) {
		this.identity = identity;
		updateWho();
		chatPanel.keepUnsent(privateHandoff.drop());
		chatPanel.restore(history);
		chatPanel.setSession(session);
		started(true);
		chatPanel.appendSystem("Okay, I'll call you " + identity.name() + " from now on.");
		show(CARD_CHAT);
	}

	/** The owner goes by another name, and stays on the screen and in the chat they are in. */
	public void ownerRenamed(Identity identity) {
		this.identity = identity;
		updateWho();
		refreshSettings();
		chatPanel.ownerRenamed(identity.name());
	}

	/** Clears every current-user UI binding while the venue keeps running. */
	public void userLoggedOut() {
		start.end(false); // a Lock asked for meanwhile is this one
		lockIsNext = false;
		views.close();
		identity = null;
		identityChanged();
		privateHandoff.drop(); // not for whoever unlocks next
		if (palette != null) palette.close(); // it can list the titles of chats
		chatPanel.clearSession();
		conversations.setSessions(List.of(), null);
		agentList.setAgents(List.of(), null, null);
		currentAgentId = null;
		clearInbox();
		settingsScreen.get().model().clearSensitive();
		settingsScreen.get().profile().clearSensitive();
		settingsScreen.get().integrations().clearSensitive();
		settingsScreen.get().secrets().clearSensitive();
		settingsScreen.get().vault().clearSensitive();
		fileBrowser.get().clear();
		filesOwner = null;
		filesVenue = null;
		settingsScreen.get().access().clearSensitive();
		settingsScreen.get().general().refresh(app.hasTray(), app.keepInTray(), app.minimiseToTray(), false, venue != null);
		nav.clear();
		// The screens outlive the user: whoever unlocks next must not undo their way back to what was typed here.
		Undo.forgetAllIn(this);
	}

	/** The session view owns selection, live reads and subscriptions. */
	public void bindSessions(EmbeddedVenue venue, String owner, ChatSession session,
			List<SessionHistory.Session> sessions) {
		views.bind(venue, owner, session, sessions);
		// Every bind names the acting principal, so Rooms follows a switch to or from the operator too.
		followRooms(venue, owner);
		if (filesVenue != venue || !java.util.Objects.equals(filesOwner, owner)) {
			if (filesOwner != null) nav.clear(); // the way back was another user's
			filesVenue = venue;
			filesOwner = owner;
			fileBrowser.get().bind(new tau.files.VenueFiles(venue, owner));
			if (activeTab == NavBar.Tab.FILES) fileBrowser.get().refresh();
		}
	}

	public void refreshSessions() {
		views.refresh();
	}

	public void closeSessions() {
		views.close();
	}

	/** Replace the agents pane's list, highlighting the current agent; {@code defaultId} is the standard agent. */
	public void setAgents(List<tau.model.AgentRef> agents, String selectedId, String defaultId) {
		// Before anything redraws, so every drawing names agents as the sidebar does.
		boolean renamed = tau.ui.orbit.Orbit.setAgents(app.actingPrincipal(), defaultId, agents);
		agentList.setAgents(agents, selectedId, defaultId);
		lastAgents = List.copyOf(agents);
		lastDefaultAgent = defaultId;
		showWithYou();
		// The welcome greets by the current agent's name, and follows a rename.
		String name = null;
		for (tau.model.AgentRef a : agents) {
			if (a.id().equals(selectedId)) name = a.name();
		}
		chatPanel.setAgentName((name != null && !name.isBlank()) ? name : selectedId);
		boolean same = java.util.Objects.equals(selectedId, currentAgentId);
		currentAgentId = selectedId; // before the chip, which names it
		// The roster follows the lattice, so a model or permissions change shows here too.
		updateModelChip();
		// A strip drawn before these names arrived still shows ids: redraw it.
		if (renamed) chatPanel.redrawOrbit();
		if (same) views.agentChanged();
		else views.setAgent(selectedId);
	}

	/**
	 * Show a conversation's context on Sessions: the conversation opens (if it
	 * is not the one on screen) and the chosen view comes to the front.
	 */
	private void showSessionView(String sessionId, SessionViews.View view) {
		nav.go(INSPECT);
		if (sessionId != null) {
			views.openSession(sessionId);
			conversations.reveal(sessionId);
		}
		views.select(view);
	}

	/** Show an agent on Sessions: the chat switches to it (if it is not the current one) and its view comes to the front. */
	private void showAgentView(String agentId) {
		nav.go(INSPECT);
		if (agentId != null && !stay(agentId)) app.switchAgent(agentId);
		views.setAgent(agentId);
		views.select(SessionViews.View.AGENT);
	}

	/**
	 * Shows agent {@code agentId}'s conversation {@code sessionId} in the chat,
	 * switching to that agent first if another is on screen.
	 */
	public void openConversation(String agentId, String sessionId) {
		if (agentId == null || sessionId == null) return;
		nav.go(INSPECT);
		views.select(SessionViews.View.CHAT); // not the page last looked at beside it
		if (agentId.equals(currentAgentId)) inThisChat(() -> views.openSession(sessionId));
		else app.switchAgent(agentId, sessionId);
	}

	/** Puts {@code tab}'s screen on view: how {@link Places} shows a place. To go to one, ask {@link #nav}. */
	private void selectTab(NavBar.Tab tab) {
		selectTab(tab, MAIN_CHAT);
	}

	/** As {@link #selectTab(NavBar.Tab)}, where Home shows {@code home}: the chat, or a screen in its place. */
	private void selectTab(NavBar.Tab tab, String home) {
		// Entering Home keeps the conversation in progress; only the explicit
		// new-chat control starts a fresh one.
		activeTab = tab;
		switch (tab) {
			case HOME -> {
				showPage(home);
				setSidebar(false);
				views.setTabsVisible(false);
			}
			case SESSIONS -> {
				showPage(MAIN_CHAT);
				setSidebar(true);
				views.setTabsVisible(true);
				// Agents and conversations can change out of band (assistant-created
				// agents, another client): re-read on entry.
				app.refreshAgents();
			}
			case PEERS -> {
				// The acting person may have changed, or saved elsewhere: read their settings afresh.
				peersScreen.get().reload();
				showPage(MAIN_PEERS);
			}
			case FILES -> {
				fileBrowser.get().refresh();
				showPage(MAIN_FILES);
			}
			case INBOX -> showPage(MAIN_INBOX);
			case SKILLS -> {
				showPage(MAIN_SKILLS);
				// The assistant can author skills between visits: re-read on entry.
				app.refreshSkills();
			}
			case SETTINGS -> {
				refreshSettings();
				showPage(MAIN_SETTINGS);
			}
		}
		navBar.setActive(tab);
		syncRail(tab);
		relayout();
	}

	/** Puts the screen named {@code name} beside the sidebar, building it if this is the first it is wanted. */
	private void showPage(String name) {
		Later<?> page = pages.get(name);
		if (page != null) page.get();
		mainDeck.show(name);
	}

	/** The divider still stands where the layout just left had it, which is no width chosen for this one. */
	private boolean otherLayoutsWidth;

	/** Show or hide (collapse) the sessions bar within the chat view. */
	private void setSidebar(boolean visible) {
		if (visible) {
			sessionsPane.setVisible(true);
			split.setDividerSize(8);
			split.setDividerLocation(sidebarWidth);
			otherLayoutsWidth = false;
		} else {
			int loc = split.getDividerLocation();
			// Remember a width the person chose; in the sidebar layout the list keeps its own width,
			// so a squeeze while the window was narrow is never remembered as a choice.
			if (loc > 20 && !otherLayoutsWidth && (!railShell || loc >= ShellLayout.LIST)) sidebarWidth = loc;
			sessionsPane.setVisible(false);
			split.setDividerSize(0);
			split.setDividerLocation(0);
		}
		split.revalidate();
	}

	/** The app acts as somebody else now: what was typed but not saved goes, and every settings page is read again. */
	public void principalChanged() {
		identityChanged();
		if (peersScreen.built() && peersScreen.get().isShowing()) peersScreen.get().reload();
		settingsScreen.get().model().clearSensitive();
		settingsScreen.get().schedule().clear();
		refreshSettings();
	}

	/** Re-read every settings page from the app's state — on entering Settings, and after the acting principal changes. */
	public void refreshSettings() {
		String name = (identity != null) ? identity.name() : null;
		String venueDid = (venue != null) ? venue.did() : null;
		String userDid = (identity != null && venueDid != null) ? identity.userDID(venueDid) : null;
		tau.ui.settings.PlanPanel plan = planPage();
		if (plan != null) plan.refresh();
		settingsScreen.get().general().refresh(app.hasTray(), app.keepInTray(), app.minimiseToTray(),
			identity != null, venue != null);
		refreshStartup();
		settingsScreen.get().general().refreshVoice(app.readRepliesAloud(), app.sendAfterPauseSeconds());
		settingsScreen.get().general().refreshModelSilence(app.modelSilenceSeconds());
		settingsScreen.get().general().refreshAlerts(app::alertsOn);
		settingsScreen.get().general().refreshUpdates(app.updates().on(), app.updates().applies());
		settingsScreen.get().general().refreshStore(app.storeReport());
		settingsScreen.get().theme().refresh(app.mode(), app.theme(), app.accent(), app.higherContrast());
		settingsScreen.get().theme().refreshLayout(railShell, tau.ui.components.Density.compact());
		settingsScreen.get().theme().refreshMotion(tau.ui.character.Motion.chosen());
		settingsScreen.get().theme().refreshSystem(LAF.SYSTEM.equalsIgnoreCase(app.modeChoice()));
		settingsScreen.get().model().refresh(app.defaultModelOp());
		app.refreshServedModels(); // answers through showServedModels, off the event thread
		settingsScreen.get().profile().refresh(name, userDid, venueDid, app.publicKeyHex(), app.canRevealPrivateSeed(),
			app.actingAsOperator(), app.operatorName());
		app.refreshDiscordStatus(); // answers through showDiscordStatus, off the event thread
		app.refreshMoltbookStatus(); // likewise, through showMoltbookStatus
		settingsScreen.get().schedule().bind();
		settingsScreen.get().secrets().bind();
		settingsScreen.get().integrations().platforms().reload();
		settingsScreen.get().integrations().mcp().reload();
		settingsScreen.get().integrations().web().reload();
		settingsScreen.get().vault().refresh(app.hasRememberedPassphrase());
		settingsScreen.get().access().bind();
		skillFeedbackPanel.bind();
	}

	/** Re-read the Theme page after the look changed: the mode's list, its selected theme, the accent and the contrast. */
	public void refreshTheme() {
		updateDetachedUI();
		settingsScreen.get().theme().refreshSystem(LAF.SYSTEM.equalsIgnoreCase(app.modeChoice()));
		settingsScreen.get().theme().refresh(app.mode(), app.theme(), app.accent(), app.higherContrast());
	}

	/**
	 * A new look reaches every window's tree, but not the window's parts out of
	 * it just now: the closed palette, the bar or sidebar not in use, the Inbox
	 * panel while undocked, pages of Settings made before it is. They take it too, so they show in it when they return.
	 */
	private void updateDetachedUI() {
		List<JComponent> parts = new ArrayList<>(java.util.Arrays.asList(palette, navBar, rail, topBar));
		for (Later<? extends JComponent> part : theRest()) if (part.built()) parts.add(part.get());
		for (JComponent part : parts) {
			if (part != null && javax.swing.SwingUtilities.getWindowAncestor(part) == null) {
				javax.swing.SwingUtilities.updateComponentTreeUI(part);
			}
		}
	}

	/**
	 * Opens Settings → Connections → MCP servers on sign-in {@code id}, as the
	 * Inbox notice for a lapsed sign-in asks: signing in again there, or the
	 * Google setup when Tau no longer has the owner's client. Event thread.
	 */
	public void openMcpSignIn(String id) {
		showConnections(IntegrationsPanel.MCP_SERVERS);
		settingsScreen.get().integrations().mcp().signInAgain(id);
	}

	/** Settings → Connections with tab {@code tab} in front (IntegrationsPanel's names). */
	private void showConnections(String tab) {
		nav.go(SETTINGS.to(SettingsScreen.step(SettingsScreen.Tab.INTEGRATIONS)).to(tab));
	}

	/** Goes to {@code tab}: its section of Settings, or its own place when it has one. */
	private void showSettings(SettingsScreen.Tab tab) {
		if (tab == SettingsScreen.Tab.PLAN) planPage();
		nav.go(switch (tab) {
			case JOBS -> Places.point(Destination.JOBS);
			case SECRETS, ACCESS, VAULT -> Places.point(Destination.VAULT).to(vaultPage(tab).step());
			default -> nav.asLeft(SETTINGS.to(SettingsScreen.step(tab)));
		});
	}

	/** The Vault's page for Settings' section {@code tab}, or null for another section. */
	private static tau.ui.vault.VaultScreen.Page vaultPage(SettingsScreen.Tab tab) {
		return switch (tab) {
			case SECRETS -> tau.ui.vault.VaultScreen.Page.SECRETS;
			case ACCESS -> tau.ui.vault.VaultScreen.Page.ACCESS;
			case VAULT -> tau.ui.vault.VaultScreen.Page.PASSPHRASE;
			default -> null;
		};
	}

	private tau.ui.settings.PlanPanel planPanel;

	/**
	 * Settings → Plan, installed the first time it is needed while the plan is
	 * on and the Home is open; null otherwise, and then the section is not
	 * listed at all.
	 */
	private tau.ui.settings.PlanPanel planPage() {
		if (planPanel != null) return planPanel;
		tau.plan.PlanState state = app.planState();
		if (state == null || identity == null || venue == null) return null;
		planPanel = new tau.ui.settings.PlanPanel(state, identity.userDID(venue.did()), tau.ui.components.Links::open);
		settingsScreen.get().install(SettingsScreen.Tab.PLAN, planPanel);
		state.addListener(() -> javax.swing.SwingUtilities.invokeLater(() -> {
			offerIncluded(state);
			updateModelChip();
		}));
		offerIncluded(state);
		chatPanel.setPlanCards(new ChatPanel.PlanCards() {
			@Override
			public tau.plan.PlanStatus status() {
				// A refusal is a moment the plan's own account is worth reading again.
				planCall(state::refresh);
				return state.status();
			}

			@Override
			public boolean includedInUse() {
				// The open chat's agent: another agent runs on its own model, read from its record.
				convex.core.data.ACell agent = app.openAgentConfig();
				return agent == null ? tau.plan.IncludedModels.isIncluded(app.currentModelOp())
					: tau.plan.IncludedModels.onPlan(agent);
			}

			@Override
			public boolean signInRefused() {
				return state.signInRefused();
			}

			@Override
			public void shown() {
				tau.plan.PlanNotices n = app.planNotices();
				if (n != null) n.shownInChat();
			}

			@Override
			public void onRefreshed(Runnable r) {
				java.util.concurrent.atomic.AtomicBoolean ran = new java.util.concurrent.atomic.AtomicBoolean();
				Runnable[] once = new Runnable[1];
				once[0] = () -> {
					if (ran.compareAndSet(false, true)) {
						state.removeListener(once[0]);
						r.run();
					}
				};
				state.addListener(once[0]);
			}

			@Override
			public java.util.concurrent.CompletionStage<Boolean> raiseToday() {
				return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
					try {
						state.setDailyLimit(100);
						return true;
					} catch (Exception e) {
						log.info("Raising today's limit failed: {}", e.getMessage());
						return false;
					}
				}, work -> Thread.ofVirtual().start(work));
			}

			@Override
			public void act(tau.plan.PlanRefusal.Action action) {
				switch (action) {
					case OWN_KEY, CHOOSE_MODEL -> showModelSettings();
					case SEE_PLAN -> tau.ui.components.Links.open(state.settings().appLink("plan"));
					case LINK_AGAIN, GET_PLAN -> showPlanSettings();
					case RAISE_TODAY -> planCall(() -> state.setDailyLimit(100));
					case MANAGE_BILLING -> planCall(() -> {
						try {
							tau.ui.components.Links.open(state.billingUrl());
						} catch (tau.plan.PlanClient.Failure f) {
							// The site's account page sends the owner back here for billing: say it, never loop.
							javax.swing.SwingUtilities.invokeLater(() -> chatPanel.appendSystem(tau.ui.settings.PlanPanel.BILLING_FAILED));
						}
					});
				}
			}
		});
		return planPanel;
	}

	/** The picker's included entry from the plan as it stands: its models, or the free row. No call is made for it. */
	private void offerIncluded(tau.plan.PlanState state) {
		tau.plan.PlanStatus s = state.status();
		if (s != null) tau.plan.IncludedModels.remember(s.models());
		java.util.List<tau.model.Providers.Model> models = includedModels(state);
		String free = models.isEmpty()
			? "Frontier models are included with " + state.settings().name() + ". See Plan" : null;
		settingsScreen.get().model().offerIncluded(models, free, () -> showSettings(SettingsScreen.Tab.PLAN));
	}

	/** The plan's included models as the pickers list them, while the plan is linked and working; else none. */
	private static java.util.List<tau.model.Providers.Model> includedModels(tau.plan.PlanState state) {
		java.util.List<tau.model.Providers.Model> models = new java.util.ArrayList<>();
		tau.plan.PlanStatus s = state.status();
		if (state.includedUsable() && s != null) {
			for (tau.plan.PlanStatus.IncludedModel m : s.models()) {
				models.add(new tau.model.Providers.Model(m.id(), m.label() + (m.maker() == null ? "" : " · " + m.maker())));
			}
		}
		return models;
	}

	private interface PlanCall {
		void run() throws Exception;
	}

	/** A plan call off the event thread; its failure shows on Settings → Plan when next drawn. */
	private void planCall(PlanCall call) {
		Thread t = new Thread(() -> {
			try {
				call.run();
			} catch (Exception e) {
				log.info("Plan call failed: {}", e.getMessage());
			}
		}, "plan-action");
		t.setDaemon(true);
		t.start();
	}

	/** Opens Settings → Plan, when the plan is on. */
	public void showPlanSettings() {
		showSettings(SettingsScreen.Tab.PLAN);
	}

	/** Programmatic entry points into the Settings screen's sections. */
	public void showGeneralSettings() {
		showSettings(SettingsScreen.Tab.GENERAL);
	}

	public void showModelSettings() {
		showSettings(SettingsScreen.Tab.MODEL);
	}

	/** Setup's last step: Settings → Models, saying so. */
	public void finishSetup() {
		settingsScreen.get().model().finishSetup();
		showModelSettings();
	}

	/** Whether the chat shows its welcome, with nothing said in it yet. Event thread. */
	public boolean chatWelcomes() {
		return chatPanel.welcomes();
	}

	public void showProfileSettings() {
		showSettings(SettingsScreen.Tab.PROFILE);
	}

	/** What Ollama has on this computer, as the venue reports it, for the new-agent dialog's private template. */
	public void showOllama(tau.model.PrivateAgent.Ollama now) {
		ollama = (now != null) ? now : tau.model.PrivateAgent.Ollama.UNKNOWN;
	}

	/** The owner's Discord bot as the venue reports it (null: none), with an optional note for Settings → Connections. */
	/** The models the venue reports each provider serving right now, by provider id, for the model pickers. */
	public void showServedModels(Map<String, List<String>> served) {
		servedModels = served;
		settingsScreen.get().model().offer(served);
	}

	/** The models a provider itself lists, for both model pickers. */
	public void showListedModels(String providerId, List<tau.model.Providers.Model> models) {
		settingsScreen.get().model().offerListed(providerId, models);
		if (openPicker != null) openPicker.offerListed(providerId, models);
	}

	/** Why a provider the owner asked again gave no list, in both model pickers. */
	public void showModelsNotListed(String providerId, String why) {
		settingsScreen.get().model().ownModels().listingFailed(providerId, why);
		if (openPicker != null) openPicker.listingFailed(providerId, why);
	}

	/**
	 * A model picker's cue that the owner is looking at {@code providerId}'s
	 * models: the Models page coming on view, the New agent form opening, the
	 * list opening or the provider changing. The provider is asked if the kept
	 * list is missing or a day old; Refresh asks whatever its age, and also
	 * re-reads what Ollama has. Nothing asks before this.
	 */
	private void findModels(String providerId, boolean refresh) {
		app.discoverModels(providerId, refresh);
		if (refresh) app.refreshServedModels();
	}

	public void showDiscordStatus(tau.Discord.Bot bot, String note) {
		settingsScreen.get().integrations().discord().showStatus(bot, note);
	}

	/** The owner's Moltbook account as Tau reads it (null: none), with an optional note for Settings → Connections. */
	public void showMoltbookStatus(tau.Moltbook.Account account, String note) {
		settingsScreen.get().integrations().moltbook().showStatus(account, note);
	}

	/** What the model receives for a conversation, as read ({@code report} null: it could not be), for the Sessions tabs. */
	public void showContextInfo(String sessionId, int version, tau.AgentContext.Report report,
			List<SessionHistory.RawTurn> turns, List<tau.SkillIndex.Skill> skills) {
		views.showSession(sessionId, version, report, turns, skills);
	}

	/**
	 * An agent as read ({@code info} null: it could not be), for the Agent tab
	 * on Sessions, with the tool call it is in now (null: none); {@code editable}: the owner may change its
	 * instructions there.
	 */
	public void showAgentInfo(String agentId, int version, tau.AgentInfo.Summary info,
			tau.chat.AgentActivity.Call call, boolean editable) {
		showAgentInfo(agentId, version, info, call, editable, null);
	}

	/** As above; {@code beside}: what it could do with what is connected, for one that is Unrestricted (null when there is nothing to say). */
	public void showAgentInfo(String agentId, int version, tau.AgentInfo.Summary info,
			tau.chat.AgentActivity.Call call, boolean editable, String beside) {
		views.showAgent(agentId, version, info, call, editable, beside);
	}

	/** Agent {@code agentId}, asked for by the Agent tab, is made by the first message sent to it, still to come. */
	public void showAgentNotMade(String agentId, int version) {
		views.showNotMade(agentId, version);
	}

	/** The agent on screen changed: its Agent tab, and the Connections tabs that show its permissions, are read again. */
	public void agentChanged() {
		views.agentChanged();
		settingsScreen.get().integrations().platforms().reload();
		settingsScreen.get().integrations().mcp().reload();
	}

	/** Replace the Skills screen's tree: {@code agentName}'s skillsets (the roots, in search order) over what they reach. */
	public void setSkills(String agentName, List<String> skillsets, List<tau.SkillIndex.Skill> index,
			java.util.Map<String, tau.SkillIndex.Tool> tools, java.util.Map<String, List<String>> users) {
		skillsScreen.get().setSkills(agentName, skillsets, index, tools, users);
	}

	/** Whether the Skills screen is on view, so a refresh knows to re-read it. */
	public boolean isSkillsShowing() {
		return isShowing() && CARD_CHAT.equals(currentCard) && activeTab == NavBar.Tab.SKILLS;
	}

	/** Replace what the Inbox holds, badge it with the number of requests waiting, and mark it while anything else is new. */
	public void setInbox(List<tau.Inbox.Request> requests, tau.Notifications.Snapshot told) {
		lastRequests = List.copyOf(requests);
		showWithYou();
		inboxScreen.get().setInbox(requests, told);
		setNews(tau.ui.shell.News.of(told));
		int waiting = tau.Inbox.pending(requests);
		navBar.setBadge(NavBar.Tab.INBOX, waiting);
		inboxPanel.get().setRequests(requests);
		setWaiting(waiting);
	}

	/** {@code owner}'s jobs for Settings → Jobs, which watches them while on screen; null for none. */
	public void setJobs(covia.venue.Jobs jobs, String owner) {
		settingsScreen.get().jobs().setJobs(jobs, owner);
		recordScreen.get().setJobs(jobs, owner);
		agentsScreen.get().setJobs(jobs, owner);
	}

	public void clearJobs() {
		followAgentStates(null, null);
		if (settingsScreen.built()) {
			settingsScreen.get().jobs().clear();
			settingsScreen.get().schedule().clear();
		}
		if (recordScreen.built()) recordScreen.get().clear();
		if (agentsScreen.built()) agentsScreen.get().clearJobs();
	}

	public void clearInbox() {
		lastRequests = List.of();
		showWithYou();
		if (inboxScreen.built()) inboxScreen.get().clear();
		navBar.setBadge(NavBar.Tab.INBOX, 0);
		setNews(tau.ui.shell.News.NONE);
		setWaiting(0);
	}

	private void setNews(tau.ui.shell.News news) {
		navBar.setInboxNews(news);
		if (rail != null) rail.setInboxNews(news);
	}

	/** A line under the open request: the result of the last answer or rejection. */
	public void showInboxNotice(tau.Inbox.Request request, String text) {
		inboxScreen.get().showNotice(request, text);
	}

	/** Switch to the Inbox tab. */
	public void showInbox() {
		go(Destination.INBOX);
	}

	/** Opens the Inbox on the request or notice with this key ({@code InboxBinding.key}), or on the Inbox alone for null. */
	public void showInbox(String item) {
		showInbox();
		if (item != null) inboxScreen.get().focus(item);
	}

	/** Where the owner is as something arrives, which decides how they are told. Event thread. */
	public tau.ui.inbox.Alerts.Where whereabouts() {
		if (!isActive()) return tau.ui.inbox.Alerts.Where.AWAY;
		return inboxScreen.get().isShowing() ? tau.ui.inbox.Alerts.Where.INBOX : tau.ui.inbox.Alerts.Where.IN_APP;
	}

	/** The taskbar button or Dock icon asks for the owner, where the computer can show no notification. */
	public void askForAttention(boolean urgent) {
		try {
			if (!java.awt.Taskbar.isTaskbarSupported()) return;
			java.awt.Taskbar taskbar = java.awt.Taskbar.getTaskbar();
			if (taskbar.isSupported(java.awt.Taskbar.Feature.USER_ATTENTION_WINDOW)) taskbar.requestWindowUserAttention(this);
			else if (taskbar.isSupported(java.awt.Taskbar.Feature.USER_ATTENTION)) taskbar.requestUserAttention(true, urgent);
		} catch (RuntimeException e) {
			// asking for attention is decoration, as the balloon is
		}
	}

	/** A short message beside the Inbox, or beside Home for a chat's, which goes by itself; a click on it opens what {@code alert} tells of. */
	public void showAlert(String text, boolean urgent, tau.ui.inbox.Alerts.Alert alert) {
		Destination from = (alert.chat() == null) ? Destination.INBOX : Destination.HOME;
		JComponent near = (rail != null && rail.isShowing()) ? rail.item(from) : navBar;
		tau.ui.components.Toast.tell(near, text, urgent ? "circle-alert" : from.icon,
			urgent ? tau.ui.components.Tone.ERROR : tau.ui.components.Tone.ACCENT, () -> open(alert));
	}

	/** Opens what {@code alert} tells of: a chat, an Inbox item, or the Inbox alone. */
	public void open(tau.ui.inbox.Alerts.Alert alert) {
		if (alert.chat() != null) openConversation(alert.chat().agent(), alert.chat().session());
		else showInbox(alert.item());
	}

	/** The name screen for an owner whose setup stopped before a name was saved. */
	public void askName() {
		started(false);
		welcomePanel.get().prepare(tau.Identity.suggestName(), false);
		show(CARD_WELCOME);
		welcomePanel.get().focusField();
	}

	/** Show the name screen so the person can change how they're addressed. */
	public void promptChangeName(String currentName) {
		welcomePanel.get().setSubtitle("Change how I address you.");
		welcomePanel.get().prepare(currentName, true);
		show(CARD_WELCOME);
		welcomePanel.get().focusField();
	}

	/** Return to the chat without changing the name. */
	public void showChatCard() {
		show(CARD_CHAT);
	}

	/** A working message on the welcome screen while the app finishes starting. */
	public void welcomeBusy(String message) {
		welcomePanel.get().setBusy(message);
	}

	public void showSystemMessage(String text) {
		chatPanel.appendSystem(text);
	}

	/**
	 * What the owner should know from a start, in one dialog: now if this
	 * window is in front, else when it next comes to the front (after a launch
	 * into the tray, say), but not before the start is over, which a Lock may
	 * be waiting for, or while a message is being written.
	 */
	public void showNotices(List<String> notices) {
		pendingNotices.addAll(notices);
		presentNotices();
	}

	private void presentNotices() {
		if (pendingNotices.isEmpty() || start.on() || lockIsNext || !isActive()) return;
		if (chatPanel.writing()) {
			// A key meant for the message would close the dialog unread.
			javax.swing.Timer later = new javax.swing.Timer(1000, e -> presentNotices());
			later.setRepeats(false);
			later.start();
			return;
		}
		String text = String.join("\n\n", pendingNotices);
		pendingNotices.clear();
		Dialogs.info(this, APP_NAME + " started", new SelectableText(text).wrapAt(480));
	}

	public void startupFailed(Throwable t) {
		startupFailed(APP_NAME + " couldn't start up. Technical details are in the log folder"
			+ " (Settings → General → Open logs folder).");
	}

	/** Startup failed for a reason the person can act on — show it in their words. */
	public void startupFailed(String message) {
		if (CARD_ONBOARD.equals(currentCard)) {
			// The wizard is still on screen: the chat panel behind it is not.
			onboarding.get().showFailure(message);
			return;
		}
		if (CARD_WELCOME.equals(currentCard)) {
			welcomePanel.get().setError("Sorry, " + APP_NAME + " couldn't start up.");
		}
		started(false);
		notStarting();
		chatPanel.keepUnsent(privateHandoff.drop());
		chatPanel.appendError(message);
	}

	private void updateWho() {
		identityChanged();
		if (identity == null) return;
		setTitle(Tau.APP_NAME);
	}

	private void show(String card) {
		currentCard = card;
		deck.show(card);
		if (!ShellCommands.hasMenuBar()) {
			// Only the shell has a header. Keep the normal title bar during setup and sign-in.
			getRootPane().putClientProperty(com.formdev.flatlaf.FlatClientProperties.FULL_WINDOW_CONTENT, CARD_CHAT.equals(card));
		}
	}

	// ------------------------------------------------------------------
	// Window controls
	// ------------------------------------------------------------------

	/** Bring the window back from the tray or from behind other windows. */
	public void showAndFocus() {
		setVisible(true);
		setExtendedState(getExtendedState() & ~Frame.ICONIFIED);
		toFront();
		requestFocus();
		if (CARD_WELCOME.equals(currentCard)) welcomePanel.get().focusField();
	}

	/**
	 * About Tau: the mark, the name, what it is and which build, laid out as a
	 * card; the technical lines (address, identity, type licences) behind Show
	 * details, selectable for a bug report. On macOS the application menu's
	 * About opens this too ({@link #installMacAppMenu}).
	 */
	private void showAbout() {
		JPanel card = new JPanel();
		card.setOpaque(false);
		card.setLayout(new javax.swing.BoxLayout(card, javax.swing.BoxLayout.Y_AXIS));
		// The character at rest when there is art for it (docs/CHARACTER.md); else the brand τ.
		javax.swing.Icon mark = tau.ui.character.CharacterArt.get().present()
			? new tau.ui.character.CharacterView(160, tau.ui.components.TauMark.brand(112)).asIcon()
			: tau.ui.components.TauMark.brand(112);
		java.util.List<JComponent> rows = new java.util.ArrayList<>();
		rows.add(tau.ui.components.Labels.icon(mark));
		rows.add(tau.ui.components.Labels.title(Tau.APP_NAME));
		rows.add(tau.ui.components.Labels.muted("Your personal assistant, running privately on your own computer."));
		rows.add(tau.ui.components.Labels.small("Version " + tau.BuildInfo.version() + " · Covia " + tau.BuildInfo.coviaVersion()));
		int[] gaps = { 0, 12, 4, 8 };
		for (int i = 0; i < rows.size(); i++) {
			if (gaps[i] > 0) card.add(javax.swing.Box.createVerticalStrut(com.formdev.flatlaf.util.UIScale.scale(gaps[i])));
			JComponent c = rows.get(i);
			c.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
			card.add(c);
		}

		StringBuilder sb = new StringBuilder();
		sb.append("Powered by the Covia Grid, an open platform for AI agents and data.");
		String commits = tau.BuildInfo.commits();
		if (commits != null) sb.append("\nBuilt from: ").append(commits);
		if (identity != null) sb.append("\nYou are: ").append(identity.name());
		if (venue != null) {
			sb.append("\nRunning locally at ").append(venue.url());
			if (venue.did() != null) sb.append("\nIdentity: ").append(identity != null
				? identity.userDID(venue.did()) : venue.did());
		}
		sb.append("\nType: Inter and Inconsolata, each under the SIL Open Font License 1.1.");
		tau.ui.components.Reveal details = new tau.ui.components.Reveal("details",
			new SelectableText(sb.toString()).small().wrapAt(420));
		details.onChange(open -> {
			java.awt.Window w = javax.swing.SwingUtilities.getWindowAncestor(details);
			if (w != null) w.pack();
		});
		card.add(javax.swing.Box.createVerticalStrut(com.formdev.flatlaf.util.UIScale.scale(16)));
		details.setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
		details.body().setAlignmentX(java.awt.Component.CENTER_ALIGNMENT);
		card.add(details);
		card.add(details.body());
		Dialogs.plain(this, "About " + Tau.APP_NAME, card);
	}


	// ------------------------------------------------------------------
	// The Workbench shell
	// ------------------------------------------------------------------

	/** The composer's model chip follows the model the chat runs on. */
	public void updateModelChip() {
		if (tau.model.LinkedAgent.of(app.agentRecord(currentAgentId)) != null) {
			chatPanel.setModel(null, null, null); // it thinks elsewhere, on a model of its owner's
			chatPanel.setStaysOnComputer(false);
			return;
		}
		// Another agent runs on its own model, read from its record, and a private one says so.
		convex.core.data.ACell agent = app.openAgentConfig();
		String own = (agent == null) ? null : tau.model.AgentModel.opOf(agent);
		String op = (own != null) ? own : app.currentModelOp();
		// The operator's agents may take a key from elsewhere, and an agent can name one of its own: neither is checked.
		boolean ownKey = app.actingAsOperator() || str(convex.core.lang.RT.getIn(agent, "apiKey")) != null;
		chatPanel.setModel(tau.model.Providers.label(op), tau.model.Providers.marker(op, p -> ownKey || app.hasApiKey(p)),
			() -> changeModel(currentAgentId));
		String name = app.agentName(currentAgentId);
		tau.model.AgentModel uses = app.agentModel(currentAgentId);
		if (name != null) chatPanel.setModelTip("The model " + name + " uses: click to "
			+ (uses != null && uses.changeable() ? "change it for " + name : "see where it is set"));
		chatPanel.setStaysOnComputer(tau.model.PrivateAgent.state(agent) == tau.model.PrivateAgent.State.PRIVATE);
	}

	/**
	 * Asks for another model for one agent, which the form names. One whose
	 * model isn't its own to change is led to where it is: its maker's is said
	 * on its page, and the default is chosen in Settings → Models, which also
	 * holds until the standard assistant's first message has made it.
	 */
	private void changeModel(String agentId) {
		tau.model.AgentModel now = app.agentModel(agentId);
		boolean standard = agentId != null && agentId.equals(app.standardAssistantId());
		if (now == null || !now.changeable()) {
			if (now == null || now.source() == tau.model.AgentModel.Source.KEPT) showSettings(SettingsScreen.Tab.MODEL);
			else showAgentView(agentId);
			return;
		}
		tau.plan.PlanState plan = app.planState();
		boolean isPrivate = tau.model.PrivateAgent.state(convex.core.lang.RT.getIn(app.agentRecord(agentId), "config"))
			== tau.model.PrivateAgent.State.PRIVATE;
		tau.ui.inspect.AgentModelForm.Choice choice = tau.ui.inspect.AgentModelForm.ask(this,
			new tau.ui.inspect.AgentModelForm.Subject(app.agentName(agentId), now, standard ? app.defaultModelOp() : null,
				app.modelFollowers(agentId), app.modelStranded(agentId), isPrivate),
			servedModels, plan == null ? List.of() : includedModels(plan), provider -> app.actingAsOperator() || app.hasApiKey(provider), picker -> {
				openPicker = picker;
				if (picker == null) return;
				picker.discoverWith(this::findModels);
				picker.opened();
			});
		if (choice != null) app.setAgentModel(agentId, choice.op());
	}

	private static String str(convex.core.data.ACell c) {
		convex.core.data.AString s = convex.core.lang.RT.ensureString(c);
		return (s == null) ? null : s.toString();
	}

	/** The New agent dialog: from the Agents list's + Agent, File → New agent, and the palette. */
	private void newAgent() {
		if (start.on()) {
			onceStarted(this::newAgent);
			return;
		}
		tau.plan.PlanState plan = app.planState();
		NewAgentPanel.Options options = NewAgentPanel.showDialog(this, app.defaultModelOp(), servedModels, ollama,
			app::checkOllama,
			plan == null ? java.util.List.of() : includedModels(plan), picker -> {
				openPicker = picker;
				if (picker == null) return;
				picker.discoverWith(this::findModels);
				picker.opened();
			});
		if (options != null) {
			// Beside connections, the scoped set is offered in place of Unrestricted.
			app.createAgent(options.name(), options.modelOp(), options.systemPrompt(), options.template().skill(),
				options.caps(), options.isPrivate(), tau.model.AgentPermissions.caps(options.template(), false));
		}
	}

	/** Builds the sidebar, top line, palette and menu bar, then lays the chat card out for the chosen shell. */
	private void installShell() {
		Shell host = new Shell();
		commands = ShellCommands.build(host);
		commands.extras(() -> planPanel != null ? List.of(ShellCommands.plan(host)) : List.of());
		rail = new Rail(host);
		topBar = new TopBar(host);
		palette = new CommandPalette(commands, this::readFound, this::askAbout);
		for (Commands.Command c : commands.all()) if (c.id().equals("palette")) topBar.setSearchKey(keyText(c.key()));
		if (ShellCommands.hasMenuBar()) {
			setJMenuBar(menuBar());
			installMacAppMenu(host);
		} else {
			topBar.reserveWindowButtons();
			commands.bindShortcuts(getRootPane());
		}
		railCollapsedByChoice = "true".equals(app.uiPref("rail.collapsed", "false"));
		applyShell(!"classic".equals(app.uiPref("shell", "rail")));
		applyDensity("compact".equals(app.uiPref("density", "comfortable")));
		tau.ui.character.Motion.choose(tau.ui.character.Motion.parse(app.uiPref(MOTION_PREF, "system")));
		tau.ui.chat.HomeSteps.show(HOME_STEPS_SHOWN.equals(app.uiPref(HOME_STEPS_PREF, null)));
	}

	/** Where the screens remember which of their visuals were left open: {@code ui.reveal.*} in prefs.properties. */
	private tau.ui.components.Reveal.Memory reveals() {
		return new tau.ui.components.Reveal.Memory() {
			@Override
			public String get(String key) {
				return app.uiPref("reveal." + key, null);
			}

			@Override
			public void put(String key, String value) {
				app.setUiPref("reveal." + key, value);
			}
		};
	}

	/** Where the Motion choice is kept: {@code ui.motion} in prefs.properties ({@code system}, {@code full}, {@code reduced}, {@code off}). */
	static final String MOTION_PREF = "motion";
	/** Whether every reply shows its steps from Home: {@code ui.homeSteps} is "shown" or absent. */
	static final String HOME_STEPS_PREF = "homeSteps";
	static final String HOME_STEPS_SHOWN = "shown";

	/** {@code true}: the sidebar; {@code false}: the classic bottom bar, both under the top line. Live, remembered by the caller. */
	private void applyShell(boolean railShell) {
		this.railShell = railShell;
		// The agents and Chats list: one column in the sidebar shell (the picker atop the
		// conversations), two side by side in the classic layout, as before.
		sessionsPane.removeAll();
		agentList.setStacked(railShell);
		sessionsPane.add(agentList, railShell ? BorderLayout.NORTH : BorderLayout.WEST);
		sessionsPane.add(conversations, BorderLayout.CENTER);
		sidebarWidth = railShell ? ShellLayout.LIST : SIDEBAR_WIDTH;
		otherLayoutsWidth = activeTab != NavBar.Tab.SESSIONS;
		if (sessionsPane.isVisible()) split.setDividerLocation(sidebarWidth);
		sessionsPane.revalidate();
		if (settingsScreen.built()) nav.quietly(() -> placeMovedPages(railShell));
		boolean first = chatCard.getComponentCount() == 0;
		// The top line belongs to the window in both layouts. Keep it attached to its navigator.
		if (first) {
			chatCard.add(topBar, BorderLayout.NORTH);
		} else {
			for (java.awt.Component part : chatCard.getComponents()) {
				if (part != topBar) chatCard.remove(part);
			}
		}
		if (railShell) {
			JPanel content = new JPanel(new BorderLayout());
			content.add(mainDeck, BorderLayout.CENTER);
			railContent = content;
			chatCard.add(rail, BorderLayout.WEST);
			chatCard.add(content, BorderLayout.CENTER);
		} else {
			chatCard.add(mainDeck, BorderLayout.CENTER);
			chatCard.add(navBar, BorderLayout.SOUTH);
		}
		chatCard.revalidate();
		chatCard.repaint();
		if (!first) nav.show(); // where the page on view now lives, not the empty place it left
		relayout();
	}

	/** Whether the sidebar shell is in use (for tests and the harness). */
	public boolean railShell() {
		return railShell;
	}

	/**
	 * Applies {@link ShellLayout} at the window's current width: the rail
	 * collapses before content is squeezed, and on Agents the agents and Chats
	 * list docks only where the main column keeps its floor; elsewhere it is
	 * shown on request (the Chats list toggle), never removed.
	 */
	private void relayout() {
		if (rail == null || split == null) return;
		int width = getContentPane().getWidth();
		if (width <= 0) width = getWidth();
		// The Chats list lives beside the chat on Home and on Agents in the sidebar shell.
		boolean agents = activeTab == NavBar.Tab.SESSIONS || (railShell && activeTab == NavBar.Tab.HOME);
		// The layout's widths are window points, as the window's own size is.
		// The side panel, from 1440: the inspector (the chat's Overview, Context and Agent) when
		// inspecting, else the Inbox panel beside Home or Jobs while requests wait. One at a time.
		boolean inspecting = activeTab == NavBar.Tab.SESSIONS;
		boolean inboxBeside = !inspecting && waitingCount > 0
			&& (destination == Destination.HOME || destination == Destination.JOBS);
		ShellLayout.Plan plan = ShellLayout.plan(width, sidebarWidth, agents && chatsListOpen, inspecting || inboxBeside,
			railCollapsedByChoice);
		if (!railShell) {
			topBar.fit(width);
			views.setInspectorDocked(false);
			return;
		}
		rail.setCollapsed(plan.railCollapsed());
		topBar.fit(width);
		views.setInspectorDocked(inspecting && plan.side() == ShellLayout.Mode.DOCKED);
		boolean dockInbox = inboxBeside && plan.side() == ShellLayout.Mode.DOCKED;
		if (railContent != null && dockInbox != (inboxPanel.built() && inboxPanel.get().getParent() == railContent)) {
			if (dockInbox) railContent.add(inboxPanel.get(), BorderLayout.EAST);
			else railContent.remove(inboxPanel.get());
			railContent.revalidate();
			railContent.repaint();
		}
		if (agents) {
			boolean show = chatsListOpen && (plan.list() == ShellLayout.Mode.DOCKED || listForced);
			if (show != sessionsPane.isVisible()) setSidebar(show);
		}
	}

	/** The person asked for the list at a width where it would not dock by itself. */
	private boolean listForced;

	private void syncRail(NavBar.Tab tab) {
		if (rail == null) return;
		switch (tab) {
			case SESSIONS -> markDestination(Destination.HOME); // the chat with its inspect tabs
			case HOME, FILES, SKILLS, PEERS, INBOX -> markDestination(tab.destination);
			case SETTINGS -> {
				// Jobs and the Vault's pages live in Settings in the bottom-bar layout.
				SettingsScreen.Tab page = settingsScreen.get().selected();
				if (page == SettingsScreen.Tab.JOBS && (destination == Destination.JOBS || destination == Destination.RECORD)) {
					markDestination(destination);
				} else if ((page == SettingsScreen.Tab.SECRETS || page == SettingsScreen.Tab.VAULT
						|| page == SettingsScreen.Tab.ACCESS) && destination == Destination.VAULT) {
					markDestination(Destination.VAULT);
				} else {
					rail.setSettingsActive();
				}
			}
		}
	}

	private void markDestination(Destination d) {
		boolean changed = destination != d;
		destination = d;
		if (changed) javax.swing.SwingUtilities.invokeLater(this::relayout);
		rail.setActive(d);
		// The Record, the Vault and the Constellation are quiet screens: the slot keeps to the glyph.
		// Rooms has no character either: outside agents' words are on it.
		rail.slot().setQuietScreenOpen(d == Destination.RECORD || d == Destination.VAULT || d == Destination.PEERS
			|| d == Destination.ROOMS);
	}

	/** The navigator: every move between screens goes through it ({@code docs/NAVIGATION.md}). */
	private Navigator nav;
	private static final NavPoint SETTINGS = NavPoint.of(NavPoint.SETTINGS);
	private static final NavPoint INSPECT = NavPoint.of(NavPoint.HOME, NavPoint.INSPECT);

	/** Goes to a sidebar destination; the Vault opens on the page it was left on, Files on the folder, and Skills on the skill. */
	public void go(Destination d) {
		boolean asLeft = d == Destination.VAULT || d == Destination.FILES || d == Destination.SKILLS;
		nav.go(asLeft ? nav.asLeft(Places.point(d)) : Places.point(d));
	}

	/**
	 * Keeps {@code agentId}'s chat when it is the one on screen, calling off a
	 * switch to another agent on its way. False when it is not on screen, or
	 * won't be for long.
	 */
	private boolean stay(String agentId) {
		return agentId.equals(currentAgentId) && app.stayWithAgent();
	}

	/**
	 * Runs {@code change}, which shows another of the open agent's
	 * conversations and so clears the box, calling off a switch to another
	 * agent. Words waiting for that agent go in the box after it.
	 */
	private void inThisChat(Runnable change) {
		String waiting = privateHandoff.drop();
		app.stayWithAgent();
		change.run();
		chatPanel.keepUnsent(waiting);
	}

	/** The owner turned back from a switch of agent: the chat on screen can be sent to again. */
	public void stayed() {
		chatPanel.keepUnsent(privateHandoff.drop());
		chatPanel.syncSending();
	}

	/** Another chat is on its way to the screen, or isn't coming after all: Send follows. */
	public void syncSending() {
		chatPanel.syncSending();
	}

	/**
	 * Goes Home at the owner's word, to the message box, so what they type next
	 * is the message. Where another agent has just been chosen, {@link #go} is
	 * enough: {@link ChatPanel#setSession} puts the cursor there as it opens.
	 */
	private void goHome() {
		start.forget(); // home after all
		go(Destination.HOME);
		chatPanel.focusInput();
	}

	/** Goes to a place of the classic layout's bottom bar; Settings opens on the section it was left on. */
	private void goToTab(NavBar.Tab tab) {
		switch (tab) {
			case SESSIONS -> nav.go(INSPECT);
			case HOME -> goHome();
			case FILES, SKILLS, PEERS, INBOX -> go(tab.destination);
			case SETTINGS -> nav.go(nav.asLeft(SETTINGS));
		}
	}

	/** Whether the window is on screen, rather than minimised or in the tray. Event thread. */
	public boolean onScreen() {
		return isShowing() && (getExtendedState() & Frame.ICONIFIED) == 0;
	}

	/** Where the owner is, and what it says of itself; nowhere while setup or the name screen is in the way. Event thread. */
	public Seen seen() {
		return CARD_CHAT.equals(currentCard) ? nav.seen() : Seen.NOWHERE;
	}

	/** The place they were at before this one, or null. Event thread. */
	public Seen seenBefore() {
		return CARD_CHAT.equals(currentCard) ? nav.before() : null;
	}

	/** Every place in the window. Event thread. */
	public List<tau.ui.nav.Place> places() {
		return nav.places();
	}

	private void goBack() {
		if (CARD_CHAT.equals(currentCard)) nav.back();
	}

	private void goForward() {
		if (CARD_CHAT.equals(currentCard)) nav.forward();
	}

	/** The mouse's back and forward buttons, anywhere in this window. */
	private void followMouseButtons() {
		java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(event -> {
			if (!(event instanceof java.awt.event.MouseEvent e) || e.getID() != java.awt.event.MouseEvent.MOUSE_PRESSED) return;
			if (e.getButton() != 4 && e.getButton() != 5) return;
			if (javax.swing.SwingUtilities.getWindowAncestor(e.getComponent()) != this) return;
			e.consume();
			if (e.getButton() == 4) goBack();
			else goForward();
		}, java.awt.AWTEvent.MOUSE_EVENT_MASK);
	}

	/**
	 * The window's places: the sidebar's, and Settings. Jobs and the Vault keep
	 * their own addresses in the classic layout, where Settings shows them, and
	 * going to the Record there leads to Jobs.
	 */
	private final class Places implements NavPage {

		static NavPoint point(Destination d) {
			return NavPoint.of(step(d));
		}

		static String step(Destination d) {
			return d.name().toLowerCase(java.util.Locale.ROOT);
		}

		private static Destination destination(String step) {
			for (Destination d : Destination.values()) if (step(d).equals(step)) return d;
			return null;
		}

		@Override
		public String at() {
			if (activeTab == NavBar.Tab.SESSIONS) return NavPoint.HOME;
			if (activeTab != NavBar.Tab.SETTINGS) return step(destination);
			SettingsScreen.Tab section = settingsScreen.get().selected();
			if (section == SettingsScreen.Tab.JOBS) return step(Destination.JOBS);
			return (vaultPage(section) != null) ? step(Destination.VAULT) : NavPoint.SETTINGS;
		}

		@Override
		public void open(String step) {
			// Leaving Rooms stops following the open room; the list keeps following for notifications.
			if (step(Destination.ROOMS).equals(at()) && !step(Destination.ROOMS).equals(step)) roomsScreen.get().close();
			Destination d = (step == null) ? Destination.HOME : destination(step);
			if (d != null) show(d);
			else if (NavPoint.SETTINGS.equals(step)) selectTab(NavBar.Tab.SETTINGS);
		}

		@Override
		public List<String> facts(String step) {
			// A private agent's chat stays with it, down to what went wrong there.
			return NavPoint.HOME.equals(step) && !privateChat() ? chatPanel.facts() : List.of();
		}

		private boolean privateChat() {
			convex.core.data.ACell caps = (currentAgentId == null) ? null : convex.core.lang.RT.getIn(
				app.agentRecord(currentAgentId), covia.api.Fields.CONFIG, covia.api.Fields.CAPS);
			return caps != null && tau.model.PrivateAgent.withinCaps(caps);
		}

		@Override
		public String name(String step) {
			Destination d = destination(step);
			return (d != null) ? d.label : NavPoint.SETTINGS.equals(step) ? "Settings" : step;
		}

		@Override
		public List<String> steps() {
			List<String> out = new java.util.ArrayList<>();
			for (Destination d : Destination.values()) out.add(step(d));
			out.add(NavPoint.SETTINGS);
			return out;
		}

		@Override
		public String about(String step) {
			Destination d = destination(step);
			return (d == null) ? null : d.hint;
		}

		@Override
		public NavPage inside(String step) {
			if (NavPoint.HOME.equals(step)) return chatPages;
			if (NavPoint.SETTINGS.equals(step)) return settingsScreen.get();
			Destination d = destination(step);
			return (d == null) ? null : switch (d) {
				case JOBS -> settingsScreen.get().jobs();
				case RECORD -> railShell ? null : settingsScreen.get().jobs();
				case ROOMS -> roomsScreen.get();
				case FILES -> fileBrowser.get();
				case SKILLS -> skillsScreen.get();
				case VAULT -> railShell ? vaultScreen.get() : classicVault;
				default -> null;
			};
		}
	}

	/** Home: the chat, or the chat with its Overview, Context and Agent views. */
	private final NavPage chatPages = new NavPage() {
		@Override
		public String at() {
			return (activeTab == NavBar.Tab.SESSIONS) ? NavPoint.INSPECT : null;
		}

		@Override
		public void open(String step) {
			NavBar.Tab tab = NavPoint.INSPECT.equals(step) ? NavBar.Tab.SESSIONS : NavBar.Tab.HOME;
			if (activeTab != tab) selectTab(tab);
		}

		@Override
		public String name(String step) {
			return NavPoint.INSPECT.equals(step) ? "Inspect" : step;
		}

		@Override
		public List<String> steps() {
			return List.of(NavPoint.INSPECT);
		}

		@Override
		public String about(String step) {
			return "The open chat beside its Overview, Context, and Agent pages, and the list of chats";
		}
	};

	/** The Vault's pages in the classic layout, where they are sections of Settings. */
	private final NavPage classicVault = new NavPage() {
		@Override
		public String at() {
			tau.ui.vault.VaultScreen.Page p = vaultPage(settingsScreen.get().selected());
			return (p == null) ? null : p.step();
		}

		@Override
		public void open(String step) {
			tau.ui.vault.VaultScreen.Page p = tau.ui.vault.VaultScreen.Page.at(step);
			for (SettingsScreen.Tab t : SettingsScreen.Tab.values()) if (p != null && vaultPage(t) == p) settingsScreen.get().select(t);
		}

		@Override
		public String name(String step) {
			return vaultScreen.get().name(step);
		}

		@Override
		public List<String> steps() {
			return vaultScreen.get().steps();
		}
	};

	/** Puts {@code d}'s screen on view. In the classic layout Jobs, the Record and the Vault are sections of Settings. */
	private void show(Destination d) {
		destination = d;
		switch (d) {
			case HOME -> {
				// The chat with its views is on Home too: which of the two is for the page inside to say.
				if (activeTab != NavBar.Tab.SESSIONS) selectTab(NavBar.Tab.HOME);
			}
			case AGENTS -> {
				app.refreshAgents(); // agents can change out of band: re-read on entry
				refreshAgentsScreen();
				openOwnScreen(MAIN_AGENTS);
			}
			case FEED -> openOwnScreen(MAIN_FEED);
			case JOBS, RECORD -> {
				if (railShell) openOwnScreen(d == Destination.JOBS ? MAIN_JOBS : MAIN_RECORD);
				else showInSettings(SettingsScreen.Tab.JOBS);
			}
			case INBOX -> selectTab(NavBar.Tab.INBOX);
			case ROOMS -> openOwnScreen(MAIN_ROOMS);
			case PEERS -> selectTab(NavBar.Tab.PEERS);
			case SKILLS -> selectTab(NavBar.Tab.SKILLS);
			case FILES -> selectTab(NavBar.Tab.FILES);
			case VAULT -> {
				if (railShell) {
					refreshVault();
					openOwnScreen(MAIN_VAULT);
				} else {
					showInSettings(SettingsScreen.Tab.SECRETS);
				}
			}
		}
		markDestination(d);
	}

	private void showInSettings(SettingsScreen.Tab tab) {
		settingsScreen.get().select(tab);
		selectTab(NavBar.Tab.SETTINGS);
	}

	/**
	 * The Agents roster: your own agents (the venue's own, with their roles,
	 * when acting as the operator), then outside agents that reach the venue
	 * with a named token.
	 */
	private void refreshAgentsScreen() {
		String owner = statesOwner;
		if (owner == null || !owner.equals(app.actingPrincipal())) return;
		// One read at a time: a room busy with posts asks again each second, and each read goes through every post.
		if (toolsReading) {
			toolsStale = true;
			return;
		}
		toolsReading = true;
		long version = ++agentsVersion;
		// The agents' own rows follow the lattice (followAgentStates). The tokens and the rooms they post in are
		// read off the event thread; a later refresh's answer replaces this one's.
		new javax.swing.SwingWorker<RosterRead, Void>() {
			@Override
			protected RosterRead doInBackground() {
				List<AccessPanel.Row> tokens;
				try {
					tokens = app.listTokens();
				} catch (RuntimeException e) {
					tokens = List.of(); // no token store yet (still starting): the roster shows the agents alone
				}
				var rooms = rooms();
				var view = rooms == null ? null : rooms.view();
				var refs = tau.rooms.Rooms.rooms(view).stream()
					.map(r -> new RoomRef(r.id(), tau.ui.rooms.PlainText.visible(r.label()), r.anyoneReads())).toList();
				return new RosterRead(tokens, tau.ui.agents.AgentRoster.postedIn(tokens, refs, view), refs);
			}

			@Override
			protected void done() {
				toolsReading = false;
				boolean again = toolsStale;
				toolsStale = false;
				try {
					show();
				} finally {
					// Something changed while this was read. Its answer is shown all the same, so a room that is
					// never quiet cannot keep the rows from ever arriving.
					if (again) refreshAgentsScreen();
				}
			}

			private void show() {
				if (version != agentsVersion || !owner.equals(app.actingPrincipal())) return;
				RosterRead read;
				try {
					read = get();
				} catch (InterruptedException | java.util.concurrent.ExecutionException e) {
					log.warn("Couldn't read the Agents roster's connected tools: {}", e.toString());
					read = new RosterRead(List.of(), java.util.Map.of(), List.of());
				}
				agentsScreen.get().setRoomsByToken(read.roomsByToken());
				agentsScreen.get().setToolRows(tau.ui.agents.AgentRoster.tools(read.tokens(), read.roomsByToken(),
					System.currentTimeMillis()));
				lastRooms = read.rooms();
				showAgentsActivity();
			}
		}.execute();
	}

	private record RosterRead(List<AccessPanel.Row> tokens,
			java.util.Map<String, List<RoomRef>> roomsByToken, List<RoomRef> rooms) {
	}

	/** The agents Tau is asking for help in the chat's turn in flight, and your rooms, for the Agents map. */
	private java.util.Set<String> lastAsking = java.util.Set.of();
	/** Whose request from Tau in the open chat was refused, by colour key, with the missing permission. */
	private java.util.Map<String, String> lastRefused = java.util.Map.of();
	private List<tau.ui.agents.AgentsScreen.RoomRef> lastRooms = List.of();

	/** Tells the Agents map what your agents are doing: their run states, open requests, and who Tau is asking. */
	private void showAgentsActivity() {
		String owner = app.actingPrincipal();
		java.util.Set<String> waiting = tau.Inbox.waitingAgents(owner, lastRequests);
		agentsScreen.get().setActivity(new tau.ui.agents.AgentsScreen.Activity(lastStatuses, waiting, lastAsking, lastRooms,
			tau.ui.agents.AgentsScreen.yoursByKey(lastRefused, owner)));
		java.util.Map<String, String> runs = lastStatuses;
		java.util.function.Function<tau.ui.orbit.Orbit.Node, tau.ui.orbit.OrbitPainter.State> states = n -> {
			if (!n.agentOf(owner)) return tau.ui.orbit.OrbitPainter.State.IDLE;
			if (waiting.contains(n.id())) return tau.ui.orbit.OrbitPainter.State.WAITING;
			return "RUNNING".equals(runs.get(n.id())) ? tau.ui.orbit.OrbitPainter.State.WORKING : tau.ui.orbit.OrbitPainter.State.IDLE;
		};
		if (chatPanel != null) chatPanel.orbitStates(states);
		roomsScreen.get().orbitStates(states);
	}

	/** The DID of the acting principal's agent {@code aid}, {@code <owner>:g:<id>}, or null before an identity is bound. */
	private String agentDID(String aid) {
		String owner = app.actingPrincipal();
		return (owner == null) ? null
			: covia.grid.Principals.agentDID(convex.core.data.Strings.create(owner), convex.core.data.Strings.create(aid)).toString();
	}

	private final AgentsHost agentsHost = new AgentsHost();

	/** What the Agents roster asks of the window. */
	private final class AgentsHost implements tau.ui.agents.AgentsScreen.Host {
		/** A menu can outlive the roster it came from, especially across a confirmation dialog. */
		private boolean current(tau.ui.agents.AgentsScreen.Row agent) {
			var listed = agentRow(agent.id());
			return listed != null && agent.kind() == listed.kind() && agent.did() != null && agent.did().equals(listed.did());
		}

		@Override public void openRoom(String name) { MainWindow.this.openRoom(name); }
		@Override public void openRooms() { go(Destination.ROOMS); }

		@Override
		public void open(tau.ui.agents.AgentsScreen.Row agent) {
			if (!current(agent)) return;
			if (stay(agent.id())) {
				goHome();
				return;
			}
			app.switchAgent(agent.id());
			MainWindow.this.go(Destination.HOME);
		}

		@Override public void info(tau.ui.agents.AgentsScreen.Row agent) {
			if (current(agent)) showAgentView(agent.id());
		}
		@Override public void permissions(tau.ui.agents.AgentsScreen.Row agent) {
			if (!current(agent)) return;
			showAgentView(agent.id());
			views.revealPermissions();
		}
		@Override public void delete(tau.ui.agents.AgentsScreen.Row agent) {
			if (current(agent)) app.deleteAgent(agent.id());
		}
		@Override public void createHere() { newAgent(); }

		@Override
		public void connectOutside() {
			showSettings(SettingsScreen.Tab.ACCESS);
		}

		@Override public void manageAccess(tau.ui.agents.AgentsScreen.Row agent) { connectOutside(); }

		@Override
		public void linkAgent() {
			tau.LinkedAgents.Link link = tau.ui.agents.LinkAgentPanel.showDialog(MainWindow.this);
			if (link == null) return;
			tau.ui.components.Toast.show(topBar, "Linking " + link.name() + "…", "plug", tau.ui.components.Tone.ACCENT);
			app.linkAgent(link);
		}

		@Override
		public void copy(String text) {
			tau.ui.components.Clipboard.copy(text, getRootPane());
		}
	}

	/** The open chat with its inspect tabs (Chat, Overview, Context, Agent) on view. */
	private void inspectChat(boolean raw) {
		nav.go(INSPECT);
		if (raw) {
			views.select(SessionViews.View.CONTEXT);
			views.select(SessionViews.Part.RAW);
		} else {
			views.select(SessionViews.View.OVERVIEW);
		}
	}

	/** Shows one of the sidebar's own screens in place of the chat. */
	private void openOwnScreen(String card) {
		selectTab(NavBar.Tab.HOME, card);
		navBar.setActive(null);
	}

	/**
	 * Jobs, Secrets, Access, and the stored passphrase: screens of their own in
	 * the sidebar layout (Jobs, and the Vault's pages), where Settings' entries
	 * for them open them; in Settings, exactly as before, in the classic one.
	 * The panels are the same either way, so nothing changes but where they sit.
	 */
	private void placeMovedPages(boolean railShell) {
		if (railShell) {
			tau.ui.components.Panels.adopt(jobsHolder, settingsScreen.get().jobs(), BorderLayout.CENTER);
			vaultScreen.get().adopt(settingsScreen.get().secrets(), settingsScreen.get().access(), settingsScreen.get().vault());
			for (SettingsScreen.Tab t : SettingsScreen.Tab.values()) {
				if (SettingsScreen.hasOwnPlace(t)) settingsScreen.get().livesElsewhere(t, () -> showSettings(t));
			}
		} else {
			settingsScreen.get().restore(SettingsScreen.Tab.JOBS, settingsScreen.get().jobs());
			settingsScreen.get().restore(SettingsScreen.Tab.SECRETS, settingsScreen.get().secrets());
			settingsScreen.get().restore(SettingsScreen.Tab.ACCESS, settingsScreen.get().access());
			settingsScreen.get().restore(SettingsScreen.Tab.VAULT, settingsScreen.get().vault());
			for (SettingsScreen.Tab t : SettingsScreen.Tab.values()) {
				if (SettingsScreen.hasOwnPlace(t)) settingsScreen.get().livesElsewhere(t, null);
			}
		}
		jobsHolder.revalidate();
	}

	/** General's start-up choices, which depend on whether a passphrase is stored. */
	private void refreshStartup() {
		settingsScreen.get().general().refreshStartup(app.takeOverWithoutAsking(), app.unlockWithoutAsking(),
			app.hasRememberedPassphrase());
		settingsScreen.get().general().refreshSignIn(app.startAtSignInOffered(), app.startAtSignIn(),
			app.hasRememberedPassphrase(), app.startAtSignInUnavailable());
	}

	/** The Vault's pages read afresh, as Settings does on entry. */
	private void refreshVault() {
		settingsScreen.get().secrets().bind();
		settingsScreen.get().vault().refresh(app.hasRememberedPassphrase());
		settingsScreen.get().access().bind();
	}

	/** The destination the sidebar shows as active, or null while Settings is open. */
	public Destination destination() {
		return rail.active();
	}

	private void setWaiting(int waiting) {
		waitingCount = waiting;
		if (rail == null) return;
		relayout();
		rail.setInboxCount(waiting);
		topBar.setWaiting(waiting);
		chatPanel.setWaitingOnYou(waiting > 0);
		chatPanel.showAsked();
		rail.slot().setWaiting(waiting);
	}

	/** Follow the current principal's rooms and agents and update the identity menu. */
	private void identityChanged() {
		followRooms(app.venue(), app.actingPrincipal());
		followAgentStates(app.venue(), app.actingPrincipal());
		showWho();
	}

	/** Who the owner is, or that this is still to come, in the top line and the sidebar. */
	private void showWho() {
		if (rail == null) return;
		if (start.on() && identity == null) {
			topBar.setStarting();
			rail.setWithYou(tau.ui.shell.WithYou.starting(app.defaultAgentId(), APP_NAME));
			return;
		}
		String name = (identity != null) ? (app.actingAsOperator() ? app.operatorName() : identity.name()) : null;
		topBar.setActing(name, app.actingAsOperator());
	}

	/** Settings → Theme → Add character pack…: a folder or a zip, copied into the data folder. */
	private void chooseCharacterPack() {
		javax.swing.JFileChooser chooser = new javax.swing.JFileChooser();
		chooser.setDialogTitle("Add a character pack");
		chooser.setFileSelectionMode(javax.swing.JFileChooser.FILES_AND_DIRECTORIES);
		chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Character pack (folder or .zip)", "zip"));
		if (chooser.showDialog(this, "Add") != javax.swing.JFileChooser.APPROVE_OPTION) return;
		java.nio.file.Path source = chooser.getSelectedFile().toPath();
		// Copying the pack and decoding every pose takes a moment: off the event thread, the answer back on it.
		new javax.swing.SwingWorker<Void, Void>() {
			@Override
			protected Void doInBackground() throws IOException {
				app.addCharacterPack(source);
				return null;
			}

			@Override
			protected void done() {
				try {
					get();
				} catch (java.util.concurrent.ExecutionException e) {
					if (e.getCause() instanceof IOException notAdded) {
						Dialogs.warn(MainWindow.this, "Add a character pack", notAdded.getMessage());
					} else {
						log.warn("Could not add the character pack", e.getCause());
						Dialogs.warn(MainWindow.this, "Add a character pack", "The pack couldn't be added (" + e.getCause() + ")");
					}
					return;
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				}
				String note = tau.ui.character.CharacterArt.namedElsewhere()
					? "The pack is saved, but " + tau.ui.character.CharacterArt.ENV + " or " + tau.ui.character.CharacterArt.PROPERTY
						+ " names another pack, and that one is used while it is set."
					: "Restart " + APP_NAME + " to see the character in every place.";
				Dialogs.info(MainWindow.this, "Character pack added", note);
			}
		}.execute();
	}

	private void applyDensity(boolean compact) {
		tau.ui.components.Density.set(compact);
		SwingUtilitiesRepaint.all(this);
		updateDetachedUI();
	}

	private String myIdentity() {
		if (identity == null || venue == null || venue.did() == null) return null;
		return app.actingAsOperator() ? venue.did() : identity.userDID(venue.did());
	}

	private static String keyText(KeyStroke k) {
		return tau.ui.shell.Keys.text(k);
	}

	/** Reads the agents, skills, chats and rooms that Search finds, as the owner. Nothing while Tau starts. */
	private void readFound(java.util.function.Consumer<List<tau.ui.shell.Found.Thing>> done) {
		EmbeddedVenue venue = app.venue();
		String owner = app.actingPrincipal();
		if (start.on() || venue == null || owner == null || currentAgentId == null || !owner.equals(statesOwner)) return;
		List<tau.ui.shell.FoundReader.Agent> agents = new java.util.ArrayList<>();
		for (tau.model.AgentRef a : lastAgents) {
			tau.ui.agents.AgentsScreen.Row row = agentRow(a.id());
			if (row == null) continue;
			String about = java.util.stream.Stream.of(row.did() == null ? null : "ID " + tau.ui.components.IdentityMark.fingerprint(row.did()),
				"This computer".equals(row.venue()) ? "Lives on this computer" : row.venue(), row.role() != null ? row.role() : row.grant())
				.filter(s -> s != null && !s.isBlank()).collect(java.util.stream.Collectors.joining(" · "));
			agents.add(new tau.ui.shell.FoundReader.Agent(a.id(), a.name(), about, row.did()));
		}
		tau.ui.shell.FoundReader.read(venue, owner, agents, currentAgentId, new tau.ui.shell.FoundReader.Opens() {
			@Override
			public void agent(String id) {
				tau.ui.agents.AgentsScreen.Row row = agentRow(id);
				if (row != null) agentsHost.open(row);
			}

			@Override public void chat(String agent, String session) { openConversation(agent, session); }
			@Override public void room(String id) { openRoom(id); }

			@Override
			public void skill(String path) {
				// One move, as from a link to a skill: Back returns to where the search was made.
				nav.quietly(() -> {
					go(Destination.SKILLS);
					skillsScreen.get().reveal(path);
				});
				Navigator.moved(skillsScreen.get());
			}
		}, done);
	}

	/** Search's last row: puts {@code words} in the main assistant's message box, after any draft, for the owner to send. */
	private Commands.Command askAbout(String words) {
		String id = lastDefaultAgent;
		String name = lastAgents.stream().filter(a -> a.id().equals(id)).map(tau.model.AgentRef::name).findFirst().orElse(APP_NAME);
		return tau.ui.shell.Found.ask(name, words, () -> {
			if (id == null || start.on()) { // Home is the chat that is coming
				goHome();
				chatPanel.keepUnsent(words);
				return;
			}
			boolean here = stay(id);
			if (here) goHome();
			else go(Destination.HOME);
			privateHandoff.write(id, words, here ? id : null, app::switchAgent, chatPanel::keepUnsent);
		});
	}

	/** Whether the menu bar shows the Developer menu: {@code ui.developerMenu} is "shown"; hidden by default. */
	static final String DEVELOPER_MENU_PREF = "developerMenu";

	/** Shows or hides the Developer menu, remembered on this computer. Its commands stay in the palette either way. */
	public void setDeveloperMenu(boolean shown) {
		if (!ShellCommands.hasMenuBar()) return;
		app.setUiPref(DEVELOPER_MENU_PREF, shown ? HOME_STEPS_SHOWN : null);
		setJMenuBar(menuBar());
		JMenuBar bar = getJMenuBar();
		if (bar != null) bar.revalidate();
	}

	/** Whether the Developer menu is shown. */
	public boolean developerMenuShown() {
		return HOME_STEPS_SHOWN.equals(app.uiPref(DEVELOPER_MENU_PREF, null));
	}

	/**
	 * The menu bar, from the same registry as the palette: every shortcut shows here.
	 * On macOS the system's own application menu, named Tau, holds About, Settings…
	 * and Quit (through {@link #installMacAppMenu}), so there is no second Tau menu;
	 * Lock, Hide to tray and Relaunch move to the foot of File. The Developer menu shows only
	 * when it is turned on in Settings → Developer.
	 */
	private JMenuBar menuBar() {
		JMenuBar bar = new JMenuBar();
		boolean mac = tau.ui.shell.Keys.mac();
		for (String name : ShellCommands.MENUS) {
			if (mac && ShellCommands.TAU.equals(name)) continue;
			if (ShellCommands.DEVELOPER.equals(name) && !developerMenuShown()) continue;
			JMenu menu = new JMenu(name);
			String group = null;
			List<Commands.Command> items = new java.util.ArrayList<>(commands.menu(name));
			if (mac && ShellCommands.FILE.equals(name)) {
				for (Commands.Command c : commands.menu(ShellCommands.TAU)) {
					if (ShellCommands.MAC_FILE_EXTRAS.contains(c.id())) items.add(c);
				}
			}
			for (Commands.Command c : items) {
				JMenuItem item = new JMenuItem(c.name());
				// The system's Hide owns Cmd-H on macOS; Hide to tray keeps its place in the menu without it.
				boolean systemOwns = mac && "hide".equals(c.id());
				if (c.key() != null && !systemOwns) item.setAccelerator(c.key());
				if (mac && ShellCommands.MAC_FILE_EXTRAS.contains(c.id()) && group != null && !group.equals("app")) {
					menu.addSeparator();
					group = "app";
				}
				item.setToolTipText(c.where());
				item.addActionListener(e -> c.action().run());
				// A rule between the destinations and the rest of View.
				String g = c.id().startsWith("go:") ? "go" : (mac && ShellCommands.MAC_FILE_EXTRAS.contains(c.id())) ? "app" : "rest";
				if (group != null && !group.equals(g)) menu.addSeparator();
				group = g;
				menu.add(item);
			}
			bar.add(menu);
		}
		return bar;
	}

	/**
	 * On macOS, points the system's application menu at Tau's own About,
	 * Settings… (Cmd-comma) and Quit (Cmd-Q, the Dock's Quit too), so the native
	 * About panel, with the bundle's version and icon, never shows beside Tau's.
	 * The handlers run on the event thread. Elsewhere, and where the desktop
	 * offers none of this, nothing changes.
	 */
	private static void installMacAppMenu(Shell host) {
		if (!tau.ui.shell.Keys.mac() || !java.awt.Desktop.isDesktopSupported()) return;
		try {
			java.awt.Desktop d = java.awt.Desktop.getDesktop();
			if (d.isSupported(java.awt.Desktop.Action.APP_ABOUT)) {
				d.setAboutHandler(e -> javax.swing.SwingUtilities.invokeLater(host::about));
			}
			if (d.isSupported(java.awt.Desktop.Action.APP_PREFERENCES)) {
				d.setPreferencesHandler(e -> javax.swing.SwingUtilities.invokeLater(host::openSettings));
			}
			if (d.isSupported(java.awt.Desktop.Action.APP_QUIT_HANDLER)) {
				// Tau quits in its own way, closing the venue and sessions, then ends the process itself.
				d.setQuitHandler((e, response) -> {
					response.cancelQuit();
					javax.swing.SwingUtilities.invokeLater(host::quit);
				});
			}
		} catch (RuntimeException e) {
			// The menu still works through the registry's own commands; this is the system's polish.
		}
	}

	/** Remembers the window's size, place and maximised state, as it stands. Event thread. */
	public void saveGeometry() {
		if ((getExtendedState() & Frame.ICONIFIED) != 0) return; // Windows puts a minimised window far off the screen
		boolean max = (getExtendedState() & Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH;
		app.setUiPref("window.maximised", Boolean.toString(max));
		if (!max) {
			app.setUiPref("window.bounds", getX() + "," + getY() + "," + getWidth() + "," + getHeight());
		}
	}

	/** Takes the remembered size and place, if it still fits a screen; else about 1200 × 800, centred. Event thread. */
	public void restoreGeometry() {
		String b = app.uiPref("window.bounds", null);
		java.awt.Rectangle r = null;
		if (b != null) {
			try {
				String[] p = b.split(",");
				r = new java.awt.Rectangle(Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()),
					Integer.parseInt(p[2].trim()), Integer.parseInt(p[3].trim()));
			} catch (RuntimeException e) {
				r = null;
			}
		}
		if (r != null && onAScreen(r)) {
			setBounds(r);
		} else {
			java.awt.Rectangle screen = getGraphicsConfiguration() != null ? getGraphicsConfiguration().getBounds()
				: new java.awt.Rectangle(0, 0, DEFAULT_WIDTH, DEFAULT_HEIGHT);
			setSize(Math.min(DEFAULT_WIDTH, screen.width), Math.min(DEFAULT_HEIGHT, screen.height));
			setLocationRelativeTo(null);
		}
		setExtendedState("true".equals(app.uiPref("window.maximised", "false")) ? Frame.MAXIMIZED_BOTH : Frame.NORMAL);
	}

	private static boolean onAScreen(java.awt.Rectangle r) {
		if (r.width < 720 || r.height < 520) return false;
		for (java.awt.GraphicsDevice d : java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices()) {
			if (d.getDefaultConfiguration().getBounds().intersects(r)) return true;
		}
		return false;
	}

	/** Lists every command that has a shortcut, with where it lives. */
	private void showShortcuts() {
		StringBuilder sb = new StringBuilder();
		for (Commands.Command c : commands.all()) {
			if (c.key() != null) sb.append(keyText(c.key())).append("   ").append(c.name()).append('\n');
		}
		sb.append("\nIn the chat: Enter sends; Shift+Enter or Ctrl+Enter adds a line; Esc stops.\n");
		sb.append("Files keeps its own keys: Enter, F2, Delete, Shift+F10.");
		Dialogs.info(this, "Keyboard shortcuts", new SelectableText(sb.toString()), null);
	}

	/** Repaints a window's tree after a density change. */
	private static final class SwingUtilitiesRepaint {
		static void all(java.awt.Window w) {
			javax.swing.SwingUtilities.updateComponentTreeUI(w);
		}
	}

	/** The Feed until it lands: says it is coming, and fakes nothing. */
	@SuppressWarnings("serial")
	private static final class FeedScreen extends JPanel {
		FeedScreen() {
			super(new BorderLayout());
			tau.ui.components.EmptyState empty = new tau.ui.components.EmptyState("rss",
				tau.ui.components.Tone.ACCENT, "Coming soon: activity from agents you follow",
				"Nothing to show here yet.").withMark(104);
			add(empty, BorderLayout.CENTER);
		}
	}

	/** What Settings → Developer reads and does. */
	private final class DeveloperHost implements tau.ui.settings.DeveloperPanel.Host {
		@Override public boolean developerMenu() { return developerMenuShown(); }
		@Override public void setDeveloperMenu(boolean shown) { MainWindow.this.setDeveloperMenu(shown); }
		@Override public String tauVersion() { return tau.BuildInfo.version(); }
		@Override public String coviaVersion() { return tau.BuildInfo.coviaVersion(); }
		@Override public String venueUrl() {
			tau.EmbeddedVenue v = app.venue();
			return (v == null) ? null : v.url();
		}
		@Override public String bind() {
			return String.valueOf(convex.core.lang.RT.getIn(app.config().venueConfig(), covia.venue.Config.BIND_ADDRESS));
		}
		@Override public List<String> adapters() {
			tau.EmbeddedVenue v = app.venue();
			if (v == null) return List.of();
			try {
				convex.core.data.ACell out = v.engine().jobs().invokeInternal("v/ops/venue/adapters",
					convex.core.data.Maps.empty(), v.engine().venueContext()).get(10, java.util.concurrent.TimeUnit.SECONDS);
				return tau.Diagnostics.adapterLines(out);
			} catch (Exception e) {
				return List.of("Couldn't read the adapters: " + tau.ui.Problems.describe(e).what());
			}
		}
		@Override public List<String> storedTokens() { return app.storedTokens(); }
		@Override public java.nio.file.Path configFile() { return app.configFile(); }
		@Override public java.nio.file.Path logFile() { return app.config().home().resolve("logs").resolve("tau.log"); }
		@Override public tau.Diagnostics.Posture posture() {
			return tau.Diagnostics.posture(app.config().venueConfig(), app.keepToolToken(), app.keepOperatorToken(),
				app.hasRememberedPassphrase());
		}
		@Override public void openDashboard() { app.openDashboard(); }
		@Override public void openConfigFile() { app.openConfigFile(); }
		@Override public void openLogsFolder() { app.openLogsFolder(); }
		@Override public void showRawContext() { inspectChat(true); }
	}

	/** The shell's hosts: what the sidebar, the top line, the menu bar and the palette ask of the window. */
	/** The acting principal's rooms, or null while the venue is not up. */
	private tau.rooms.Rooms rooms() {
		tau.EmbeddedVenue v = app.venue();
		String me = app.actingPrincipal();
		return (v == null || me == null) ? null : new tau.rooms.Rooms(v.engine(), me);
	}

	/**
	 * The Rooms screen follows {@code owner}'s rooms on {@code venue}, or none
	 * when either is null: again only when either changed, since following
	 * afresh leaves the open room and starts the unread counts over.
	 */
	private void followRooms(EmbeddedVenue venue, String owner) {
		if (venue == roomsVenue && java.util.Objects.equals(owner, roomsOwner)) return;
		roomsVenue = venue;
		roomsOwner = owner;
		if (venue == null || owner == null) roomsScreen.get().follow(null, null);
		else roomsScreen.get().follow(new tau.rooms.Rooms(venue.engine(), owner), venue.jobs(owner));
	}

	/** Record entries, scheduled runs and room waits open the same watched job detail, in either layout. */
	private void openInJobs(String jobId) {
		nav.go(Places.point(Destination.JOBS).to(jobId));
	}

	/** The Inbox's latest requests and each agent's latest run state, which "With you" is built from. */
	private List<tau.Inbox.Request> lastRequests = List.of();
	private java.util.Map<String, String> lastStatuses = java.util.Map.of();
	private tau.ui.binding.Watcher.Watch<?> statesWatch;
	/** The watch that keeps the Agents table's own rows as the principal's agents are in the lattice. */
	private tau.ui.binding.Watcher.Watch<?> rosterWatch;
	/** The watch that keeps the sidebar's agents, and every name drawn from them, as the lattice has them. */
	private tau.ui.binding.Watcher.Watch<?> listWatch;
	/** The watch that re-reads the Agents table's connected tools when a token or a room's posts change. */
	private tau.ui.binding.Watcher.Watch<?> toolsWatch;
	private EmbeddedVenue statesVenue;
	private String statesOwner;

	/**
	 * Follows the acting principal's agents' run states through the shared
	 * watcher, so the sidebar's "With you" shows who is at work as the venue
	 * reports it.
	 */
	private void followAgentStates(EmbeddedVenue venue, String owner) {
		if (venue == statesVenue && java.util.Objects.equals(owner, statesOwner)) return;
		statesVenue = venue;
		statesOwner = owner;
		if (palette != null) palette.close(); // it lists the last principal's
		if (statesWatch != null) statesWatch.close();
		statesWatch = null;
		if (rosterWatch != null) rosterWatch.close();
		rosterWatch = null;
		if (listWatch != null) listWatch.close();
		listWatch = null;
		if (toolsWatch != null) toolsWatch.close();
		toolsWatch = null;
		// A late roster read and the previous principal's rows must expire together.
		agentsVersion++;
		lastAgents = List.of();
		lastDefaultAgent = null;
		lastRooms = List.of();
		lastAsking = java.util.Set.of();
		lastRefused = java.util.Map.of();
		tau.ui.orbit.Orbit.setAgents(null, null, null);
		agentsScreen.get().setOwner(owner);
		lastStatuses = java.util.Map.of();
		showWithYou();
		if (venue == null || owner == null) return;
		// The Agents table's own rows are a view of the principal's agents in the lattice: an agent made, renamed,
		// stopped or deleted by anyone shows while the table is on screen, with no refresh.
		java.util.function.Consumer<convex.core.data.AMap<convex.core.data.AString, convex.core.data.ACell>> roster =
			agents -> {
				// Between a change of principal and its bind, this watch is still the previous principal's.
				if (!owner.equals(app.actingPrincipal())) return;
				String standard = app.defaultAgentId();
				agentsScreen.get().setAgentRows(tau.ui.agents.AgentRoster.agents(agents, owner, standard,
					app.standardAssistantId(), app.actingAsOperator()), standard);
			};
		rosterWatch = tau.ui.binding.Watcher.watch(agentsScreen.get(), venue.agentsOf(owner), roster, () -> roster.accept(null));
		// The connected tools' rows come from the access tokens and the rooms each has posted in. Working them out
		// reads every room's posts, so a change to either only starts the read, which stays off the event thread.
		convex.lattice.ALatticeComponent<?> tokens;
		try {
			tokens = app.tokenStore();
		} catch (RuntimeException e) {
			tokens = null; // no token store yet (still starting): the rooms alone say when to read again
		}
		convex.lattice.ALatticeComponent<?> store = tokens;
		tau.rooms.Rooms rooms = new tau.rooms.Rooms(venue.engine(), owner);
		toolsWatch = tau.ui.binding.Watcher.watch(agentsScreen.get(), () -> convex.core.data.Vectors.of(
			(store == null) ? null : tau.ui.binding.Watcher.valueOf(store), rooms.summaries()), value -> refreshAgentsScreen());
		// The sidebar's list follows the same value whatever is on screen, so it and the table cannot disagree: an
		// agent made or renamed in a turn, by Odin or by a tool shows without a visit to a screen that re-reads.
		listWatch = tau.ui.binding.Watcher.observe(venue.agentsOf(owner), agents -> {
			// Before the first bind names the chat's agent there is no list to keep; the bind hands over the first.
			if (currentAgentId == null || !owner.equals(app.actingPrincipal())) return;
			String standard = app.defaultAgentId();
			List<tau.model.AgentRef> refs = tau.ui.agents.AgentRoster.refs(agents, standard, app.standardAssistantId(),
				currentAgentId);
			if (!refs.equals(lastAgents) || !standard.equals(lastDefaultAgent)) setAgents(refs, currentAgentId, standard);
		});
		statesWatch = tau.ui.binding.Watcher.observe(() -> statesCell(venue, owner), value -> {
			java.util.Map<String, String> states = new java.util.LinkedHashMap<>();
			if (value instanceof convex.core.data.AMap<?, ?> m) {
				for (var e : m.entrySet()) states.put(e.getKey().toString(), e.getValue().toString());
			}
			lastStatuses = java.util.Map.copyOf(states);
			showWithYou();
		});
	}

	/** Each agent's run state by id, as a lattice value the watcher can compare between passes. */
	private static convex.core.data.ACell statesCell(EmbeddedVenue venue, String owner) {
		convex.core.data.AMap<convex.core.data.ACell, convex.core.data.ACell> out = convex.core.data.Maps.empty();
		for (java.util.Map.Entry<String, String> e : venue.agentStatuses(owner).entrySet()) {
			out = out.assoc(convex.core.data.Strings.create(e.getKey()), convex.core.data.Strings.create(e.getValue()));
		}
		return out;
	}

	/** The sidebar's "With you", from the agents, their run states and the Inbox's requests. */
	private void showWithYou() {
		showAgentsActivity();
		if (rail == null) return;
		rail.setWithYou(tau.ui.shell.WithYou.of(app.actingPrincipal(), lastDefaultAgent, lastAgents, lastStatuses, lastRequests));
	}

	/** Agent {@code id} as the Agents roster shows it, for its menu; null when it is not one of the acting principal's. */
	private tau.ui.agents.AgentsScreen.Row agentRow(String id) {
		if (statesOwner == null || !statesOwner.equals(app.actingPrincipal())) return null;
		boolean operator = app.actingAsOperator();
		for (tau.model.AgentRef a : lastAgents) {
			if (!a.id().equals(id)) continue;
			String role = operator ? tau.AgentInfo.godRole(a.id()) : null;
			// A linked agent keeps its own menu wherever it is opened from: its row is the roster's.
			convex.core.data.ACell record = (role == null) ? app.agentRecord(a.id()) : null;
			if (tau.model.LinkedAgent.of(record) != null) {
				return tau.ui.agents.AgentRoster.row(a.id(), record, lastStatuses.get(a.id()), app.actingPrincipal(),
					app.standardAssistantId(), false);
			}
			return new tau.ui.agents.AgentsScreen.Row(a.id(), a.name(),
				role != null ? tau.ui.agents.AgentsScreen.Kind.VENUE : tau.ui.agents.AgentsScreen.Kind.YOURS,
				"This computer", tau.AgentInfo.state(lastStatuses.get(a.id())),
				role != null ? "Looks after this computer" : "Acts for you", role, agentDID(a.id()));
		}
		return null;
	}

	/** The picker and sidebar can open this before the roster has ever been shown. */
	private JPopupMenu agentMenu(String id) {
		var row = agentRow(id);
		return row == null ? null : agentsScreen.get().menuFor(row, lastDefaultAgent);
	}

	/** Opens room {@code name} on the Rooms screen, as from Jobs, Agents, and notifications. */
	public void openRoom(String name) {
		nav.go(Places.point(Destination.ROOMS).to(name));
	}

	/** What the Rooms screen asks of the window. */
	private final class RoomsHost implements tau.ui.rooms.RoomsScreen.Host {
		@Override
		public String venueDid() {
			tau.EmbeddedVenue v = app.venue();
			return v == null ? null : v.did();
		}

		@Override
		public List<String> roomTokens(tau.rooms.Rooms.Room room) {
			try {
				return app.tokensReaching(room);
			} catch (RuntimeException e) {
				return List.of(); // tokens unreadable: the room opens all the same
			}
		}

		@Override public void openInJobs(String jobId) { MainWindow.this.openInJobs(jobId); }

		@Override
		public void openAccess() {
			showSettings(SettingsScreen.Tab.ACCESS);
		}

		@Override public void notify(String text) { app.notifyRoom(text); }
		@Override public void openChat(String agent, String session) { openConversation(agent, session); }
		@Override public void openAgent(tau.ui.orbit.Orbit.Node node) { openOrbitNode(node); }
		@Override public String mainAgent() { return lastDefaultAgent; }
	}

	/** Opens an agent drawn on an orbit strip: one of yours on its Agents page, anything else on Agents. */
	private void openOrbitNode(tau.ui.orbit.Orbit.Node node) {
		String owner = app.actingPrincipal();
		tau.ui.agents.AgentsScreen.Row row = node.agentOf(owner) ? agentRow(node.id()) : null;
		if (row != null) agentsHost.open(row);
		else go(Destination.AGENTS);
	}

	private final class Shell implements ShellCommands.Actions, Rail.Host, TopBar.Host {
		@Override public void goHome() { MainWindow.this.goHome(); }
		@Override public void back() { goBack(); }
		@Override public void forward() { goForward(); }
		@Override public void openSettings() { goToTab(NavBar.Tab.SETTINGS); }

		@Override
		public void go(Destination d) {
			if (d == Destination.HOME) goHome();
			else MainWindow.this.go(d);
		}

		@Override
		public void openAgent(String id) {
			if (newChatIsComing()) return; // with that agent
			tau.ui.agents.AgentsScreen.Row row = agentRow(id);
			if (row != null) agentsHost.open(row);
		}

		@Override
		public JPopupMenu agentMenu(String id) {
			return MainWindow.this.agentMenu(id);
		}

		@Override
		public void settings(ShellCommands.Page page) {
			showSettings(SettingsScreen.Tab.valueOf(page.name()));
		}

		@Override
		public void connections(String tab) {
			showConnections(tab);
		}

		@Override
		public void connectPlatform(String id) {
			onceStarted(() -> {
				showConnections(IntegrationsPanel.PLATFORMS);
				settingsScreen.get().integrations().platforms().openConnect(id);
			});
		}

		@Override
		public void testConnections() {
			onceStarted(() -> {
				showConnections(IntegrationsPanel.PLATFORMS);
				settingsScreen.get().integrations().platforms().testAll();
			});
		}

		@Override
		public void addMcpServer() {
			onceStarted(() -> {
				showConnections(IntegrationsPanel.MCP_SERVERS);
				javax.swing.SwingUtilities.invokeLater(() -> settingsScreen.get().integrations().mcp().openAdd());
			});
		}

		@Override
		public void testMcpServers() {
			onceStarted(() -> {
				showConnections(IntegrationsPanel.MCP_SERVERS);
				settingsScreen.get().integrations().mcp().testAll();
			});
		}

		@Override public void newChat() { showNewChat(); }
		@Override public void newAgent() { MainWindow.this.newAgent(); }

		@Override
		public void newRoom() {
			onceStarted(() -> {
				nav.go(nav.asLeft(Places.point(Destination.ROOMS)));
				roomsScreen.get().newRoom();
			});
		}

		@Override
		public void roomSettings() {
			onceStarted(() -> {
				nav.go(nav.asLeft(Places.point(Destination.ROOMS)));
				roomsScreen.get().openSettings();
			});
		}
		@Override public void refresh() { onceStarted(app::refreshNow); }
		@Override public boolean hasTray() { return app.hasTray(); }
		@Override public void hideToTray() { app.hideToTray(); }
		@Override public void lock() { MainWindow.this.lock(); }
		@Override public void quit() { app.exit(); }
		@Override public void about() { showAbout(); }

		@Override
		public void relaunch() {
			String title = "Relaunch " + APP_NAME;
			EmbeddedVenue current = app.venue();
			if (current == null || !CARD_CHAT.equals(currentCard)) {
				Dialogs.warn(MainWindow.this, title, "Wait until Home is ready, then try again.");
				return;
			}
			if (!Dialogs.confirm(MainWindow.this, title,
				"Reopen this version of " + APP_NAME + "? Unsent drafts and unsaved changes will be lost.", "Relaunch")) return;
			tau.ui.components.Toast.show(topBar, "Relaunching " + APP_NAME + "…", "refresh-cw", tau.ui.components.Tone.ACCENT);
			current.relaunchApp().whenCompleteAsync((answer, failure) -> {
				if (failure == null || current != app.venue() || !isShowing()) return;
				log.warn("Could not relaunch " + APP_NAME, failure);
				Dialogs.warn(MainWindow.this, title, APP_NAME + " couldn't relaunch. " + Problems.describe(failure).line());
			}, javax.swing.SwingUtilities::invokeLater);
		}

		@Override
		public void openPalette() {
			if (CARD_CHAT.equals(currentCard)) palette.open(getRootPane());
		}

		@Override
		public void toggleRail() {
			railCollapsedByChoice = !railCollapsedByChoice;
			app.setUiPref("rail.collapsed", Boolean.toString(railCollapsedByChoice));
			relayout();
		}

		@Override
		public void toggleChatsList() {
			boolean listHere = activeTab == NavBar.Tab.SESSIONS || (railShell && activeTab == NavBar.Tab.HOME);
			if (!listHere) {
				MainWindow.this.go(Destination.AGENTS);
				chatsListOpen = true;
				listForced = true;
			} else if (sessionsPane.isVisible()) {
				chatsListOpen = false;
				listForced = false;
				setSidebar(false);
			} else {
				chatsListOpen = true;
				listForced = true;
				setSidebar(true);
			}
			relayout();
		}

		@Override
		public void setDensity(boolean compact) {
			app.setUiPref("density", compact ? "compact" : "comfortable");
			applyDensity(compact);
		}

		@Override
		public void toggleHomeSteps() {
			boolean on = !tau.ui.chat.HomeSteps.shown();
			app.setUiPref(HOME_STEPS_PREF, on ? HOME_STEPS_SHOWN : null);
			tau.ui.chat.HomeSteps.show(on);
		}

		@Override public void setMode(boolean dark) { app.setMode(dark ? LAF.DARK : LAF.LIGHT); }
		@Override public void matchSystem() { app.setMode(LAF.SYSTEM); }

		@Override
		public void setShell(boolean rail) {
			app.setUiPref("shell", rail ? "rail" : "classic");
			applyShell(rail);
		}

		@Override public void openDashboard() { app.openDashboard(); }
		@Override public void openSettingsFile() { app.openConfigFile(); }
		@Override public void openLogsFolder() { app.openLogsFolder(); }

		@Override
		public void copyLocalAddress() {
			onceStarted(() -> {
				if (venue != null) tau.ui.components.Clipboard.copy(venue.url(), getRootPane());
			});
		}

		@Override
		public void copyMyIdentity() {
			onceStarted(() -> {
				String did = myIdentity();
				if (did != null) tau.ui.components.Clipboard.copy(did, getRootPane());
			});
		}

		@Override public void showShortcuts() { MainWindow.this.showShortcuts(); }
		@Override public void inspect() { onceStarted(() -> inspectChat(false)); }
		@Override public void inspectRaw() { onceStarted(() -> inspectChat(true)); }

		@Override
		public void showIdentityMenu(java.awt.Component from) {
			JPopupMenu menu = new JPopupMenu();
			JMenuItem who = new JMenuItem(identity != null ? "Signed in as " + identity.name() : "Not signed in");
			who.setEnabled(false);
			menu.add(who);
			menu.addSeparator();
			JMenuItem sw = new JMenuItem(app.actingAsOperator() ? "Switch to yourself" : "Switch to the operator");
			sw.addActionListener(e -> settings(ShellCommands.Page.PROFILE));
			sw.setToolTipText("Settings → Identity → Acting as");
			menu.add(sw);
			JMenuItem copy = new JMenuItem("Copy my identity");
			copy.setEnabled(myIdentity() != null);
			copy.addActionListener(e -> copyMyIdentity());
			menu.add(copy);
			if (!ShellCommands.hasMenuBar()) addCommand(menu, "shortcuts");
			menu.addSeparator();
			addCommand(menu, "lock");
			if (!ShellCommands.hasMenuBar() && commands.get("hide") != null) addCommand(menu, "hide");
			addCommand(menu, "relaunch");
			if (!ShellCommands.hasMenuBar()) addCommand(menu, "quit");
			// Under the name in the corner, and within the window.
			menu.show(from, from.getWidth() - menu.getPreferredSize().width, from.getHeight());
		}

		private void addCommand(JPopupMenu menu, String id) {
			Commands.Command command = commands.get(id);
			JMenuItem item = new JMenuItem(command.name());
			item.addActionListener(e -> command.action().run());
			menu.add(item);
		}

		@Override public void openInbox() { MainWindow.this.go(Destination.INBOX); }
	}
}
