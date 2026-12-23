package tau.chat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.AgentEvents;

/**
 * The turn each conversation is in now, kept from the venue's live agent
 * events for every agent, so a chat opened while its assistant is at work
 * shows what the assistant is doing and since when. The venue's event tap does
 * not replay, so this follows it from the venue's start, as
 * {@link AgentActivity} does.
 *
 * <p>No step's input or result is kept, since those can hold key-like text.
 * A turn is gone once its cycle ends, or its agent's run starts, ends or
 * changes status. Thread-safe: events arrive on the venue's threads.
 */
public final class TurnsInFlight {

	private static final class Followed {
		final LiveTurn turn = new LiveTurn();
		long seq;
	}

	/** Agent address → session → its turn. */
	private final Map<AString, Map<Blob, Followed>> turns = new HashMap<>();

	/** Applies one event from the venue's tap. Never waits on anything but a brief lock. */
	public synchronized void apply(AgentEvents.Event event) {
		AString type = event.type();
		AString agent = event.address();
		if (AgentEvents.RUN_START.equals(type) || AgentEvents.RUN_END.equals(type) || AgentEvents.STATUS.equals(type)) {
			turns.remove(agent);
			return;
		}
		if (!(RT.getIn(event.data(), Fields.SESSION_ID) instanceof Blob session)) return;
		if (AgentEvents.CYCLE_END.equals(type)) {
			Map<Blob, Followed> its = turns.get(agent);
			if (its != null) its.remove(session);
			return;
		}
		Map<Blob, Followed> its = turns.computeIfAbsent(agent, a -> new HashMap<>());
		if (AgentEvents.CYCLE_START.equals(type)) its.remove(session);
		// Made by any event, so a turn that began before this followed the tap is shown too
		Followed followed = its.computeIfAbsent(session, s -> new Followed());
		followed.turn.accepted();
		followed.turn.apply(event, label(event));
		followed.turn.forgetSteps();
		followed.seq = event.seq();
	}

	/** The turn the session is in now, to go on applying events to, or null when none is known. */
	public synchronized LiveTurn join(AString ownerDID, AString agentId, Blob session) {
		Map<Blob, Followed> its = turns.get(AgentEvents.address(ownerDID, agentId));
		Followed followed = (its == null) ? null : its.get(session);
		return (followed == null) ? null : followed.turn.joined(followed.seq);
	}

	/** The sessions the agent is in a turn for now. */
	public synchronized List<Blob> sessions(AString ownerDID, AString agentId) {
		Map<Blob, Followed> its = turns.get(AgentEvents.address(ownerDID, agentId));
		return (its == null) ? List.of() : List.copyOf(its.keySet());
	}

	/** The venue's own label for a tool call, or null for its plain name. */
	private static String label(AgentEvents.Event event) {
		ACell label = RT.getIn(event.data(), Fields.ACTIVITY_LABEL);
		return (label == null) ? null : label.toString();
	}
}
