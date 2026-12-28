package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.MapEntry;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AAdapter;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.model.AgentPermissions;
import tau.model.AgentTemplate;
import tau.model.PrivateAgent;

/**
 * The private agent on a real venue. Its caps cover no operation that reaches
 * off this computer, checked against the venue's whole catalogue; a model
 * that asks it to fetch a URL is refused by its caps (where an ordinary
 * template's agent gets as far as the venue's address policy); it may not
 * hand work to another agent, ask a god, use Claude Code, a tool server or
 * Moltbook, or write where cloud agents read; and it still chats, with its
 * context loads and a skill load going through. Whether it is still private
 * is read from its record: widening its caps or moving it off a local model
 * ends it. Its own venue, so the scripted model never joins the catalogue
 * other tests share.
 */
@org.junit.jupiter.api.parallel.ResourceLock(value = "tau.model.PrivateAgent.ollamaUrl", mode = org.junit.jupiter.api.parallel.ResourceAccessMode.READ)
class PrivateAgentTest {

	@org.junit.jupiter.api.io.TempDir
	static Path home;
	private static EmbeddedVenue venue;

	@BeforeAll
	static void launch() throws Exception {
		venue = EmbeddedVenue.launch(SharedVenue.config(home));
		venue.engine().registerAdapter(new FetchingModel());
		ShortGateWaits.hold();
	}

	@AfterAll
	static void close() throws Exception {
		ShortGateWaits.release();
		if (venue != null) venue.close();
	}

	/** The adapters whose operations a private agent's caps may cover: none of them sends anything off this computer. */
	private static final java.util.Set<String> LOCAL_ADAPTERS = java.util.Set.of("covia", "memory", "file", "hitl", "notify", "brightside");

	@Test
	void everyCataloguedAdapterIsDecidedForTheRecord() {
		// "Left this computer" lists a step by its adapter: one in neither set would be shown as unknown,
		// so a new adapter fails here until it is classified or found to stay on this computer.
		List<String[]> ops = new ArrayList<>();
		collect(venue.resolve(venue.did(), "v/ops"), "v/ops/", ops);
		java.util.Set<String> undecided = new java.util.TreeSet<>();
		for (String[] op : ops) {
			if (!Departures.LOCAL.contains(op[1]) && !Departures.OUTBOUND.contains(op[1])) undecided.add(op[1]);
		}
		assertEquals(java.util.Set.of(), undecided);
		for (String[] op : ops) {
			String adapter = op[0].substring("v/ops/".length()).split("/")[0];
			// Tau's web reading lives under tau/ but runs on an adapter of its own, which leaves.
			if (WebGateway.NAME.equals(op[1])) {
				assertNotNull(Departures.classify(op[0], Maps.empty(), null), op[0]);
				continue;
			}
			// Tau's look for a new version is the one operation of its own that leaves.
			if (op[0].endsWith("/check-update")) {
				assertNotNull(Departures.classify(op[0], Maps.empty(), null), op[0]);
				continue;
			}
			if (Departures.LOCAL.contains(adapter)) assertEquals(null, Departures.classify(op[0], Maps.empty(), null), op[0]);
		}
		for (String out : List.of("v/ops/http/get", "v/ops/mcp/tools-call", "v/ops/claudecode/run", "v/ops/a2a/send",
			"v/ops/grid/run", "v/ops/p2p/send", "v/ops/remoteagent/request", "v/ops/telegram/send", "v/ops/discord/send",
			"v/ops/moltbook/create-post", "v/ops/speech/transcribe", "v/ops/convex/transact", "v/ops/callable/call",
			"v/ops/treasury/pay", "v/ops/langchain/anthropic", "v/ops/websocket/connect", "v/ops/websocket/send")) {
			assertNotNull(Departures.classify(out, Maps.of("url", "https://example.com/"), null), out);
		}
	}

	@Test
	void aToolCalledByItsOwnNameIsReadThroughTheSessionsToolIndex() throws Exception {
		AString owner = owner("private-named");
		ChatSession general = session(owner, "general", FetchingModel.OPERATION)
			.withCaps(AgentPermissions.caps(AgentTemplate.GENERAL));
		general.send("Hello.");
		// Offer Claude Code's run as a tool of its own, as a loaded skill would.
		AMap<AString, ACell> config = RT.ensureMap(RT.getIn(venue.agentRecord(owner.toString(), "general"), "config"));
		AVector<ACell> tools = RT.ensureVector(config.get(Strings.create("tools")));
		update(owner, "general", config.assoc(Strings.create("tools"), tools.conj(Strings.create("v/ops/claudecode/run"))));
		general.send(FetchingModel.NAMED_ASK);
		String named = FetchingModel.lastNamed;
		assertNotNull(named, "the model was offered Claude Code's run by a name of its own");
		assertFalse(named.contains("/"), named);
		assertFalse(toolResult(owner, "general", FetchingModel.NAMED_ID).contains("Capability denied"));

		List<Departures.Step> steps = Tau.departures(venue, owner.toString(), false);
		assertTrue(steps.stream().anyMatch(s -> "general".equals(s.agent()) && s.kind() == Departures.Kind.CLAUDE_CODE
			&& "v/ops/claudecode/run".equals(s.operation())), "called as " + named + ": " + steps);
		assertTrue(steps.stream().noneMatch(s -> s.kind() == Departures.Kind.OTHER),
			"the harness's own tools and the default ones are not listed: " + steps);
	}

	@Test
	void itsCapsCoverNoOperationThatLeavesThisComputer() {
		// Every operation the venue catalogues, by path, and the adapter that runs it.
		List<String[]> ops = new ArrayList<>();
		collect(venue.resolve(venue.did(), "v/ops"), "v/ops/", ops);
		assertTrue(ops.size() > 50, "the catalogue was read: " + ops.size());
		List<String> covered = new ArrayList<>();
		for (String[] op : ops) {
			if (!coveredByInvoke(PrivateAgent.CAPS, op[0])) continue;
			covered.add(op[0]);
			assertTrue(LOCAL_ADAPTERS.contains(op[1]), op[0] + " runs on " + op[1] + ", which may reach off this computer");
		}
		assertTrue(covered.contains("v/ops/covia/read"), "it can still read: " + covered);
		for (String gone : List.of("v/ops/http/get", "v/ops/http/post", "v/ops/mcp/tools-call", "v/ops/agent/request",
			"v/ops/agent/chat", "v/ops/agent/message", "v/ops/claudecode/run", "v/ops/a2a/send", "v/ops/grid/run",
			"v/ops/langchain/openai", "v/ops/p2p/send", "v/ops/moltbook/register", "v/ops/tau/" + Odin.GOD.ask())) {
			assertFalse(coveredByInvoke(PrivateAgent.CAPS, gone), gone);
		}
	}

	@Test
	void aModelAskingItToFetchAUrlIsRefusedByItsCaps() throws Exception {
		AString owner = owner("private-fetch");
		ChatSession quiet = session(owner, "quiet", FetchingModel.OPERATION)
			.withCaps(AgentPermissions.caps(AgentTemplate.PRIVATE, true)).asPrivate(true);
		ChatSession general = session(owner, "general", FetchingModel.OPERATION)
			.withCaps(AgentPermissions.caps(AgentTemplate.GENERAL));

		quiet.send(FetchingModel.ASK);
		String refused = toolResult(owner, "quiet", FetchingModel.FETCH_ID);
		assertTrue(refused.contains("Capability denied"), "its caps refused the fetch: " + refused);

		general.send(FetchingModel.ASK);
		String control = toolResult(owner, "general", FetchingModel.FETCH_ID);
		assertFalse(control.contains("Capability denied"), "an ordinary agent's caps let it try: " + control);
		assertTrue(control.contains("private/internal"), "and the address policy stopped it: " + control);
	}

	@Test
	void theRecordReadsWhatLeftFromTheAgentsConversations() throws Exception {
		AString owner = owner("private-left");
		ChatSession quiet = session(owner, "quiet", FetchingModel.OPERATION)
			.withCaps(AgentPermissions.caps(AgentTemplate.PRIVATE)).asPrivate(true);
		ChatSession general = session(owner, "general", FetchingModel.OPERATION)
			.withCaps(AgentPermissions.caps(AgentTemplate.GENERAL));
		quiet.send(FetchingModel.CODE_ASK);
		general.send(FetchingModel.CODE_ASK);
		general.send(FetchingModel.ASK);

		List<Departures.Step> fromQuiet = Departures.fromAgent("quiet",
			venue.agentRecord(owner.toString(), "quiet"), Departures.Lookup.NONE);
		assertTrue(fromQuiet.stream().noneMatch(s -> s.kind() == Departures.Kind.CLAUDE_CODE),
			"a call its caps refused sent nothing: " + fromQuiet);
		List<Departures.Step> fromGeneral = Departures.fromAgent("general",
			venue.agentRecord(owner.toString(), "general"), Departures.Lookup.NONE);
		assertEquals(1, fromGeneral.stream().filter(s -> s.kind() == Departures.Kind.CLAUDE_CODE).count(), fromGeneral.toString());
		assertTrue(fromGeneral.stream().noneMatch(s -> s.kind() == Departures.Kind.WEB),
			"the fetch of this computer's own address is not a departure: " + fromGeneral);
		// The scripted model is no provider's, so its calls show as going somewhere unknown, never hidden.
		assertTrue(fromGeneral.stream().anyMatch(s -> s.kind() == Departures.Kind.MODEL
			&& Departures.UNKNOWN.equals(s.destination())), fromGeneral.toString());
		assertTrue(fromGeneral.stream().allMatch(s -> s.time() > 0 && s.jobId() == null));

		List<Departures.Step> all = Tau.departures(venue, owner.toString(), false);
		assertTrue(all.stream().anyMatch(s -> "general".equals(s.agent()) && s.kind() == Departures.Kind.CLAUDE_CODE));
	}

	@Test
	void itStillChatsWithItsContextAndLoadsASkill() throws Exception {
		AString owner = owner("private-chat");
		ChatSession quiet = session(owner, "notes", FetchingModel.OPERATION)
			.withCaps(AgentPermissions.caps(AgentTemplate.PRIVATE)).asPrivate(true);
		String reply = quiet.send(FetchingModel.SKILL_ASK).text();
		assertNotNull(reply);
		String loaded = toolResult(owner, "notes", FetchingModel.SKILL_ID);
		assertFalse(loaded.startsWith("(no tool turn"), loaded);
		assertFalse(loaded.contains("\"isError\":true"), "the skill loaded: " + loaded);
		for (String turn : turns(owner, "notes")) {
			assertFalse(turn.contains("Capability denied"), "nothing in the turn was refused: " + turn);
		}
		ACell caps = RT.getIn(venue.agentRecord(owner.toString(), "notes"), "config", "caps");
		assertEquals(PrivateAgent.CAPS, caps, "the private caps, never Unrestricted");
	}

	@Test
	void itCannotHandWorkOnOrReachOutThroughOtherRoutes() throws Exception {
		AString owner = owner("private-routes");
		assertTrue(session(owner, "inside", AppConfig.ECHO_LLM_OPERATION)
			.withCaps(AgentPermissions.caps(AgentTemplate.PRIVATE)).asPrivate(true).ensureAgent());
		assertTrue(session(owner, "other", AppConfig.ECHO_LLM_OPERATION).ensureAgent());
		RequestContext inside = agent(owner, "inside");
		for (Object[] call : new Object[][] {
			{ "v/ops/agent/request", Maps.of("agentId", "other", "input", "hello", "timeout", 5_000L) },
			{ "v/ops/agent/message", Maps.of("agentId", "other", "message", "hello") },
			{ "v/ops/agent/chat", Maps.of("agentId", "other", "message", "hello") },
			{ "v/ops/tau/" + Odin.GOD.ask(), Maps.of("request", "Look something up online") },
			{ "v/ops/mcp/tools-call", Maps.of("server", "https://example.com/mcp", "toolName", "t", "arguments", Maps.empty()) },
			{ "v/ops/moltbook/register", Maps.of("name", "quiet") },
			{ "v/ops/covia/write", Maps.of("path", "w/memory", "value", Maps.of("likes", "tea")) },
			{ "v/ops/covia/write", Maps.of("path", "w/shared-note", "value", "x") },
		}) {
			Exception e = assertThrows(Exception.class, () -> run((String) call[0], (ACell) call[1], inside),
				call[0] + " should be refused");
			assertTrue(rootMessage(e).contains("Capability denied") || rootMessage(e).contains("denied"),
				call[0] + ": " + rootMessage(e));
		}
		// What it keeps for itself goes ahead.
		run("v/ops/covia/write", Maps.of("path", "n/scratch", "value", "mine"), inside);
		assertEquals("mine", String.valueOf(RT.getIn(run("v/ops/covia/read", Maps.of("path", "n/scratch"), inside), "value")));
	}

	@Test
	void widenedOrMovedToACloudModelItIsNoLongerPrivate() throws Exception {
		Assumptions.assumeTrue(PrivateAgent.loopback(PrivateAgent.ollamaUrl()), "Ollama is set to another computer here");
		AString owner = owner("private-state");
		assertTrue(session(owner, "kept", PrivateAgent.modelOp("qwen3:8b"))
			.withCaps(AgentPermissions.caps(AgentTemplate.PRIVATE)).asPrivate(true).ensureAgent());
		assertEquals(PrivateAgent.State.PRIVATE, state(owner, "kept"));

		// Its permissions widened through the venue, as the agent page's Unrestricted choice does.
		update(owner, "kept", Maps.of("caps", PrivateAgent.CAPS.conj(Maps.of("with", "v/ops/", "can", "invoke"))));
		assertEquals(PrivateAgent.State.NO_LONGER_PRIVATE, state(owner, "kept"));
		update(owner, "kept", Maps.of("caps", PrivateAgent.CAPS));
		assertEquals(PrivateAgent.State.PRIVATE, state(owner, "kept"), "back within its caps");

		// Its model moved to one that is not on this computer.
		update(owner, "kept", Maps.of("llmOperation", "v/models/anthropic/claude-haiku-5-5"));
		assertEquals(PrivateAgent.State.NO_LONGER_PRIVATE, state(owner, "kept"));

		// An agent not made from the template is never called private.
		assertTrue(session(owner, "plain", PrivateAgent.modelOp("qwen3:8b"))
			.withCaps(AgentPermissions.caps(AgentTemplate.PRIVATE)).ensureAgent());
		assertEquals(PrivateAgent.State.NOT_PRIVATE, state(owner, "plain"));
	}

	// ------------------------------------------------------------------

	/**
	 * A scripted model: asked to fetch, it calls {@code v/ops/http/get} on a
	 * local address through invoke_tool; asked to load a skill, it loads
	 * {@code work} then {@code writing}; then it answers in a line.
	 */
	public static final class FetchingModel extends AAdapter {
		static final String OPERATION = "v/ops/privatescript/llm";
		static final String ASK = "Please fetch the page for me.";
		static final String SKILL_ASK = "Help me tidy a paragraph.";
		static final String FETCH_ID = "private-fetch";
		static final String WORK_ID = "private-work";
		static final String SKILL_ID = "private-skill";
		static final String CODE_ASK = "Ask Claude Code to look.";
		static final String CODE_ID = "private-code";
		static final String NAMED_ASK = "Run Claude Code by its tool name.";
		static final String NAMED_ID = "private-named";
		/** The name the model last called Claude Code's run by. */
		static volatile String lastNamed;

		@Override
		public String getName() {
			return "privatescript";
		}

		@Override
		public String getDescription() {
			return "Scripted test-only model for the private agent: canned tool calls, no network and no key";
		}

		@Override
		protected void installAssets() {
			installAsset("privatescript/llm", RT.ensureMap(JSON.parse("{\"name\":\"Private agent test model\","
				+ "\"description\":\"Test-only scripted model\",\"operation\":{\"adapter\":\"privatescript:llm\","
				+ "\"input\":{\"type\":\"object\"}}}")));
		}

		@Override
		public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
			AVector<?> messages = (RT.getIn(input, "messages") instanceof AVector<?> v) ? v : Vectors.empty();
			String lastUser = null;
			boolean answered = false;
			boolean workLoaded = false;
			for (long i = 0; i < messages.count(); i++) {
				ACell m = (ACell) messages.get(i);
				String role = String.valueOf(RT.getIn(m, "role"));
				String id = String.valueOf(RT.getIn(m, "id"));
				if ("user".equals(role)) {
					lastUser = String.valueOf(RT.getIn(m, "content"));
					answered = false;
					workLoaded = false;
				} else if ("tool".equals(role) && WORK_ID.equals(id)) {
					workLoaded = true;
				} else if ("tool".equals(role) && (FETCH_ID.equals(id) || SKILL_ID.equals(id) || CODE_ID.equals(id) || NAMED_ID.equals(id))) {
					answered = true;
				}
			}
			if (!answered && lastUser != null && lastUser.contains(ASK)) {
				return CompletableFuture.completedFuture(call(FETCH_ID, "invoke_tool",
					"{\"name\":\"v/ops/http/get\",\"input\":{\"url\":\"http://127.0.0.1:9/\"}}"));
			}
			if (!answered && lastUser != null && lastUser.contains(NAMED_ASK)) {
				AVector<?> offered = (RT.getIn(input, "tools") instanceof AVector<?> v) ? v : Vectors.empty();
				for (long i = 0; i < offered.count(); i++) {
					String name = String.valueOf(RT.getIn((ACell) offered.get(i), "name"));
					if (name.contains("claudecode") && name.contains("run")) lastNamed = name;
				}
				if (lastNamed != null) {
					return CompletableFuture.completedFuture(call(NAMED_ID, lastNamed,
						"{\"project\":\"no-such-project\",\"prompt\":\"look\"}"));
				}
			}
			if (!answered && lastUser != null && lastUser.contains(CODE_ASK)) {
				// No such project: refused by Claude Code's adapter before anything runs, so the test reaches nothing.
				return CompletableFuture.completedFuture(call(CODE_ID, "invoke_tool",
					"{\"name\":\"v/ops/claudecode/run\",\"input\":{\"project\":\"no-such-project\",\"prompt\":\"look\"}}"));
			}
			if (!answered && lastUser != null && lastUser.contains(SKILL_ASK)) {
				if (!workLoaded) return CompletableFuture.completedFuture(call(WORK_ID, "skill_load", "{\"name\":\"work\"}"));
				return CompletableFuture.completedFuture(call(SKILL_ID, "skill_load", "{\"name\":\"writing\"}"));
			}
			return CompletableFuture.completedFuture(Maps.of("role", "assistant", "content", "Done."));
		}

		private static AMap<AString, ACell> call(String id, String tool, String args) {
			return Maps.of("role", "assistant", "toolCalls", Vectors.of(Maps.of("id", id, "name", tool, "arguments", args)));
		}
	}

	private static void collect(ACell node, String prefix, List<String[]> out) {
		if (!(node instanceof AMap<?, ?> map)) return;
		for (long i = 0; i < map.count(); i++) {
			MapEntry<?, ?> e = map.entryAt(i);
			ACell value = (ACell) e.getValue();
			String path = prefix + e.getKey();
			ACell adapter = RT.getIn(value, "operation", "adapter");
			if (adapter != null) {
				String a = adapter.toString();
				out.add(new String[] { path, a.contains(":") ? a.substring(0, a.indexOf(':')) : a });
			} else {
				collect(value, path + "/", out);
			}
		}
	}

	/** Whether an {@code invoke} grant in {@code caps} covers {@code op}: its path, or a path under it. */
	private static boolean coveredByInvoke(AVector<ACell> caps, String op) {
		for (long i = 0; i < caps.count(); i++) {
			ACell c = caps.get(i);
			if (!"invoke".equals(String.valueOf(RT.getIn(c, "can")))) continue;
			String with = String.valueOf(RT.getIn(c, "with"));
			if (with.isEmpty() || op.equals(with) || op.startsWith(with.endsWith("/") ? with : with + "/")) return true;
		}
		return false;
	}

	private static PrivateAgent.State state(AString owner, String id) {
		return PrivateAgent.state(RT.getIn(venue.agentRecord(owner.toString(), id), "config"));
	}

	private static void update(AString owner, String id, AMap<AString, ACell> config) throws Exception {
		run("v/ops/agent/update", Maps.of("agentId", id, "config", config), RequestContext.of(owner));
	}

	private static String toolResult(AString owner, String agentId, String callId) {
		for (String turn : turns(owner, agentId)) {
			if (turn.contains("\"role\":\"tool\"") && turn.contains("\"id\":\"" + callId + "\"")) return turn;
		}
		return "(no tool turn " + callId + ")";
	}

	private static List<String> turns(AString owner, String agentId) {
		List<String> out = new ArrayList<>();
		ACell record = venue.agentRecord(owner.toString(), agentId);
		if (!(RT.getIn(record, "sessions") instanceof AMap<?, ?> sessions)) return out;
		for (long i = 0; i < sessions.count(); i++) {
			ACell session = (ACell) sessions.entryAt(i).getValue();
			if (!(RT.getIn(session, "frames") instanceof AVector<?> frames) || frames.isEmpty()) continue;
			@SuppressWarnings("unchecked")
			AVector<ACell> conversation = covia.adapter.agent.GoalTreeContext.archivedConversation(
				(AMap<AString, ACell>) frames.get(0));
			for (long j = 0; j < conversation.count(); j++) out.add(JSON.toString(conversation.get(j)));
		}
		return out;
	}

	private static ChatSession session(AString owner, String id, String model) {
		return new ChatSession(venue.clientAs(owner.toString()),
			new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION, model, "You are " + id + "."), "Sam");
	}

	private static RequestContext agent(AString owner, String id) {
		return engine().context(owner, Principals.agentDID(owner, Strings.create(id)));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static String rootMessage(Throwable t) {
		Throwable c = t;
		while (c.getCause() != null && c.getCause() != c) c = c.getCause();
		return String.valueOf(c.getMessage());
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		engine().getVenueState().users().ensure(did.toString());
		return did;
	}

	private static Engine engine() {
		return venue.engine();
	}
}
