package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tau.rooms.Rooms;
import tau.rooms.Who;

/**
 * Whose agent a principal is, wherever Tau reads it from the principal's name:
 * as Covia names agents, also for a person whose own name looks like the part
 * that marks an agent, and never for someone whose name only begins the same.
 */
class AgentNamesTest {

	private static final String VENUE = "did:key:z6MkVenue", G = VENUE + ":u:g", ANN = VENUE + ":u:ann";

	@Test
	void anAgentIsItsOwnersWhateverTheOwnerIsCalled() {
		for (String owner : new String[] { G, ANN, VENUE }) {
			String agent = owner + ":g:Tau";
			assertEquals(owner, ChangeGate.owner(agent));
			assertEquals(owner, ChangeGate.owner(owner), "a person is their own");
			assertEquals(JobList.Starter.AGENTS, JobList.Starter.of(agent, owner));
			assertEquals(JobList.Starter.YOU, JobList.Starter.of(owner, owner));
			assertTrue(room(agent).belongsTo(owner));
			assertEquals(Who.Kind.AGENT, who(agent, owner).kind());
			assertEquals("Tau", who(agent, owner).name());
		}
	}

	@Test
	void nobodyElsesAgentIsTheirs() {
		for (String other : new String[] { VENUE + ":u:annie:g:Tau", G + ":g:Tau", VENUE + ":g:odin", VENUE + ":u:annie" }) {
			assertEquals(JobList.Starter.OTHERS, JobList.Starter.of(other, ANN), other);
			assertFalse(room(other).belongsTo(ANN), other);
			assertEquals(Who.Kind.HOME, who(other, ANN).kind(), other);
		}
		assertEquals("odin", who(VENUE + ":g:odin", ANN).name());
		assertEquals("Tau", who(G + ":g:Tau", ANN).name());
		assertEquals(JobList.Starter.OTHERS, JobList.Starter.of(G + ":g:Tau", VENUE + ":u"));
	}

	/** Rooms and job records hold names that others gave, so one of any shape must leave them readable. */
	@Test
	void aNameOfAnyShapeIsRead() {
		for (String odd : new String[] { "", ":g:", ":g:Tau", ANN + ":g:", "did:web:else.example:g:a:b", "did:web:else.example:g:a:g:" }) {
			assertEquals(JobList.Starter.OTHERS, JobList.Starter.of(odd, ANN), odd);
			assertFalse(room(odd).belongsTo(ANN), odd);
			assertFalse(room(odd).belongsTo(null), odd);
			assertTrue(who(odd, ANN).kind() != Who.Kind.AGENT, odd);
		}
	}

	private static Who who(String from, String you) {
		return Who.of(new Rooms.Post(String.valueOf(1), 0, from, null, "hello"), you, VENUE);
	}

	private static Rooms.Room room(String owner) {
		return new Rooms.Room("a".repeat(32), "lab", owner, null, false, false, 0, 0);
	}
}
