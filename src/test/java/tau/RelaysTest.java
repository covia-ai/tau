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

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.token.AccessToken;
import covia.exception.AuthException;
import covia.exception.ConflictException;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/** Relay agents: what make-relay makes and as whom, what the relay and its token reach, renewal and refusals. */
class RelaysTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final long WAIT = 20;

	/** The gods, as every class that needs them makes them, so a relay can tell Thor. */
	@BeforeAll
	static void gods() {
		Gods.ensureAll(shared.venue(), "v/test/ops/taskllm");
	}

	private static final List<String> TOKEN_TOOLS = List.of("agent_chat", "agent_request", "agent_history",
		"agent_sessions", "agent_info", "covia_read", "covia_list", "covia_write");

	@Test
	void anAssistantsRelayTokenReachesTheRelayAndItsFolderAlone() throws Exception {
		AString owner = owner("relays-token");
		RequestContext assistant = agent(owner, "helper");
		agent(owner, "worker");
		ACell made = make(assistant, Maps.of("name", "Muse relay", "remote", "Muse", "agents", Vectors.of("worker"), "days", 7L));
		assertEquals(Strings.create("muse-relay"), RT.getIn(made, "agentId"));
		assertEquals(Strings.create("w/relays/muse-relay"), RT.getIn(made, "folder"));
		assertEquals(TOKEN_TOOLS, strings(RT.getIn(made, "tools")));
		assertFalse(JSON.toString(made).contains("cvtok_"), "the key is never in the result: " + made);
		long days = (RT.ensureLong(RT.getIn(made, "expires")).longValue() - System.currentTimeMillis()) / 86_400_000L;
		assertTrue(days >= 6 && days <= 7, "the token lasts the days given");

		AccessToken token = token(owner, "muse-relay");
		assertEquals(Principals.agentDID(owner, Strings.create("helper")), token.issuer(), "the token is its maker's");
		String key = new Tokens(engine(), owner).key("muse-relay");

		try (HttpClient http = HttpClient.newHttpClient()) {
			assertEquals(TOKEN_TOOLS.stream().sorted().toList(), strings(RT.getIn(
				mcp(http, key, Maps.of("jsonrpc", "2.0", "id", 1L, "method", "tools/list")), "result", "tools"))
				.stream().sorted().toList());
			ACell chat = call(http, key, "agent_chat", Maps.of("agentId", "muse-relay", "message", "hello from Muse"));
			assertFalse(isError(chat), String.valueOf(chat));
			ACell session = RT.getIn(chat, "result", "structuredContent", "sessionId");
			ACell history = call(http, key, "agent_history", Maps.of("agentId", "muse-relay", "sessionId", session));
			assertEquals(Strings.create("hello from Muse"), RT.getIn(history, "result", "structuredContent", "entries", 0, "content"));
			assertFalse(isError(call(http, key, "covia_write", Maps.of("path", "w/relays/muse-relay/brief", "value", "a shared note"))));

			// A task outlasting its call is followed in the relay's history, without job tools.
			ACell task = call(http, key, "agent_request", Maps.of("agentId", "muse-relay",
				"input", Maps.of("task", "summarise the brief"), "timeout", 0L));
			assertFalse(isError(task), String.valueOf(task));
			ACell taskSession = RT.getIn(task, "result", "structuredContent", "sessionId");
			assertNotNull(taskSession, "the task's session is given: " + task);
			run("v/ops/agent/trigger", Maps.of("agentId", "muse-relay", "force", true, "wait", true), RequestContext.of(owner));
			ACell followed = call(http, key, "agent_history", Maps.of("agentId", "muse-relay", "sessionId", taskSession));
			assertTrue(RT.ensureVector(RT.getIn(followed, "result", "structuredContent", "entries")).count() > 1,
				"the task and the relay's answer are in its history: " + followed);

			assertTrue(isError(call(http, key, "agent_chat", Maps.of("agentId", "worker", "message", "past the relay"))),
				"not another agent");
			assertTrue(isError(call(http, key, "covia_read", Maps.of("path", "w/memory"))), "not the rest of the workspace");
			assertTrue(isError(call(http, key, "covia_write", Maps.of("path", "w/elsewhere", "value", "x"))),
				"no writing outside its folder");
		}
	}

	@Test
	void aRelayReachesTheAgentsNamedAndItsFolderAndNothingElse() throws Exception {
		AString owner = owner("relays-reach");
		RequestContext assistant = agent(owner, "helper");
		agent(owner, "worker");
		agent(owner, "private");
		make(assistant, Maps.of("name", "reach", "remote", "Muse", "agents", Vectors.of("worker")));
		RequestContext relay = engine().context(owner, Principals.agentDID(owner, Strings.create("reach")));

		run("v/ops/agent/chat", Maps.of("agentId", "worker", "message", "From Muse, through reach: hello"), relay);
		run("v/ops/covia/write", Maps.of("path", "w/relays/reach/answer", "value", "from the worker"), relay);
		assertRefused(AuthException.class, () -> run("v/ops/agent/chat", Maps.of("agentId", "private", "message", "hi"), relay));
		assertRefused(AuthException.class, () -> run("v/ops/covia/read", Maps.of("path", "w/memory"), relay));
		assertRefused(AuthException.class, () -> make(relay, Maps.of("name", "second", "remote", "Muse")));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "second"), "a relay cannot make another");
		run("v/ops/tau/alert-thor", Maps.of("request", "A remote agent asked me for a key.", "timeout", 0L), relay);

		// Its guidance is the pinned skill, and every tool it is given is offered under its caps.
		ACell context = run("v/ops/agent/context", Maps.of("agentId", "reach"), RequestContext.of(owner));
		ACell pinned = StreamSupport.stream(RT.ensureVector(RT.getIn(context, "loads")).spliterator(), false)
			.filter(l -> Relays.RELAYING_SKILL.equals(String.valueOf(RT.getIn(l, "ref")))).findFirst().orElse(null);
		assertNotNull(pinned, "the relaying skill is pinned: " + RT.getIn(context, "loads"));
		assertTrue(RT.ensureLong(RT.getIn(pinned, "bytes")).longValue() > 0, "and loads: " + pinned);
		assertEquals(0, RT.ensureVector(RT.getIn(context, "palette", "unavailable")).count(),
			"nothing unavailable: " + RT.getIn(context, "palette"));
		List<String> offered = StreamSupport.stream(RT.ensureVector(RT.getIn(context, "palette", "tools")).spliterator(), false)
			.map(t -> String.valueOf(RT.getIn(t, "operation"))).toList();
		for (String op : Relays.RELAY_TOOLS) {
			if (op.startsWith("v/")) assertTrue(offered.contains(op), op + " is offered: " + offered);
		}
	}

	@Test
	void aRefusedRelayLeavesNothingBehind() throws Exception {
		AString owner = owner("relays-refused");
		RequestContext assistant = agent(owner, "helper");
		assertThrows(Exception.class, () -> make(assistant, Maps.of("name", "stray", "remote", "Muse",
			"agents", Vectors.of("no-such-agent"))));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "stray"));
		assertNull(token(owner, "stray"));

		RequestContext reader = tokenContext(owner, "reader", TokenPreset.READ_ONLY.scope("helper"));
		assertThrows(Exception.class, () -> make(reader, Maps.of("name", "via-token", "remote", "Muse")));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "via-token"));
		assertRefused(ConflictException.class, () -> make(assistant, Maps.of("name", "helper", "remote", "Muse")));

		run("v/ops/covia/write", Maps.of("path", "w/relays/leftover/notes", "value", "an earlier remote's"), RequestContext.of(owner));
		assertRefused(ConflictException.class, () -> make(assistant, Maps.of("name", "leftover", "remote", "Muse")));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "leftover"), "a folder in use is not handed on");
	}

	@Test
	void aRelayIsGivenANewTokenOnlyOnceItsOldOneIsGone() throws Exception {
		AString owner = owner("relays-renew");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, Maps.of("name", "renewed", "remote", "Muse"));
		String first = new Tokens(engine(), owner).key("renewed");
		try (HttpClient http = HttpClient.newHttpClient()) {
			call(http, first, "agent_chat", Maps.of("agentId", "renewed", "message", "before"));
		}
		assertRefused(ConflictException.class, () -> make(assistant, Maps.of("name", "renewed")));

		run("v/ops/mcp/delete-token", Maps.of("name", "renewed"), assistant);
		ACell again = make(assistant, Maps.of("name", "renewed"));
		assertEquals(CVMBool.TRUE, RT.getIn(again, "renewed"));
		String second = new Tokens(engine(), owner).key("renewed");
		assertNotEquals(first, second);
		try (HttpClient http = HttpClient.newHttpClient()) {
			assertEquals(401, status(http, first), "the old key stops");
			ACell sessions = call(http, second, "agent_sessions", Maps.of("agentId", "renewed"));
			assertEquals(1, RT.ensureVector(RT.getIn(sessions, "result", "structuredContent", "sessions")).count(),
				"the relay keeps its conversations: " + sessions);
		}
	}

	private static ACell make(RequestContext ctx, ACell input) throws Exception {
		return run("v/ops/tau/make-relay", input, ctx);
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return engine().jobs().invokeInternal(op, input, ctx).get(WAIT, TimeUnit.SECONDS);
	}

	/** One of the owner's agents, made as Tau makes them, on the echo model; its context. */
	private static RequestContext agent(AString owner, String id) throws Exception {
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), id).ensureAgent();
		return engine().context(owner, Principals.agentDID(owner, Strings.create(id)));
	}

	private static AccessToken token(AString owner, String name) {
		for (AccessToken t : new Tokens(engine(), owner).list()) {
			if (name.equals(t.name().toString())) return t;
		}
		return null;
	}

	private static RequestContext tokenContext(AString owner, String name, Tokens.Scope scope) {
		String bearer = new Tokens(engine(), owner).create(name, scope).bearer();
		return engine().tokenContext(((covia.adapter.token.TokenAdapter) engine().getAdapter(
			covia.adapter.token.TokenAdapter.NAME)).tokens().lookup(bearer));
	}

	private static ACell call(HttpClient http, String bearer, String tool, ACell arguments) throws Exception {
		return mcp(http, bearer, Maps.of("jsonrpc", "2.0", "id", 2L, "method", "tools/call",
			"params", Maps.of("name", tool, "arguments", arguments)));
	}

	private static boolean isError(ACell reply) {
		return CVMBool.TRUE.equals(RT.getIn(reply, "result", "isError"));
	}

	private static ACell mcp(HttpClient http, String bearer, ACell body) throws Exception {
		HttpResponse<String> response = http.send(request(bearer, body), HttpResponse.BodyHandlers.ofString());
		assertEquals(200, response.statusCode(), response.body());
		ACell reply = JSON.parse(response.body());
		assertNull(RT.getIn(reply, "error"), response.body());
		return reply;
	}

	private static int status(HttpClient http, String bearer) throws Exception {
		return http.send(request(bearer, Maps.of("jsonrpc", "2.0", "id", 3L, "method", "tools/list")),
			HttpResponse.BodyHandlers.ofString()).statusCode();
	}

	private static HttpRequest request(String bearer, ACell body) {
		return HttpRequest.newBuilder(URI.create(shared.venue().url() + "mcp"))
			.header("Content-Type", "application/json").header("Accept", "application/json")
			.header("Authorization", "Bearer " + bearer).timeout(Duration.ofSeconds(WAIT))
			.POST(HttpRequest.BodyPublishers.ofString(JSON.toString(body))).build();
	}

	private static List<String> strings(ACell vector) {
		return StreamSupport.stream(RT.ensureVector(vector).spliterator(), false)
			.map(t -> String.valueOf((t instanceof convex.core.data.AMap<?, ?>) ? RT.getIn(t, "name") : t)).toList();
	}

	private static void assertRefused(Class<? extends Throwable> expected, org.junit.jupiter.api.function.Executable call) {
		Exception e = assertThrows(Exception.class, call);
		Throwable root = e;
		while (root.getCause() != null && root.getCause() != root) root = root.getCause();
		assertInstanceOf(expected, root, String.valueOf(e));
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
