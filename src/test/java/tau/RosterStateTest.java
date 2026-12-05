package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.chat.ChatSession;

/**
 * The Agents roster's State for your main agent, read from a real venue: on a
 * new Home, Tau is listed before Covia holds a record for it, and its State
 * reads as a new agent's does, never "Unknown".
 */
class RosterStateTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void aMainAgentWithNoRecordYetReadsAsANewAgentDoes() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("roster-state").userDID(venue.did());

		// Before the first message there is no record, so Covia reports no state for it.
		assertFalse(venue.agentStatuses(did).containsKey("roster-tau"), "no record before the first message");
		assertEquals("Asleep", AgentInfo.rosterState(venue.agentStatuses(did).get("roster-tau"), true));

		// The first message makes the record; a new agent with nothing to do is asleep.
		ChatSession chat = new ChatSession(venue.clientAs(did), new AppConfig.Chat("roster-tau",
			AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo."), "Tester");
		assertTrue(chat.send("ping").text().contains("ping"));
		String status = venue.agentStatuses(did).get("roster-tau");
		assertNotNull(status, "the record exists after the first message");
		assertNotEquals("Unknown", AgentInfo.rosterState(status, true));
		assertEquals(AgentInfo.state(status), AgentInfo.rosterState(status, true), "a real state reads as it always has");
	}

	@Test
	void unreadStatesStillSayUnknown() {
		assertEquals("Unknown", AgentInfo.rosterState(null, false));
		assertEquals("Unknown", AgentInfo.rosterState("RUNNING", false));
		assertEquals("Running", AgentInfo.rosterState("RUNNING", true));
		assertEquals("Asleep", AgentInfo.rosterState(" ", true));
	}
}
