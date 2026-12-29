package tau;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.auth.ucan.Capability;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.token.TokenAdapter;
import covia.exception.AuthException;
import covia.exception.InvalidInputException;
import covia.exception.NotFoundException;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/** Collaboration rooms: rights, public rooms, moderation, paged reads, waiting and telling the owner. */
class RoomsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final long WAIT = 20;

	@Test
	void aPlainReadGivesTheLatestPostsAndPagingAndPruningKeepNumbers() throws Exception {
		RequestContext me = RequestContext.of(owner("rooms-paging"));
		run("create", Maps.of("room", "paging"), me);
		for (int i = 0; i < 15; i++) post(me, "paging", "post " + i);

		ACell latest = run("read", Maps.of("room", "paging"), me);
		assertEquals(List.of(5L, 6L, 7L, 8L, 9L, 10L, 11L, 12L, 13L, 14L), numbers(latest), "the latest ten");
		assertEquals(0L, longAt(latest, "first"));
		assertEquals(15L, longAt(latest, "end"));
		assertEquals(List.of(0L, 1L, 2L), numbers(run("read", Maps.of("room", "paging", "start", 0L, "limit", 3L), me)));

		assertEquals(5L, longAt(run("prune", Maps.of("room", "paging", "before", 5L), me), "pruned"));
		ACell pruned = run("read", Maps.of("room", "paging", "start", 0L, "limit", 3L), me);
		assertEquals(List.of(5L, 6L, 7L), numbers(pruned), "pruned posts are skipped and the rest keep their numbers");
		assertEquals(5L, longAt(pruned, "first"));
		assertEquals(15L, longAt(post(me, "paging", "after the prune"), "n"));
	}

	@Test
	void postingIsAsTheCallerAndEachRightIsItsOwn() throws Exception {
		AString owner = owner("rooms-rights");
		RequestContext me = RequestContext.of(owner);
		run("create", Maps.of("room", "rights"), me);
		AMap<AString, ACell> mine = post(me, "rights", "the owner's own post");
		assertEquals(owner, mine.get(Strings.create("from")));
		assertNull(mine.get(Strings.create("via")));
		assertNull(mine.get(Strings.create("fingerprint")));

		RequestContext reader = token(owner, "reader", new Tokens.Scope(Vectors.of(Strings.create("v/ops/room/read")),
			Vectors.of(Capability.create(Strings.create("x/room/rights"), Capability.CRUD_READ))));
		assertEquals(1, posts(run("read", Maps.of("room", "rights"), reader)).count(), "reading takes crud/read");
		assertRefused(AuthException.class, () -> post(reader, "rights", "reading is not posting"));

		RequestContext collaborator = token(owner, "grok", TokenPreset.COLLABORATE.scope("rights"));
		AMap<AString, ACell> theirs = post(collaborator, "rights", "a post through a token, claiming {from: someone}");
		assertEquals(owner, theirs.get(Strings.create("from")), "a token's post is its issuer's");
		assertEquals(Strings.create("grok"), theirs.get(Strings.create("via")), "and names the token it came through");
		assertRefused(AuthException.class, () -> run("create", Maps.of("room", "grok-made"), collaborator));
		ACell mark = theirs.get(Strings.create("fingerprint"));
		assertNotNull(mark);
		new Tokens(engine(), owner).revoke("grok");
		RequestContext replacement = token(owner, "grok", TokenPreset.COLLABORATE.scope("rights"));
		assertNotEquals(mark, post(replacement, "rights", "new key holder").get(Strings.create("fingerprint")));
		assertEquals(mark, RT.getIn(posts(run("read", Maps.of("room", "rights"), me)), 1, "fingerprint"));

		RequestContext blind = token(owner, "blind", TokenPreset.READ_ONLY.scope("Tau"));
		assertRefused(AuthException.class, () -> run("read", Maps.of("room", "rights"), blind));
	}

	@Test
	void aCollaborationStaysInOneRoomEvenWhenAnotherIsPublic() throws Exception {
		AString owner = owner("rooms-isolation");
		RequestContext me = RequestContext.of(owner);
		run("create", Maps.of("room", "design"), me);
		run("create", Maps.of("room", "design-extra", "public", Vectors.of("read", "post")), me);
		run("create", Maps.of("room", "design-private"), me);
		RequestContext client = token(owner, "client", TokenPreset.COLLABORATE.scope("design"));
		post(client, "design", "first");
		assertEquals(List.of(0L), numbers(run("read", Maps.of("room", "design"), client)));
		assertFalse(engine().authorityCovers(client, Strings.create("w/file"), Capability.CRUD_READ));
		for (String other : List.of("design-extra", "design-private")) {
			assertRefused(AuthException.class, () -> run("read", Maps.of("room", other), client));
			assertRefused(AuthException.class, () -> run("wait", Maps.of("room", other, "timeout", 0L), client));
			assertRefused(AuthException.class, () -> post(client, other, "out of scope"));
		}
	}

	/** The tokens a room's details name are those the room itself lets in, another user's public room included. */
	@Test
	void theTokensListedForARoomAreThoseItLetsIn() throws Exception {
		AString owner = owner("rooms-listed"), other = owner("rooms-listed-other");
		for (AString of : List.of(owner, other)) {
			String at = of.equals(owner) ? "listed-mine" : "listed-theirs";
			run("create", Maps.of("room", at), RequestContext.of(of));
			run("create", Maps.of("room", at + "-read", "public", Vectors.of("read")), RequestContext.of(of));
			run("create", Maps.of("room", at + "-open", "public", Vectors.of("read", "post")), RequestContext.of(of));
		}
		java.util.Map<String, RequestContext> holders = new java.util.TreeMap<>();
		holders.put("full", token(owner, "full", TokenPreset.UNRESTRICTED.scope("Tau")));
		holders.put("one", token(owner, "one", TokenPreset.COLLABORATE.scope("listed-mine")));
		holders.put("workspace", token(owner, "workspace", TokenPreset.READ_ONLY.scope("Tau")));
		holders.put("theirs", token(owner, "theirs", new Tokens.Scope(Vectors.of(Strings.create("v/ops/room/read")),
			Vectors.of(Capability.create(Strings.create(other + "/x/room/listed-theirs-open"), Capability.CRUD_READ)))));
		Tokens tokens = new Tokens(engine(), owner);
		for (AString of : List.of(owner, other)) {
			for (var room : tau.rooms.Rooms.rooms(new tau.rooms.Rooms(engine(), of.toString()).view())) {
				if (!room.ownedBy(of.toString())) continue;
				List<String> let = new java.util.ArrayList<>();
				for (var holder : holders.entrySet()) {
					boolean in = true;
					try {
						run("read", Maps.of("room", room.name()), holder.getValue());
					} catch (Exception refused) {
						assertEquals(AuthException.class, rootOf(refused).getClass());
						in = false;
					}
					if (in) let.add(holder.getKey());
				}
				assertEquals(let, tokens.reachingRoom(room).stream().sorted().toList(), room.name());
			}
		}
		assertEquals(List.of("full", "theirs"), tokens.reachingRoom(new tau.rooms.Rooms.Room("listed-theirs-open",
			other.toString(), null, true, true, null, null, 0, 0, 0)).stream().sorted().toList());
	}

	@Test
	void aPendingWaitChecksTheTokenAgainBeforeReturningAPost() throws Exception {
		AString owner = owner("rooms-revoke");
		RequestContext me = RequestContext.of(owner);
		run("create", Maps.of("room", "revocable", "public", Vectors.of("read")), me);
		RequestContext client = token(owner, "reader", TokenPreset.COLLABORATE.scope("revocable"));
		CompletableFuture<ACell> waiting = start("wait", Maps.of("room", "revocable", "after", -1L, "timeout", 60_000L), client);
		assertFalse(waiting.isDone());
		new Tokens(engine(), owner).revoke("reader");
		post(me, "revocable", "after revocation");
		ExecutionFailure.assertCause(AuthException.class, waiting);
	}

	@Test
	void aRoomsPublicRightsLetAnyoneReadOrPost() throws Exception {
		AString owner = owner("rooms-public");
		RequestContext me = RequestContext.of(owner);
		RequestContext stranger = RequestContext.of(owner("rooms-public-visitor"));
		run("create", Maps.of("room", "open", "public", Vectors.of("read")), me);
		post(me, "open", "for everyone to read");
		assertEquals(1, posts(run("read", Maps.of("room", "open"), stranger)).count());
		assertRefused(AuthException.class, () -> post(stranger, "open", "read is not post"));

		run("update", Maps.of("room", "open", "public", Vectors.of("read", "post")), me);
		post(stranger, "open", "now anyone may post");
		run("update", Maps.of("room", "open", "public", Vectors.empty()), me);
		assertRefused(AuthException.class, () -> run("read", Maps.of("room", "open"), stranger));
	}

	@Test
	void onlyTheOwnerModeratesAndATokenOfTheirsNeedsAdminRoom() throws Exception {
		AString owner = owner("rooms-mod");
		RequestContext me = RequestContext.of(owner);
		run("create", Maps.of("room", "mod", "public", Vectors.of(Strings.create(RoomAdapter.PUBLIC_POST))), me);
		RequestContext other = RequestContext.of(owner("rooms-mod-other"));
		post(other, "mod", "anyone may post in a room its owner opened to posts");
		assertRefused(AuthException.class, () -> run("prune", Maps.of("room", "mod", "before", 1L), other));
		RequestContext collaborator = token(owner, "helper", TokenPreset.COLLABORATE.scope("mod"));
		assertRefused(AuthException.class, () -> run("delete", Maps.of("room", "mod"), collaborator));
		RequestContext moderator = token(owner, "mod", new Tokens.Scope(Vectors.of(Strings.create("v/ops/room/delete")),
			Vectors.of(Capability.create(Strings.create("x/room"), RoomAdapter.ADMIN_ROOM))));
		run("delete", Maps.of("room", "mod"), moderator);
		assertRefused(NotFoundException.class, () -> run("read", Maps.of("room", "mod"), me));
	}

	@Test
	void waitingAnswersWhenAPostArrivesAndWhenTheRoomGoes() throws Exception {
		RequestContext me = RequestContext.of(owner("rooms-wait"));
		run("create", Maps.of("room", "wait"), me);
		long first = longAt(post(me, "wait", "first"), "n");
		CompletableFuture<ACell> waiting = start("wait", Maps.of("room", "wait", "after", first, "timeout", 60_000L), me);
		assertFalse(waiting.isDone(), "nothing after the first post yet");
		post(me, "wait", "second");
		assertEquals(List.of(first + 1), numbers(waiting.get(WAIT, TimeUnit.SECONDS)));
		assertEquals(List.of(), numbers(run("wait", Maps.of("room", "wait", "after", first + 1, "timeout", 0L), me)),
			"a zero timeout answers at once");

		// A reader that read a room empty waits from -1: a post made since its read is given at once.
		run("create", Maps.of("room", "fresh"), me);
		long zero = longAt(post(me, "fresh", "made after the read"), "n");
		assertEquals(List.of(zero), numbers(run("wait", Maps.of("room", "fresh", "after", -1L, "timeout", 0L), me)));
		assertRefused(InvalidInputException.class, () -> run("wait", Maps.of("room", "fresh", "after", -2L), me));

		CompletableFuture<ACell> orphaned = start("wait", Maps.of("room", "wait", "after", first + 1), me);
		run("delete", Maps.of("room", "wait"), me);
		ExecutionFailure.assertCause(NotFoundException.class, orphaned);
	}

	@Test
	void postsTheAgentDidNotMakeAreToldToItsChosenSession() throws Exception {
		AString owner = owner("rooms-notify");
		RequestContext me = RequestContext.of(owner);
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat("watcher", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), "watcher").ensureAgent();
		// Open to posts, so a user who is not the owner may post without a grant of the owner's.
		ACell made = run("create", Maps.of("room", "told", "notify", Maps.of("agentId", "watcher"),
			"public", Vectors.of(Strings.create(RoomAdapter.PUBLIC_POST))), me);
		assertNotNull(RT.getIn(made, "notify", "sessionId"), "the subscriber's notice starts the session posts go to");
		post(me, "told", "the owner's own post");
		RequestContext watcher = engine().context(owner, Principals.agentDID(owner, Strings.create("watcher")));
		post(watcher, "told", "the told agent's own answer, so it never wakes itself");
		AString stranger = owner("rooms-notify-other");
		post(RequestContext.of(stranger), "told", "someone else's post");
		post(token(owner, "grok", TokenPreset.COLLABORATE.scope("told")), "told", "a post through the owner's token");

		// An unforced trigger can join a run already past its last cycle and
		// return while the next run is still taking the last post. Covia follows
		// a forced trigger's wake to the run that takes it (covia f3ef3242), so
		// it returns only after a cycle that began after every post was told.
		// It waits for that run without a deadline of its own, which would end
		// the wait with the run still going; the test's own bound is the clock.
		engine().jobs().invokeInternal("v/ops/agent/trigger", Maps.of("agentId", "watcher", "force", true, "wait", true),
			me).get(WAIT, TimeUnit.SECONDS);
		ACell history = engine().jobs().invokeInternal("v/ops/agent/history", Maps.of("agentId", "watcher",
			"sessionId", RT.getIn(made, "notify", "sessionId")), me).get(WAIT, TimeUnit.SECONDS);
		List<ACell> told = StreamSupport.stream(RT.ensureVector(RT.getIn(history, "entries")).spliterator(), false)
			.filter(e -> "user".equals(String.valueOf(RT.getIn(e, "role")))).toList();
		List<String> texts = told.stream().map(e -> String.valueOf(RT.getIn(e, "content"))).toList();
		assertEquals(List.of("the owner's own post", "someone else's post", "a post through the owner's token"),
			texts.subList(1, texts.size()), "after the notice, every post but the agent's own, each as its text alone");
		AString venue = engine().getDIDString();
		assertEquals(venue, RT.getIn(told.get(1), "caller"), "the venue tells the subscriber, not the poster");
		assertEquals(venue, RT.getIn(told.get(3), "caller"), "even of a post through the owner's own token");
		// History leaves the route out, so it is read from the turn as the venue keeps it.
		convex.core.data.AMap<?, ?> sessions = (convex.core.data.AMap<?, ?>) RT.getIn(
			shared.venue().agentRecord(owner.toString(), "watcher"), "sessions");
		assertEquals(1, sessions.count(), "the one session the room tells");
		convex.core.data.AVector<ACell> frames = RT.ensureVector(RT.getIn((ACell) sessions.entryAt(0).getValue(), "frames"));
		ACell turn = StreamSupport.stream(covia.adapter.agent.GoalTreeContext.archivedConversation(
				RT.ensureMap(frames.get(0))).spliterator(), false)
			.filter(t -> "a post through the owner's token".equals(String.valueOf(RT.getIn(t, "content")))
				&& "user".equals(String.valueOf(RT.getIn(t, "role")))).findFirst().orElseThrow();
		String route = String.valueOf(RT.getIn(turn, "route"));
		assertTrue(route.contains(String.valueOf(Maps.of("name", "grok"))), "the route names the token: " + route);
		assertFalse(route.contains("posted by"), "and never says the owner posted it: " + route);
		assertEquals(List.of("room told"), SessionHistory.snapshotOf(shared.venue().agentRecord(owner.toString(), "watcher"), null)
			.items().stream().filter(i -> i instanceof SessionHistory.Message m && "user".equals(m.role()))
			.map(i -> ((SessionHistory.Message) i).origin()).skip(1).distinct().toList(), "and the chat says each came from the room");

		RequestContext creator = token(owner, "creator", new Tokens.Scope(Vectors.of(Strings.create("v/ops/room/create")),
			Vectors.of(Capability.create(Strings.create("x/room"), RoomAdapter.ROOM_CREATE))));
		run("create", Maps.of("room", "made-by-token"), creator);
		assertRefused(AuthException.class, () -> run("create", Maps.of("room", "told-by-token",
			"notify", Maps.of("agentId", "watcher")), creator));
	}

	@Test
	void aCollaborateTokenOverMcpSeesTheRoomToolsAndPostsAsItsIssuer() throws Exception {
		AString owner = owner("rooms-mcp");
		run("create", Maps.of("room", "mcp"), RequestContext.of(owner));
		String bearer = new Tokens(engine(), owner).create("grok", TokenPreset.COLLABORATE.scope("mcp")).bearer();
		try (HttpClient http = HttpClient.newHttpClient()) {
			ACell listed = mcp(http, bearer, Maps.of("jsonrpc", "2.0", "id", 1L, "method", "tools/list"));
			List<String> tools = StreamSupport.stream(RT.ensureVector(RT.getIn(listed, "result", "tools")).spliterator(), false)
				.map(t -> String.valueOf(RT.getIn(t, "name"))).toList();
			assertTrue(tools.size() == 3 && tools.containsAll(List.of("room_read", "room_wait", "room_post")), "the room tools: " + tools);
			ACell called = mcp(http, bearer, Maps.of("jsonrpc", "2.0", "id", 2L, "method", "tools/call",
				"params", Maps.of("name", "room_post", "arguments", Maps.of("room", "mcp", "text", "hello from outside"))));
			ACell result = RT.getIn(called, "result", "structuredContent");
			assertEquals(Strings.create("grok"), RT.getIn(result, "via"), String.valueOf(called));
			assertEquals(owner, RT.getIn(result, "from"), String.valueOf(called));
		}
	}

	@Test
	void aNameIsTakenOnceAndAnOwnersGoingSettlesTheirRooms() throws Exception {
		AString owner = owner("rooms-going");
		RequestContext me = RequestContext.of(owner);
		run("create", Maps.of("room", "taken"), me);
		RequestContext other = RequestContext.of(owner("rooms-going-other"));
		assertRefused(covia.exception.InvalidInputException.class, () -> run("create", Maps.of("room", "taken"), other));

		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat("leaver", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), "leaver").ensureAgent();
		RequestContext leaver = engine().context(owner, Principals.agentDID(owner, Strings.create("leaver")));
		run("create", Maps.of("room", "left-behind"), leaver);
		engine().jobs().invokeInternal("v/ops/agent/delete", Maps.of("agentId", "leaver", "remove", true), me)
			.get(WAIT, TimeUnit.SECONDS);
		assertEquals(owner, view(me, "left-behind/owner"), "an agent's rooms pass to its user");

		engine().deleteUser(RequestContext.of(Strings.create(engine().getDIDString())), owner);
		assertRefused(NotFoundException.class, () -> run("read", Maps.of("room", "taken"), other));
		assertRefused(NotFoundException.class, () -> run("read", Maps.of("room", "left-behind"), other));
	}

	@Test
	void anAgentPostsAsItselfAndOwnsWhatItCreates() throws Exception {
		AString owner = owner("rooms-agent");
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat("maker", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), "maker").ensureAgent();
		AString agentDID = Principals.agentDID(owner, Strings.create("maker"));
		RequestContext agent = engine().context(owner, agentDID);
		assertEquals(agentDID, RT.getIn(run("create", Maps.of("room", "agents"), agent), "owner"));
		assertEquals(agentDID, post(agent, "agents", "an agent's post").get(Strings.create("from")));
		assertEquals(List.of("rooms-agent owner"), asked(post(agent, "agents", "@rooms-agent, approve?")),
			"a room an agent made resolves names against its user's account");
		assertRefused(AuthException.class, () -> run("prune", Maps.of("room", "agents", "before", 1L), RequestContext.of(owner)));
	}

	@Test
	void theRoomsOwnAccountIsToldWhoWasAskedByNameAndNoOneElseIs() throws Exception {
		AString owner = owner("rooms-asked");
		RequestContext me = RequestContext.of(owner);
		run("create", Maps.of("room", "asked", "public", Vectors.of("read", "post")), me);
		RequestContext helper = token(owner, "helper", TokenPreset.COLLABORATE.scope("asked"));

		AMap<AString, ACell> mine = post(me, "asked", "@Helper can you look? @nobody too");
		assertEquals(List.of("helper outside", "nobody unknown"), asked(mine), "a post resolves its own names at once");
		assertEquals(List.of("helper outside"), asked(run("read", Maps.of("room", "asked"), me)),
			"a name that is no one is told to its writer, and not to every reader after");
		assertEquals(List.of("helper outside"), asked(run("read", Maps.of("room", "asked"), helper)),
			"a token of the owner's is told too");

		post(helper, "asked", "looking");
		assertEquals(List.of(), asked(run("read", Maps.of("room", "asked"), helper)), "the token has posted since");
		assertEquals(List.of(), asked(run("wait", Maps.of("room", "asked", "after", 0L), me)));

		RequestContext visitor = RequestContext.of(owner("rooms-asked-visitor"));
		assertNull(RT.getIn(run("read", Maps.of("room", "asked"), visitor), "asked"), "a visitor learns no names");
		assertNull(post(visitor, "asked", "@helper @guess").get(Strings.create("asked")));
	}

	/** A failed future's root cause, checked. */
	private static final class ExecutionFailure {
		static void assertCause(Class<? extends Throwable> expected, CompletableFuture<ACell> f) {
			Exception e = assertThrows(Exception.class, () -> f.get(WAIT, TimeUnit.SECONDS));
			assertInstanceOf(expected, rootOf(e), String.valueOf(e));
		}
	}

	private static void assertRefused(Class<? extends Throwable> expected, org.junit.jupiter.api.function.Executable call) {
		Exception e = assertThrows(Exception.class, call);
		assertInstanceOf(expected, rootOf(e), String.valueOf(e));
	}

	private static ACell view(RequestContext ctx, String path) throws Exception {
		return RT.getIn(engine().jobs().invokeInternal("v/ops/covia/read", Maps.of("path", "x/room/" + path), ctx)
			.get(WAIT, TimeUnit.SECONDS), "value");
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

	private static AMap<AString, ACell> post(RequestContext ctx, String room, String text) throws Exception {
		return RT.ensureMap(run("post", Maps.of("room", room, "text", text), ctx));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return start(op, input, ctx).get(WAIT, TimeUnit.SECONDS);
	}

	private static CompletableFuture<ACell> start(String op, ACell input, RequestContext ctx) {
		return engine().jobs().invokeInternal("v/ops/room/" + op, input, ctx);
	}

	private static AVector<ACell> posts(ACell page) {
		return RT.ensureVector(RT.getIn(page, "posts"));
	}

	/** Each name asked in {@code out}, as "name kind". */
	private static List<String> asked(ACell out) {
		return StreamSupport.stream(RT.ensureVector(RT.getIn(out, "asked")).spliterator(), false)
			.map(a -> RT.getIn(a, "name") + " " + RT.getIn(a, "kind")).toList();
	}

	private static List<Long> numbers(ACell page) {
		return StreamSupport.stream(posts(page).spliterator(), false)
			.map(p -> ((CVMLong) RT.getIn(p, "n")).longValue()).toList();
	}

	private static long longAt(ACell map, String key) {
		return ((CVMLong) RT.getIn(map, key)).longValue();
	}

	private static RequestContext token(AString owner, String name, Tokens.Scope scope) {
		String bearer = new Tokens(engine(), owner).create(name, scope).bearer();
		return engine().tokenContext(tokens().tokens().lookup(bearer));
	}

	private static Throwable rootOf(Throwable t) {
		while (t.getCause() != null && t.getCause() != t) t = t.getCause();
		return t;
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
