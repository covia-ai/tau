package tau.chat;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.lang.RT;
import covia.venue.AgentEvents;

/**
 * The tool call each agent is in now, kept from the venue's live agent events
 * for every agent, so the Agent tab can say what a running agent is waiting
 * on, however long ago the call began (#42). The venue keeps no such record
 * and its event tap does not replay, so this follows the tap from the venue's
 * start.
 *
 * <p>Only a call's display name and start time are kept, never its input or
 * result: those can hold key-like text. A call ends with its result; every
 * call of an agent ends when its run starts or ends or its status changes, so
 * a call interrupted by a stop or a failure does not linger. With calls in
 * parallel the oldest is the one shown. Thread-safe: events arrive on the
 * venue's threads.
 */
public final class AgentActivity {

	/** A tool call in progress: its display name, and when it began (venue time, ms). */
	public record Call(String label, long startedAt) {
	}

	/** Agent address → call id → call. */
	private final Map<AString, Map<String, Call>> calls = new ConcurrentHashMap<>();

	/** Applies one event from the venue's tap. Never blocks. */
	public void apply(AgentEvents.Event event) {
		AString type = event.type();
		AString agent = event.address();
		if (AgentEvents.TOOL_START.equals(type)) {
			String id = str(RT.getIn(event.data(), "id"));
			if (id == null) return;
			calls.computeIfAbsent(agent, a -> new ConcurrentHashMap<>()).put(id, new Call(label(event), event.ts()));
		} else if (AgentEvents.TOOL_RESULT.equals(type)) {
			String id = str(RT.getIn(event.data(), "id"));
			Map<String, Call> running = calls.get(agent);
			if (id != null && running != null) running.remove(id);
		} else if (AgentEvents.RUN_START.equals(type) || AgentEvents.RUN_END.equals(type)
				|| AgentEvents.STATUS.equals(type)) {
			calls.remove(agent);
		}
	}

	/** The oldest call {@code agentId} of {@code ownerDID} is in now, or null when it is in none. */
	public Call current(AString ownerDID, AString agentId) {
		Map<String, Call> running = calls.get(AgentEvents.address(ownerDID, agentId));
		if (running == null) return null;
		Call oldest = null;
		for (Call c : running.values()) {
			if (oldest == null || c.startedAt() < oldest.startedAt()) oldest = c;
		}
		return oldest;
	}

	/** The venue's activity label for the call, else the tool's name in words. */
	private static String label(AgentEvents.Event event) {
		String label = str(RT.getIn(event.data(), "activityLabel"));
		if (label != null && !label.isBlank()) return label;
		String name = str(RT.getIn(event.data(), "name"));
		return (name == null) ? "a tool" : name.replace('_', ' ');
	}

	private static String str(ACell cell) {
		AString s = RT.ensureString(cell);
		return (s != null) ? s.toString() : null;
	}
}
