package tau.ui.agents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import tau.JobList;
import tau.ui.ReadsLook;
import tau.ui.agents.AgentsScreen.Activity;
import tau.ui.agents.AgentsScreen.Kind;
import tau.ui.agents.AgentsScreen.Row;
import tau.ui.orbit.OrbitPainter;
import tau.ui.orbit.OrbitPainter.State;

/**
 * Refusals on the Agents map: an agent whose last job, or whose request from
 * Tau in the open chat, was refused for a missing permission shows as refused
 * with the permission ("refused: social/room/post"), below waiting, asking, working,
 * and suspended; a later job that was not refused clears it; jobs others
 * started, connected tools, and another Home's agents are never marked.
 */
@ReadsLook
class AgentsRefusalTest {

	private static final String DENIED = "Capability denied: requires social/room/post on x/social/room/launch-week. "
		+ "Your capabilities are: invoke on v/ops/";

	private final Row tau = new Row("Tau", "Tau", Kind.YOURS, "", "", "", null);
	private final Row scout = new Row("scout", "Scout", Kind.YOURS, "", "", "", null);
	private final Row relay = new Row("relay", "relay", Kind.OUTSIDE_MCP, "", "", "", null);

	private static JobList.Job job(String id, String agent, String status, String error, JobList.Starter starter) {
		return new JobList.Job(id, 0, 0, "chat", "v/ops/chat", status, null, starter, null, agent, null, error, null, 0, null);
	}

	private static OrbitPainter.Planet scoutIn(Activity a, List<Row> rows) {
		return AgentsScreen.orbitModel(rows, "Tau", "did:key:zMe", a).planet("agent:scout");
	}

	@Test
	void aRefusedAgentShowsTheMissingPermissionInTheExistingWords() {
		OrbitPainter.Planet p = scoutIn(new Activity(null, null, null, null, Map.of("scout", "social/room/post")), List.of(tau, scout));
		assertEquals(State.REFUSED, p.state());
		assertEquals("refused: social/room/post", p.stateWords());
		assertEquals("Scout, your agent, refused: social/room/post", p.spoken());
		OrbitPainter.Planet unnamed = scoutIn(new Activity(null, null, null, null, Map.of("scout", "")), List.of(tau, scout));
		assertEquals("refused", unnamed.stateWords(), "a refusal that names no permission says refused alone");
	}

	@Test
	void waitingAskingWorkingAndSuspendedOutrankARefusal() {
		Map<String, String> refused = Map.of("scout", "social/room/post");
		assertEquals(State.WAITING, scoutIn(new Activity(null, Set.of("scout"), null, null, refused), List.of(tau, scout)).state());
		assertEquals(State.ASKING, scoutIn(new Activity(null, null, Set.of("scout"), null, refused), List.of(tau, scout)).state());
		assertEquals(State.WORKING,
			scoutIn(new Activity(Map.of("scout", "RUNNING"), null, null, null, refused), List.of(tau, scout)).state());
		assertEquals(State.SUSPENDED,
			scoutIn(new Activity(Map.of("scout", "SUSPENDED"), null, null, null, refused), List.of(tau, scout)).state());
		OrbitPainter.Planet working = scoutIn(new Activity(Map.of("scout", "RUNNING"), null, null, null, refused),
			List.of(tau, scout));
		assertNull(working.refused(), "no stale permission on a planet that is not refused");
	}

	@Test
	void anAgentsLastJobDecides() {
		JobList.Starter mine = JobList.Starter.AGENTS;
		assertEquals(Map.of("scout", "social/room/post"), AgentsScreen.jobRefusals(List.of(job("1", "scout", "FAILED", DENIED, mine))));
		assertEquals(Map.of("scout", "social/room/post"),
			AgentsScreen.jobRefusals(List.of(job("1", "scout", "COMPLETE", null, mine), job("2", "scout", "FAILED", DENIED, mine))),
			"refused after a success");
		assertEquals(Map.of(),
			AgentsScreen.jobRefusals(List.of(job("1", "scout", "FAILED", DENIED, mine), job("2", "scout", "COMPLETE", null, mine))),
			"a later job that went through clears it");
		assertEquals(Map.of(),
			AgentsScreen.jobRefusals(List.of(job("1", "scout", "FAILED", DENIED, mine), job("2", "scout", "STARTED", null, mine))),
			"and so does one at work now");
		assertEquals(Map.of(), AgentsScreen.jobRefusals(List.of(job("1", "scout", "FAILED", "Model timed out", mine))),
			"a failure that is no refusal is not one");
		assertEquals(Map.of("scout", ""), AgentsScreen.jobRefusals(List.of(job("1", "scout", "REJECTED", null, mine))),
			"a rejected job is refused, naming no permission");
		assertEquals(Map.of(),
			AgentsScreen.jobRefusals(List.of(job("1", "scout", "FAILED", DENIED, JobList.Starter.OTHERS))),
			"a job someone else started for you is theirs");
		assertEquals(Map.of(), AgentsScreen.jobRefusals(List.of(job("1", null, "FAILED", DENIED, JobList.Starter.YOU))),
			"your own job is no agent's");
	}

	@Test
	void theChatsRefusalsAreYourAgentsByIdAndWinOverTheJobs() {
		assertEquals(Map.of("scout", "social/room/post"), AgentsScreen.yoursByKey(
			Map.of("did:key:zMe/g/scout", "social/room/post", "did:key:zThem/g/scout", "secret/use"), "did:key:zMe"),
			"another Home's agent of the same name is not yours");
		assertEquals(Map.of(), AgentsScreen.yoursByKey(Map.of("did:key:zMe/g/scout", "x"), null));

		AgentsScreen screen = new AgentsScreen(null);
		screen.setOwner("did:key:zMe");
		screen.setRows(List.of(tau, scout, relay), "Tau");
		screen.setJobRefusals(Map.of("scout", "secret/use"));
		assertEquals("refused: secret/use", screen.ring().model().planet("agent:scout").stateWords(), "from its last job");
		screen.setActivity(new Activity(null, null, null, null, Map.of("scout", "social/room/post")));
		assertEquals("refused: social/room/post", screen.ring().model().planet("agent:scout").stateWords(), "the open chat's own word wins");
		screen.setActivity(Activity.NONE);
		screen.clearJobs();
		assertEquals(State.IDLE, screen.ring().model().planet("agent:scout").state(), "cleared when the jobs go, as on lock");
		assertEquals(State.IDLE, screen.ring().model().planet("client:relay").state(), "a connected tool is never marked");
	}
}
