package tau;

import static tau.Tau.APP_NAME;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.MapEntry;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AgentAdapter;
import covia.adapter.agent.GoalTreeContext;
import covia.adapter.messaging.ChannelAuthentication;
import covia.api.Fields;
import covia.exception.InvalidInputException;
import covia.grid.Status;
import covia.grid.Venue;
import covia.venue.Agent;
import covia.venue.Provenance;
import covia.venue.RequestContext;

/**
 * Reads the assistant's conversation from the venue's <b>live agent session
 * state</b> — the single source of truth — and projects it for display.
 *
 * <p>The agent record ({@code g/<agentId>}) holds a {@code sessions} index; each
 * session's root frame ({@code frames[0]}) holds its turns ({@code role} /
 * {@code content} / {@code toolCalls}), read through Covia's own
 * {@link GoalTreeContext#archivedConversation} so either storage format
 * reads the same. This projects an ordered list of
 * {@link Item}s: user and final-assistant {@link Message}s, plus an
 * {@link Activity} group (the intermediate "let me try…" narration and the tool
 * calls/results) between a question and its answer — so a turn's tool use is
 * hidden by default but available to expand. A compacted stretch of the
 * conversation — the exact turns archived under a summary the assistant wrote —
 * is a {@link Summary} in their place.
 *
 * <p>Change detection is a plain lattice value compare: the {@link Snapshot}
 * carries the agent value cell, and lattice values are immutable and
 * content-addressed, so {@code agentValue().equals(previous)} tells cheaply
 * whether anything changed.
 *
 * <p>Reads the {@code AgentState} schema directly (public field names) because
 * the purpose-built {@code agent:sessionRead} projection is restricted to an
 * agent's own execution context, so it isn't callable by the owner here.
 */
public final class SessionHistory {

	private static final Logger log = LoggerFactory.getLogger(SessionHistory.class);

	private static final long TIMEOUT_SECONDS = 30;
	private static final String ROLE_USER = "user";
	private static final String ROLE_ASSISTANT = "assistant";
	private static final String ROLE_TOOL = "tool";

	/** A rendered transcript item: a {@link Message} bubble, an {@link Activity} group or a {@link Summary}. */
	public sealed interface Item permits Message, Activity, Summary {
	}

	/**
	 * A chat message. {@code role} is {@code "user"} or {@code "assistant"};
	 * {@code origin} names where an inbound message arrived from when it was not
	 * this app (e.g. {@code "Discord · #general · quark"}), else null.
	 * {@code waiting}: the venue holds it for the assistant's next turn, behind
	 * one still running, and it is not yet in the conversation.
	 * {@code claimed}: its origin is the sender's own {@code via} metadata,
	 * not the venue's word, so the chat says where it says it came from.
	 * {@code request}: it arrived as an agent request — a scheduled run, or a
	 * task another principal sent — rather than as words typed to the agent.
	 * {@code interrupted}: a reply that broke off, so {@code text} is only the
	 * part that had arrived.
	 * An assistant message with empty text is a turn it ended without a reply.
	 */
	public record Message(String role, String text, String origin, boolean waiting, boolean request, boolean claimed,
			boolean interrupted) implements Item {
		public Message(String role, String text, String origin, boolean waiting, boolean request, boolean claimed) {
			this(role, text, origin, waiting, request, claimed, false);
		}

		/** The part of a reply that arrived before it broke off. */
		public static Message interrupted(String text) {
			return new Message(ROLE_ASSISTANT, text, null, false, false, false, true);
		}

		public Message(String role, String text, String origin, boolean waiting, boolean request) {
			this(role, text, origin, waiting, request, false);
		}

		public Message(String role, String text) {
			this(role, text, null);
		}

		public Message(String role, String text, String origin) {
			this(role, text, origin, false);
		}

		public Message(String role, String text, String origin, boolean waiting) {
			this(role, text, origin, waiting, false);
		}
	}

	/**
	 * A tool call as the owner should see it. A tool a loaded skill added runs
	 * through the harness's {@code invoke_tool}, which names it in its input:
	 * the call is that tool, with its own input, not the dispatcher.
	 */
	public record ToolCall(String name, ACell input) {
		static final String INVOKE_TOOL = "invoke_tool";

		/** {@code name} called with {@code input}, seen through {@code invoke_tool} to the tool it runs. */
		public static ToolCall of(String name, ACell input) {
			if (INVOKE_TOOL.equals(name)) {
				ACell args = input;
				if (args instanceof AString s) {
					try {
						args = JSON.parse(s.toString());
					} catch (RuntimeException e) {
						args = null;
					}
				}
				String target = str(RT.getIn(args, "name"));
				if (notBlank(target)) return new ToolCall(target, RT.getIn(args, "input"));
			}
			return new ToolCall(name, input);
		}
	}

	/** The tool-use steps of one turn, shown collapsed and expandable. */
	public record Activity(List<Step> steps) implements Item {
	}

	/**
	 * Earlier turns compacted into a summary the assistant wrote — {@code text}
	 * is that summary, {@code turns} how many turns it stands for, and
	 * {@code earlier} those turns as they were, projected like the rest of the
	 * transcript (an earlier compaction among them is a summary of its own).
	 * The venue keeps them; compaction only changes what the model sees.
	 */
	public record Summary(String text, long turns, List<Item> earlier) implements Item {
		public Summary(String text, long turns) {
			this(text, turns, List.of());
		}
	}

	/**
	 * One step within an {@link Activity}: either the assistant's narration
	 * ({@code tool=false}, text in {@code detail}) or a tool call/result
	 * ({@code tool=true}, {@code title} = tool name, {@code call} = the call's
	 * arguments, {@code detail} = the result, {@code error} = whether it failed).
	 * {@code call} is null for narration steps and for tool results with no
	 * captured arguments. {@code settledLater} marks a call that was still
	 * running when its turn ended and whose outcome has since arrived: it shows
	 * that outcome, but it was not done when its turn's reply was written, so
	 * it backs nothing in that turn.
	 */
	public record Step(boolean tool, String title, String detail, boolean error, String call, boolean settledLater) {
		public Step(boolean tool, String title, String detail, boolean error, String call) {
			this(tool, title, detail, error, call, false);
		}
	}

	/**
	 * Tool exchanges the venue makes itself, named by Covia's own constants:
	 * context deliveries on a chat's first turn and after its pinned memory
	 * changes, and the names it gives earlier jobs' outcomes in the model's
	 * prompt. Recorded as tool steps, they are not the agent doing anything:
	 * they back no claim, and the chat folds them away as steps from Home,
	 * shown when the owner asks ({@link #fromHome}).
	 */
	public static final java.util.Set<String> VENUE_DELIVERIES = java.util.Set.of(
		covia.adapter.agent.ContextAssembler.PINNED_CONTEXT_TOOL,
		covia.adapter.agent.ContextAssembler.LOADED_CONTEXT_TOOL,
		covia.adapter.agent.ContextAssembler.GET_JOB_RESULTS_TOOL,
		covia.adapter.agent.ContextAssembler.TOOL_CALL_OUTCOME_TOOL);

	/**
	 * The agent value at read time, the most-recently-active session id, and its
	 * projected items. Compare {@link #agentValue} across reads ({@code .equals})
	 * to tell whether anything changed.
	 */
	public record Snapshot(ACell agentValue, String sessionId, List<Item> items) {
	}

	/**
	 * One past conversation for the switcher: its {@code sessionId}, a short
	 * {@code title} (the first user message), {@code lastTs} (its most recent
	 * turn) for ordering and a relative-time label, and whether it began as a
	 * {@code task}: an agent request, as a schedule or another agent sends one,
	 * rather than a chat.
	 */
	public record Session(String sessionId, String title, long lastTs, boolean task) {
	}

	/** One tool call on a raw turn: its {@code name}, {@code id}, and rendered {@code args}. */
	public record RawCall(String name, String id, String args) {
	}

	/**
	 * One raw conversation turn, unprojected — for the cycle-detail inspector. All
	 * the within-cycle detail the chat elides: interim assistant {@code content},
	 * each tool {@code call}, a tool turn's {@code toolResult} (and {@code error}),
	 * and a {@code meta} line (source, finish reason, tokens, job).
	 */
	public record RawTurn(String role, String content, List<RawCall> calls,
			String toolResult, boolean error, String meta) {
	}

	private SessionHistory() {
	}

	/**
	 * Reads the agent record and projects its most recently active conversation.
	 * Returns {@code null} only when the agent has no record yet or the read
	 * fails; an existing agent with no sessions returns an empty transcript.
	 */
	public static Snapshot loadLatest(Venue client, String agentId) {
		ACell record = readAgentValue(client, agentId);
		return (record != null) ? latestFrom(record, null) : null;
	}

	/**
	 * Reads the agent record and projects one specific session (by hex id). Falls
	 * back to the most-recently-active session when {@code sessionId} is null or
	 * no longer present, so a stale id never leaves a blank screen.
	 */
	public static Snapshot load(Venue client, String agentId, String sessionId) {
		ACell record = readAgentValue(client, agentId);
		return (record != null) ? snapshotOf(record, sessionId, null) : null;
	}

	/** All of the agent's non-empty conversations, newest first (for the switcher). */
	public static List<Session> listSessions(Venue client, String agentId) {
		ACell record = readAgentValue(client, agentId);
		return (record != null) ? sessionsOf(record) : List.of();
	}

	/**
	 * The raw agent record cell ({@code g/<agentId>}), or null if the agent has
	 * no record yet or the read fails. This is the value to compare with
	 * {@code .equals} for change detection, and to project sessions from.
	 */
	public static ACell readAgentValue(Venue client, String agentId) {
		try {
			// A read: covia:read is declared readOnly, so no job record is left behind.
			ACell result = client.run("v/ops/covia/read", Maps.of("path", "g/" + agentId))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			ACell record = RT.getIn(result, "value");
			return (record instanceof AMap) ? record : null;
		} catch (Exception e) {
			log.warn("Could not read agent record {}: {}", agentId, e.toString());
			return null;
		}
	}

	/** Every raw turn of one session, unprojected (for the cycle-detail inspector). */
	public static List<RawTurn> rawTurns(Venue client, String agentId, String sessionId) {
		return rawTurnsOf(readAgentValue(client, agentId), sessionId);
	}

	/** Every raw turn of one session in an already-read record (no venue read). */
	public static List<RawTurn> rawTurnsOf(ACell record, String sessionId) {
		if (!(record instanceof AMap) || sessionId == null) return List.of();
		AMap<ACell, ACell> sessions = asMap(RT.getIn(record, "sessions"));
		if (sessions == null) return List.of();
		for (long i = 0; i < sessions.count(); i++) {
			MapEntry<ACell, ACell> entry = sessions.entryAt(i);
			if (!sessionId.equals(Ids.text(entry.getKey()))) continue;
			AVector<ACell> conversation = conversationOf(entry.getValue());
			return (conversation != null) ? turnsFrom(conversation) : List.of();
		}
		return List.of();
	}

	private static List<RawTurn> turnsFrom(AVector<ACell> conversation) {
		List<RawTurn> out = new ArrayList<>();
		for (long i = 0; i < conversation.count(); i++) {
			ACell turn = conversation.get(i);
			if (isSegment(turn)) {
				// The raw view names the compaction rather than dropping it.
				out.add(new RawTurn("compacted", str(RT.getIn(turn, "summary")), List.of(), null, false,
					turnsOf(turn) + " turns archived"));
				continue;
			}
			String role = str(RT.getIn(turn, "role"));
			if (role == null) continue;
			List<RawCall> calls = new ArrayList<>();
			if (RT.getIn(turn, "toolCalls") instanceof AVector<?> tcs) {
				for (long j = 0; j < tcs.count(); j++) {
					ACell c = (ACell) tcs.get(j);
					calls.add(new RawCall(str(RT.getIn(c, "name")), str(RT.getIn(c, "id")),
						renderContent(RT.getIn(c, "arguments"))));
				}
			}
			String toolResult = ROLE_TOOL.equals(role) ? toolResult(turn) : null;
			boolean error = CVMBool.TRUE.equals(RT.getIn(turn, "isError"));
			// The inspector is the raw view: structured content (a channel-delivered
			// message with its via metadata) renders as JSON rather than vanishing.
			ACell rawContent = RT.getIn(turn, "content");
			String content = (rawContent == null) ? null : renderContent(rawContent);
			out.add(new RawTurn(role, content, calls, toolResult, error, turnMeta(turn)));
		}
		return out;
	}

	/** A compact per-turn metadata line: source · finish reason · tokens · job. */
	private static String turnMeta(ACell turn) {
		List<String> bits = new ArrayList<>();
		String source = str(RT.getIn(turn, "source"));
		if (source != null) bits.add(source);
		String finish = str(RT.getIn(turn, "finishReason"));
		if (finish != null) bits.add(finish);
		AMap<ACell, ACell> tokens = asMap(RT.getIn(turn, "tokens"));
		if (tokens != null && tokens.get(Strings.create("total")) instanceof CVMLong total) {
			bits.add(total.longValue() + " tok");
		}
		String jobId = Ids.text(RT.getIn(turn, "jobId"));
		if (jobId != null) bits.add("job " + (jobId.length() > 10 ? jobId.substring(0, 10) + "…" : jobId));
		return String.join(" · ", bits);
	}

	/** Enumerates the sessions in an already-read agent record, newest first. */
	public static List<Session> sessionsOf(ACell record) {
		List<Session> out = new ArrayList<>();
		AMap<ACell, ACell> sessions = asMap(RT.getIn(record, "sessions"));
		if (sessions != null) {
			for (long i = 0; i < sessions.count(); i++) {
				MapEntry<ACell, ACell> entry = sessions.entryAt(i);
				AVector<ACell> conversation = conversationOf(entry.getValue());
				if (conversation == null || conversation.isEmpty()) continue;
				ACell first = firstUserTurn(conversation);
				out.add(new Session(Ids.text(entry.getKey()), sessionTitle(entry.getValue(), first),
					latestTurnTs(conversation), first != null && isRequest(first)));
			}
		}
		out.sort(NEWEST_FIRST);
		return out;
	}

	/**
	 * Most recently active first. Turns are timed to the millisecond, so two
	 * sessions can tie; then the higher id, which grows with creation, is newer.
	 */
	private static final Comparator<Session> NEWEST_FIRST =
		Comparator.comparingLong(Session::lastTs).thenComparing(Session::sessionId).reversed();

	/** {@link #snapshotOf(ACell, String, String)} where whose agent it is doesn't matter. */
	public static Snapshot snapshotOf(ACell record, String sessionId) {
		return snapshotOf(record, sessionId, null);
	}

	/**
	 * Projects one session (by hex id) from an already-read record, or the
	 * latest. {@code account} is whose agent the record is, so that a message
	 * another user sent is told from the owner's; null when that isn't known.
	 */
	public static Snapshot snapshotOf(ACell record, String sessionId, String account) {
		AString user = (account == null) ? null : Strings.create(account);
		if (!(record instanceof AMap)) return null;
		AMap<ACell, ACell> sessions = asMap(RT.getIn(record, "sessions"));
		if (sessions != null && sessionId != null) {
			for (long i = 0; i < sessions.count(); i++) {
				MapEntry<ACell, ACell> entry = sessions.entryAt(i);
				if (!sessionId.equals(Ids.text(entry.getKey()))) continue;
				return new Snapshot(record, sessionId, itemsOf(entry.getValue(), user));
			}
		}
		return latestFrom(record, user);
	}

	/** A session's transcript: its conversation, then what waits to join it. */
	private static List<Item> itemsOf(ACell session, AString account) {
		AVector<ACell> conversation = conversationOf(session);
		List<Item> items = new ArrayList<>((conversation != null) ? project(conversation, account) : List.of());
		addWaiting(items, session, account);
		return items;
	}

	/**
	 * Messages the venue has accepted for a session but not yet taken into its
	 * conversation — the one a running turn answers, and any queued behind it.
	 * They stay {@code pending} until the turn ends, which may be long after
	 * they were sent, so a transcript rebuilt meanwhile shows them after the
	 * conversation, as they were sent, rather than as if never received.
	 */
	private static void addWaiting(List<Item> items, ACell session, AString account) {
		if (!(RT.getIn(session, "pending") instanceof AVector<?> pending)) return;
		for (long i = 0; i < pending.count(); i++) {
			ACell envelope = (ACell) pending.get(i);
			ACell raw = RT.getIn(envelope, "message");
			String text = contentText(raw);
			if (notBlank(text)) items.add(new Message(ROLE_USER, text, origin(envelope, raw, account), true, isRequest(envelope),
				claimed(envelope, raw, account)));
		}
	}

	/**
	 * Whether a session currently has venue-managed work in flight or waiting.
	 * A normal transition retains its presented messages in {@code pending}
	 * until merge; a frames-owning transition drains them at cycle start and
	 * records {@code inCycle}. Looking at both is therefore the schema-level,
	 * timing-independent way to decide whether a live projection is final.
	 */
	public static boolean isSessionActive(ACell record, String sessionId) {
		if (!(record instanceof AMap) || sessionId == null) return false;
		AMap<ACell, ACell> sessions = asMap(RT.getIn(record, "sessions"));
		if (sessions == null) return false;
		for (long i = 0; i < sessions.count(); i++) {
			MapEntry<ACell, ACell> entry = sessions.entryAt(i);
			if (!sessionId.equals(Ids.text(entry.getKey()))) continue;
			ACell session = entry.getValue();
			if (RT.getIn(session, "pending") instanceof AVector<?> pending && !pending.isEmpty()) return true;
			return isInCycle(record, sessionId);
		}
		return false;
	}

	/** How far back in the agent's timeline {@link #failedTurn} looks for the session's latest turns. */
	private static final long TIMELINE_LOOK_BACK = 200;

	/**
	 * A session's latest turn, which failed.
	 *
	 * @param before when the session's turn before it began, on the venue's clock, or 0 for none
	 * @param began  when it began: which turn it is
	 * @param ended  when it failed
	 * @param error  why, in the venue's words
	 * @param code   why, as the venue tells a program
	 */
	public record FailedTurn(long before, long began, long ended, String error, FailureCode code) {
		/**
		 * Whether this is the turn that answered a message sent at {@code sent}
		 * while the session was idle or in an earlier turn: the first to begin
		 * since then.
		 */
		public boolean answers(long sent) {
			return began >= sent && before < sent;
		}
	}

	/**
	 * Session {@code sessionId}'s latest finished turn when it failed, or null
	 * when it didn't. A failed turn leaves its message in the conversation with
	 * no answer after it, and only a caller waiting for that answer is told:
	 * nobody waits for a message that was queued, or sent from elsewhere. A turn
	 * someone stopped did not fail. A turn from before Covia 0.13.0 doesn't say
	 * that it failed, so it is told by its words.
	 */
	public static FailedTurn failedTurn(ACell record, String sessionId) {
		if (sessionId == null || !(RT.getIn(record, Agent.KEY_TIMELINE) instanceof AVector<?> timeline)) return null;
		ACell last = null;
		String error = null;
		for (long i = timeline.count() - 1; i >= Math.max(0, timeline.count() - TIMELINE_LOOK_BACK); i--) {
			ACell entry = timeline.get(i);
			if (!sessionId.equals(Ids.text(RT.getIn(entry, Fields.SESSION_ID)))) continue;
			if (last != null) return failedTurn(time(entry, "start"), last, error);
			AString result = RT.ensureString(RT.getIn(entry, Fields.RESULT));
			// A turn stopped while a call was running can carry both marks
			if (result == null || CVMBool.TRUE.equals(RT.getIn(entry, Fields.CANCELLED))) return null;
			error = result.toString();
			// The older words. The venue's own faults go without its prefix, and stop the agent: its record then gives the same words
			if (!CVMBool.TRUE.equals(RT.getIn(entry, Fields.FAILED)) && !error.startsWith(AgentAdapter.TRANSITION_FAILED)
				&& !(Agent.SUSPENDED.equals(RT.ensureString(RT.getIn(record, Fields.STATUS)))
					&& result.equals(RT.getIn(record, Fields.ERROR)))) return null;
			last = entry;
		}
		return (last == null) ? null : failedTurn(0, last, error);
	}

	private static FailedTurn failedTurn(long before, ACell entry, String error) {
		return new FailedTurn(before, time(entry, "start"), time(entry, "end"), error, FailureCode.of(entry));
	}

	private static long time(ACell entry, String key) {
		return (RT.getIn(entry, key) instanceof CVMLong t) ? t.longValue() : 0;
	}

	/** Whether the agent is working in session {@code sessionId} now, by its record. */
	public static boolean isInCycle(ACell record, String sessionId) {
		AMap<ACell, ACell> sessions = asMap(RT.getIn(record, "sessions"));
		if (sessions == null || sessionId == null) return false;
		for (long i = 0; i < sessions.count(); i++) {
			MapEntry<ACell, ACell> entry = sessions.entryAt(i);
			if (sessionId.equals(Ids.text(entry.getKey()))) return RT.getIn(entry.getValue(), "inCycle") != null;
		}
		return false;
	}

	/** Projects the most-recently-active session from an already-read record. */
	private static Snapshot latestFrom(ACell record, AString account) {
		if (!(record instanceof AMap)) return null;
		AMap<ACell, ACell> sessions = asMap(RT.getIn(record, "sessions"));
		String bestSid = null;
		long bestTs = Long.MIN_VALUE;
		ACell bestSession = null;
		if (sessions != null) {
			for (long i = 0; i < sessions.count(); i++) {
				MapEntry<ACell, ACell> entry = sessions.entryAt(i);
				AVector<ACell> conversation = conversationOf(entry.getValue());
				if (conversation == null || conversation.isEmpty()) continue;
				long ts = latestTurnTs(conversation);
				String sid = Ids.text(entry.getKey());
				// Ties go to the newer session, as in the list.
				if (ts > bestTs || (ts == bestTs && sid.compareTo(bestSid) > 0)) {
					bestTs = ts;
					bestSid = sid;
					bestSession = entry.getValue();
				}
			}
		}
		List<Item> items = (bestSession != null) ? itemsOf(bestSession, account) : List.of();
		return new Snapshot(record, bestSid, items);
	}

	/** A session's display title: its set {@code meta.title}, else its {@code first} user message. */
	private static String sessionTitle(ACell session, ACell first) {
		AMap<ACell, ACell> meta = asMap(RT.getIn(session, "meta"));
		if (meta != null) {
			String title = str(meta.get(Strings.create("title")));
			if (notBlank(title)) return firstLine(title);
		}
		return (first != null) ? firstLine(contentText(RT.getIn(first, "content"))) : "New conversation";
	}

	/** The conversation as plain text, labelled with the sender or app name, for copying out. */
	public static String plainText(List<Item> items) {
		StringBuilder sb = new StringBuilder();
		for (Item it : items) {
			if (it instanceof Message m) {
				String who = ROLE_USER.equals(m.role())
					? (m.origin() == null ? "You" : m.claimed() ? "Says it came from " + m.origin() : m.origin())
					: APP_NAME;
				String text = m.text().isBlank() ? "(no reply)" : m.text();
				sb.append(who).append(": ").append(text);
				if (m.interrupted()) sb.append("\n(interrupted)");
				sb.append("\n\n");
			} else if (it instanceof Summary s) {
				sb.append("Earlier conversation summarised: ").append(s.text()).append("\n\n");
			}
		}
		return sb.toString().stripTrailing();
	}

	/**
	 * The first user turn with words among {@code turns}, looking inside a
	 * compacted segment's archive — a compacted conversation keeps the title and
	 * the origin it had — or null when there is none.
	 */
	private static ACell firstUserTurn(AVector<ACell> turns) {
		for (long i = 0; i < turns.count(); i++) {
			ACell turn = turns.get(i);
			if (isSegment(turn)) {
				AVector<ACell> archived = archivedOf(turn);
				ACell inner = (archived != null) ? firstUserTurn(archived) : null;
				if (inner != null) return inner;
				continue;
			}
			if (!ROLE_USER.equals(str(RT.getIn(turn, "role")))) continue;
			if (notBlank(contentText(RT.getIn(turn, "content")))) return turn;
		}
		return null;
	}

	/**
	 * The words of a turn's content: a string as it is, a structured message's
	 * {@code text} (as a channel or voice delivers it), or an agent request's
	 * {@code task}, the field {@code agent:request} names for free-form
	 * instructions; null for anything else.
	 */
	static String wordsOf(ACell content) {
		return contentText(content);
	}

	private static String contentText(ACell content) {
		if (content instanceof AString s) return s.toString();
		String text = str(RT.getIn(content, "text"));
		return (text != null) ? text : str(RT.getIn(content, "task"));
	}

	/** Whether a turn or pending envelope came in as an agent request, by the source the venue records on it. */
	private static boolean isRequest(ACell turnOrEnvelope) {
		return Agent.SOURCE_REQUEST.equals(RT.getIn(turnOrEnvelope, Agent.K_SOURCE));
	}

	/**
	 * Where a message came from, so the chat can say "via claude-code": what
	 * the venue recorded ({@link #recorded}), else what the message's own
	 * {@code via} metadata says. Null for neither, as when it was typed here.
	 * {@code turn}: the turn or waiting envelope that holds the message, with
	 * the venue's record of how it came. {@code account}: whose agent this is,
	 * or null when that isn't known.
	 */
	static String origin(ACell turn, ACell content, AString account) {
		String recorded = recorded(turn, account);
		return (recorded != null) ? recorded : originOf(content);
	}

	/** The channels Tau writes on a message itself: the owner speaking here, an Inbox answer, and a press in a room. */
	static final java.util.Set<String> OWN_CHANNELS = java.util.Set.of("voice", "inbox", tau.rooms.Rooms.CHANNEL);

	/**
	 * Whether {@link #origin} took its answer from via metadata that only the
	 * message itself vouches for: any but Tau's own channels on a message sent
	 * here, since the venue's channel adapters write none.
	 */
	static boolean claimed(ACell turn, ACell content, AString account) {
		if (recorded(turn, account) != null || originOf(content) == null) return false;
		String channel = String.valueOf(str(RT.getIn(content, "via", "channel"))).toLowerCase(java.util.Locale.ROOT);
		return !(OWN_CHANNELS.contains(channel) && sentHere(turn));
	}

	/** What the owner's venue is called on screen. */
	private static final String HOME = "your Home";

	/** What the venue's own list of a request's open tasks starts with; it keeps the list as a user turn after the request's. */
	private static final String TASK_LIST = "[Tasks assigned to you]";

	/**
	 * Where the route the venue keeps with a message says it started, read
	 * from the route's first record: with an access token, by its name; in a
	 * channel, by the channel, the kind of chat and the sender's handle, as
	 * the channel's adapter verified them; in a room, by its name; or with
	 * another user than the agent's own, by theirs. The venue's own list of
	 * tasks has no route and is named as its. Null when the message started
	 * any other way, or was kept before the venue recorded routes.
	 */
	private static String recorded(ACell turn, AString account) {
		AVector<ACell> route = RT.ensureVector(RT.getIn(turn, Fields.ROUTE));
		String door = str(Provenance.entry(route));
		if (door == null) return isTaskList(turn) ? HOME : null;
		ACell first = route.get(0);
		if (door.equals(covia.adapter.token.TokenAdapter.NAME)) {
			String token = Provenance.shownIdentifier(RT.getIn(first, Fields.NAME));
			String whose = otherUser(RT.getIn(first, Fields.OWNER), account);
			return ((whose != null) ? whose + "'s " : "") + ((token == null) ? "access token" : token);
		}
		if (door.equals(RequestContext.ROUTE_DIRECT.toString()) || door.equals(covia.adapter.AuthAdapter.NAME)) {
			return otherUser(RT.getIn(first, Fields.PRINCIPAL), account);
		}
		if (door.equals("room")) {
			String room = Provenance.shownIdentifier(RT.getIn(first, "room"));
			return (room == null) ? "a room" : "room " + room;
		}
		ACell sender = RT.getIn(first, ChannelAuthentication.K_SENDER);
		if (sender == null) return null;
		List<String> bits = new ArrayList<>();
		bits.add(Character.toUpperCase(door.charAt(0)) + door.substring(1));
		String kind = Provenance.shownIdentifier(RT.getIn(first, ChannelAuthentication.K_CHAT, ChannelAuthentication.K_KIND));
		if (kind != null) bits.add(kind);
		String who = Provenance.shownHandle(RT.getIn(sender, ChannelAuthentication.K_HANDLE));
		if (who == null) who = Provenance.shownIdentifier(RT.getIn(sender, ChannelAuthentication.K_ID));
		if (who != null) bits.add(who);
		return String.join(" · ", bits);
	}

	private static boolean isTaskList(ACell turn) {
		String text = contentText(RT.getIn(turn, "content"));
		return Agent.SOURCE_TRANSITION.equals(RT.getIn(turn, Agent.K_SOURCE)) && text != null && text.startsWith(TASK_LIST);
	}

	/**
	 * Which user {@code principal} is when that isn't {@code account}, whose
	 * agent this is: a user of this Home as "user" and their name in it, which
	 * can be the name of a token or a channel; the venue as "your Home"; and
	 * anyone else as "another user", since a user from elsewhere can have the
	 * same name. Null for the account itself, for an agent, or when the account
	 * isn't known. In a chat with one of the venue's own agents the account is
	 * the venue, so the owner is named too.
	 */
	private static String otherUser(ACell principal, AString account) {
		AString user = RT.ensureString(principal);
		if (account == null || account.equals(user)) return null;
		if (user == null) return "another user";
		if (covia.grid.Principals.isAgentDID(user)) return null;
		String venue = account.toString().split(Identity.USER_SEP, 2)[0], who = user.toString();
		if (who.equals(venue)) return HOME;
		String name = who.startsWith(venue + Identity.USER_SEP)
			? Provenance.shownHandle(Strings.create(who.substring(venue.length() + Identity.USER_SEP.length()))) : null;
		return (name != null) ? "user " + name : "another user";
	}

	/**
	 * Whether the venue records a message as sent by a person directly, as
	 * Tau sends the owner's: one step, marked direct, by the caller itself,
	 * and no agent. A token, a schedule, a channel or an agent adds a step of
	 * its own. A turn from before the venue kept routes has none to read, and
	 * counts as sent here.
	 */
	private static boolean sentHere(ACell turn) {
		ACell route = RT.getIn(turn, "route");
		if (route == null) return true;
		if (!(route instanceof AVector<?> steps) || steps.count() != 1) return false;
		ACell step = (ACell) steps.get(0);
		AString caller = RT.ensureString(RT.getIn(turn, "caller"));
		return CVMBool.TRUE.equals(RT.getIn(step, "direct")) && caller != null && caller.equals(RT.getIn(step, "principal"))
			&& !covia.grid.Principals.isAgentDID(caller);
	}

	/**
	 * Where a structured inbound message came from, from its {@code via}
	 * metadata: the delivery channel, the chat, and the sender — e.g.
	 * {@code "Discord · #general · quark"}, or {@code "Voice"} for one spoken
	 * here. Null when the message has none (it was typed here).
	 */
	public static String originOf(ACell content) {
		ACell via = RT.getIn(content, "via");
		if (via == null) return null;
		List<String> bits = new ArrayList<>();
		String channel = str(RT.getIn(via, "channel"));
		if (notBlank(channel)) {
			bits.add(Character.toUpperCase(channel.charAt(0)) + channel.substring(1));
		}
		String chatName = str(RT.getIn(via, "chat", "name"));
		String chatType = str(RT.getIn(via, "chat", "type"));
		if (chatName != null) bits.add("#" + chatName);
		else if (chatType != null) bits.add(chatType.toLowerCase(java.util.Locale.ROOT));
		String from = str(RT.getIn(via, "from", "global_name"));
		if (from == null) from = str(RT.getIn(via, "from", "username"));
		if (from != null) bits.add(from);
		return bits.isEmpty() ? null : String.join(" · ", bits);
	}

	private static String firstLine(String s) {
		return KeyShapes.titleLine(s, 48);
	}

	@SuppressWarnings("unchecked")
	private static AMap<ACell, ACell> asMap(ACell cell) {
		return (cell instanceof AMap<?, ?> m) ? (AMap<ACell, ACell>) m : null;
	}

	/**
	 * The root frame's current conversation, compacted stretches as segments
	 * over their archived turns, or null. Covia reads both of its storage
	 * formats: the legacy {@code conversation} and the append-only
	 * {@code history} whose {@code contextStart} marks where it begins.
	 */
	@SuppressWarnings("unchecked")
	private static AVector<ACell> conversationOf(ACell session) {
		if (!(RT.getIn(session, "frames") instanceof AVector<?> frames) || frames.isEmpty()) return null;
		if (!(frames.get(0) instanceof AMap<?, ?> root)) return null;
		try {
			return GoalTreeContext.archivedConversation((AMap<AString, ACell>) root);
		} catch (InvalidInputException e) {
			// A malformed frame shows nothing rather than a different conversation.
			return null;
		}
	}

	private static long latestTurnTs(AVector<ACell> conversation) {
		long ts = 0;
		for (long i = 0; i < conversation.count(); i++) {
			ACell turn = conversation.get(i);
			if (isSegment(turn)) {
				// A freshly compacted conversation is as recent as its archived turns.
				AVector<ACell> archived = archivedOf(turn);
				if (archived != null) ts = Math.max(ts, latestTurnTs(archived));
				continue;
			}
			ACell t = RT.getIn(turn, "ts");
			if (t instanceof CVMLong l) ts = Math.max(ts, l.longValue());
		}
		return ts;
	}

	/** Whether a conversation entry is a compacted segment rather than a live turn. */
	private static boolean isSegment(ACell entry) {
		return GoalTreeContext.isSegment(entry);
	}

	/** How many turns a compacted segment stands for. */
	private static long turnsOf(ACell segment) {
		return (RT.getIn(segment, "turns") instanceof CVMLong n) ? n.longValue() : 0;
	}

	/** A compacted segment's archived turns, or null. */
	@SuppressWarnings("unchecked")
	private static AVector<ACell> archivedOf(ACell segment) {
		return (RT.getIn(segment, "items") instanceof AVector<?> v) ? (AVector<ACell>) v : null;
	}

	/**
	 * Projects the raw conversation into display items: user and final-assistant
	 * messages, with the intermediate narration + tool steps of a turn grouped
	 * into an {@link Activity} placed just before the turn's final reply.
	 */
	private static List<Item> project(AVector<ACell> conversation, AString account) {
		List<Item> items = new ArrayList<>();
		List<Step> pending = new ArrayList<>();
		// Tool call id -> the call, captured from the assistant turn so the
		// following tool-result turn (matched by id) can show the tool and its input.
		Map<String, ToolCall> calls = new HashMap<>();
		for (long i = 0; i < conversation.count(); i++) {
			ACell turn = conversation.get(i);
			if (isSegment(turn)) {
				// Compacted: the summary stands in for the turns archived under it.
				flush(items, pending);
				String summary = str(RT.getIn(turn, "summary"));
				AVector<ACell> archived = archivedOf(turn);
				items.add(new Summary((summary != null) ? summary : "", turnsOf(turn),
					(archived != null) ? List.copyOf(project(archived, account)) : List.of()));
				continue;
			}
			String role = str(RT.getIn(turn, "role"));
			if (role == null) continue;
			String content = str(RT.getIn(turn, "content"));

			switch (role) {
				case ROLE_USER -> {
					// A tracked call's late outcome comes as a user turn the venue marks:
					// it is a step of the work, shown with the reply it leads to.
					Step late = Agent.SOURCE_TOOL_OUTCOME.equals(RT.getIn(turn, Agent.K_SOURCE))
						? lateOutcome(RT.getIn(turn, "content")) : null;
					if (late != null) {
						settle(items, pending, RT.getIn(turn, "content"), late);
						pending.add(late);
						continue;
					}
					flush(items, pending);
					// A channel-delivered message (Discord, Telegram …) is stored as a
					// structured {text, via} map, not a string: show its text and say
					// where it came from.
					ACell raw = RT.getIn(turn, "content");
					String text = contentText(raw);
					if (notBlank(text)) items.add(new Message(ROLE_USER, text, origin(turn, raw, account), false,
						isRequest(turn), claimed(turn, raw, account)));
				}
				case ROLE_ASSISTANT -> {
					if (hasToolCalls(turn)) {
						if (notBlank(content)) pending.add(new Step(false, "", content, false, null));
						recordToolCalls(turn, calls);
					} else {
						flush(items, pending);
						// Nothing said: the assistant ended its turn without a reply, which shows as such.
						items.add((notBlank(content) && CVMBool.TRUE.equals(RT.getIn(turn, Fields.INTERRUPTED)))
							? Message.interrupted(content) : new Message(ROLE_ASSISTANT, notBlank(content) ? content : ""));
					}
				}
				case ROLE_TOOL -> {
					String id = str(RT.getIn(turn, "id"));
					ToolCall call = (id != null) ? calls.get(id) : null;
					String name = (call != null && call.name() != null) ? call.name() : str(RT.getIn(turn, "name"));
					boolean error = CVMBool.TRUE.equals(RT.getIn(turn, "isError"));
					String input = (call != null && call.input() != null) ? renderContent(call.input()) : null;
					pending.add(new Step(true, (name != null) ? name : "tool", toolResult(turn), error, input));
				}
				default -> {
					// system and any other roles are not shown
				}
			}
		}
		flush(items, pending);
		return items;
	}

	/**
	 * A tracked call's late outcome as the step it completes: named by the tool
	 * the model called (else its operation), showing the result, or the error
	 * when the job did not complete, which makes it a failed step. Null when
	 * the content is not an outcome record.
	 */
	/** Whether {@code s} is one of the venue's own exchanges ({@link #VENUE_DELIVERIES}), not the agent's work. */
	public static boolean fromHome(Step s) {
		return s.tool() && s.title() != null && VENUE_DELIVERIES.contains(s.title());
	}

	/**
	 * The earlier step a late outcome completes, the call that was still
	 * running as that job, now shows the outcome too, as {@code settledLater},
	 * so it no longer reads as running. Matched by the job id, which the
	 * venue's "still running as job" result names.
	 */
	private static void settle(List<Item> items, List<Step> pending, ACell content, Step late) {
		String job = Ids.text(RT.getIn(content, "jobId"));
		if (job == null) return;
		String hex = job.toLowerCase(java.util.Locale.ROOT);
		if (hex.startsWith("0x")) hex = hex.substring(2);
		if (hex.isEmpty()) return;
		if (settleIn(pending, hex, late)) return;
		for (int i = items.size() - 1; i >= 0; i--) {
			if (items.get(i) instanceof Activity a) {
				List<Step> steps = new ArrayList<>(a.steps());
				if (settleIn(steps, hex, late)) {
					items.set(i, new Activity(List.copyOf(steps)));
					return;
				}
			}
		}
	}

	private static boolean settleIn(List<Step> steps, String jobHex, Step late) {
		for (int i = steps.size() - 1; i >= 0; i--) {
			Step s = steps.get(i);
			if (s.tool() && s.error() && !s.settledLater() && s.detail() != null
					&& s.detail().toLowerCase(java.util.Locale.ROOT).contains(jobHex)) {
				steps.set(i, new Step(true, s.title(), late.detail(), late.error(), s.call(), true));
				return true;
			}
		}
		return false;
	}

	static Step lateOutcome(ACell content) {
		if (!(content instanceof AMap<?, ?>)) return null;
		String status = str(RT.getIn(content, Fields.STATUS));
		if (status == null) return null;
		String tool = str(RT.getIn(content, Fields.TOOL_NAME));
		if (tool == null) tool = str(RT.getIn(content, Fields.OPERATION));
		boolean complete = Status.COMPLETE.toString().equals(status);
		ACell shown = RT.getIn(content, complete ? Fields.RESULT : Fields.ERROR);
		String detail = (shown != null) ? renderContent(shown) : status;
		return new Step(true, (tool != null) ? tool : "tool", detail, !complete, null);
	}

	/** Captures {@code id -> call} for each call on an assistant turn. */
	private static void recordToolCalls(ACell turn, Map<String, ToolCall> calls) {
		if (!(RT.getIn(turn, "toolCalls") instanceof AVector<?> requested)) return;
		for (long i = 0; i < requested.count(); i++) {
			ACell call = requested.get(i);
			String id = str(RT.getIn(call, "id"));
			if (id == null) continue;
			calls.put(id, ToolCall.of(str(RT.getIn(call, "name")), RT.getIn(call, "arguments")));
		}
	}

	/** A tool turn's result: its {@code content}, or its {@code structuredContent}. */
	private static String toolResult(ACell turn) {
		String content = renderContent(RT.getIn(turn, "content"));
		if (notBlank(content)) return content;
		ACell structured = RT.getIn(turn, "structuredContent");
		return (structured != null) ? renderContent(structured) : content;
	}

	private static void flush(List<Item> items, List<Step> pending) {
		if (!pending.isEmpty()) {
			items.add(new Activity(List.copyOf(pending)));
			pending.clear();
		}
	}

	private static boolean hasToolCalls(ACell turn) {
		return RT.getIn(turn, "toolCalls") instanceof AVector<?> v && !v.isEmpty();
	}

	private static String str(ACell cell) {
		AString s = RT.ensureString(cell);
		return (s != null) ? s.toString() : null;
	}

	private static boolean notBlank(String s) {
		return s != null && !s.isBlank();
	}

	/**
	 * A tool input or result rendered for display: strings verbatim, structures
	 * as JSON. The live turn renders event payloads the same way, so a step
	 * built as it happens equals the step projected from the stored turn.
	 */
	public static String renderContent(ACell content) {
		if (content == null) return "";
		if (content instanceof AString s) return s.toString();
		return JSON.toStringPretty(content);
	}
}
