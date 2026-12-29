package tau.ui.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;

import tau.JobList;

/** The job detail names its agent as the sidebar does ("Scout"), while the job keeps the logged id. Headless. */
class JobDetailAgentTest {

	private static JobList.Job job(String agent) {
		return new JobList.Job("1", 0, 0, "HITL Request", "v/ops/hitl/request", "INPUT_REQUIRED", null, JobList.Starter.YOU, null,
			agent, null, null, null, 0, null);
	}

	/** A run a schedule started says so, and whose schedule it was. */
	@Test
	void aScheduledRunIsNotSaidToBeStartedByItsMaker() {
		JobList.Job direct = job(null);
		JobList.Job scheduled = new JobList.Job("2", 0, 0, "Echo", "v/test/ops/echo", "COMPLETE", null, JobList.Starter.YOU, null,
			null, null, null, null, 0, convex.core.data.Maps.of("schedule", convex.core.data.Blob.fromHex("419bb9d0c311ec31")));
		assertEquals(JobLooks.startedBy(direct), JobList.Starter.YOU.label);
		assertEquals(JobList.Starter.YOU, direct.startedBy());
		assertEquals(JobList.Starter.SCHEDULE, scheduled.startedBy());
		assertEquals("419bb9d0c311ec31", scheduled.schedule());
		org.junit.jupiter.api.Assertions.assertNotEquals(JobLooks.startedBy(direct), JobLooks.startedBy(scheduled));
	}

	@Test
	@ResourceLock("tau.ui.orbit.Orbit.names")
	void theAgentFieldShowsTheDisplayName() {
		try {
			tau.ui.orbit.Orbit.setAgents("did:key:zMe", "Tau",
				List.of(new tau.model.AgentRef("Tau", "Tau"), new tau.model.AgentRef("named-scout", "Scout")));
			JobList.Job j = job("named-scout");
			assertEquals("Scout", JobDetail.agentShown(j), "the display name on screen");
			assertEquals("named-scout", j.agent(), "the job, and so Copy, keeps the logged id");
			assertEquals("relay", JobDetail.agentShown(job("relay")), "an agent without a display name keeps its id");
			assertNull(JobDetail.agentShown(job(null)), "no agent, no field");
		} finally {
			tau.ui.orbit.Orbit.setAgents(null, null, null);
		}
	}
}
