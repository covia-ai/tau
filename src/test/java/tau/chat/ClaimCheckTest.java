package tau.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;

/** Which replies claim an act that no step of their turn backs up. */
class ClaimCheckTest {

	private static final SessionHistory.Activity WORKED = new SessionHistory.Activity(
		List.of(new SessionHistory.Step(true, "email_send", "ok", false, "{}")));
	private static final SessionHistory.Activity FAILED = new SessionHistory.Activity(
		List.of(new SessionHistory.Step(true, "email_send", "refused", true, "{}")));
	private static final SessionHistory.Activity CONTEXT = new SessionHistory.Activity(
		List.of(new SessionHistory.Step(true, "pinned_context", "[...]", false, "{}"),
			new SessionHistory.Step(true, "loaded_context", "[...]", false, "{}")));
	private static final SessionHistory.Activity LATE_FAILURE = new SessionHistory.Activity(
		List.of(new SessionHistory.Step(true, "tool_call_outcome", "{\"status\":\"FAILED\"}", false, "{}"),
			new SessionHistory.Step(true, "get_job_results", "job 0x12 FAILED: refused", false, "{}")));
	private static final SessionHistory.Activity NARRATION = new SessionHistory.Activity(
		List.of(new SessionHistory.Step(false, "", "Let me send that.", false, null)));

	@Test
	void aClaimWithNoStepIsUnbacked() {
		assertEquals("sent", ClaimCheck.unbacked("Done. I've sent the email to Sam.", List.of()));
		assertEquals("booked", ClaimCheck.unbacked("The meeting has been booked for Friday.", List.of(NARRATION)));
		assertEquals("sent", ClaimCheck.unbacked("I sent it.", List.of(FAILED)), "a failed step backs nothing");
		assertEquals("scheduled", ClaimCheck.unbacked("I've scheduled the review.", List.of(CONTEXT)),
			"delivering context to the model backs nothing");
		assertEquals("sent", ClaimCheck.unbacked("I've sent it.", List.of(LATE_FAILURE)),
			"a venue-delivered job outcome backs nothing, even a failed one shown as a successful step");
	}

	@Test
	void aTurnThatStoppedToWaitForTheOwnerIsNotUnverified() {
		SessionHistory.Step web = new SessionHistory.Step(true, "web_fetch",
			"refused: " + tau.WebGateway.WAITING.formatted("fetching example.com"), true, "{}");
		SessionHistory.Step change = new SessionHistory.Step(true, "covia_write",
			tau.WebGateway.APPROVAL_PREFIX + " to replace plan. Nothing was changed.", true, "{}");
		assertTrue(ClaimCheck.waitingForOwner(web));
		assertTrue(ClaimCheck.waitingForOwner(change));
		assertFalse(ClaimCheck.waitingForOwner(FAILED.steps().get(0)), "an ordinary refusal is still a failure");
		assertNull(ClaimCheck.unbacked("I've sent it.", List.of(new SessionHistory.Activity(List.of(web)))));
	}

	@Test
	void aSuccessfulStepBacksTheClaim() {
		assertNull(ClaimCheck.unbacked("I've sent the email to Sam.", List.of(WORKED)));
		assertNull(ClaimCheck.unbacked("I sent it.", List.of(FAILED, WORKED)));
		assertNull(ClaimCheck.unbacked("I sent it.", List.of(CONTEXT, WORKED)));
	}

	@Test
	void aReplyThatClaimsNoActIsLeftAlone() {
		assertNull(ClaimCheck.unbacked("Here is a draft you could send.", List.of()));
		assertNull(ClaimCheck.unbacked("I haven't sent anything yet.", List.of()));
		assertNull(ClaimCheck.unbacked("Shall I create the event?", List.of()));
		assertNull(ClaimCheck.unbacked("", List.of()));
	}

	@Test
	void workDoneInTheReplyItselfIsNotAClaim() {
		assertNull(ClaimCheck.unbacked("I've created a summary below.", List.of()));
		assertNull(ClaimCheck.unbacked("I updated the list above and removed the duplicates.", List.of()));
		assertNull(ClaimCheck.unbacked("I deleted the second paragraph, which repeated the first.", List.of()));
	}
}
