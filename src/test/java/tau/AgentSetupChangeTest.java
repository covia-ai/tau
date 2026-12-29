package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Venue;
import tau.chat.ChatSession;
import tau.chat.SetupDefaults.Part;

/** A change made on an agent's page is what the agent has, at the next start too, and what it can't use is named. */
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

	private List<String> change(AMap<AString, ACell> change) throws Exception {
		return Tau.changeSetup(client, venue, owner, "finder", config(), change);
	}

	@Test
	void whatTheOwnerTakesOffAnAgentStaysOff() throws Exception {
		start();
		// As an agent from before Tau recorded what it gave: these were once Tau's own defaults.
		AMap<AString, ACell> record = Maps.empty();
		for (Part part : Part.values()) record = record.assoc(part.key, null);
		client.run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "finder", Fields.CONFIG, Maps.of("tauDefaults", record))).get(20, TimeUnit.SECONDS);

		ACell notes = Vectors.of(RT.getIn(tau.chat.SetupDefaults.of(Part.CONTEXT), 1));
		AMap<AString, ACell> change = Maps.of(Part.TOOLS.key, Vectors.of("v/ops/memory"), Part.LIBRARIES.key, Vectors.of("w/skills"),
			Part.CONTEXT.key, notes, Fields.LOADS, Maps.of(TauSkillsAdapter.RESEARCH, null));
		assertEquals(List.of(), change(change));
		for (int starts = 0; starts < 2; starts++) {
			for (Part part : List.of(Part.TOOLS, Part.LIBRARIES, Part.CONTEXT)) assertEquals(change.get(part.key), config(part.key), part.label);
			assertEquals(List.of(Part.TOOLS, Part.LIBRARIES, Part.CONTEXT), tau.chat.SetupDefaults.changed(config()));
			assertNull(config(Fields.LOADS, TauSkillsAdapter.RESEARCH));
			assertNotNull(config(Fields.LOADS, ChatSession.CONTEXT_LOAD_KEY));
			start();
		}

		ACell opened = config();
		change(Maps.of(Part.TOOLS.key, Vectors.of("compact")));
		assertThrows(IllegalStateException.class, () -> Tau.changeSetup(client, venue, owner, "finder", opened,
			Maps.of(Part.TOOLS.key, Vectors.empty())), "the list the form showed is no longer the agent's");
		assertEquals(Vectors.of("compact"), config(Part.TOOLS.key));

		assertEquals(4, change(Maps.of(Part.TOOLS.key, Vectors.of("v/ops/covia/raed"), Part.SKILLS.key, Vectors.of("nonsense"),
			Part.LIBRARIES.key, Vectors.of("w/skills", "v/skills/nowhere"),
			Fields.LOADS, Maps.of("w/skills/not-there", Maps.of("skill", CVMBool.TRUE)))).size(), "each thing it can't use is named");
	}

	@Test
	void onlyWhatIsNoSkillIsNamed() throws Exception {
		client.run("v/ops/covia/write", Maps.of("path", "w/notes", "value", "Buy milk")).get(20, TimeUnit.SECONDS);
		client.run("v/ops/covia/write", Maps.of("path", "w/skills/plain", "value", Maps.of("name", "plain", "description", "Words alone",
			"content", Maps.of("contentType", "text/markdown", "inline", "Be brief.")))).get(20, TimeUnit.SECONDS);
		AMap<AString, ACell> pin = Maps.of("skill", CVMBool.TRUE);
		assertEquals(List.of(), Tau.notSkills(venue, owner, Maps.of(Fields.LOADS,
			Maps.of(TauSkillsAdapter.RESEARCH, pin, "w/skills/plain", pin, "w/taken-away", null))));
		assertEquals(List.of("w/notes"), Tau.notSkills(venue, owner, Maps.of(Fields.LOADS, Maps.of("w/notes", pin))));
	}
}
