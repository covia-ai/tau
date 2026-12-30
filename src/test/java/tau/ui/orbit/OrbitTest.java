package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.Inbox;
import tau.SessionHistory;
import tau.rooms.Rooms;

/** The orbit drawings' nodes come only from records the venue keeps, and nothing is drawn without them. */
class OrbitTest {

	static final String ME = "did:key:zMe";
	static final String VENUE = "did:web:home";

	static SessionHistory.Step tool(String name, String call) {
		return new SessionHistory.Step(true, name, null, false, call);
	}

	static SessionHistory.Activity turn(SessionHistory.Step... steps) {
		return new SessionHistory.Activity(List.of(steps));
	}

	@Test
	void anEmptyChatDrawsNothing() {
		assertTrue(Orbit.fromSteps(List.of(), null, ME, "tau").isEmpty());
		assertTrue(Orbit.fromSteps(null, null, ME, "tau").isEmpty());
		assertTrue(Orbit.fromSteps(List.of(new SessionHistory.Message("user", "hi", null, false, false)), null, ME, "tau").isEmpty());
	}

	@Test
	void stepsThatAskNoAgentByNameDrawNothing() {
		var items = List.<SessionHistory.Item>of(turn(
			tool("file_read", "{\"path\":\"a.txt\"}"),
			tool("claude_code_run", "{\"prompt\":\"fix it\"}"),
			tool("agent_request", "{\"input\":\"no agent named\"}"),
			tool("agent_request", "not json"),
			new SessionHistory.Step(false, "Thinking", null, false, null)));
		assertTrue(Orbit.fromSteps(items, null, ME, "tau").isEmpty());
	}

	@Test
	void eachAgentAskedIsOneNodeInTheOrderFirstAsked() {
		var items = List.<SessionHistory.Item>of(
			turn(tool("agent_request", "{\"agentId\":\"scout\",\"input\":\"look\"}")),
			turn(tool("agent_message", "{\"agentId\":\"g/relay\"}"), tool("agent_request", "{\"agentId\":\"/g/scout\"}")));
		List<Orbit.Node> nodes = Orbit.fromSteps(items, null, ME, "tau");
		assertEquals(List.of("scout", "relay"), nodes.stream().map(Orbit.Node::id).toList());
		assertEquals(ME + "/g/scout", nodes.get(0).colourKey());
		assertEquals("your agent", nodes.get(0).kind());
		assertFalse(nodes.get(0).dashed());
	}

	@Test
	void theChatsOwnAgentIsNeverANode() {
		var items = List.<SessionHistory.Item>of(turn(tool("agent_request", "{\"agentId\":\"tau\"}")));
		assertTrue(Orbit.fromSteps(items, null, ME, "tau").isEmpty());
	}

	@Test
	void anotherHomesAgentIsKeyedByItsOwner() {
		var items = List.<SessionHistory.Item>of(turn(tool("agent_request", "{\"agentId\":\"did:key:zThem/g/scout\"}")));
		Orbit.Node n = Orbit.fromSteps(items, null, ME, "tau").get(0);
		assertEquals("did:key:zThem/g/scout", n.colourKey());
		assertEquals("another Home's agent", n.kind());
	}

	@Test
	void pathsAndDidsReferToOneAgentPerOwner() {
		var items = List.<SessionHistory.Item>of(turn(
			tool("agent_request", "{\"agentId\":\"did:key:zMe:g:scout\"}"),
			tool("agent_request", "{\"agentId\":\"scout\"}"),
			tool("agent_request", "{\"agentId\":\"did:key:zThem:g:scout\"}"),
			tool("agent_request", "{\"agentId\":\"did:key:zThem/g/scout\"}")));
		var nodes = Orbit.fromSteps(items, null, ME, "tau");
		assertEquals(2, nodes.size());
		assertTrue(nodes.getFirst().agentOf(ME));
		assertFalse(nodes.getLast().agentOf(ME));
		assertEquals("did:key:zThem/g/scout", nodes.getLast().colourKey());
		assertEquals(List.of(nodes.getLast()), Orbit.fromSteps(items, null, ME, "scout"));
		assertNull(Orbit.agent(ME + "/g/scout/g/scout", ME, "tau"));
		assertNull(Orbit.agent("scout", null, "tau"));
		assertFalse(new Orbit.Node("scout", "Scout", "your agent", "token", ME + "/g/scout").agentOf(ME));
	}

	@Test
	void callsThroughInvokeToolAndTheTurnInFlightCount() {
		var items = List.<SessionHistory.Item>of(turn(tool("invoke_tool",
			"{\"name\":\"agent_request\",\"input\":{\"agentId\":\"scout\"}}")));
		var live = turn(tool("agent_chat", "{\"agentId\":\"relay\"}"));
		assertEquals(List.of("scout", "relay"), Orbit.fromSteps(items, live, ME, "tau").stream().map(Orbit.Node::id).toList());
	}

	@Test
	void stepsFoldedIntoASummaryStillCount() {
		var earlier = List.<SessionHistory.Item>of(turn(tool("agent_request", "{\"agentId\":\"scout\"}")));
		var items = List.<SessionHistory.Item>of(new SessionHistory.Summary("kept", 3, earlier));
		assertEquals(1, Orbit.fromSteps(items, null, ME, "tau").size());
	}

	@Test
	void aRoomOfOnlyYourPostsDrawsNothing() {
		assertTrue(Orbit.fromPosts(List.of(new Rooms.Post(String.valueOf(1), 1, ME, null, "hi")), ME, VENUE, "tau").isEmpty());
		assertTrue(Orbit.fromPosts(List.of(), ME, VENUE, "tau").isEmpty());
	}

	@Test
	void aRoomDrawsEveryoneElseAndDashesWhatCameThroughAToken() {
		var posts = List.of(
			new Rooms.Post(String.valueOf(1), 1, ME, null, "start"),
			new Rooms.Post(String.valueOf(2), 2, ME + ":g:scout", null, "found it"),
			new Rooms.Post(String.valueOf(3), 3, ME, "relay-bot", "relayed"),
			new Rooms.Post(String.valueOf(4), 4, ME + ":g:scout", null, "again"));
		List<Orbit.Node> nodes = Orbit.fromPosts(posts, ME, VENUE, "tau");
		assertEquals(2, nodes.size());
		assertEquals(ME + "/g/scout", nodes.get(0).colourKey());
		assertFalse(nodes.get(0).dashed());
		assertTrue(nodes.get(1).dashed());
		assertEquals("relay-bot", nodes.get(1).token());
		assertEquals(List.of("relay-bot"), Orbit.tokens(nodes));
		assertEquals("relay-bot, outside agent, through an access token", nodes.get(1).spoken());
	}

	@Test
	void yourMainAgentIsTheRoomsCentreAndNeverANode() {
		var posts = List.of(new Rooms.Post(String.valueOf(1), 1, ME + ":g:tau", null, "draft"), new Rooms.Post(String.valueOf(2), 2, ME + ":g:scout", null, "ok"));
		assertEquals(List.of("scout"), Orbit.fromPosts(posts, ME, VENUE, "tau").stream().map(Orbit.Node::id).toList());
	}

	static Inbox.Request request(String from, String agent) {
		return new Inbox.Request("r1", from, agent, "Send it", null, List.of(), "PENDING", 0, 0, null, ME);
	}

	@Test
	void aRequestsAskerIsItsAgentAndNeverDashed() {
		Orbit.Node own = Orbit.asker(request(null, "Release notes"), ME);
		assertEquals("Release notes", own.name());
		assertEquals("your agent", own.kind());
		assertEquals(ME + "/g/Release notes", own.colourKey());
		assertFalse(own.dashed());
		assertEquals("your agent", Orbit.asker(request(ME + ":g:writer", "writer"), ME).kind());
		Orbit.Node theirs = Orbit.asker(request("did:key:zThem:g:writer", "writer"), ME);
		assertEquals("did:key:zThem/g/writer", theirs.colourKey());
		assertFalse(theirs.dashed());
	}

	@Test
	@org.junit.jupiter.api.parallel.ResourceLock("tau.ui.orbit.Orbit.names")
	void everyDrawingNamesAnAgentAsTheSidebarDoes() {
		try {
			List<tau.model.AgentRef> agents = List.of(new tau.model.AgentRef("Tau", "Tau"), new tau.model.AgentRef("named-scout", "Scout"));
			Orbit.setAgents(null, null, null);
			assertTrue(Orbit.setAgents(ME, "Tau", agents), "new names: drawings already shown redraw");
			assertFalse(Orbit.setAgents(ME, "Tau", agents), "the same names: nothing to redraw");
			Orbit.Node asker = Orbit.asker(request(ME + ":g:named-scout", "named-scout"), ME);
			assertEquals("Scout", asker.name(), "the display name, not the id");
			assertEquals("named-scout", asker.id());
			assertEquals("Scout", Orbit.agent("named-scout", ME, "Tau").name());
			assertEquals("another", Orbit.agent("did:key:zThem/g/another", ME, "Tau").name(), "no display name: the id");
			assertEquals("Scout", Orbit.agentName("named-scout"), "the Jobs list names an agent as the sidebar does");
			assertEquals("another", Orbit.agentName("another"), "no display name: the id");
			assertTrue(Orbit.isMain(Orbit.asker(request(ME + ":g:Tau", "Tau"), ME)), "Tau asking is the core");
			assertFalse(Orbit.isMain(asker));
		} finally {
			Orbit.setAgents(null, null, null);
		}
	}

	@Test
	void aRequestWithNeitherAgentNorCallerHasNoAsker() {
		assertNull(Orbit.asker(request(null, null), ME));
		assertNull(Orbit.asker(null, ME));
		assertEquals("caller", Orbit.asker(request("did:key:zThem", null), ME).kind());
	}

	@Test
	void theRoomCaptionNamesPrivacyAndTokens() {
		assertEquals("Private room", Orbit.roomCaption(false, List.of()));
		assertEquals("Public room, posts via relay-bot, ci", Orbit.roomCaption(true, List.of("relay-bot", "ci")));
	}

	/** The never-list: no character in the strip, the route line, the ring map or "With you"; motion is all they read. */
	@Test
	void noCharacterIsDrawnInTheOrbitMarks() throws Exception {
		List<java.nio.file.Path> files = new java.util.ArrayList<>();
		try (var dir = java.nio.file.Files.list(java.nio.file.Path.of("src/main/java/tau/ui/orbit"))) {
			dir.forEach(files::add);
		}
		files.add(java.nio.file.Path.of("src/main/java/tau/ui/shell/WithYou.java"));
		files.add(java.nio.file.Path.of("src/main/java/tau/ui/components/OrbitMarks.java"));
		for (java.nio.file.Path f : files) {
			String src = java.nio.file.Files.readString(f).replace("tau.ui.character.Motion", "");
			assertFalse(src.contains("tau.ui.character"), f + " draws only marks, never the character");
			assertFalse(src.contains("Figure") || src.contains("Mascot"), f + " draws only marks, never the character");
		}
	}

	@Test
	void onlyAnAgentRequestStillWaitingForItsResultIsAsking() {
		SessionHistory.Step done = new SessionHistory.Step(true, "agent_request", "Here is the order.", false,
			"{\"agentId\":\"relay\"}");
		var live = turn(done, tool("agent_request", "{\"agentId\":\"scout\",\"input\":\"look\"}"));
		assertEquals(List.of("scout"), Orbit.asking(live, ME, "tau").stream().map(Orbit.Node::id).toList());
		assertTrue(Orbit.asking(null, ME, "tau").isEmpty(), "no turn in flight, nobody is being asked");
	}

	@Test
	void anAgentRequestThatCameBackRefusedNamesThePermission() {
		SessionHistory.Step refused = new SessionHistory.Step(true, "agent_request",
			"Capability denied: requires agent/request on " + ME + "/g/scout", true, "{\"agentId\":\"scout\"}");
		SessionHistory.Step failed = new SessionHistory.Step(true, "agent_request", "Something else broke", true,
			"{\"agentId\":\"relay\"}");
		var items = List.<SessionHistory.Item>of(turn(refused, failed));
		assertEquals(java.util.Map.of(ME + "/g/scout", "agent/request"), Orbit.refusals(items, null, ME, "tau"));
		// Asked again and answered: no longer refused.
		var later = List.<SessionHistory.Item>of(turn(refused), turn(new SessionHistory.Step(true, "agent_request", "Done.", false,
			"{\"agentId\":\"scout\"}")));
		assertTrue(Orbit.refusals(later, null, ME, "tau").isEmpty());
	}

	@Test
	void aNodeIsDrawnAsATokensToolOrAnAgent() {
		Orbit.Node relay = new Orbit.Node("relay", "relay", "outside agent", "relay-bot", "k/relay");
		OrbitPainter.Planet p = Orbit.planet(relay, OrbitPainter.State.IDLE, null);
		assertEquals(OrbitPainter.Kind.CLIENT, p.kind());
		assertEquals("relay-bot", p.tokenName());
		assertEquals(OrbitPainter.Kind.AGENT, Orbit.planet(new Orbit.Node("scout", "scout", "your agent", null, "k/scout"),
			OrbitPainter.State.IDLE, null).kind());
	}
}
