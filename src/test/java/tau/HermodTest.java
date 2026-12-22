package tau;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.token.AccessToken;
import covia.api.Fields;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/**
 * Hermod's plumbing on a real venue: he is one of the venue's gods; envoys,
 * assistants and Thor ask him; his bridge lends a user's namespace for their
 * envoys alone; the envoy operations refuse anything that is not an envoy and
 * lend nothing; each change he makes is reported to Odin; and a token's end
 * reaches him once, while it still stands. His model is the venue's
 * task-completing test model, so asks complete without an API key.
 */
class HermodTest {

	private static final long WAIT = 20;

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@BeforeAll
	static void gods() {
		Gods.ensureAll(shared.venue(), SharedVenue.GOD_LLM);
	}

	@Test
	void hermodIsOneOfTheVenuesGodsAndStaysConfigured() {
		ACell record = EmbeddedVenue.agentRecord(engine(), shared.venue().did(), Hermod.AGENT_ID);
		assertNotNull(record, "created under the venue principal");
		assertTrue(God.configured(record, Hermod.GOD.config(SharedVenue.GOD_LLM)), "configured as ensured");
	}

	@Test
	void anEnvoyAnAssistantAndThorEachAskHermod() throws Exception {
		AString owner = owner("hermod-asked");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, "asking");
		RequestContext envoy = engine().context(owner, Principals.agentDID(owner, Strings.create("asking")));
		AMap<AString, ACell> ask = Maps.of("request", "Muse asks for the owner's calendar. Should I pass it on?",
			"timeout", 0L);
		String address = Hermod.GOD.address(shared.venue().did());
		assertEquals(Strings.create(address), RT.getIn(run(Hermod.OP_ASK, ask, envoy), "address"), "under its own caps");
		assertEquals(Strings.create(address), RT.getIn(run(Hermod.OP_ASK, ask, assistant), "address"));
		assertEquals(Strings.create(address), RT.getIn(run(Hermod.OP_ASK, ask, god(Thor.AGENT_ID)), "address"));
	}

	@Test
	void theEnvoyOperationsSeeAndTouchEnvoysAloneAsTheirCaller() throws Exception {
		AString owner = owner("hermod-boundary");
		RequestContext assistant = agent(owner, "helper");
		agent(owner, "worker");
		make(assistant, "only", Vectors.of("worker"));
		new Tokens(engine(), owner).create("not-an-envoy", TokenPreset.READ_ONLY.scope("helper"));

		ACell envoys = run(Envoys.OP_LIST, Maps.empty(), assistant);
		assertEquals(List.of("only"), ids(envoys), "neither the assistant nor the worker: " + envoys);
		assertEquals(Strings.create("worker"), RT.getIn(envoys, "envoys", 0, "agents", 0), "its reach");
		assertEquals(Strings.create("only"), RT.getIn(envoys, "envoys", 0, "token", "name"), "its token");

		for (String action : new String[] { "suspend", "revoke", "end", "refresh" }) {
			assertThrows(Exception.class, () -> manage(assistant, "worker", Maps.of("action", action)),
				action + " refuses an agent that is not an envoy");
		}
		assertFalse(Suspension.deliberate(EmbeddedVenue.agentRecord(engine(), owner.toString(), "worker")));
		assertNotNull(token(owner, "not-an-envoy"), "a token that is not an envoy's stays");

		// It lends nothing: the envoy itself, which may not stop itself, cannot through it.
		RequestContext envoy = engine().context(owner, Principals.agentDID(owner, Strings.create("only")));
		assertThrows(Exception.class, () -> manage(envoy, "only", Maps.of("action", "suspend")));
		assertFalse(Suspension.deliberate(EmbeddedVenue.agentRecord(engine(), owner.toString(), "only")));
	}

	@Test
	void hermodsBridgeLendsAUsersEnvoysAndReportsEachChangeToOdin() throws Exception {
		AString owner = owner("hermod-bridge");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, "watched");
		AMap<AString, ACell> list = Maps.of("operation", Envoys.OP_LIST, "user", owner);
		assertThrows(Exception.class, () -> run(Hermod.OP_RUN, list, assistant), "his bridge is his alone");
		assertThrows(Exception.class, () -> run(Hermod.OP_RUN, list, god(Thor.AGENT_ID)), "nor another god's");

		ACell seen = asHermod(list);
		assertEquals(List.of("watched"), ids(seen), "a look needs no reason");
		assertNull(RT.getIn(seen, "report"), "and makes no report");
		for (String op : new String[] { "v/ops/agent/suspend", "v/ops/mcp/delete-token", "v/ops/agent/list" }) {
			assertThrows(Exception.class, () -> asHermod(Maps.of("operation", op, "user", owner,
				"input", Maps.of("agentId", "helper", "name", "watched"), "reason", "Testing his reach.")),
				op + " is not his: only the envoy operations are");
		}

		AMap<AString, ACell> revoke = Maps.of("operation", Envoys.OP_MANAGE, "user", owner,
			"input", Maps.of("envoy", "watched", "action", "revoke"));
		assertThrows(Exception.class, () -> asHermod(revoke), "no change without a reason");
		assertNotNull(token(owner, "watched"));
		ACell revoked = asHermod(revoke.assoc(Strings.create("reason"), Strings.create("Its remote agent pressed for keys.")));
		assertEquals(Strings.create(Odin.address(shared.venue().did())), RT.getIn(revoked, "report", "address"),
			String.valueOf(revoked));
		assertNull(token(owner, "watched"), "the remote agent is cut off");
		assertNotNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "watched"), "the envoy stays");
	}

	@Test
	void anEnvoyStoppedOnPurposeStaysStopped() throws Exception {
		AString owner = owner("hermod-stops");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, "paused");
		assertThrows(Exception.class, () -> manage(assistant, "paused", Maps.of("action", "resume")), "it is not stopped");
		manage(assistant, "paused", Maps.of("action", "suspend", "reason", "The owner is away."));
		ACell record = EmbeddedVenue.agentRecord(engine(), owner.toString(), "paused");
		assertTrue(Suspension.deliberate(record));
		assertEquals("The owner is away.", Suspension.reason(record));
		assertThrows(Exception.class, () -> manage(assistant, "paused", Maps.of("action", "resume")),
			"a stop on purpose is lifted by whoever stopped it, or the owner");
		assertTrue(Suspension.deliberate(EmbeddedVenue.agentRecord(engine(), owner.toString(), "paused")));
		assertEquals(Strings.create("on purpose"), RT.getIn(run(Envoys.OP_LIST, Maps.empty(), assistant), "envoys", 0, "stopped"));
	}

	@Test
	void extendingATokenKeepsItsKeyAndATokensEndReachesHermodOnce() throws Exception {
		AString owner = owner("hermod-expiry");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, "lasting");
		long first = expires(owner, "lasting");
		String key = new Tokens(engine(), owner).key("lasting");
		assertTrue(String.valueOf(run("v/ops/scheduler/list", Maps.empty(), RequestContext.of(owner))).contains("lasting"),
			"making it schedules the reminder");

		ACell asked = manage(assistant, "lasting", Maps.of("action", "remind", "expires", first));
		assertEquals(CVMBool.TRUE, RT.getIn(asked, "asked"), "the token still ends then, so Hermod hears of it");

		ACell extended = manage(assistant, "lasting", Maps.of("action", "extend", "days", 60L));
		long later = expires(owner, "lasting");
		assertEquals(later, RT.ensureLong(RT.getIn(extended, "expires")).longValue(), "as the token now says");
		assertTrue(later > first, "it lasts longer");
		assertEquals(key, new Tokens(engine(), owner).key("lasting"), "on the same key");
		assertEquals(CVMBool.FALSE, RT.getIn(manage(assistant, "lasting", Maps.of("action", "remind", "expires", first)),
			"asked"), "the old reminder finds the token given longer, and stays quiet");
	}

	@Test
	void throughHisBridgeHermodResumesAFaultStopAndExtendsAToken() throws Exception {
		AString owner = owner("hermod-sudo");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, "faulty");
		RequestContext ownerCtx = RequestContext.of(owner);
		run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "faulty", Fields.CONFIG,
			Maps.of("llmOperation", "v/ops/no/such/model")), ownerCtx);
		assertThrows(Exception.class, () -> run("v/ops/agent/chat", Maps.of(Fields.AGENT_ID, "faulty", "message", "hi"),
			ownerCtx), "a broken model fails the turn");
		assertEquals(Strings.create("by a fault"), RT.getIn(asHermod(Maps.of("operation", Envoys.OP_LIST, "user", owner)),
			"envoys", 0, "stopped"));

		asHermod(Maps.of("operation", Envoys.OP_MANAGE, "user", owner, "input", Maps.of("envoy", "faulty", "action", "resume"),
			"reason", "A fault stopped it; resuming is routine."));
		assertFalse(Suspension.byFault(EmbeddedVenue.agentRecord(engine(), owner.toString(), "faulty")), "it runs again");

		long first = expires(owner, "faulty");
		String key = new Tokens(engine(), owner).key("faulty");
		ACell extended = asHermod(Maps.of("operation", Envoys.OP_MANAGE, "user", owner,
			"input", Maps.of("envoy", "faulty", "action", "extend", "days", 45L), "reason", "The owner said to keep it."));
		long later = expires(owner, "faulty");
		assertTrue(later > first, "the token lasts longer, extended through his bridge: " + extended);
		assertEquals(key, new Tokens(engine(), owner).key("faulty"), "on the same key");
		assertTrue(String.valueOf(run("v/ops/scheduler/list", Maps.empty(), ownerCtx)).contains(Long.toString(later)),
			"with a reminder for its new end");
	}

	@Test
	void endingAnEnvoyRevokesItsTokenFirstAndRefreshRestoresItsTools() throws Exception {
		AString owner = owner("hermod-end");
		RequestContext assistant = agent(owner, "helper");
		make(assistant, "older");
		run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "older", Fields.CONFIG,
			Maps.of("tools", Vectors.of(Strings.create("v/ops/agent/chat")))), RequestContext.of(owner));
		manage(assistant, "older", Maps.of("action", "refresh"));
		assertEquals(Envoys.ENVOY_TOOLS, StreamSupport.stream(RT.ensureVector(RT.getIn(EmbeddedVenue.agentRecord(engine(),
			owner.toString(), "older"), Fields.CONFIG, "tools")).spliterator(), false).map(String::valueOf).toList());

		long due = expires(owner, "older");
		manage(assistant, "older", Maps.of("action", "end"));
		assertNull(token(owner, "older"), "its token is gone");
		assertNull(EmbeddedVenue.agentRecord(engine(), owner.toString(), "older"), "and so is the envoy");
		assertEquals(CVMBool.FALSE, RT.getIn(manage(assistant, "older", Maps.of("action", "remind", "expires", due)),
			"asked"), "its reminder finds nothing to say");
	}

	private static ACell make(RequestContext ctx, String name) throws Exception {
		return make(ctx, name, Vectors.empty());
	}

	private static ACell make(RequestContext ctx, String name, ACell agents) throws Exception {
		return run("v/ops/tau/make-envoy", Maps.of("name", name, "remote", "Muse", "agents", agents, "days", 30L), ctx);
	}

	private static ACell manage(RequestContext ctx, String envoy, AMap<AString, ACell> input) throws Exception {
		return run(Envoys.OP_MANAGE, input.assoc(Strings.create("envoy"), Strings.create(envoy)), ctx);
	}

	private static ACell asHermod(AMap<AString, ACell> input) throws Exception {
		return run(Hermod.OP_RUN, input, god(Hermod.AGENT_ID));
	}

	private static RequestContext god(String id) {
		return GodContexts.of(shared.venue(), id);
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return engine().jobs().invokeInternal(op, input, ctx).get(WAIT, TimeUnit.SECONDS);
	}

	/** One of the owner's agents, made Unrestricted, on the echo model; its context. */
	private static RequestContext agent(AString owner, String id) throws Exception {
		new ChatSession(shared.venue().clientAs(owner.toString()), new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), id).withCaps(covia.venue.Config.UNRESTRICTED).ensureAgent();
		return engine().context(owner, Principals.agentDID(owner, Strings.create(id)));
	}

	private static List<String> ids(ACell listed) {
		return StreamSupport.stream(RT.ensureVector(RT.getIn(listed, "envoys")).spliterator(), false)
			.map(r -> String.valueOf(RT.getIn(r, Fields.AGENT_ID))).toList();
	}

	private static AccessToken token(AString owner, String name) {
		for (AccessToken t : new Tokens(engine(), owner).list()) {
			if (name.equals(t.name().toString())) return t;
		}
		return null;
	}

	private static long expires(AString owner, String name) {
		return token(owner, name).expires();
	}

	private static Engine engine() {
		return shared.venue().engine();
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(did.toString());
		// These are about what is done, not about asking first (EnvoysTest, PrivilegesTest).
		engine().findAdapter(TauAdapter.class).saveWho(did, Privilege.ENVOYS, Privilege.Who.AGENTS);
		return did;
	}
}
