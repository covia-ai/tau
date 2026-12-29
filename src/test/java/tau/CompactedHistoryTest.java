package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.adapter.agent.GoalTreeContext;

/**
 * a compacted stretch of a chat is a segment ({@code summary},
 * {@code turns}, {@code items}) with no role. Whatever the chat did before
 * compaction must still count after it: a private read keeps the chat
 * private across a restart, a call that left stays in the Record, and the
 * latest user turn is still found when it was archived mid-turn. Fixtures are
 * built with Covia's own {@link GoalTreeContext} so the jar decides the shape.
 */
class CompactedHistoryTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	static PrivateChats chats;
	static final String OWNER = "did:web:example.test:u:test-owner";

	@BeforeAll
	static void start() {
		chats = new PrivateChats(shared.venue().engine());
	}

	@AfterAll
	static void stop() {
		if (chats != null) chats.close();
	}

	static AMap<AString, ACell> m(Object... kv) {
		return Maps.of(kv);
	}

	/** A chat that read a vault file and then called a web API, as Covia keeps the turns. */
	static AVector<ACell> privateThenOutbound() {
		return Vectors.of(
			m("role", "user", "content", "read my memo then check the API", "caller", OWNER, "source", "chat", "ts", 1L),
			m("role", "assistant", "source", "transition", "ts", 2L, "toolCalls", Vectors.of(m("id", "r1", "name", "invoke_tool",
				"arguments", m("name", "v/ops/vault/read", "input", m("path", "vault/memo.txt"))))),
			m("role", "tool", "id", "r1", "name", "invoke_tool", "content", "the memo", "ts", 3L),
			m("role", "assistant", "source", "transition", "ts", 4L, "toolCalls", Vectors.of(m("id", "f1", "name", "invoke_tool",
				"arguments", m("name", "v/ops/http/get", "input", m("url", "https://api.example.com/v1/x"))))),
			m("role", "tool", "id", "f1", "name", "invoke_tool", "structuredContent", m("status", 200L), "ts", 5L),
			m("role", "assistant", "source", "transition", "content", "done", "ts", 6L));
	}

	static AVector<ACell> afterwards() {
		return Vectors.of(m("role", "user", "content", "now something else", "caller", OWNER, "source", "chat", "ts", 10L));
	}

	@SuppressWarnings("unchecked")
	static AMap<AString, ACell> legacyFrame(AVector<ACell> turns) {
		return (AMap<AString, ACell>) (AMap<?, ?>) m("description", "chat", "conversation", turns);
	}

	static AMap<AString, ACell> historyFrame(AVector<ACell> turns) {
		return GoalTreeContext.appendTurns(GoalTreeContext.createFrame("chat"), turns);
	}

	static ACell session(AMap<AString, ACell> root) {
		return m("frames", Vectors.of(root));
	}

	/** Each storage form, compacted once, and the history form compacted twice, and once keeping the exchange that did it all. */
	static List<ACell> compactedSessions() {
		AMap<AString, ACell> legacy = GoalTreeContext.appendTurns(
			GoalTreeContext.compactFrame(legacyFrame(privateThenOutbound()), "summary one"), afterwards());
		AMap<AString, ACell> history = GoalTreeContext.appendTurns(
			GoalTreeContext.compactFrame(historyFrame(privateThenOutbound()), "summary one"), afterwards());
		AMap<AString, ACell> twice = GoalTreeContext.appendTurns(GoalTreeContext.compactFrame(history, "summary two"),
			Vectors.of(m("role", "user", "content", "third stretch", "caller", OWNER, "source", "chat", "ts", 20L)));
		AVector<ACell> earlier = Vectors.of(m("role", "user", "content", "hello", "caller", OWNER, "source", "chat", "ts", 0L),
			m("role", "assistant", "source", "transition", "content", "hello", "ts", 0L));
		GoalTreeContext.Compaction kept = GoalTreeContext.compact(historyFrame(earlier.concat(privateThenOutbound())), "summary", null, 1);
		assertEquals(1, kept.kept(), "the last exchange is kept");
		return List.of(session(legacy), session(history), session(twice), session(GoalTreeContext.appendTurns(kept.frame(), afterwards())));
	}

	@Test
	void aPrivateReadKeepsTheChatPrivateAfterCompaction() {
		assertTrue(chats.transcriptPrivate(OWNER, session(historyFrame(privateThenOutbound()))),
			"before compaction the vault read counts");
		String[] form = { "legacy, once", "history, once", "history, twice", "history, keeping one exchange" };
		List<ACell> sessions = compactedSessions();
		for (int i = 0; i < sessions.size(); i++) {
			assertTrue(chats.transcriptPrivate(OWNER, sessions.get(i)),
				"after compaction (" + form[i] + ") the vault read must still count, as the conversation is kept");
		}
	}

	@Test
	void aCompactedCallThatLeftStaysInTheRecord() {
		ACell config = m("llmOperation", "v/test/ops/llm");
		String[] form = { "legacy, once", "history, once", "history, twice", "history, keeping one exchange" };
		List<ACell> sessions = compactedSessions();
		for (int i = 0; i < sessions.size(); i++) {
			ACell record = m("config", config, "sessions", m("s1", sessions.get(i)));
			List<String> hosts = Departures.fromAgent("scout", record, Departures.Lookup.NONE).stream()
				.map(Departures.Step::destination).toList();
			assertEquals(1, hosts.stream().filter("api.example.com"::equals).count(),
				"compacted (" + form[i] + "): the web call is in Left this computer once: " + hosts);
		}
	}

	@Test
	void theLatestUserTurnIsFoundWhenCompactionArchivedIt() {
		// Work handed over as a request, then compacted mid-turn: the request is now inside the segment.
		AVector<ACell> turns = Vectors.of(
			m("role", "user", "content", "do the thing", "caller", OWNER + ":g:helper", "source", "request", "ts", 1L),
			m("role", "assistant", "source", "transition", "content", "working", "ts", 2L));
		AMap<AString, ACell> frame = GoalTreeContext.compactFrame(historyFrame(turns), "summary");
		assertTrue(PrivateChats.unattended(OWNER, session(frame)));
		// The venue's own note to the agent is nobody's message
		ACell note = m("role", "user", "content", "Get job results.", "source", "transition", "ts", 3L);
		assertTrue(PrivateChats.unattended(OWNER, session(GoalTreeContext.appendTurns(frame, Vectors.of(note)))));
		AVector<ACell> typed = afterwards().conj(note);
		assertFalse(PrivateChats.unattended(OWNER, session(GoalTreeContext.appendTurns(frame, typed))));
		// Nor is the goal of a subgoal it runs
		AMap<AString, ACell> subgoal = historyFrame(Vectors.of(m("role", "user", "content", "look it up", "ts", 4L)));
		assertTrue(PrivateChats.unattended(OWNER, m("frames", Vectors.of(frame, subgoal))));
	}

	@Test
	void aTurnIsReadOnceHoweverOftenACompactionRepeatsIt() {
		// Of an answer, what its provider kept for itself is not repeated
		AVector<ACell> turns = privateThenOutbound().concat(Vectors.of(
			m("role", "user", "content", "hello", "caller", OWNER, "source", "chat", "ts", 7L),
			m("role", "assistant", "source", "transition", "content", "hello", "providerState", m("id", "p1"), "ts", 8L)));
		AMap<AString, ACell> once = GoalTreeContext.compact(historyFrame(turns), "one", null, 1).frame();
		assertEquals(turns, PrivateChats.conversation(session(once)));
		for (int keep = 1; keep <= 2; keep++) {
			AMap<AString, ACell> twice = GoalTreeContext.compact(GoalTreeContext.appendTurns(once, afterwards()), "two", null, keep).frame();
			assertEquals(turns.concat(afterwards()), PrivateChats.conversation(session(twice)), "keeping " + keep);
		}
	}

	@Test
	void aTurnThatOnlySaysItIsARepeatIsRead() {
		// A reply can carry keys of its model's own
		ACell reply = m("role", "assistant", "source", "transition", "ts", 2L, "repeatOf", 0L, "toolCalls", Vectors.of(
			m("id", "r1", "name", "invoke_tool", "arguments", m("name", "v/ops/covia/read", "input", m("path", "w/notes/plan")))));
		ACell session = session(historyFrame(Vectors.of(m("role", "user", "content", "hello", "caller", OWNER, "source", "chat", "ts", 1L), reply)));
		assertEquals(2, PrivateChats.conversation(session).count());
		assertTrue(chats.transcriptPrivate(OWNER, session));
	}

	@Test
	void aFinishedSubgoalCountsAsPrivate() {
		// Covia keeps only {status, result} of a finished subgoal; what it ran is no longer in any frame.
		AMap<AString, ACell> root = GoalTreeContext.appendTurns(GoalTreeContext.createFrame("chat"), Vectors.of(
			m("role", "user", "content", "research this", "caller", OWNER, "source", "chat", "ts", 1L),
			m("role", "assistant", "source", "transition", "ts", 2L, "toolCalls", Vectors.of(m("id", "g1", "name", "subgoal",
				"arguments", m("description", "look it up")))),
			m("role", "tool", "id", "g1", "name", "subgoal", "structuredContent", m("status", "complete", "result", "found it"),
				"ts", 3L)));
		assertTrue(chats.transcriptPrivate(OWNER, m("frames", Vectors.of(root))),
			"what the finished subgoal read can't be seen, so the chat counts as private");
		AMap<AString, ACell> asked = GoalTreeContext.appendTurns(GoalTreeContext.createFrame("chat"), Vectors.of(
			m("role", "user", "content", "hello", "caller", OWNER, "source", "chat", "ts", 1L)));
		assertFalse(chats.transcriptPrivate(OWNER, m("frames", Vectors.of(asked))), "a plain chat stays clean");
	}
}
