package tau.ui.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tau.JobList;

/**
 * A request for your answer reads "Question for you (HITL request)" on
 * screen, in the list's title, its line, and its tooltip, while the job keeps
 * Covia's operation name and id. Headless.
 */
class QuestionTitleTest {

	private static JobList.Job job(String name, String purpose) {
		return new JobList.Job("1", 0, 0, name, "v/ops/hitl/request", "INPUT_REQUIRED", purpose, JobList.Starter.YOU, null, null, null,
			null, null, 0, null);
	}

	@Test
	void aRequestForYourAnswerReadsAsAQuestion() {
		JobList.Job j = job("HITL Request", null);
		assertEquals("Question for you (HITL request)", j.title());
		assertEquals("HITL Request", j.name(), "the job keeps Covia's name");
		assertEquals("v/ops/hitl/request", j.operation(), "and its operation");
		assertEquals("Question for you (HITL request)", JobList.onScreen("HITL Request"));
		assertEquals("Request Agent Task", JobList.onScreen("Request Agent Task"), "other names are as Covia gives them");
	}

	@Test
	void itsLineAndTooltipSayTheSame() throws Exception {
		JobList.Job withPurpose = job("HITL Request", "Which folder?");
		assertTrue(JobLooks.meta(withPurpose, System.currentTimeMillis()).startsWith("Question for you (HITL request) · "),
			JobLooks.meta(withPurpose, System.currentTimeMillis()));
		JobList.Job j = job("HITL Request", null);
		JobRenderer r = new JobRenderer();
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			r.getListCellRendererComponent(new javax.swing.JList<>(), j, 0, false, false);
			assertEquals("Question for you (HITL request)", r.getToolTipText(), "the whole title, for a narrow list");
		});
	}

	@Test
	void theDetailsOperationFieldReadsAsAQuestionAndKeepsTheOperation() {
		JobList.Job j = job("HITL Request", null);
		assertEquals("Question for you (HITL request)  (v/ops/hitl/request)", JobDetail.operation(j).shown(),
			"the same words as the title, with the operation still shown");
		assertEquals("HITL Request  (v/ops/hitl/request)", JobDetail.operation(j).recorded(), "Copy keeps what Covia records");
		assertEquals(j.operation(), JobDetail.operation(j).path(), "Copy operation gives just the asset reference");
		JobList.Job other = new JobList.Job("2", 0, 0, "Request Agent Task", "v/ops/agent/request", "COMPLETE", null,
			JobList.Starter.YOU, null, null, null, null, null, 0, null);
		assertEquals("Request Agent Task  (v/ops/agent/request)", JobDetail.operation(other).shown(), "other names are unchanged");
	}
}
