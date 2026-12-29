package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Venue;
import tau.chat.ChatSession;
import tau.chat.SetupDefaults.Part;

/** A change made on an agent's page is what the agent has, at the next start too, and an address that leads nowhere is named. */
class AgentSetupChangeTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private final EmbeddedVenue venue = shared.venue();
	private final String owner = Identity.of("setup-owner").userDID(venue.did());
	private final Venue client = venue.clientAs(owner);

	private ACell config(Object... path) {
		return RT.getIn(RT.getIn(venue.agentRecord(owner, "finder"), Fields.CONFIG), path);
	}

	private void start() throws Exception {
		new ChatSession(client, new AppConfig.Chat("finder", AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION,
			"Echo the user."), "Sam").pinning(TauSkillsAdapter.RESEARCH).ensureAgent();
	}

	@Test
	void whatTheOwnerTakesOffAnAgentStaysOff() throws Exception {
		start();
		AMap<AString, ACell> change = Maps.of(Part.TOOLS.key, Vectors.of("v/ops/covia/read"), Part.CONTEXT.key, Vectors.empty(),
			Fields.LOADS, Maps.of(TauSkillsAdapter.RESEARCH, null));
		client.run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "finder", Fields.CONFIG, change)).get(20, TimeUnit.SECONDS);
		for (int starts = 0; starts < 2; starts++) {
			assertEquals(change.get(Part.TOOLS.key), config(Part.TOOLS.key));
			assertEquals(Vectors.empty(), config(Part.CONTEXT.key));
			assertNull(config(Fields.LOADS, TauSkillsAdapter.RESEARCH));
			assertTrue(config(Fields.LOADS, ChatSession.CONTEXT_LOAD_KEY) != null);
			start();
		}
	}

	@Test
	void onlyAnAddressThatLeadsNowhereIsNamed() {
		AMap<AString, ACell> good = Maps.of(Part.TOOLS.key, Vectors.of("compact", "v/ops/covia/read"),
			Part.LIBRARIES.key, Vectors.of(ChatSession.USER_SKILLSET, TauSkillsAdapter.ROOT),
			Fields.LOADS, Maps.of(TauSkillsAdapter.RESEARCH, Maps.of("skill", CVMBool.TRUE), "w/taken-away", null));
		assertEquals(List.of(), Tau.missing(venue, owner, good));
		assertEquals(List.of("v/ops/covia/raed", "w/skills/not-there"), Tau.missing(venue, owner,
			good.assoc(Part.TOOLS.key, Vectors.of("v/ops/covia/raed"))
				.assoc(Fields.LOADS, Maps.of(Strings.create("w/skills/not-there"), Maps.of("skill", CVMBool.TRUE)))));
	}
}
