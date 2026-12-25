package tau.ui.agents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.api.Fields;
import covia.venue.Agent;
import tau.model.AgentRef;
import tau.ui.agents.AgentsScreen.Kind;
import tau.ui.agents.AgentsScreen.Row;
import tau.ui.settings.AccessPanel;

/** The Agents table's rows follow from the lattice values alone: which agents, in what order, in what state. */
class AgentRosterTest {

	private static final String OWNER = "did:key:zOwner";

	private static AMap<AString, ACell> record(String status, String name) {
		AMap<AString, ACell> r = Maps.of(Fields.STATUS, Strings.create(status));
		return (name == null) ? r : r.assoc(Agent.KEY_CONFIG, Maps.of(Strings.create("name"), Strings.create(name)));
	}

	private static AMap<AString, ACell> agents(Object... idsAndRecords) {
		AMap<AString, ACell> m = Maps.empty();
		for (int i = 0; i < idsAndRecords.length; i += 2) {
			m = m.assoc(Strings.create((String) idsAndRecords[i]), (ACell) idsAndRecords[i + 1]);
		}
		return m;
	}

	@Test
	void theStandardAgentComesFirstThenTheRestById() {
		List<Row> rows = AgentRoster.agents(agents("zed", record("SLEEPING", null), "Tau", record("SLEEPING", null),
			"amy", record("RUNNING", null)), OWNER, "Tau", "Tau", false);
		assertEquals(List.of("Tau", "amy", "zed"), rows.stream().map(Row::id).toList());
	}

	@Test
	void aRowCarriesTheRunStateTheRecordNames() {
		Row amy = AgentRoster.agents(agents("amy", record("RUNNING", "Amy")), OWNER, null, null, false).get(0);
		assertEquals("RUNNING", amy.status());
		assertEquals("Amy", amy.name());
		assertEquals(Kind.YOURS, amy.kind());
		assertTrue(amy.did().startsWith(OWNER), amy.did());
	}

	@Test
	void aDeletedAgentIsLeftOut() {
		List<Row> rows = AgentRoster.agents(agents("gone", record(Agent.TERMINATED.toString(), null),
			"here", record("SLEEPING", null)), OWNER, null, null, false);
		assertEquals(List.of("here"), rows.stream().map(Row::id).toList());
	}

	@Test
	void theStandardAgentIsListedAsleepBeforeItHasARecord() {
		List<Row> rows = AgentRoster.agents(Maps.empty(), OWNER, "Tau", "Tau", false);
		assertEquals(1, rows.size());
		assertEquals("SLEEPING", rows.get(0).status());
		assertEquals(List.of("Tau"), AgentRoster.agents(null, OWNER, "Tau", "Tau", false).stream().map(Row::id).toList());
	}

	@Test
	void theSidebarsListNamesTheSameAgentsInTheSameOrder() {
		AMap<AString, ACell> held = agents("zed", record("SLEEPING", "Zed"), "Tau", record("RUNNING", null),
			"gone", record(Agent.TERMINATED.toString(), null));
		assertEquals(List.of(new AgentRef("Tau", tau.Tau.APP_NAME), new AgentRef("zed", "Zed")),
			AgentRoster.refs(held, "Tau", "Tau", "zed"));
		assertEquals(AgentRoster.agents(held, OWNER, "Tau", "Tau", false).stream().map(Row::id).toList(),
			AgentRoster.refs(held, "Tau", "Tau", null).stream().map(AgentRef::id).toList());
	}

	@Test
	void theAgentWhoseChatIsOpenIsListedWithoutARecord() {
		List<AgentRef> refs = AgentRoster.refs(agents("zed", record("SLEEPING", null)), "Tau", "Tau", "amy");
		assertEquals(List.of("Tau", "amy", "zed"), refs.stream().map(AgentRef::id).toList());
	}

	/** As the app's own listing names them, so the two never take turns over a name. */
	@Test
	void aDeletedAgentStillListedKeepsTheNameItWasGiven() {
		AMap<AString, ACell> held = agents("main", record(Agent.TERMINATED.toString(), "Main"),
			"amy", record(Agent.TERMINATED.toString(), "Amy"));
		assertEquals(List.of(new AgentRef("main", "Main"), new AgentRef("amy", "Amy")),
			AgentRoster.refs(held, "main", null, "amy"));
	}

	@Test
	void theOperatorsAgentsAreBuiltInWithARole() {
		Row odin = AgentRoster.agents(agents("Odin", record("SLEEPING", null)), OWNER, "Odin", null, true).get(0);
		assertEquals(Kind.VENUE, odin.kind());
		assertEquals(tau.AgentInfo.godRole("Odin"), odin.role());
		assertNull(AgentRoster.agents(agents("Odin", record("SLEEPING", null)), OWNER, "Odin", null, false).get(0).role());
	}

	@Test
	void aToolsRowSaysWhetherItsTokenStillWorksAndWhereItPosts() {
		AccessPanel.Row live = new AccessPanel.Row("laptop", "Read only", 0, "you", false, null);
		AccessPanel.Row over = new AccessPanel.Row("old", "Read only", 0, "you", false, 10L);
		List<Row> rows = AgentRoster.tools(List.of(live, over), Map.of("laptop", List.of("release")), 20);
		assertEquals(Kind.OUTSIDE_MCP, rows.get(0).kind());
		assertTrue(rows.get(0).grant().contains("release"), rows.get(0).grant());
		assertTrue(!rows.get(0).state().equals(rows.get(1).state()), "an expired token reads differently");
		assertNull(rows.get(0).status(), "the venue names no run state for an outside tool");
	}
}
