package tau.ui.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tau.JobList;
import tau.ui.ReadsLook;
import tau.ui.components.Tone;
import convex.core.data.Blob;
import convex.core.data.Maps;
import covia.api.Fields;

/** How a job's status looks: a failure as one, and a status Tau doesn't know calmly, in the venue's own word. */
@ReadsLook
class JobLooksTest {

	@Test
	void aStatusTauDoesNotKnowIsShownCalmlyAndCanBeCancelled() {
		JobList.Job job = JobList.project(Blob.fromHex("01"), Maps.of(Fields.STATUS, "HELD_BACK", Fields.CREATED, 1_000L,
			Fields.UPDATED, 61_000L), "did:key:z6Mkowner:u:sam");
		assertNull(job.group());
		assertEquals("Held back", JobLooks.status(job.status()));
		assertEquals(Tone.MUTED, JobLooks.tone(job.status()));
		assertTrue(job.canCancel());
	}

	@Test
	void aFailureAndARefusalLookLikeOne() {
		for (String status : new String[] { "FAILED", "REJECTED" }) assertEquals(Tone.ERROR, JobLooks.tone(status), status);
	}
}
