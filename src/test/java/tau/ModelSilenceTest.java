package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.lang.RT;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.api.Fields;

/** The owner's choice of how long to wait for a silent model reaches every agent they have, and changes nothing else. */
class ModelSilenceTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	/** The gods are venue-wide, so the change to them is tried on a venue of its own. */
	@Test
	@SuppressWarnings("unchecked")
	void theGodsWaitAsLongAsTheOwnerChose(@TempDir Path home) throws Exception {
		try (EmbeddedVenue own = EmbeddedVenue.launch(SharedVenue.config(home))) {
			Odin.GOD.ensure(own, SharedVenue.GOD_LLM);
			own.tau().saveModelSilenceSeconds(600);
			Odin.GOD.ensure(own, SharedVenue.GOD_LLM);
			assertEquals(600_000, AbstractLLMAdapter.resolveLlmTimeoutMs((AMap<AString, ACell>) RT.getIn(
				own.agentRecord(own.did(), Odin.AGENT_ID), Fields.CONFIG)));
		}
	}

	@Test
	@SuppressWarnings("unchecked")
	void changingTheWaitReachesEveryAgent() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String owner = Identity.of("model-silence").userDID(venue.did());
		for (String id : List.of("one", "two")) {
			venue.clientAs(owner).invoke("v/ops/agent/create", Maps.of(Fields.AGENT_ID, id, Fields.CONFIG,
				Maps.of(Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", AppConfig.ECHO_LLM_OPERATION,
					"systemPrompt", "I am " + id))).get(10, TimeUnit.SECONDS).future().get(10, TimeUnit.SECONDS);
		}
		assertEquals(List.of(), Tau.applyModelSilence(venue, owner, 600));
		for (String id : List.of("one", "two")) {
			AMap<AString, ACell> config = (AMap<AString, ACell>) RT.getIn(venue.agentRecord(owner, id), Fields.CONFIG);
			assertEquals(600_000, AbstractLLMAdapter.resolveLlmTimeoutMs(config));
			assertEquals("I am " + id, String.valueOf((Object) RT.getIn(config, "systemPrompt")));
		}
	}
}
