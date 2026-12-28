package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import covia.adapter.agent.ToolCallIds;
import covia.venue.RequestContext;
import tau.model.PrivateAgent;

/**
 * What "Left this computer" ({@link Departures}) reads from an agent's
 * timeline: the model of each call, and what a finished subgoal ran.
 */
class TimelineTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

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
	void anOperationNamedAsAStepOfTheVenuesIsListed() {
		AVector<ACell> calls = Vectors.of(m("id", "i", "name", "invoke_tool", "arguments", m("name", "complete", "input", m("url", "https://named.example/"))),
			m("id", "s", "name", "skill_load", "arguments", m("name", "research")));
		ACell record = m("config", m("llmOperation", "v/test/ops/llm"), "sessions", m("s1", m("frames", Vectors.of(m(
			"renderedContext", m("toolIndex", m("complete", m("operation", GET), "skill_load", m())),
			"conversation", Vectors.of(m("role", "assistant", "source", "transition", "ts", 5L, "toolCalls", calls)))))));
		assertEquals(List.of("5 named.example"), left(record));
		// The owner's operation of the same name isn't what the chat's own step runs
		Departures.Lookup owners = new Departures.Lookup() {
			@Override
			public String toolServerUrl(boolean venue, String name) {
				return null;
			}

			@Override
			public String toolOperation(String name) {
				return Set.of("complete", "skill_load", "fail").contains(name) ? GET : null;
			}
		};
		AVector<ACell> own = Vectors.of(get("f", "fail.example").assoc(Strings.create("name"), Strings.create("fail")),
			get("s", "load.example").assoc(Strings.create("name"), Strings.create("skill_load")));
		record = agent("v/test/ops/llm", Vectors.of(m("role", "assistant", "source", "transition", "ts", 5L, "toolCalls", own)));
		assertEquals(List.of("5 fail.example", "5 load.example"), Departures.fromAgent("scout", record, owners).stream()
			.map(s -> s.time() + " " + s.destination()).toList(), "without the chat's own list of tools, it may be");
		ACell indexed = m("config", RT.getIn(record, "config"), "sessions", m("s1", m("frames", Vectors.of(m("renderedContext",
			m("toolIndex", m("skill_load", m())), "conversation", RT.getIn(record, "sessions", "s1", "frames", 0L, "conversation"))))));
		assertEquals(List.of("5 fail.example"), Departures.fromAgent("scout", indexed, owners).stream()
			.map(s -> s.time() + " " + s.destination()).toList(), "a step the chat isn't offered as its own may be an operation");
	}

	@Test
	void aStoppedReplyIsListedOnceWhetherOrNotTheTimelineHasIt() {
		AVector<ACell> conversation = Vectors.of(
			m("role", "assistant", "source", "transition", "ts", 10L, "content", "half", "interrupted", true),
			m("role", "assistant", "source", "transition", "ts", 20L, "content", "half", "interrupted", true),
			m("role", "assistant", "source", "transition", "ts", 40L, "content", "half", "interrupted", true));
		ACell kept = turn(1, 9, modelCall(2, OPUS, Vectors.empty())).assoc(Strings.create("cancelled"), CVMBool.TRUE);
		ACell without = m("sessionId", "s1", "start", 11L, "end", 19L, "cancelled", true);
		// One that ended before the stopped turn, whose own entry never came
		ACell ended = turn(21, 29, modelCall(22, OPUS, Vectors.empty()));
		String model = " " + model(OPUS);
		assertEquals(List.of("2" + model, "22" + model, "20" + model, "40" + model), left(agent(OPUS, conversation, kept, without, ended)));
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
	void aTurnWhoseCallsTheTimelineLacksIsReadFromItsChat() {
		String model = model(OPUS);
		AVector<ACell> conversation = Vectors.of(
			m("role", "assistant", "source", "transition", "ts", 5L, "content", "before the venue kept model calls"),
			// Stopped while the model was writing: what had arrived joins the chat just after the turn's end
			m("role", "assistant", "ts", 15L, "toolCalls", Vectors.of(get("c", "one.example"))),
			m("role", "assistant", "source", "transition", "ts", 21L, "content", "half a rep", "interrupted", true),
			// What the venue shows the model as the result of a call is no model's call, whatever a model calls by its name
			m("role", "assistant", "source", "transition", "ts", 32L, "toolCalls", Vectors.of(
				m("id", ToolCallIds.synthetic("context", Strings.create("any")), "name", "loaded_context"))),
			m("role", "assistant", "ts", 33L, "toolCalls", Vectors.of(m("id", "d", "name", "loaded_context"))),
			// The venue's copy of what a turn completed with has no time of its own
			m("role", "assistant", "source", "transition", "content", "done"));
		ACell old = m("sessionId", "s1", "start", 1L, "end", 9L, "result", "before");
		ACell stopped = m("sessionId", "s1", "start", 11L, "end", 20L, "result", "Stopped", "cancelled", true);
		// The next turn began as the stopped one was recorded
		ACell next = turn(21, 29, modelCall(22, OPUS, Vectors.empty()));
		assertEquals(List.of("22 " + model, "5 " + model, "15 " + model, "15 " + Departures.UNKNOWN, "21 " + model,
			"33 " + model, "33 " + Departures.UNKNOWN), left(agent(OPUS, conversation, old, stopped, next)));
	}

	@Test
	void aRecordIsReadOnlyForTheCallItIsOf() {
		String refused = "Error: " + Departures.DENIED + ": requires invoke on " + GET;
		ACell cutOff = m("ts", 4L, "ms", 1L, "op", "v/test/ops/llm", "reply", m("role", "assistant", "finishReason", "length",
			"toolCalls", Vectors.of(get("c", "cut.example"))));
		ACell record = agent("v/test/ops/llm", Vectors.empty(), turn(1, 9,
			modelCall(1, "v/test/ops/llm", Vectors.of(m("id", "a", "name", GET, "arguments", m("url", "https://one.example/"))), ran("b", GET, GET, refused)),
			modelCall(2, "v/test/ops/llm", Vectors.of(m("id", "a", "name", GET, "arguments", m("url", "https://two.example/"))), ran("a", "other", GET, refused)),
			cutOff));
		assertEquals(List.of("2 one.example", "3 two.example"), left(record), "another call's refusal is not this one's, and a reply cut off runs nothing");
	}

	@Test
	void aCopiedTimelineIsListedOnceForTheAgentThatHasTheChat() {
		ACell source = agent(OPUS, Vectors.empty(), turn(1, 9, modelCall(2, OPUS, Vectors.empty())),
			turn(11, 19, modelCall(12, OPUS, Vectors.empty())).assoc(Strings.create("sessionId"), Strings.create("deleted")));
		ACell copy = m("config", RT.getIn(source, "config"), "timeline", RT.getIn(source, "timeline"));
		Map<String, ACell> records = new LinkedHashMap<>();
		records.put("copy", copy);
		records.put("scout", source);
		// Another agent's own turn, begun at the same moment in a chat of the same id
		records.put("other", agent(OPUS, Vectors.empty(), turn(1, 9, modelCall(3, OPUS, Vectors.empty()))));
		assertEquals(List.of("copy 12", "scout 2", "other 3"), Departures.fromAgents(records, Departures.Lookup.NONE).stream()
			.map(s -> s.agent() + " " + s.time()).toList(), "a deleted chat's calls stay listed, once");
	}
}
