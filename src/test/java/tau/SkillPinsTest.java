package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Venue;
import tau.chat.ChatSession;

/** An agent made from a template goes by its owner's own version of the template's skill while they have one. */
class SkillPinsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final String OWN = "w/skills/research", WORDS = "Always ask my librarian first.";

	private final EmbeddedVenue venue = shared.venue();
	private final String owner = Identity.of("pin-owner").userDID(venue.did());
	private final Venue client = venue.clientAs(owner);

	private ACell run(String op, ACell input) throws Exception {
		return client.run(op, input).get(20, TimeUnit.SECONDS);
	}

	private boolean pinned(String path) {
		return CVMBool.TRUE.equals(RT.getIn(venue.agentRecord(owner, "finder"), Fields.CONFIG, Fields.LOADS, path, "skill"));
	}

	private String context() throws Exception {
		return String.valueOf(run("v/ops/agent/context", Maps.of(Fields.AGENT_ID, "finder")));
	}

	@Test
	void thePinFollowsTheOwnersOwnVersionAndGoesBackWithIt() throws Exception {
		new ChatSession(client, new AppConfig.Chat("finder", AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION,
			"Echo the user."), "Sam").pinning(TauSkillsAdapter.RESEARCH).ensureAgent();
		SkillPins.follow(venue, owner);
		assertTrue(pinned(TauSkillsAdapter.RESEARCH), "with none of their own, Tau's");

		ACell before = SkillPins.own(venue, owner);
		run("v/ops/covia/write", Maps.of("path", OWN, "value", Maps.of("name", "research")));
		assertFalse(before.equals(SkillPins.own(venue, owner)), "a write is noticed");
		SkillPins.follow(venue, owner);
		assertTrue(pinned(TauSkillsAdapter.RESEARCH), "one that does not load yet changes nothing");

		run("v/ops/covia/write", Maps.of("path", OWN, "value", Maps.of("name", "research",
			"description", "How we research", "content", Maps.of("contentType", "text/markdown", "inline", WORDS), "skill", Maps.empty())));
		SkillPins.follow(venue, owner);
		assertTrue(pinned(OWN));
		assertFalse(pinned(TauSkillsAdapter.RESEARCH));
		assertTrue(context().contains(WORDS), "the agent is given the owner's");
		AgentInfo.Summary page = AgentInfo.load(client, venue.agentRecord(owner, "finder"), "finder", owner, "Sam", false);
		assertEquals(java.util.List.of(OWN, ChatSession.CONTEXT_LOAD_KEY),
			page.pins().stream().map(AgentInfo.Pin::ref).sorted(java.util.Comparator.reverseOrder()).toList(), "and its page names what it has");

		run("v/ops/tau/delete-skill", Maps.of("name", "research"));
		SkillPins.follow(venue, owner);
		assertTrue(pinned(TauSkillsAdapter.RESEARCH), "back to Tau's");
		assertFalse(pinned(OWN));

		SkillStore.write(venue, owner, OWN, null, SkillCopies.off("research", TauSkillsAdapter.RESEARCH));
		SkillPins.follow(venue, owner);
		assertTrue(pinned(OWN) && !pinned(TauSkillsAdapter.RESEARCH), "switched off, so it is told so");
		run("v/ops/tau/delete-skill", Maps.of("name", "research"));
		SkillPins.follow(venue, owner);
		assertFalse(context().contains(WORDS));
		assertFalse(PrivateChats.loadPrivate(OWN, RT.getIn(venue.agentRecord(owner, "finder"), Fields.CONFIG, Fields.LOADS, OWN),
			path -> false), "and nothing of the owner's is pinned any more, so its chats start clean");
	}

	/** An agent set up again while a pin moves names only Tau's own load, so it can't put the pin back. */
	@Test
	void settingAnAgentUpAgainLeavesItsPinsAlone() {
		AMap<AString, ACell> loads = Maps.of(TauSkillsAdapter.RESEARCH, Maps.of("skill", CVMBool.TRUE));
		assertEquals(java.util.Set.of(Strings.create(ChatSession.CONTEXT_LOAD_KEY)), RT.ensureMap(tau.chat.AgentSetup.config("op",
			AppConfig.ECHO_LLM_OPERATION, "", null, null, null, loads).get(Fields.LOADS)).keySet());
	}

	@Test
	void anAgentsFirstVersionOfATemplatesSkillAsksAsReplacingItDoes() {
		ChangeGate gate = new ChangeGate(venue.engine());
		for (String path : java.util.List.of(OWN, OWN + "/content", "/w/skills/coding", owner + "/w/skills/writing")) {
			for (String op : java.util.List.of("v/ops/covia/write", "v/ops/covia/append")) {
				assertEquals(ChangeGate.Change.OVERWRITE, gate.change(op, Maps.of("path", path, "value", "x"), owner), op + " " + path);
			}
		}
		assertEquals(ChangeGate.Change.OVERWRITE, gate.change("v/ops/covia/copy", Maps.of("from", "w/x", "to", OWN), owner));
		assertEquals(ChangeGate.Change.OVERWRITE, gate.change("v/ops/covia/write",
			Maps.of("path", convex.core.data.Vectors.of("w", "skills", "coding"), "value", "x"), owner));
		// Nor inside a value written at the place that holds it, for an owner with no skills yet.
		String fresh = Identity.of("pin-newcomer").userDID(venue.did());
		venue.clientAs(fresh);
		for (ACell place : java.util.List.of(Strings.create("w/skills"), convex.core.data.Vectors.of("w", "skills"), Strings.create("w/skills/"), Strings.create("w"))) {
			assertEquals(ChangeGate.Change.OVERWRITE, gate.change("v/ops/covia/write", Maps.of("path", place, "value", Maps.empty()), fresh), "" + place);
			assertEquals(ChangeGate.Change.OVERWRITE, gate.change("v/ops/covia/copy", Maps.of("from", "n/x", "to", place), fresh), "" + place);
		}
		assertEquals(ChangeGate.Change.NEW, gate.change("v/ops/covia/write", Maps.of("path", "w/skills/tea-making", "value", "x"), owner));
		assertEquals(ChangeGate.Change.NEW, gate.change("v/ops/covia/write", Maps.of("path", "w/research/plan", "value", "x"), owner));
	}

	@Test
	void onlyATemplatesSkillIsMovedAndOnlyWhenItMust() {
		AMap<AString, ACell> pin = Maps.of("skill", CVMBool.TRUE, "budget", 9000L);
		AMap<AString, ACell> loads = Maps.of(TauSkillsAdapter.CODING, pin, TauSkillsAdapter.SKILLS, pin, "tau-context", Maps.of("op", "x"));
		assertNull(SkillPins.moved(loads, path -> false));
		AMap<AString, ACell> moved = SkillPins.moved(loads, path -> true);
		assertEquals(2, moved.count(), moved.toString());
		assertEquals(pin, moved.get(Strings.create("w/skills/coding")), "with the settings it had");
		assertNull(moved.get(Strings.create(TauSkillsAdapter.CODING)));
		// Pinned in both places already: the owner's stays, once.
		AMap<AString, ACell> both = SkillPins.moved(Maps.of(TauSkillsAdapter.CODING, pin, "w/skills/coding", pin), path -> true);
		assertNotNull(both);
		assertEquals(1, both.count(), both.toString());
		assertNull(SkillPins.moved(null, path -> true));
	}
}
