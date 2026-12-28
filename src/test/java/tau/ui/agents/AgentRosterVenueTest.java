package tau.ui.agents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import covia.api.Fields;
import covia.grid.Venue;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;
import tau.ui.agents.AgentsScreen.Row;

/** The rows follow a real venue's agents as its lattice holds them: no listing is asked of the agent adapter. */
class AgentRosterVenueTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;
	private static String owner;
	private static Venue client;

	@BeforeAll
	static void principal() {
		venue = shared.venue();
		owner = Identity.of("roster-test").userDID(venue.did());
		client = venue.clientAs(owner);
	}

	private static void run(String operation, AMap<AString, ACell> input) throws Exception {
		client.invoke(operation, input).get(30, TimeUnit.SECONDS).future().get(30, TimeUnit.SECONDS);
	}

	private static void create(String id, String name) throws Exception {
		run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, id, Fields.CONFIG, Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", AppConfig.ECHO_LLM_OPERATION, "name", name)));
	}

	private static List<Row> rows() {
		return AgentRoster.agents(venue.agentsOf(owner).value(), owner, "Tau", "Tau", false);
	}

	private static Row row(String id) {
		return rows().stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
	}

	@Test
	void anAgentMadeOnTheVenueIsARowAndADeletedOneIsNot() throws Exception {
		create("made", "Made Here");
		Row made = row("made");
		assertEquals("Made Here", made.name());
		assertEquals("SLEEPING", made.status(), "a new agent is asleep until it is sent something");

		run("v/ops/agent/delete", Maps.of(Fields.AGENT_ID, "made"));
		assertTrue(row("made") == null, "an agent deleted with its record kept is left out");
		assertTrue(venue.agentsOf(owner).value().containsKey(convex.core.data.Strings.create("made")),
			"the record itself is kept, so only its status says it was deleted");

		create("removed", "Removed");
		run("v/ops/agent/delete", Maps.of(Fields.AGENT_ID, "removed", "remove", true));
		assertTrue(row("removed") == null);
	}

	/**
	 * The record Covia keeps for an agent it reaches over A2A is what the
	 * roster reads as linked: the adapter's name, the endpoint, and who may
	 * message it. Nothing is sent to the address to make the agent.
	 */
	@Test
	void anAgentTheVenueReachesOverA2AIsALinkedRowWhoseAccessFollowsItsAccepts() throws Exception {
		run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, "outside", Fields.CONFIG, Maps.of("name", "Outside"),
			covia.venue.Agent.KEY_AGENT, Maps.of(Fields.ADAPTER, "a2a", "endpoint", "https://agents.example.org/a2a/rpc",
				"card", Maps.of("name", "Outside"))));
		Row outside = row("outside");
		assertEquals(AgentsScreen.Kind.LINKED, outside.kind());
		assertEquals("Outside", outside.name());
		assertEquals("agents.example.org", outside.venue());
		assertEquals("You and your agents", outside.grant());

		run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "outside", Fields.CONFIG, Maps.of("accepts", "owner")));
		assertEquals("Only you", row("outside").grant());
		run("v/ops/agent/delete", Maps.of(Fields.AGENT_ID, "outside", "remove", true));
	}
}
