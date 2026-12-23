package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.adapter.TestAdapter;
import covia.api.Fields;
import covia.grid.Job;
import covia.grid.Venue;
import covia.venue.AgentEvents;
import covia.venue.RequestContext;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SessionHistory;
import tau.SharedVenue;
import tau.chat.ChatSession;
import tau.chat.LiveTurn;
import tau.ui.ReadsLook;
import tau.ui.components.StatusBadge;
import tau.ui.components.Tone;

/**
 * A tool call the owner stopped reads as Stopped, muted, never Failed: Tau's
 * stop reason, given to the owner's stop ({@link ChatSession#stopStep}), comes back
 * as the call's result, and the step is known by it. No one else may stop it.
 */
@ReadsLook
class StoppedStepTest {

	private static final long T = 30;

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;
	private static String userDID;
	private static Venue user;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
		userDID = Identity.of("stopped-step").userDID(venue.did());
		user = venue.clientAs(userDID);
	}

	private static StatusBadge badge(String result, boolean error) {
		return ExpandableActivity.statusBadge(new SessionHistory.Step(true, "web_search", result, error, "{}"));
	}

	@Test
	void aStepStoppedForTheOwnerIsStoppedAndAnyOtherErrorFailed() {
		StatusBadge b = badge("Error: " + LiveTurn.STOP_REASON, true);
		assertEquals(ExpandableActivity.STOPPED, b.getText());
		assertEquals(Tone.MUTED, b.tone());
		assertEquals(ExpandableActivity.STOPPED_TIP, b.getToolTipText());
		assertEquals("Failed", badge("Error: Job cancelled: 0x01a2", true).getText(), "a cancel without Tau's reason");
		assertEquals("Done", badge("Searched for " + LiveTurn.STOP_REASON, false).getText(), "a result that only mentions it");
	}

	/**
	 * Against the venue: the agent records its tool calls, only so the test
	 * can find the call's job. The call waits at a gate, a stranger's stop is
	 * refused, the owner stops it by the id its live event gave, and the step that
	 * comes back reads as Stopped. The reply still arrives, the agent is not
	 * suspended, and the job is Cancelled with the reason as its error.
	 */
	@Test
	void aToolCallTheOwnerStopsReadsAsStopped() throws Exception {
		String agent = "stopped-step";
		run("v/ops/agent/create", Maps.of(Fields.AGENT_ID, agent, Fields.CONFIG,
			Maps.of(Fields.OPERATION, AppConfig.DEFAULT_OPERATION, "llmOperation", "v/test/ops/nevertoolllm",
				"model", "hold:stopped-step", "toolCallTimeoutMs", 3_600_000L,
				"caps", covia.venue.Config.UNRESTRICTED, "recordToolCalls", true)));
		LiveTurn turn = new LiveTurn();
		CountDownLatch returned = new CountDownLatch(1);
		try (TestAdapter.TestGate gate = TestAdapter.createGate("stopped-step");
				AutoCloseable sub = venue.subscribeAgent(userDID, agent, e -> {
					synchronized (turn) {
						turn.apply(e, null);
					}
					if (AgentEvents.TOOL_RESULT.equals(e.type())) returned.countDown();
				})) {
			Job chat = user.invoke("v/ops/agent/chat", Maps.of(Fields.AGENT_ID, agent, Fields.MESSAGE, "run the slow tool"))
				.get(T, TimeUnit.SECONDS);
			assertTrue(gate.awaitEntered(T, TimeUnit.SECONDS), "the tool call is running");

			RequestContext owner = RequestContext.of(Strings.create(userDID));
			Blob call = runningCall(owner);
			assertNotNull(call, "the running call's job is in the owner's index");
			String id;
			synchronized (turn) {
				id = turn.longestRunning().id();
			}
			String sid = String.valueOf(RT.getIn(chat.getData(), Fields.SESSION_ID)).replaceFirst("^0x", "");
			Venue stranger = venue.clientAs(Identity.of("stopped-step-stranger").userDID(venue.did()));
			String owned = String.valueOf(AgentEvents.address(Strings.create(userDID), Strings.create(agent)));
			assertThrows(Exception.class, () -> ChatSession.cancelTurn(stranger, owned, sid, id, LiveTurn.STOP_REASON),
				"no one else may stop the owner's step");
			assertFalse(Job.isFinished(user.getJobStatus(call).get(T, TimeUnit.SECONDS)), "and it runs on");
			ChatSession session = new ChatSession(user, new AppConfig.Chat(agent, AppConfig.DEFAULT_OPERATION,
				AppConfig.ECHO_LLM_OPERATION, ""));
			session.resume(sid);
			assertFalse(session.stopStep("no-such-call"), "a call that is not running");
			assertTrue(session.stopStep(id));

			assertTrue(returned.await(T, TimeUnit.SECONDS), "the stopped call returned");
			chat.future().get(T, TimeUnit.SECONDS);
			SessionHistory.Step step;
			synchronized (turn) {
				step = turn.activity().steps().stream().filter(SessionHistory.Step::tool).findFirst().orElseThrow();
			}
			assertTrue(step.detail().contains(LiveTurn.STOP_REASON), step.detail());
			assertEquals(ExpandableActivity.STOPPED, ExpandableActivity.statusBadge(step).getText());

			assertNotEquals(covia.venue.Agent.SUSPENDED, RT.getIn(venue.agentRecord(userDID, agent), Fields.STATUS),
				"stopping a step leaves the agent running");
			AMap<AString, ACell> record = user.getJobStatus(call).get(T, TimeUnit.SECONDS);
			assertEquals("CANCELLED", String.valueOf(RT.getIn(record, Fields.STATUS)));
			assertEquals(LiveTurn.STOP_REASON, String.valueOf(RT.getIn(record, Fields.ERROR)));
		}
	}

	/** The gated call's job, still running, from the owner's job index. */
	private static Blob runningCall(RequestContext owner) {
		Index<Blob, ACell> jobs = venue.engine().jobs().getJobs(owner);
		for (long i = 0; i < jobs.count(); i++) {
			AMap<AString, ACell> rec = RT.ensureMap(jobs.entryAt(i).getValue());
			if (String.valueOf(RT.getIn(rec, Fields.OP)).contains("hold") && !Job.isFinished(rec)) return jobs.entryAt(i).getKey();
		}
		return null;
	}

	private static ACell run(String op, AMap<AString, ACell> input) throws Exception {
		return user.invoke(op, input).get(T, TimeUnit.SECONDS).future().get(T, TimeUnit.SECONDS);
	}
}
