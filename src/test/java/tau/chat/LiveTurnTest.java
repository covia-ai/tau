package tau.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import covia.venue.AgentEvents;

/**
 * The turn in flight, built from the venue's live agent events exactly as
 * {@code AgentEvents} emits them (AGENT_LOOP.md §2.6): the steps it yields
 * are the ones the stored turn projects to afterwards.
 */
class LiveTurnTest {

	@SuppressWarnings("unchecked")
	private static AgentEvents.Event event(String type, ACell data) {
		return new AgentEvents.Event(Strings.create("did:key:owner"), Strings.create("Tau"),
			1, 0, Strings.create(type), (AMap<AString, ACell>) data);
	}

	@Test
	void aChatThatJoinsATurnSeesWhatItIsDoingAndSinceWhen() {
		java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong();
		LiveTurn t = new LiveTurn(() -> now.get() * 1_000_000);
		t.apply(event("tool:start", Maps.of("id", "c1", "name", "covia_read")), "Read a value");
		now.set(5_000);

		LiveTurn joined = t.joined(0);
		assertEquals("Read a value…", joined.status());
		assertEquals(5_000, joined.longestRunning().millis());
		assertEquals(t.begunAt(), joined.begunAt());
		assertFalse(joined.apply(event("tool:result", Maps.of("id", "c1", "name", "covia_read")), null));
		assertNull(joined.activity(), "the record shows the steps from before");
		assertNull(joined.longestRunning());

		joined.apply(event("inference:start", Maps.empty()), null);
		now.set(9_000);
		assertEquals(4_000, joined.joined(1).silentMillis());
		assertFalse(joined.joined(1).apply(event("inference:progress", Maps.of("content", "Hi")), null), "already in it");
		joined.apply(event("inference:progress", Maps.of("content", "Hi")), null);
		assertEquals("Hi", joined.joined(1).reply());
	}

	@Test
	void narrationAndToolCallsBecomeTheTurnsSteps() {
		LiveTurn t = new LiveTurn();
		assertEquals(LiveTurn.PREPARING, t.status());
		assertNull(t.activity(), "no steps before the first event");

		assertTrue(t.accepted());
		assertEquals(LiveTurn.WORKING, t.status());
		assertTrue(t.apply(event("inference:start", Maps.empty()), null));
		assertEquals(LiveTurn.THINKING, t.status());
		assertFalse(t.accepted(), "acceptance no longer has anything to say once the model is at work");

		// The model narrates and asks for a tool: the narration is a step and the status.
		assertTrue(t.apply(event("inference:end", Maps.of(
			"content", "Let me look at your notes.",
			"toolCalls", Vectors.of(Maps.of("id", "c1", "name", "covia_read")))), null));
		assertEquals("Let me look at your notes.", t.status());

		ACell input = Maps.of("path", "w/notes");
		assertTrue(t.apply(event("tool:start", Maps.of(
			"id", "c1", "name", "covia_read", "detail", Maps.of("input", input))), "Read a value"));
		assertEquals("Read a value…", t.status(), "the display name is the status; the step keeps the tool's name");
		SessionHistory.Step running = t.activity().steps().get(1);
		assertTrue(running.tool());
		assertEquals("covia_read", running.title());
		assertNull(running.detail(), "no result yet: the step is running");
		assertEquals(SessionHistory.renderContent(input), running.call());

		assertTrue(t.apply(event("tool:result", Maps.of(
			"id", "c1", "name", "covia_read", "ms", 12L, "detail", Maps.of("result", "hello"))), null));
		assertEquals(new SessionHistory.Activity(List.of(
			new SessionHistory.Step(false, "", "Let me look at your notes.", false, null),
			new SessionHistory.Step(true, "covia_read", "hello", false, SessionHistory.renderContent(input)))),
			t.activity());
		assertEquals("Read a value…", t.status(), "a result does not change the status line");

		// The final reply asks for no tool: it is the answer, not a step.
		assertTrue(t.apply(event("inference:end", Maps.of("content", "Here they are.")), null));
		assertEquals("Here they are.", t.reply());
		assertFalse(t.interrupted());
		assertEquals(2, t.activity().steps().size());
	}

	@Test
	void theReplyShowsAsItIsWrittenAndIsInterruptedWhenItBreaksOff() {
		LiveTurn t = new LiveTurn();
		t.apply(event("inference:start", Maps.empty()), null);
		assertFalse(t.apply(event("inference:progress", Maps.empty()), null), "thinking the provider doesn't show");
		assertNull(t.reply());

		assertTrue(t.apply(event("inference:progress", Maps.of("content", "Let me")), null));
		assertEquals(LiveTurn.WRITING, t.status());
		assertTrue(t.apply(event("inference:progress", Maps.of("content", "Let me look")), null));
		assertEquals("Let me look", t.reply(), "each event's text replaces the last");
		assertFalse(t.apply(event("inference:progress", Maps.of("content", "Let me look")), null));

		// Words said on the way to a tool call are a step once the call is known.
		t.apply(event("inference:end", Maps.of("content", "Let me look.",
			"toolCalls", Vectors.of(Maps.of("id", "c1", "name", "covia_read")))), null);
		assertNull(t.reply());
		assertEquals(1, t.activity().steps().size());

		t.apply(event("inference:start", Maps.empty()), null);
		t.apply(event("inference:progress", Maps.of("content", "a goal of its own", "depth", 1L)), null);
		assertNull(t.reply(), "a goal's own text is not the reply");
		t.apply(event("inference:progress", Maps.of("content", "The answer")), null);
		assertTrue(t.apply(event("inference:end", Maps.of("content", "The answer is", "error", "lost")), null));
		assertTrue(t.interrupted());
		assertEquals("The answer is", t.reply());

		assertTrue(t.apply(event("inference:start", Maps.empty()), null), "another call starts afresh");
		assertFalse(t.interrupted());
		assertNull(t.reply());
		t.apply(event("inference:end", Maps.of("error", "refused")), null);
		assertFalse(t.interrupted(), "nothing had arrived");
	}

	@Test
	void aSilentModelIsTimedFromWhatItLastSent() {
		java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong();
		LiveTurn t = new LiveTurn(() -> now.get() * 1_000_000);
		now.set(5_000);
		assertEquals(0, t.silentMillis(), "no model has been asked");
		t.apply(event("inference:start", Maps.empty()), null);
		now.set(45_000);
		assertEquals(40_000, t.silentMillis());
		t.apply(event("inference:progress", Maps.empty()), null);
		assertEquals(0, t.silentMillis(), "any sign of life counts");
		now.set(50_000);
		assertEquals(5_000, t.silentMillis());
		t.apply(event("inference:end", Maps.of("content", "done")), null);
		assertEquals(0, t.silentMillis());
	}

	@Test
	void aFailedToolIsMarkedAndAResultWithoutAStartStillShows() {
		LiveTurn t = new LiveTurn();
		ACell structured = Maps.of("count", 3L);
		assertTrue(t.apply(event("tool:start", Maps.of("id", "c2", "name", "http_get", "detail", Maps.empty())), null));
		assertEquals("http get…", t.status(), "without a display name the tool's name is spaced");
		assertTrue(t.apply(event("tool:result", Maps.of(
			"id", "c2", "name", "http_get", "isError", true, "detail", Maps.of("result", "Error: refused"))), null));
		assertTrue(t.apply(event("tool:result", Maps.of(
			"id", "c9", "name", "covia_list", "detail", Maps.of("result", structured))), null));

		assertEquals(List.of(
			new SessionHistory.Step(true, "http_get", "Error: refused", true, null),
			new SessionHistory.Step(true, "covia_list", SessionHistory.renderContent(structured), false, null)),
			t.activity().steps());
	}

	/** The venue's own context delivery is kept as a step from Home, live as in history. */
	@Test
	void aVenueDeliveryIsAStepFromHome() {
		LiveTurn t = new LiveTurn();
		String pinned = covia.adapter.agent.ContextAssembler.PINNED_CONTEXT_TOOL;
		assertTrue(t.apply(event("tool:start", Maps.of("id", "p1", "name", pinned, "detail", Maps.empty())), null));
		assertTrue(t.apply(event("tool:result", Maps.of("id", "p1", "name", pinned, "detail", Maps.of("result", "[]"))), null));
		assertTrue(SessionHistory.fromHome(t.activity().steps().get(0)));
	}

	@Test
	void aToolASkillAddedIsShownAsItself() {
		LiveTurn t = new LiveTurn();
		ACell inner = Maps.of("prompt", "Add speech output");
		assertTrue(t.apply(event("tool:start", Maps.of("id", "c3", "name", "invoke_tool",
			"detail", Maps.of("input", Maps.of("name", "claudecode_run", "input", inner)))), null));
		assertEquals("claudecode run…", t.status(), "not the dispatcher, invoke_tool");
		SessionHistory.Step running = t.activity().steps().get(0);
		assertEquals("claudecode_run", running.title());
		assertEquals(SessionHistory.renderContent(inner), running.call());
	}

	@Test
	void aRunningToolsLatestStepFollowsItsLabel() {
		LiveTurn t = new LiveTurn();
		t.apply(event("tool:start", Maps.of("id", "c5", "name", "invoke_tool",
			"detail", Maps.of("input", Maps.of("name", "claudecode_run", "input", Maps.empty())))), "Run Claude Code");
		assertTrue(t.apply(progress("c5", "Bash: Run the speech tests"), null));
		assertEquals("Run Claude Code · Bash: Run the speech tests", t.status());
		assertTrue(t.apply(progress("c5", "Writing the code now.\nThen tests."), null));
		assertEquals("Run Claude Code · Writing the code now.", t.status(), "one line of it");
		assertFalse(t.apply(event("tool:progress", Maps.of("id", "c5", "name", "invoke_tool",
			"detail", Maps.of("progress", Maps.of("data", Maps.of("percent", 40L))))), null), "detail alone says nothing to a person");
		assertEquals(1, t.activity().steps().size(), "progress is not a step of its own");

		t.apply(event("tool:result", Maps.of("id", "c5", "name", "invoke_tool", "detail", Maps.of("result", "Done."))), null);
		assertFalse(t.apply(progress("c5", "Bash: late"), null), "a finished call reports nothing more");
		assertFalse(t.apply(progress("c9", "unseen"), null), "nor one never seen starting");
	}

	/** A tool:progress as the venue's tap emits it: the operation's line on top, its record under detail. */
	private static AgentEvents.Event progress(String id, String message) {
		return event("tool:progress", Maps.of("id", id, "name", "invoke_tool", "message", message,
			"detail", Maps.of("progress", Maps.of("message", message))));
	}

	@Test
	void otherEventsChangeNothing() {
		LiveTurn t = new LiveTurn();
		assertFalse(t.apply(event("status", Maps.of("status", "RUNNING")), null));
		assertFalse(t.apply(event("cycle:start", Maps.empty()), null));
		assertFalse(t.apply(event("inference:end", Maps.of(
			"toolCalls", Vectors.of(Maps.of("id", "c1", "name", "covia_read")))), null),
			"a tool request with nothing said is not a step");
		assertNull(t.activity());
		assertEquals(LiveTurn.PREPARING, t.status());
	}

	@Test
	void narrationIsCutToOneLineForTheStatus() {
		assertEquals("First line here", LiveTurn.oneLine("\n\nFirst   line\there\nsecond line"));
		String words = "word ".repeat(40).trim();
		String cut = LiveTurn.oneLine(words);
		assertTrue(cut.endsWith("…"), cut);
		assertTrue(cut.length() <= LiveTurn.STATUS_CHARS + 1, cut);
		assertFalse(cut.endsWith(" …"), "cut at a word boundary, trailing space dropped: " + cut);
	}

	@Test
	void thePhaseFollowsTheEventsAndCountsEachAgentAsked() {
		LiveTurn t = new LiveTurn();
		assertEquals(LiveTurn.Phase.PREPARING, t.phase());
		t.accepted();
		assertEquals(LiveTurn.Phase.PREPARING, t.phase(), "Preparing… then Working…: still the request coming in");
		t.apply(event("inference:start", Maps.empty()), null);
		assertEquals(LiveTurn.Phase.THINKING, t.phase());
		t.apply(event("tool:start", Maps.of("id", "c1", "name", "http_get", "detail", Maps.empty())), null);
		assertEquals(LiveTurn.Phase.WORKING, t.phase());
		assertEquals(0, t.delegations());
		t.apply(event("tool:start", Maps.of("id", "c2", "name", "agent_request", "detail", Maps.empty())), null);
		assertEquals(LiveTurn.Phase.DELEGATING, t.phase());
		t.apply(event("tool:result", Maps.of("id", "c2", "name", "agent_request", "detail", Maps.empty())), null);
		assertEquals(1, t.delegations(), "one out to the agent; its answer coming back adds none");
		t.apply(event("tool:start", Maps.of("id", "c3", "name", "claude_code_run", "detail", Maps.empty())), null);
		assertEquals(2, t.delegations());
		assertTrue(LiveTurn.asksAnAgent("a2a_send"));
		assertFalse(LiveTurn.asksAnAgent("file_read"));
		assertFalse(LiveTurn.asksAnAgent(null));
	}

	@Test
	void theLongestRunningToolCallIsNamedWithItsOwnTime() {
		long[] now = { 0 };
		LiveTurn t = new LiveTurn(() -> now[0]);
		assertNull(t.longestRunning(), "nothing running yet");

		t.apply(event("tool:start", Maps.of("id", "a", "name", "slow_tool")), "Slow tool");
		now[0] = 4_000_000_000L;
		t.apply(event("tool:start", Maps.of("id", "b", "name", "quick_tool")), "Quick tool");
		now[0] = 12_000_000_000L;
		LiveTurn.Running r = t.longestRunning();
		assertEquals("Slow tool", r.label(), "the call started first has run longest");
		assertEquals(12_000, r.millis());

		t.apply(event("tool:result", Maps.of("id", "a", "name", "slow_tool")), null);
		r = t.longestRunning();
		assertEquals("Quick tool", r.label(), "once it returns, the next one still running");
		assertEquals(8_000, r.millis());

		t.apply(event("tool:result", Maps.of("id", "b", "name", "quick_tool")), null);
		assertNull(t.longestRunning(), "and none once every call has returned");
	}

	@Test
	void aRunningCallCarriesItsIdToolAndTheJobAnEventNames() {
		long[] now = { 0 };
		LiveTurn t = new LiveTurn(() -> now[0]);
		t.apply(event("tool:start", Maps.of("id", "a", "name", "web_search")), "Searching the web");
		LiveTurn.Running r = t.longestRunning();
		assertEquals("a", r.id());
		assertEquals("web_search", r.tool());
		assertNull(r.job(), "no job until an event names one");

		t.apply(event("tool:progress", Maps.of("id", "a", "message", "reading", LiveTurn.JOB, "0x01a2")), null);
		assertEquals("0x01a2", t.longestRunning().job(), "a progress event can name it");
		t.apply(event("tool:progress", Maps.of("id", "a", "message", "more", LiveTurn.JOB, "0xffff")), null);
		assertEquals("0x01a2", t.longestRunning().job(), "the first job named stands");

		t.apply(event("tool:start", Maps.of("id", "b", "name", "file_read", LiveTurn.JOB,
			convex.core.data.Blob.fromHex("beef"))), "Reading a file");
		t.apply(event("tool:result", Maps.of("id", "a", "name", "web_search")), null);
		r = t.longestRunning();
		assertEquals("b", r.id());
		assertEquals("beef", r.job(), "a job id sent as a blob reads as its hex");

		t.apply(event("tool:progress", Maps.of("id", "zz", LiveTurn.JOB, "0x99")), null);
		t.apply(event("tool:result", Maps.of("id", "b", "name", "file_read")), null);
		assertNull(t.longestRunning(), "a job named for a call never seen starting is not kept");
	}
}
