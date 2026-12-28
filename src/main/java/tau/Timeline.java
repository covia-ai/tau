package tau;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.api.Fields;
import covia.exception.InvalidInputException;
import covia.venue.Agent;

/**
 * An agent's timeline, read for what its model and tool calls were (Covia's
 * AGENT_LOOP.md, "Timeline Entry"). A turn that ran to its end, or failed, has
 * an entry with every model call it made, the model it asked for, and every
 * tool call with the operation it ran, a finished subgoal's among them, which
 * the chat keeps no more. A turn that is still running or was cut short by a
 * crash, one from before the venue kept its model calls, and most that were
 * stopped have none of that here: only the chat has theirs.
 */
final class Timeline {

	private final AVector<?> timeline;
	/** Each chat's entries, by when they began; read on first use. */
	private Map<String, NavigableMap<Long, ACell>> chats;

	/** The timeline in an agent's {@code record}, which may be null or have none. */
	Timeline(ACell record) {
		this.timeline = (RT.getIn(record, Agent.KEY_TIMELINE) instanceof AVector<?> v) ? v : null;
	}

	/** Every entry that has its turn's model calls, oldest first. */
	List<ACell> entries() {
		List<ACell> out = new ArrayList<>();
		for (long i = 0; timeline != null && i < timeline.count(); i++) {
			ACell entry = (ACell) timeline.get(i);
			if (!list(entry, Fields.INFERENCES).isEmpty()) out.add(entry);
		}
		return out;
	}

	/** The entry that holds what {@code turn}, from the conversation of chat {@code sessionId}, was part of; null for none. */
	ACell entryOf(String sessionId, ACell turn) {
		if (sessionId == null || !(RT.getIn(turn, Fields.TS) instanceof CVMLong at)) return null;
		if (CVMBool.TRUE.equals(RT.getIn(turn, Fields.INTERRUPTED))) return stoppedEntryOf(sessionId, at.longValue());
		if (chats == null) {
			chats = new HashMap<>();
			for (ACell entry : entries()) {
				String id = Ids.text(RT.getIn(entry, Fields.SESSION_ID));
				if (id != null) chats.computeIfAbsent(id, k -> new TreeMap<>()).put(time(entry, "start"), entry);
			}
		}
		NavigableMap<Long, ACell> entries = chats.get(sessionId);
		Map.Entry<Long, ACell> last = (entries == null) ? null : entries.floorEntry(at.longValue());
		return (last != null && at.longValue() <= time(last.getValue(), "end")) ? last.getValue() : null;
	}

	/**
	 * The entry that holds the calls of the stopped reply that joined chat
	 * {@code sessionId} at {@code at}; null for none. It joins as its turn is
	 * recorded or just after, when the next turn may have begun, and the entry
	 * of a stopped turn has its calls only sometimes.
	 */
	private ACell stoppedEntryOf(String sessionId, long at) {
		ACell own = null;
		for (long i = 0; timeline != null && i < timeline.count(); i++) {
			ACell entry = (ACell) timeline.get(i);
			if (sessionId.equals(Ids.text(RT.getIn(entry, Fields.SESSION_ID))) && time(entry, "start") < at) own = entry;
		}
		if (own == null || modelCalls(own).isEmpty()) return null;
		return (at <= time(own, "end") || CVMBool.TRUE.equals(RT.getIn(own, Fields.CANCELLED))) ? own : null;
	}

	/** The model calls of an entry, or of a subgoal's {@link Call#frame}, in order. */
	static List<ACell> modelCalls(ACell frame) {
		return list(frame, Fields.INFERENCES);
	}

	/**
	 * The tool calls that {@code modelCall}'s reply asked for, in order. The
	 * venue records them in the order asked, each as it ends, so one that it
	 * didn't run, or didn't finish, has no record of its own.
	 */
	static List<Call> calls(ACell modelCall) {
		List<ACell> asked = list(RT.getIn(modelCall, Fields.REPLY), AbstractLLMAdapter.K_TOOL_CALLS);
		List<ACell> ran = list(modelCall, Fields.CALLS);
		List<Call> out = new ArrayList<>();
		// Of a reply that reached its length limit the venue runs nothing: it asks again
		if (ran.isEmpty() && "length".equalsIgnoreCase(text(RT.getIn(modelCall, Fields.REPLY), AbstractLLMAdapter.K_FINISH_REASON))) return out;
		for (int i = 0; i < Math.max(asked.size(), ran.size()); i++) {
			ACell request = (i < asked.size()) ? asked.get(i) : null;
			ACell record = (i < ran.size()) ? ran.get(i) : null;
			if (request != null && record != null && same(request, record, Fields.ID) && same(request, record, Fields.NAME)) {
				out.add(Call.of(request, record));
				continue;
			}
			if (request != null) out.add(Call.of(request, null));
			// One the venue read from the reply's words has no request beside it
			if (record != null) out.add(new Call(text(record, Fields.NAME), null, record));
		}
		return out;
	}

	/**
	 * One tool call, seen through {@code invoke_tool} to the tool it asked for.
	 *
	 * @param name   the tool, or null when the call named none
	 * @param input  what the tool was given; null when that can't be read
	 * @param record what the venue recorded of the call; null for none
	 */
	record Call(String name, ACell input, ACell record) {

		private static final String INVOKE_TOOL = "invoke_tool";

		/** The call a reply's {@code request} makes. */
		static Call of(ACell request, ACell record) {
			String name = text(request, Fields.NAME);
			ACell input = arguments(RT.getIn(request, AbstractLLMAdapter.K_ARGUMENTS));
			if (!INVOKE_TOOL.equals(name)) return new Call(name, input, record);
			// The venue runs a call wrapped once too often as the one inside, but keeps the reply as it came
			if (RT.getIn(input, Fields.NAME) == null && RT.getIn(input, Fields.INPUT) instanceof AMap<?, ?> inner
				&& RT.getIn(inner, Fields.NAME) != null) input = inner;
			return new Call(text(input, Fields.NAME), (input == null) ? null : arguments(RT.getIn(input, Fields.INPUT)), record);
		}

		/** The operation the venue says the call ran. Null for one of the harness's own, for a name no tool had, and when it says none. */
		String operation() {
			return text(record, Fields.OPERATION);
		}

		/** The call's result as a conversation holds one; null when the venue recorded none. */
		ACell outcome() {
			ACell result = RT.getIn(record, Fields.RESULT);
			if (result == null) return null;
			return Maps.of((result instanceof AString) ? AbstractLLMAdapter.K_CONTENT : AbstractLLMAdapter.K_STRUCTURED_CONTENT, result,
				AbstractLLMAdapter.K_IS_ERROR, CVMBool.create(CVMBool.TRUE.equals(RT.getIn(record, AbstractLLMAdapter.K_IS_ERROR))));
		}

		/** A finished subgoal's own model calls, in the shape of an entry; null for any other call. */
		ACell frame() {
			return RT.getIn(record, Fields.FRAME);
		}
	}

	/** A call's arguments as the venue reads them, none being an empty map; null for what it would not have run. */
	private static ACell arguments(ACell raw) {
		try {
			return AbstractLLMAdapter.parseToolArguments(raw);
		} catch (InvalidInputException e) {
			return null;
		}
	}

	/** The list under {@code key}, empty when there is none. */
	private static List<ACell> list(ACell from, AString key) {
		List<ACell> out = new ArrayList<>();
		if (RT.getIn(from, key) instanceof AVector<?> v) {
			for (long i = 0; i < v.count(); i++) out.add((ACell) v.get(i));
		}
		return out;
	}

	private static boolean same(ACell a, ACell b, AString key) {
		return java.util.Objects.equals(RT.getIn(a, key), RT.getIn(b, key));
	}

	private static long time(ACell from, String key) {
		return (RT.getIn(from, key) instanceof CVMLong t) ? t.longValue() : 0;
	}

	private static String text(ACell from, AString key) {
		AString s = RT.ensureString(RT.getIn(from, key));
		return (s == null) ? null : s.toString();
	}
}
