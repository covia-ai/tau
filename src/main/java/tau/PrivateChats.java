package tau;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import convex.core.data.ACell;
import convex.core.data.ACountable;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.MapEntry;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.adapter.agent.ContextAssembler;
import covia.adapter.agent.GoalTreeContext;
import covia.api.Fields;
import covia.venue.AgentEvents;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/**
 * Which of an agent's chats have used the owner's private data
 * (docs/SKILLS.md, "Reading the web"). A chat (a session) is private once,
 * in it, the agent runs an operation that reads the owner's files or drives,
 * the vault, a connected platform or MCP server, memory or its notes, the
 * Inbox, rooms or another agent's work, or once someone other than the owner
 * hands it work. What the owner types never counts. It stays private for good.
 * A chat whose agent has pinned the owner's data (memory that holds anything,
 * a private path, text written in) is private from its first turn, since the
 * venue delivers what is pinned into every turn without a tool call.
 *
 * <p>Two records say so, and either is enough. The chat's own conversation,
 * as the venue keeps it, holds every tool call of every finished turn and
 * survives a restart; what a finished subgoal ran is in the agent's
 * {@link Timeline}. The venue's live agent events add the calls of the
 * turn running now, as each starts, before the model sees its result. A tool
 * name that maps to no known operation counts as private, so a call that
 * can't be classified never leaves a chat clean.</p>
 *
 * <p>A task handed over by an agent starts as private as the chat that
 * handed it over, followed back through any chain of hand-overs: the task
 * is the request's job, which keeps the requester's agent and chat until it
 * ends. A task the owner set (a schedule they wrote, a request they made)
 * starts clean. One whose hand-over can't be read counts as private.</p>
 */
final class PrivateChats {

	/** Chats the live events have shown private: owner, agent and session (or task). */
	private final Set<String> live = ConcurrentHashMap.newKeySet();
	/** Each catalogued operation's tool name to its path, by owner (bridged tools are per owner). */
	private final Map<String, Map<String, String>> toolNames = new ConcurrentHashMap<>();
	/** When each owner's catalogue was last read, so a name that maps to nothing doesn't reread it every call. */
	private final Map<String, Long> read = new ConcurrentHashMap<>();
	/** The least time between two readings of one owner's catalogue. */
	static final long REREAD_MILLIS = 2_000;
	private final Engine engine;
	private final AutoCloseable subscription;

	PrivateChats(Engine engine) {
		this.engine = engine;
		this.subscription = engine.agentEvents().subscribe(this::apply);
	}

	void close() {
		try {
			subscription.close();
		} catch (Exception e) {
			// nothing left to stop
		}
	}

	/** The key of one chat. */
	static String key(String owner, String agentId, String chat) {
		return owner + "|" + agentId + "|" + chat;
	}

	/** Applies one live event: a tool call starting in a chat marks it private if the call reads private data. */
	void apply(AgentEvents.Event event) {
		if (!AgentEvents.TOOL_START.equals(event.type())) return;
		String chat = chatOf(RT.getIn(event.data(), Fields.SESSION_ID), RT.getIn(event.data(), Fields.JOB_ID));
		if (chat == null || event.ownerDID() == null || event.agentId() == null) return;
		String k = key(event.ownerDID().toString(), event.agentId().toString(), chat);
		if (live.contains(k)) return;
		String name = str(RT.getIn(event.data(), "name"));
		ACell input = Timeline.arguments(RT.getIn(event.data(), "detail", "input"));
		try {
			// The venue names the operation a call runs; one it names none for is a step of its own, told by name.
			String ran = str(RT.getIn(event.data(), Fields.OPERATION));
			boolean priv = (ran != null)
				? privateOperation(ran, "invoke_tool".equals(name) ? Timeline.arguments(RT.getIn(input, "input")) : input)
				: readsPrivate(event.ownerDID().toString(), name, input, null);
			if (priv) live.add(k);
		} catch (RuntimeException e) {
			live.add(k); // a call that can't be classified never leaves a chat clean
		}
	}

	/** How far back a chain of hand-overs is followed before it counts as private. */
	static final int MAX_HANDOVERS = 6;

	/**
	 * Whether the task {@code taskId} was handed over from a chat that had
	 * used private data, or from one Tau can't read. The answer is kept for
	 * {@code key}, the task's own chat, once it is private.
	 */
	boolean handedOverPrivate(Blob taskId, String key) {
		if (key != null && live.contains(key)) return true;
		boolean priv = handedOver(taskId, 0);
		if (priv && key != null) live.add(key);
		return priv;
	}

	private boolean handedOver(Blob taskId, int depth) {
		if (depth >= MAX_HANDOVERS) return true;
		RequestContext from;
		try {
			covia.grid.Job request = engine.jobs().getJob(taskId);
			if (request == null) return true;
			from = engine.jobs().callerContext(request);
		} catch (RuntimeException e) {
			return true; // a hand-over that can't be read never leaves a task clean
		}
		AString agent = from.getAgentId();
		AString owner = from.getUserDID();
		if (agent == null) return false; // set by a person, not handed over by an agent
		if (owner == null) return true;
		RequestContext.ExecutionScope scope = from.getExecutionScope();
		String chat = chatOf(from);
		if (chat == null) return true;
		if (isPrivate(owner.toString(), agent.toString(), (scope == null) ? null : scope.sessionId(), chat)) return true;
		Blob earlier = (scope == null) ? null : scope.taskId();
		return earlier != null && handedOver(earlier, depth + 1);
	}

	/** The chat a call runs in: its session, else the task it works on; null for neither. */
	static String chatOf(ACell sessionId, ACell taskId) {
		if (sessionId instanceof Blob b) return b.toHexString();
		if (sessionId instanceof AString s) return s.toString();
		if (taskId instanceof Blob b) return "task:" + b.toHexString();
		if (taskId instanceof AString s) return "task:" + s;
		return null;
	}

	/** The chat {@code ctx} runs in, as {@link #chatOf}. */
	static String chatOf(RequestContext ctx) {
		RequestContext.ExecutionScope scope = ctx.getExecutionScope();
		return (scope == null) ? null : chatOf(scope.sessionId(), scope.taskId());
	}

	/**
	 * Whether {@code owner}'s agent's chat has used private data, by either
	 * record, or starts with it: memory or other context pinned to the agent
	 * that holds the owner's data enters every turn ({@link #pinnedPrivate}).
	 */
	boolean isPrivate(String owner, String agentId, ACell sessionId, String chat) {
		String k = key(owner, agentId, chat);
		if (live.contains(k)) return true;
		if (pinnedPrivate(owner, agentId)) {
			live.add(k); // it has been in the conversation: forgetting it later leaves the chat private
			return true;
		}
		ACell session = session(owner, agentId, sessionId);
		if (session == null) return false;
		String id = hex(sessionId);
		Timeline timeline = new Timeline(EmbeddedVenue.agentRecord(engine, owner, agentId));
		return transcriptPrivate(owner, session, turn -> timeline.entryOf(id, turn));
	}

	/**
	 * Whether what {@code owner}'s agent has pinned, which the venue puts into
	 * every turn without a tool call, brings the owner's data with it: each
	 * {@code config.context} entry and each {@code config.loads} entry. Tau's
	 * own defaults bring none while they are empty or public: a memory recall
	 * counts once its list holds anything, the Tau context load never, a skill
	 * or path only when it is not public. Anything else pinned counts, and so
	 * does a pin in a shape Tau can't read. An agent with no record pins nothing.
	 */
	boolean pinnedPrivate(String owner, String agentId) {
		try {
			ACell record = EmbeddedVenue.agentRecord(engine, owner, agentId);
			ACell config = RT.getIn(record, Fields.CONFIG);
			if (config == null) return false;
			Predicate<String> held = path -> memoryHeld(owner, agentId, path);
			ACell context = RT.getIn(config, "context");
			if (context instanceof AVector<?> entries) {
				for (long i = 0; i < entries.count(); i++) {
					if (declaresPrivate((ACell) entries.get(i), held)) return true;
				}
			} else if (context != null) {
				return true;
			}
			ACell loads = RT.getIn(config, Fields.LOADS);
			if (loads instanceof AMap<?, ?> m) {
				for (long i = 0; i < m.count(); i++) {
					MapEntry<?, ?> e = m.entryAt(i);
					if (loadPrivate(e.getKey().toString(), (ACell) e.getValue(), held)) return true;
				}
			} else if (loads != null) {
				return true;
			}
			return false;
		} catch (RuntimeException e) {
			return true; // a pin that can't be read never leaves a chat clean
		}
	}

	/** Whether one {@code config.loads} entry, under its key, brings the owner's data. */
	static boolean loadPrivate(String key, ACell spec, Predicate<String> held) {
		if (CVMBool.TRUE.equals(RT.getIn(spec, "skill"))) return !publicPath(key);
		for (String source : new String[] { "op", "ref", "text", "job" }) {
			if (RT.getIn(spec, source) != null) return declaresPrivate(spec, held);
		}
		return !publicPath(key); // the key itself is the reference
	}

	/**
	 * Whether one pinned declaration, in Covia's context entry grammar (a
	 * reference or text, or a map naming an {@code op}, {@code ref},
	 * {@code text} or {@code job}), brings the owner's data. {@code held}
	 * says whether a memory list at a path holds anything.
	 */
	static boolean declaresPrivate(ACell entry, Predicate<String> held) {
		if (entry instanceof AString s) return !publicPath(s.toString()); // a private path, or text written in
		if (!(entry instanceof AMap<?, ?>)) return true;
		String op = str(RT.getIn(entry, "op"));
		if (op != null) {
			if (!op.contains("/") && op.indexOf(':') > 0) op = "v/ops/" + op.replace(':', '/');
			ACell input = RT.getIn(entry, "input");
			if (MEMORY_RECALL_OP.equals(op)) {
				String path = str(RT.getIn(input, "path"));
				return held.test((path != null) ? path : DEFAULT_MEMORY_PATH);
			}
			if (ChatSession.CONTEXT_OP.equals(op)) return false; // Tau's own: the model, the owner's name, the product
			return privateOperation(op, input);
		}
		String ref = str(RT.getIn(entry, "ref"));
		if (ref != null) return !publicPath(ref);
		return true; // text written in, another job's output, or a form Tau can't place
	}

	/** The read-only memory operation that pins a memory list, and the list it reads when given none. */
	static final String MEMORY_RECALL_OP = "v/ops/memory-recall", DEFAULT_MEMORY_PATH = "w/memory";

	/** Whether the memory list at {@code path}, as {@code owner}'s agent reads it, holds anything. */
	boolean memoryHeld(String owner, String agentId, String path) {
		try {
			RequestContext as = RequestContext.of(Strings.create(owner)).withAgentId(Strings.create(agentId));
			ACell value = engine.resolvePath(Strings.create(path), as);
			if (value == null) return false;
			return !(value instanceof ACountable<?> c) || c.count() > 0;
		} catch (Exception e) {
			return true; // a list that can't be read counts as holding something
		}
	}

	/**
	 * Whether no one is at the window for this chat: a task (a schedule's run,
	 * or work another principal handed over), or a chat whose latest message
	 * came as a request, from a schedule ({@link #scheduled}), or from
	 * someone other than the owner.
	 */
	boolean unattended(String owner, String agentId, RequestContext ctx) {
		RequestContext.ExecutionScope scope = ctx.getExecutionScope();
		if (scope == null || scope.sessionId() == null || scope.taskId() != null) return true;
		ACell session = session(owner, agentId, scope.sessionId());
		AVector<ACell> conversation = conversation(session);
		if (conversation == null) return false;
		for (long i = conversation.count() - 1; i >= 0; i--) {
			ACell turn = conversation.get(i);
			if (!"user".equals(str(RT.getIn(turn, "role")))) continue;
			String source = str(RT.getIn(turn, "source"));
			if ("toolOutcome".equals(source)) continue;
			if ("request".equals(source)) return true;
			if (scheduled(turn)) return true;
			String caller = str(RT.getIn(turn, Fields.CALLER));
			return caller != null && !caller.equals(owner);
		}
		return false;
	}

	/**
	 * Whether a user turn was delivered by a schedule firing: the route Covia
	 * records on it names the scheduler ({@code via: "scheduler"}), where a
	 * message the owner typed has a direct route. A schedule the owner wrote
	 * runs as the owner, so its source and caller alone look like typing.
	 */
	static boolean scheduled(ACell turn) {
		if (!(RT.getIn(turn, "route") instanceof AVector<?> route)) return false;
		for (long i = 0; i < route.count(); i++) {
			if ("scheduler".equals(str(RT.getIn((ACell) route.get(i), "via")))) return true;
		}
		return false;
	}

	/** The session record of {@code owner}'s agent, or null. */
	ACell session(String owner, String agentId, ACell sessionId) {
		return session(engine, owner, agentId, sessionId);
	}

	/** As {@link #session(String, String, ACell)}, on {@code engine}. */
	static ACell session(Engine engine, String owner, String agentId, ACell sessionId) {
		if (sessionId == null) return null;
		ACell record = EmbeddedVenue.agentRecord(engine, owner, agentId);
		if (!(RT.getIn(record, "sessions") instanceof AMap<?, ?> sessions)) return null;
		String want = hex(sessionId);
		for (long i = 0; i < sessions.count(); i++) {
			MapEntry<?, ?> e = sessions.entryAt(i);
			if (want.equals(hex((ACell) e.getKey()))) return (ACell) e.getValue();
		}
		return null;
	}

	/** A session's id without the {@code 0x} it may carry as text. */
	private static String hex(ACell sessionId) {
		String id = Ids.text(sessionId);
		return (id != null && id.startsWith("0x")) ? id.substring(2) : id;
	}

	/** As {@link #transcriptPrivate(String, ACell, UnaryOperator)}, by the conversation alone. */
	boolean transcriptPrivate(String owner, ACell session) {
		return transcriptPrivate(owner, session, turn -> null);
	}

	/**
	 * Whether a chat's conversation, as kept, shows private data used in it.
	 * {@code ended} gives the timeline's entry of the turn that a part of the
	 * conversation belongs to, or null while it has none.
	 */
	boolean transcriptPrivate(String owner, ACell session, UnaryOperator<ACell> ended) {
		AVector<ACell> conversation = conversation(session);
		if (conversation == null) return false;
		Map<String, String> index = toolIndex(session);
		for (long i = 0; i < conversation.count(); i++) {
			ACell turn = conversation.get(i);
			String role = str(RT.getIn(turn, "role"));
			if ("user".equals(role)) {
				// Work handed over by anyone but the owner, and outcomes of tracked calls, came from elsewhere.
				if ("toolOutcome".equals(str(RT.getIn(turn, "source")))) return true;
				String caller = str(RT.getIn(turn, Fields.CALLER));
				if (caller != null && !caller.equals(owner)) return true;
				continue;
			}
			if ("tool".equals(role)) {
				if (deliveredPrivate(turn)) return true;
				if ("subgoal".equals(str(RT.getIn(turn, "name"))) && subgoalPrivate(turn, ended.apply(turn))) return true;
				continue;
			}
			if (!"assistant".equals(role)) continue;
			if (!(RT.getIn(turn, "toolCalls") instanceof AVector<?> calls)) continue;
			for (long j = 0; j < calls.count(); j++) {
				ACell call = (ACell) calls.get(j);
				if (readsPrivate(owner, str(RT.getIn(call, "name")), Timeline.arguments(RT.getIn(call, "arguments")), index)) return true;
			}
		}
		return false;
	}

	/**
	 * Whether the finished subgoal whose result is {@code turn} used private
	 * data, or may have. The conversation keeps only its status and result;
	 * what it ran is in {@code ended}, the timeline's entry of the turn it was
	 * part of. It counts as private unless that shows every call it made and
	 * none that read private data, so it counts until its turn has ended.
	 */
	private static boolean subgoalPrivate(ACell turn, ACell ended) {
		ACell id = RT.getIn(turn, "id");
		boolean found = false;
		for (ACell modelCall : Timeline.modelCalls(ended)) {
			for (Timeline.Call call : Timeline.calls(modelCall)) {
				if (!"subgoal".equals(call.name())) continue;
				if (endedCallPrivate(call)) return true;
				found |= id != null && id.equals(RT.getIn(call.record(), "id"));
			}
		}
		return !found;
	}

	/** Whether a call the timeline holds read private data, or may have: the venue's record of it must show that it didn't. */
	private static boolean endedCallPrivate(Timeline.Call call) {
		String name = call.name(), ran = call.operation();
		if (call.record() == null || name == null) return true;
		if (ran == null) {
			// The venue names no operation for a step of its own, nor for one the model called by its address
			if ("subgoal".equals(name)) return call.input() == null || loadsPrivate(call.input()) || framePrivate(call.frame());
			if (VENUE_STEPS.contains(name)) return false;
			if (!name.contains("/")) return !"context_load".equals(name) || privatePaths(call.input());
			ran = name;
		}
		return call.input() == null || privateOperation(ran, call.input());
	}

	/** Whether a finished subgoal was shown private data or read some, by the timeline's {@code frame} of it. */
	private static boolean framePrivate(ACell frame) {
		if (!(RT.getIn(frame, Fields.INFERENCES) instanceof AVector) || shownPrivate(frame, Fields.CONTEXT)) return true;
		for (ACell modelCall : Timeline.modelCalls(frame)) {
			if (shownPrivate(modelCall, Fields.SENT)) return true;
			for (Timeline.Call call : Timeline.calls(modelCall)) if (endedCallPrivate(call)) return true;
		}
		return false;
	}

	/** Whether the messages under {@code key} brought the model private data without a call of its own. */
	private static boolean shownPrivate(ACell from, AString key) {
		for (ACell message : Timeline.list(from, key)) {
			if (!"tool".equals(str(RT.getIn(message, "role")))) continue;
			// The outcome of a call the venue tracked came from elsewhere, as it does in a conversation
			if (deliveredPrivate(message) || ContextAssembler.TOOL_CALL_OUTCOME_TOOL.equals(str(RT.getIn(message, "name")))) return true;
		}
		return false;
	}

	/**
	 * Whether a context delivery the venue recorded in the conversation (its
	 * pinned context, or the loads it carries) brought the owner's data: an
	 * item with content, judged by where it came from as {@link #declaresPrivate}
	 * judges a pin. So memory seen once keeps the chat private across a
	 * restart, even after it is forgotten.
	 */
	static boolean deliveredPrivate(ACell turn) {
		String name = str(RT.getIn(turn, "name"));
		ACell items = RT.getIn(turn, "structuredContent");
		if (ContextAssembler.PINNED_CONTEXT_TOOL.equals(name)) {
			if (!(items instanceof AVector<?> v)) return items != null;
			for (long i = 0; i < v.count(); i++) {
				ACell item = (ACell) v.get(i);
				if (itemPrivate(item, str(RT.getIn(item, "id")))) return true;
			}
			return false;
		}
		if (ContextAssembler.LOADED_CONTEXT_TOOL.equals(name)) {
			if (!(items instanceof AMap<?, ?> m)) return items != null;
			for (long i = 0; i < m.count(); i++) {
				MapEntry<?, ?> e = m.entryAt(i);
				String key = e.getKey().toString();
				if (e.getValue() instanceof AVector<?> v) {
					for (long j = 0; j < v.count(); j++) if (itemPrivate((ACell) v.get(j), key)) return true;
				} else if (itemPrivate((ACell) e.getValue(), key)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Whether one delivered item carries the owner's data; {@code key} stands for its source when it names none. */
	private static boolean itemPrivate(ACell item, String key) {
		if (RT.getIn(item, "content") == null) return false; // absent or unavailable: nothing delivered
		boolean named = RT.getIn(item, "op") != null || RT.getIn(item, "ref") != null || RT.getIn(item, "source") != null;
		if (!named && key != null && item instanceof AMap<?, ?> m) {
			@SuppressWarnings("unchecked")
			AMap<AString, ACell> map = (AMap<AString, ACell>) m;
			item = map.assoc(Strings.create("ref"), Strings.create(key));
		}
		return declaresPrivate(item, path -> true);
	}

	/**
	 * Whether a tool call reads private data: seen through {@code invoke_tool}
	 * to the tool it runs; the harness's own tools never do, except a context
	 * load of a private path and a subgoal given one to start with.
	 */
	boolean readsPrivate(String owner, String name, ACell input, Map<String, String> index) {
		if (name == null) return false;
		if ("invoke_tool".equals(name)) {
			String target = str(RT.getIn(input, "name"));
			if (target == null) return false;
			return readsPrivate(owner, target, Timeline.arguments(RT.getIn(input, "input")), index);
		}
		if ("context_load".equals(name)) return privatePaths(input);
		if ("subgoal".equals(name)) return loadsPrivate(input);
		if (VENUE_STEPS.contains(name)) return false;
		String op = name.contains("/") ? name : null;
		if (op == null && index != null) op = index.get(name);
		if (op == null) op = toolOperation(owner, name);
		if (op == null) return !AbstractLLMAdapter.allHarnessToolNames().contains(name);
		return privateOperation(op, input);
	}

	/** Whether a subgoal's {@code input} names a path to load for it that is not public. */
	static boolean loadsPrivate(ACell input) {
		ACell loads = RT.getIn(input, Fields.LOADS);
		if (!(loads instanceof AMap<?, ?> paths)) return loads != null;
		for (long i = 0; i < paths.count(); i++) {
			if (!publicPath(paths.entryAt(i).getKey().toString())) return true;
		}
		return false;
	}

	/** Steps the venue or the harness takes itself, which read nothing of the owner's for the model. */
	static final Set<String> VENUE_STEPS = Set.of("pinned_context", "skill_load", "context_unload", "more_tools",
		"compact", "complete_task", "fail_task", "park_task", "subgoal", "complete", "fail", "tool_load");

	/** Adapters whose every operation reads the owner's data or brings back an outside party's. */
	static final Set<String> PRIVATE_ADAPTERS = Set.of("file", "dlfs", "vault", "memory", "memory-recall", "archive",
		"room", "http", "mcp", "oauth", "moltbook", "claudecode", "a2a", "remoteagent", "grid", "telegram", "discord",
		"slack", "whatsapp", "treasury");

	/**
	 * Operations that bring nothing of the owner's back to the model: pure
	 * functions of their input, steps that only write or tidy up, speech out
	 * and model calls. As {@code adapter} (all its operations) or
	 * {@code adapter/operation}. Any operation not here and not decided above
	 * counts as private, and one here still counts when its input names a
	 * path that is not public ({@link #namesPrivatePath}).
	 */
	static final Set<String> SAFE_OPERATIONS = Set.of("schema", "json", "jvm", "langchain", "llmagent/chat",
		"skills/list", "skills/parse", "skills/read", "speech/say", "speech/speak", "speech/engines", "speech/prepare",
		"speech/skill", "documents/skill", "sql/skill", "sonnylabs/skill", "crypto/hash", "crypto/verify",
		"crypto/jwt-decode", "crypto/jwt-verify", "crypto/validate-mnemonic", "ucan/verify", "auth/whoami",
		"secret/set", "secret/delete", "scheduler/schedule", "scheduler/cancel", "asset/store", "asset/pin",
		"agent/completeTask", "agent/failTask", "agent/parkTask", "agent/cancelTask", "agent/renameSession",
		"agent/compactSession", "agent/deleteSession", "agent/delete", "agent/suspend", "agent/resume");

	/**
	 * Whether running {@code op} with {@code input} reads private data. An
	 * operation not decided here, and not in {@link #SAFE_OPERATIONS}, counts
	 * as private; one in it counts when it names a path that is not public
	 * (the venue's catalogue and assets are).
	 */
	static boolean privateOperation(String op, ACell input) {
		if (op.startsWith("o/")) return true;
		if (!op.contains("/") && op.indexOf(':') > 0) op = "v/ops/" + op.replace(':', '/');
		if (!op.startsWith("v/ops/")) return true;
		String rest = op.substring("v/ops/".length());
		String adapter = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
		String sub = rest.contains("/") ? rest.substring(rest.indexOf('/') + 1) : "";
		if (PRIVATE_ADAPTERS.contains(adapter)) return true;
		return switch (adapter) {
			case "mcp-servers", "mcpservers" -> "call".equals(sub);
			case "hitl" -> "list".equals(sub);
			// Telling the owner something reads nothing; every other one reads notifications.
			case "notify" -> !Set.of("send", "withdraw", "publish").contains(sub);
			case "agent" -> !SAFE_OPERATIONS.contains("agent/" + sub) || namesPrivatePath(input);
			case "tau", "brightside" -> sub.equals("jobs") || sub.startsWith("ask-") || sub.endsWith("-run");
			case "job" -> true;
			// A write, append or delete reads nothing back; any other reads what its path names.
			case "covia" -> !Set.of("write", "append", "delete").contains(sub) && privatePaths(input);
			default -> !(SAFE_OPERATIONS.contains(adapter) || SAFE_OPERATIONS.contains(adapter + "/" + sub))
				|| namesPrivatePath(input);
		};
	}

	/**
	 * Whether {@code input} names a path or a {@code ref} that is not public.
	 * A ref may lead with the owner's DID ({@code <did>/dlfs/...}), which is
	 * never public. Unlike {@link #privatePaths}, an input naming no path is
	 * not counted.
	 */
	static boolean namesPrivatePath(ACell input) {
		for (String k : new String[] { "path", "from", "paths", "source", "ref" }) {
			ACell v = RT.getIn(input, k);
			if (v == null) continue;
			if (v instanceof AVector<?> vs) {
				for (long i = 0; i < vs.count(); i++) if (!publicPath(str((ACell) vs.get(i)))) return true;
			} else if (!publicPath(str(v))) {
				return true;
			}
		}
		return false;
	}

	/** Whether an input names a path to read that is not public, or names none that can be told. */
	static boolean privatePaths(ACell input) {
		boolean named = false;
		for (String k : new String[] { "path", "from", "paths", "source", "ref", "id", "job" }) {
			ACell v = RT.getIn(input, k);
			if (v == null) continue;
			named = true;
			if (v instanceof AVector<?> vs) {
				for (long i = 0; i < vs.count(); i++) if (!publicPath(str((ACell) vs.get(i)))) return true;
			} else if (!publicPath(str(v))) {
				return true;
			}
		}
		return !named && RT.getIn(input, "value") == null;
	}

	/** The venue's catalogue, skills, assets and info are public; everything else is the owner's. */
	static boolean publicPath(String path) {
		if (path == null) return false;
		String p = path.startsWith("/") ? path.substring(1) : path;
		return p.equals("v") || p.startsWith("v/") || p.startsWith("a/");
	}

	/** The operation a tool name stands for, from the catalogue as {@code owner} sees it, or null. */
	String toolOperation(String owner, String toolName) {
		Map<String, String> names = toolNames.computeIfAbsent(owner, o -> {
			read.put(o, System.currentTimeMillis());
			return catalogue(o);
		});
		String op = names.get(toolName);
		if (op == null && System.currentTimeMillis() - read.getOrDefault(owner, 0L) > REREAD_MILLIS) {
			read.put(owner, System.currentTimeMillis());
			// The catalogue grows (a bridged server, a new skill): read it again once before giving up.
			names = catalogue(owner);
			toolNames.put(owner, names);
			op = names.get(toolName);
		}
		return op;
	}

	private Map<String, String> catalogue(String owner) {
		Map<String, String> out = new HashMap<>();
		RequestContext as = RequestContext.of(Strings.create(owner));
		try {
			collect(engine.resolvePath(Strings.create("v/ops"), as), "v/ops/", out);
		} catch (Exception e) {
			// unreadable: nothing maps, so unknown names count as private
		}
		try {
			collect(engine.resolvePath(Strings.create("o"), as), "o/", out);
		} catch (Exception e) {
			// as above
		}
		return out;
	}

	/** Each operation's declared tool name, and the one the venue derives from its path, to its path. */
	private static void collect(ACell node, String prefix, Map<String, String> out) {
		if (!(node instanceof AMap<?, ?> map) || prefix.length() > 200) return;
		for (long i = 0; i < map.count(); i++) {
			MapEntry<?, ?> e = map.entryAt(i);
			ACell value = (ACell) e.getValue();
			String path = prefix + e.getKey();
			if (RT.getIn(value, "operation") instanceof AMap<?, ?>) {
				String declared = str(RT.getIn(value, "operation", "toolName"));
				if (declared != null) out.putIfAbsent(declared, path);
				String rest = path.startsWith("v/ops/") ? path.substring("v/ops/".length()) : path.substring(path.indexOf('/') + 1);
				out.putIfAbsent(rest.replace('/', '_').replace('-', '_').toLowerCase(Locale.ROOT), path);
			} else {
				collect(value, path + "/", out);
			}
		}
	}

	/** The session's own map of tool names to operations, as its frames rendered them. */
	private static Map<String, String> toolIndex(ACell session) {
		Map<String, String> index = new HashMap<>();
		if (RT.getIn(session, "frames") instanceof AVector<?> frames) {
			for (long i = 0; i < frames.count(); i++) {
				if (!(RT.getIn((ACell) frames.get(i), "renderedContext", "toolIndex") instanceof AMap<?, ?> m)) continue;
				for (long j = 0; j < m.count(); j++) {
					MapEntry<?, ?> e = m.entryAt(j);
					String op = str(RT.getIn((ACell) e.getValue(), "operation"));
					if (op != null) index.putIfAbsent(e.getKey().toString(), op);
				}
			}
		}
		return index;
	}

	/**
	 * Every turn of a session, in order: each frame's, a running subgoal's
	 * included, with each compacted stretch opened into the turns archived
	 * under it ({@link #opened}), so what a chat did before compaction still
	 * counts after it.
	 */
	@SuppressWarnings("unchecked")
	static AVector<ACell> conversation(ACell session) {
		if (!(RT.getIn(session, "frames") instanceof AVector<?> frames) || frames.isEmpty()) return null;
		AVector<ACell> all = convex.core.data.Vectors.empty();
		for (long i = 0; i < frames.count(); i++) {
			if (!(frames.get(i) instanceof AMap<?, ?> frame)) continue;
			try {
				all = opened(GoalTreeContext.archivedConversation((AMap<AString, ACell>) frame), all, 0);
			} catch (RuntimeException e) {
				// a frame that can't be read adds nothing
			}
		}
		return all;
	}

	/** How deep compacted stretches are opened; a compaction nests the one before it. */
	static final int MAX_SEGMENT_DEPTH = 64;

	/**
	 * {@code out} with {@code entries} added, each compacted segment
	 * ({@code summary}, {@code turns}, {@code items}, no role) replaced by
	 * the turns archived under it, nested segments included.
	 */
	@SuppressWarnings("unchecked")
	static AVector<ACell> opened(AVector<ACell> entries, AVector<ACell> out, int depth) {
		if (entries == null) return out;
		for (long i = 0; i < entries.count(); i++) {
			ACell entry = entries.get(i);
			if (GoalTreeContext.isSegment(entry)) {
				if (depth < MAX_SEGMENT_DEPTH && RT.getIn(entry, "items") instanceof AVector<?> items) {
					out = opened((AVector<ACell>) items, out, depth + 1);
				}
				continue;
			}
			out = out.conj(entry);
		}
		return out;
	}

	private static String str(ACell c) {
		AString s = RT.ensureString(c);
		return (s == null) ? null : s.toString();
	}
}
