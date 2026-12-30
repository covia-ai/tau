package tau;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.token.TokenAdapter;
import covia.venue.Engine;
import covia.venue.RequestContext;

/** Tau's Social integration, through the desktop client and the MCP endpoint. */
class RoomsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final long WAIT = 20;

	@Test
	void replyAndRetryAreBoundToStableIds() throws Exception {
		var owner = owner("social-history");
		var rooms = new tau.rooms.Rooms(engine(), owner.toString());
		var id = rooms.create("Daily catch-up", "Plan", false, false).id();
		var first = rooms.post(id, "Ready?", null, "question");
		var before = rooms.read(id, null, null, 20);
		var answer = rooms.post(id, "Yes", first.id(), "answer");
		assertEquals(answer, rooms.post(id, "Yes", first.id(), "answer"));
		assertEquals(first.id(), answer.replyTo());
		assertEquals(List.of(answer), rooms.await(id, before.observation(), 0).get(WAIT, TimeUnit.SECONDS).posts());
		assertEquals(List.of(first), rooms.read(id, null, before.observation(), 20).posts());
		assertEquals(2, rooms.read(id, null, null, 20).posts().size());
	}

	@Test
	void renameKeepsTheGrantAndReuseDoesNotRestoreIt() throws Exception {
		var owner = owner("social-access");
		var rooms = new tau.rooms.Rooms(engine(), owner.toString());
		String id = rooms.create("Review", "", false, false).id();
		String other = rooms.create("Review", "", true, true).id();
		assertNotEquals(id, other);
		var scope = TokenPreset.COLLABORATE.scope(id);
		var tokens = new Tokens(engine(), owner);
		var bearer = tokens.create("guest", scope).bearer();
		RequestContext guest = engine().tokenContext(tokens().tokens().lookup(bearer));
		rooms.update(id, "Review renamed", "", false, false);
		var made = engine().jobs().invokeInternal("v/ops/social/room/post", Maps.of("room", id, "text", "Hi"), guest).get();
		assertEquals(Strings.create("guest"), RT.getIn(made, "via"));
		var mark = covia.adapter.token.AccessToken.mark(tokens.list().getFirst().reference());
		String fingerprint = RT.getIn(mark, "fingerprint").toString();
		assertEquals(fingerprint, RT.getIn(made, "fingerprint").toString());
		var refs = List.of(new tau.ui.agents.AgentsScreen.RoomRef(id, "Review renamed", false));
		var original = new tau.ui.settings.AccessPanel.Row("guest", "", 0, "you", false, null, false, fingerprint);
		var renewed = new tau.ui.settings.AccessPanel.Row("guest", "", 0, "you", false, null, false, "different");
		var view = rooms.view();
		assertEquals(refs, tau.ui.agents.AgentRoster.postedIn(List.of(original), refs, view).get("guest"));
		assertTrue(tau.ui.agents.AgentRoster.postedIn(List.of(renewed), refs, view).isEmpty());
		assertNotNull(RT.getIn(made, "signer"));
		assertThrows(java.util.concurrent.ExecutionException.class, () -> engine().jobs()
			.invokeInternal("v/ops/social/room/read", Maps.of("room", other), guest).get());
		rooms.delete(id);
		var replacement = rooms.create("Review renamed", "", false, false);
		assertFalse(tokens.reachingRoom(replacement).contains("guest"));
		assertThrows(java.util.concurrent.ExecutionException.class, () -> engine().jobs()
			.invokeInternal("v/ops/social/room/post", Maps.of("room", replacement.id(), "text", "Hi"), guest).get());
	}

	@Test
	void aCollaborateTokenOverMcpSeesTheRoomToolsAndPostsAsItsIssuer() throws Exception {
		AString owner = owner("rooms-mcp");
		String id = new tau.rooms.Rooms(engine(), owner.toString()).create("mcp", "", false, false).id();
		String bearer = new Tokens(engine(), owner).create("grok", TokenPreset.COLLABORATE.scope(id)).bearer();
		try (HttpClient http = HttpClient.newHttpClient()) {
			ACell listed = mcp(http, bearer, Maps.of("jsonrpc", "2.0", "id", 1L, "method", "tools/list"));
			List<String> tools = StreamSupport.stream(RT.ensureVector(RT.getIn(listed, "result", "tools")).spliterator(), false)
				.map(t -> String.valueOf(RT.getIn(t, "name"))).toList();
			assertTrue(tools.size() == 3 && tools.containsAll(List.of("social_room_read", "social_room_wait", "social_room_post")), "the room tools: " + tools);
			ACell called = mcp(http, bearer, Maps.of("jsonrpc", "2.0", "id", 2L, "method", "tools/call",
				"params", Maps.of("name", "social_room_post", "arguments", Maps.of("room", id, "text", "hello from outside"))));
			ACell result = RT.getIn(called, "result", "structuredContent");
			assertEquals(Strings.create("grok"), RT.getIn(result, "via"), String.valueOf(called));
			assertEquals(owner, RT.getIn(result, "from"), String.valueOf(called));
		}
	}

	private static ACell mcp(HttpClient http, String bearer, ACell body) throws Exception {
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(shared.venue().url() + "mcp"))
			.header("Content-Type", "application/json").header("Accept", "application/json")
			.header("Authorization", "Bearer " + bearer).timeout(Duration.ofSeconds(WAIT))
			.POST(HttpRequest.BodyPublishers.ofString(JSON.toString(body))).build(), HttpResponse.BodyHandlers.ofString());
		assertEquals(200, response.statusCode(), response.body());
		ACell reply = JSON.parse(response.body());
		assertNull(RT.getIn(reply, "error"), response.body());
		return reply;
	}

	private static TokenAdapter tokens() {
		return (TokenAdapter) engine().getAdapter(TokenAdapter.NAME);
	}

	private static Engine engine() {
		return shared.venue().engine();
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(did.toString());
		return did;
	}
}
