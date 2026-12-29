package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.model.AgentPermissions;
import tau.model.AgentRights;
import tau.model.AgentRights.Choice;
import tau.model.AgentRights.Right;
import tau.model.AgentTemplate;
import tau.model.PrivateAgent;

/** What an owner chooses, permission by permission, is what the venue holds the agent to. */
class AgentRightsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	static Path project;

	@BeforeAll
	static void shortWaits() {
		ShortGateWaits.hold();
	}

	@AfterAll
	static void restoreWaits() {
		ShortGateWaits.release();
	}

	private static Right right(String with, String can) {
		return AgentRights.ALL.stream().filter(r -> r.with().equals(with) && r.can().equals(can)).findFirst().orElseThrow();
	}

	private static final Right WRITE = right("w/", "crud/write"), MEMORY = right("w/memory", "crud/write"), POST = right("x/room/", "room/post"),
		MAKE_ROOM = right("x/room/", "room/create"), STORE = right("a/", "asset/store"), CODE = right("claudecode/", "claudecode/run");

	@Test
	void everyGrantOfTausOwnSetsIsAPermissionToChoose() {
		for (AgentTemplate template : AgentTemplate.values()) if (template != AgentTemplate.PRIVATE) covered(AgentPermissions.caps(template));
		covered(AgentPermissions.ASSISTANT);
	}

	/** All off leaves only what is bound to an address, so nothing in {@code caps} is out of the owner's reach. */
	private static void covered(AVector<ACell> caps) {
		AVector<ACell> left = AgentRights.choose(caps, all(Choice.OFF));
		for (ACell cap : left) assertTrue(RT.getIn(cap, "nb", "url") != null, "not offered: " + cap);
		assertEquals(caps, AgentRights.choose(caps, AgentRights.of(caps)), "what is unchanged stays as it is");
	}

	private static Map<Right, Choice> all(Choice choice) {
		Map<Right, Choice> out = new java.util.LinkedHashMap<>();
		for (Right r : AgentRights.ALL) out.put(r, choice);
		return out;
	}

	@Test
	void aChoiceChangesItsOwnGrantAlone() {
		AVector<ACell> caps = AgentPermissions.ASSISTANT;
		AVector<ACell> next = AgentRights.choose(caps, Map.of(WRITE, Choice.ALLOWED, POST, Choice.OFF, CODE, Choice.ASKS));
		assertEquals(caps.count() - 1, next.count());
		Map<Right, Choice> before = AgentRights.of(caps), after = AgentRights.of(next);
		assertEquals(List.of(Choice.ALLOWED, Choice.OFF, Choice.ASKS), List.of(after.get(WRITE), after.get(POST), after.get(CODE)));
		for (Right r : AgentRights.ALL) if (r != WRITE && r != POST && r != CODE) assertEquals(before.get(r), after.get(r), r.words());
		assertEquals(caps, AgentRights.choose(next, before).stream().sorted(java.util.Comparator.comparing(c -> caps.indexOf(c)))
			.collect(java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.toList(), Vectors::create)), "and back");
	}

	@Test
	void aWiderGrantDecidesWhatItTakesIn() {
		assertNull(AgentRights.decided(AgentPermissions.caps(AgentTemplate.BLANK), MEMORY));
		assertEquals(Choice.ALLOWED, AgentRights.decided(AgentPermissions.ASSISTANT, MEMORY).choice(), "the gate never asks about the shared memory");
		AVector<ACell> wide = Vectors.of(Maps.of("with", "w/", "can", "crud"));
		assertEquals(Choice.ALLOWED, AgentRights.decided(wide, WRITE).choice());
		assertEquals(wide, AgentRights.choose(wide, Map.of(WRITE, Choice.OFF)), "which stays the owner's own");
	}

	@Test
	void whatWouldReachPastThemIsNeverAllowedOutright() {
		for (String[] r : new String[][] { { "g/", "agent/create" }, { "g/", "agent/write" }, { "s/", "secret/write" } }) {
			assertFalse(right(r[0], r[1]).choices().contains(Choice.ALLOWED), r[1]);
		}
		for (Right r : AgentRights.ALL) {
			Choice most = AgentRights.of(PrivateAgent.CAPS).get(r);
			for (Choice c : Choice.values()) {
				List<Choice> offered = AgentRights.offered(r, most, true);
				if (offered == null || !offered.contains(c)) continue;
				assertTrue(PrivateAgent.withinCaps(AgentRights.choose(PrivateAgent.CAPS, Map.of(r, c))), "still private: " + r.words() + " " + c);
			}
		}
	}

	@Test
	void theVenueHoldsTheAgentToIt() throws Exception {
		EmbeddedVenue venue = shared.venue();
		AString owner = Strings.create(Identity.of("rights-owner").userDID(venue.did()));
		venue.engine().configureAdapter(ClaudeCode.ADAPTER, Maps.of("command", RT.cvm(FakeClaudeCli.command()),
			"projects", Maps.of("rights", Maps.of("path", project.toString(), "user", owner))));
		new ChatSession(venue.clientAs(owner.toString()), new AppConfig.Chat("helper", AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION,
			"Echo."), "Sam").withCaps(AgentPermissions.ASSISTANT).ensureAgent();
		RequestContext agent = venue.engine().context(owner, Principals.agentDID(owner, Strings.create("helper")));
		String room = "rights-" + System.nanoTime();
		ACell post = Maps.of("room", room, "text", "Good morning"), code = Maps.of("project", "rights", "prompt", "Tidy up");
		run("v/ops/room/create", Maps.of("room", room), agent);
		run("v/ops/covia/write", Maps.of("path", "w/plan", "value", "one"), agent);

		change(owner, Map.of(WRITE, Choice.ALLOWED, POST, Choice.ASKS, MAKE_ROOM, Choice.ASKS, STORE, Choice.ASKS, CODE, Choice.ASKS));
		run("v/ops/covia/write", Maps.of("path", "w/plan", "value", "two"), agent);
		assertEquals(0, open(owner).size(), "an overwrite it is allowed asks nothing");
		waits("v/ops/room/post", post, agent);
		waits("v/ops/room/create", Maps.of("room", room + "-two"), agent);
		waits("v/ops/asset/store", Maps.of("metadata", Maps.of("name", "x")), agent);
		waits("v/ops/claudecode/run", code, agent);
		List<Inbox.Request> cards = open(owner);
		assertEquals(4, cards.size(), "a card for each");
		assertTrue(cards.stream().anyMatch(c -> c.title().contains(room) && c.description().contains("Good morning")), "the post is there to judge");
		assertTrue(cards.stream().anyMatch(c -> c.title().contains("rights") && c.description().contains("Tidy up")), "and the coding job");
		for (Inbox.Request card : cards) {
			Inbox.answer(venue.clientAs(owner.toString()), card.id(), new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
		}
		run("v/ops/room/post", post, agent);
		run("v/ops/claudecode/run", code, agent);

		change(owner, Map.of(WRITE, Choice.OFF, MEMORY, Choice.OFF, POST, Choice.OFF, CODE, Choice.OFF));
		for (String[] refused : new String[][] { { "v/ops/covia/write", "w/new" }, { "v/ops/covia/write", "w/memory" } }) {
			assertThrows(Exception.class, () -> run(refused[0], Maps.of("path", refused[1], "value", "no"), agent), refused[1]);
		}
		assertThrows(Exception.class, () -> run("v/ops/room/post", Maps.of("room", room, "text", "Again"), agent));
		assertThrows(Exception.class, () -> run("v/ops/claudecode/run", Maps.of("project", "rights", "prompt", "More"), agent));
		assertEquals(0, open(owner).size(), "off is refused, not asked");
		assertThrows(IllegalStateException.class, () -> Tau.changeRights(venue, owner.toString(), "helper", false, true, Map.of(POST, Choice.ALLOWED)),
			"chosen for an agent that was Unrestricted, which this isn't");
	}

	private static void change(AString owner, Map<Right, Choice> chosen) throws Exception {
		Tau.changeRights(shared.venue(), owner.toString(), "helper", false, false, chosen);
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return shared.venue().engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static void waits(String op, ACell input, RequestContext ctx) {
		Throwable e = assertThrows(Exception.class, () -> run(op, input, ctx), op);
		while (e.getCause() != null && e.getCause() != e) e = e.getCause();
		assertTrue(String.valueOf(e.getMessage()).contains(ChangeGate.WAITING_PREFIX), op + ": " + e.getMessage());
	}

	private static List<Inbox.Request> open(AString owner) {
		return Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString()).stream().filter(Inbox.Request::open).toList();
	}
}
