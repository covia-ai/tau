package tau.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.venue.AgentEvents;

/** The tool call each agent is in now, followed from its live events as {@code AgentEvents} emits them. */
class AgentActivityTest {

	private static final AString OWNER = Strings.create("did:key:owner");
	private static final AString AGENT = Strings.create("Tau");
	private static final AString OTHER = Strings.create("Helper");

	@SuppressWarnings("unchecked")
	private static AgentEvents.Event event(AString agent, long ts, String type, ACell data) {
		return new AgentEvents.Event(OWNER, agent, 1, ts, Strings.create(type), (AMap<AString, ACell>) data);
	}

	private static AgentEvents.Event start(AString agent, long ts, String id, String name) {
		return event(agent, ts, "tool:start", Maps.of("id", id, "name", name, "activityLabel", "Doing " + name,
			"detail", Maps.of("input", Maps.of("key", "sk-secret"))));
	}

	@Test
	void aCallRunsUntilItsResult() {
		AgentActivity a = new AgentActivity();
		assertNull(a.current(OWNER, AGENT));
		a.apply(start(AGENT, 100, "c1", "covia_read"));
		assertEquals(new AgentActivity.Call("Doing covia_read", 100), a.current(OWNER, AGENT));
		assertNull(a.current(OWNER, OTHER), "another agent is in no call");
		a.apply(event(AGENT, 150, "tool:progress", Maps.of("id", "c1", "name", "covia_read", "message", "half")));
		assertEquals(100, a.current(OWNER, AGENT).startedAt(), "progress does not restart the call");
		a.apply(event(AGENT, 200, "tool:result", Maps.of("id", "c1", "name", "covia_read")));
		assertNull(a.current(OWNER, AGENT));
	}

	@Test
	void parallelCallsShowTheOldestStillRunning() {
		AgentActivity a = new AgentActivity();
		a.apply(start(AGENT, 100, "c1", "slow_tool"));
		a.apply(start(AGENT, 120, "c2", "quick_tool"));
		assertEquals("Doing slow_tool", a.current(OWNER, AGENT).label());
		a.apply(event(AGENT, 130, "tool:result", Maps.of("id", "c1")));
		assertEquals("Doing quick_tool", a.current(OWNER, AGENT).label());
	}

	@Test
	void aStopOrTheRunsEndClearsCallsThatNeverReturned() {
		for (String ending : new String[] {"status", "run:end", "run:start"}) {
			AgentActivity a = new AgentActivity();
			a.apply(start(AGENT, 100, "c1", "trigger"));
			a.apply(start(OTHER, 100, "c9", "covia_read"));
			a.apply(event(AGENT, 300, ending, Maps.of("status", "SUSPENDED")));
			assertNull(a.current(OWNER, AGENT), ending + " ends the agent's calls");
			assertEquals("Doing covia_read", a.current(OWNER, OTHER).label(), ending + " is the one agent's alone");
		}
	}

	@Test
	void withoutALabelTheToolsNameIsShown() {
		AgentActivity a = new AgentActivity();
		a.apply(event(AGENT, 5, "tool:start", Maps.of("id", "c1", "name", "agent_request")));
		assertEquals("agent request", a.current(OWNER, AGENT).label());
	}
}
