package tau.ui.chat;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.text.DefaultEditorKit;
import javax.swing.text.JTextComponent;

import tau.SessionHistory;
import tau.chat.ChatSession;
import tau.chat.ClaimCheck;
import tau.chat.LiveTurn;
import tau.ui.components.Buttons;
import tau.ui.components.Clipboard;
import tau.ui.components.Dialogs;
import tau.ui.components.Documents;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import tau.ui.components.TextArea;
import tau.ui.components.Theme;
import tau.voice.Speaker;
import tau.voice.Voice;
import convex.core.data.ACell;
import convex.core.data.Strings;
import covia.exception.CoviaException;
import covia.venue.AgentEvents;

/**
 * The chat: a scrolling {@link MessageColumn} of message components above a
 * rounded input box, a microphone for {@linkplain VoiceInput voice typing}, an
 * accent Send button and a small menu for the conversation as a whole. Each transcript item is rendered by its own
 * component — a {@link Bubble} for a user/assistant message, an
 * {@link ExpandableActivity} chip for a turn's tool use, a {@link CompactedFold}
 * where a compacted stretch was — kept as separate components (in this
 * {@code ui.chat} package) so new item kinds (images, cards, richer tool output)
 * can be added as their own row types. Text within a bubble is selectable; a
 * right-click offers <em>Copy message</em> and <em>Copy conversation</em>.
 * Enter sends; Ctrl+Enter or Shift+Enter inserts a newline.
 *
 * <p>The conversation menu beside Send starts a new conversation, asks the
 * assistant to compact this one, copies it, shows its context, or shows it
 * among the others in Sessions. What the app does with those is the
 * {@link Host}'s; copying is the panel's own.
 */
@SuppressWarnings("serial")
public final class ChatPanel extends JPanel {

	/** The conversation menu's actions that the app performs. */
	public interface Host {
		/** Leave the conversation on screen for a clean one; the next message mints its session. */
		void newConversation();

		/** Show what the model receives for the conversation on screen: its Context tabs on Sessions. */
		void inspectConversation(String sessionId);

		/** Show the conversation on screen among the others, on the Sessions tab. */
		void showInSessions(String sessionId);

		/**
		 * Stop the turn {@code session}'s conversation is in, and the message
		 * it waits on; the agent stays ready. {@code waiting}: the chat is
		 * waiting for this reply, and says itself that it was stopped.
		 */
		void stopReply(ChatSession session, boolean waiting);

		/**
		 * Stop one running tool call of {@code session}'s turn, which carries
		 * on without its result. Runs {@code notStopped} on the event thread
		 * if it was not stopped.
		 */
		default void stopStep(ChatSession session, LiveTurn.Running step, Runnable notStopped) {
			notStopped.run();
		}

		/**
		 * Stores {@code value} in your encrypted store as {@code name}, or under a
		 * free name beside it when {@code name} holds another value: a secret
		 * already stored is never replaced. Called off the event thread.
		 *
		 * @return the name it is stored as, or null when it couldn't be stored
		 */
		default String storeNewSecret(String name, String value) {
			return null;
		}

		/**
		 * The owner's private agent, made from the template that keeps its work
		 * on this computer, or null when there is none (then the choice to ask it
		 * instead is not offered).
		 */
		default String privateAgentId() {
			return null;
		}

		/** Sends {@code text} to the private agent {@code agentId} instead of this chat. */
		default void askPrivateAgent(String agentId, String text) {
		}

		/** Whether platform {@code p} already has a token stored: its Save then replaces it. */
		default boolean platformConnected(tau.connections.Platform p) {
			return false;
		}

		/**
		 * Saves {@code value} as platform {@code p}'s token, replacing any
		 * stored, then tests it. Called off the event thread.
		 *
		 * @return the test's answer, or a failed one saying what stopped it
		 */
		default tau.connections.PlatformTest.Result connectPasted(tau.connections.Platform p, String value) {
			return null;
		}

		/** The open requests in the Inbox from the agent of this chat, whichever chat they came from; none by default. */
		default List<tau.Inbox.Request> openRequests() {
			return List.of();
		}

		/** Shows {@code request} in the Inbox; nothing by default. */
		default void showRequest(tau.Inbox.Request request) {
		}

		/** Opens Agent info for the agent of this chat; nothing by default. */
		default void openAgentInfo() {
		}

		/**
		 * Whether {@code agentId}'s chat {@code sessionId} has used the owner's private data, so
		 * Tau asks before it searches the web or opens a new site. Called off
		 * the event thread. False by default.
		 */
		default boolean chatUsedPrivateData(String agentId, String sessionId) {
			return false;
		}

		/** Opens Settings → Connections → Web reading; nothing by default. */
		default void openWebReading() {
		}

		/** The names on screen of the place at {@code point}, or null when the window has none there. */
		default String placeNames(tau.ui.nav.NavPoint point) {
			return null;
		}

		/** The owner pressed the card {@code agent} offered: goes to its place, or opens its form. */
		default void take(tau.Offer offer, String agent) {
		}

		/** Where the agents row remembers whether it was left open; nothing by default. */
		default tau.ui.components.Reveal.Memory memory() {
			return tau.ui.components.Reveal.Memory.NONE;
		}
	}

	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ChatPanel.class);
	private static final int MAX_INPUT_ROWS = 6;

	/**
	 * What "Compact conversation" sends. The summary a compaction keeps is what
	 * every later turn will know of this one, so it has to be the assistant's
	 * own: compacting is a request to it, through its compact control, rather
	 * than something the app does behind its back. The venue archives the exact
	 * turns beneath the summary, and the transcript redraws as it now stands:
	 * a {@link CompactedFold} where the archived turns were, then the reply.
	 * That reply is asked to carry on, not to report — the summary already
	 * says what was kept, and a second account of it would say the one event
	 * twice, in the harness's vocabulary.
	 */
	static final String COMPACT_REQUEST = "Please compact this conversation now: use your compact tool"
		+ " with a summary of what still matters: decisions, facts, preferences, and open threads."
		+ " Then carry on from where we were: pick up anything in progress, or ask what's next."
		+ " No need to describe the compaction itself.";

	private final MessageColumn column = new MessageColumn();
	/** Compacted stretches whose earlier turns the owner asked to see, kept across redraws. */
	private final java.util.Set<SessionHistory.Summary> shownEarlier = new java.util.HashSet<>();
	private final EmptyChatState emptyState = new EmptyChatState(this::startWith);
	private final JScrollPane scroll;
	private static final String STARTING_HINT = "Starting up… you can write your message now";
	/** The agent on the line, by name, for the composer's hint and the welcome. */
	private String agentName = EmptyChatState.DEFAULT_NAME;
	private boolean startingUp;
	/** The draft as it was when the owner sent it before there was a chat to send it to; null for none. */
	private String sendOnceStarted;

	/** The composer; a test reads and writes it as the owner would. */
	final TextArea input = new TextArea(1, 20).placeholder(composerHint(EmptyChatState.DEFAULT_NAME));
	private final JScrollPane inputScroll;
	private final JButton send = Buttons.primary("Send");
	private final JButton modelChip = Buttons.toolbar();
	private Runnable openModels;
	/** "Stays on this computer", beside the model chip while the agent is private. */
	private final tau.ui.components.Chip privateChip = new tau.ui.components.Chip(tau.model.PrivateAgent.CHIP, "lock",
		tau.ui.components.Tone.SUCCESS);
	private final JPanel privateChipHolder = new JPanel(new BorderLayout());
	/** What the chat's Private chip says. */
	public static final String PRIVATE_CHAT = "Private";
	/** Why a chat is marked Private, on its chip. */
	public static final String PRIVATE_CHAT_TIP = "This chat has used your private data, so " + APP_NAME
		+ " asks you before it opens a new site, and before it searches the web unless you let this agent search without asking.";
	/** The chat's header: the agent's name and an info button, both opening Agent info, and the Private chip. */
	private final JPanel chatHead = new JPanel(new net.miginfocom.swing.MigLayout("insets 6 14 2 14, gapx 4, fillx",
		"[][][grow][]", "[]"));
	private final tau.ui.components.PressButton headName = new tau.ui.components.PressButton(EmptyChatState.DEFAULT_NAME);
	private final JButton headInfo = Buttons.icon(Lucide.icon("info", 16, Theme::muted), "Agent info");
	private final tau.ui.components.Chip chatPrivate = new tau.ui.components.Chip(PRIVATE_CHAT, "lock",
		tau.ui.components.Tone.WARNING);
	/** Bumped on every check, so an answer that arrives late for an earlier chat is dropped. */
	private int privateCheck;
	private Runnable onModelChip;
	private final JButton more = Buttons.icon(Lucide.icon("ellipsis", 18, Theme::muted), "Conversation options");
	/** Replies read aloud, one at a time; shared with voice typing, whose microphone must not hear it. */
	private final Speaker speaker = new Speaker();
	private final VoiceInput voice = new VoiceInput(input, sent -> sendDraft(false, sent), speaker);
	private final ReadAloud readAloud = new ReadAloud(speaker, this);
	private Host host;

	private final List<SessionHistory.Item> displayed = new ArrayList<>();
	/** The agents Tau asked for help in this chat, drawn from its own steps; hidden while there are none. */
	private final tau.ui.orbit.OrbitBar orbit = new tau.ui.orbit.OrbitBar();
	/** The quiet row that shows or hides the strip, closed until opened; it reads "Hide agents" when open. */
	private final tau.ui.components.Reveal agents = new tau.ui.components.Reveal("agents", orbit);
	/** The row and the strip under it, hidden entirely while no agent has helped in this chat. */
	private final JPanel agentsHead = new JPanel(new net.miginfocom.swing.MigLayout(
		"insets 6 14 0 18, wrap 1, gapy 0, hidemode 3", "[grow, fill]", ""));
	private java.util.function.Supplier<String> orbitOwner = () -> null;
	private java.util.function.Supplier<String> orbitSelf = () -> null;
	/** Each asked agent's state as the window knows it, for the tool steps' routes. */
	private java.util.function.Function<tau.ui.orbit.Orbit.Node, tau.ui.orbit.OrbitPainter.State> orbitStates = n -> null;
	/** Which agent each tool step asked, for its route in the steps list. */
	private final ExpandableActivity.Asks asks = new ExpandableActivity.Asks() {
		@Override
		public tau.ui.orbit.Orbit.Node asked(SessionHistory.Step step) {
			return tau.ui.orbit.Orbit.askedBy(step, orbitOwner.get(), orbitSelf.get());
		}

		@Override
		public tau.ui.orbit.OrbitPainter.State state(tau.ui.orbit.Orbit.Node agent) {
			return orbitStates.apply(agent);
		}

		@Override
		public String answered(SessionHistory.Step step) {
			return waitAnswers.get(step);
		}

		@Override
		public String asker() {
			return agentName;
		}

		@Override
		public Component card(tau.Offer offer) {
			String place = (offer.place() == null || host == null) ? null : host.placeNames(offer.place());
			return OfferCard.of(offer, agentName, place, () -> {
				if (host != null) host.take(offer, agentName);
			});
		}
	};
	/** What the owner answered each waiting step, read from the whole transcript at each rebuild. */
	private java.util.Map<SessionHistory.Step, String> waitAnswers = java.util.Map.of();
	/** Told the ids of your agents Tau is asking for help now, as a turn's steps start and finish. */
	private java.util.function.Consumer<java.util.Set<String>> askingNow = ids -> {
	};
	private java.util.Set<String> lastAsking = java.util.Set.of();
	/** Told whose request from Tau in this chat was refused, by colour key, as it changes. */
	private java.util.function.Consumer<java.util.Map<String, String>> refusedNow = r -> {
	};
	private java.util.Map<String, String> lastRefused = java.util.Map.of();
	private JTextComponent lastSelectedBubble; // the bubble or step holding the current selection, if any
	private Component thinkingRow; // assistant progress row while a reply is pending
	private ThinkingBubble thinkingBubble;
	/** The character beside the step line while a reply is pending, when there is art for it; else null. */
	private tau.ui.character.CharacterView figure;
	/** Agent calls already sparked this turn: one spark out to each, none back. */
	private int sparked;
	/** Whether something waits on the owner's decision (the Inbox count): the figure clasps its hands. */
	private boolean waitingOnYou;
	private LiveTurn liveTurn; // the turn in flight, built from the agent's live events
	private ExpandableActivity liveChip; // its steps so far, grown in place
	private Component liveRow;
	private Bubble liveReply; // the reply as the model writes it, where the finished one will stand
	private Component liveReplyRow;
	private Consumer<String> conversationCommitted = ignored -> {
	};
	private volatile ChatSession session;
	private long bindingVersion;
	private boolean busy;
	/** Whether the turn on screen is one this chat did not send, or came back to ({@link #watch}). */
	private boolean watching;
	private CompletableFuture<String> acceptedSession;
	private CompletableFuture<Void> deliveryTail = CompletableFuture.completedFuture(null);

	public ChatPanel() {
		super(new BorderLayout());
		setBorder(BorderFactory.createEmptyBorder(6, 10, 10, 10));

		scroll = Scrolls.vertical(column);
		scroll.getViewport().addComponentListener(new ComponentAdapter() {
			private int height;

			@Override
			public void componentResized(ComponentEvent e) {
				// Words that wrap anew make the chat longer or shorter: one read from its end stays at its end.
				// The view has its new height by now, so where it ended is told by the old one.
				var bar = scroll.getVerticalScrollBar();
				int now = scroll.getViewport().getHeight();
				boolean end = bar.getValue() + Math.max(height, now) >= bar.getMaximum() - 2;
				height = now;
				column.setAvailableWidth(scroll.getViewport().getWidth());
				if (end) scrollToBottom();
			}
		});

		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing() && endWhenShown) scrollToBottom();
		});

		input.getAccessibleContext().setAccessibleName("Message");
		input.setLineWrap(true);
		input.setWrapStyleWord(true);
		input.setBorder(BorderFactory.createEmptyBorder(9, 12, 9, 12));
		input.getInputMap(JComponent.WHEN_FOCUSED)
			.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "send");
		input.getInputMap(JComponent.WHEN_FOCUSED)
			.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.SHIFT_DOWN_MASK), DefaultEditorKit.insertBreakAction);
		input.getInputMap(JComponent.WHEN_FOCUSED)
			.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK), DefaultEditorKit.insertBreakAction);
		input.getActionMap().put("send", new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				send();
			}
		});
		// Escape stops a reply being read aloud, else discards voice typing under
		// way; otherwise it is not this field's to take.
		input.getInputMap(JComponent.WHEN_FOCUSED)
			.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "discardVoice");
		input.getActionMap().put("discardVoice", new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				if (readAloud.speaking()) readAloud.stop();
				else voice.discard();
			}

			@Override
			public boolean isEnabled() {
				return readAloud.speaking() || voice.busy();
			}
		});
		// The input keeps focus, so Ctrl/Cmd+C lands here: copy the input's own
		// selection, or fall back to the last bubble the user selected in.
		KeyStroke copyKey = KeyStroke.getKeyStroke(KeyEvent.VK_C,
			GraphicsEnvironment.isHeadless() ? InputEvent.CTRL_DOWN_MASK
				: Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx());
		input.getInputMap(JComponent.WHEN_FOCUSED).put(copyKey, "smartCopy");
		input.getActionMap().put("smartCopy", new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				if (hasSelection(input)) {
					input.copy();
				} else if (hasSelection(lastSelectedBubble)) {
					Clipboard.copy(lastSelectedBubble.getSelectedText());
				}
			}
		});

		inputScroll = new JScrollPane(input,
			JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		inputScroll.putClientProperty("FlatLaf.style", "arc: 16");
		inputScroll.setMaximumSize(new Dimension(Integer.MAX_VALUE, 120));
		Documents.onChange(input, () -> {
			writtenAt = System.nanoTime();
			scheduleInputResize();
		});
		input.addComponentListener(new ComponentAdapter() {
			@Override
			public void componentResized(ComponentEvent e) {
				scheduleInputResize();
			}
		});

		send.setToolTipText("Send message (Enter)");
		send.addActionListener(e -> send());
		Dimension sendSize = send.getPreferredSize();
		int defaultComposerHeight = inputScroll.getPreferredSize().height;
		send.setPreferredSize(new Dimension(sendSize.width, defaultComposerHeight));
		send.setMinimumSize(new Dimension(sendSize.width, defaultComposerHeight));

		// The conversation menu: a quiet icon button the height of the composer,
		// opening the menu upwards. A click leaves the input its focus.
		more.setRequestFocusEnabled(false);
		more.addActionListener(e -> showConversationMenu());
		Dimension moreSize = new Dimension(more.getPreferredSize().width + 6, defaultComposerHeight);
		more.setPreferredSize(moreSize);
		more.setMinimumSize(moreSize);
		// Voice typing: the same quiet icon button, just before Send.
		JButton mic = voice.button();
		Dimension micSize = new Dimension(mic.getPreferredSize().width + 6, defaultComposerHeight);
		mic.setPreferredSize(micSize);
		mic.setMinimumSize(micSize);

		JPanel bottom = new JPanel(new BorderLayout(8, 0));
		bottom.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
		// The start row: the model this chat runs on, in plain words; it opens the model choice.
		JPanel north = new JPanel(new BorderLayout());
		north.setOpaque(false);
		north.add(voice.statusLine(), BorderLayout.NORTH);
		JPanel startRow = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
		startRow.setOpaque(false);
		modelChip.setIcon(tau.ui.components.Lucide.icon("cpu", 14, tau.ui.components.Theme::muted));
		modelChip.setToolTipText("The model this agent uses: click to change it");
		modelChip.setVisible(false);
		modelChip.addActionListener(e -> {
			if (onModelChip != null) onModelChip.run();
		});
		startRow.add(modelChip);
		// A private agent's chat says so beside its model, while it stays private.
		privateChip.setToolTipText("This agent runs on a model on this computer and cannot reach the internet, "
			+ "tool servers, Claude Code, or your other agents");
		privateChip.getAccessibleContext().setAccessibleName(tau.model.PrivateAgent.CHIP);
		privateChipHolder.setOpaque(false);
		privateChipHolder.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
		privateChipHolder.add(privateChip, BorderLayout.CENTER);
		privateChipHolder.setVisible(false);
		startRow.add(privateChipHolder);
		north.add(startRow, BorderLayout.SOUTH);
		bottom.add(north, BorderLayout.NORTH);
		bottom.add(inputScroll, BorderLayout.CENTER);
		// The microphone, Send and the menu sit on the composer's baseline as it grows.
		Box actions = Box.createHorizontalBox();
		actions.add(mic);
		actions.add(Box.createHorizontalStrut(2));
		actions.add(send);
		actions.add(Box.createHorizontalStrut(2));
		actions.add(more);
		JPanel sendWrap = new JPanel(new BorderLayout());
		sendWrap.add(actions, BorderLayout.SOUTH);
		bottom.add(sendWrap, BorderLayout.EAST);

		agentsHead.setOpaque(false);
		agentsHead.add(agents, "growx 0");
		agentsHead.add(agents.body(), "wmin 0");
		agentsHead.setVisible(false);
		agents.onChange(open -> updateOrbit());
		buildChatHead();
		JPanel top = new JPanel();
		top.setLayout(new javax.swing.BoxLayout(top, javax.swing.BoxLayout.Y_AXIS));
		top.setOpaque(false);
		chatHead.setAlignmentX(Component.LEFT_ALIGNMENT);
		agentsHead.setAlignmentX(Component.LEFT_ALIGNMENT);
		top.add(chatHead);
		top.add(agentsHead);
		add(top, BorderLayout.NORTH);
		add(scroll, BorderLayout.CENTER);
		add(bottom, BorderLayout.SOUTH);
		showEmptyState();
		setInputEnabled(false);
	}

	private void scheduleInputResize() {
		SwingUtilities.invokeLater(this::resizeInput);
	}

	/** Grow to the draft's visual line count, capped so the transcript keeps space. */
	private void resizeInput() {
		Insets insets = input.getInsets();
		int width = input.getWidth() - insets.left - insets.right;
		if (width <= 0) width = 420;
		java.awt.FontMetrics fm = input.getFontMetrics(input.getFont());
		int rows = 0;
		for (String line : input.getText().split("\\R", -1)) {
			int pixels = fm.stringWidth(line);
			rows += Math.max(1, (pixels + width - 1) / width);
		}
		rows = Math.max(1, Math.min(MAX_INPUT_ROWS, rows));
		if (input.getRows() == rows) return;
		input.setRows(rows);
		input.revalidate();
		inputScroll.revalidate();
		revalidate();
	}

	// ------------------------------------------------------------------
	// Wiring
	// ------------------------------------------------------------------

	/** Connects a live session and opens the input box (does not clear the transcript). */
	public void setSession(ChatSession session) {
		this.session = session;
		bindingVersion++;
		chatPrivate.setVisible(false);
		refreshPrivate();
		busy = false;
		acceptedSession = null;
		deliveryTail = CompletableFuture.completedFuture(null);
		hideThinking();
		String waiting = sendOnceStarted;
		setStartingUp(false);
		Voice v = new Voice(session.venue());
		voice.bind(v);
		readAloud.bind(v);
		setInputEnabled(true);
		focusInput();
		// Sent while the app was starting; not if they have gone on writing since, which is for them to send.
		if (waiting != null) SwingUtilities.invokeLater(() -> {
			if (waiting.equals(input.getText())) send();
		});
	}

	/**
	 * While the app is still starting, Home stays exactly as it will be — the
	 * welcome card, the composer — and only the composer's hint says so. A
	 * message can be written meanwhile, and one sent before there was any chat
	 * goes when there is ({@link #setSession}).
	 */
	public void setStartingUp(boolean starting) {
		startingUp = starting;
		sendOnceStarted = null;
		if (starting && session == null) setAgentName(null); // the owner's own assistant, whoever was here before a Lock
		updateHint();
		boolean writable = starting || session != null;
		input.setEnabled(writable);
		emptyState.setChoosable(writable);
		syncSending();
	}

	private static String composerHint(String agentName) {
		return "Message " + agentName + "…";
	}

	private void updateHint() {
		input.placeholder(startingUp ? STARTING_HINT : composerHint(agentName));
	}

	/** Each activity label stays readable for at least this long; faster steps are coalesced. */
	private static final int ACTIVITY_HOLD_MS = 800;
	private long activityShownAt;
	private String pendingActivity;
	private javax.swing.Timer activityTimer;

	/**
	 * One event from the venue's agent event tap while a reply is pending;
	 * ignored when idle. The assistant's narration and each tool call become
	 * the steps of a chip that grows above the bubble, and the bubble's line
	 * shows the latest status — the assistant's own words when it narrates,
	 * else "Thinking…" or the running tool's name.
	 *
	 * @param toolLabel the display name of the tool a {@code tool:start} names, or null
	 */
	public void showActivity(AgentEvents.Event event, String toolLabel) {
		if (liveTurn == null || thinkingBubble == null) return;
		if (!liveTurn.apply(event, toolLabel)) return;
		showStatus(liveTurn.status());
		showLiveReply();
		// Text arrives several times a second and changes nothing else.
		if (AgentEvents.INFERENCE_PROGRESS.equals(event.type())) return;
		showLiveSteps();
		showBeat();
	}

	/** The beat of the turn in flight, from its phase; waiting on you outranks the rest. */
	tau.ui.character.Presence.Beat beat() {
		if (liveTurn == null) return tau.ui.character.Presence.Beat.IDLE;
		if (waitingOnYou) return tau.ui.character.Presence.Beat.WAITING;
		return switch (liveTurn.phase()) {
			case PREPARING -> tau.ui.character.Presence.Beat.NEW_REQUEST;
			case THINKING -> tau.ui.character.Presence.Beat.THINKING;
			case WORKING -> tau.ui.character.Presence.Beat.WORKING;
			case DELEGATING -> tau.ui.character.Presence.Beat.DELEGATING;
		};
	}

	/** The figure follows the turn; a new agent call sends one spark out to the step line. */
	private void showBeat() {
		tau.ui.character.Presence.Beat b = beat();
		if (figure == null) return;
		figure.setBeat(b);
		if (liveTurn != null && liveTurn.delegations() > sparked) {
			sparked = liveTurn.delegations();
			tau.ui.character.Sparks.fly(figure, thinkingBubble);
		}
	}

	/** Something waits on your decision, or no longer does. */
	public void setWaitingOnYou(boolean waiting) {
		if (waitingOnYou == waiting) return;
		waitingOnYou = waiting;
		if (liveTurn != null) showBeat();
	}

	/**
	 * What waits in the Inbox changed: the bubble says so while the turn in
	 * flight is held up by a question to the owner.
	 */
	public void showAsked() {
		if (thinkingBubble == null || host == null) return;
		tau.Inbox.Request asked = askedHere(host.openRequests(), session == null ? null : session.sessionId(), turnBegan);
		thinkingBubble.setAsked(asked == null ? null : () -> host.showRequest(asked));
	}

	/**
	 * The newest of {@code open} asked by the turn in flight in chat {@code chat},
	 * or null. A request names its chat; where it or a new chat has no name
	 * yet, one asked since the turn began counts.
	 */
	static tau.Inbox.Request askedHere(List<tau.Inbox.Request> open, String chat, long turnBegan) {
		tau.Inbox.Request newest = null;
		for (tau.Inbox.Request r : open) {
			boolean here = (r.session() != null && chat != null) ? chat.equals(r.session()) : r.created() >= turnBegan;
			if (here && (newest == null || r.created() > newest.created())) newest = r;
		}
		return newest;
	}

	/** When the turn the bubble shows began, in epoch millis. */
	private long turnBegan;

	/** The figure beside the step line, or null: for tests. */
	tau.ui.character.CharacterView figure() {
		return figure;
	}

	/**
	 * The bubble's status line. Fast tool calls would flash by unreadably, so
	 * each label holds for {@link #ACTIVITY_HOLD_MS} and a burst shows only its
	 * latest label once the hold elapses.
	 */
	private void showStatus(String label) {
		if (thinkingBubble == null) return;
		long now = System.currentTimeMillis();
		long elapsed = now - activityShownAt;
		if (elapsed >= ACTIVITY_HOLD_MS) {
			thinkingBubble.setSummary(label);
			activityShownAt = now;
			pendingActivity = null;
			if (activityTimer != null) {
				activityTimer.stop();
				activityTimer = null;
			}
			return;
		}
		pendingActivity = label;
		if (activityTimer == null) {
			activityTimer = new javax.swing.Timer((int) (ACTIVITY_HOLD_MS - elapsed), e -> {
				activityTimer = null;
				String next = pendingActivity;
				pendingActivity = null;
				if (next != null && thinkingBubble != null) {
					thinkingBubble.setSummary(next);
					activityShownAt = System.currentTimeMillis();
				}
			});
			activityTimer.setRepeats(false);
			activityTimer.start();
		}
	}

	/**
	 * The steps chip for the turn in flight: made on the first step, above the
	 * bubble, and grown in place after. It is the same chip the transcript
	 * shows for a finished turn, so it simply stays when the reply lands.
	 */
	private void showLiveSteps() {
		SessionHistory.Activity a = liveTurn.activity();
		if (a == null) return;
		if (liveChip == null) {
			liveChip = new ExpandableActivity(a, column::revalidate, ta -> lastSelectedBubble = ta, asks);
			liveRow = leftRow(liveChip);
			column.add(liveRow, indexOf(thinkingRow));
		} else {
			liveChip.update(a);
		}
		updateOrbit();
		column.revalidate();
		scrollToBottom();
	}

	/**
	 * The reply as it is written, above its turn's steps as the finished reply
	 * will be, or no row while there is no text. The chat follows the text only
	 * while its end is in view, so reading further up is left alone.
	 */
	private void showLiveReply() {
		String text = liveTurn.reply();
		if (text == null) {
			if (liveReplyRow == null) return;
			removeLiveReply();
		} else {
			boolean following = atBottom();
			if (liveReply == null) {
				liveReply = Bubble.markdown(text);
				liveReply.setAvailableWidth(scroll.getViewport().getWidth());
				trackSelection(liveReply);
				liveReplyRow = leftRow(liveReply);
				column.add(liveReplyRow, indexOf(liveRow != null ? liveRow : thinkingRow));
			} else {
				liveReply.setMarkdown(text);
			}
			if (following) scrollToBottom();
		}
		column.revalidate();
		column.repaint();
	}

	/** The reply on screen while it is written, or null, for tests. */
	String liveReplyText() {
		return (liveReply != null) ? ((covia.gui.markdown.MarkdownPane) liveReply.textComponent()).getMarkdown() : null;
	}

	private void removeLiveReply() {
		if (liveReplyRow != null) column.remove(liveReplyRow);
		liveReplyRow = null;
		liveReply = null;
	}

	/** Whether the end of the conversation is in view, give or take a line. */
	private boolean atBottom() {
		var bar = scroll.getVerticalScrollBar();
		return bar.getValue() + bar.getVisibleAmount() >= bar.getMaximum() - 2 * bar.getUnitIncrement(1) - 24;
	}

	/** Selecting text in {@code bubble} makes it the one Copy takes from. */
	private void trackSelection(Bubble bubble) {
		JTextComponent ta = bubble.textComponent();
		ta.addCaretListener(e -> {
			if (e.getDot() != e.getMark()) lastSelectedBubble = ta;
		});
	}

	/**
	 * Where the orbit strip learns whose agents a bare id names (the acting
	 * principal), which agent the chat is with (never drawn as a node), and
	 * what a click on a node does.
	 */
	public void orbitFor(java.util.function.Supplier<String> owner, java.util.function.Supplier<String> self,
			java.util.function.Consumer<tau.ui.orbit.Orbit.Node> open) {
		orbitOwner = (owner != null) ? owner : () -> null;
		orbitSelf = (self != null) ? self : () -> null;
		orbit.onOpen(open);
		updateOrbit();
	}

	/** Each strip node's state as the window knows it (waiting on you, at work); read as the strip is drawn. */
	public void orbitStates(java.util.function.Function<tau.ui.orbit.Orbit.Node, tau.ui.orbit.OrbitPainter.State> states) {
		orbit.setStates(states);
		orbitStates = states;
	}

	/** Where the window learns which of your agents Tau is asking for help now, for the Agents map. */
	public void onAsking(java.util.function.Consumer<java.util.Set<String>> asking) {
		askingNow = (asking != null) ? asking : ids -> {
		};
	}

	/**
	 * Where the window learns whose request from Tau in this chat was refused,
	 * by colour key, with the permission that was missing ("" when the refusal
	 * names none): for the Agents map.
	 */
	public void onRefused(java.util.function.Consumer<java.util.Map<String, String>> refused) {
		refusedNow = (refused != null) ? refused : r -> {
		};
	}

	/** Redraws the orbit strip, as when your agents' display names change. */
	public void redrawOrbit() {
		updateOrbit();
		renamed(column);
	}

	/** Renames the tool steps' routes inside {@code c}. */
	private static void renamed(Component c) {
		if (c instanceof ExpandableActivity a) {
			a.renamed();
			return;
		}
		if (c instanceof java.awt.Container k) for (Component child : k.getComponents()) renamed(child);
	}

	/** Redraws the orbit strip from the transcript and the turn in flight. */
	private void updateOrbit() {
		SessionHistory.Activity live = (liveTurn != null) ? liveTurn.activity() : null;
		java.util.Set<String> asking = new java.util.LinkedHashSet<>();
		java.util.Set<String> askingKeys = new java.util.LinkedHashSet<>();
		String owner = orbitOwner.get();
		for (tau.ui.orbit.Orbit.Node n : tau.ui.orbit.Orbit.asking(live, owner, orbitSelf.get())) {
			askingKeys.add(n.colourKey());
			if (n.agentOf(owner)) asking.add(n.id());
		}
		java.util.Map<String, String> refusals = tau.ui.orbit.Orbit.refusals(displayed, live, orbitOwner.get(), orbitSelf.get());
		orbit.setActivity(askingKeys, refusals);
		if (!asking.equals(lastAsking)) {
			lastAsking = java.util.Set.copyOf(asking);
			askingNow.accept(lastAsking);
		}
		if (!refusals.equals(lastRefused)) {
			lastRefused = java.util.Map.copyOf(refusals);
			refusedNow.accept(lastRefused);
		}
		orbit.show(tau.ui.orbit.Orbit.fromSteps(displayed, live, orbitOwner.get(), orbitSelf.get()),
			"Agents Tau asked for help in this chat");
		int helped = orbit.strip().nodes().size();
		agents.lead(agents.isOpen() ? "" : helpedLead(helped));
		agentsHead.setVisible(helped > 0);
		agentsHead.revalidate();
	}

	/** What the closed row says before "Show agents": how many agents helped in this chat. */
	static String helpedLead(int helped) {
		return (helped == 1 ? "1 agent helped" : helped + " agents helped") + " · ";
	}

	/** The row that shows or hides the agents strip, for tests and captures. */
	public tau.ui.components.Reveal agents() {
		return agents;
	}

	/** Whether the agents row and strip are on screen at all, for tests. */
	boolean agentsOffered() {
		return agentsHead.isVisible();
	}

	/** The orbit strip above the transcript, for tests. */
	tau.ui.orbit.OrbitBar orbit() {
		return orbit;
	}

	/** The row's index in the column, or -1 (append) when it is not there. */
	private int indexOf(Component row) {
		Component[] rows = column.getComponents();
		for (int i = 0; i < rows.length; i++) {
			if (rows[i] == row) return i;
		}
		return -1;
	}

	/** Where the owner's "read replies aloud" preference lives (default off); read as each reply lands. */
	public void readRepliesAloudWhen(java.util.function.BooleanSupplier on) {
		readAloud.repliesOnWhen(on);
	}

	/**
	 * The model chip in the start row: the model in plain words, with where
	 * it runs or is paid for ({@code marker}, or null); null {@code label}
	 * hides it. {@code onClick} asks for another model for the agent.
	 */
	public void setModel(String label, String marker, Runnable onClick) {
		onModelChip = onClick;
		modelChip.setVisible(label != null);
		if (label == null) return;
		String text = (marker != null) ? label + "  ·  " + marker : label;
		modelChip.setText(text);
		modelChip.getAccessibleContext().setAccessibleName("Model: " + text);
	}

	/** What the chip's tooltip says of whom a change is for. */
	public void setModelTip(String tip) {
		modelChip.setToolTipText(tip);
	}

	/** What opens Settings → Models, where the keys are: for a failure that is a key's. */
	public void setOpenModels(Runnable open) {
		openModels = open;
	}

	/** Shows "Stays on this computer" beside the model while the open agent is private ({@link tau.model.PrivateAgent#state}). */
	public void setStaysOnComputer(boolean stays) {
		privateChipHolder.setVisible(stays);
		privateChipHolder.revalidate();
	}

	/** Whether the chat shows "Stays on this computer", for tests and the harness. */
	public boolean staysOnComputer() {
		return privateChipHolder.isVisible();
	}

	/** The model chip's text, for tests and the harness. */
	public String modelText() {
		return modelChip.isVisible() ? modelChip.getText() : null;
	}

	/** Where the owner's choice of how long a pause sends a spoken message lives, in seconds (0: never); read as each pause is heard. */
	public void sendAfterPause(java.util.function.IntSupplier seconds) {
		voice.sendAfterPause(seconds);
	}

	/**
	 * Gets the voice ready to read replies aloud, asking before any download;
	 * completes, on the event thread, with whether it is.
	 */
	public CompletableFuture<Boolean> getReadyToReadAloud() {
		return readAloud.getReady();
	}

	/** Stops a reply being read aloud, if one is. */
	public void stopReadingAloud() {
		readAloud.stop();
	}

	/**
	 * The end of a wait for a reply to a message sent here: the reply, or its
	 * failure, with how long it took. {@code onScreen} is whether the panel
	 * still shows the chat as it was sent from.
	 */
	public record Replied(String agent, String session, boolean failed, long millis, boolean onScreen) {
	}

	private Consumer<Replied> replied = r -> {
	};

	/**
	 * Has {@code listener} told, on the event thread, of each reply to a message
	 * sent here and of each that failed, whichever chat is on screen by then. A
	 * reply the owner stopped, or stopped waiting for, is not told of.
	 */
	public void onReplied(Consumer<Replied> listener) {
		replied = listener;
	}

	/** Called after a successful send has committed and returned its session id. */
	public void setConversationCommittedListener(Consumer<String> listener) {
		conversationCommitted = (listener != null) ? listener : ignored -> {
		};
	}

	/** The app's side of the conversation menu. */
	public void setHost(Host host) {
		this.host = host;
		if (host != null) agents.remembered(host.memory(), "chat.agents");
	}

	/** The owner goes by {@code name} from now on: the chat they are in goes on, and says so. */
	public void ownerRenamed(String name) {
		ChatSession s = session;
		if (s != null) s.ownerRenamed(name);
		appendSystem("Okay, I'll call you " + name + " from now on.");
	}

	/** Removes the current user's session and all locally rendered conversation data. */
	public void clearSession() {
		session = null;
		bindingVersion++;
		busy = false;
		acceptedSession = null;
		deliveryTail = CompletableFuture.completedFuture(null);
		hideThinking();
		voice.bind(null);
		readAloud.bind(null);
		input.setText("");
		lastSelectedBubble = null;
		clearMessages();
		setInputEnabled(false);
	}

	/**
	 * Tau's own notes in the transcript (a failure, a system note, a plan card),
	 * each with how many conversation items stood before it when it was added.
	 * The venue's record never holds them, so a redraw of the same conversation
	 * from that record puts them back in their places instead of losing them; a
	 * different conversation, or a fresh one, starts without them.
	 */
	private final List<Note> notes = new ArrayList<>();

	/** @param problem what went wrong, in the words shown, when the note is a failure; else null */
	private record Note(int after, Component row, String problem) {
	}

	/** When each message whose reply this chat waited for was sent, by the venue's clock: their failures show as the wait ends. */
	private final java.util.Set<Long> waitedFor = new java.util.HashSet<>();
	/** The failed turn last shown from the venue's record, by when it began. */
	private long failureShown;
	/** A failure this recent is news, so a plan refusal shows its card, which acts on the plan as it stands now. */
	private static final long FAILED_JUST_NOW_MS = 60_000;

	/**
	 * Shows why the conversation's latest turn failed when nobody here was
	 * waiting for it: it answered a queued message, or it failed while this chat
	 * wasn't open. A turn that was waited for shows its failure as the wait ends.
	 *
	 * @param failed the latest turn when it failed, or null when it didn't
	 * @param queued how many messages the venue holds that no turn has read yet:
	 *               the transcript may still show ones this turn read as queued
	 */
	public void showFailedTurn(SessionHistory.FailedTurn failed, long queued) {
		if (failed == null || failed.began() == failureShown) return;
		if (waitedFor.stream().anyMatch(failed::answers)) return;
		// Sent, but not known to be taken yet, so this may be the turn being waited for. The next update asks again
		if (busy && (acceptedSession == null || !acceptedSession.isDone())) return;
		failureShown = failed.began();
		Throwable failure = new CoviaException(failed.error()).recording(failed.code().code(), failed.code().info());
		boolean now = System.currentTimeMillis() - failed.ended() < FAILED_JUST_NOW_MS;
		if (now) showFailure(failure);
		else appendProblem(tau.ui.Problems.describe(failure));
		raiseLastNote(queued);
	}

	/** A failure, as the plan's own card when the plan refused it, else as a problem. */
	private void showFailure(Throwable failure) {
		if (!appendPlanRefusal(failure)) appendProblem(tau.ui.Problems.describe(failure));
	}

	/**
	 * Moves the note just added up under the turn it is about: above the last
	 * {@code queued} messages waiting, and above the turn in progress with the
	 * message it answers.
	 */
	private void raiseLastNote(long queued) {
		Note note = notes.remove(notes.size() - 1);
		int after = displayed.size();
		while (queued-- > 0 && after > 0 && displayed.get(after - 1) instanceof SessionHistory.Message m && m.waiting()) after--;
		column.remove(note.row());
		int at = column.getComponentCount() - (displayed.size() - after);
		if (busy && after > 0) {
			after--;
			for (Component live : new Component[] { thinkingRow, liveRow, liveReplyRow }) {
				if (live != null && indexOf(live) >= 0) at = Math.min(at, indexOf(live));
			}
			at--;
		}
		notes.add(new Note(after, note.row(), note.problem()));
		column.add(note.row(), Math.max(0, Math.min(at, column.getComponentCount())));
		column.revalidate();
	}

	/** The last failure this chat shows, as a fact for {@link tau.ui.nav.NavPage#facts}. */
	public List<String> facts() {
		for (int i = notes.size() - 1; i >= 0; i--) {
			String problem = notes.get(i).problem();
			if (problem != null) return List.of("The last problem the chat on view shows: " + problem);
		}
		return List.of();
	}

	/** Adds one of Tau's own notes at the foot of the transcript, to be kept across redraws of this conversation. */
	private void addNote(Component row) {
		addNote(row, null);
	}

	private void addNote(Component row, String problem) {
		notes.add(new Note(displayed.size(), row, problem));
		column.add(row);
	}

	/** Replaces the transcript with the venue's live conversation items: another conversation, so without the notes. */
	public void restore(List<SessionHistory.Item> items) {
		rebuild(items, false);
	}

	/**
	 * Replaces the transcript with {@code items}. With {@code keepNotes}, the same
	 * conversation redrawn from the venue's record: Tau's own notes go back after
	 * the items that preceded them, or at the foot when the record is shorter.
	 */
	private void rebuild(List<SessionHistory.Item> items, boolean keepNotes) {
		// Already the clean Home it is being asked for: leave it be, rather than
		// take the welcome card down and put it straight back.
		if (items.isEmpty() && displayed.isEmpty() && emptyState.getParent() == column && (!keepNotes || notes.isEmpty())) return;
		column.clear();
		displayed.clear();
		queuedRows.clear();
		if (!keepNotes) {
			notes.clear();
			waitedFor.clear();
			failureShown = 0;
		}
		waitAnswers = tau.chat.WaitAnswers.of(items);
		int next = 0;
		for (SessionHistory.Item it : items) {
			for (; next < notes.size() && notes.get(next).after() <= displayed.size(); next++) column.add(notes.get(next).row());
			displayed.add(it);
			addRows(it);
		}
		for (; next < notes.size(); next++) column.add(notes.get(next).row());
		if (items.isEmpty() && notes.isEmpty()) showEmptyState();
		updateOrbit();
		refreshPrivate(); // a past chat may have used private data before it was opened
		column.revalidate();
		column.repaint();
		scrollToBottom();
	}

	/** The transcript's rows, top to bottom, for tests. */
	List<Component> rows() {
		return List.of(column.getComponents());
	}

	/** Initial history may arrive after the owner has already sent another message. */
	public void restoreSelected(List<SessionHistory.Item> items) {
		if (!busy) restore(items);
	}

	/** An item's row, preceded, for a compacted stretch the owner opened, by the turns it stands for. */
	private void addRows(SessionHistory.Item it) {
		if (it instanceof SessionHistory.Summary s && shownEarlier.contains(s)) {
			for (SessionHistory.Item e : s.earlier()) addRows(e);
		}
		Component row = rowFor(it);
		if (it instanceof SessionHistory.Message m && "assistant".equals(m.role())) underReply(row);
		else column.add(row);
	}

	/**
	 * Adds a reply's row, above its turn's tool-use line when that line was
	 * the last thing added: the summary line sits under the reply it belongs to.
	 */
	private void underReply(Component reply) {
		int n = column.getComponentCount();
		Component last = (n > 0) ? column.getComponent(n - 1) : null;
		if (last instanceof java.awt.Container c && c.getComponentCount() > 0 && c.getComponent(0) instanceof ExpandableActivity) {
			column.add(reply, n - 1);
		} else {
			column.add(reply);
		}
	}

	/** Shows or hides the turns a summary stands for, keeping that summary in view. */
	private void toggleEarlier(SessionHistory.Summary s) {
		if (!shownEarlier.remove(s)) shownEarlier.add(s);
		List<SessionHistory.Item> items = List.copyOf(displayed);
		column.clear();
		displayed.clear();
		queuedRows.clear();
		Component fold = null;
		int next = 0;
		for (SessionHistory.Item it : items) {
			for (; next < notes.size() && notes.get(next).after() <= displayed.size(); next++) column.add(notes.get(next).row());
			displayed.add(it);
			addRows(it);
			if (it == s) fold = column.getComponent(column.getComponentCount() - 1);
		}
		for (; next < notes.size(); next++) column.add(notes.get(next).row());
		column.revalidate();
		column.repaint();
		Component target = fold;
		if (target != null) SwingUtilities.invokeLater(() -> column.scrollRectToVisible(target.getBounds()));
	}

	private Component rowFor(SessionHistory.Item it) {
		if (it instanceof SessionHistory.Message m) {
			String caption = caption(m.origin(), m.waiting(), m.claimed());
			if (m.interrupted()) return interrupted(bubbleRow(m.text(), false, caption, false));
			return messageRow(m.role(), m.text(), caption, m.request(), unbacked(m));
		}
		if (it instanceof SessionHistory.Activity a) return activityRow(a);
		if (it instanceof SessionHistory.Summary s) {
			// The assistant's context, not its words: folded, a click from view.
			return leftRow(new CompactedFold(s, column::revalidate, ta -> lastSelectedBubble = ta,
				shownEarlier.contains(s), () -> toggleEarlier(s)));
		}
		return new JPanel();
	}

	/** Re-render only if the live items differ from what's shown (avoids flicker). */
	public void refreshTo(List<SessionHistory.Item> live) {
		refreshTo(live, false);
	}

	/**
	 * Re-render a settled venue projection. While the session has pending or
	 * in-cycle work, its stored conversation intentionally trails the optimistic
	 * user bubbles, so replacing the UI would make accepted messages disappear.
	 */
	public void refreshTo(List<SessionHistory.Item> live, boolean sessionActive) {
		// While a send is in flight the message sits in the agent's pending queue
		// before it's minted into the conversation, so a mid-flight read wouldn't
		// yet include it — don't clobber the optimistic bubble. The reply's own
		// re-read reconciles once it lands.
		if (busy || sessionActive) return;
		if (live.equals(displayed)) return;
		rebuild(live, true);
	}

	public void clearMessages() {
		column.clear();
		displayed.clear();
		queuedRows.clear();
		notes.clear();
		waitedFor.clear();
		failureShown = 0;
		shownEarlier.clear();
		showEmptyState();
		updateOrbit();
		column.revalidate();
		column.repaint();
	}

	/** Clears transcript and draft state, leaving the bound session ready for a first send. */
	public void startNewConversation() {
		bindingVersion++;
		busy = false;
		acceptedSession = null;
		deliveryTail = CompletableFuture.completedFuture(null);
		hideThinking();
		clearMessages();
		refreshPrivate();
		input.setText("");
		lastSelectedBubble = null;
		setInputEnabled(session != null);
		focusInput();
	}

	public void focusInput() {
		// After the window/layout settles, so the request actually lands.
		SwingUtilities.invokeLater(input::requestFocusInWindow);
	}

	private void setInputEnabled(boolean on) {
		input.setEnabled(on);
		emptyState.setChoosable(on);
		syncSending();
		more.setEnabled(on);
		voice.setEnabled(on);
	}

	// ------------------------------------------------------------------
	// The conversation menu
	// ------------------------------------------------------------------

	/**
	 * Built afresh on each press, so every item reflects the conversation as it
	 * is: nothing to leave, copy or compact on a clean Home; no compaction
	 * while a reply is pending.
	 */
	private void showConversationMenu() {
		ChatSession s = session;
		String sid = (s != null) ? s.sessionId() : null;
		boolean bound = s != null;
		boolean hasSession = sid != null;
		boolean hasMessages = displayed.stream().anyMatch(it -> !(it instanceof SessionHistory.Activity));
		JPopupMenu menu = new JPopupMenu();

		JMenuItem fresh = new JMenuItem("New conversation");
		fresh.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_N, GraphicsEnvironment.isHeadless()
			? InputEvent.CTRL_DOWN_MASK : Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()));
		fresh.setEnabled(bound && (hasSession || hasMessages));
		fresh.addActionListener(e -> {
			if (host != null) host.newConversation();
		});
		menu.add(fresh);

		JMenuItem compact = new JMenuItem("Compact conversation…");
		compact.setToolTipText("Ask " + APP_NAME + " to sum up the conversation so far and carry on from the summary");
		compact.setEnabled(hasSession && !busy);
		compact.addActionListener(e -> confirmCompact());
		menu.add(compact);

		menu.addSeparator();

		JMenuItem copy = new JMenuItem("Copy conversation");
		copy.setEnabled(hasMessages);
		copy.addActionListener(e -> Clipboard.copy(conversationText()));
		menu.add(copy);

		JMenuItem context = new JMenuItem("Context");
		context.setToolTipText("What " + APP_NAME + "'s model receives for this conversation");
		context.setEnabled(hasSession);
		context.addActionListener(e -> {
			if (host != null) host.inspectConversation(sid);
		});
		menu.add(context);

		JMenuItem sessions = new JMenuItem("Show in Chats");
		sessions.setEnabled(hasSession);
		sessions.addActionListener(e -> {
			if (host != null) host.showInSessions(sid);
		});
		menu.add(sessions);

		// The composer is the foot of the window: open upwards, off the button's
		// top edge and flush with its right.
		Dimension size = menu.getPreferredSize();
		menu.show(more, more.getWidth() - size.width, -size.height);
	}

	/**
	 * Confirms, then sends {@link #COMPACT_REQUEST} as the next message. The
	 * draft in the composer is left alone.
	 */
	public void confirmCompact() {
		ChatSession s = session;
		if (s == null || s.sessionId() == null || busy) return;
		boolean go = Dialogs.choose(this, "Compact this conversation?",
			APP_NAME + " will sum up the conversation so far and carry on from the\n"
			+ "summary, which keeps it quick and focused. Every message is kept: open\n"
			+ "the summary here to read the earlier conversation again.",
			"Compact", "Cancel");
		if (go && session == s && !busy && !switching.getAsBoolean()) deliver(COMPACT_REQUEST);
	}

	// ------------------------------------------------------------------
	// Sending
	// ------------------------------------------------------------------

	/** Whether a message has gone out whose reply is still awaited. */
	boolean waitingForReply() {
		return busy;
	}

	/** Whether another agent's chat is on its way to replace this one ({@link #holdSendingWhile}). */
	private java.util.function.BooleanSupplier switching = () -> false;
	/** Whether the owner has been told that this switch holds their message. */
	private boolean toldHeld;

	/** Sends nothing while {@code switching}: the owner has chosen another agent, and this chat is still the last one's. */
	public void holdSendingWhile(java.util.function.BooleanSupplier switching) {
		this.switching = switching;
	}

	/** Send can be pressed while there is a chat to send to and none is on its way to replace it. */
	public void syncSending() {
		boolean hold = switching.getAsBoolean();
		if (!hold) toldHeld = false;
		send.setEnabled(input.isEnabled() && !hold);
	}

	/** When the words in the box last changed. */
	private long writtenAt = System.nanoTime() - WRITING_NANOS;
	/** How long after the last key someone is taken to be still writing. */
	private static final long WRITING_NANOS = 3_000_000_000L;

	/** Whether the owner is in the middle of writing a message, which a dialog would interrupt. */
	public boolean writing() {
		return input.isFocusOwner() && !input.getText().isBlank() && System.nanoTime() - writtenAt < WRITING_NANOS;
	}

	/** Whether Send can be pressed. */
	boolean canSend() {
		return send.isEnabled();
	}

	/** Puts words that didn't go out back in the box, after any draft there, for the owner to send. Null for none. */
	public void keepUnsent(String text) {
		if (text == null) return;
		if (voice.busy()) voice.stopListening(); // which could send them at the next pause
		input.append(input.getText().isBlank() ? text : "\n\n" + text);
	}

	/** Whether sending waits for a chat to send to. The message stays in the box, and the owner is told so once. */
	private boolean held() {
		// Before any chat, it is for the one that is opening. In place of a chat, as in a restart, it was for that one.
		boolean goes = startingUp && session == null;
		if (!startingUp && !switching.getAsBoolean()) return false;
		if (goes) sendOnceStarted = input.getText();
		if (!toldHeld) appendSystem((startingUp ? APP_NAME + " is starting up." : "Another chat is opening.") + (goes
			? " Your message goes as soon as it has."
			: " Your message is still in the box: send it once the chat is ready."));
		toldHeld = true;
		return true;
	}

	/** Sends the composer's draft, as Enter and Send do; while dictating, once the words are in. */
	private void send() {
		if (voice.busy()) {
			voice.sendWhenDone();
			return;
		}
		sendDraft(true, Voice.Sent.OWNER);
	}

	/**
	 * Sends the composer's draft as it stands. {@code reviewed}: the owner sent it
	 * themselves, rather than voice typing sending it the moment the words were in;
	 * {@code sent}: what sent it — both of which a spoken message tells the agent.
	 */
	private void sendDraft(boolean reviewed, Voice.Sent sent) {
		String text = input.getText().trim();
		if (text.isEmpty() || !keyStore.isDone()) return;
		if (held()) {
			// Not to be sent by a later pause, once the owner has been told it waits for them.
			if (!reviewed) voice.stopListening();
			return;
		}
		ChatSession s = session;
		if (!keyChecked(text)) return;
		// Asking can take a while: the chat must still be the one the owner sent it to.
		if (session != s || held()) return;
		ACell message = voice.message(text, reviewed, sent);
		input.setText("");
		deliver(text, message);
	}

	/** What to do with a message holding a key: store it as a secret, send it anyway, or neither. */
	enum KeyChoice {
		/** Save it as the owner's connection to the platform it belongs to, and test it. */
		CONNECT,
		STORE, SEND, KEEP
	}

	/** Asks what to do with a message holding a key; a test answers instead. */
	java.util.function.Function<tau.KeyShapes.Found, KeyChoice> askAboutKey = this::askAboutKey;

	/**
	 * The key from the box being stored as a secret, done when there is none:
	 * nothing is sent until it is, since the key is still in the box.
	 */
	CompletableFuture<String> keyStore = CompletableFuture.completedFuture(null);

	/**
	 * A message with something shaped like a key in it is caught before it is
	 * sent: it would stay in the conversation and its job records. The owner
	 * can store it as a secret instead (the message is not sent, and the box
	 * keeps their words with the secret's name in place of the key:
	 * {@link #storeKey}), send it anyway, or go back.
	 *
	 * @return whether to send the message as it is
	 */
	boolean keyChecked(String text) {
		tau.KeyShapes.Found found = tau.KeyShapes.find(text);
		if (found == null) return personalChecked(text);
		KeyChoice choice = askAboutKey.apply(found);
		if (choice == KeyChoice.SEND) return personalChecked(text);
		if (choice == KeyChoice.STORE) keyStore = storeKey(found);
		if (choice == KeyChoice.CONNECT) {
			tau.connections.Platform p = pastePlatform(found);
			if (p != null && confirmReplace.test(p)) keyStore = connectKey(found, p);
		}
		return false;
	}

	/** What to do with a message holding personal data. */
	enum PersonalChoice {
		/** Send it as it is. */
		SEND,
		/** Take the personal data out of the box, and send nothing yet. */
		REMOVE,
		/** Send it to the owner's private agent instead of this chat. */
		PRIVATE,
		/** Send nothing; the box keeps the message. */
		KEEP
	}

	/** Asks what to do with a message holding personal data; a test answers instead. */
	java.util.function.BiFunction<tau.PersonalData.Found, String, PersonalChoice> askAboutPersonal = this::askAboutPersonal;

	/**
	 * A message holding personal data (a card number, an IBAN, a national
	 * id) is stopped before it is sent, as a key is. Nothing is sent until the
	 * owner chooses: send it anyway, remove it from the box, or ask their
	 * private agent instead, when they have one.
	 *
	 * @return whether to send the message as it is
	 */
	boolean personalChecked(String text) {
		tau.PersonalData.Found found = tau.PersonalData.find(text);
		if (found == null) return true;
		Host h = host;
		String privateAgent = (h == null) ? null : h.privateAgentId();
		PersonalChoice choice = askAboutPersonal.apply(found, privateAgent);
		switch (choice) {
			case SEND:
				return true;
			case REMOVE:
				input.setText(input.getText().replace(found.text(), "").replaceAll("[ \t]{2,}", " ").trim());
				return false;
			case PRIVATE:
				if (h != null && privateAgent != null) {
					input.setText(""); // first, since what can't be sent comes back to it
					h.askPrivateAgent(privateAgent, text);
				}
				return false;
			default:
				return false;
		}
	}

	/** The words of the stop, the same in the dialog and its tests. */
	static String personalQuestion(tau.PersonalData.Found found, boolean privateAgent) {
		return "This looks like " + found.kind() + ". Send anyway, remove it"
			+ (privateAgent ? ", or ask your private agent instead." : ", or go back.")
			+ "\nAnything sent stays in the conversation and its job records, and goes to your model's provider.";
	}

	private PersonalChoice askAboutPersonal(tau.PersonalData.Found found, String privateAgent) {
		boolean offer = privateAgent != null;
		Object[] options = offer ? new Object[] { "Send anyway", "Remove it", "Ask your private agent instead", "Go back" }
			: new Object[] { "Send anyway", "Remove it", "Go back" };
		int picked = javax.swing.JOptionPane.showOptionDialog(this, personalQuestion(found, offer), "Check before you send",
			javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE, null, options,
			options[options.length - 1]);
		if (picked == 0) return PersonalChoice.SEND;
		if (picked == 1) return PersonalChoice.REMOVE;
		if (offer && picked == 2) return PersonalChoice.PRIVATE;
		return PersonalChoice.KEEP;
	}

	/**
	 * The platform a pasted key can connect on its own: the one whose skill
	 * reads the secret it would be stored as, when the token is all it needs
	 * (no site, no second value). Null for any other key.
	 */
	static tau.connections.Platform pastePlatform(tau.KeyShapes.Found found) {
		if (found == null) return null;
		tau.connections.Platform p = tau.connections.Catalogue.get().bySecret(found.secretName());
		if (p == null || !p.pastes() || p.siteBased() || p.fields().size() != 1) return null;
		try {
			return found.secretName().equals(p.secretValues(java.util.Map.of(p.fields().get(0).id(), found.text()))
				.keySet().stream().findFirst().orElse(null)) ? p : null;
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** Asks before a pasted token replaces a platform's stored one; a test answers instead. */
	java.util.function.Predicate<tau.connections.Platform> confirmReplace = p -> {
		Host h = host;
		if (h == null || !h.platformConnected(p)) return true;
		return tau.ui.components.Dialogs.confirmDanger(this, "Replace your " + p.name() + " token",
			"You already have a " + p.name() + " connection. Replace its token with this one?");
	};

	/**
	 * Saves the key {@code found} as {@code p}'s token off the event thread and
	 * tests it; then puts the secret's name in the box in place of the key and
	 * says how the test went. The key itself is never shown.
	 */
	private CompletableFuture<String> connectKey(tau.KeyShapes.Found found, tau.connections.Platform p) {
		Host h = host;
		long version = bindingVersion;
		return CompletableFuture
			.supplyAsync(() -> (h == null) ? null : h.connectPasted(p, found.text()), work -> Thread.ofVirtual().start(work))
			.exceptionally(e -> {
				log.warn("Could not connect {} from the message box: {}", p.id(), e.toString());
				return null;
			})
			.thenApplyAsync(r -> {
				boolean saved = r != null && r.outcome() != tau.connections.PlatformTest.Outcome.FAILED;
				if (saved) {
					String draft = input.getText();
					if (draft.contains(found.text())) input.setText(draft.replace(found.text(), "s/" + found.secretName()).trim());
				}
				if (bindingVersion != version) return saved ? found.secretName() : null;
				if (r == null) {
					appendError("Couldn't save that as your " + p.name() + " connection. Nothing was sent; the message is still in the box.");
				} else if (!saved) {
					appendError(r.headline() + " Nothing was sent; the message is still in the box.");
				} else {
					appendSystem("Saved as your " + p.name() + " connection. " + r.words()
						+ " Your message wasn't sent; it now names the secret instead of the key.");
				}
				return saved ? found.secretName() : null;
			}, SwingUtilities::invokeLater);
	}

	/**
	 * Stores the key {@code found} as a secret off the event thread, never
	 * replacing one already stored; then, on the event thread, puts the
	 * secret's name in the box in place of the key and says which name it is.
	 *
	 * @return the name it is stored as, or null when it couldn't be stored
	 */
	private CompletableFuture<String> storeKey(tau.KeyShapes.Found found) {
		Host h = host;
		long version = bindingVersion;
		return CompletableFuture
			.supplyAsync(() -> (h == null) ? null : h.storeNewSecret(found.secretName(), found.text()),
				work -> Thread.ofVirtual().start(work))
			.exceptionally(e -> {
				log.warn("Could not store a key from the message box: {}", e.toString());
				return null;
			})
			.thenApplyAsync(name -> {
				if (name != null) {
					String draft = input.getText();
					if (draft.contains(found.text())) input.setText(draft.replace(found.text(), "s/" + name).trim());
				}
				if (bindingVersion != version) return name;
				if (name == null) {
					appendError("That wasn't stored as a secret. Nothing was sent; the message is still in the box.");
				} else {
					appendSystem("Kept " + found.kind() + " in your secrets as " + name
						+ ". Your message wasn't sent; it now names the secret instead of the key."
						+ (name.equals(found.secretName()) ? ""
							: " The other secret stored as " + found.secretName() + " is unchanged."));
				}
				return name;
			}, SwingUtilities::invokeLater);
	}

	private KeyChoice askAboutKey(tau.KeyShapes.Found found) {
		tau.connections.Platform p = pastePlatform(found);
		String text = "This message has what looks like " + found.kind() + " in it (" + found.masked() + ").\nAnything "
			+ "sent stays in the conversation and its job records. Store it as the secret " + found.secretName()
			+ " instead?\nA different secret already stored under that name is kept, and this one gets a name beside it.";
		if (p == null) {
			Object[] options = { "Store it as a secret", "Send anyway", "Go back" };
			int picked = javax.swing.JOptionPane.showOptionDialog(this, text, "Looks like a key",
				javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE, null, options, options[0]);
			return switch (picked) {
				case 0 -> KeyChoice.STORE;
				case 1 -> KeyChoice.SEND;
				default -> KeyChoice.KEEP;
			};
		}
		Object[] options = { "Save as your " + p.name() + " connection", "Store it as a secret", "Send anyway", "Go back" };
		int picked = javax.swing.JOptionPane.showOptionDialog(this, text + "\nOr save it as your " + p.name()
			+ " connection: your assistant can then use it with " + p.name() + " only, and Tau tests it now.",
			"Looks like a key", javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE, null,
			options, options[0]);
		return switch (picked) {
			case 0 -> KeyChoice.CONNECT;
			case 1 -> KeyChoice.STORE;
			case 2 -> KeyChoice.SEND;
			default -> KeyChoice.KEEP;
		};
	}

	/** Sends {@code text} as the user's next message. */
	/**
	 * Sends {@code text} as the owner's next message in the chat on screen,
	 * without the checks the composer makes: the owner already chose to send it
	 * here, from the check-before-you-send card of another chat.
	 */
	public void sendAsOwner(String text) {
		if (text == null || text.isBlank() || session == null) return;
		if (switching.getAsBoolean()) {
			keepUnsent(text);
			held();
			return;
		}
		deliver(text);
	}

	private void deliver(String text) {
		deliver(text, Strings.create(text));
	}

	/** How long a reply may take before {@link #slowReply} is asked for a note. */
	static final int SLOW_REPLY_MILLIS = 30_000;
	private int slowReplyMillis = SLOW_REPLY_MILLIS;
	/** Whether an agent, by id, is one whose slow reply is worth a note. */
	private java.util.function.Predicate<String> slowReply = id -> false;
	private javax.swing.Timer slowReplyTimer;

	/**
	 * Has the chat say once that a reply is slow, for the agents {@code linked}
	 * accepts by id: a linked agent may be waiting for an answer to a question
	 * the venue could not pass on (docs/REMOTE_AGENTS.md, "Linked agents").
	 * A message sent meanwhile is handed to the task the agent has open.
	 */
	public void noteSlowReplies(java.util.function.Predicate<String> linked) {
		this.slowReply = (linked != null) ? linked : id -> false;
	}

	/** The wait before the note, for tests. */
	void slowReplyAfter(int millis) {
		this.slowReplyMillis = millis;
	}

	private void watchForSlowReply(ChatSession s, long version) {
		endSlowReplyWatch();
		slowReplyTimer = new javax.swing.Timer(slowReplyMillis, e -> {
			if (!busy || session != s || bindingVersion != version) return;
			if (slowReply.test(s.config().agentId())) appendSystem(tau.model.LinkedAgent.slowReplyNote(agentName));
		});
		slowReplyTimer.setRepeats(false);
		slowReplyTimer.start();
	}

	private void endSlowReplyWatch() {
		if (slowReplyTimer != null) slowReplyTimer.stop();
		slowReplyTimer = null;
	}

	/** Sends {@code message}, whose words are {@code text}, as the user's next message. */
	private void deliver(String text, ACell message) {
		ChatSession s = session;
		if (s == null) return;
		long version = bindingVersion, sent = System.nanoTime();
		// Sent mid-reply, it waits in the venue's queue until the turn in progress ends.
		SessionHistory.Message shown = new SessionHistory.Message("user", text, SessionHistory.originOf(message), busy);
		addMessage(shown);
		if (busy) {
			enqueue(s, version, message, shown, text);
			focusInput();
			return;
		}

		endWatch();
		busy = true;
		CompletableFuture<String> accepted = new CompletableFuture<>();
		acceptedSession = accepted;
		deliveryTail = CompletableFuture.completedFuture(null);
		showThinking(new LiveTurn());
		watchForSlowReply(s, version);

		new SwingWorker<ChatSession.Reply, Void>() {
			@Override
			protected ChatSession.Reply doInBackground() throws Exception {
				return s.send(message, sid -> {
					accepted.complete(sid);
					long at = s.askedAt();
					SwingUtilities.invokeLater(() -> {
						if (session != s || bindingVersion != version) return;
						waitedFor.add(at);
						if (liveTurn != null && liveTurn.accepted()) showStatus(liveTurn.status());
					});
				});
			}

			@Override
			protected void done() {
				ChatSession.Reply reply = null;
				Throwable failure = null;
				try {
					reply = get();
				} catch (ExecutionException e) {
					failure = (e.getCause() != null) ? e.getCause() : e;
				} catch (Exception e) {
					failure = e;
				}
				if (failure != null) accepted.completeExceptionally(failure);
				boolean onScreen = session == s && bindingVersion == version;
				if (!(failure instanceof CancellationException)) {
					String sid = (reply != null) ? reply.sessionId() : accepted.isCompletedExceptionally() ? null : accepted.getNow(null);
					replied.accept(new Replied(s.config().agentId(), sid, failure != null,
						java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - sent), onScreen));
				}
				if (!onScreen) return;
				endSlowReplyWatch();
				busy = false;
				acceptedSession = null;
				String broken = (liveTurn != null) ? liveTurn.brokenOff() : null;
				hideThinking();
				if (failure == null) {
					addTurn("assistant", reply.text());
					readAloud.reply(reply.text());
					conversationCommitted.accept(reply.sessionId());
				} else if (failure instanceof CancellationException) {
					// Stopped, the turn is over, and what had arrived stays, marked, as the
					// venue's record has it. When only the wait was stopped the turn may still
					// finish on the venue; reconciling by session id lets the watcher show it.
					boolean ended = failure instanceof ChatSession.StoppedException;
					if (!ended) waitedFor.remove(s.askedAt());
					if (ended && broken != null) addInterrupted(broken);
					appendSystem(ended ? "This reply was stopped." : "Stopped waiting for this reply.");
					String sid = accepted.isCompletedExceptionally() ? null : accepted.getNow(null);
					if (sid != null) conversationCommitted.accept(sid);
				} else {
					log.warn("Chat send failed", failure);
					// What had arrived stays, marked, as the venue's own record of the turn has it.
					if (broken != null) addInterrupted(broken);
					showFailure(failure);
					raiseLastNote(Long.MAX_VALUE);
				}
				focusInput();
			}
		}.execute();
	}

	/**
	 * The thinking bubble's stop control. A reply has no deadline, so this is
	 * the way out of a turn that is taking too long. "Stop waiting" ends only
	 * the wait and leaves the agent's own work running: whatever it finishes
	 * still reaches the session, and the live watcher shows it.
	 * "Stop the assistant" ends that work too, through the host, for a turn
	 * stuck in a tool call that would otherwise hold the agent; its work in
	 * other conversations carries on.
	 */
	private void confirmStop() {
		ChatSession s = session;
		long version = bindingVersion;
		if (s == null) return;
		if (watching) {
			boolean stop = Dialogs.choose(this, "Stop the assistant?",
				"This ends what the assistant is doing in this chat and frees it for\n"
				+ "your next message. What it has written so far stays in the chat.",
				"Stop the assistant", "Keep waiting");
			if (stop && host != null && watching && session == s && bindingVersion == version) host.stopReply(s, false);
			return;
		}
		if (!busy) return;
		int choice = Dialogs.choose(this, "Stop this reply?",
			"Stop waiting lets you carry on chatting straight away. Anything the\n"
			+ "assistant is still doing will finish on its own, and if it answers,\n"
			+ "the reply appears here.\n\n"
			+ "Stop the assistant also ends what it is doing in this chat, such as a\n"
			+ "tool call that never returns, and frees it for your next message.",
			"Stop the assistant", "Stop waiting", "Keep waiting");
		if (choice < 0 || choice > 1 || session != s || bindingVersion != version || !busy) return;
		if (choice == 0) {
			if (host != null) host.stopReply(s, true);
			return;
		}
		if (!s.stopWaiting()) log.info("Nothing to stop waiting for: the reply had already arrived");
	}

	/** Deliver a follow-up to the venue queue without waiting for the active reply. */
	private void enqueue(ChatSession s, long version, ACell message, SessionHistory.Message shown, String text) {
		CompletableFuture<String> accepted = acceptedSession;
		if (accepted == null) {
			unqueue(shown, text);
			appendError("This chat isn't ready yet. Nothing was sent; send it again in a moment.");
			return;
		}

		// Chain only the fast intake calls, preserving click order. Each message is
		// handed to agent:message as soon as the preceding intake has returned; no
		// client-side wait for an agent cycle or model reply is introduced.
		CompletableFuture<Void> previous = deliveryTail;
		CompletableFuture<ChatSession.Delivery> delivery = previous
			.handle((ignored, failure) -> null)
			.thenCombine(accepted, (ignored, sid) -> sid)
			.thenApplyAsync(sid -> {
				try {
					return s.enqueue(message, sid);
				} catch (Exception e) {
					throw new CompletionException(e);
				}
			}, work -> Thread.ofVirtual().start(work));
		deliveryTail = delivery.handle((ignored, failure) -> null);
		delivery.whenComplete((result, failure) -> SwingUtilities.invokeLater(() -> {
			if (session != s || bindingVersion != version) return;
			if (failure != null) {
				Throwable cause = unwrap(failure);
				log.warn("Queued chat delivery failed", cause);
				// It is not waiting in the venue's queue, so its row stops saying
				// so and its words go back to the box. Whether anything received
				// it is for the failure's own line to say.
				unqueue(shown, text);
				showFailure(cause);
			} else {
				conversationCommitted.accept(result.sessionId());
			}
		}));
	}

	private void addTurn(String role, String text) {
		addTurn(role, text, null, false);
	}

	/**
	 * Takes back a queued message whose delivery failed: its row goes, and its
	 * words return to the box, under anything the owner has typed since.
	 */
	private void unqueue(SessionHistory.Message shown, String text) {
		Component row = queuedRows.remove(shown);
		for (int i = displayed.size() - 1; i >= 0; i--) {
			if (displayed.get(i) == shown) {
				displayed.remove(i);
				break;
			}
		}
		if (row != null) column.remove(row);
		input.setText(input.getText().isBlank() ? text : input.getText().stripTrailing() + "\n" + text);
		column.revalidate();
		column.repaint();
	}

	/** The rows of messages sent while a reply was on its way, by the message itself. */
	private final java.util.Map<SessionHistory.Message, Component> queuedRows = new java.util.IdentityHashMap<>();

	/** The header over the chat: who it is with, the way to its page, and whether the chat is private. */
	private void buildChatHead() {
		chatHead.setOpaque(false);
		Styles.classes(headName, Styles.STRONG);
		String key = (!GraphicsEnvironment.isHeadless()
			&& Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() == InputEvent.META_DOWN_MASK) ? "Cmd-I" : "Ctrl-I";
		String tip = "Agent info (" + key + ")";
		headName.setToolTipText(tip);
		headName.onPress(() -> {
			if (host != null) host.openAgentInfo();
		});
		headInfo.setToolTipText(tip);
		headInfo.addActionListener(e -> {
			if (host != null) host.openAgentInfo();
		});
		chatPrivate.setToolTipText(PRIVATE_CHAT_TIP);
		chatPrivate.getAccessibleContext().setAccessibleName(PRIVATE_CHAT);
		chatPrivate.onPress(() -> {
			if (host != null) host.openWebReading();
		});
		chatPrivate.setVisible(false);
		chatHead.add(headName, "wmin 0");
		chatHead.add(headInfo);
		chatHead.add(Box.createHorizontalGlue(), "growx");
		chatHead.add(chatPrivate, "hidemode 2");
	}

	/**
	 * Asks the host, off the event thread, whether this chat has used private
	 * data, and shows the Private chip when it has. Once shown it stays for the
	 * chat: a chat never becomes public again.
	 */
	private void refreshPrivate() {
		ChatSession s = session;
		Host h = host;
		int check = ++privateCheck;
		String id = (s == null) ? null : s.sessionId();
		if (h == null || id == null) {
			chatPrivate.setVisible(false);
			return;
		}
		if (!id.equals(privateFor)) chatPrivate.setVisible(false); // another chat's
		String agent = s.config().agentId();
		CompletableFuture.supplyAsync(() -> h.chatUsedPrivateData(agent, id), work -> Thread.ofVirtual().start(work)).whenComplete((priv, failure) ->
			SwingUtilities.invokeLater(() -> {
				if (check != privateCheck) return;
				boolean shown = Boolean.TRUE.equals(priv) || (failure == null && chatPrivate.isVisible() && id.equals(privateFor));
				privateFor = id;
				chatPrivate.setVisible(shown);
				chatHead.revalidate();
			}));
	}

	/** The chat the Private chip was last worked out for. */
	private String privateFor;

	/** Whether the Private chip shows; for tests. */
	boolean chatMarkedPrivate() {
		return chatPrivate.isVisible();
	}

	/**
	 * @param origin  where the message came from, as the transcript shows it; null for none
	 * @param waiting whether it waits in the venue's queue behind the reply in progress
	 */
	private void addTurn(String role, String text, String origin, boolean waiting) {
		// The venue records the turn in the agent session; the UI reflects it
		// optimistically and keeps `displayed` in step so the watcher's compare
		// doesn't re-render our own turns.
		addMessage(new SessionHistory.Message(role, text, origin, waiting));
	}

	/** Where in the transcript the messages still queued start: its length when none is. */
	private int beforeQueued() {
		int at = displayed.size();
		while (at > 0 && displayed.get(at - 1) instanceof SessionHistory.Message m && m.waiting()) at--;
		return at;
	}

	/** What had arrived of a reply that broke off, above any message queued behind it. */
	private void addInterrupted(String text) {
		SessionHistory.Message part = SessionHistory.Message.interrupted(text);
		int at = beforeQueued(), queued = displayed.size() - at;
		if (queued == 0) {
			addMessage(part);
			return;
		}
		// Its turn's steps go under it, as in the venue's record
		int above = column.getComponentCount() - queued;
		if (at > 0 && displayed.get(at - 1) instanceof SessionHistory.Activity) {
			at--;
			above--;
		}
		displayed.add(at, part);
		column.add(rowFor(part), Math.max(0, above));
		column.revalidate();
	}

	private void addMessage(SessionHistory.Message added) {
		displayed.add(added);
		hideEmptyState();
		Component row = rowFor(added);
		if ("assistant".equals(added.role())) {
			underReply(row);
			refreshPrivate();
		} else column.add(row);
		if (added.waiting()) queuedRows.put(added, row);
		column.revalidate();
		scrollToBottom();
	}

	/**
	 * A message's small line above its bubble: where it came from, and whether
	 * it is queued. A queued message is read when the reply in progress is done;
	 * the line goes once the venue has taken it into the conversation.
	 */
	static String caption(String origin, boolean waiting) {
		return caption(origin, waiting, false);
	}

	/** As {@link #caption(String, boolean)}; a {@code claimed} origin is the sender's own word, and says so. */
	static String caption(String origin, boolean waiting, boolean claimed) {
		String via = (origin == null) ? null : claimed ? "says it came from " + origin : "via " + origin;
		if (!waiting) return via;
		String queued = "Queued: read when the current reply is done";
		return (via != null) ? via + " · " + queued : queued;
	}

	static String describe(Throwable t) {
		String m = t.getMessage();
		return (m == null || m.isBlank()) ? t.toString() : m;
	}

	static Throwable unwrap(Throwable t) {
		Throwable current = t;
		while ((current instanceof CompletionException || current instanceof ExecutionException)
				&& current.getCause() != null && current.getCause() != current) {
			current = current.getCause();
		}
		return current;
	}

	/**
	 * Shows the turn the assistant is in when no reply is being waited for
	 * here: one the owner left and came back to, or one that something else
	 * started. Nothing changes while a turn already shows.
	 */
	public void watch(LiveTurn turn) {
		if (busy || session == null || thinkingRow != null) return;
		watching = true;
		showThinking(turn);
		showLiveReply();
	}

	/** The turn {@link #watch}ed is over, or another conversation takes its place. */
	public void endWatch() {
		if (watching) hideThinking();
	}

	/** Whether the transcript has {@code item}, for tests. */
	public boolean shows(SessionHistory.Item item) {
		return displayed.contains(item);
	}

	/** What the progress bubble says the assistant is doing, or null while no turn shows. */
	public String turnStatus() {
		return (thinkingBubble != null) ? liveTurn.status() : null;
	}

	/** Show compact live progress on the assistant side while a reply is pending. */
	private void showThinking(LiveTurn turn) {
		if (thinkingRow != null) return;
		hideEmptyState();
		liveTurn = turn;
		sparked = 0;
		thinkingBubble = new ThinkingBubble(liveTurn.status(), this::confirmStop);
		LiveTurn following = liveTurn;
		thinkingBubble.followRunning(following::longestRunning);
		thinkingBubble.followSilence(following::silentMillis);
		offerStopStep(thinkingBubble, host, session);
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));
		// The full figure beside the step line while the reply runs, when there is art for it.
		Component yours = column.getComponentCount() > 0 ? column.getComponent(column.getComponentCount() - 1) : null;
		if (tau.ui.character.CharacterArt.get().present()) {
			figure = new tau.ui.character.CharacterView(tau.ui.character.CharacterView.FULL_FIGURE);
			JPanel beside = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 0));
			beside.setOpaque(false);
			beside.add(figure);
			beside.add(thinkingBubble);
			row.add(beside, BorderLayout.WEST);
		} else {
			row.add(thinkingBubble, BorderLayout.WEST);
		}
		// As wide as the chat allows beside the figure, so the step row's Stop step is never off the edge.
		ThinkingBubble fitting = thinkingBubble;
		tau.ui.character.CharacterView standing = figure;
		fitting.fitWithin(() -> {
			int viewport = scroll.getViewport().getWidth();
			if (viewport <= 0) return 0;
			java.awt.Insets c = column.getInsets(), r = row.getInsets();
			int taken = c.left + c.right + r.left + r.right;
			if (standing != null) taken += standing.getPreferredSize().width + 3 * com.formdev.flatlaf.util.UIScale.scale(8);
			return viewport - taken;
		});
		thinkingRow = row;
		column.add(row);
		column.revalidate();
		scrollToBottom();
		thinkingBubble.start(turn.begunAt());
		turnBegan = System.currentTimeMillis() - (System.nanoTime() - turn.begunAt()) / 1_000_000;
		showAsked();
		showBeat();
		// One spark in from your message; the gloves catch it.
		if (figure != null && yours != null) {
			tau.ui.character.CharacterView f = figure;
			SwingUtilities.invokeLater(() -> tau.ui.character.Sparks.fly(yours, f));
		}
	}

	/** Stop step in {@code bubble} goes to {@code host} for {@code session}'s turn, which gives the button back if the stop fails. */
	static void offerStopStep(ThinkingBubble bubble, Host host, ChatSession session) {
		if (host == null) return;
		bubble.onStopStep(step -> host.stopStep(session, step, () -> bubble.stepNotStopped(step.id())));
	}

	private void hideThinking() {
		watching = false;
		// The reply is in: drop any queued activity label with the bubble.
		if (activityTimer != null) {
			activityTimer.stop();
			activityTimer = null;
		}
		pendingActivity = null;
		activityShownAt = 0;
		if (thinkingBubble != null) {
			thinkingBubble.stop();
			thinkingBubble = null;
		}
		figure = null;
		if (thinkingRow != null) {
			column.remove(thinkingRow);
			thinkingRow = null;
		}
		removeLiveReply();
		// The steps chip stays as the turn's record, and `displayed` learns of
		// it so the venue's own projection of the same turn is not re-rendered.
		if (liveTurn != null) {
			SessionHistory.Activity a = liveTurn.activity();
			if (a != null && liveRow != null) displayed.add(beforeQueued(), a);
			liveTurn = null;
			liveChip = null;
			liveRow = null;
			updateOrbit();
		}
		column.revalidate();
		column.repaint();
	}

	/** A button on a failure that leads to where it is put right, read when pressed. */
	private static void addWayOut(JPanel box, String text, String name, java.util.function.Supplier<Runnable> way) {
		tau.ui.components.PressButton open = tau.ui.components.Buttons.action(text, () -> {
			Runnable go = way.get();
			if (go != null) go.run();
		});
		open.setName(name);
		open.setAlignmentX(Component.LEFT_ALIGNMENT);
		box.add(javax.swing.Box.createVerticalStrut(6));
		box.add(open);
	}

	/** A note from Tau itself (status, hints) — centred and muted. */
	public void appendSystem(String text) {
		hideEmptyState();
		addNote(noticeRow(text, Styles.MUTED, false, false));
		column.revalidate();
		scrollToBottom();
	}

	/**
	 * A failure in the chat: what happened and what to try, where the log
	 * line is, and the raw text (cleaned) behind Details, never by itself.
	 * One that Settings → Models puts right has a button that opens it, and
	 * one that another model does has a button that asks for one for this agent.
	 */
	public void appendProblem(tau.ui.Problems.Problem p) {
		hideEmptyState();
		JPanel box = new JPanel();
		box.setLayout(new javax.swing.BoxLayout(box, javax.swing.BoxLayout.Y_AXIS));
		box.setOpaque(false);
		box.setName("problem-text");
		if (p.calm()) {
			// A refusal is not a fault: the calm Refused badge and plain text, never the error colour.
			tau.ui.components.StatusBadge badge = new tau.ui.components.StatusBadge("Refused", "ban",
				tau.ui.components.Tone.REFUSED);
			badge.setAlignmentX(Component.LEFT_ALIGNMENT);
			box.add(badge);
			// The badge says Refused, so the line starts with what was refused.
			String what = p.what().startsWith("Refused: ") ? p.what().substring(9) : p.what();
			SelectableText line = new SelectableText(what + " " + p.tryThis()).small();
			line.setAlignmentX(Component.LEFT_ALIGNMENT);
			box.add(line);
		} else {
			SelectableText line = new SelectableText(p.what() + " " + p.tryThis()).tone(Styles.ERROR).small().bold();
			line.setAlignmentX(Component.LEFT_ALIGNMENT);
			box.add(line);
		}
		SelectableText where = new SelectableText(p.where()).muted().small();
		where.setAlignmentX(Component.LEFT_ALIGNMENT);
		box.add(where);
		if (p.fixedInModels()) {
			addWayOut(box, "Open Models", "open-models", () -> openModels);
		}
		if (p.fixedByModel() && onModelChip != null) addWayOut(box, "Change model", "change-model", () -> onModelChip);
		if (!p.details().isBlank()) {
			SelectableText details = new SelectableText(p.details()).mono().muted().small();
			tau.ui.components.Disclosure more = new tau.ui.components.Disclosure(tau.ui.components.Labels.small("Details"),
				details);
			more.setName("details");
			more.setAlignmentX(Component.LEFT_ALIGNMENT);
			box.add(more);
		}
		// A card of its own, so a failure reads as one thing apart from the talk. A fault leads with a plain
		// mark; a refusal's mark is its Refused badge.
		tau.ui.components.Card card = new tau.ui.components.Card();
		card.setLayout(new BorderLayout(12, 0));
		card.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 14));
		card.setName("problem");
		if (!p.calm()) {
			JPanel mark = new JPanel(new BorderLayout());
			mark.setOpaque(false);
			mark.add(new tau.ui.components.IconTile("circle-alert", tau.ui.components.IconTile.Family.NEUTRAL, 32),
				BorderLayout.NORTH);
			card.add(mark, BorderLayout.WEST);
		}
		card.add(box, BorderLayout.CENTER);
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(BorderFactory.createEmptyBorder(6, 24, 6, 24));
		row.add(card, BorderLayout.CENTER);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		addNote(row, p.what() + " " + p.tryThis());
		column.revalidate();
		scrollToBottom();
	}

	/** What the paid plan's refusal cards do and draw from; null while the plan is off. */
	public interface PlanCards {
		/** The plan's last known status, for reset times and reasons; may be null. */
		tau.plan.PlanStatus status();

		/** Runs a card's action. */
		void act(tau.plan.PlanRefusal.Action action);

		/** Whether the chat's model is one included in the plan, so a failed connection to the gateway is the plan's. */
		default boolean includedInUse() {
			return false;
		}

		/** Whether the service refuses this computer's sign-in, even with a new token. */
		default boolean signInRefused() {
			return false;
		}

		/** A card has just been shown in the chat. */
		default void shown() {
		}

		/** Runs {@code r} once, when the status next comes back from the service. */
		default void onRefreshed(Runnable r) {
		}

		/** Raises today's limit back to the default; completes true once the service has it. */
		default java.util.concurrent.CompletionStage<Boolean> raiseToday() {
			return java.util.concurrent.CompletableFuture.completedFuture(false);
		}
	}

	private PlanCards planCards;

	/** Turns on refusal cards for the plan's own codes (only while the plan is on). */
	public void setPlanCards(PlanCards cards) {
		this.planCards = cards;
	}

	/**
	 * A failed turn that the plan refused (one of the plan's own codes) as a
	 * calm card: what stopped, that nothing was sent, and what to do. False for
	 * any other failure, and always while the plan is off, so the chat's usual
	 * problem shows.
	 */
	boolean appendPlanRefusal(Throwable failure) {
		PlanCards cards = planCards;
		if (cards == null) return false;
		StringBuilder text = new StringBuilder();
		for (Throwable t = failure; t != null && text.length() < 4000; t = t.getCause()) {
			if (t.getMessage() != null) text.append(t.getMessage()).append('\n');
		}
		String code = tau.plan.PlanRefusal.classify(text.toString(), cards.includedInUse());
		if (code == null) return false;
		tau.plan.PlanRefusal card = planCard(code, cards);
		if (card == null) return false;
		JPanel box = appendPlanCard(card, cards);
		cards.shown();
		// The status read with the card may be stale: draw it again from the refreshed one.
		cards.onRefreshed(() -> SwingUtilities.invokeLater(() -> {
			if (Boolean.TRUE.equals(box.getClientProperty("plan-settled"))) return;
			tau.plan.PlanRefusal again = planCard(code, cards);
			if (again != null) fillPlanCard(box, again, cards);
		}));
		return true;
	}

	/** The card for {@code code}, drawn from the plan's status as it stands (null when not known). */
	private static tau.plan.PlanRefusal planCard(String code, PlanCards cards) {
		tau.plan.PlanStatus s = cards.status();
		if (tau.plan.PlanRefusal.isToken(code) && cards.signInRefused()) code = tau.plan.PlanRefusal.SIGN_IN_REFUSED;
		java.time.Instant resets = null;
		String model = null;
		if (s != null && s.lastRefusal() != null && code.equals(s.lastRefusal().code())) {
			resets = s.lastRefusal().resetsAt();
			model = s.lastRefusal().model();
		}
		if (resets == null && s != null) {
			resets = tau.plan.PlanRefusal.DAILY_LIMIT.equals(code) ? s.dayResetsAt() : s.resetsAt();
		}
		if (model != null) model = tau.plan.IncludedModels.label(tau.plan.IncludedModels.modelOp(model));
		tau.plan.PlanRefusal.Context c = tau.plan.PlanRefusal.Context.of(model, resets, s == null ? null : s.pausedReason(),
			java.time.ZoneId.systemDefault());
		if (s != null) c = c.dailyLimitPercent(s.dailyLimitPercent()).stopped(s.serviceStopped()).named(s.planName());
		return tau.plan.PlanRefusal.of(code, c);
	}

	private JPanel appendPlanCard(tau.plan.PlanRefusal card, PlanCards cards) {
		hideEmptyState();
		JPanel box = new JPanel();
		box.setLayout(new javax.swing.BoxLayout(box, javax.swing.BoxLayout.Y_AXIS));
		box.setOpaque(false);
		box.setName("plan-refusal");
		fillPlanCard(box, card, cards);
		// On a card, as any other refusal in the chat is.
		tau.ui.components.Card surface = new tau.ui.components.Card();
		surface.setLayout(new BorderLayout());
		surface.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 14));
		surface.add(box, BorderLayout.CENTER);
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(BorderFactory.createEmptyBorder(6, 24, 6, 24));
		row.add(surface, BorderLayout.CENTER);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		addNote(row);
		column.revalidate();
		scrollToBottom();
		return box;
	}

	/** Draws {@code card} into {@code box}: the badge, its words, and its next steps. */
	private void fillPlanCard(JPanel box, tau.plan.PlanRefusal card, PlanCards cards) {
		box.removeAll();
		box.putClientProperty("plan-code", card.code());
		// A limit is the plan doing its job, not a fault: calm, never the error colour.
		tau.ui.components.StatusBadge badge = new tau.ui.components.StatusBadge("Included models", "wallet",
			tau.ui.components.Tone.REFUSED);
		badge.setAlignmentX(Component.LEFT_ALIGNMENT);
		box.add(badge);
		SelectableText line = new SelectableText(card.text()).small();
		line.setAlignmentX(Component.LEFT_ALIGNMENT);
		box.add(line);
		JPanel actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 4));
		actions.setOpaque(false);
		actions.setAlignmentX(Component.LEFT_ALIGNMENT);
		boolean first = true;
		for (tau.plan.PlanRefusal.Action a : card.actions()) {
			javax.swing.JButton b = first ? tau.ui.components.Buttons.secondary(card.label(a))
				: tau.ui.components.Buttons.plain(card.label(a));
			b.setName("plan-action-" + a.name());
			if (a == tau.plan.PlanRefusal.Action.RAISE_TODAY) b.addActionListener(e -> raiseToday(box, cards, b));
			else b.addActionListener(e -> cards.act(a));
			actions.add(b);
			first = false;
		}
		box.add(actions);
		box.revalidate();
		box.repaint();
	}

	/** Raises today's limit; once raised, the card's next steps give way to one line saying so. */
	private void raiseToday(JPanel box, PlanCards cards, javax.swing.JButton button) {
		button.setEnabled(false);
		cards.raiseToday().whenComplete((raised, failure) -> SwingUtilities.invokeLater(() -> {
			if (!Boolean.TRUE.equals(raised)) {
				button.setEnabled(true);
				return;
			}
			box.putClientProperty("plan-settled", true);
			box.removeAll();
			SelectableText done = new SelectableText("Today's limit is back to its full amount. Send your message again.")
				.small();
			done.setAlignmentX(Component.LEFT_ALIGNMENT);
			box.add(done);
			box.revalidate();
			box.repaint();
		}));
	}

	public void appendError(String text) {
		hideEmptyState();
		addNote(noticeRow(text, Styles.ERROR, true, true), text);
		column.revalidate();
		scrollToBottom();
	}

	private void scrollToBottom() {
		SwingUtilities.invokeLater(() -> {
			// Hidden, the chat is not laid out, so where its end is isn't known until it shows.
			endWhenShown = !isShowing();
			var bar = scroll.getVerticalScrollBar();
			bar.setValue(bar.getMaximum());
		});
	}

	/** Whether the chat was to be at its end while it was hidden, and goes there as it shows. */
	private boolean endWhenShown;

	// ------------------------------------------------------------------
	// Copy
	// ------------------------------------------------------------------

	/** The whole conversation as plain text, labelled with the sender or app name. */
	public String conversationText() {
		return SessionHistory.plainText(displayed);
	}

	private static boolean hasSelection(JTextComponent ta) {
		return ta != null && ta.getSelectionStart() != ta.getSelectionEnd();
	}

	/**
	 * Right-click menu on a bubble: copy its selection/message, or the whole
	 * conversation; on a reply, read it aloud, or stop the one being read.
	 */
	private void showBubbleMenu(JTextComponent ta, String messageText, boolean user, Component invoker, int x, int y) {
		JPopupMenu menu = new JPopupMenu();
		if (!user) {
			JMenuItem read = new JMenuItem(readAloud.speaking() ? "Stop reading aloud" : "Read aloud");
			boolean stopping = readAloud.speaking();
			read.addActionListener(e -> {
				if (stopping) readAloud.stop();
				else readAloud.readAloud(messageText);
			});
			menu.add(read);
			menu.addSeparator();
		}
		JMenuItem copy = new JMenuItem("Copy message");
		copy.addActionListener(e -> {
			String sel = ta.getSelectedText();
			Clipboard.copy((sel != null && !sel.isEmpty()) ? sel : messageText);
		});
		JMenuItem copyAll = new JMenuItem("Copy conversation");
		copyAll.addActionListener(e -> Clipboard.copy(conversationText()));
		menu.add(copy);
		menu.add(copyAll);
		menu.show(invoker, x, y);
	}

	// ------------------------------------------------------------------
	// Rows
	// ------------------------------------------------------------------

	private Component bubbleRow(String text, boolean user) {
		return bubbleRow(text, user, null, false);
	}

	/**
	 * The act an assistant reply claims that no step of its turn backs up
	 * ({@link ClaimCheck}), else null: the turn is what the transcript shows
	 * between the owner's last message and {@code m}. A reply not in the
	 * transcript's own list (one of the earlier turns a summary stands for) is
	 * not judged, since its turn can't be told.
	 */
	String unbacked(SessionHistory.Message m) {
		if ("user".equals(m.role())) return null;
		int at = -1;
		for (int i = displayed.size() - 1; i >= 0; i--) {
			if (displayed.get(i) == m) {
				at = i;
				break;
			}
		}
		if (at < 0) return null;
		List<SessionHistory.Item> turn = new java.util.ArrayList<>();
		for (int i = at - 1; i >= 0; i--) {
			SessionHistory.Item before = displayed.get(i);
			if (before instanceof SessionHistory.Message p && "user".equals(p.role())) break;
			turn.add(before);
		}
		return ClaimCheck.unbacked(m.text(), turn);
	}

	/**
	 * A message's row: its bubble, or, for a turn the assistant ended without a
	 * reply, a quiet line saying so where the reply would be.
	 *
	 * @param request  the user's side came as an agent request, a scheduled run's
	 *                 or another principal's, not as words typed here
	 * @param unbacked the act the reply claims with no step behind it, which
	 *                 marks it unverified, or null
	 */
	private Component messageRow(String role, String text, String caption, boolean request, String unbacked) {
		boolean user = "user".equals(role);
		if (!user && unbacked != null && !text.isBlank()) return unverified(bubbleRow(text, false, caption, request), unbacked);
		if (user || !text.isBlank()) return bubbleRow(text, user, caption, request);
		JLabel none = Labels.small("No reply");
		none.setToolTipText("The assistant let this pass; what you say next is read together with it");
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(BorderFactory.createEmptyBorder(0, 14, 4, 2));
		row.add(none, BorderLayout.WEST);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		return row;
	}

	/**
	 * A message row; {@code caption} (or null) is a small muted line above the
	 * bubble — where an inbound message came from, what a summary stands for.
	 * A {@code request} on the user's side wears the quiet request bubble.
	 */
	private Component bubbleRow(String text, boolean user, String caption, boolean request) {
		// The assistant writes Markdown; the user's own words are shown as typed.
		Bubble bubble = !user ? Bubble.markdown(text) : request ? Bubble.request(text) : Bubble.plain(text, true);
		bubble.setAvailableWidth(scroll.getViewport().getWidth());

		// The bubble is a dumb display component; the panel owns copy behaviour.
		// "Copy message" copies the source, so Markdown stays Markdown.
		JTextComponent ta = bubble.textComponent();
		trackSelection(bubble);
		MouseAdapter popup = new MouseAdapter() {
			@Override
			public void mousePressed(MouseEvent e) {
				if (e.isPopupTrigger()) showBubbleMenu(ta, text, user, ta, e.getX(), e.getY());
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				if (e.isPopupTrigger()) showBubbleMenu(ta, text, user, ta, e.getX(), e.getY());
			}
		};
		ta.addMouseListener(popup);

		Component content = bubble;
		if (caption != null) {
			JPanel stack = new JPanel();
			stack.setLayout(new javax.swing.BoxLayout(stack, javax.swing.BoxLayout.Y_AXIS));
			stack.setOpaque(false);
			JLabel label = Labels.small(caption);
			float edge = user ? Component.RIGHT_ALIGNMENT : Component.LEFT_ALIGNMENT;
			label.setAlignmentX(edge);
			bubble.setAlignmentX(edge);
			stack.add(label);
			stack.add(bubble);
			content = stack;
		}

		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(BorderFactory.createEmptyBorder(4, 2, 4, 2));
		row.add(content, user ? BorderLayout.EAST : BorderLayout.WEST);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		return row;
	}

	/**
	 * A reply row with a quiet note under it: the reply claims {@code act}
	 * ("sent", "posted"), and no step in its turn did it. The reply is
	 * shown as it is.
	 */
	private Component unverified(Component replyRow, String act) {
		return noted(replyRow, "Unverified: no step in this turn did this.",
			"The reply says \u201c" + act + "\u201d, but no tool the assistant used in this turn succeeded. "
				+ "Check before relying on it.");
	}

	/** A reply row with a quiet note under it: the reply broke off, and this is what had arrived. */
	private Component interrupted(Component replyRow) {
		Component row = noted(replyRow, "Interrupted: the rest of this reply never arrived.",
			"The assistant knows this reply was cut off. Send a message to carry on or to ask again.");
		row.setName(INTERRUPTED_ROW);
		return row;
	}

	/** The name of an interrupted reply's row, for tests. */
	static final String INTERRUPTED_ROW = "interrupted-reply";

	/** {@code replyRow} with a small muted note under it, explained by its tooltip. */
	private static Component noted(Component replyRow, String text, String why) {
		JLabel note = Labels.small(text);
		note.setIcon(tau.ui.components.Lucide.icon("circle-alert", 12, Theme::muted));
		note.setToolTipText(why);
		JPanel row = new JPanel();
		row.setLayout(new javax.swing.BoxLayout(row, javax.swing.BoxLayout.Y_AXIS));
		row.setOpaque(false);
		JPanel noteRow = new JPanel(new BorderLayout());
		noteRow.setOpaque(false);
		noteRow.setBorder(BorderFactory.createEmptyBorder(0, 14, 4, 2));
		noteRow.add(note, BorderLayout.WEST);
		((javax.swing.JComponent) replyRow).setAlignmentX(Component.LEFT_ALIGNMENT);
		noteRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		row.add(replyRow);
		row.add(noteRow);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		return row;
	}

	/** A centred note in a {@link Styles} tone ({@link Styles#MUTED}, {@link Styles#ERROR}). */
	private Component noticeRow(String text, String tone, boolean bold, boolean selectable) {
		Component content;
		if (selectable) {
			// A selectable, wrapping run — an error can be read AND copied
			// (Ctrl/Cmd+C). Transparent and borderless so it reads as a notice, not
			// an input.
			SelectableText ta = new SelectableText(text).tone(tone).small();
			if (bold) ta.bold();
			content = ta;
		} else {
			// Short status line: a centred, wrapping label. Newlines become <br>.
			String body = escapeHtml(text).replace("\n", "<br>");
			JLabel label = Styles.classes(Labels.html(body, 520, SwingConstants.CENTER), bold ? Styles.SMALL_STRONG : Styles.SMALL, tone);
			content = label;
		}
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(BorderFactory.createEmptyBorder(6, 24, 6, 24));
		row.add(content, BorderLayout.CENTER);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		return row;
	}

	private static String escapeHtml(String s) {
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/** The agent on the line, by name, for the composer's hint and the welcome before a first turn (null: none yet). */
	public void setAgentName(String name) {
		String was = agentName;
		agentName = (name == null || name.isBlank()) ? EmptyChatState.DEFAULT_NAME : name.trim();
		headName.setText(agentName);
		emptyState.setAgentName(agentName);
		updateHint();
		if (!agentName.equals(was)) renamed(column); // the steps' "Answered Tau" names it
	}

	/** Puts a starting point in the composer for the person to change or send; nothing is sent. */
	private void startWith(String text) {
		input.setText(text);
		input.setCaretPosition(text.length());
		input.requestFocusInWindow();
	}

	/** Whether the welcome is showing: a chat with nothing in it yet. */
	public boolean welcomes() {
		return emptyState.getParent() == column;
	}

	private void showEmptyState() {
		if (emptyState.getParent() != column) column.add(emptyState);
	}

	private void hideEmptyState() {
		if (emptyState.getParent() == column) column.remove(emptyState);
	}

	/** An assistant-side, collapsed-by-default group of a turn's tool-use steps. */
	private Component activityRow(SessionHistory.Activity a) {
		return leftRow(new ExpandableActivity(a, column::revalidate, ta -> lastSelectedBubble = ta, asks));
	}

	/** A row holding one of the assistant-side chips (tool activity, a compacted fold) at the left. */
	private static Component leftRow(Component chip) {
		JPanel row = new JPanel(new BorderLayout());
		row.setOpaque(false);
		row.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
		row.add(chip, BorderLayout.WEST);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		return row;
	}
}
