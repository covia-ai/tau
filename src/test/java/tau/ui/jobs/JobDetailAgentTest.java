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
