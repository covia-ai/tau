package tau.chat;

import static tau.Tau.APP_NAME;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tau.AppConfig;
import tau.Eir;
import tau.Ids;
import tau.Suspension;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AgentAdapter;
import covia.api.Fields;
import covia.exception.JobFailedException;
import covia.grid.Job;
import covia.grid.Status;
import covia.grid.Venue;

/**
 * One conversation with the configured chat agent on a venue.
 *
 * <p>Uses the venue's agent framework directly: the agent is created (or its
 * configuration re-applied) with {@code agent:create} / {@code agent:update},
 * and the leading message is an {@code agent:chat} call that returns the
 * agent's reply and the session id. While that chat is in flight, follow-up
 * messages use {@code agent:message}: they are delivered immediately to the
 * same session's venue queue rather than starting a competing chat job. The
 * session id is echoed on later messages so the agent keeps the conversation
 * history; {@link #reset()} starts a new one.
 *
 * <p>Calls block until the agent replies, however long its turn takes — use
 * from a worker thread, never the Swing event thread. {@link #stopWaiting()} from
 * another thread ends the wait.
 */
public final class ChatSession {

	private static final Logger log = LoggerFactory.getLogger(ChatSession.class);

	private static final String OP_CREATE = "v/ops/agent/create";
	private static final String OP_UPDATE = "v/ops/agent/update";
	private static final String OP_INFO = "v/ops/agent/info";
	private static final String OP_CHAT = "v/ops/agent/chat";
	private static final String OP_MESSAGE = "v/ops/agent/message";
	private static final String OP_RESUME = "v/ops/agent/resume";
	private static final String OP_CANCEL_TURN = "v/ops/agent/cancel-turn";

	/** Time allowed for agent management calls (create/update/info). */
	private static final long ADMIN_TIMEOUT_SECONDS = 30;
	/**
	 * How long one of the assistant's tool calls may run: an hour, the venue's
	 * own ceiling for an authenticated MCP call, not the agent loop's default
	 * five minutes. Delegated work such as a Claude Code turn routinely takes
	 * longer than that, and a call that times out loses its result.
	 */
	public static final long TOOL_CALL_TIMEOUT_MS = 3_600_000L;

	/** The assistant's private memory lives in its scratch namespace. */
	public static final String MEMORY_PATH = "n/memory";
	/** What every one of the owner's assistants knows about them, in the owner's workspace. */
	public static final String SHARED_MEMORY_PATH = "w/memory";
	/** The user's own skills — discoverable, theirs to grow. */
	public static final String USER_SKILLSET = "w/skills";
	static final String MEMORY_OP = "v/ops/memory";
	/**
	 * The bounded, hierarchical read: one call renders a subtree's shape and
	 * sample values within a byte budget, so the assistant sees the structure
	 * before deciding what, if anything, to read exactly. Covia's default tool
	 * pack carries only read and list, so it is granted here outright.
	 */
	public static final String INSPECT_OP = "v/ops/covia/inspect";
	/**
	 * Read-only render of a memory collection. A context entry runs before every
	 * inference, so it is an op declared {@code readOnly}, which Covia runs there
	 * without a warning; {@link #MEMORY_OP} is the read/write tool and is never
	 * pinned.
	 */
	static final String MEMORY_RECALL_OP = "v/ops/memory-recall";
	static final String SKILL_FEEDBACK_OP = "v/ops/tau/report-skill-feedback";
	/**
	 * The harness's conversation-compaction control. Covia offers it only to an
	 * agent that names it (covia#464): without it the context-budget notice at
	 * 90% tells the assistant it has no way to compact, and a long conversation
	 * grows until the model refuses it. With it, the notice asks for a summary
	 * and the venue rebuilds the session's cached prefix around that summary,
	 * with the memory pin, the app context and the skills index refreshed.
	 */
	public static final String COMPACT_TOOL = "compact";
	/** Read-only dynamic product context; deliberately a non-skill load. */
	public static final String CONTEXT_OP = "v/ops/tau/context";
	/** Stable identity for the configured context load. */
	public static final String CONTEXT_LOAD_KEY = "tau-context";

	/** The agent's reply and the session it belongs to. */
	public record Reply(String text, String sessionId) {
	}

	/** A follow-up message accepted into a venue-managed session queue. */
	public record Delivery(String sessionId) {
	}

	private final Venue venue;
	private AppConfig.Chat config;
	private volatile String userName;
	private final boolean configureExisting;
	/** The name the agent goes by, for its record's {@code config.name} (null: leave the record's). */
	private String agentName;
	/** A skill the agent starts with pinned, from the template it was made from (null: none). */
	private String pinnedSkill;
	private ACell createCaps;
	/** How long an agent created here waits for a silent model, in seconds (null: the venue's own limit). */
	private Integer silenceSeconds;
	/** Whether the next {@link #ensureAgent} that creates the agent marks it as made from the private template. */
	private boolean createPrivate;
	/** What Covia warned of when this session created the agent; see {@link #createWarnings}. */
	private List<String> createWarnings = List.of();
	private volatile String sessionId;
	private volatile long sessionGeneration;
	private boolean pendingResume;
	private boolean agentReady;
	/** Eir's repair of the agent, asked when resuming did not cure a fault; see {@link #askEir}. */
	private CompletableFuture<ACell> repair;
	/** Runs once when the agent is first ready; see {@link #whenReady}. */
	private Runnable onReady;
	/** The wait for a reply, or null. Cancelling it ends the wait and leaves the chat job alone. */
	private volatile CompletableFuture<ACell> inFlight;
	/** The chat whose reply {@link #inFlight} waits for, or null. */
	private volatile Asked asked;

	/** When the venue took the latest message sent with {@link #send}, on its clock; 0 before the first. */
	private volatile long askedAt;

	/** A chat job, and the session the venue took its message into. */
	private record Asked(Job job, String sessionId) {
	}

	public ChatSession(Venue venue, AppConfig.Chat config) {
		this(venue, config, null);
	}

	/**
	 * @param venue    in-process client bound to the acting user
	 * @param config   the chat agent's configuration
	 * @param userName the user's display name (e.g. {@code "Mike"}), told to the
	 *                 agent so it addresses them correctly, or null
	 */
	public ChatSession(Venue venue, AppConfig.Chat config, String userName) {
		this(venue, config, userName, true);
	}

	/**
	 * @param configureExisting         whether {@link #ensureAgent()} re-applies
	 *                                  this configuration when the agent exists
	 */
	public ChatSession(Venue venue, AppConfig.Chat config, String userName,
			boolean configureExisting) {
		this.venue = venue;
		this.config = config;
		this.userName = userName;
		this.configureExisting = configureExisting;
	}

	public AppConfig.Chat config() {
		return config;
	}

	/** The in-process client this conversation acts through, bound to the acting user. */
	public Venue venue() {
		return venue;
	}

	/**
	 * The name the agent goes by — what the agents pane, agent info and other
	 * venues show — written to its record as {@code config.name} by the next
	 * {@link #ensureAgent}. Null or blank: the record's own name stands, if any.
	 */
	public synchronized ChatSession named(String agentName) {
		this.agentName = (agentName == null || agentName.isBlank()) ? null : agentName.trim();
		return this;
	}

	/**
	 * Pins {@code skillPath} in the agent's {@code config.loads} as the next
	 * {@link #ensureAgent} writes it: an agent made to specialise starts with
	 * its skill loaded. Like any owner pin it stays; null pins nothing.
	 */
	public synchronized ChatSession pinning(String skillPath) {
		this.pinnedSkill = skillPath;
		return this;
	}

	/**
	 * The caps the next {@link #ensureAgent} gives an agent it creates: what
	 * it may do. Null keeps the default, the owner's own assistant's.
	 * Applying configuration to an existing agent never touches its caps.
	 */
	public synchronized ChatSession withCaps(ACell caps) {
		this.createCaps = caps;
		return this;
	}

	/**
	 * How long an agent the next {@link #ensureAgent} creates waits for a model
	 * that sends nothing ({@link AgentSetup#waiting}). An existing agent keeps
	 * its own: Settings changes those as the owner chooses.
	 */
	public synchronized ChatSession waitingForModel(Integer seconds) {
		this.silenceSeconds = seconds;
		return this;
	}

	/**
	 * Marks the agent the next {@link #ensureAgent} creates as made from the
	 * private template ({@link tau.model.PrivateAgent#MARKER}). Only creation
	 * writes it; whether the agent is still private is read from its record.
	 */
	public synchronized ChatSession asPrivate(boolean made) {
		this.createPrivate = made;
		return this;
	}

	/**
	 * What Covia warned of in the setup of the agent this session created, in
	 * its own words, for whoever made it to read. Empty when it warned of
	 * nothing, or the agent was there already.
	 */
	public synchronized List<String> createWarnings() {
		return createWarnings;
	}

	/** Covia's note that the owner has no skills of their own yet, which it documents as no fault. */
	private static final String NO_OWN_SKILLS = "skillset empty: " + USER_SKILLSET;

	/** What the venue warned of when it answered {@code created}, an agent's creation or update, in its own words. */
	public static List<String> warnings(ACell created) {
		List<String> out = new ArrayList<>();
		AVector<ACell> warnings = RT.ensureVector(RT.getIn(created, Fields.WARNINGS));
		for (long i = 0; warnings != null && i < warnings.count(); i++) {
			String warning = String.valueOf(warnings.get(i));
			if (!NO_OWN_SKILLS.equals(warning)) out.add(warning);
		}
		return List.copyOf(out);
	}

	/**
	 * Re-apply the agent's configuration (e.g. a new model chosen in Settings).
	 *
	 * @return true if it applied now, from the agent's next turn; false if the
	 *         venue refused it, to be tried again with the next message
	 */
	public synchronized boolean reconfigure(AppConfig.Chat config) throws Exception {
		this.config = config;
		this.agentReady = false;
		// What was said of the old configuration says nothing of this one
		this.setupWarnings = null;
		return ensureAgent(true);
	}

	/** The user's display name, or null if unspecified. */
	public String userName() {
		return userName;
	}

	/** The owner goes by {@code name} now, so a later change to the agent's configuration doesn't put the old one back. */
	public void ownerRenamed(String name) {
		userName = name;
	}

	/** Current session id, or null before the first reply / after a reset. */
	public String sessionId() {
		return sessionId;
	}

	/** When the venue took the latest message sent with {@link #send}, on its clock; 0 before the first. */
	public long askedAt() {
		return askedAt;
	}

	/** Forget the current session; the next message starts a new conversation. */
	public void reset() {
		sessionGeneration++;
		sessionId = null;
		pendingResume = false;
	}

	/**
	 * Continue a previous conversation (e.g. reopened on restart). The id is
	 * used on the next message; if the venue no longer knows it, {@link #send}
	 * quietly falls back to a new session.
	 */
	public void resume(String sessionId) {
		sessionGeneration++;
		this.sessionId = sessionId;
		this.pendingResume = (sessionId != null);
	}

	/**
	 * Makes sure the chat agent exists with the configured operation, model
	 * and system prompt. Creates it on first use. For Tau's standard agent
	 * it re-applies configuration on later runs, keeping the parts of it that
	 * were changed since ({@link SetupDefaults}); named agents can instead retain
	 * the configuration already stored in their agent record. Idempotent per
	 * session object.
	 *
	 * @return true if the configuration is in force; false if the agent exists
	 *         but could not be updated — chatting still works on its previous
	 *         configuration and the update is retried on the next call
	 * @throws Exception if the agent does not exist and cannot be created
	 */
	public synchronized boolean ensureAgent() throws Exception {
		return ensureAgent(configureExisting);
	}

	/** See {@link #setupWarnings()}. */
	private volatile List<String> setupWarnings;
	private volatile Consumer<List<String>> warningsListener;

	private boolean ensureAgent(boolean updateExisting) throws Exception {
		if (agentReady) return true;
		ACell info = agentInfo();
		String status = agentStatus(info);
		// A default prompt never overwrites one the owner wrote; an earlier default nobody edited takes the current one.
		AString storedCell = RT.ensureString(RT.getIn(info, Fields.CONFIG, "systemPrompt"));
		String stored = (storedCell == null) ? null : storedCell.toString();
		AString given = RT.ensureString(RT.getIn(info, Fields.CONFIG, SetupDefaults.GIVEN, SetupDefaults.PROMPT));
		// The names a default may have been written under: the app's own for an assistant with no other.
		AString named = RT.ensureString(RT.getIn(info, Fields.CONFIG, "name"));
		String[] names = { agentName, (named == null) ? null : named.toString(), tau.Tau.APP_NAME, config.agentId(),
			SetupDefaults.nameGiven(RT.getIn(info, Fields.CONFIG)) };
		String prompt = (status == null) ? config.systemPrompt()
			: tau.model.Persona.toStore(stored, config.systemPrompt(), (given == null) ? null : given.toString(), names);
		AMap<AString, ACell> agentConfig = AgentSetup.config(config.operation(), config.llmOperation(),
			prompt, userName, agentName, pinnedSkill, configuredLoads(info));
		agentConfig = SetupDefaults.prompted(agentConfig, config.systemPrompt());
		if (createCaps != null) agentConfig = agentConfig.assoc(Fields.CAPS, createCaps);
		if (status == null) agentConfig = AgentSetup.waiting(agentConfig, silenceSeconds);
		if (createPrivate && status == null) agentConfig = tau.model.PrivateAgent.marker(agentConfig);
		AMap<AString, ACell> input = Maps.of(Fields.AGENT_ID, config.agentId(), Fields.CONFIG, agentConfig);
		if (status != null) {
			if (!updateExisting) {
				// Left as configured, except a prompt still equal to an earlier default, which takes the current one.
				if (prompt != null && !prompt.equals(stored) && tau.model.Persona.isDefault(stored, names)
					&& tau.model.Persona.isDefault(prompt, names)) updatePrompt(prompt);
				return ready();
			}
			// Authority is an explicit owner/admin decision. Omit caps from the
			// merge so even a concurrent restriction survives ordinary chat setup.
			// So is a part of Tau's setup that was changed since Tau gave it.
			ACell held = RT.getIn(info, Fields.CONFIG);
			// Instructions that stay as they are aren't written, so an edit made meanwhile stands.
			if (prompt != null && prompt.equals(stored)) agentConfig = agentConfig.dissoc(SetupDefaults.PROMPT);
			input = input.assoc(Fields.CONFIG, tau.model.AgentModel.routed(
				SetupDefaults.keeping(agentConfig.dissoc(Fields.CAPS), held), held, config.llmOperation()));
			// agent:update is a recursive *merge* (vectors replace, maps merge), not
			// a replace: a tools/skillsets/context the owner left alone is re-applied wholesale, but
			// a `loads` pin dropped from this map would linger on existing agents.
			try {
				said(warnings(run(OP_UPDATE, input, ADMIN_TIMEOUT_SECONDS)));
				log.info("Applied configuration to chat agent '{}'", config.agentId());
			} catch (Exception e) {
				// The previous configuration stands for now. Leave agentReady false
				// so the next send() tries again.
				log.warn("Could not apply configuration to agent '{}' (will retry): {}",
					config.agentId(), e.getMessage());
				return false;
			}
			// A failed transition (a bad model op, a missing API key…) leaves the
			// agent SUSPENDED, and a suspended agent refuses every chat until it is
			// resumed. The configuration has just been (re)applied — which is the
			// usual fix — so resume it now rather than leave the chat bricked. One
			// stopped on purpose (by Thor, say) stays stopped.
			if (Suspension.byFault(info)) resume();
		} else {
			createWarnings = warnings(run(OP_CREATE, input, ADMIN_TIMEOUT_SECONDS));
			said(createWarnings);
			log.info("Created chat agent '{}' ({} via {})", config.agentId(), config.operation(), config.llmOperation());
		}
		return ready();
	}

	/**
	 * What the venue said looks wrong with the configuration this session last
	 * created or updated its agent with, in the venue's own words: a model that
	 * may not use tools, a skill set with nothing in it. Empty when it said
	 * nothing; null while this session has neither created nor updated the
	 * agent, so nothing was said either way.
	 */
	public List<String> setupWarnings() {
		return setupWarnings;
	}

	/**
	 * Calls {@code listener} with {@link #setupWarnings()} each time this
	 * session creates or updates its agent, on the thread that did so: it
	 * must not block.
	 */
	public ChatSession onSetupWarnings(Consumer<List<String>> listener) {
		this.warningsListener = listener;
		return this;
	}

	private void said(List<String> warnings) {
		setupWarnings = warnings;
		Consumer<List<String>> l = warningsListener;
		if (l != null) l.accept(warnings);
	}

	/** Replaces only the agent's stored prompt; a failure leaves the old one, tried again next session. */
	private void updatePrompt(String prompt) {
		try {
			run(OP_UPDATE, Maps.of(Fields.AGENT_ID, config.agentId(), Fields.CONFIG, SetupDefaults.instructing(prompt, prompt)),
				ADMIN_TIMEOUT_SECONDS);
			log.info("Brought agent '{}' to the current default prompt", config.agentId());
		} catch (Exception e) {
			log.warn("Could not update agent '{}' prompt (will retry next session): {}", config.agentId(), e.getMessage());
		}
	}

	/** Marks the agent ready, with its configuration in force, and runs the {@link #whenReady} hook. */
	private boolean ready() {
		agentReady = true;
		Runnable hook = onReady;
		if (hook != null) hook.run();
		return true;
	}

	/**
	 * Runs {@code hook} when this session's agent is first ready — on the
	 * first send, since binding a chat submits nothing — and again each time a
	 * changed configuration ({@link #reconfigure}) is in force. It runs on the
	 * sending thread, before the message goes out, so it must not block.
	 */
	public synchronized ChatSession whenReady(Runnable hook) {
		this.onReady = hook;
		return this;
	}

	/** The agent's status (SLEEPING, RUNNING, SUSPENDED, TERMINATED), or null if it doesn't exist. */
	private ACell agentInfo() {
		try {
			// Read-only, so run rather than invoked: an agent not made yet leaves no failed job in the owner's Record.
			return venue.run(OP_INFO, Maps.of(Fields.AGENT_ID, config.agentId())).get(ADMIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		} catch (Exception e) {
			return null;
		}
	}

	private static String agentStatus(ACell info) {
		if (info == null) return null;
		AString status = RT.ensureString(RT.getIn(info, Fields.STATUS));
		return (status != null) ? status.toString() : "";
	}

	@SuppressWarnings("unchecked")
	private static AMap<AString, ACell> configuredLoads(ACell info) {
		ACell loads = RT.getIn(info, Fields.CONFIG, Fields.LOADS);
		return (loads instanceof AMap<?, ?>) ? (AMap<AString, ACell>) loads : null;
	}

	/**
	 * Asks Eir to repair this session's agent, stopped by a fault that resuming
	 * it did not cure: a fault in the harness, not a task that went wrong. Not
	 * again while she is still on it. Best-effort; logged, never thrown.
	 */
	private synchronized void askEir(Exception failure) {
		if (repair != null && !repair.isDone()) return;
		ACell info = agentInfo();
		if (!Suspension.byFault(info)) return;
		AString error = RT.ensureString(RT.getIn(info, Fields.ERROR));
		if (plans(failure, error)) {
			// The plan refused, or its key or service is missing: nothing in the agent to repair.
			log.info("Agent '{}' stopped on a plan failure; not asking Eir", config.agentId());
			return;
		}
		String request = Eir.afterFault(config.agentId(), (error != null) ? error.toString() : failure.getMessage());
		log.warn("Agent '{}' is still stopped by a fault after resuming; asking Eir", config.agentId());
		repair = Eir.ask(venue, request, null).exceptionally(e -> {
			log.warn("Could not ask Eir to repair '{}': {}", config.agentId(), e.toString());
			return null;
		});
	}

	/** Whether a failure is the paid plan's (its codes, its key, its service), from its causes or the agent's error. */
	static boolean plans(Throwable failure, AString agentError) {
		StringBuilder text = new StringBuilder(agentError == null ? "" : agentError.toString());
		for (Throwable t = failure; t != null && text.length() < 8000; t = (t.getCause() == t) ? null : t.getCause()) {
			if (t.getMessage() != null) text.append('\n').append(t.getMessage());
		}
		return tau.plan.PlanRefusal.plans(text.toString());
	}

	/**
	 * Eir's repair of this session's agent, asked when resuming did not cure a
	 * fault; null if none has been asked. It completes with her outcome.
	 */
	public synchronized CompletableFuture<ACell> repair() {
		return repair;
	}

	/** Clears a suspension (SUSPENDED → SLEEPING). Best-effort; logged, never thrown. */
	private void resume() {
		try {
			run(OP_RESUME, Maps.of(Fields.AGENT_ID, config.agentId()), ADMIN_TIMEOUT_SECONDS);
			log.info("Resumed suspended chat agent '{}'", config.agentId());
		} catch (Exception e) {
			log.warn("Could not resume agent '{}': {}", config.agentId(), e.getMessage());
		}
	}

	/**
	 * The chat's agent was suspended on purpose — by Thor, the operator or the
	 * owner — so Tau will not restart it by itself, as it does after a
	 * failed turn. The message is for the owner.
	 */
	public static final class SuspendedException extends Exception {
		private static final long serialVersionUID = 1L;

		SuspendedException(String agent, String reason, Throwable cause) {
			super(agent + " has been stopped on purpose" + ((reason != null) ? " (“" + reason + "”)" : "")
				+ ", so " + APP_NAME + " won't restart it by itself. If Thor stopped it, his request in your Inbox says why"
				+ " and lets you resume it.", cause);
		}
	}

	private String displayName() {
		return (agentName != null) ? agentName : config.agentId();
	}

	/** The name the owner knows the agent by: the one this chat gave it, else the one on its record, else its id. */
	private String shownName(ACell info) {
		if (agentName != null) return agentName;
		AString recorded = RT.ensureString(RT.getIn(info, Fields.CONFIG, Fields.NAME));
		return (recorded == null || recorded.toString().isBlank()) ? config.agentId() : recorded.toString();
	}

	/** Whether {@code e} is the venue refusing work because the agent is suspended, by Covia's code for it. */
	static boolean isSuspended(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof JobFailedException failure
					&& AgentAdapter.SUSPENDED_CODE.equals(failure.getErrorCode())) return true;
			if (t.getCause() == t) break;
		}
		return false;
	}

	/**
	 * Stops waiting for the reply in flight: the blocked {@link #send} throws
	 * {@link CancellationException} and the session is kept. The chat job runs
	 * on, since cancelling it would stop the agent's turn, so whatever the turn
	 * finishes still lands in the session, where the live watcher shows it.
	 *
	 * @return true if a reply was being waited for
	 */
	public boolean stopWaiting() {
		CompletableFuture<ACell> reply = inFlight;
		return reply != null && reply.cancel(false);
	}

	/**
	 * The wait for a reply that ended because the venue cancelled the chat,
	 * unlike one ended by {@link #stopWaiting()}, whose turn runs on.
	 */
	public static final class StoppedException extends CancellationException {
		private static final long serialVersionUID = 1L;

		StoppedException() {
			super("The chat was cancelled");
		}
	}

	/**
	 * Stops the reply: the turn this conversation is in, and the message being
	 * waited on, which leaves the queue when the agent has not taken it yet.
	 * The agent is not suspended, and carries on with its other
	 * conversations and with messages still queued in this one. A
	 * {@link #send} in flight throws {@link StoppedException}.
	 *
	 * @return false when there was nothing to stop
	 */
	public boolean stopReply() throws Exception {
		String sid = sessionId;
		if (sid == null) return false;
		Asked chat = asked;
		boolean stopped = cancelTurn(venue, config.agentId(), sid, null, LiveTurn.STOP_REASON);
		// Another conversation's chat may still be waited for here, left for this one: it runs on
		if (chat != null && sid.equals(chat.sessionId()) && !chat.job().isFinished()) {
			venue.cancelJob(chat.job().getID());
			stopped = true;
		}
		return stopped;
	}

	/**
	 * Stops one running tool call of the turn this conversation is in, by the
	 * model's id for the call. The turn carries on without its result.
	 *
	 * @return false when the call is not running
	 */
	public boolean stopStep(String toolCallId) throws Exception {
		String sid = sessionId;
		return sid != null && toolCallId != null
			&& cancelTurn(venue, config.agentId(), sid, toolCallId, LiveTurn.STOP_REASON);
	}

	/**
	 * Stops the turn an agent is in for one session, or with
	 * {@code toolCallId} that call alone, by the venue's own
	 * {@code agent:cancelTurn}.
	 *
	 * @return false when there was nothing to stop
	 */
	public static boolean cancelTurn(Venue venue, String agentId, String sessionId, String toolCallId, String reason)
			throws Exception {
		AMap<AString, ACell> input = Maps.of(Fields.AGENT_ID, agentId, Fields.SESSION_ID, sessionId, Fields.REASON, reason);
		if (toolCallId != null) input = input.assoc(Fields.TOOL_CALL_ID, Strings.create(toolCallId));
		Job job = venue.invoke(OP_CANCEL_TURN, input).get(ADMIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		try {
			return CVMBool.TRUE.equals(
				RT.getIn(job.future().get(ADMIN_TIMEOUT_SECONDS, TimeUnit.SECONDS), Fields.CANCELLED));
		} catch (ExecutionException e) {
			throw unwrap(e);
		}
	}

	/** Sends one user message and waits for the agent's reply. */
	public Reply send(String message) throws Exception {
		return send(message, ignored -> {
		});
	}

	/**
	 * Sends one user message and waits for the agent's reply.
	 *
	 * @param accepted called as soon as the venue has accepted the chat and
	 *                 assigned its session id, before model work completes
	 */
	public Reply send(String message, Consumer<String> accepted) throws Exception {
		return send(Strings.create(message), accepted);
	}

	/**
	 * Sends one user message — text, or a structured {@code {text, via}} message
	 * that says where it came from — and waits for the agent's reply.
	 *
	 * @param accepted called as soon as the venue has accepted the chat and
	 *                 assigned its session id, before model work completes
	 */
	public Reply send(ACell message, Consumer<String> accepted) throws Exception {
		ensureAgent();
		try {
			Reply reply = sendOnce(message, accepted);
			pendingResume = false;
			return reply;
		} catch (Exception e) {
			// Suspended by an earlier failed turn (e.g. before a key was fixed in
			// Settings): resume and try this message once more, same session.
			// Stopped on purpose: say so, and leave it to whoever stopped it.
			if (isSuspended(e)) {
				ACell info = agentInfo();
				if (Suspension.deliberate(info)) throw new SuspendedException(shownName(info), Suspension.reason(info), e);
				log.warn("Agent is suspended ({}); resuming and retrying", e.getMessage());
				resume();
				try {
					Reply reply = sendOnce(message, accepted);
					pendingResume = false;
					return reply;
				} catch (Exception again) {
					askEir(again);
					throw again;
				}
			}
			// A resumed session the venue no longer knows: drop it and retry once.
			// Only for that error — a model or key failure must not mint a fresh
			// (orphan) session and fail again in it.
			if (pendingResume && isUnknownSession(e)) {
				log.warn("Could not continue the previous conversation ({}); starting a new one",
					e.getMessage());
				pendingResume = false;
				sessionId = null;
				return sendOnce(message, accepted);
			}
			throw e;
		}
	}

	/**
	 * Delivers a follow-up immediately to an existing session's venue queue.
	 * This does not wait for, or manufacture, a reply; the live session watcher
	 * observes the cycle(s) the venue subsequently runs.
	 */
	public Delivery enqueue(String message, String targetSessionId) throws Exception {
		return enqueue(Strings.create(message), targetSessionId);
	}

	/** As {@link #enqueue(String, String)}, for a structured {@code {text, via}} message too. */
	public Delivery enqueue(ACell message, String targetSessionId) throws Exception {
		if (targetSessionId == null || targetSessionId.isBlank()) {
			throw new IllegalStateException("Cannot queue a message before the venue assigns a session");
		}
		ensureAgent();
		ACell result = run(OP_MESSAGE, Maps.of(
			Fields.AGENT_ID, config.agentId(),
			Fields.SESSION_ID, Strings.create(targetSessionId),
			Fields.MESSAGE, message), ADMIN_TIMEOUT_SECONDS);
		String deliveredSid = Ids.text(RT.getIn(result, Fields.SESSION_ID));
		if (deliveredSid == null) {
			throw new IllegalStateException("The venue accepted a queued message without a session id");
		}
		return new Delivery(deliveredSid);
	}

	/**
	 * Recognises the agent adapter's optional unknown-session code. Missing or
	 * unfamiliar codes are ordinary failures; their wording must not cause us
	 * to replace the saved session.
	 */
	static boolean isUnknownSession(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof JobFailedException failure
					&& AgentAdapter.UNKNOWN_SESSION_CODE.equals(failure.getErrorCode())) return true;
			if (t.getCause() == t) break;
		}
		return false;
	}

	private Reply sendOnce(ACell message, Consumer<String> accepted) throws Exception {
		AMap<AString, ACell> input = Maps.of(Fields.AGENT_ID, config.agentId(), Fields.MESSAGE, message);
		long generation = sessionGeneration;
		String sid = sessionId;
		if (sid != null) input = input.assoc(Fields.SESSION_ID, Strings.create(sid));

		Job job = venue.invoke(OP_CHAT, input).get(ADMIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		CompletableFuture<ACell> reply = job.future().copy();
		String acceptedSid = Ids.text(RT.getIn(job.getData(), Fields.SESSION_ID));
		asked = new Asked(job, acceptedSid);
		askedAt = Job.idTime(job.getID());
		inFlight = reply;
		if (acceptedSid != null) {
			if (sessionGeneration == generation) sessionId = acceptedSid;
			if (accepted != null) accepted.accept(acceptedSid);
		}

		ACell result;
		try {
			result = awaitReply(job, reply);
		} finally {
			if (inFlight == reply) {
				inFlight = null;
				asked = null;
			}
		}
		String newSid = Ids.text(RT.getIn(result, Fields.SESSION_ID));
		String returnedSid = (newSid != null) ? newSid : sid;
		// A user may enter Home while this call is in flight. The completed old
		// turn remains valid history, but must not rebind the fresh composer.
		if (newSid != null && sessionGeneration == generation) sessionId = returnedSid;
		return new Reply(render(RT.getIn(result, Fields.RESPONSE)), returnedSid);
	}

	/**
	 * Waits for the agent's reply to a chat job. Deliberately no deadline: a
	 * turn takes as long as its model and tool calls take, each of which the
	 * venue bounds itself, and cutting it off from here would cancel the job and
	 * lose the whole turn. The user ends a wait through
	 * {@link #stopWaiting()}, whose {@link CancellationException} this throws,
	 * or the turn itself through {@link #stopReply()}.
	 */
	private static ACell awaitReply(Job job, CompletableFuture<ACell> reply) throws Exception {
		try {
			return reply.get();
		} catch (ExecutionException e) {
			// A cancelled job carries no error message, so name what happened.
			if (Status.CANCELLED.equals(job.getStatus())) {
				throw new StoppedException();
			}
			throw unwrap(e);
		}
	}

	/**
	 * Invokes an agent management operation and waits for its result. A failed
	 * job surfaces as its underlying exception; a timeout cancels the job.
	 */
	private ACell run(String operation, ACell input, long timeoutSeconds) throws Exception {
		Job job = venue.invoke(operation, input).get(ADMIN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
		return await(job, operation, timeoutSeconds);
	}

	private ACell await(Job job, String operation, long timeoutSeconds) throws Exception {
		try {
			return job.future().get(timeoutSeconds, TimeUnit.SECONDS);
		} catch (ExecutionException e) {
			throw unwrap(e);
		} catch (TimeoutException e) {
			try {
				venue.cancelJob(job.getID());
			} catch (Exception ignored) {
				// best effort — the job may already have finished
			}
			throw new TimeoutException("No reply from " + operation + " within " + timeoutSeconds + "s");
		}
	}

	private static Exception unwrap(ExecutionException e) {
		Throwable cause = (e.getCause() != null) ? e.getCause() : e;
		return (cause instanceof Exception ex) ? ex : new RuntimeException(cause);
	}

	/** Renders an agent response for display: strings verbatim, anything else as JSON. */
	public static String render(ACell response) {
		if (response == null) return "";
		if (response instanceof AString s) return s.toString();
		return JSON.toStringPretty(response);
	}
}
