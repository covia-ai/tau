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
		assertFalse(context().contains(WORDS));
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
