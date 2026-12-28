package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.venue.RequestContext;
import tau.model.PrivateAgent;

/**
 * What Tau reads from an agent's timeline: the model of each call and what a
 * finished subgoal ran, for "Left this computer" ({@link Departures}) and for
 * whether a chat has used private data ({@link PrivateChats}).
 */
class TimelineTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	static final String OWNER = "did:web:example.test:u:test-owner";
	static final String OPUS = "v/models/anthropic/claude-opus-5-5", GET = "v/ops/http/get";

	static AMap<AString, ACell> m(Object... kv) {
		return Maps.of(kv);
	}

	/** An agent set to {@code model} today, with one chat, "s1", and {@code timeline}. */
	static ACell agent(String model, AVector<ACell> conversation, ACell... timeline) {
		return m("config", m("llmOperation", model), "timeline", Vectors.of(timeline),
			"sessions", m("s1", m("frames", Vectors.of(m("conversation", conversation)))));
	}

	/** A turn of chat "s1" that ran from {@code start} to {@code end}. */
	static AMap<AString, ACell> turn(long start, long end, ACell... modelCalls) {
		return m("sessionId", "s1", "start", start, "end", end, "inferences", Vectors.of(modelCalls));
	}

	/** A model call at {@code ts} whose reply asked for {@code asked}, of which the venue recorded {@code ran}. */
	static AMap<AString, ACell> modelCall(long ts, String op, AVector<ACell> asked, ACell... ran) {
		return m("ts", ts, "ms", 1L, "op", op, "reply", m("role", "assistant", "toolCalls", asked), "calls", Vectors.of(ran));
	}

	static AMap<AString, ACell> get(String id, String host) {
		return m("id", id, "name", "http_get", "arguments", m("url", "https://" + host + "/path?query"));
	}

	static AMap<AString, ACell> ran(String id, String name, String op, Object result) {
		AMap<AString, ACell> call = m("id", id, "name", name, "ms", 1L, "result", result);
		if (op != null) call = call.assoc(Strings.create("operation"), Strings.create(op));
		return String.valueOf(result).startsWith("Error:") ? call.assoc(Strings.create("isError"), CVMBool.TRUE) : call;
	}

	static List<String> left(ACell record) {
		return Departures.fromAgent("scout", record, Departures.Lookup.NONE).stream()
			.map(s -> s.time() + " " + s.destination()).toList();
	}

	static String model(String op) {
		return Departures.model(op, null, null).destination();
	}

	@Test
	void eachCallShowsTheModelItWentTo() {
		String now = "v/models/openai/gpt-5.6-terra";
		ACell record = agent(now, Vectors.of(
			m("role", "user", "content", "hello", "ts", 10L),
			m("role", "assistant", "source", "transition", "ts", 13L, "toolCalls", Vectors.of(get("c1", "one.example"))),
			m("role", "tool", "id", "c1", "name", "http_get", "content", "ok", "ts", 14L),
			m("role", "assistant", "source", "transition", "content", "done", "ts", 16L),
			// The next turn is still running, so only the chat has it
			m("role", "assistant", "source", "transition", "ts", 31L, "toolCalls", Vectors.of(get("c1", "two.example")))),
			turn(10, 17, modelCall(12, OPUS, Vectors.of(get("c1", "one.example")), ran("c1", "http_get", GET, "ok")),
				modelCall(15, "v/models/ollama/llama3", Vectors.empty())));
		assertTrue(PrivateAgent.localModel("v/models/ollama/llama3"), "this test's local model");
		assertEquals(List.of("12 " + model(OPUS), "13 one.example", "31 " + model(now), "31 " + Departures.UNKNOWN), left(record));
	}

	@Test
	void whatAFinishedSubgoalRanIsListed() {
		AMap<AString, ACell> inner = m("inferences", Vectors.of(modelCall(5, OPUS, Vectors.of(get("d", "deep.example")),
			ran("d", "http_get", GET, "ok"))));
		AMap<AString, ACell> outer = m("inferences", Vectors.of(modelCall(3, OPUS, Vectors.of(
			m("id", "s", "name", "subgoal", "arguments", m("description", "deeper")), get("h", "sub.example")),
			ran("s", "subgoal", null, m("status", "complete")).assoc(Strings.create("frame"), inner), ran("h", "http_get", GET, "ok"))));
		ACell record = agent("v/test/ops/llm", Vectors.of(
			m("role", "assistant", "source", "transition", "ts", 2L, "toolCalls", Vectors.of(m("id", "g", "name", "subgoal"))),
			m("role", "tool", "id", "g", "name", "subgoal", "structuredContent", m("status", "complete"), "ts", 8L)),
			turn(1, 9, modelCall(1, "v/test/ops/llm", Vectors.of(m("id", "g", "name", "subgoal", "arguments", m("description", "look"))),
				ran("g", "subgoal", null, m("status", "complete")).assoc(Strings.create("frame"), outer))));
		assertEquals(List.of("3 " + model(OPUS), "5 " + model(OPUS), "6 deep.example", "4 sub.example"), left(record));
	}

	@Test
	void aCallIsLeftOutOnlyWhenItsRecordShowsItSentNothing() {
		String refused = "Error: " + Departures.DENIED + ": requires invoke on " + GET;
		ACell record = agent("v/test/ops/llm", Vectors.empty(), turn(1, 9, modelCall(1, "v/test/ops/llm",
			Vectors.of(get("a", "refused.example"), get("b", "failed.example"), get("c", "twice.example"), get("c", "again.example"),
				// Wrapped once too often: the venue runs the one inside, by its address
				m("id", "w", "name", "invoke_tool", "arguments", m("input", m("name", GET, "input", m("url", "https://inner.example/")))),
				get("e", "stopped.example")),
			ran("a", "http_get", GET, refused), ran("b", "http_get", GET, "Error: connection reset"),
			ran("c", "http_get", GET, refused), ran("c", "http_get", GET, "ok"), ran("w", "invoke_tool", null, "ok"))));
		// The last has no record: the turn was stopped, and whether the call had started isn't told.
		assertEquals(List.of("2 failed.example", "2 again.example", "2 inner.example", "2 " + Departures.UNKNOWN), left(record));
	}

	@Test
	void aFailedModelCallIsListedUnlessItHadNoKey() {
		ACell record = agent(OPUS, Vectors.empty(), turn(1, 9,
			m("ts", 1L, "ms", 1L, "op", OPUS, "error", "API key not found for provider 'anthropic' at s/ANTHROPIC_API_KEY")),
			turn(11, 19, m("ts", 12L, "ms", 1L, "op", OPUS, "error", "Model provider 'anthropic' failed: API key not found for provider 'x'")));
		assertEquals(List.of("12 " + model(OPUS)), left(record));
	}

	@Test
	void theVenueSaysNoKeyInTheWordsRead() throws Exception {
		RequestContext owner = RequestContext.of(shared.venue().engine().getVenueState().users()
			.ensure(Identity.of("timeline-no-key").userDID(shared.venue().did())).getDID());
		run("v/ops/agent/create", m("agentId", "scout", "config", m("llmOperation", OPUS)), owner);
		assertThrows(Exception.class, () -> run("v/ops/agent/chat", m("agentId", "scout", "message", "hello"), owner));
		ACell record = shared.venue().agentRecord(owner.getUserDID().toString(), "scout");
		List<ACell> turns = new Timeline(record).entries();
		assertEquals(1, turns.size(), "the failed turn is in the timeline");
		assertNotNull(RT.getIn(Timeline.modelCalls(turns.get(0)).get(0), "error"));
		assertEquals(List.of(), left(record));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return shared.venue().engine().jobs().invokeInternal(op, input, ctx).get(30, TimeUnit.SECONDS);
	}

	@Test
	void aTurnIsReadFromTheChatOnlyWhenTheTimelineHasntItsModelCalls() {
		AVector<ACell> conversation = Vectors.of(
			m("role", "assistant", "source", "transition", "ts", 5L, "content", "before the venue kept model calls"),
			m("role", "assistant", "source", "transition", "ts", 21L, "content", "half a rep", "interrupted", true),
			m("role", "assistant", "source", "transition", "ts", 32L, "content", "of a turn a crash cut short"));
		ACell old = m("sessionId", "s1", "start", 1L, "end", 9L, "result", "before");
		ACell stopped = turn(11, 20, m("ts", 12L, "ms", 7L, "op", OPUS, "error", "Stopped")).assoc(Strings.create("cancelled"), CVMBool.TRUE);
		assertEquals(List.of("12 " + model(OPUS), "5 " + model(OPUS), "32 " + model(OPUS)), left(agent(OPUS, conversation, old, stopped)),
			"a stopped reply, kept just after its turn, is that turn's model call and not another");
	}

	@Test
	void aCopiedTimelineIsListedOnceForTheAgentThatHasTheChat() {
		ACell source = agent(OPUS, Vectors.empty(), turn(1, 9, modelCall(2, OPUS, Vectors.empty())),
			turn(11, 19, modelCall(12, OPUS, Vectors.empty())).assoc(Strings.create("sessionId"), Strings.create("deleted")));
		ACell copy = m("config", RT.getIn(source, "config"), "timeline", RT.getIn(source, "timeline"));
		Map<String, ACell> records = new LinkedHashMap<>();
		records.put("copy", copy);
		records.put("scout", source);
		List<Departures.Step> steps = Departures.fromAgents(records, Departures.Lookup.NONE);
		assertEquals(List.of(12L, 2L), steps.stream().map(Departures.Step::time).toList(), "a deleted chat's calls stay listed");
		assertEquals("scout", steps.get(1).agent());
	}

	/** Whether a chat whose one subgoal made {@code asked}, of which the venue recorded {@code ran}, counts as private. */
	private static boolean privateAfter(AVector<ACell> asked, ACell... ran) {
		return privateFrame(m("context", Vectors.empty(), "inferences", Vectors.of(modelCall(3, "v/test/ops/llm", asked, ran))));
	}

	/** As {@link #privateAfter}, by the timeline's {@code frame} of the subgoal. */
	private static boolean privateFrame(ACell frame) {
		ACell session = m("frames", Vectors.of(m("conversation", Vectors.of(
			m("role", "assistant", "source", "transition", "ts", 2L, "toolCalls", Vectors.of(m("id", "g", "name", "subgoal"))),
			m("role", "tool", "id", "g", "name", "subgoal", "structuredContent", m("status", "complete"), "ts", 8L)))));
		ACell record = m("timeline", Vectors.of(turn(1, 9, modelCall(1, "v/test/ops/llm",
			Vectors.of(m("id", "g", "name", "subgoal", "arguments", m("description", "look"))),
			ran("g", "subgoal", null, m("status", "complete")).assoc(Strings.create("frame"), frame)))));
		PrivateChats chats = new PrivateChats(shared.venue().engine());
		try {
			Timeline timeline = new Timeline(record);
			return chats.transcriptPrivate(OWNER, session, turn -> timeline.entryOf("s1", turn));
		} finally {
			chats.close();
		}
	}

	@Test
	void aSubgoalIsClearedOnlyByTheVenuesOwnRecordOfEveryCall() {
		AMap<AString, ACell> fetch = m("id", "f", "name", "tau_fetch", "arguments", m("url", "https://example.org/"));
		assertFalse(privateAfter(Vectors.empty()), "it called nothing");
		assertFalse(privateAfter(Vectors.of(fetch), ran("f", "tau_fetch", WebGateway.FETCH_OP, "a page")), "a public page");
		assertTrue(privateAfter(Vectors.of(fetch)), "no record of the call");
		assertTrue(privateAfter(Vectors.of(fetch), ran("f", "tau_fetch", null, "a page")), "the record names no operation");
		assertTrue(privateAfter(Vectors.of(fetch), ran("f", "tau_fetch", "v/ops/covia/read", "a page")), "its name isn't what it ran");

		AMap<AString, ACell> parsed = m("id", "p", "name", "json_parse", "arguments", "not an object");
		assertTrue(privateAfter(Vectors.of(parsed), ran("p", "json_parse", "v/ops/json/parse", "x")), "what it was given can't be read");
		AMap<AString, ACell> load = m("id", "l", "name", "context_load", "arguments", m("path", "w/notes/plan"));
		assertTrue(privateAfter(Vectors.of(load), ran("l", "context_load", null, "loaded")), "a private path kept in view");
		AMap<AString, ACell> skill = m("id", "k", "name", "skill_load", "arguments", m("name", "research"));
		assertFalse(privateAfter(Vectors.of(skill), ran("k", "skill_load", null, "loaded")), "the harness's own step");

		assertTrue(privateFrame(m("status", "complete")), "a record of a shape Tau doesn't know");
		AVector<ACell> none = Vectors.empty();
		ACell delivered = m("role", "tool", "name", "loaded_context", "structuredContent", m("w/notes/plan", m("content", "the plan")));
		assertTrue(privateFrame(m("context", Vectors.of(delivered), "inferences", none)), "shown the owner's notes at its start");
		ACell outcome = m("role", "tool", "name", "tool_call_outcome", "structuredContent", m("output", "from elsewhere"));
		assertTrue(privateFrame(m("inferences", Vectors.of(modelCall(3, "v/test/ops/llm", none).assoc(Strings.create("sent"), Vectors.of(outcome))))));
	}
}
