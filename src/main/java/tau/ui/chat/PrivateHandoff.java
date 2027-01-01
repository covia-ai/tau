package tau.ui.chat;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

import convex.core.data.ACell;
import convex.core.lang.RT;
import tau.SessionHistory;
import tau.model.AgentRef;
import tau.model.PrivateAgent;

/**
 * The check-before-you-send card's "ask your private agent instead": which
 * private agent is offered, and handing the message to it. The chat switches
 * to that agent first, which binds in the background; the message waits here
 * and is sent as the owner's only once the chat on screen is that agent's, so
 * it never reaches the agent the owner was talking to. A switch that lands on
 * another agent, or fails, drops it.
 */
public final class PrivateHandoff {

	/** A message waiting for the chat with {@code agentId} to be bound. */
	private record Pending(String agentId, String text, Consumer<String> into) {
	}

	private Pending pending;

	/**
	 * The private agent to offer: among {@code agents}, other than
	 * {@code currentId} (the chat on screen), one whose record ({@code recordOf})
	 * is still {@linkplain PrivateAgent.State#PRIVATE private}; of several, the
	 * one used most recently, then the first by name. Null when there is none.
	 * Reads only the records given.
	 */
	public static String choose(List<AgentRef> agents, Function<String, ACell> recordOf, String currentId) {
		String best = null;
		String bestName = null;
		long bestUsed = -1;
		if (agents == null) return null;
		for (AgentRef a : agents) {
			if (a == null || a.id() == null || a.id().equals(currentId)) continue;
			ACell record = recordOf.apply(a.id());
			if (PrivateAgent.state(RT.getIn(record, "config")) != PrivateAgent.State.PRIVATE) continue;
			List<SessionHistory.Session> sessions = SessionHistory.sessionsOf(record);
			long used = sessions.isEmpty() ? 0 : sessions.getFirst().lastTs();
			String name = (a.name() != null) ? a.name().toLowerCase(Locale.ROOT) : a.id().toLowerCase(Locale.ROOT);
			boolean better = best == null || used > bestUsed
				|| (used == bestUsed && (name.compareTo(bestName) < 0 || (name.equals(bestName) && a.id().compareTo(best) < 0)));
			if (better) {
				best = a.id();
				bestName = name;
				bestUsed = used;
			}
		}
		return best;
	}

	/**
	 * Sends {@code text} to {@code agentId}: at once through {@code send} when
	 * that agent's chat is already on screen ({@code currentId}), else held
	 * while {@code switchTo} switches the chat to it, until {@link #bound}.
	 * On the event thread.
	 */
	public void ask(String agentId, String text, String currentId, Consumer<String> switchTo, Consumer<String> send) {
		if (agentId == null || text == null || text.isBlank()) return;
		if (agentId.equals(currentId)) {
			pending = null;
			send.accept(text);
			return;
		}
		pending = new Pending(agentId, text, null);
		switchTo.accept(agentId);
	}

	/**
	 * As {@link #ask}, for words the owner has still to send: {@code put} puts
	 * them in {@code agentId}'s message box once its chat is on screen.
	 */
	public void write(String agentId, String text, String currentId, Consumer<String> switchTo, Consumer<String> put) {
		if (agentId == null || text == null || text.isBlank()) return;
		if (agentId.equals(currentId)) {
			pending = null;
			put.accept(text);
			return;
		}
		pending = new Pending(agentId, text, put);
		switchTo.accept(agentId);
	}

	/**
	 * The chat on screen is now bound to {@code agentId}: the message held for
	 * it goes through {@code send}, or into the box if it was only written
	 * ({@link #write}); one held for another agent is dropped, since the switch
	 * it waited for was overtaken. On the event thread.
	 *
	 * @return the words dropped, for the owner to keep, or null
	 */
	public String bound(String agentId, Consumer<String> send) {
		Pending p = pending;
		if (p == null || !p.agentId().equals(agentId)) return drop();
		pending = null;
		(p.into() != null ? p.into() : send).accept(p.text());
		return null;
	}

	/** The switch failed or was called off: nothing held is sent. Returns the words dropped, for the owner to keep, or null. */
	public String drop() {
		Pending p = pending;
		pending = null;
		return (p == null) ? null : p.text();
	}

	/** Whether a message is waiting for its chat. */
	boolean waiting() {
		return pending != null;
	}
}
