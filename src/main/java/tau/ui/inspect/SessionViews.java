package tau.ui.inspect;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;
import java.awt.Component;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.FlatClientProperties;

import tau.AgentContext;
import tau.AgentInfo;
import tau.SessionHistory;
import tau.SkillIndex;
import tau.EmbeddedVenue;
import tau.chat.ChatSession;
import tau.chat.LiveTurn;
import covia.venue.AgentEvents;
import tau.ui.chat.ActivityLabels;
import tau.ui.chat.ChatPanel;
import tau.ui.chat.SessionFeed;
import tau.ui.components.Clipboard;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.SelectableText;
import tau.ui.components.Toast;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Venue;
import tau.ui.components.EmptyState;
import tau.ui.components.Loading;
import tau.ui.components.Panels;
import tau.ui.components.Tone;

/**
 * The chat with tabs along its top: <em>Chat</em>, then the read-only views
 * of the conversation on screen — <em>Overview</em> and <em>Context</em>,
 * what its model receives, from {@link ContextInspector} — and <em>Agent</em>,
 * what it belongs to, from {@link AgentInspector}. Context carries the pieces
 * of the assembled context as its own row of tabs ({@link Part}), so the top
 * row stays four wide. On the Sessions screen the tab row shows; on Home the
 * chat stands alone and the row is hidden, so the everyday screen carries
 * none of it.
 *
 * <p>The views are read when one is first shown, and read again when the
 * conversation on screen moves on or changes, so a view is never older than
 * the transcript beside it. Reads run off the event thread through the
 * {@link Host} and answer through {@link #showSession} and {@link #showAgent};
 * an answer for a conversation or agent no longer on screen is dropped.
 */
@SuppressWarnings("serial")
public final class SessionViews extends JPanel implements AutoCloseable {

	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SessionViews.class);

	/** Reads a view's data off the event thread; the answer arrives through {@code show…}. */
	public interface Host {
		/** Read what the model receives for the conversation, answering through {@link #showSession}. */
		void loadSession(String sessionId, int version);

		/** Read what the agent is, answering through {@link #showAgent}. */
		void loadAgent(String agentId, int version);

		/**
		 * Give the agent new instructions, from its Agent tab, where they were
		 * {@code from} when the owner began; answered through {@link #settingChanged}.
		 */
		void saveInstructions(String agentId, String from, String instructions);

		/** Set how many tool steps the agent may take in one turn; null for the default. */
		default void saveTurnLimit(String agentId, Long limit) {
		}

		/** Give one part of the agent's setup back Tau's default. */
		default void restorePart(String agentId, tau.chat.SetupDefaults.Part part) {
		}

		/** Merge {@code change}, a list it is set up with changed on its page, into the agent's configuration, which was {@code from}. */
		default void changeSetup(String agentId, convex.core.data.ACell from, convex.core.data.AMap<convex.core.data.AString, convex.core.data.ACell> change) {
		}

		/** Ask for another model for this one agent. */
		default void changeModel(String agentId) {
		}

		/** Make an agent Unrestricted (true), or give the main assistant the scoped set (false). */
		default void setUnrestricted(String agentId, boolean unrestricted) {
		}

		/** Set each of {@code chosen} for the agent, which was Unrestricted when it was chosen if {@code unrestricted}. */
		default void setRights(String agentId, boolean unrestricted,
				java.util.Map<tau.model.AgentRights.Right, tau.model.AgentRights.Choice> chosen) {
		}

		/** Set who may message a linked agent. */
		default void setLinkAccepts(String agentId, tau.model.LinkedAgent.Accepts who) {
		}

		/** Ask for a new key for a linked agent and keep it under {@code secret}. */
		default void replaceLinkKey(String agentId, String secret) {
		}

		/** Take back an Always allow, so its agent asks there again. */
		default void askAgain(tau.AllowedChange change) {
		}

		/** Let the agent search from private chats without asking, or have it ask again. */
		default void searchFreely(String agentId, boolean free) {
		}

		/** End what the agent is doing now, from its Agent tab. */
		void stopAgent(String agentId);

		/** Show a skill or directory in the library — the Skills screen — by its path. */
		void showSkill(String path);

		void sessionsChanged(List<SessionHistory.Session> sessions, String selectedId);

		void agentsChanged();

		/** Open the record of what was done (Jobs, until the Record view lands). */
		default void openRecord() {
		}
	}

	/**
	 * The agent whose next reading scrolls to its permissions: set by
	 * {@link #revealPermissions} while a reading of it is to come, and
	 * cleared by any reading of it, read or not, or a move to another agent.
	 * Rebinding the same agent (through no agent) keeps it.
	 */
	private String toPermissions;

	/**
	 * Brings the Agent tab to the agent's permissions: now, if it shows a
	 * reading, and again when a reading still to come arrives.
	 */
	public void revealPermissions() {
		toPermissions = (agentId != null && agentShown != agentVersion) ? agentId : null;
		scrollToPermissions();
	}

	/** Whether the next reading of the agent will scroll to its permissions; for tests. */
	boolean revealingPermissions() {
		return toPermissions != null;
	}

	private void scrollToPermissions() {
		JComponent shown = (JComponent) (slots.get(View.AGENT).getComponentCount() > 0
			? slots.get(View.AGENT).getComponent(0) : null);
		if (shown != null) javax.swing.SwingUtilities.invokeLater(() -> AgentInspector.revealPermissions(shown));
	}

	/** The top row, in order: the chat, the conversation's overview and context, its agent. */
	public enum View {
		CHAT("Chat"), OVERVIEW("Overview"), CONTEXT("Context"), AGENT("Agent"), RECORD("Record");

		final String title;

		View(String title) {
			this.title = title;
		}

		boolean perSession() {
			return this == OVERVIEW || this == CONTEXT;
		}
	}

	/** The Context tab's own row, in order: the pieces of what the model receives. */
	public enum Part {
		MESSAGES("Messages"), CYCLE("Cycle detail"), TOOLS("Tools"), SKILLS("Skills"), LOADED("Loaded"), RAW("Raw");

		final String title;

		Part(String title) {
			this.title = title;
		}
	}

	// What a view shows while it has no reading of its own: made afresh for each slot it fills.
	private static JComponent noConversation() {
		return new EmptyState("messages-square", Tone.MUTED, "No conversation on screen",
			"Choose one from the list, or send a message.").bare();
	}

	private static JComponent noAgent() {
		return new EmptyState("user-round", Tone.MUTED, "No agent on screen", null).bare();
	}

	private static JComponent notMade() {
		return new EmptyState("user-round", Tone.MUTED, "Not started yet",
			"This agent starts with your first message. What it may do is shown here after that.").bare();
	}

	private static JComponent reading() {
		return Panels.centred(new Loading("Reading…"));
	}

	private final Host host;
	private final ChatPanel chat;
	private ChatSession session;
	private Venue client;
	private Supplier<ACell> agentRecord;
	/** Whose agent is bound. */
	private String account;
	/** The turn a session of the bound agent is in now, or null. */
	private java.util.function.Function<String, LiveTurn> turnNow;
	private SessionFeed feed;
	/** Whether anyone can see the view, which is when it reads; a test without a window says so itself. */
	java.util.function.BooleanSupplier showing = this::isShowing;
	private AutoCloseable subscription;
	/** The watch on the agent's configuration, which the Agent tab is read again for. */
	private tau.ui.binding.Watcher.Watch<?> configWatch;
	/** Follows the agent's record, which holds its sessions, while these views show. */
	private tau.ui.binding.Watcher.Watch<?> recordWatch;
	private List<SessionHistory.Session> sessions = List.of();
	private boolean restore;
	private final JTabbedPane tabs = new JTabbedPane();
	/** Inside the Context tab: one tab per piece. */
	private final JTabbedPane parts = new JTabbedPane();
	/** The inspector docked beside the chat on wide windows: the same views, in a column of their own. */
	private final JTabbedPane side = new JTabbedPane();
	private final JPanel sideWrap = new JPanel(new BorderLayout());
	private boolean docked;
	/** Each top-row view's tab content: a slot whose document is replaced on every read (Context's holds {@link #parts}). */
	private final Map<View, JPanel> slots = new EnumMap<>(View.class);
	/** Each piece's tab content, likewise. */
	private final Map<Part, JPanel> partSlots = new EnumMap<>(Part.class);
	private boolean tabsVisible;
	/** What is in front on Sessions, restored on return: the chat, or an inspector view among the tabs. */
	private View chosen = View.CHAT;
	/** The inspector's page: beside the chat while docked, the last one in front otherwise; kept across docking. */
	private View inspected = View.OVERVIEW;
	/** True while {@link #rebuild} takes tabs away and puts them back, so what was chosen is kept. */
	private boolean rebuilding;

	private String sessionId;
	private String agentId;
	// A view is current when the read it shows is for the latest version of
	// what it describes; each change bumps the version, and an answer clears
	// the version it was asked for.
	private int sessionVersion, sessionAsked = -1, sessionShown = -1;
	private int agentVersion, agentAsked = -1, agentShown = -1;

	public SessionViews(ChatPanel chat, Host host) {
		super(new BorderLayout());
		this.host = host;
		this.chat = chat;
		chat.setConversationCommittedListener(this::committed);
		setOpaque(false);
		tabs.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
		tabs.putClientProperty(FlatClientProperties.TABBED_PANE_HIDE_TAB_AREA_WITH_ONE_TAB, true);
		tabs.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_TYPE, FlatClientProperties.TABBED_PANE_TAB_TYPE_UNDERLINED);
		tabs.addTab(View.CHAT.title, new tau.ui.components.Sheet(chat));
		for (View v : View.values()) {
			if (v == View.CHAT) continue;
			slots.put(v, slot());
		}
		// The pieces: a second, card-style row so it reads as the Context tab's own.
		parts.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
		parts.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_TYPE, FlatClientProperties.TABBED_PANE_TAB_TYPE_CARD);
		for (Part p : Part.values()) {
			JPanel slot = slot();
			partSlots.put(p, slot);
			parts.addTab(p.title, slot);
		}
		slots.get(View.CONTEXT).add(parts, BorderLayout.CENTER);
		slots.get(View.RECORD).add(recordNote(), BorderLayout.CENTER);
		noteSession(SessionViews::noConversation);
		noteAgent(SessionViews::noAgent);
		tabs.addChangeListener(e -> onSelected());
		side.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
		side.putClientProperty(FlatClientProperties.TABBED_PANE_TAB_TYPE, FlatClientProperties.TABBED_PANE_TAB_TYPE_UNDERLINED);
		side.addChangeListener(e -> onSelected());
		sideWrap.add(side, BorderLayout.CENTER);
		sideWrap.setBorder(tau.ui.components.Borders.hairline(false, true, false, false));
		sideWrap.setPreferredSize(new java.awt.Dimension(tau.ui.shell.ShellLayout.SIDE, 0));
		add(tabs, BorderLayout.CENTER);
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) refresh();
		});
	}

	/**
	 * The chat's Record tab: what this chat's agents did, as recorded. Jobs are
	 * not yet tied to the chat that started them, so it says where the record
	 * is today and opens it; this chat's own slice comes with the Record view.
	 */
	private JPanel recordNote() {
		JPanel p = new JPanel(new BorderLayout());
		p.setOpaque(false);
		// Wraps to any width, the docked inspector's 320 pt included.
		JPanel column = new JPanel(new net.miginfocom.swing.MigLayout("insets 24 16 16 16, fillx, wrap 1", "[grow,fill]", ""));
		column.setOpaque(false);
		column.add(tau.ui.components.Labels.icon(tau.ui.components.Lucide.icon("scroll-text", 28,
			tau.ui.components.Theme::muted)), "align center");
		tau.ui.components.SelectableText title = new tau.ui.components.SelectableText(
			"This chat's record is coming").bold();
		column.add(title, "growx, wmin 0, w 10::");
		column.add(tau.ui.components.SelectableText.description(
			"Every job your agents run is recorded in Jobs, in order, with who ran it and when.").small(),
			"growx, wmin 0, w 10::");
		column.add(tau.ui.components.Buttons.action("Open Jobs", () -> host.openRecord()), "gaptop 8");
		p.add(column, BorderLayout.NORTH);
		return p;
	}

	/** Bind the live transcript and its subscription to this view's current agent. Event thread. */
	public void bind(EmbeddedVenue venue, String owner, ChatSession session,
			List<SessionHistory.Session> sessions) {
		// The same agent of the same owner, bound again, as after a change of model: words being written on its page stay.
		Component writing = owner.equals(account) && session.config().agentId().equals(agentId) && AgentInspector.editing(page())
			? page() : null;
		close();
		this.session = session;
		this.client = venue.clientAs(owner);
		this.sessions = sessions;
		setSession(session.sessionId());
		host.sessionsChanged(sessions, sessionId);
		String aid = session.config().agentId();
		setAgent(aid);
		if (writing != null) {
			fill(slots.get(View.AGENT), (JComponent) writing);
			unread = true;
		}
		agentRecord = () -> venue.agentRecord(owner, aid);
		account = owner;
		feed = new SessionFeed(owner, agentRecord, showing, this::updated);
		SessionFeed bound = feed;
		ActivityLabels labels = new ActivityLabels();
		turnNow = sid -> venue.turnInFlight(owner, aid, sid);
		subscription = venue.subscribeAgent(owner, aid, event -> {
			String label = labels.label(venue, owner, event);
			SwingUtilities.invokeLater(() -> {
				if (feed != bound) return;
				followAcceptedSession();
				bound.refresh();
				if (changesActivity(event)) agentChanged();
				if (sessionId == null || event.concerns(Blob.parse(sessionId))) {
					chat.showActivity(event, label);
					if (AgentEvents.CYCLE_END.equals(event.type())) chat.endWatch();
					watchTurn(false);
				}
			});
		});
		// What the agent is set up to do can be changed by anyone with the right: a god, a tool, another window.
		// No event says so, so the Agent tab follows the record's configuration while it shows. The tab has just
		// been asked for as the configuration stands now, so only one that differs from this asks again: the
		// first it is told of may be this one, or a change made while the tab was off screen.
		ACell[] asked = { RT.getIn(venue.agentRecord(owner, aid), "config") };
		covia.venue.Agents agents = venue.agentsOf(owner);
		configWatch = tau.ui.binding.Watcher.watch(slots.get(View.AGENT), agents,
			() -> RT.getIn(venue.agentRecord(owner, aid), "config"), config -> {
				if (!config.equals(asked[0])) agentChanged();
				asked[0] = config;
			});
		// The agent's sessions are in its record. Its own events say when a turn moves, but not when a session
		// is renamed, deleted or started from elsewhere, so the chat list and the transcript follow the record
		// itself. The feed delivers nothing for a record equal to the one it last showed.
		recordWatch = tau.ui.binding.Watcher.watch(this, agents, () -> venue.agentRecord(owner, aid), record -> {
			if (feed == bound) bound.refresh();
		});
		feed.select(sessionId);
	}

	/** An event that starts or ends a tool call, or the run, changes what the Agent tab says the agent is doing. */
	private static boolean changesActivity(AgentEvents.Event event) {
		AString type = event.type();
		return AgentEvents.TOOL_START.equals(type) || AgentEvents.TOOL_RESULT.equals(type)
			|| AgentEvents.RUN_START.equals(type) || AgentEvents.RUN_END.equals(type)
			|| AgentEvents.STATUS.equals(type);
	}

	/**
	 * Shows the turn the open conversation is in, if it is in one and the chat
	 * isn't already showing it. {@code inCycle} says the record has one, which
	 * counts even when none of its events has been seen.
	 */
	private void watchTurn(boolean inCycle) {
		if (sessionId == null || turnNow == null || restore || chat.turnStatus() != null) return;
		LiveTurn turn = turnNow.apply(sessionId);
		if (turn != null) chat.watch(turn);
		else if (inCycle) chat.watch(new LiveTurn());
	}

	private void updated(SessionFeed.Update update) {
		if (followAcceptedSession()) return;
		sessions = update.sessions();
		if (update.selected() != null) {
			// The conversation is drawn afresh, so the turn is shown again below it
			if (restore || !update.active()) chat.endWatch();
			if (restore) chat.restoreSelected(update.selected().items());
			else chat.refreshTo(update.selected().items(), update.active());
			restore = false;
			watchTurn(SessionHistory.isInCycle(update.record(), sessionId));
			chat.showFailedTurn(update.failed(), update.selected().items().stream()
				.filter(it -> it instanceof SessionHistory.Message m && m.waiting()).count());
			if (!update.active()) sessionChanged();
		}
		host.sessionsChanged(sessions, sessionId);
		host.agentsChanged();
	}

	/** The venue can assign the first session before the send's completion arrives. */
	private boolean followAcceptedSession() {
		if (session == null || Objects.equals(sessionId, session.sessionId())) return false;
		setSession(session.sessionId());
		feed.select(sessionId);
		return true;
	}

	private void committed(String id) {
		if (session == null || !Objects.equals(id, session.sessionId())) return;
		setSession(id);
		// A prior read may have seen the final state while the composer was busy.
		feed.select(id);
	}

	public void refresh() {
		if (feed != null) feed.refresh();
	}

	/** Select immediately, invalidating the previous transcript's pending work. */
	public void openSession(String id) {
		if (session == null || id == null || Objects.equals(id, sessionId)) return;
		session.resume(id);
		chat.startNewConversation();
		restore = true;
		setSession(id);
		host.sessionsChanged(sessions, id);
		feed.select(id);
	}

	public void newConversation() {
		if (session == null) return;
		session.reset();
		chat.startNewConversation();
		restore = false;
		setSession(null);
		host.sessionsChanged(sessions, null);
		feed.select(null);
	}

	/** Session actions use the same principal and agent as the view that requested them. */
	public void renameSession(String id, String title) {
		if (session == null) return;
		var input = Maps.of("agentId", session.config().agentId(), "sessionId", id);
		if (title != null && !title.isBlank()) input = input.assoc(Strings.create("title"), Strings.create(title.trim()));
		run("v/ops/agent/rename-session", input, this::refresh);
	}

	public void deleteSession(String id) {
		if (session == null) return;
		run("v/ops/agent/delete-session", Maps.of("agentId", session.config().agentId(), "sessionId", id), () -> {
			if (Objects.equals(id, sessionId)) newConversation();
			refresh();
		});
	}

	/**
	 * Shows the assistant's saved summary of a conversation, through Covia's
	 * {@code agent:summarise}: written the first time, written again only once
	 * the conversation has new turns, and never added to the conversation.
	 */
	public void summariseSession(String id) {
		summarise(id, summary -> Dialogs.info(this, "Summary", scrolled(new SelectableText(summary).wrapAt(520))));
	}

	/**
	 * Compacts a conversation under a summary; every message stays beneath it.
	 * The open conversation asks the assistant, which writes the summary with
	 * its own compact control. Another is summarised first; the owner reads
	 * the summary, and may edit it, before the venue compacts that idle
	 * conversation under it ({@code agent:compact-session}).
	 */
	public void compactSession(String id) {
		if (session == null) return;
		if (Objects.equals(id, sessionId)) {
			chat.confirmCompact();
			return;
		}
		String agentId = session.config().agentId();
		summarise(id, summary -> {
			JTextArea text = new JTextArea(summary, 12, 48);
			text.setLineWrap(true);
			text.setWrapStyleWord(true);
			JPanel form = Panels.column();
			form.add(Labels.small("<html>" + APP_NAME + " will carry this conversation on from this summary, which you can edit."
				+ "<br>Every message is kept beneath it.</html>"));
			form.add(new JScrollPane(text));
			if (!Dialogs.form(this, "Compact this conversation?", form)) return;
			String chosen = text.getText().strip();
			if (chosen.isEmpty()) return;
			run("v/ops/agent/compact-session", Maps.of("agentId", agentId, "sessionId", id, "summary", chosen), this::refresh);
		});
	}

	/** Has the assistant summarise a conversation, then hands the summary to {@code show} on the event thread. */
	private void summarise(String id, java.util.function.Consumer<String> show) {
		SessionFeed bound = feed;
		Venue caller = client;
		if (bound == null || caller == null || session == null) return;
		ACell input = Maps.of("agentId", session.config().agentId(), "sessionId", id);
		Toast.show(this, APP_NAME + " is summarising the conversation…", "sparkles", Tone.MUTED);
		caller.run("v/ops/agent/summarise", input).orTimeout(5, TimeUnit.MINUTES).whenComplete((out, e) -> {
			String summary = (e == null) ? String.valueOf(RT.getIn(out, "response")) : null;
			SwingUtilities.invokeLater(() -> {
				if (feed != bound) return;
				if (summary == null || summary.isBlank() || "null".equals(summary)) {
					String why = (e == null) ? "The model gave no summary. Try again, or choose another model for this agent."
						: why("v/ops/agent/summarise", e);
					Dialogs.warn(this, "Summary", Dialogs.message(APP_NAME + " couldn't summarise that conversation", why));
					return;
				}
				show.accept(summary);
			});
		});
	}

	private static JScrollPane scrolled(JComponent c) {
		JScrollPane pane = new JScrollPane(c);
		pane.setPreferredSize(new java.awt.Dimension(560, 320));
		return pane;
	}

	/** What stopped {@code operation}, for the owner; the log names the operation beside the cause. */
	private static String why(String operation, Throwable e) {
		// Ours to wait on, in this process: not the network's failure, and the job goes on.
		if (e instanceof java.util.concurrent.TimeoutException) {
			log.warn("{} hasn't answered in time", operation);
			return "It is taking longer than expected and may still finish. Look again in a moment.";
		}
		log.warn("{} failed", operation);
		return tau.ui.Problems.describe(e).line();
	}

	private void run(String operation, ACell input, Runnable completed) {
		SessionFeed bound = feed;
		Venue caller = client;
		if (bound == null || caller == null) return;
		CompletableFuture.runAsync(() -> {
			try {
				var job = caller.invoke(operation, input).get(30, TimeUnit.SECONDS);
				job.future().get(30, TimeUnit.SECONDS);
				SwingUtilities.invokeLater(() -> {
					if (feed == bound) completed.run();
				});
			} catch (Exception e) {
				String why = why(operation, e);
				SwingUtilities.invokeLater(() -> {
					if (feed == bound) chat.appendSystem(APP_NAME + " couldn't change that conversation. " + why);
				});
			}
		}, work -> Thread.ofVirtual().start(work));
	}

	public void copyTranscript(String id) {
		SessionFeed bound = feed;
		Supplier<ACell> read = agentRecord;
		String owner = account;
		if (bound == null) return;
		CompletableFuture.supplyAsync(() -> SessionHistory.snapshotOf(read.get(), id, owner), work -> Thread.ofVirtual().start(work)).thenAccept(snapshot -> {
			SwingUtilities.invokeLater(() -> {
				if (feed != bound) return;
				if (snapshot != null && id.equals(snapshot.sessionId())) Clipboard.copy(SessionHistory.plainText(snapshot.items()));
				else chat.appendSystem("Sorry, " + APP_NAME + " couldn't read that conversation.");
			});
		});
	}

	/** Release this view's reads and live subscription on logout, rebind or exit. */
	@Override
	public void close() {
		if (feed != null) feed.close();
		feed = null;
		session = null;
		client = null;
		agentRecord = null;
		account = null;
		turnNow = null;
		restore = false;
		if (configWatch != null) configWatch.close();
		configWatch = null;
		if (recordWatch != null) recordWatch.close();
		recordWatch = null;
		if (subscription != null) {
			try {
				subscription.close();
			} catch (Exception ignored) {
				// Unsubscribing during teardown is best-effort.
			}
			subscription = null;
		}
		setSession(null);
		setAgent(null);
	}

	private static JPanel slot() {
		return new tau.ui.components.Sheet();
	}

	/** Sessions shows the tab row; Home hides it and shows the chat alone. */
	public void setTabsVisible(boolean visible) {
		if (visible == tabsVisible) return;
		tabsVisible = visible;
		rebuild();
	}

	/**
	 * Docked: Overview, Context and Agent sit in an inspector column beside
	 * the chat (wide windows); otherwise they are tabs above it. Nothing is
	 * lost either way: the same views, in one place or the other. The chat is
	 * in front after either, and the inspector keeps its page, which is the
	 * tab that was in front when docking.
	 */
	public void setInspectorDocked(boolean docked) {
		if (docked == this.docked) return;
		if (chosen != View.CHAT) inspected = chosen;
		chosen = View.CHAT;
		this.docked = docked;
		rebuild();
	}

	public boolean inspectorDocked() {
		return docked && tabsVisible;
	}

	/** The view in the main area, beside the docked inspector or among the tabs. */
	View front() {
		return viewOf(tabs.getSelectedComponent());
	}

	/** The page the docked inspector shows, or null when it is not docked. */
	View beside() {
		return (docked && tabsVisible) ? viewOf(side.getSelectedComponent()) : null;
	}

	private void rebuild() {
		// Taking tabs away and putting them back selects others along the way: what was chosen stands.
		View front = chosen;
		View page = inspected;
		rebuilding = true;
		try {
			while (tabs.getTabCount() > 1) tabs.removeTabAt(1);
			side.removeAll();
			remove(sideWrap);
			if (tabsVisible) {
				for (View v : View.values()) {
					if (v == View.CHAT) continue;
					if (docked) side.addTab(v.title, slots.get(v));
					else tabs.addTab(v.title, slots.get(v));
				}
				if (docked) add(sideWrap, BorderLayout.EAST);
			}
			chosen = front;
			inspected = page;
			if (tabsVisible) {
				if (docked) side.setSelectedComponent(slots.get(page));
				select(front);
			}
		} finally {
			rebuilding = false;
		}
		revalidate();
		repaint();
	}

	/** Bring a view to the front; on Home only the chat can be. */
	public void select(View v) {
		if (docked && tabsVisible && v != View.CHAT) {
			tabs.setSelectedIndex(0);
			side.setSelectedComponent(slots.get(v));
			return;
		}
		int i = (v == View.CHAT) ? 0 : tabs.indexOfComponent(slots.get(v));
		if (i >= 0) tabs.setSelectedIndex(i);
	}

	/** Bring a piece of the context to the front, with the Context tab; on Home only the chat can be. */
	public void select(Part p) {
		select(View.CONTEXT);
		parts.setSelectedComponent(partSlots.get(p));
	}

	/** The view on screen that reads: the docked inspector's page, else what is in front. */
	private View current() {
		View page = beside();
		return (page != null) ? page : front();
	}

	private View viewOf(Component c) {
		for (Map.Entry<View, JPanel> e : slots.entrySet()) {
			if (e.getValue() == c) return e.getKey();
		}
		return View.CHAT;
	}

	private void onSelected() {
		// Leaving the agent's page by a tab: the owner may stay with words they have not saved.
		if (tabsVisible && !rebuilding && current() != View.AGENT && AgentInspector.editing(page()) && !leaveEdits()) {
			rebuilding = true;
			try {
				if (docked) side.setSelectedComponent(slots.get(View.AGENT));
				else tabs.setSelectedComponent(slots.get(View.AGENT));
			} finally {
				rebuilding = false;
			}
			return;
		}
		if (tabsVisible && !rebuilding) {
			chosen = front();
			View page = docked ? beside() : chosen;
			if (page != View.CHAT) inspected = page;
		}
		View v = current();
		if (v != View.AGENT && !rebuilding) outcome = null;
		if (v == View.AGENT) readAgent();
		else if (v.perSession()) readSession();
	}

	// ------------------------------------------------------------------
	// What is on screen
	// ------------------------------------------------------------------

	/** The conversation on screen (null: none). Its views are read afresh when next shown. */
	public void setSession(String sessionId) {
		if (Objects.equals(sessionId, this.sessionId)) return;
		this.sessionId = sessionId;
		sessionVersion++;
		noteSession((sessionId == null) ? SessionViews::noConversation : SessionViews::reading);
		if (current().perSession()) readSession();
	}

	/** The conversation on screen moved on (a reply landed, a rename): read its views again if one is showing. */
	public void sessionChanged() {
		sessionVersion++;
		if (current().perSession()) readSession();
	}

	/** The agent on screen (null: none). Its view is read afresh when next shown. */
	public void setAgent(String agentId) {
		if (Objects.equals(agentId, this.agentId)) return;
		this.agentId = agentId;
		if (agentId != null && !agentId.equals(toPermissions)) toPermissions = null; // asked of another agent
		agentVersion++;
		outcome = null;
		unread = false;
		noteAgent((agentId == null) ? SessionViews::noAgent : SessionViews::reading);
		if (current() == View.AGENT) readAgent();
	}

	/** The agents changed (a rename, a new one): read the agent's view again if it is showing. */
	public void agentChanged() {
		agentVersion++;
		if (current() == View.AGENT) readAgent();
	}

	/** What came of the owner's last change on the agent's page. */
	private record Outcome(AgentSetting setting, boolean saved, String text) {
	}

	/** Said beside its setting on every reading, until the next change, another agent or another tab. */
	private Outcome outcome;

	/** The owner changed {@code setting} of an agent, or couldn't: its page says {@code text} beside it, now and when read again. */
	public void settingChanged(String agentId, AgentSetting setting, boolean saved, String text) {
		if (!Objects.equals(agentId, this.agentId)) return;
		if (setting == AgentSetting.INSTRUCTIONS && AgentInspector.editing(page())) {
			AgentInspector.said((JComponent) page(), setting, saved, text); // which closes the editor, once saved
			if (!saved) return;
		}
		if (current() != View.AGENT) return;
		outcome = new Outcome(setting, saved, text);
		sayOutcome();
	}

	/** Asks whether to leave unsaved changes to an agent's instructions; for tests to answer. */
	java.util.function.Predicate<String> discard = name -> Dialogs.confirm(this, "Unsaved changes",
		"Your changes to how " + name + " works are not saved. Leave without saving them?", "Leave");
	/** Whether the agent was read while its page was being edited, so the page shows less than was read. */
	private boolean unread;

	/** What the Agent tab shows, or null. */
	private Component page() {
		JPanel slot = slots.get(View.AGENT);
		return (slot.getComponentCount() > 0) ? slot.getComponent(0) : null;
	}

	/** The cards of the agent's page, for tests. */
	AgentCards agentCards() {
		return AgentInspector.cards((JComponent) page());
	}

	/** The owner stopped editing without saving: what was read meanwhile is read again, to be shown. */
	private void edited() {
		if (!unread) return;
		unread = false;
		agentChanged();
	}

	/**
	 * Whether the agent's page may go: true when nothing on it is unsaved, or
	 * the owner says to leave what is, which closes the editor.
	 */
	public boolean leaveEdits() {
		return !(page() instanceof JComponent page) || !AgentInspector.editing(page) || AgentInspector.cards(page).stopEditing();
	}

	private void sayOutcome() {
		if (outcome != null && page() instanceof JComponent page) {
			AgentInspector.said(page, outcome.setting(), outcome.saved(), outcome.text());
		}
	}

	private void readSession() {
		if (sessionId == null || sessionShown == sessionVersion || sessionAsked == sessionVersion) return;
		sessionAsked = sessionVersion;
		host.loadSession(sessionId, sessionAsked);
	}

	private void readAgent() {
		if (agentId == null || agentShown == agentVersion || agentAsked == agentVersion) return;
		agentAsked = agentVersion;
		host.loadAgent(agentId, agentAsked);
	}

	// ------------------------------------------------------------------
	// Answers
	// ------------------------------------------------------------------

	/**
	 * The conversation's context as read; {@code report} null when it could
	 * not be read. Ignored unless {@code sessionId} is still the one on screen.
	 */
	public void showSession(String sessionId, int version, AgentContext.Report report, List<SessionHistory.RawTurn> turns,
			List<SkillIndex.Skill> skills) {
		if (!Objects.equals(sessionId, this.sessionId) || version != sessionVersion) return;
		sessionShown = version;
		if (report == null) {
			noteSession(() -> unreadable("Couldn't read this conversation's context"));
		} else {
			// The inspector's tabs in order: the overview, then one per piece, back in the Context tab.
			List<ContextInspector.Tab> views = ContextInspector.tabs(report, turns, skills, host::showSkill);
			fill(slots.get(View.OVERVIEW), views.get(0).view());
			fill(slots.get(View.CONTEXT), parts);
			Part[] pieces = Part.values();
			for (int i = 0; i < pieces.length; i++) {
				ContextInspector.Tab t = views.get(i + 1);
				fillPart(pieces[i], t.title(), t.view());
			}
		}
		// Moved on while being read: read again.
		if (current().perSession()) readSession();
	}

	/**
	 * The agent as read; {@code info} null when it could not be read;
	 * {@code call} the tool call it is in now, null when none;
	 * {@code editable}: its instructions can be changed from the view. Ignored
	 * unless {@code agentId} is still on screen.
	 */
	public void showAgent(String agentId, int version, AgentInfo.Summary info, tau.chat.AgentActivity.Call call,
			boolean editable) {
		showAgent(agentId, version, info, call, editable, null);
	}

	/** As above; {@code beside}: what it could do with what is connected, for one that is Unrestricted (null when there is nothing to say). */
	public void showAgent(String agentId, int version, AgentInfo.Summary info, tau.chat.AgentActivity.Call call,
			boolean editable, String beside) {
		if (!Objects.equals(agentId, this.agentId) || version != agentVersion) return;
		agentShown = version;
		if (info == null) {
			if (AgentInspector.editing(page())) unread = true;
			else noteAgent(() -> unreadable("Couldn't read this agent"));
		}
		else {
			JPanel slot = slots.get(View.AGENT);
			java.awt.Component before = page();
			JComponent now = AgentInspector.isLinked(info)
				? AgentInspector.linkedView(info, call, () -> host.stopAgent(agentId), new AgentInspector.LinkActions(
					who -> host.setLinkAccepts(agentId, who), secret -> host.replaceLinkKey(agentId, secret)))
				: AgentInspector.view(info, call,
				editable ? (from, text) -> host.saveInstructions(agentId, from, text) : null,
				() -> host.stopAgent(agentId),
				(info.standard() || editable) ? new AgentInspector.Choice(unrestricted -> host.setUnrestricted(agentId, unrestricted),
					beside, editable ? (wide, chosen) -> host.setRights(agentId, wide, chosen) : null) : null,
				host::askAgain, limit -> host.saveTurnLimit(agentId, limit), () -> host.changeModel(agentId),
				part -> host.restorePart(agentId, part), free -> host.searchFreely(agentId, free),
				editable ? (from, change) -> host.changeSetup(agentId, from, change) : null);
			AgentInspector.cards(now).whileEditing(discard, this::edited);
			if (AgentInspector.editing(before)) {
				// Left as it is while the owner writes on it; the rest of this reading shows once they are done.
				AgentInspector.refreshHeader((JComponent) before, now);
				unread = true;
			} else {
				fill(slot, now);
				sayOutcome();
				AgentInspector.keepPlace(before, now);
			}
		}
		// Answered either way: a reading that couldn't be made leaves no scroll for a later opening.
		boolean reveal = agentId.equals(toPermissions) && info != null;
		toPermissions = null;
		if (reveal) scrollToPermissions();
		if (current() == View.AGENT) readAgent();
	}

	/** The agent has no record until its first message, still to come. Ignored unless {@code agentId} is still on screen. */
	public void showNotMade(String agentId, int version) {
		if (!Objects.equals(agentId, this.agentId) || version != agentVersion) return;
		agentShown = version;
		noteAgent(SessionViews::notMade);
		toPermissions = null;
	}

	/**
	 * The per-conversation views show {@code state} in place of a reading: the
	 * Overview one, and the Context tab one in place of its row of pieces, whose
	 * previous documents are let go.
	 */
	private void noteSession(Supplier<JComponent> state) {
		fill(slots.get(View.OVERVIEW), state.get());
		fill(slots.get(View.CONTEXT), state.get());
		for (JPanel slot : partSlots.values()) slot.removeAll();
	}

	private void noteAgent(Supplier<JComponent> state) {
		fill(slots.get(View.AGENT), state.get());
	}

	private static JComponent unreadable(String title) {
		return new EmptyState("circle-alert", Tone.ERROR, title, null).bare();
	}

	/** Replace a piece's document and its tab's title (a count where one is telling). */
	private void fillPart(Part p, String title, JComponent content) {
		JPanel slot = partSlots.get(p);
		fill(slot, content);
		int i = parts.indexOfComponent(slot);
		if (i >= 0) parts.setTitleAt(i, title);
	}

	/** Replace a slot's document. */
	private static void fill(JPanel slot, JComponent content) {
		slot.removeAll();
		slot.add(content, BorderLayout.CENTER);
		slot.revalidate();
		slot.repaint();
	}
}
