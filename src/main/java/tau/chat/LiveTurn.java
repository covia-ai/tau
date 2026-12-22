package tau.chat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import tau.SessionHistory;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.AgentEvents;

/**
 * The turn in flight, as the owner should see it: the steps the assistant has
 * taken so far — its narration and each tool call, in order — and a one-line
 * status for the pending-reply bubble, both built from the venue's live agent
 * events. No Swing here, so the mapping from events to what is shown is
 * testable on its own.
 *
 * <p>The steps are the {@link SessionHistory.Step}s the stored turn projects
 * to once the reply lands — the tool's own name as the title, inputs and
 * results rendered the same way — so the chip built live can stand as the
 * transcript's chip without being rebuilt.
 *
 * <p>The reply itself shows as the model writes it ({@link #reply()}), each
 * event replacing the text so far. When the model call then fails, the text
 * that had arrived is an {@linkplain #interrupted() interrupted} reply, which
 * the venue also keeps in the conversation.
 *
 * <p>Only what the venue sends is shown; the status is never manufactured from
 * elapsed time. A model call is "Thinking…", a tool call is its display name
 * — followed, while it runs, by the latest step its operation reports, such
 * as Claude Code's — and when the assistant narrates a step its own words are
 * the status.
 */
public final class LiveTurn {

	public static final String PREPARING = "Preparing…";
	public static final String WORKING = "Working…";
	public static final String THINKING = "Thinking…";
	/** The reply's own words are arriving. */
	public static final String WRITING = "Writing…";
	/** The status is one line; longer narration is cut at a word. */
	static final int STATUS_CHARS = 90;
	/**
	 * The field of a {@code tool:start} or {@code tool:progress} event that
	 * names the call's job, so the owner can stop that call alone. The venue
	 * does not send it yet (covia-ai/covia#778); until it does, no call has a
	 * job here.
	 */
	public static final String JOB = "job";
	/**
	 * Why Tau cancels a call the owner stopped. The venue makes it the job's
	 * error and the call's result, so the model, the Jobs screen and the
	 * turn's steps all read it; Tau knows a step was stopped, not failed, by it.
	 */
	public static final String STOP_REASON = "Stopped by the owner in the chat";

	/** Whether a finished tool step was one the owner stopped. */
	public static boolean stopped(SessionHistory.Step s) {
		return s != null && s.tool() && s.error() && s.detail() != null && s.detail().contains(STOP_REASON);
	}

	private final List<SessionHistory.Step> steps = new ArrayList<>();
	/** Tool call id → index of its running step, until its result arrives. */
	private final Map<String, Integer> running = new HashMap<>();
	/** Tool call id → its status label, for the progress it reports while it runs. */
	private final Map<String, String> labels = new HashMap<>();
	/** Tool call id → the tool's own name, until its result arrives. */
	private final Map<String, String> tools = new HashMap<>();
	/** Tool call id → the call's job, once an event names it, until its result arrives. */
	private final Map<String, String> jobs = new HashMap<>();
	private String status = PREPARING;
	private Phase phase = Phase.PREPARING;
	/** Agent calls asked so far this turn: each gets one spark out, none back. */
	private int delegations;
	/** Tool call id → when it started, on {@link #clock}, until its result arrives. */
	private final Map<String, Long> startedAt = new HashMap<>();
	/** The text of the reply being written, or null while there is none to show. */
	private String reply;
	/** Whether the model call writing {@link #reply} failed part way. */
	private boolean interrupted;
	/** Whether a model call is being answered. */
	private boolean asking;
	/** When the model last sent anything, or was asked, on {@link #clock}. */
	private long heardAt;
	/** When the turn began, on {@link #clock}. */
	private final long begunAt;
	/** Events up to this one, by {@link AgentEvents.Event#seq()}, are already in a turn {@linkplain #joined joined} part way. */
	private long joinedAt = -1;
	/** Nanoseconds, monotonic: {@link System#nanoTime()} outside tests. */
	private final java.util.function.LongSupplier clock;

	public LiveTurn() {
		this(System::nanoTime);
	}

	LiveTurn(java.util.function.LongSupplier clock) {
		this(clock, clock.getAsLong());
	}

	private LiveTurn(java.util.function.LongSupplier clock, long begunAt) {
		this.clock = clock;
		this.begunAt = begunAt;
	}

	/**
	 * This turn for a chat that joins it part way, after event {@code seq}:
	 * what it is doing now, since when, and the reply so far, but none of the
	 * steps before, which the venue's record of the conversation already shows.
	 */
	LiveTurn joined(long seq) {
		LiveTurn t = new LiveTurn(clock, begunAt);
		t.joinedAt = seq;
		t.status = status;
		t.phase = phase;
		t.reply = reply;
		t.interrupted = interrupted;
		t.asking = asking;
		t.heardAt = heardAt;
		t.labels.putAll(labels);
		t.tools.putAll(tools);
		t.jobs.putAll(jobs);
		t.startedAt.putAll(startedAt);
		return t;
	}

	/** Forgets the steps so far, for a turn followed only to be {@link #joined}. What is running stays known. */
	void forgetSteps() {
		steps.clear();
		running.clear();
	}

	/** When the turn began, in {@link System#nanoTime()}'s terms. */
	public long begunAt() {
		return begunAt;
	}

	/**
	 * A tool call still running: the model's id for the call, its label, the
	 * tool's own name, how long it has run, and its job, or null while no
	 * event has named one.
	 */
	public record Running(String id, String label, String tool, long millis, String job) {
		/** A call known only by its label and time. */
		public Running(String label, long millis) {
			this(null, label, null, millis, null);
		}
	}

	/**
	 * The tool call that has been running longest and has not returned, or
	 * null when none is: what the bubble names, with its own time, once a step
	 * runs long. Only calls seen starting count.
	 */
	public Running longestRunning() {
		String oldest = null;
		long since = Long.MAX_VALUE;
		for (Map.Entry<String, Long> e : startedAt.entrySet()) {
			if (e.getValue() < since) {
				since = e.getValue();
				oldest = e.getKey();
			}
		}
		if (oldest == null) return null;
		return new Running(oldest, labels.get(oldest), tools.get(oldest), (clock.getAsLong() - since) / 1_000_000,
			jobs.get(oldest));
	}

	/** The reply's text so far, as Markdown, or null while the model has written none. */
	public String reply() {
		return reply;
	}

	/** Whether the reply broke off: {@link #reply()} is then all that arrived. */
	public boolean interrupted() {
		return interrupted;
	}

	/**
	 * How long the model being asked has sent nothing at all, in milliseconds;
	 * 0 while no model call is running. Thinking the provider doesn't show
	 * counts as something sent.
	 */
	public long silentMillis() {
		return asking ? (clock.getAsLong() - heardAt) / 1_000_000 : 0;
	}

	/**
	 * What the turn is doing, for the character beside the step line: the
	 * request just in, a model call, a tool running, or another agent asked.
	 */
	public enum Phase {
		PREPARING, THINKING, WORKING, DELEGATING
	}

	/** The turn's phase, from the same events as the status. */
	public Phase phase() {
		return phase;
	}

	/** How many times this turn has asked another agent so far. */
	public int delegations() {
		return delegations;
	}

	/**
	 * Whether a tool call asks another agent: an agent request or message, an
	 * agent-to-agent call, or a coding agent run (Claude Code), by the tool's name.
	 */
	public static boolean asksAnAgent(String tool) {
		if (tool == null) return false;
		String t = tool.toLowerCase(java.util.Locale.ROOT).replace(':', '_').replace('/', '_');
		return t.startsWith("agent_request") || t.startsWith("agent_message") || t.startsWith("agent_chat")
			|| t.startsWith("a2a_") || t.contains("claude_code_run") || t.endsWith("_ask");
	}

	/** The one-line status for the bubble. */
	public String status() {
		return status;
	}

	/** The steps so far as a transcript item, or null before the first step. */
	public SessionHistory.Activity activity() {
		return steps.isEmpty() ? null : new SessionHistory.Activity(List.copyOf(steps));
	}

	/** The venue accepted the message; only worth saying while nothing else has happened. */
	public boolean accepted() {
		// Preparing… then Working…: still the request coming in, for the character.
		return PREPARING.equals(status) && setStatus(WORKING);
	}

	/**
	 * Applies one agent event. {@code toolLabel} is the display name for a tool
	 * call's status line ("Moltbook home…"), or null to fall back to the tool's
	 * name; the step itself keeps the tool's own name, as the stored turn does.
	 *
	 * @return true when something the owner sees changed
	 */
	public boolean apply(AgentEvents.Event event, String toolLabel) {
		if (event.seq() <= joinedAt) return false;
		AString type = event.type();
		if (AgentEvents.INFERENCE_START.equals(type)) {
			phase = Phase.THINKING;
			asking = true;
			heardAt = clock.getAsLong();
			boolean cleared = setReply(null, false);
			return setStatus(THINKING) || cleared;
		}
		if (AgentEvents.INFERENCE_PROGRESS.equals(type)) return progressed(event.data());
		if (AgentEvents.INFERENCE_END.equals(type)) return answered(event.data());
		if (AgentEvents.TOOL_START.equals(type)) return toolStarted(event.data(), toolLabel);
		if (AgentEvents.TOOL_PROGRESS.equals(type)) return toolProgressed(event.data());
		if (AgentEvents.TOOL_RESULT.equals(type)) return toolFinished(event.data());
		return false;
	}

	/**
	 * The model has sent something. Text of a goal's own frame, which carries a
	 * depth, is work on the way and not the reply, so only its arrival counts.
	 */
	private boolean progressed(AMap<AString, ACell> data) {
		heardAt = clock.getAsLong();
		String content = str(RT.getIn(data, Fields.CONTENT));
		if (inner(data) || content == null || content.isBlank()) return false;
		boolean written = setReply(content, false);
		return setStatus(WRITING) || written;
	}

	/** The model call ended: with narration and tool calls, with the reply, or broken off. */
	private boolean answered(AMap<AString, ACell> data) {
		asking = false;
		if (narrated(data)) {
			setReply(null, false);
			return true;
		}
		if (inner(data)) return false;
		boolean tools = RT.getIn(data, "toolCalls") instanceof AVector<?> calls && !calls.isEmpty();
		String content = tools ? null : str(RT.getIn(data, Fields.CONTENT));
		if (content != null && content.isBlank()) content = null;
		return setReply(content, content != null && RT.getIn(data, Fields.ERROR) != null);
	}

	private static boolean inner(AMap<AString, ACell> data) {
		return RT.getIn(data, Fields.DEPTH) != null;
	}

	private boolean setReply(String text, boolean broken) {
		if (interrupted == broken && java.util.Objects.equals(text, reply)) return false;
		reply = text;
		interrupted = broken;
		return true;
	}

	/**
	 * A reply that asks for tools and says something on the way is narration:
	 * a step of its own and the best status there is. A reply with no tool
	 * calls is the answer.
	 */
	private boolean narrated(AMap<AString, ACell> data) {
		if (!(RT.getIn(data, "toolCalls") instanceof AVector<?> calls) || calls.isEmpty()) return false;
		String content = str(RT.getIn(data, "content"));
		if (content == null || content.isBlank()) return false;
		steps.add(new SessionHistory.Step(false, "", content, false, null));
		setStatus(oneLine(content));
		return true;
	}

	private boolean toolStarted(AMap<AString, ACell> data, String toolLabel) {
		SessionHistory.ToolCall started = SessionHistory.ToolCall.of(
			str(RT.getIn(data, "name")), RT.getIn(data, "detail", "input"));
		String title = (started.name() != null) ? started.name() : "tool";
		if (asksAnAgent(title)) {
			phase = Phase.DELEGATING;
			delegations++;
		} else {
			phase = Phase.WORKING;
		}
		ACell input = started.input();
		String call = (input != null) ? SessionHistory.renderContent(input) : null;
		steps.add(new SessionHistory.Step(true, title, null, false, call));
		String id = str(RT.getIn(data, "id"));
		String label = (toolLabel != null && !toolLabel.isBlank()) ? toolLabel : title.replace('_', ' ');
		if (id != null) {
			running.put(id, steps.size() - 1);
			labels.put(id, label);
			tools.put(id, title);
			startedAt.put(id, clock.getAsLong());
			noteJob(id, data);
		}
		setStatus(label + "…");
		return true;
	}

	/**
	 * What a running tool's operation is doing, in its own words — the
	 * progress message, Claude Code's latest step say — after the tool's own
	 * label. Not a step of its own: the stored turn has none. Only for a call
	 * seen starting and not yet finished.
	 */
	private boolean toolProgressed(AMap<AString, ACell> data) {
		String id = str(RT.getIn(data, "id"));
		String label = labels.get(id);
		if (label != null) noteJob(id, data);
		String doing = str(RT.getIn(data, "message"));
		if (label == null || doing == null || doing.isBlank()) return false;
		return setStatus(oneLine(label + " · " + oneLine(doing)));
	}

	/**
	 * The result completes its running step, found by call id, else the latest
	 * unfinished step of that name. A result whose start was missed still
	 * shows, as a finished step.
	 */
	private boolean toolFinished(AMap<AString, ACell> data) {
		String id = str(RT.getIn(data, "id"));
		String name = str(RT.getIn(data, "name"));
		boolean error = CVMBool.TRUE.equals(RT.getIn(data, "isError"));
		String result = SessionHistory.renderContent(RT.getIn(data, "detail", "result"));
		boolean known = false;
		if (id != null) {
			labels.remove(id);
			known = tools.remove(id) != null;
			jobs.remove(id);
			startedAt.remove(id);
		}
		Integer at = (id != null) ? running.remove(id) : null;
		// A call from before the chat joined the turn: the record shows that step
		if (at == null && known) return false;
		if (at == null) at = latestRunning(name);
		if (at == null) {
			steps.add(new SessionHistory.Step(true, (name != null) ? name : "tool", result, error, null));
			return true;
		}
		SessionHistory.Step started = steps.get(at);
		steps.set(at, new SessionHistory.Step(true, started.title(), result, error, started.call()));
		return true;
	}

	/** Keeps the job an event names for a running call; the first one named stands. */
	private void noteJob(String id, AMap<AString, ACell> data) {
		ACell cell = RT.getIn(data, JOB);
		String job = (cell instanceof convex.core.data.ABlob b) ? b.toHexString() : str(cell);
		if (job != null && !job.isBlank()) jobs.putIfAbsent(id, job);
	}

	private Integer latestRunning(String name) {
		for (int i = steps.size() - 1; i >= 0; i--) {
			SessionHistory.Step s = steps.get(i);
			if (s.tool() && s.detail() == null && (name == null || name.equals(s.title()))) return i;
		}
		return null;
	}

	private boolean setStatus(String text) {
		if (text == null || text.isBlank() || text.equals(status)) return false;
		status = text;
		return true;
	}

	/** The first line of the narration, whitespace collapsed, cut at a word to fit the bubble. */
	static String oneLine(String text) {
		String line = null;
		for (String candidate : text.split("\\R")) {
			if (!candidate.isBlank()) {
				line = candidate.trim().replaceAll("\\s+", " ");
				break;
			}
		}
		if (line == null) return text.trim();
		if (line.length() <= STATUS_CHARS) return line;
		int cut = line.lastIndexOf(' ', STATUS_CHARS);
		if (cut < STATUS_CHARS / 2) cut = STATUS_CHARS;
		return line.substring(0, cut).stripTrailing() + "…";
	}

	private static String str(ACell cell) {
		AString s = RT.ensureString(cell);
		return (s != null) ? s.toString() : null;
	}
}
