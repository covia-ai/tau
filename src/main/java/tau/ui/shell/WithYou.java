package tau.ui.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tau.Inbox;
import tau.model.AgentRef;

/**
 * The sidebar's "With you" group: the agents working with you now, built only
 * from what the venue reports (your agents, their run state, and the Inbox's
 * open requests), never invented. Tau, your main agent, comes first; then each
 * of your agents that is at work (its run state is running); then each with a
 * request waiting on you. An agent with nothing to show is left out, and past
 * {@link #MAX} rows the rest are counted for a "+N more" that opens Agents.
 *
 * <p>Connected tools reach the venue as you, through a named token, so a
 * request one of them makes is recorded as yours: there is nothing to tell it
 * apart by, and no row is made for it.
 */
public final class WithYou {

	/** At most this many rows, Tau's included. */
	public static final int MAX = 5;

	/** What an agent is doing, in the words the row shows. */
	public enum State {
		AT_WORK("at work"), IDLE("idle"), WAITING("waiting"), STARTING("starting");

		public final String words;

		State(String words) {
			this.words = words;
		}
	}

	/**
	 * One row: the agent's id and name, its state, whether it is Tau (your main
	 * agent, whose node is the accent), and the key its identity colour comes
	 * from, {@code <ownerDID>/g/<agentId>}, as on the Peers map.
	 */
	public record Row(String id, String name, State state, boolean main, String colourKey) {

		/** How the row is read out and its tooltip: "scout, at work". */
		public String spoken() {
			return name + ", " + state.words;
		}
	}

	/** The rows to show and how many more there are. */
	public record Rows(List<Row> shown, int more) {
		public static final Rows NONE = new Rows(List.of(), 0);

		public boolean isEmpty() {
			return shown.isEmpty();
		}
	}

	private WithYou() {
	}

	/** The main agent alone, before the venue is up to report any: there will be one. */
	public static Rows starting(String mainId, String name) {
		return new Rows(List.of(new Row(mainId, name, State.STARTING, true, mainId)), 0);
	}

	/**
	 * @param ownerDID the acting principal, whose agents these are; null before one is bound
	 * @param mainId   the main agent's id (Tau), or null
	 * @param agents   the acting principal's agents
	 * @param statuses each agent's run state by id ({@code RUNNING}, {@code SLEEPING}, …)
	 * @param requests the Inbox's requests, open and resolved
	 */
	public static Rows of(String ownerDID, String mainId, List<AgentRef> agents, Map<String, String> statuses,
			List<Inbox.Request> requests) {
		if (ownerDID == null || agents == null || agents.isEmpty()) return Rows.NONE;
		Set<String> waiting = Inbox.waitingAgents(ownerDID, requests);
		Map<String, String> runs = (statuses == null) ? Map.of() : statuses;
		Row main = null;
		List<Row> atWork = new ArrayList<>();
		List<Row> asking = new ArrayList<>();
		for (AgentRef a : agents) {
			State state = waiting.contains(a.id()) ? State.WAITING
				: "RUNNING".equals(runs.get(a.id())) ? State.AT_WORK : State.IDLE;
			boolean isMain = a.id().equals(mainId);
			String name = (a.name() == null || a.name().isBlank()) ? a.id() : a.name();
			Row row = new Row(a.id(), name, state, isMain, ownerDID + "/g/" + a.id());
			if (isMain) main = row;
			else if (state == State.AT_WORK) atWork.add(row);
			else if (state == State.WAITING) asking.add(row);
		}
		List<Row> all = new ArrayList<>();
		if (main != null) all.add(main);
		all.addAll(atWork);
		all.addAll(asking);
		if (all.size() <= MAX) return new Rows(List.copyOf(all), 0);
		return new Rows(List.copyOf(all.subList(0, MAX)), all.size() - MAX);
	}
}
