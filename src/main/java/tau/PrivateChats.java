package tau;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.MapEntry;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.adapter.agent.GoalTreeContext;
import covia.api.Fields;
import covia.venue.AgentEvents;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * Which of an agent's chats have used the owner's private data
 * (docs/SKILLS.md, "Reading the web"). A chat (a session) is private once,
 * in it, the agent runs an operation that reads the owner's files or drives,
 * the vault, a connected platform or MCP server, memory or its notes, the
 * Inbox, rooms or another agent's work, or once someone other than the owner
 * hands it work. What the owner types never counts. It stays private for good.
 *
 * <p>Two records say so, and either is enough. The chat's own conversation,
 * as the venue keeps it, holds every tool call of every finished turn and
 * survives a restart. The venue's live agent events add the calls of the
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
		ACell input = arguments(RT.getIn(event.data(), "detail", "input"));
		try {
			if (readsPrivate(event.ownerDID().toString(), name, input, null)) live.add(k);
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

	/** Whether {@code owner}'s agent's chat has used private data, by either record. */
	boolean isPrivate(String owner, String agentId, ACell sessionId, String chat) {
		if (live.contains(key(owner, agentId, chat))) return true;
		ACell session = session(owner, agentId, sessionId);
		return session != null && transcriptPrivate(owner, session);
	}

	/**
	 * Whether no one is at the window for this chat: a task (a schedule's run,
	 * or work another principal handed over), or a chat whose latest message
	 * came as a request or from someone other than the owner.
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
			String caller = str(RT.getIn(turn, Fields.CALLER));
			return caller != null && !caller.equals(owner);
		}
		return false;
	}

	/** The session record of {@code owner}'s agent, or null. */
	ACell session(String owner, String agentId, ACell sessionId) {
		if (sessionId == null) return null;
		ACell record = EmbeddedVenue.agentRecord(engine, owner, agentId);
		if (!(RT.getIn(record, "sessions") instanceof AMap<?, ?> sessions)) return null;
		String want = (sessionId instanceof Blob b) ? b.toHexString() : sessionId.toString();
		for (long i = 0; i < sessions.count(); i++) {
			MapEntry<?, ?> e = sessions.entryAt(i);
			Object k = e.getKey();
			String id = (k instanceof Blob b) ? b.toHexString() : String.valueOf(k);
			if (id.equals(want) || id.equals("0x" + want) || want.equals("0x" + id)) return (ACell) e.getValue();
		}
		return null;
	}

	/** Whether a chat's conversation, as kept, shows private data used in it. */
	boolean transcriptPrivate(String owner, ACell session) {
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
			if (!"assistant".equals(role)) continue;
			if (!(RT.getIn(turn, "toolCalls") instanceof AVector<?> calls)) continue;
			for (long j = 0; j < calls.count(); j++) {
				ACell call = (ACell) calls.get(j);
				if (readsPrivate(owner, str(RT.getIn(call, "name")), arguments(RT.getIn(call, "arguments")), index)) return true;
			}
		}
		return false;
	}

	/**
	 * Whether a tool call reads private data: seen through {@code invoke_tool}
	 * to the tool it runs; the harness's own tools never do, except a context
	 * load of a private path.
	 */
	boolean readsPrivate(String owner, String name, ACell input, Map<String, String> index) {
		if (name == null) return false;
		if ("invoke_tool".equals(name)) {
			String target = str(RT.getIn(input, "name"));
			if (target == null) return false;
			return readsPrivate(owner, target, arguments(RT.getIn(input, "input")), index);
		}
		if ("context_load".equals(name)) return privatePaths(input);
		if (VENUE_STEPS.contains(name)) return false;
		String op = name.contains("/") ? name : null;
		if (op == null && index != null) op = index.get(name);
		if (op == null) op = toolOperation(owner, name);
		if (op == null) return !AbstractLLMAdapter.allHarnessToolNames().contains(name);
		return privateOperation(op, input);
	}

	/** Steps the venue or the harness takes itself, which read nothing of the owner's for the model. */
	static final Set<String> VENUE_STEPS = Set.of("pinned_context", "skill_load", "context_unload", "more_tools",
		"compact", "complete_task", "fail_task", "park_task", "subgoal", "complete", "fail", "tool_load");

	/** Adapters whose every operation reads the owner's data or brings back an outside party's. */
	static final Set<String> PRIVATE_ADAPTERS = Set.of("file", "dlfs", "vault", "memory", "memory-recall", "archive",
		"room", "http", "mcp", "oauth", "moltbook", "claudecode", "a2a", "remoteagent", "grid", "telegram", "discord",
		"slack", "whatsapp", "treasury");

	/**
	 * Whether running {@code op} with {@code input} reads private data. An
	 * operation not listed here as safe counts as private when it reads a
	 * path that is not public (the venue's catalogue and assets are).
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
			case "agent" -> Set.of("chat", "request", "message", "history", "sessionRead", "query", "context",
				"summarise", "trigger", "fork").contains(sub);
			case "tau", "brightside" -> sub.equals("jobs") || sub.startsWith("ask-") || sub.endsWith("-run");
			case "job" -> true;
			// A write, append or delete reads nothing back; any other reads what its path names.
			case "covia" -> !Set.of("write", "append", "delete").contains(sub) && privatePaths(input);
			default -> false;
		};
	}

	/** Whether an input names a path to read that is not public, or names none that can be told. */
	static boolean privatePaths(ACell input) {
		boolean named = false;
		for (String k : new String[] { "path", "from", "paths", "source", "id", "job" }) {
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

	/** Every turn of a session, its earlier compacted turns and its subgoals' included. */
	@SuppressWarnings("unchecked")
	static AVector<ACell> conversation(ACell session) {
		if (!(RT.getIn(session, "frames") instanceof AVector<?> frames) || frames.isEmpty()) return null;
		AVector<ACell> all = convex.core.data.Vectors.empty();
		for (long i = 0; i < frames.count(); i++) {
			if (!(frames.get(i) instanceof AMap<?, ?> frame)) continue;
			try {
				all = all.concat(GoalTreeContext.archivedConversation((AMap<AString, ACell>) frame));
			} catch (RuntimeException e) {
				// a frame that can't be read adds nothing
			}
		}
		return all;
	}

	private static ACell arguments(ACell args) {
		if (args instanceof AString s) {
			try {
				return JSON.parse(s.toString());
			} catch (RuntimeException e) {
				return null;
			}
		}
		return args;
	}

	private static String str(ACell c) {
		AString s = RT.ensureString(c);
		return (s == null) ? null : s.toString();
	}
}
