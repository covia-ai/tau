package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.AgentInfo;
import tau.AppConfig;
import tau.Tau;
import tau.TauSkillsAdapter;
import tau.EmbeddedVenue;
import tau.Identity;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Job;
import covia.grid.Venue;
import covia.adapter.TestAdapter;
import covia.venue.AgentEvents;
import covia.venue.Config;
import tau.model.AgentModel;
import tau.model.TurnLimit;

/**
 * Mechanism test for the agent info screen, new instructions and agent
 * deletion: what {@link AgentInfo} reports comes from a real record, new
 * instructions replace only the prompt, an agent's own turn limit is the one
 * Covia follows, and {@code agent:delete}
 * as Tau calls it removes the record, not just marks it terminated. Stopping
 * an agent ends a tool call that would otherwise hold it for an hour.
 */
class AgentInfoTest {

	private static final long TIMEOUT_SECONDS = 30;

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;
	private static Venue client;
	private static String userDID;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
		userDID = Identity.of("info-test").userDID(venue.did());
		client = venue.clientAs(userDID);
	}

	@Test
	void summaryComesFromTheRecordAndDeletionRemovesIt() throws Exception {
		String agentId = "Bob";
		AMap<AString, ACell> config = Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION,
			"llmOperation", AppConfig.ECHO_LLM_OPERATION,
			"systemPrompt", "You are Bob.",
			"defaultTools", true,
			"tools", Vectors.of(Strings.create("v/ops/memory")),
			"skillsets", Vectors.of(Strings.create("w/skills")),
			Fields.LOADS, Maps.of(TauSkillsAdapter.SKILLS,
				Maps.of("skill", true, "budget", 8000L, "label", "Skills")));
		run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, agentId, Fields.CONFIG, config));

		long jobsBefore = RecordedJobs.of(venue, userDID);
		AgentInfo.Summary info = AgentInfo.load(client, venue.agentRecord(userDID, agentId),
			agentId, userDID, "Info Test", false);
		assertNotNull(info);
		assertEquals(jobsBefore, RecordedJobs.of(venue, userDID), "showing an agent is a read: no job record");
		assertEquals(agentId, info.id());
		assertEquals(agentId, info.name(), "no config.name: the id is the name");
		assertEquals(userDID + ":g:" + agentId, info.did());
		assertEquals("SLEEPING", info.status());
		assertNull(info.error());
		assertEquals(AppConfig.ECHO_LLM_OPERATION, info.model());
		assertEquals(AppConfig.DEFAULT_OPERATION, info.operation());
		assertEquals("You are Bob.", info.systemPrompt());
		assertTrue(info.defaultTools());
		assertEquals(List.of("v/ops/memory"), info.tools());
		assertEquals(List.of("w/skills"), info.skillsets());
		assertEquals(List.of(new AgentInfo.Pin(TauSkillsAdapter.SKILLS, "Skills", "skill", 8000L)), info.pins());
		assertTrue(info.unavailable().isEmpty(), "unavailable: " + info.unavailable());
		assertEquals(0, info.conversations());
		assertEquals(0, info.lastActive());
		assertTrue(listedAgents().contains(agentId));

		Tau.setAgentInstructions(client, agentId, "You are Bob, the editor.", null);
		AgentInfo.Summary edited = AgentInfo.load(client, venue.agentRecord(userDID, agentId),
			agentId, userDID, "Info Test", false);
		assertEquals("You are Bob, the editor.", edited.systemPrompt());
		assertEquals(List.of("v/ops/memory"), edited.tools(), "new instructions keep the rest of the configuration");
		assertEquals(AppConfig.ECHO_LLM_OPERATION, edited.model());

		assertFalse(Tau.changeInstructions(client, venue, userDID, agentId, "You are Bob.", "You are Bob, the poet.", null),
			"changed since the owner began");
		assertEquals("You are Bob, the editor.", AgentInfo.load(client, venue.agentRecord(userDID, agentId),
			agentId, userDID, "Info Test", false).systemPrompt());
		assertTrue(Tau.changeInstructions(client, venue, userDID, agentId, "You are Bob, the editor.", "You are Bob, the poet.", null));
		assertEquals("You are Bob, the poet.", AgentInfo.load(client, venue.agentRecord(userDID, agentId),
			agentId, userDID, "Info Test", false).systemPrompt());

		Tau.deleteAgent(client, agentId);

		assertNull(venue.agentRecord(userDID, agentId), "the record is removed, not merely terminated");
		try (var logs = ExpectedLogs.warn(AgentInfo.class, "Could not read agent info for Bob:")) {
			assertNull(AgentInfo.load(client, null, agentId, userDID, "Info Test", false));
		}
		assertFalse(listedAgents().contains(agentId));
	}

	/** A limit set for one agent is the one Covia follows, survives other changes to its configuration, and taken away leaves the default. */
	@Test
	void anAgentsOwnTurnLimitBeatsTheDefaultUntilItIsTakenAway() throws Exception {
		String agentId = "Steps";
		run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, agentId, Fields.CONFIG, Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", AppConfig.ECHO_LLM_OPERATION)));
		long standard = venue.engine().config().getMaxToolIterations();
		assertEquals(new TurnLimit(null, standard, false), limitOf(agentId));
		assertEquals(standard, followed(agentId));

		Tau.setAgentTurnLimit(client, agentId, 7L);
		Tau.setAgentInstructions(client, agentId, "You are Steps.", null);
		assertEquals(new TurnLimit(7L, standard, false), limitOf(agentId));
		assertEquals(7, followed(agentId));

		Tau.setAgentTurnLimit(client, agentId, null);
		assertEquals(new TurnLimit(null, standard, false), limitOf(agentId));
		assertEquals(standard, followed(agentId));
	}

	@Test
	void theDefaultIsTheOneCoviaUsesForTheAgentsLoop() throws Exception {
		var tree = Maps.of(Fields.CONFIG, Maps.of(Fields.OPERATION, "v/ops/goaltree/chat"));
		var builtIn = covia.adapter.agent.GoalTreeAdapter.class.getDeclaredField("MAX_ITERATIONS");
		builtIn.setAccessible(true);
		assertEquals(new TurnLimit(null, builtIn.getInt(null), true), limitOf(tree));
		var unusable = Maps.of(Fields.CONFIG, Maps.of(Fields.OPERATION, "v/ops/goaltree/chat", "maxToolIterations", 0L));
		assertEquals(new TurnLimit(null, venue.engine().config().getMaxToolIterations(), true), limitOf(unusable),
			"a value Covia passes over gives a goal tree the venue's default");

		var elsewhere = Maps.of(Fields.CONFIG, Maps.of(Fields.OPERATION, "v/ops/tau/info"));
		assertNull(limitOf(elsewhere), "a turn Covia's agent loop doesn't run");
		var linked = Maps.of(covia.venue.Agent.KEY_AGENT, Maps.of(Fields.ADAPTER, "a2a"));
		assertNull(limitOf(linked), "an agent reached elsewhere");
	}

	/** Another model for one agent keeps the rest of its configuration, and never takes one provider's key to another. */
	@Test
	void anAgentsModelIsChangedAlone() throws Exception {
		String agentId = "Mover", openai = "v/models/openai/", claude = "v/models/anthropic/claude-sonnet-5-6";
		AString load = Strings.create(tau.chat.ChatSession.CONTEXT_LOAD_KEY);
		run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, agentId, Fields.CONFIG, Maps.of(
			Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", openai + "gpt-5.4-mini", "systemPrompt", "You are Mover.",
			"apiKey", "s/MY_KEY", "url", "http://localhost:9/v1",
			Fields.LOADS, Maps.of(load, Maps.of("op", "v/ops/tau/context", "input", Maps.of("modelOperation", openai + "gpt-5.4-mini", "kept", "yes"))))));
		AgentModel before = Tau.agentModel(venue, userDID, agentId, "Standard");
		assertEquals(new AgentModel(openai + "gpt-5.4-mini", AgentModel.Source.OWN, null, "MY_KEY"), before);
		assertTrue(before.keepsKey(openai + "gpt-5.6-terra") && !before.keepsKey(claude));

		Tau.setAgentModel(venue, userDID, agentId, openai + "gpt-5.6-terra", null);
		assertEquals(new AgentModel(openai + "gpt-5.6-terra", AgentModel.Source.OWN, null, "MY_KEY"),
			Tau.agentModel(venue, userDID, agentId, "Standard"), "the same provider, so the same key");

		Tau.setAgentModel(venue, userDID, agentId, claude, null);
		assertEquals(new AgentModel(claude, AgentModel.Source.OWN, null, null), Tau.agentModel(venue, userDID, agentId, "Standard"));
		ACell config = RT.getIn(venue.agentRecord(userDID, agentId), Fields.CONFIG);
		assertNull(RT.getIn(config, "url"), "nor is the last provider's address kept");
		assertEquals(Strings.create("You are Mover."), RT.getIn(config, "systemPrompt"));
		assertEquals(Maps.of("modelOperation", claude, "kept", "yes"), RT.getIn(config, Fields.LOADS, load, "input"),
			"what Tau tells it of its model follows");
	}

	/** The standard assistant's own model outlasts the configuration Tau puts back, until it follows the default again. */
	@Test
	void theStandardAssistantCanHaveAModelOfItsOwn() throws Exception {
		String id = "Mainstay", mine = "v/models/openai/gpt-5.6-terra";
		AppConfig.Chat chat = new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, null);
		tau.chat.ChatSession session = new tau.chat.ChatSession(client, chat, "Info Test");
		session.ensureAgent();
		assertEquals(AgentModel.Source.DEFAULT, Tau.agentModel(venue, userDID, id, id).source());
		assertTrue(Tau.modelReach(venue, userDID, id).follow().contains(Tau.APP_NAME));

		Tau.setAgentModel(venue, userDID, id, mine, true);
		session.reconfigure(new AppConfig.Chat(id, chat.operation(), mine, null));
		assertEquals(new AgentModel(mine, AgentModel.Source.OWN, null, null), Tau.agentModel(venue, userDID, id, id));
		assertTrue(Tau.modelReach(venue, userDID, id).keep().contains(Tau.APP_NAME), "a new default leaves it alone");

		// A key of its own lasts on the same provider, whoever writes the model, and is never taken to another.
		run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, id, Fields.CONFIG, Maps.of("apiKey", "s/MY_KEY")));
		session.reconfigure(new AppConfig.Chat(id, chat.operation(), "v/models/openai/gpt-5.4-mini", null));
		assertEquals("MY_KEY", Tau.agentModel(venue, userDID, id, id).ownKey());
		session.reconfigure(new AppConfig.Chat(id, chat.operation(), "v/models/anthropic/claude-sonnet-5-6", null));
		assertNull(Tau.agentModel(venue, userDID, id, id).ownKey());

		Tau.setAgentModel(venue, userDID, id, AppConfig.ECHO_LLM_OPERATION, false);
		assertEquals(AgentModel.Source.DEFAULT, Tau.agentModel(venue, userDID, id, id).source());
	}

	private static TurnLimit limitOf(String agentId) {
		return limitOf(venue.agentRecord(userDID, agentId));
	}

	private static TurnLimit limitOf(ACell record) {
		return TurnLimit.of(venue.engine(), record, covia.venue.RequestContext.of(Strings.create(userDID)));
	}

	/** The limit Covia's own agent loop reads from the agent's record. */
	private static int followed(String agentId) {
		return venue.engine().findAdapter(covia.adapter.agent.LLMAgentAdapter.class).resolveMaxToolIterations(
			RT.ensureMap(RT.getIn(venue.agentRecord(userDID, agentId), Fields.CONFIG)));
	}

	@Test
	void stopEndsAToolCallThatWillNotReturnAndLeavesTheAgentFree() throws Exception {
		String agentId = "Hung";
		String gateName = "tau-stop-" + System.nanoTime();
		// The model's tool call holds at the gate, which is never released: only
		// the stop or the hour-long tool limit can end the turn.
		try (TestAdapter.TestGate gate = TestAdapter.createGate(gateName)) {
			run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, agentId, Fields.CONFIG, Maps.of(
				Fields.OPERATION, AppConfig.DEFAULT_OPERATION,
				"llmOperation", "v/test/ops/nevertoolllm",
				Fields.MODEL, "hold:" + gateName,
				"tools", Vectors.of(Strings.create("v/test/ops/hold")),
				"caps", Config.UNRESTRICTED,
				"toolCallTimeoutMs", 3_600_000L)));
			covia.grid.Job chat = client.invoke("v/ops/agent/chat", Maps.of(Fields.AGENT_ID, agentId, "message", "go"))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			assertTrue(gate.awaitEntered(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the tool call is in flight");

			// The run loop records the stopped cycle and the agent's status before
			// it announces the run's end, and gives up its slot just after. So the
			// status is read from the record: agent:info reports RUNNING while the
			// slot is held.
			CountDownLatch runEnded = new CountDownLatch(1);
			try (AutoCloseable events = venue.subscribeAgent(userDID, agentId, e -> {
					if (AgentEvents.RUN_END.equals(e.type())) runEnded.countDown();
				})) {
				assertTrue(Tau.stopWork(client, venue, userDID, agentId,
					() -> fail("a conversation's turn is stopped without suspending the agent")));
				assertTrue(runEnded.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the run never ended");
			}
			ACell record = venue.agentRecord(userDID, agentId);
			assertEquals("SLEEPING", String.valueOf(RT.getIn(record, "status")), "freed");
			ACell timeline = RT.getIn(record, "timeline");
			assertTrue(timeline instanceof AVector<?> v && v.count() == 1
				&& CVMBool.TRUE.equals(RT.getIn((ACell) v.get(0), "cancelled")),
				"the one turn was cut short: " + timeline);
			assertThrows(java.util.concurrent.ExecutionException.class,
				() -> chat.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the message is not answered later");
			assertEquals(covia.grid.Status.CANCELLED, chat.getStatus());
			assertFalse(Tau.stopWork(client, venue, userDID, agentId, () -> fail("nothing is running")),
				"nothing left to stop");
		}
	}

	@Test
	void stopEndsARunThatNoConversationHas() throws Exception {
		String agentId = "HungAlone";
		String gateName = "tau-stop-alone-" + System.nanoTime();
		try (TestAdapter.TestGate gate = TestAdapter.createGate(gateName)) {
			run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, agentId, Fields.CONFIG, Maps.of(
				Fields.OPERATION, AppConfig.DEFAULT_OPERATION,
				"llmOperation", "v/test/ops/nevertoolllm",
				Fields.MODEL, "hold:" + gateName,
				"tools", Vectors.of(Strings.create("v/test/ops/hold")),
				"caps", Config.UNRESTRICTED,
				"toolCallTimeoutMs", 3_600_000L)));
			client.invoke("v/ops/agent/trigger", Maps.of(Fields.AGENT_ID, agentId, Fields.WAIT, CVMBool.FALSE)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			assertTrue(gate.awaitEntered(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the tool call is in flight");
			assertTrue(venue.sessionsInTurn(userDID, agentId).isEmpty(), "no conversation has it");

			CountDownLatch runEnded = new CountDownLatch(1);
			CountDownLatch told = new CountDownLatch(1);
			try (AutoCloseable events = venue.subscribeAgent(userDID, agentId, e -> {
					if (AgentEvents.RUN_END.equals(e.type())) runEnded.countDown();
				})) {
				assertTrue(Tau.stopWork(client, venue, userDID, agentId, told::countDown));
				assertTrue(runEnded.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the run never ended");
			}
			assertEquals(0, told.getCount());
			assertEquals("SLEEPING", String.valueOf(RT.getIn(venue.agentRecord(userDID, agentId), "status")), "freed");
		}
	}

	private static List<String> listedAgents() throws Exception {
		List<String> ids = new ArrayList<>();
		if (RT.getIn(run("v/ops/agent/list", Maps.empty()), "agents") instanceof AVector<?> agents) {
			for (long i = 0; i < agents.count(); i++) {
				ids.add(String.valueOf(RT.getIn((ACell) agents.get(i), Fields.AGENT_ID)));
			}
		}
		return ids;
	}

	private static ACell run(String operation, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(operation, input).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		return job.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}
}
