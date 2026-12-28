package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import covia.api.Fields;

/**
 * Where a message to a job goes. Covia's {@code job:message} keeps nothing for
 * one of the venue's own agents, so a job in which an agent was asked is
 * reached through {@code agent:message}, by the agent's full address.
 */
class JobMessageCallTest {

	private static final String OWNER = "did:key:z6Mkowner:u:sam";
	private static final String ADDRESS = "did:key:z6Mkowner:u:pat/g/scout";

	private static JobList.Job job(AMap<AString, ACell> record) {
		return JobList.project(Blob.fromHex("01a2"), record.assoc(Fields.STATUS, covia.grid.Status.STARTED), OWNER);
	}

	@Test
	void aTaskHandedToAnAgentIsAnsweredOnTheTask() {
		JobList.Job task = job(Maps.of(Fields.OP, "v/ops/agent/request", Fields.ADAPTER, "agent",
			Fields.AGENT_ID, "scout", Fields.ADDRESS, ADDRESS));
		assertTrue(task.agentTask());
		JobList.Call call = JobList.messageCall(task, "Savings");
		assertEquals(JobList.OP_AGENT_MESSAGE, call.operation());
		assertEquals(Maps.of(Fields.AGENT_ID, ADDRESS, Fields.MESSAGE, "Savings", Fields.TASK_ID, "01a2"), call.input(),
			"the full address, so another account's agent is reached too");

		// Run by the operation's hash, the record's adapter still says an agent was asked.
		JobList.Job hashed = job(Maps.of(Fields.OP, "9f2c", Fields.ADAPTER, "agent", Fields.ADDRESS, ADDRESS));
		assertEquals(JobList.OP_AGENT_MESSAGE, JobList.messageCall(hashed, "Savings").operation());
	}

	@Test
	void aChatInProgressTakesItInItsChat() {
		JobList.Job chat = job(Maps.of(Fields.OP, "v/ops/agent/chat", Fields.ADAPTER, "agent",
			Fields.ADDRESS, ADDRESS, Fields.SESSION_ID, Blob.fromHex("0b")));
		assertFalse(chat.agentTask());
		JobList.Call call = JobList.messageCall(chat, "And the other one");
		assertEquals(JobList.OP_AGENT_MESSAGE, call.operation());
		assertEquals(ADDRESS, String.valueOf(call.input().get(Fields.AGENT_ID)));
		assertEquals(chat.session(), String.valueOf(call.input().get(Fields.SESSION_ID)));
		assertNull(call.input().get(Fields.TASK_ID));
	}

	@Test
	void anyOtherJobTakesAMessageOfItsOwn() {
		// A job another adapter runs, even one whose operation ends like an agent's.
		JobList.Job remote = job(Maps.of(Fields.OP, "v/ops/remoteagent/request", Fields.ADAPTER, "remoteagent",
			Fields.AGENT_ID, "scout"));
		assertNull(remote.agentAddress());
		JobList.Call call = JobList.messageCall(remote, "continue");
		assertEquals(JobList.OP_MESSAGE, call.operation());
		assertEquals(Maps.of(Fields.ID, "01a2", Fields.MESSAGE, Maps.of("content", "continue")), call.input());
	}

	@Test
	void nothingIsOfferedWhereItWouldBeLost() {
		assertFalse(job(Maps.of(Fields.OP, "v/ops/agent/request", Fields.ADAPTER, "agent")).canMessage(),
			"an agent's job with no address");
		assertFalse(job(Maps.of(Fields.OP, "v/ops/hitl/request", Fields.ADAPTER, "hitl")).canMessage(),
			"a question for the Inbox");
		assertTrue(job(Maps.of(Fields.OP, "v/ops/a2a/send", Fields.ADAPTER, "a2a")).canMessage());
	}
}
