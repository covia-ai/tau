package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Vectors;
import covia.adapter.agent.GoalTreeContext;

/**
 * while a subgoal runs, its calls are in its own frame (frames[1..]),
 * not the root. PrivateChats.conversation joins every frame; the Record's
 * Departures.conversation read only frames[0].
 */
class SubgoalFramesTest {

	static AMap<AString, ACell> m(Object... kv) {
		return Maps.of(kv);
	}

	@Test
	void aRunningSubgoalsCallsAreInTheRecord() {
		AMap<AString, ACell> root = GoalTreeContext.appendTurns(GoalTreeContext.createFrame("chat"), Vectors.of(
			m("role", "user", "content", "research this", "source", "chat", "ts", 1L),
			m("role", "assistant", "source", "transition", "ts", 2L, "toolCalls", Vectors.of(m("id", "g1", "name", "subgoal",
				"arguments", m("description", "look it up"))))));
		AMap<AString, ACell> child = GoalTreeContext.appendTurns(GoalTreeContext.createFrame("look it up"), Vectors.of(
			m("role", "assistant", "ts", 3L, "toolCalls", Vectors.of(m("id", "h1", "name", "v/ops/http/get",
				"arguments", m("url", "https://api.example.com/q")))),
			m("role", "tool", "id", "h1", "name", "v/ops/http/get", "structuredContent", m("status", 200L), "ts", 4L)))
			.assoc(convex.core.data.Strings.create("callId"), convex.core.data.Strings.create("g1"));
		ACell record = m("config", m("llmOperation", "v/test/ops/llm"),
			"sessions", m("s1", m("frames", Vectors.of(root, child))));
		List<String> hosts = Departures.fromAgent("scout", record, Departures.Lookup.NONE).stream()
			.map(Departures.Step::destination).toList();
		assertEquals(List.of("api.example.com"), hosts, "the subgoal's web call, as PrivateChats already sees it");
	}
}
