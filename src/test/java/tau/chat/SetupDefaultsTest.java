package tau.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.api.Fields;
import covia.grid.Venue;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;
import tau.chat.SetupDefaults.Part;
import tau.model.Persona;

/** What the owner changes in an agent's setup stays, and what they leave alone follows Tau. */
class SetupDefaultsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue embedded;
	private static String owner;
	private static Venue client;

	@BeforeAll
	static void venue() {
		embedded = shared.venue();
		owner = Identity.of("setup-owner").userDID(embedded.did());
		client = embedded.clientAs(owner);
	}

	private static AppConfig.Chat chat(String agent) {
		return new AppConfig.Chat(agent, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
	}

	private static void update(String agent, ACell config) throws Exception {
		client.run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, agent, Fields.CONFIG, config)).get(10, TimeUnit.SECONDS);
	}

	private static ACell config(String agent) {
		return RT.getIn(embedded.agentRecord(owner, agent), Fields.CONFIG);
	}

	private static AMap<AString, ACell> fresh() {
		return AgentSetup.config("op", AppConfig.ECHO_LLM_OPERATION, "", null, null, null, null);
	}

	/** {@code config} as it was before Tau recorded what it gives. */
	private static AMap<AString, ACell> unrecorded() {
		return fresh().dissoc(SetupDefaults.GIVEN);
	}

	@Test
	void aLaterLaunchKeepsWhatTheOwnerChangedAndUpdatesTheRest() throws Exception {
		String agent = "kept-setup";
		new ChatSession(client, chat(agent), "Sam", true).ensureAgent();
		assertEquals(List.of(), SetupDefaults.changed(config(agent)), "as Tau made it");

		AVector<ACell> tools = Vectors.of(Strings.create("v/ops/memory")), older = Vectors.of(Strings.create("w/skills"));
		update(agent, Maps.of("tools", tools, "acceptTasks", CVMBool.FALSE, "toolCallTimeoutMs", CVMLong.create(60_000),
			"context", Vectors.empty(),
			// A default Tau gave and has since changed.
			"skillsets", older, "tauDefaults", Maps.of("skillsets", Strings.create(older.getHash().toHexString()))));
		// A new session, as the next launch makes.
		assertTrue(new ChatSession(client, chat(agent), "Sam", true).ensureAgent());
		ACell now = config(agent);
		assertEquals(tools, RT.getIn(now, "tools"));
		assertEquals(CVMBool.FALSE, RT.getIn(now, "acceptTasks"));
		assertEquals(CVMLong.create(60_000), RT.getIn(now, "toolCallTimeoutMs"));
		assertEquals(Vectors.empty(), RT.getIn(now, "context"));
		assertEquals(SetupDefaults.of(Part.LIBRARIES), RT.getIn(now, "skillsets"), "nobody changed it, so it follows Tau");
		assertEquals(List.of(Part.TOOLS, Part.CONTEXT, Part.TOOL_TIME, Part.TASKS), SetupDefaults.changed(now));
		assertEquals(SetupDefaults.changed(now), SetupDefaults.changed(JSON.parse(JSON.toString(now))), "as the page reads it");

		update(agent, SetupDefaults.restoring(Part.TOOLS));
		assertEquals(SetupDefaults.of(Part.TOOLS), RT.getIn(config(agent), "tools"));
		assertFalse(SetupDefaults.changed(config(agent)).contains(Part.TOOLS), "and it follows Tau again");
	}

	/** The main assistant's instructions changed on its page stay at the next launch, until config.json's change. */
	@Test
	void theMainAssistantsInstructionsStayAsTheOwnerWroteThem() throws Exception {
		String agent = "kept-words";
		new ChatSession(client, chat(agent), "Sam", true).ensureAgent();
		assertEquals(Strings.create("Echo the user."), RT.getIn(config(agent), "systemPrompt"));
		update(agent, Maps.of("systemPrompt", "Answer in verse."));
		new ChatSession(client, chat(agent), "Sam", true).ensureAgent();
		assertEquals(Strings.create("Answer in verse."), RT.getIn(config(agent), "systemPrompt"));
		new ChatSession(client, new AppConfig.Chat(agent, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Be brief."),
			"Sam", true).ensureAgent();
		assertEquals(Strings.create("Be brief."), RT.getIn(config(agent), "systemPrompt"), "config.json's changed since");
		assertEquals(Strings.create("unchanged"), RT.getIn(client.run("v/ops/tau/upgrade-agent",
			Maps.of(Fields.AGENT_ID, agent)).get(20, TimeUnit.SECONDS), "outcome"), "an upgrade finds nothing to do");
	}

	/** Tau's default is written under the name the app shows, which needn't be the agent's id. */
	@Test
	void anEditOutlivesANewNameAndANewDefault() throws Exception {
		String agent = "Brightside", mine = "Answer in verse.";
		launch(agent, Persona.main("Tau"));
		update(agent, Maps.of("systemPrompt", mine));
		launch(agent, Persona.main("Tau"));
		assertEquals(Strings.create(mine), RT.getIn(config(agent), "systemPrompt"));
		// As the next release leaves it, whose default differs; and as an install from before the record.
		update(agent, Maps.of("tauDefaults", Maps.of("systemPrompt", Persona.mark("An older default."))));
		launch(agent, Persona.main("Tau"));
		assertEquals(Strings.create(mine), RT.getIn(config(agent), "systemPrompt"));
		update(agent, Maps.of("tauDefaults", null));
		launch(agent, Persona.main("Tau"));
		assertEquals(Strings.create(mine), RT.getIn(config(agent), "systemPrompt"));

		update(agent, Maps.of("name", "Max"));
		launch(agent, Persona.main("Max"));
		assertEquals(Strings.create(mine), RT.getIn(config(agent), "systemPrompt"));
		update(agent, Maps.of("systemPrompt", Persona.main("Tau")));
		launch(agent, Persona.main("Max"));
		assertEquals(Strings.create(Persona.main("Max")), RT.getIn(config(agent), "systemPrompt"), "unedited, it takes the new name");
		for (String name : List.of("Leo", "Leo, the second", "Tau")) {
			update(agent, Maps.of("name", name));
			launch(agent, Persona.main(name));
			assertEquals(Strings.create(Persona.main(name)), RT.getIn(config(agent), "systemPrompt"), "and each one after it");
		}
		String renamed = Persona.main("Jarvis");
		update(agent, Maps.of("systemPrompt", renamed));
		launch(agent, Persona.main("Tau"));
		assertEquals(Strings.create(renamed), RT.getIn(config(agent), "systemPrompt"), "a name the owner wrote in is theirs");
	}

	/** An edit made before the launch's first message, when config.json's instructions are next looked at. */
	@Test
	void anEditOnThePageIsTheLaterChoice() throws Exception {
		String agent = "page-words";
		launch(agent, "From the file.");
		update(agent, Maps.of("tauDefaults", null)); // an install from before the record
		update(agent, SetupDefaults.instructing("Mine.", "From the file."));
		launch(agent, "From the file.");
		assertEquals(Strings.create("Mine."), RT.getIn(config(agent), "systemPrompt"));
		launch(agent, "The file has changed.");
		assertEquals(Strings.create("The file has changed."), RT.getIn(config(agent), "systemPrompt"));
	}

	/** Sets {@code agent} up as a launch does before its first message, under no name of its own. */
	private static void launch(String agent, String prompt) throws Exception {
		assertTrue(new ChatSession(client, new AppConfig.Chat(agent, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, prompt),
			"Sam", true).ensureAgent());
	}

	@Test
	void anAgentWithNoRecordFollowsTauUnlessItHasSomethingTauNeverGave() {
		assertEquals(List.of(), SetupDefaults.changed(unrecorded()));
		assertEquals(List.of(), SetupDefaults.changed(Maps.of("operation", "op")), "from before these parts had a default");
		for (AVector<ACell> earlier : List.<AVector<ACell>>of(Vectors.of(Strings.create("v/ops/memory")),
				Vectors.of(Strings.create("v/ops/covia/inspect"), Strings.create("v/ops/memory"),
					Strings.create("v/ops/brightside/report-skill-feedback"), Strings.create("compact")))) {
			assertEquals(List.of(), SetupDefaults.changed(unrecorded().assoc(Part.TOOLS.key, earlier)), "" + earlier);
		}
		for (List<String> earlier : List.of(List.of("w/skills"), List.of("w/skills", "v/skills/root"),
				List.of("w/skills", "v/skills/brightside", "v/skills/root"), List.of("w/skills", "v/skills/tau", "v/skills/root"))) {
			AVector<ACell> libraries = Vectors.of(earlier.stream().map(Strings::create).toArray(ACell[]::new));
			assertEquals(List.of(), SetupDefaults.changed(unrecorded().assoc(Part.LIBRARIES.key, libraries)), "" + earlier);
		}
		// The labels have changed over time; what is read has not.
		AVector<ACell> context = Vectors.of(Maps.of("op", "v/ops/memory-recall", "input", Maps.of("path", "w/memory"), "label", "Old"),
			Maps.of("op", "v/ops/memory-recall", "input", Maps.of("path", "n/memory")));
		assertEquals(List.of(), SetupDefaults.changed(unrecorded().assoc(Part.CONTEXT.key, context)));
		assertEquals(List.of(Part.CONTEXT), SetupDefaults.changed(unrecorded().assoc(Part.CONTEXT.key,
			context.conj(Maps.of("op", "v/ops/memory-recall", "input", Maps.of("path", "w/notes"))))));
		assertEquals(List.of(Part.TOOLS), SetupDefaults.changed(unrecorded().assoc(Part.TOOLS.key, Vectors.empty())));
		assertEquals(List.of(Part.TASKS), SetupDefaults.changed(unrecorded().assoc(Part.TASKS.key, CVMBool.FALSE)));
	}

	/** With a record, a value that happens to be an older default is still the owner's choice. */
	@Test
	void anOlderDefaultTheOwnerChoseIsTheirs() {
		AMap<AString, ACell> chosen = fresh().assoc(Part.TOOLS.key, Vectors.of(Strings.create("v/ops/memory")));
		assertEquals(List.of(Part.TOOLS), SetupDefaults.changed(chosen));
		assertFalse(SetupDefaults.keeping(fresh(), chosen).containsKey(Part.TOOLS.key));
		assertEquals(List.of(Part.TOOLS), SetupDefaults.changed(fresh().dissoc(Part.TOOLS.key)), "and so is taking it away");
	}

	@Test
	void everyPartSaysWhatItsDefaultIs() {
		for (Part part : Part.values()) assertFalse(SetupDefaults.words(part).isEmpty(), part.label);
	}
}
