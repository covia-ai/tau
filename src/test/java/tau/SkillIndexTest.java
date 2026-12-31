package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.chat.ChatSession;
import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.adapter.agent.Skills;
import covia.venue.RequestContext;
import covia.grid.Venue;

/**
 * The skills the agent can discover: every skill of every skillset the agent's
 * record names, then the hierarchy those reveal, read in-process — with a
 * later namesake marked shadowed and a child listed under its parent.
 */
class SkillIndexTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
	}

	@Test
	void listsEverySkillTheAgentCanDiscoverThenWhatTheyReveal() throws Exception {
		String did = Identity.of("skilled").userDID(venue.did());
		Venue client = venue.clientAs(did);
		new ChatSession(client, new AppConfig.Chat("skilled-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "Skilled").ensureAgent();
		// The user's own library comes first, so a skill of theirs shadows a shipped namesake.
		client.invoke("v/ops/covia/write", Maps.of("path", "w/skills/coding",
			"value", Maps.of("name", "My coding style", "description", "How this user likes code written.")))
			.get(5, TimeUnit.SECONDS).future().get(5, TimeUnit.SECONDS);
		ACell record = venue.agentRecord(did, "skilled-agent");

		assertEquals(List.of(ChatSession.USER_SKILLSET, TauSkillsAdapter.ROOT), SkillIndex.skillsetsOf(record));
		long jobsBefore = RecordedJobs.of(venue, did);
		List<SkillIndex.Skill> skills = SkillIndex.of(venue, did, record);
		assertEquals(jobsBefore, RecordedJobs.of(venue, did), "a lattice read: no job record");
		assertEquals(8, skills.stream().filter(s -> TauSkillsAdapter.ROOT.equals(s.skillset())).count());
		assertFalse(one(skills, "coding", ChatSession.USER_SKILLSET).shadowed());
		assertTrue(one(skills, "coding", "v/skills/tau-work").shadowed());
		assertTrue(one(skills, "moltbook", "v/skills/tau-integrations").tools().contains("v/ops/moltbook/home"));
		assertTrue(one(skills, "moltbook-setup", "v/skills/tau-moltbook").tools().contains("v/ops/moltbook/register"));
		assertFalse(one(skills, "convex-lattice", "v/skills/tau-harness").shadowed());
		assertFalse(one(skills, "convex-lattice", "v/skills/tau-convex").shadowed());
		assertEquals("w/skills/coding", load(did, "work", "coding").path().toString());
	}

	/** One load of security still stores a secret and tells Thor; each skill beneath it brings the one tool it speaks of. */
	@Test
	void securityKeepsBothToolsAndItsDetailSkillsBringTheirOwn() {
		String did = Identity.of("skill-security").userDID(venue.did());
		AString store = Strings.create("v/ops/secret/set"), alert = Strings.create(Thor.OP_ALERT);
		var security = load(did, "security");
		assertTrue(security.toolOps().contains(store) && security.toolOps().contains(alert), "security alone: " + security.toolOps());
		assertEquals(Vectors.of(store), load(did, "security", "keeping-secrets").toolOps());
		assertEquals(Vectors.of(alert), load(did, "security", "reporting-attacks").toolOps());
		ACell beneath = venue.resolve(did, SkillLibrary.BRANCH + "keeping-secrets/secrets");
		assertNotNull(beneath, "keeping-secrets lists Covia's account of the store");
		assertEquals(venue.resolve(did, SkillLibrary.BRANCH + "security/secrets"), beneath, "the same skill beneath both");
	}

	@Test
	void namedLoadsUseTheSameVariantsThroughEveryParent() {
		String did = Identity.of("skill-routes").userDID(venue.did());
		var tokens = load(did, "covia-grid", "discovery", "mcp-tokens");
		assertEquals(load(did, "security", "mcp-tokens").id(), tokens.id());
		assertTrue(tokens.toolOps().contains(Strings.create("v/ops/token/list")));
		assertFalse(tokens.toolOps().contains(Strings.create("v/ops/mcp/create-token")));
		assertEquals(load(did, "integrations", "platforms", "jira").id(),
			load(did, "integrations", "connections", "jira").id());
		assertFalse(load(did, "integrations", "connections", "telegram").id().equals(
			load(did, "integrations", "messaging", "telegram-bot").id()));
		load(did, "integrations", "messaging", "telegram-bot", "telegram-bot-management");
		load(did, "collaboration", "collaborators", "codex");
		assertEquals(load(did, "collaboration", "identities").id(), load(did, "system", "sovereignty", "identities").id());
		load(did, "collaboration", "orchestrating-agents", "orchestration");
		load(did, "covia-grid", "federation", "shared-data");
		load(did, "interactions", "remembering", "memory");
		load(did, "covia-grid", "convex-lattice", "lattice", "shared-data");
		load(did, "convex", "convex-contracts", "convex-trust");
		assertEquals(load(did, "convex", "treasury", "convex-accounts").id(), load(did, "convex", "convex-accounts").id());
		assertTrue(load(did, "work", "files").toolOps().contains(Strings.create("v/ops/file/roots")),
			"the route the context gives for files ends at the roots");
	}

	/** What stands for a skill is found and loaded in its place, with nothing it led to, and the index says what it stands for. */
	@Test
	void aSkillSwitchedOffOrCopiedGivesWayToTheOwners() throws Exception {
		String did = Identity.of("skill-copies").userDID(venue.did()), work = TauSkillsAdapter.ROOT + "/work";
		String coding = "v/skills/tau-work/coding";
		new ChatSession(venue.clientAs(did), new AppConfig.Chat("copies-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "Copies").ensureAgent();
		ACell record = venue.agentRecord(did, "copies-agent"), original = venue.resolve(did, coding);
		SkillStore.write(venue, did, "w/skills/work", null, SkillCopies.off("work", work));
		SkillStore.write(venue, did, "w/skills/coding", null, SkillCopies.of(coding, Maps.of("name", "coding"), original));

		List<SkillIndex.Skill> skills = SkillIndex.of(venue, did, record);
		assertTrue(one(skills, "work", ChatSession.USER_SKILLSET).off());
		assertTrue(one(skills, "work", TauSkillsAdapter.ROOT).shadowed());
		assertTrue(load(did, "work").toolOps().isEmpty());
		assertThrows(Exception.class, () -> load(did, "work", "files").id(), "what it led to isn't found through it");
		assertEquals(new SkillCopies.Origin(coding, false, true), one(skills, "coding", ChatSession.USER_SKILLSET).origin());

		ACell mine = venue.resolve(did, "w/skills/coding");
		SkillStore.write(venue, did, "w/skills/coding", mine, SkillCopies.of(coding, original, mine));
		SkillStore.delete(venue, did, "w/skills/work", venue.resolve(did, "w/skills/work"));
		skills = SkillIndex.of(venue, did, record);
		assertFalse(one(skills, "coding", ChatSession.USER_SKILLSET).origin().changed());
		assertFalse(one(skills, "work", TauSkillsAdapter.ROOT).shadowed(), "switched on again");
	}

	/** An agent may pin a skill where an earlier build of Tau's put it, or reach it through either parent: all one skill, Covia's and what Tau adds. */
	@Test
	void aSkillCoviaTookOverIsCoviasWhereTauHadIt() {
		String did = Identity.of("skills-taken-over").userDID(venue.did());
		for (String earlier : TauSkillsAdapter.NOW_COVIAS) {
			String name = SkillLibrary.name(earlier);
			ACell covias = venue.resolve(did, TauSkillsAdapter.COVIA_CONNECTIONS + "/" + name), here = venue.resolve(did, earlier);
			assertEquals(RT.getIn(covias, "skill"), RT.getIn(here, "skill"), name + " brings the same tools");
			assertEquals(RT.getIn(covias, "content", "inline") + SkillLibrary.IN_TAU, RT.getIn(here, "content", "inline").toString(), name);
			for (String parent : List.of("platforms", "connections")) {
				assertEquals(here, venue.resolve(did, SkillLibrary.BRANCH + parent + "/" + name), name + " under " + parent);
			}
		}
	}

	/** The same for the Convex skills, five of which Covia names otherwise, and what Tau adds says who signs. */
	@Test
	void aConvexSkillCoviaTookOverIsCoviasWhereTauHadIt() {
		String did = Identity.of("convex-skills-taken-over").userDID(venue.did());
		TauSkillsAdapter.NOW_COVIAS_CONVEX.forEach((earlier, name) -> {
			String address = TauSkillsAdapter.COVIA_CONVEX + "/" + name;
			ACell covias = venue.resolve(did, address), here = venue.resolve(did, earlier);
			assertEquals(Strings.create(name), RT.getIn(here, "name"), earlier);
			assertEquals(RT.getIn(covias, "skill", "tools"), RT.getIn(here, "skill", "tools"), name + " brings the same tools");
			String added = SkillLibrary.addedInTau(address);
			assertEquals(RT.getIn(covias, "content", "inline") + (added == null ? "" : added), RT.getIn(here, "content", "inline").toString(), name);
			// An address that had another beneath it holds that one too, so compare the skill's own parts.
			String parent = "convex-trust".equals(name) ? "convex-contracts" : "convex";
			ACell listed = venue.resolve(did, SkillLibrary.BRANCH + parent + "/" + name);
			for (String part : List.of("name", "description", "content", "skill")) {
				assertEquals(RT.getIn(listed, part), RT.getIn(here, part), name + " under " + parent + ": " + part);
			}
		});
		// The note is on each that speaks of sending a transaction, and on no other.
		for (String name : List.of("convex-accounts", "convex-lisp", "convex-contracts", "convex-trust", "cns", "convex-costs",
				"protonet", "convex-lattice", "convex-peer")) {
			assertEquals(SkillLibrary.IN_TAU_CONVEX, SkillLibrary.addedInTau(TauSkillsAdapter.COVIA_CONVEX + "/" + name), name);
		}
		for (String name : List.of("cpos-consensus", "cad3-data", "convex-ecosystem", "convex")) {
			assertNull(SkillLibrary.addedInTau(TauSkillsAdapter.COVIA_CONVEX + "/" + name), name);
		}
		assertTrue(RT.getIn(venue.resolve(did, SkillLibrary.BRANCH + "covia/convex-peer"), "content", "inline").toString()
			.endsWith(SkillLibrary.IN_TAU_CONVEX), "where Tau's convex is not the parent");
		assertTrue(load(did, "convex", "treasury").toolOps().contains(Strings.create("v/ops/tau/ask-njord")),
			"the one way to the tool that asks Njord for a transaction");
		// Covia's account of storage encryption is written for any venue, and is listed where Tau's etch is not.
		ACell store = venue.resolve(did, SkillLibrary.BRANCH + "venue/storage-encryption");
		assertEquals(RT.getIn(venue.resolve(did, "v/skills/venue/storage-encryption"), "content", "inline") + SkillLibrary.IN_TAU_STORE,
			RT.getIn(store, "content", "inline").toString());
		assertEquals(store, venue.resolve(did, SkillLibrary.BRANCH + "etch/storage-encryption"));
	}

	private static Skills.ResolvedSkill load(String did, String... route) {
		var ctx = RequestContext.of(Strings.create(did));
		var sources = Skills.SkillSources.ofSkillsets(Vectors.of(ChatSession.USER_SKILLSET, TauSkillsAdapter.ROOT));
		Skills.ResolvedSkill skill = null;
		for (String name : route) {
			skill = Skills.resolveByName(venue.engine(), ctx, sources, name);
			sources = Skills.effectiveSources(sources,
				Maps.of(skill.path(), Maps.of("skills", skill.skills(), "skillsets", skill.skillsets())));
		}
		return skill;
	}

	private static SkillIndex.Skill one(List<SkillIndex.Skill> skills, String name, String skillset) {
		return skills.stream().filter(s -> name.equals(s.name()) && skillset.equals(s.skillset()))
			.findFirst().orElseThrow(() -> new AssertionError(name + " under " + skillset + " is listed: " + skills));
	}

	private static List<String> names(List<SkillIndex.Finder> agents) {
		return agents.stream().map(SkillIndex.Finder::name).toList();
	}

	/** A copy or a skill the owner wrote, switched off, is a note to every agent, and says to the owner alone what it is. */
	@Test
	void anOwnSkillSwitchedOffIsOnlyANoteToAgents() throws Exception {
		String did = Identity.of("skill-kept").userDID(venue.did()), coding = "v/skills/tau-work/coding";
		new ChatSession(venue.clientAs(did), new AppConfig.Chat("kept-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "Kept").ensureAgent();
		ACell record = venue.agentRecord(did, "kept-agent"), original = venue.resolve(did, coding);
		ACell inner = Maps.of("name", "house-style", "description", "INNER", "content", Maps.of("inline", "INNER TEXT"));
		ACell copy = SkillCopies.of(coding, original, RT.ensureMap(original).assoc(Strings.create("house-style"), inner));
		ACell own = Maps.of("name", "report", "description", "MINE", "content", Maps.of("inline", "MY TEXT"),
			"skill", Maps.of("tools", Vectors.of(Strings.create("v/ops/covia/read"))));
		SkillStore.write(venue, did, "w/skills/coding", null, copy);
		SkillStore.write(venue, did, "w/skills/report", null, own);
		SkillIndex.Skill given = one(SkillIndex.of(venue, did, record), "coding", "v/skills/tau-work");
		assertEquals(new SkillIndex.Instead("w/skills/coding", SkillIndex.Why.COPY), given.instead());

		assertTrue(load(did, "report").toString().contains("MY TEXT"), "on, an agent gets the text, so its absence below means something");
		assertFalse(load(did, "report").toolOps().isEmpty());
		SkillStore.write(venue, did, "w/skills/coding", copy, SkillCopies.off("coding", "w/skills/coding", copy));
		SkillStore.write(venue, did, "w/skills/report", own, SkillCopies.off("report", "w/skills/report", own));
		List<SkillIndex.Skill> skills = SkillIndex.of(venue, did, record);
		assertEquals(new SkillIndex.Instead("w/skills/coding", SkillIndex.Why.OFF), one(skills, "coding", "v/skills/tau-work").instead());
		SkillIndex.Skill off = one(skills, "coding", ChatSession.USER_SKILLSET), report = one(skills, "report", ChatSession.USER_SKILLSET);
		assertEquals(coding, off.origin().path(), "a copy still names what it was copied from");
		assertEquals(RT.getIn(original, "description").toString(), off.origin().was().description());
		assertTrue(off.origin().was().kept());
		assertEquals(new SkillCopies.Was("MINE", List.of("v/ops/covia/read"), List.of(), true), report.origin().was());
		assertTrue(SkillIndex.tools(venue, did, List.of(report)).containsKey("v/ops/covia/read"), "its tools go by name");
		for (String name : List.of("coding", "report")) {
			Skills.ResolvedSkill loaded = load(did, name);
			assertTrue(loaded.toolOps().isEmpty(), name);
			assertFalse((loaded.toString() + one(skills, name, ChatSession.USER_SKILLSET).description()).contains("MY TEXT"), name);
			assertEquals("Switched off by the owner. Don't load it.", one(skills, name, ChatSession.USER_SKILLSET).description());
		}
		assertTrue(skills.stream().noneMatch(s -> s.name().equals("house-style")), "nothing kept in the note is found");

		SkillStore.write(venue, did, "w/skills/coding", venue.resolve(did, "w/skills/coding"),
			SkillCopies.kept(venue.resolve(did, "w/skills/coding")));
		assertEquals(copy, venue.resolve(did, "w/skills/coding"), "byte for byte");
	}

	/** A skill that was switched off says what it is as it did when on, and one whose original has gone says that. */
	@Test
	void aNoteSaysWhatItSwitchedOff() throws Exception {
		String did = Identity.of("skill-was").userDID(venue.did()), remember = "v/skills/tau-root/covia-grid";
		new ChatSession(venue.clientAs(did), new AppConfig.Chat("was-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "Was").ensureAgent();
		ACell record = venue.agentRecord(did, "was-agent");
		SkillIndex.Skill on = one(SkillIndex.of(venue, did, record), "covia-grid", TauSkillsAdapter.ROOT);
		SkillStore.write(venue, did, "w/skills/covia-grid", null, SkillCopies.off("covia-grid", remember));
		SkillStore.write(venue, did, "w/skills/lost", null, SkillCopies.off("lost", "v/skills/tau-root/lost"));
		List<SkillIndex.Skill> skills = SkillIndex.of(venue, did, record);
		SkillCopies.Was was = one(skills, "covia-grid", ChatSession.USER_SKILLSET).origin().was();
		assertEquals(on.description(), was.description());
		assertEquals(on.tools(), was.tools());
		assertEquals(java.util.Set.copyOf(on.children()), java.util.Set.copyOf(was.children()));
		assertFalse(was.children().isEmpty());
		assertFalse(was.kept());
		assertNull(one(skills, "lost", ChatSession.USER_SKILLSET).origin().was());

		// Two skills of one name with nothing else to do with each other.
		SkillStore.write(venue, did, "w/skills/coding", null, Maps.of("name", "coding", "description", "Mine."));
		assertEquals(SkillIndex.Why.NAME, one(SkillIndex.of(venue, did, record), "coding", "v/skills/tau-work").instead().why());
	}

	/** Each skill is listed against the owner's agents whose libraries lead to it; a shadowed one against none. */
	@Test
	void namesTheAgentsThatCanFindEachSkill() throws Exception {
		String did = Identity.of("skill-users").userDID(venue.did());
		Venue client = venue.clientAs(did);
		new ChatSession(client, new AppConfig.Chat("first-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "First").ensureAgent();
		new ChatSession(client, new AppConfig.Chat("second-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "You are a test assistant."), "Second").ensureAgent();
		client.invoke("v/ops/covia/write", Maps.of("path", "w/skills/coding",
			"value", Maps.of("name", "coding", "description", "How this user likes code written.")))
			.get(5, TimeUnit.SECONDS).future().get(5, TimeUnit.SECONDS);
		var users = SkillIndex.users(venue, did, (record, id) -> id, null, null);
		assertEquals(List.of("first-agent", "second-agent"), names(users.get("w/skills/coding")));
		assertEquals(covia.grid.Principals.agentDID(Strings.create(did), Strings.create("first-agent")).toString(),
			users.get("w/skills/coding").getFirst().did(), "each with the identity its mark is made from");
		assertEquals(null, users.get("v/skills/tau-work/coding"), "the shipped namesake is found by nobody");
		assertEquals(List.of("first-agent", "second-agent"), names(users.get("v/skills/tau-root/work")));
	}
}
