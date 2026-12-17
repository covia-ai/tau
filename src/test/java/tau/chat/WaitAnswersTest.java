package tau.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tau.SessionHistory;
import tau.WebGateway;

/** A waiting step takes the answer the chat's carry-on line reports, in order. */
class WaitAnswersTest {

	private static SessionHistory.Step waits(String what) {
		return new SessionHistory.Step(true, "covia_write", WebGateway.APPROVAL_PREFIX + " to " + what + ". Nothing was changed.",
			true, "{}");
	}

	private static SessionHistory.Message owner(String text) {
		return new SessionHistory.Message("user", text, "Inbox", false);
	}

	@Test
	void eachCarryOnLineAnswersTheEarliestWaitStillOpen() {
		SessionHistory.Step first = waits("replace plan");
		SessionHistory.Step second = waits("delete old");
		SessionHistory.Step third = new SessionHistory.Step(true, "tau_fetch",
			WebGateway.WAITING.formatted("opening example.com"), true, "{}");
		List<SessionHistory.Item> items = List.of(
			new SessionHistory.Activity(List.of(first, second)),
			owner("You approved this in the Inbox: replace plan. If it's still needed, make the same call again."),
			owner("You declined this in the Inbox: delete old. Don't try it again."),
			new SessionHistory.Activity(List.of(third)),
			owner("Thanks"));
		Map<SessionHistory.Step, String> answers = WaitAnswers.of(items);
		assertEquals(WebGateway.ANSWER_APPROVED, answers.get(first));
		assertEquals(WebGateway.ANSWER_DECLINED, answers.get(second));
		assertNull(answers.get(third), "an ordinary message answers nothing: it is still waiting");
	}

	@Test
	void theWebsLinesReadAsAllowedOrBlocked() {
		assertEquals(WebGateway.ANSWER_ALLOWED, WebGateway.answerIn(WebGateway.RESUME_SITE.formatted("example.com")));
		assertEquals(WebGateway.ANSWER_ALLOWED, WebGateway.answerIn(WebGateway.RESUME_SEARCH_ONCE.formatted("weather")));
		assertEquals(WebGateway.ANSWER_BLOCKED, WebGateway.answerIn(WebGateway.RESUME_PAGE_BLOCKED.formatted("https://x.example")));
		assertNull(WebGateway.answerIn("You allowed me to say hello."));
	}
}
