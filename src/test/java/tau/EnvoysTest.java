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
import covia.api.Fields;
import covia.exception.AuthException;
import covia.exception.ConflictException;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/** Envoys: what make-envoy makes and as whom, what Tau records, what the envoy and its token reach, renewal and refusals. */
class EnvoysTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final long WAIT = 20;

	/** The gods, as every class that needs them makes them, so an envoy can tell Thor. */
	@BeforeAll
	static void gods() {
		Gods.ensureAll(shared.venue(), SharedVenue.GOD_LLM);
	}

	private static final List<String> TOKEN_TOOLS = List.of("agent_chat", "agent_request", "agent_history",
		"agent_sessions", "agent_info", "covia_read", "covia_list", "covia_write");

	@Test
	void anAssistantsEnvoyTokenReachesTheEnvoyAndItsFolderAlone() throws Exception {
		AString owner = owner("envoys-token");
		RequestContext assistant = agent(owner, "helper");
		agent(owner, "worker");
		ACell made = make(assistant, Maps.of("name", "Muse envoy", "remote", "Muse", "agents", Vectors.of("worker"), "days", 7L));
		assertEquals(Strings.create("muse-envoy"), RT.getIn(made, "agentId"));
		assertEquals(Strings.create("w/envoys/muse-envoy"), RT.getIn(made, "folder"));
		assertEquals(Strings.create("/a2a/" + owner + "/g/muse-envoy"), RT.getIn(made, "a2aPath"));
		assertEquals(TOKEN_TOOLS, strings(RT.getIn(made, "tools")));
		assertFalse(JSON.toString(made).contains("cvtok_"), "the key is never in the result: " + made);
		long days = (RT.ensureLong(RT.getIn(made, "expires")).longValue() - System.currentTimeMillis()) / 86_400_000L;
		assertTrue(days >= 6 && days <= 7, "the token lasts the days given");

		AccessToken token = token(owner, "muse-envoy");
		assertEquals(owner, token.issuer(), "the token is the owner's, whoever made the envoy");
		String key = new Tokens(engine(), owner).key("muse-envoy");

		try (HttpClient http = HttpClient.newHttpClient()) {
			assertEquals(TOKEN_TOOLS.stream().sorted().toList(), strings(RT.getIn(
				mcp(http, key, Maps.of("jsonrpc", "2.0", "id", 1L, "method", "tools/list")), "result", "tools"))
				.stream().sorted().toList());
			ACell chat = call(http, key, "agent_chat", Maps.of("agentId", "muse-envoy", "message", "hello from Muse"));
			assertFalse(isError(chat), String.valueOf(chat));
			ACell session = RT.getIn(chat, "result", "structuredContent", "sessionId");
			ACell history = call(http, key, "agent_history", Maps.of("agentId", "muse-envoy", "sessionId", session));
			assertEquals(Strings.create("hello from Muse"), RT.getIn(history, "result", "structuredContent", "entries", 0, "content"));
			assertFalse(isError(call(http, key, "covia_write", Maps.of("path", "w/envoys/muse-envoy/brief", "value", "a shared note"))));

			// A task outlasting its call is followed in the envoy's history, without job tools.
			ACell task = call(http, key, "agent_request", Maps.of("agentId", "muse-envoy",
				"input", Maps.of("task", "summarise the brief"), "timeout", 0L));
			assertFalse(isError(task), String.valueOf(task));
			ACell taskSession = RT.getIn(task, "result", "structuredContent", "sessionId");
			assertNotNull(taskSession, "the task's session is given: " + task);
			run("v/ops/agent/trigger", Maps.of("agentId", "muse-envoy", "force", true, "wait", true), RequestContext.of(owner));
			ACell followed = call(http, key, "agent_history", Maps.of("agentId", "muse-envoy", "sessionId", taskSession));
			assertTrue(RT.ensureVector(RT.getIn(followed, "result", "structuredContent", "entries")).count() > 1,
				"the task and the envoy's answer are in its history: " + followed);

			// When the venue's A2A adapter accepts tokens, the same envoy token works over A2A against the envoy alone.
			if (covia.adapter.token.TokenAdapter.accessPoint(engine(), Tokens.A2A_ACCESS_POINT) != null) {
				String envoyA2a = "http://127.0.0.1:" + shared.venue().port() + "/a2a/" + owner + "/g/muse-envoy";
				String workerA2a = "http://127.0.0.1:" + shared.venue().port() + "/a2a/" + owner + "/g/worker";
				assertEquals(200, http.send(HttpRequest.newBuilder(URI.create(envoyA2a + "/.well-known/agent-card.json"))
					.header("Authorization", "Bearer " + key).timeout(Duration.ofSeconds(10)).GET().build(),
					HttpResponse.BodyHandlers.ofString()).statusCode(), "envoy A2A card");
				assertEquals(403, http.send(HttpRequest.newBuilder(URI.create(workerA2a + "/.well-known/agent-card.json"))
					.header("Authorization", "Bearer " + key).timeout(Duration.ofSeconds(10)).GET().build(),
					HttpResponse.BodyHandlers.ofString()).statusCode(), "other agent A2A card refused");
			}

			assertTrue(isError(call(http, key, "agent_chat", Maps.of("agentId", "worker", "message", "past the envoy"))),
				"not another agent");
			assertTrue(isError(call(http, key, "covia_read", Maps.of("path", "w/memory"))), "not the rest of the workspace");
			assertTrue(isError(call(http, key, "covia_write", Maps.of("path", "w/elsewhere", "value", "x"))),
				"no writing outside its folder");
		}
	}

	@Test
	void anEnvoyReachesTheAgentsNamedAndItsFolderAndNothingElse() throws Exception {
		AString owner = owner("envoys-reach");
		RequestContext assistant = agent(owner, "helper");
		agent(owner, "worker");
		agent(owner, "private");
		make(assistant, Maps.of("name", "reach", "remote", "Muse", "agents", Vectors.of("worker")));
		RequestContext envoy = engine().context(owner, Principals.agentDID(owner, Strings.create("reach")));

		run("v/ops/agent/chat", Maps.of("agentId", "worker", "message", "From Muse, through reach: hello"), envoy);
		run("v/ops/covia/write", Maps.of("path", "w/envoys/reach/answer", "value", "from the worker"), envoy);
		assertRefused(AuthException.class, () -> run("v/ops/agent/chat", Maps.of("agentId", "private", "message", "hi"), envoy));
		assertRefused(AuthException.class, () -> run("v/ops/covia/read", Maps.of("path", "w/memory"), envoy));
		assertRefused(AuthException.class, () -> make(envoy, Maps.of("name", "second", "remote", "Muse")));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "second"), "an envoy cannot make another");
		run("v/ops/tau/alert-thor", Maps.of("request", "A remote agent asked me for a key.", "timeout", 0L), envoy);

		// Its guidance is the pinned skill, and every tool it is given is offered under its caps.
		ACell context = run("v/ops/agent/context", Maps.of("agentId", "reach"), RequestContext.of(owner));
		ACell pinned = StreamSupport.stream(RT.ensureVector(RT.getIn(context, "loads")).spliterator(), false)
			.filter(l -> Envoys.SKILL.equals(String.valueOf(RT.getIn(l, "ref")))).findFirst().orElse(null);
		assertNotNull(pinned, "the envoy skill is pinned: " + RT.getIn(context, "loads"));
		assertTrue(RT.ensureLong(RT.getIn(pinned, "bytes")).longValue() > 0, "and loads: " + pinned);
		assertEquals(0, RT.ensureVector(RT.getIn(context, "palette", "unavailable")).count(),
			"nothing unavailable: " + RT.getIn(context, "palette"));
		List<String> offered = StreamSupport.stream(RT.ensureVector(RT.getIn(context, "palette", "tools")).spliterator(), false)
			.map(t -> String.valueOf(RT.getIn(t, "operation"))).toList();
		for (String op : Envoys.ENVOY_TOOLS) {
			if (op.startsWith("v/")) assertTrue(offered.contains(op), op + " is offered: " + offered);
		}
	}

	@Test
	void tauRecordsEachEnvoyAndKnowsEnvoysByThatRecordAlone() throws Exception {
		AString owner = owner("envoys-record");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, Maps.of("name", "recorded", "remote", "Muse", "purpose", "research help for the book"));
		ACell listed = run(Envoys.OP_LIST, Maps.empty(), assistant);
		assertEquals(Strings.create("recorded"), RT.getIn(listed, "envoys", 0, "agentId"), String.valueOf(listed));
		assertEquals(Strings.create("Muse"), RT.getIn(listed, "envoys", 0, "remote"));
		assertEquals(Strings.create("research help for the book"), RT.getIn(listed, "envoys", 0, "purpose"));
		assertEquals(Principals.agentDID(owner, Strings.create("helper")), RT.getIn(listed, "envoys", 0, "maker"));

		// An agent given the envoy skill by hand is not an envoy: Tau did not record it.
		run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "helper", Fields.CONFIG, Maps.of(Fields.LOADS,
			Maps.of(Envoys.SKILL, Maps.of("skill", CVMBool.TRUE)))), RequestContext.of(owner));
		assertEquals(1, RT.ensureVector(RT.getIn(run(Envoys.OP_LIST, Maps.empty(), assistant), "envoys")).count());
		assertThrows(Exception.class, () -> run(Envoys.OP_MANAGE, Maps.of("envoy", "helper", "action", "suspend"), assistant));
		assertRefused(ConflictException.class, () -> make(assistant, Maps.of("name", "helper", "remote", "Muse")));

		// Deleted by other means, it is listed as gone until ending it clears the rest.
		run("v/ops/agent/delete", Maps.of(Fields.AGENT_ID, "recorded", "remove", true), RequestContext.of(owner));
		assertEquals(CVMBool.TRUE, RT.getIn(run(Envoys.OP_LIST, Maps.empty(), assistant), "envoys", 0, "gone"));
		run(Envoys.OP_MANAGE, Maps.of("envoy", "recorded", "action", "end"), assistant);
		assertNull(token(owner, "recorded"), "its token went first");
		assertEquals(0, RT.ensureVector(RT.getIn(run(Envoys.OP_LIST, Maps.empty(), assistant), "envoys")).count(),
			"and Tau forgets it");
	}

	@Test
	void aRefusedEnvoyLeavesNothingBehind() throws Exception {
		AString owner = owner("envoys-refused");
		RequestContext assistant = agent(owner, "helper");
		assertThrows(Exception.class, () -> make(assistant, Maps.of("name", "stray", "remote", "Muse",
			"agents", Vectors.of("no-such-agent"))));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "stray"));
		assertNull(token(owner, "stray"));
		assertEquals(0, RT.ensureVector(RT.getIn(run(Envoys.OP_LIST, Maps.empty(), assistant), "envoys")).count(),
			"nor a record");

		RequestContext reader = tokenContext(owner, "reader", TokenPreset.READ_ONLY.scope("helper"));
		assertThrows(Exception.class, () -> make(reader, Maps.of("name", "via-token", "remote", "Muse")));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "via-token"));
		assertRefused(ConflictException.class, () -> make(assistant, Maps.of("name", "helper", "remote", "Muse")));

		run("v/ops/covia/write", Maps.of("path", "w/envoys/leftover/notes", "value", "an earlier remote's"), RequestContext.of(owner));
		assertRefused(ConflictException.class, () -> make(assistant, Maps.of("name", "leftover", "remote", "Muse")));
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "leftover"), "a folder in use is not handed on");
	}

	@Test
	void anEnvoyIsGivenANewTokenOnlyOnceItsOldOneIsGone() throws Exception {
		AString owner = owner("envoys-renew");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, Maps.of("name", "renewed", "remote", "Muse"));
		String first = new Tokens(engine(), owner).key("renewed");
		try (HttpClient http = HttpClient.newHttpClient()) {
			call(http, first, "agent_chat", Maps.of("agentId", "renewed", "message", "before"));
		}
		assertRefused(ConflictException.class, () -> make(assistant, Maps.of("name", "renewed")));

		run(Envoys.OP_MANAGE, Maps.of("envoy", "renewed", "action", "revoke"), assistant);
		ACell again = make(assistant, Maps.of("name", "renewed"));
		assertEquals(CVMBool.TRUE, RT.getIn(again, "renewed"));
		String second = new Tokens(engine(), owner).key("renewed");
		assertNotEquals(first, second);
		try (HttpClient http = HttpClient.newHttpClient()) {
			assertEquals(401, status(http, first), "the old key stops");
			ACell sessions = call(http, second, "agent_sessions", Maps.of("agentId", "renewed"));
			assertEquals(1, RT.ensureVector(RT.getIn(sessions, "result", "structuredContent", "sessions")).count(),
				"the envoy keeps its conversations: " + sessions);
		}
	}

	private static ACell make(RequestContext ctx, ACell input) throws Exception {
		return run("v/ops/tau/make-envoy", input, ctx);
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return engine().jobs().invokeInternal(op, input, ctx).get(WAIT, TimeUnit.SECONDS);
	}

	@Test
	void theScopedDefaultAssistantMakesAnEnvoyOnceTheOwnerApproves() throws Exception {
		AString owner = ShortGateWaits.givingUpSoon(owner("envoys-scoped"));
		RequestContext scoped = standard(owner);
		agent(owner, "worker");
		tau().saveWho(owner, Privilege.ENVOYS, Privilege.ENVOYS.starting);
		ACell envoy = Maps.of("name", "Muse envoy", "remote", "Muse", "agents", Vectors.of("worker"), "days", 7L);
		assertRefused(AuthException.class, () -> make(scoped, envoy));
		assertNull(token(owner, "muse-envoy"), "nothing is handed out while it waits");
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "muse-envoy"));
		answer(owner);
		make(scoped, envoy);
		assertEquals(owner, token(owner, "muse-envoy").issuer());

		tau().saveWho(owner, Privilege.ENVOYS, Privilege.Who.OWNER);
		assertRefused(AuthException.class, () -> make(scoped, Maps.of("name", "second", "remote", "Muse")));
		assertTrue(Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString()).stream().noneMatch(Inbox.Request::open),
			"kept to the owner, it isn't even asked");
	}

	@Test
	void theScopedDefaultAssistantManagesAnEnvoyOnceTheOwnerApproves() throws Exception {
		AString owner = ShortGateWaits.givingUpSoon(owner("envoys-scoped-manage"));
		RequestContext wide = agent(owner, "wide");
		make(wide, Maps.of("name", "kept", "remote", "Muse", "days", 7L));
		make(wide, Maps.of("name", "other", "remote", "Muse", "days", 7L));
		RequestContext scoped = standard(owner);
		tau().saveWho(owner, Privilege.ENVOYS, Privilege.Who.OWNER_APPROVES);
		long until = token(owner, "kept").expires();

		ACell extend = Maps.of("envoy", "kept", "action", "extend", "days", 30L);
		assertRefused(covia.exception.AuthException.class, () -> run(Envoys.OP_MANAGE, extend, scoped));
		assertEquals(until, token(owner, "kept").expires(), "it waits for the owner");
		answer(owner);
		// Yes to that call is yes to no other: not to a longer one, nor for another envoy.
		assertRefused(covia.exception.AuthException.class, () -> run(Envoys.OP_MANAGE, 
			Maps.of("envoy", "kept", "action", "extend", "days", 90L), scoped));
		assertRefused(covia.exception.AuthException.class, () -> run(Envoys.OP_MANAGE, Maps.of("envoy", "other", "action", "revoke"), scoped));
		assertEquals(until, token(owner, "kept").expires());
		run(Envoys.OP_MANAGE, extend, scoped);
		assertTrue(token(owner, "kept").expires() > until);

		ACell end = Maps.of("envoy", "kept", "action", "end");
		assertRefused(covia.exception.AuthException.class, () -> run(Envoys.OP_MANAGE, end, scoped));
		answer(owner);
		run(Envoys.OP_MANAGE, end, scoped);
		assertNull(token(owner, "kept"));
		assertNull(shared.venue().agentRecord(owner.toString(), "kept"));
		assertEquals("other", token(owner, "other").name().toString());

		// An envoy may not manage itself: it may change no agent.
		RequestContext envoy = engine().context(owner, Principals.agentDID(owner, Strings.create("other")));
		assertRefused(covia.exception.AuthException.class, () -> run(Envoys.OP_MANAGE, Maps.of("envoy", "other", "action", "extend"), envoy));
	}

	/** Approves the open request asked last. */
	private static void answer(AString owner) throws Exception {
		Inbox.Request card = Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString()).stream()
			.filter(Inbox.Request::open).max(java.util.Comparator.comparingLong(Inbox.Request::created)).orElseThrow();
		Inbox.answer(shared.venue().clientAs(owner.toString()), card.id(),
			new Inbox.Answer(java.util.Map.of("ok", true), java.util.Map.of(), List.of(), null));
	}

	/** An assistant with the standard scope. */
	private static RequestContext standard(AString owner) throws Exception {
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat("plain", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), "plain").ensureAgent();
		return engine().context(owner, Principals.agentDID(owner, Strings.create("plain")));
	}

	private static TauAdapter tau() {
		return engine().findAdapter(TauAdapter.class);
	}

	/** One of the owner's agents, made Unrestricted, on the echo model; its context. */
	private static RequestContext agent(AString owner, String id) throws Exception {
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), id).withCaps(covia.venue.Config.UNRESTRICTED).ensureAgent();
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
		// Most of these are about what is made, not about asking first: those that are set it back.
		tau().saveWho(did, Privilege.ENVOYS, Privilege.Who.AGENTS);
		return did;
	}
}
