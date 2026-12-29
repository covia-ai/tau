package tau.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import tau.AppConfig;
import tau.TauSkillsAdapter;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SessionHistory;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.model.AgentPermissions;
import tau.model.AgentTemplate;
import tau.model.Providers;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.AgentAdapter;
import covia.adapter.TestAdapter;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.api.Fields;
import covia.exception.JobFailedException;
import covia.grid.Asset;
import covia.grid.Job;
import covia.grid.Status;
import covia.grid.Venue;
import covia.venue.AgentEvents;
import covia.venue.Engine;
import covia.venue.Models;

/**
 * Chats through the agent framework of a real venue, using the echo test LLM.
 * Every test has an agent of its own, so they run side by side — as one owner's
 * agents do.
 */
@Execution(ExecutionMode.CONCURRENT)
class ChatSessionTest {

	private static final long TIMEOUT_SECONDS = 30;

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue embedded;
	private static Engine engine;
	private static String userDID;
	private static Venue venue;

	@BeforeAll
	static void boot() {
		embedded = shared.venue();
		engine = embedded.engine();
		// Act as a named local user sub-principal of the venue, as Tau does.
		userDID = Identity.of("chatter").userDID(embedded.did());
		venue = embedded.clientAs(userDID);
	}

	private static AppConfig.Chat echoChat(String agentId) {
		return new AppConfig.Chat(agentId, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "Echo the user.");
	}

	@Test
	void theVenueSaysWhenAnAgentsModelMayNotUseTools() throws Exception {
		ChatSession fine = new ChatSession(venue, echoChat("bs-tools-fine"));
		assertNull(fine.setupWarnings(), "nothing said before the agent is set up");
		fine.ensureAgent();
		assertNull(ToolWarnings.in(fine.setupWarnings()), "a model that can use tools draws no such warning");

		// A model Ollama does not have cannot be confirmed to use tools, whether or not Ollama runs here.
		AppConfig.Chat chat = new AppConfig.Chat("bs-tools-unsure", AppConfig.DEFAULT_OPERATION,
			Providers.modelOp("ollama", "tau-no-such-model"), "Echo the user.");
		ChatSession made = new ChatSession(venue, chat);
		made.ensureAgent();
		assertNotNull(ToolWarnings.in(made.setupWarnings()), "said when the agent is created");
		assertEquals(made.createWarnings(), made.setupWarnings());
		AtomicReference<List<String>> heard = new AtomicReference<>();
		ChatSession again = new ChatSession(venue, chat).onSetupWarnings(heard::set);
		again.ensureAgent();
		assertNotNull(ToolWarnings.in(again.setupWarnings()), "and when it is updated");
		assertEquals(again.setupWarnings(), heard.get(), "which a listener hears");

		assertTrue(again.reconfigure(echoChat("bs-tools-unsure")), "applied at once: the agent is idle");
		assertNull(ToolWarnings.in(again.setupWarnings()), "and no longer once its model can");
		assertEquals(again.setupWarnings(), heard.get());
	}

	@Test
	void preparingTheAgentDoesNotCreateAConversationSession() throws Exception {
		ChatSession s = new ChatSession(venue, echoChat("bs-empty-home"));
		s.ensureAgent();

		assertNull(s.sessionId());
		assertTrue(SessionHistory.listSessions(venue, "bs-empty-home").isEmpty());
	}

	@Test
	void whoeverMakesAnAgentIsToldWhatCoviaWarnsOf() throws Exception {
		String owner = Identity.of("warned").userDID(embedded.did());
		Venue client = embedded.clientAs(owner);
		for (AgentTemplate template : AgentTemplate.values()) {
			ChatSession plain = new ChatSession(client, echoChat("plain-" + template.ordinal()))
				.pinning(template.skill()).withCaps(AgentPermissions.caps(template));
			plain.ensureAgent();
			assertEquals(List.of(), plain.createWarnings(), template + ": an ordinary setup warns of nothing");
		}

		client.invoke("v/ops/covia/write", Maps.of("path", "w/skills/work",
			"value", Maps.of("description", "How this user works."))).get(5, TimeUnit.SECONDS).future().get(5, TimeUnit.SECONDS);
		ChatSession shared = new ChatSession(client, echoChat("shared-name"));
		shared.ensureAgent();
		assertEquals(1, shared.createWarnings().size(), shared.createWarnings().toString());
		String warning = shared.createWarnings().get(0);
		assertTrue(warning.contains("w/skills/work") && warning.contains(TauSkillsAdapter.ROOT + "/work"), warning);

		ChatSession again = new ChatSession(client, echoChat("shared-name"));
		again.ensureAgent();
		assertEquals(List.of(), again.createWarnings(), "it was there already");
	}

	@Test
	void toolCallsMayRunAsLongAsDelegatedWork() throws Exception {
		String agentId = "bs-tool-budget";
		new ChatSession(venue, echoChat(agentId)).ensureAgent();

		// What the agent loop resolves from the stored configuration, by Covia's own rule.
		@SuppressWarnings("unchecked")
		AMap<AString, ACell> config = (AMap<AString, ACell>) RT.getIn(agentInfo(agentId), Fields.CONFIG);
		assertEquals(ChatSession.TOOL_CALL_TIMEOUT_MS, AbstractLLMAdapter.resolveToolCallTimeoutMs(config));
		assertTrue(ChatSession.TOOL_CALL_TIMEOUT_MS > AbstractLLMAdapter.DEFAULT_TOOL_CALL_TIMEOUT_MS,
			"longer than the agent loop's default");
	}

	@Test
	@SuppressWarnings("unchecked")
	void aNewAgentWaitsForASilentModelAsTheOwnerChose() throws Exception {
		String plain = "bs-silence-default", chosen = "bs-silence-chosen";
		new ChatSession(venue, echoChat(plain)).waitingForModel(null).ensureAgent();
		assertEquals(AbstractLLMAdapter.DEFAULT_LLM_TIMEOUT_MS, AbstractLLMAdapter.resolveLlmTimeoutMs(
			(AMap<AString, ACell>) RT.getIn(agentInfo(plain), Fields.CONFIG)));
		new ChatSession(venue, echoChat(chosen)).waitingForModel(600).ensureAgent();
		assertEquals(600_000, AbstractLLMAdapter.resolveLlmTimeoutMs(
			(AMap<AString, ACell>) RT.getIn(agentInfo(chosen), Fields.CONFIG)));
	}

	@Test
	void onDemandSkillsAreDiscoverableWithoutBeingPinned() throws Exception {
		String agentId = "bs-child-skills";
		ChatSession s = new ChatSession(venue, echoChat(agentId), "Tester");
		s.ensureAgent();

		ACell info = agentInfo(agentId);
		assertTrue(vectorContains(RT.getIn(info, Fields.CONFIG, "skillsets"),
			Strings.create(TauSkillsAdapter.ROOT)),
			"the curated Tau skillset is an on-demand source");
		assertTrue(vectorContains(RT.getIn(info, Fields.CONFIG, "tools"),
			Strings.create("v/ops/tau/report-skill-feedback")),
			"the narrow feedback channel is always available");
		assertTrue(vectorContains(RT.getIn(info, Fields.CONFIG, "tools"), Strings.create(ChatSession.INSPECT_OP)),
			"the bounded inspect is always available: the default pack has only read and list");
		AMap<AString, ACell> loads = configuredLoads(info);
		for (String skill : TauSkillsAdapter.SHIPPED) {
			assertFalse(loads.containsKey(Strings.create(skill)),
				"no shipped Tau skill is pinned by default: " + skill);
		}
		ACell appContext = RT.getIn(info, Fields.CONFIG, Fields.LOADS,
			Strings.create(ChatSession.CONTEXT_LOAD_KEY));
		assertNotNull(appContext, "the app context is a configured non-skill load");
		assertEquals(Strings.create(ChatSession.CONTEXT_OP), RT.getIn(appContext, "op"));
		assertEquals(Strings.create(AppConfig.ECHO_LLM_OPERATION),
			RT.getIn(appContext, "input", "modelOperation"));
		assertTrue(RT.getIn(appContext, "input", "userName") instanceof convex.core.data.AString);
	}

	@Test
	void writesTheAgentsNameToItsRecord() throws Exception {
		String agentId = "bs-named";
		new ChatSession(venue, echoChat(agentId)).named("My Helper").ensureAgent();

		assertEquals(Strings.create("My Helper"), RT.getIn(agentInfo(agentId), Fields.CONFIG, "name"));
		assertTrue(SessionHistory.listSessions(venue, agentId).isEmpty(), "creation opens no conversation");
	}

	@Test
	void memoryIsPinnedThroughAReadOnlyOperation() throws Exception {
		String agentId = "bs-memory-pin";
		new ChatSession(venue, echoChat(agentId)).ensureAgent();

		ACell context = RT.getIn(agentInfo(agentId), Fields.CONFIG, "context");
		assertTrue(context instanceof AVector<?> v && v.count() == 3, String.valueOf(context));
		// What the owner is like, shared by all their assistants, then this one's own, then the owner's MCP servers.
		AVector<ACell> pins = (AVector<ACell>) context;
		assertEquals(Strings.create(tau.connections.McpServersAdapter.LIST_OP), RT.getIn(pins.get(2), "op"));
		List<String> paths = new java.util.ArrayList<>();
		for (ACell pin : pins.subVector(0, 2)) {
			assertEquals(Strings.create(ChatSession.MEMORY_RECALL_OP), RT.getIn(pin, "op"));
			paths.add(String.valueOf(RT.getIn(pin, "input", "path")));
		}
		assertEquals(List.of(ChatSession.SHARED_MEMORY_PATH, ChatSession.MEMORY_PATH), paths);

		// Shared memory written by one assistant reaches another's assembled context.
		venue.invoke("v/ops/memory", Maps.of("path", ChatSession.SHARED_MEMORY_PATH, "command", "remember",
			"text", "Prefers British English")).get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		new ChatSession(venue, echoChat("bs-memory-other")).ensureAgent();
		ACell assembled = venue.invoke("v/ops/agent/context", Maps.of("agentId", "bs-memory-other"))
			.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertTrue(String.valueOf(assembled).contains("Prefers British English"), "the other assistant sees it");
		assertTrue(String.valueOf(assembled).contains(tau.connections.McpServersAdapter.ABOUT),
			"the MCP servers list is in the assembled context, run without refusing");

		// A context entry runs before every inference, and the venue admits only
		// an op declared readOnly there (covia#465): the read/write memory tool
		// is refused, so it must not be what the pin names.
		assertTrue(declaresReadOnly(ChatSession.MEMORY_RECALL_OP), "the pinned op is declared readOnly");
		assertFalse(declaresReadOnly("v/ops/memory"), "the memory tool is not");
	}

	@Test
	void anAgentMadeToSpecialiseStartsWithItsSkillPinnedAndKeepsIt() throws Exception {
		String agentId = "bs-researcher";
		String skill = TauSkillsAdapter.RESEARCH;
		new ChatSession(venue, echoChat(agentId)).pinning(skill).ensureAgent();
		ACell pin = RT.getIn(agentInfo(agentId), Fields.CONFIG, Fields.LOADS, skill);
		assertEquals(CVMBool.TRUE, RT.getIn(pin, "skill"), String.valueOf(pin));

		// Opened again later, as any chat is, the pin stays: it is the owner's.
		new ChatSession(venue, echoChat(agentId)).ensureAgent();
		assertNotNull(RT.getIn(agentInfo(agentId), Fields.CONFIG, Fields.LOADS, skill));
		assertNotNull(venue.invoke("v/ops/agent/context", Maps.of("agentId", agentId))
			.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the pinned skill loads");
	}

	private static boolean declaresReadOnly(String op) {
		Asset asset = engine.resolveAsset(Strings.create(op), engine.venueContext());
		assertNotNull(asset, "resolves on the venue: " + op);
		return CVMBool.TRUE.equals(RT.getIn(asset.meta(), Fields.OPERATION, Fields.READ_ONLY));
	}

	@Test
	void repliesAndKeepsTheSessionUntilReset() throws Exception {
		ChatSession s = new ChatSession(venue, echoChat("bs-echo"));
		assertNull(s.sessionId());

		ChatSession.Reply first = s.send("hello from tau");
		assertNotNull(first.sessionId());
		assertEquals(first.sessionId(), s.sessionId());
		assertTrue(first.text().contains("hello from tau"), first.text());

		ChatSession.Reply second = s.send("second message");
		assertEquals(first.sessionId(), second.sessionId(), "same conversation");

		s.reset();
		assertNull(s.sessionId());
		ChatSession.Reply third = s.send("third message");
		assertNotEquals(first.sessionId(), third.sessionId(), "new conversation");
	}

	@Test
	void followUpEntersTheVenueQueueWhileAReplyIsInFlight() throws Exception {
		String agentId = "bs-queued-follow-up";
		AppConfig.Chat chat = new AppConfig.Chat(agentId, "v/test/ops/taskcomplete",
			AppConfig.ECHO_LLM_OPERATION, "");
		ChatSession session = new ChatSession(venue, chat);
		session.ensureAgent();

		String gateName = "tau-queued-follow-up";
		try (TestAdapter.TestGate gate = TestAdapter.createGate(gateName)) {
			venue.invoke("v/ops/agent/update", Maps.of(
				Fields.AGENT_ID, agentId,
				Fields.CONFIG, Maps.of("testGate", gateName)))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

			AtomicReference<String> acceptedSession = new AtomicReference<>();
			CountDownLatch accepted = new CountDownLatch(1);
			CompletableFuture<ChatSession.Reply> first = CompletableFuture.supplyAsync(() -> {
				try {
					return session.send("first", sid -> {
						acceptedSession.set(sid);
						accepted.countDown();
					});
				} catch (Exception e) {
					throw new java.util.concurrent.CompletionException(e);
				}
			}, work -> Thread.ofVirtual().start(work));

			assertTrue(accepted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the venue accepts the chat before replying");
			assertTrue(gate.awaitEntered(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the first agent cycle is still in flight");
			String sid = acceptedSession.get();
			ChatSession.Delivery delivery = session.enqueue("follow-up", sid);
			assertEquals(sid, delivery.sessionId(), "the follow-up is routed to the active session");

			ACell record = SessionHistory.readAgentValue(venue, agentId);
			ACell pending = RT.getIn(record, "sessions", Blob.fromHex(sid), "pending");
			assertTrue(pending instanceof AVector<?> vector && vector.count() == 1,
				"only the follow-up is queued: the blocked cycle already took the first message");
			assertEquals(Strings.create("follow-up"), RT.getIn(((AVector<?>) pending).get(0), Fields.MESSAGE));

			gate.release();
			assertEquals(sid, first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).sessionId());
			venue.run("v/ops/agent/trigger", Maps.of(Fields.AGENT_ID, agentId, "force", false))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		}
	}

	@Test
	void stopWaitingDoesNotInterruptTheTurn() throws Exception {
		String agentId = "bs-cancel";
		AppConfig.Chat chat = new AppConfig.Chat(agentId, "v/test/ops/taskcomplete",
			AppConfig.ECHO_LLM_OPERATION, "");
		ChatSession session = new ChatSession(venue, chat);
		session.ensureAgent();
		assertFalse(session.stopWaiting(), "nothing in flight yet");

		String gateName = "tau-cancel";
		try (TestAdapter.TestGate gate = TestAdapter.createGate(gateName)) {
			venue.invoke("v/ops/agent/update", Maps.of(
				Fields.AGENT_ID, agentId,
				Fields.CONFIG, Maps.of("testGate", gateName)))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

			CountDownLatch accepted = new CountDownLatch(1);
			CompletableFuture<ChatSession.Reply> first = CompletableFuture.supplyAsync(() -> {
				try {
					return session.send("first", sid -> accepted.countDown());
				} catch (Exception e) {
					throw new java.util.concurrent.CompletionException(e);
				}
			}, work -> Thread.ofVirtual().start(work));
			assertTrue(accepted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the venue accepts the chat");
			assertTrue(gate.awaitEntered(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the turn is in flight");

			// The wait has no deadline of its own; the user ends it.
			assertTrue(session.stopWaiting(), "the wait is ended");
			ExecutionException stopped = assertThrows(ExecutionException.class,
				() -> first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
			assertTrue(stopped.getCause() instanceof CancellationException, String.valueOf(stopped.getCause()));
			String sid = session.sessionId();
			assertNotNull(sid, "the conversation is kept");
			assertFalse(session.stopWaiting(), "nothing left in flight");

			// The turn finishes, and the reply still lands in the session for the watcher to show.
			// The cycle's end is announced after its merge has written the reply.
			CountDownLatch cycleEnded = new CountDownLatch(1);
			try (AutoCloseable events = embedded.subscribeAgent(userDID, agentId, e -> {
					if (AgentEvents.CYCLE_END.equals(e.type())) cycleEnded.countDown();
				})) {
				gate.release();
				assertTrue(cycleEnded.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the turn finishes");
			}
			assertTrue(hasReplyInSession(agentId, sid), "the turn's reply reaches the session");
			assertEquals(sid, session.send("second").sessionId(), "the same conversation continues");
		}
	}

	/**
	 * The agent answers one conversation while a second one's message waits.
	 * Stopping the second takes its message out of the queue and leaves the
	 * first at work; stopping the first ends its turn. Neither suspends the
	 * agent, and both conversations go on.
	 */
	@Test
	void stopReplyStopsItsOwnConversationAlone() throws Exception {
		String agentId = "bs-stop-reply";
		AppConfig.Chat chat = new AppConfig.Chat(agentId, "v/test/ops/taskcomplete",
			AppConfig.ECHO_LLM_OPERATION, "");
		ChatSession working = new ChatSession(venue, chat);
		ChatSession queued = new ChatSession(venue, chat);
		working.ensureAgent();
		assertFalse(working.stopReply(), "nothing to stop yet");

		String gateName = "tau-stop-reply";
		try (TestAdapter.TestGate gate = TestAdapter.createGate(gateName)) {
			venue.invoke("v/ops/agent/update", Maps.of(
				Fields.AGENT_ID, agentId,
				Fields.CONFIG, Maps.of("testGate", gateName)))
				.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
			CompletableFuture<ChatSession.Reply> first = sending(working, "first");
			assertTrue(gate.awaitEntered(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the turn is in flight");
			CompletableFuture<ChatSession.Reply> second = sending(queued, "second");

			assertTrue(queued.stopReply());
			assertStopped(second);
			assertFalse(first.isDone(), "the other conversation's turn runs on");

			assertTrue(working.stopReply());
			assertStopped(first);

			gate.release();
			String sid = working.sessionId();
			assertEquals(sid, working.send("again").sessionId(), "the same conversation continues, its agent not suspended");
			assertFalse(hasReplyInSession(agentId, queued.sessionId()), "the stopped message is never answered");
		}
	}

	/** Sends {@code message}, returning once the venue has accepted it. */
	private static CompletableFuture<ChatSession.Reply> sending(ChatSession session, String message) throws Exception {
		CountDownLatch accepted = new CountDownLatch(1);
		CompletableFuture<ChatSession.Reply> reply = CompletableFuture.supplyAsync(() -> {
			try {
				return session.send(message, sid -> accepted.countDown());
			} catch (Exception e) {
				throw new java.util.concurrent.CompletionException(e);
			}
		}, work -> Thread.ofVirtual().start(work));
		assertTrue(accepted.await(TIMEOUT_SECONDS, TimeUnit.SECONDS), "the venue accepts the chat");
		return reply;
	}

	private static void assertStopped(CompletableFuture<ChatSession.Reply> reply) {
		ExecutionException e = assertThrows(ExecutionException.class, () -> reply.get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
		assertInstanceOf(ChatSession.StoppedException.class, e.getCause());
	}

	/**
	 * Whether the session's raw conversation has an assistant turn. Raw, not
	 * the projection: the test transition replies with a map, which the chat
	 * projection does not show as a message.
	 */
	private static boolean hasReplyInSession(String agentId, String sid) {
		return SessionHistory.rawTurns(venue, agentId, sid).stream().anyMatch(turn -> "assistant".equals(turn.role()));
	}

	@Test
	void resumeContinuesAnExistingSession() throws Exception {
		ChatSession first = new ChatSession(venue, echoChat("bs-resume"));
		String sid = first.send("opening line").sessionId();
		assertNotNull(sid);

		// A fresh session object (as on restart) that resumes the saved id.
		ChatSession resumed = new ChatSession(venue, echoChat("bs-resume"));
		resumed.resume(sid);
		assertEquals(sid, resumed.send("continued").sessionId(), "same conversation continues");
	}

	@Test
	void resumeFallsBackWhenSessionIsUnknown() throws Exception {
		ChatSession s = new ChatSession(venue, echoChat("bs-resume-bad"));
		s.resume("00000000000000000000000000000000"); // never minted
		try (var logs = tau.ExpectedLogs.warn(ChatSession.class,
			"Could not continue the previous conversation (Unknown sessionId: 00000000000000000000000000000000")) {
			ChatSession.Reply reply = s.send("hello");
			assertNotNull(reply.sessionId(), "falls back to a fresh session instead of failing");
		}
	}

	@Test
	void onlyAnUnknownSessionTriggersTheFallback() throws Exception {
		Job missing = Job.create(Maps.of(Fields.STATUS, Status.STARTED));
		missing.fail(AgentAdapter.UNKNOWN_SESSION_CODE, "This conversation has expired");
		assertTrue(ChatSession.isUnknownSession(new JobFailedException(missing)));
		assertTrue(ChatSession.isUnknownSession(new ExecutionException(new JobFailedException(missing))));
		assertFalse(ChatSession.isUnknownSession(new JobFailedException("Unknown sessionId: abc")));
		Job other = Job.create(Maps.of(Fields.STATUS, Status.STARTED));
		other.fail("other:unknown-session", "Unknown session: abc");
		assertFalse(ChatSession.isUnknownSession(new JobFailedException(other)));
		assertFalse(ChatSession.isUnknownSession(new RuntimeException("Secret ANTHROPIC_API_KEY not found")));
		assertFalse(ChatSession.isUnknownSession(new java.util.concurrent.TimeoutException("No reply")));
	}

	@Test
	void aModelFailureKeepsTheResumedSession() throws Exception {
		// A real session, then resume it on an agent whose model operation is broken.
		ChatSession good = new ChatSession(venue, echoChat("bs-keep"));
		String sid = good.send("opening line").sessionId();

		AppConfig.Chat broken = new AppConfig.Chat("bs-keep", AppConfig.DEFAULT_OPERATION,
			"v/ops/no/such/model", "Echo the user.");
		ChatSession s = new ChatSession(venue, broken);
		s.resume(sid);
		assertThrows(Exception.class, () -> s.send("hello"));
		// The failure was the model, not an unknown session: the id must stand,
		// so the next attempt continues this conversation rather than a fresh one.
		assertEquals(sid, s.sessionId(), "session id kept on a non-session failure");

		// The failed transition left the agent SUSPENDED (the venue refuses all
		// chat until agent:resume). Re-pointed at a working model, reconfigure
		// resumes it and the same session continues.
		assertTrue(s.reconfigure(echoChat("bs-keep")));
		assertEquals(sid, s.send("continued").sessionId());
	}

	@Test
	void aSuspendedAgentIsResumedOnTheNextSend() throws Exception {
		// Suspend it with a broken model, then fix the config behind the
		// session's back (as Settings does on a restart) and just send.
		AppConfig.Chat broken = new AppConfig.Chat("bs-susp", AppConfig.DEFAULT_OPERATION,
			"v/ops/no/such/model", "Echo the user.");
		assertThrows(Exception.class, () -> new ChatSession(venue, broken).send("boom"));

		ChatSession fixed = new ChatSession(venue, echoChat("bs-susp"));
		assertFalse(ChatSession.isSuspended(new RuntimeException("Agent 'x' is suspended: y; fix the cause")),
			"Covia's code says so, not the wording");
		assertNotNull(fixed.send("hello again").sessionId(), "resumed, not bricked");
	}

	@Test
	void anAgentStoppedOnPurposeStaysStopped() throws Exception {
		ChatSession s = new ChatSession(venue, echoChat("bs-stopped"));
		assertNotNull(s.send("hello").sessionId());
		job("v/ops/agent/suspend", Maps.of(Fields.AGENT_ID, "bs-stopped"));

		// Neither re-applying the configuration nor sending lifts it.
		new ChatSession(venue, echoChat("bs-stopped")).ensureAgent();
		assertThrows(ChatSession.SuspendedException.class, () -> s.send("still there?"));
		// It is named as the owner knows it: by the name on its record, when this chat was not given one.
		job("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "bs-stopped", Fields.CONFIG, Maps.of(Fields.NAME, "Scout")));
		assertTrue(assertThrows(ChatSession.SuspendedException.class, () -> s.send("and now?")).getMessage()
			.startsWith("Scout has been stopped on purpose"));
		ACell info = agentInfo("bs-stopped");
		assertEquals(Strings.create("SUSPENDED"), RT.getIn(info, Fields.STATUS), String.valueOf(info));

		job("v/ops/agent/resume", Maps.of(Fields.AGENT_ID, "bs-stopped"));
		assertNotNull(s.send("back").sessionId(), "whoever stopped it lets it run again");
	}

	@Test
	void theReadyHookRunsOnTheFirstSendAndAfterEachReconfiguration() throws Exception {
		java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
		ChatSession s = new ChatSession(venue, echoChat("bs-ready")).whenReady(runs::incrementAndGet);
		assertEquals(0, runs.get(), "binding submits nothing and runs nothing");
		s.send("one");
		s.send("two");
		assertEquals(1, runs.get());
		assertTrue(s.reconfigure(echoChat("bs-ready")));
		assertEquals(2, runs.get(), "what follows the agent's model hears of a new one");
	}

	@Test
	void aRenamedOwnersOldNameDoesNotComeBackWithANewConfiguration() throws Exception {
		ChatSession s = new ChatSession(venue, echoChat("bs-renamed"), "Bobby");
		s.send("one");
		s.ownerRenamed("Mike");
		assertTrue(s.reconfigure(echoChat("bs-renamed")));
		assertEquals("Mike", AgentSetup.contextInput(RT.ensureMap(RT.getIn(agentInfo("bs-renamed"), Fields.CONFIG, Fields.LOADS)))[1]);
	}

	@Test
	void ensureAgentIsIdempotentAcrossSessions() throws Exception {
		ChatSession a = new ChatSession(venue, echoChat("bs-shared"));
		a.ensureAgent();
		a.ensureAgent();
		// A second session for an agent that already exists takes the update path.
		ChatSession b = new ChatSession(venue, echoChat("bs-shared"));
		b.ensureAgent();
		assertNotNull(b.send("hi").sessionId());
	}

	@Test
	void namedAgentCanKeepItsStoredConfigurationWhenReopened() throws Exception {
		String agentId = "bs-custom-model";
		ChatSession created = new ChatSession(venue, echoChat(agentId), null, true);
		created.ensureAgent();

		AppConfig.Chat replacement = new AppConfig.Chat(agentId, AppConfig.DEFAULT_OPERATION,
			"v/ops/no/such/model", "This must not replace the stored prompt.");
		ChatSession reopened = new ChatSession(venue, replacement, null, false);
		ChatSession.Reply reply = reopened.send("still configured");
		assertTrue(reply.text().contains("still configured"), reply.text());
	}

	@Test
	void anUncataloguedModelRunsThroughItsProviderUntilOneIsChosenThatIs() throws Exception {
		String agentId = "bs-any-model";
		String typed = "google/gemini-3.6-flash";
		new ChatSession(venue, modelChat(agentId, Providers.modelOp("openrouter", typed))).ensureAgent();

		// What the agent loop resolves from the stored configuration, by Covia's own rule.
		@SuppressWarnings("unchecked")
		AMap<AString, ACell> config = (AMap<AString, ACell>) RT.getIn(agentInfo(agentId), Fields.CONFIG);
		Asset operation = engine.resolveAsset(Models.llmOperation(config, engine.config().getDefaultLlmOperation()), engine.venueContext());
		assertNotNull(operation, "the provider's own operation");
		assertEquals(Strings.create(typed), AbstractLLMAdapter.resolveModel(engine, operation,
			RT.ensureString(config.get(Strings.create("model"))), config, engine.venueContext()).modelId());

		// agent:update merges: choosing a catalogued model must clear the override.
		new ChatSession(venue, modelChat(agentId, "v/models/openrouter/anthropic/claude-sonnet-5")).ensureAgent();
		ACell updated = RT.getIn(agentInfo(agentId), Fields.CONFIG);
		assertEquals(Strings.create("v/models/openrouter/anthropic/claude-sonnet-5"), RT.getIn(updated, "llmOperation"));
		assertNull(RT.getIn(updated, "model"));
	}

	private static AppConfig.Chat modelChat(String agentId, String modelOp) {
		return new AppConfig.Chat(agentId, AppConfig.DEFAULT_OPERATION, modelOp, "Answer the user.");
	}

	@Test
	void rendersStringsVerbatimAndStructuresAsJson() {
		assertEquals("", ChatSession.render(null));
		assertEquals("plain text", ChatSession.render(Strings.create("plain text")));
		String json = ChatSession.render(Maps.of("answer", 42L));
		assertTrue(json.contains("\"answer\""), json);
		assertTrue(json.contains("42"), json);
	}

	// ---- the default persona on new and existing agents ----

	private static AppConfig.Chat promptChat(String agentId, String prompt) {
		return new AppConfig.Chat(agentId, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, prompt);
	}

	private static String storedPrompt(String agentId) throws Exception {
		return RT.ensureString(RT.getIn(agentInfo(agentId), Fields.CONFIG, "systemPrompt")).toString();
	}

	private static String earlier(String startsWith, String name) {
		return tau.model.Persona.earlierDefaults().stream().filter(e -> e.startsWith(startsWith)).findFirst().orElseThrow()
			.replace("{name}", name);
	}

	@Test
	void aNewAgentStartsWithTheCurrentDefault() throws Exception {
		String id = "bs-persona-new";
		new ChatSession(venue, promptChat(id, tau.model.Persona.main("Tau"))).named("Tau").ensureAgent();
		assertEquals(tau.model.Persona.main("Tau"), storedPrompt(id));
	}

	@Test
	void anEarlierDefaultNobodyEditedTakesTheCurrentOne() throws Exception {
		String id = "bs-persona-earlier";
		String old = earlier("You are {name}, a private personal AI assistant running on the user's own computer, powered", "Tau");
		new ChatSession(venue, promptChat(id, old)).named("Tau").ensureAgent();
		assertEquals(old, storedPrompt(id));
		new ChatSession(venue, promptChat(id, tau.model.Persona.main("Tau"))).named("Tau").ensureAgent();
		assertEquals(tau.model.Persona.main("Tau"), storedPrompt(id));

		// An agent left as configured (a named agent) still moves off an earlier default, and only its prompt.
		String other = "bs-persona-earlier-named";
		String oldGeneral = earlier("You are {name}, a private personal AI assistant running on the user's own computer. Be genuinely helpful, warm, practical", "Scout");
		new ChatSession(venue, promptChat(other, oldGeneral)).named("Scout").ensureAgent();
		new ChatSession(venue, promptChat(other, tau.model.Persona.agent("Scout")), null, false).named("Scout").ensureAgent();
		assertEquals(tau.model.Persona.agent("Scout"), storedPrompt(other));
		// Each new name after that too, since what Tau wrote is still what nobody edited.
		for (String name : List.of("Ann", "Leo")) {
			new ChatSession(venue, promptChat(other, tau.model.Persona.agent(name)), null, false).named(name).ensureAgent();
			assertEquals(tau.model.Persona.agent(name), storedPrompt(other));
		}
	}

	@Test
	void anOwnersOwnPromptIsNeverReplacedByADefault() throws Exception {
		String id = "bs-persona-owned";
		new ChatSession(venue, promptChat(id, tau.model.Persona.main("Tau"))).named("Tau").ensureAgent();
		String mine = "You are Tau. Answer in French, briefly.";
		job("v/ops/agent/update", Maps.of(Fields.AGENT_ID, id, Fields.CONFIG, Maps.of("systemPrompt", mine)));
		new ChatSession(venue, promptChat(id, tau.model.Persona.main("Tau"))).named("Tau").ensureAgent();
		assertEquals(mine, storedPrompt(id), "a session re-applying the default keeps the owner's edit");
		new ChatSession(venue, promptChat(id, tau.model.Persona.main("Tau")), null, false).named("Tau").ensureAgent();
		assertEquals(mine, storedPrompt(id));
		// A prompt chosen on purpose (config.json's own) still applies, as before.
		new ChatSession(venue, promptChat(id, "Echo the user.")).named("Tau").ensureAgent();
		assertEquals("Echo the user.", storedPrompt(id));
	}

	private static ACell agentInfo(String agentId) throws Exception {
		return job("v/ops/agent/info", Maps.of(Fields.AGENT_ID, agentId));
	}

	private static ACell job(String op, AMap<AString, ACell> input) throws Exception {
		return venue.invoke(op, input).get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	@SuppressWarnings("unchecked")
	private static AMap<AString, ACell> configuredLoads(ACell info) {
		return (AMap<AString, ACell>) RT.getIn(info, Fields.CONFIG, Fields.LOADS);
	}

	private static boolean vectorContains(ACell cell, ACell expected) {
		if (!(cell instanceof AVector<?> vector)) return false;
		for (long i = 0; i < vector.count(); i++) {
			if (expected.equals(vector.get(i))) return true;
		}
		return false;
	}
}
