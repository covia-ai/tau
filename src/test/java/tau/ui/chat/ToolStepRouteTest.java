package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;
import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.orbit.Orbit;
import tau.ui.orbit.OrbitPainter;
import tau.ui.orbit.StepRoute;

/**
 * The opened tool steps: a step where Tau asked another agent draws its
 * route, its outcome, and its state's pill, and reads out as one sentence; a
 * plain tool call keeps its text row and never draws a curve; a token's step
 * names the token; a finished step names who it answered ("Answered Tau"),
 * and a failure never says so. Headless.
 */
@ChangesLook
class ToolStepRouteTest {

	static final String ME = "did:key:zMe";

	private static final ExpandableActivity.Asks ASKS = new ExpandableActivity.Asks() {
		@Override
		public Orbit.Node asked(SessionHistory.Step step) {
			return Orbit.askedBy(step, ME, "tau");
		}

		@Override
		public OrbitPainter.State state(Orbit.Node agent) {
			return "scout".equals(agent.id()) ? OrbitPainter.State.WAITING : null;
		}

		@Override
		public String asker() {
			return asker;
		}
	};

	/** The name of the agent this chat talks with, as the chat gives it now. */
	private static volatile String asker = "Tau";

	private static SessionHistory.Step step(String name, String result, boolean error, String call) {
		return new SessionHistory.Step(true, name, result, error, call);
	}

	private static ExpandableActivity chip(SessionHistory.Step... steps) throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		ExpandableActivity[] a = new ExpandableActivity[1];
		SwingUtilities.invokeAndWait(() -> a[0] = new ExpandableActivity(new SessionHistory.Activity(List.of(steps)), null, null, ASKS));
		return a[0];
	}

	private static <T> List<T> all(Container c, Class<T> type) {
		List<T> out = new ArrayList<>();
		for (Component k : c.getComponents()) {
			if (type.isInstance(k)) out.add(type.cast(k));
			if (k instanceof Container inner) out.addAll(all(inner, type));
		}
		return out;
	}

	@Test
	void onlyAStepThatAskedAnAgentDrawsARoute() throws Exception {
		ExpandableActivity a = chip(step("agent_request", "Here is the order.", false, "{\"agentId\":\"relay\"}"),
			step("covia_read", "{\"ok\":true}", false, "{\"path\":\"w/notes\"}"),
			step("agent_request", null, false, "{\"agentId\":\"tau\"}"));
		List<StepRoute> routes = all(a, StepRoute.class);
		assertEquals(1, routes.size(), "the plain read draws no curve, and Tau asking itself draws nothing");
		assertEquals(ME + "/g/relay", routes.get(0).planet().id());
		List<ExpandableActivity.RouteHeader> headers = all(a, ExpandableActivity.RouteHeader.class);
		assertEquals("Asked relay", headers.get(0).who.getText());
		assertEquals("Here is the order.", headers.get(0).what.getText());
		assertEquals("Asked relay, answered Tau", headers.get(0).sentence());
	}

	@Test
	void aLiveStepRunsItsCometAndSaysItIsWaitingOnYou() throws Exception {
		ExpandableActivity a = chip(step("agent_request", null, false, "{\"agentId\":\"scout\",\"input\":\"which PR?\"}"));
		StepRoute route = all(a, StepRoute.class).get(0);
		assertTrue(route.live());
		StepRoute.Pill pill = all(a, StepRoute.Pill.class).get(0);
		assertEquals("waiting on you", pill.text());
		assertTrue(pill.amber(), "waiting is the amber pill");
		assertEquals("Asked scout, waiting on you", all(a, ExpandableActivity.RouteHeader.class).get(0).sentence());
	}

	@Test
	void aFinishedStepRestsAndAFailureNeverSaysAnswered() throws Exception {
		ExpandableActivity a = chip(
			step("agent_request", "Capability denied: requires agent/request on " + ME + "/g/scout", true, "{\"agentId\":\"scout\"}"),
			step("agent_request", "Something else broke", true, "{\"agentId\":\"relay\"}"));
		for (StepRoute r : all(a, StepRoute.class)) assertFalse(r.live(), "once a step ends its curve rests");
		List<StepRoute.Pill> pills = all(a, StepRoute.Pill.class);
		assertEquals("refused: agent/request", pills.get(0).text());
		assertEquals("failed", pills.get(1).text());
		for (StepRoute.Pill p : pills) {
			assertFalse(p.text().startsWith("Answered"), p.text());
			assertFalse(p.amber());
		}
		assertEquals(OrbitPainter.State.REFUSED, all(a, StepRoute.class).get(0).planet().state(),
			"the refused planet wears its mark");
	}

	/**
	 * QA V-04: Scout answered Tau and then asked the owner something, so the
	 * agent waits while the step is done. The step names its own state, who it
	 * answered, and leaves "waiting" to the agent.
	 */
	@Test
	void aFinishedStepNamesWhoItAnsweredWhileTheAgentWaits() throws Exception {
		ExpandableActivity a = chip(step("agent_request", "Tuesday works.", false, "{\"agentId\":\"scout\"}"));
		StepRoute route = all(a, StepRoute.class).get(0);
		assertFalse(route.live(), "the step is over");
		assertEquals(OrbitPainter.State.IDLE, route.planet().state(), "the step's planet rests, whatever the agent does now");
		StepRoute.Pill pill = all(a, StepRoute.Pill.class).get(0);
		assertEquals("Answered Tau", pill.text(), "the step's state, naming who asked");
		assertFalse(pill.amber(), "waiting is the agent's state, not the step's");
		assertEquals("Asked scout, answered Tau", all(a, ExpandableActivity.RouteHeader.class).get(0).sentence());
	}

	@Test
	void theAnsweredPillFollowsTheChatAgentsName() throws Exception {
		ExpandableActivity a = chip(step("agent_request", "Done.", false, "{\"agentId\":\"relay\"}"));
		try {
			asker = "Sol";
			SwingUtilities.invokeAndWait(a::renamed);
			assertEquals("Answered Sol", all(a, StepRoute.Pill.class).get(0).text());
			assertEquals("Asked relay, answered Sol", all(a, ExpandableActivity.RouteHeader.class).get(0).sentence());
			asker = null;
			SwingUtilities.invokeAndWait(a::renamed);
			assertEquals("Answered", all(a, StepRoute.Pill.class).get(0).text(), "no name to give: the state alone");
		} finally {
			asker = "Tau";
		}
	}

	@Test
	void aTokensStepNamesItsToken() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		Orbit.Node writer = new Orbit.Node("writer", "writer", "connected tool", "writer", "token:writer");
		ExpandableActivity.RouteHeader[] h = new ExpandableActivity.RouteHeader[1];
		SwingUtilities.invokeAndWait(() -> h[0] = ExpandableActivity.routeHeader(step("agent_request", "Posted.", false, "{}"), writer,
			null));
		assertEquals("Asked writer · token writer", h[0].who.getText());
		assertEquals(OrbitPainter.Kind.CLIENT, h[0].mark.planet().kind(), "a token's planet is the ringed one");
	}

	@Test
	void anAgentsJsonReplyShowsAsItsWords() {
		assertEquals("Review the pull requests first.", ExpandableActivity.said("{\n  \"response\": \"Review the pull requests first.\"\n}"));
		assertEquals("Done.", ExpandableActivity.said("{\"result\": {\"text\": \"Done.\"}}"));
		assertEquals("plain words", ExpandableActivity.said("plain words"));
		assertEquals("{\"n\": 1}", ExpandableActivity.said("{\"n\": 1}"), "JSON without words stays as it is");
	}

	@Test
	void withoutAgentsToAskEveryStepKeepsItsTextRow() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		ExpandableActivity[] a = new ExpandableActivity[1];
		SwingUtilities.invokeAndWait(() -> a[0] = new ExpandableActivity(new SessionHistory.Activity(List.of(step("agent_request",
			"ok", false, "{\"agentId\":\"relay\"}"))), null, null));
		assertTrue(all(a[0], StepRoute.class).isEmpty());
	}
}
