package tau.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tau.Inbox;
import tau.model.AgentRef;

/** "With you" is built only from the agents, their run states and the Inbox's requests it is given. */
class WithYouTest {

	private static final String ME = "did:key:z6MkOwner";

	@Test
	void anEmptyModelShowsNothing() {
		assertTrue(WithYou.of(ME, "tau", List.of(), Map.of(), List.of()).isEmpty());
		assertTrue(WithYou.of(null, "tau", List.of(new AgentRef("tau", "Tau")), Map.of(), List.of()).isEmpty(),
			"no rows before an identity is bound");
	}

	@Test
	void tauComesFirstThenAgentsAtWorkThenAgentsWaiting() {
		List<AgentRef> agents = List.of(new AgentRef("scribe", "scribe"), new AgentRef("tau", "Tau"),
			new AgentRef("scout", "scout"), new AgentRef("idle", "resting one"));
		WithYou.Rows rows = WithYou.of(ME, "tau", agents, Map.of("scout", "RUNNING", "idle", "SLEEPING"),
			List.of(open("r1", "scribe"), resolved("r2", "idle")));
		assertEquals(List.of("tau", "scout", "scribe"), rows.shown().stream().map(WithYou.Row::id).toList());
		assertEquals(WithYou.State.IDLE, rows.shown().get(0).state());
		assertTrue(rows.shown().get(0).main());
		assertEquals(WithYou.State.AT_WORK, rows.shown().get(1).state());
		assertEquals(WithYou.State.WAITING, rows.shown().get(2).state());
		assertEquals("scout, at work", rows.shown().get(1).spoken());
		assertEquals(ME + "/g/scout", rows.shown().get(1).colourKey());
		assertEquals(0, rows.more());
	}

	@Test
	void tauIsAtWorkOrWaitingAsTheVenueReports() {
		List<AgentRef> agents = List.of(new AgentRef("tau", "Tau"));
		assertEquals(WithYou.State.AT_WORK, WithYou.of(ME, "tau", agents, Map.of("tau", "RUNNING"), List.of()).shown().get(0).state());
		assertEquals(WithYou.State.WAITING,
			WithYou.of(ME, "tau", agents, Map.of("tau", "RUNNING"), List.of(open("r", "tau"))).shown().get(0).state());
	}

	@Test
	void pastFiveRowsTheRestAreCounted() {
		List<AgentRef> agents = new ArrayList<>(List.of(new AgentRef("tau", "Tau")));
		java.util.Map<String, String> states = new java.util.HashMap<>();
		for (int i = 0; i < 7; i++) {
			agents.add(new AgentRef("a" + i, "agent " + i));
			states.put("a" + i, "RUNNING");
		}
		WithYou.Rows rows = WithYou.of(ME, "tau", agents, states, List.of());
		assertEquals(WithYou.MAX, rows.shown().size());
		assertEquals(3, rows.more());
	}

	private static Inbox.Request open(String id, String agent) {
		return new Inbox.Request(id, ME, agent, "t", "d", List.of(), covia.grid.hitl.Hitl.OPEN.toString(), 0, 0, null, null);
	}

	private static Inbox.Request resolved(String id, String agent) {
		return new Inbox.Request(id, ME, agent, "t", "d", List.of(), "answered", 0, 0, null, null);
	}
}
