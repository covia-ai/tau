package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

/** Which failures are the plan's refusals, and the next steps each offers. */
class PlanRefusalTest {

	@Test
	void onlyThePlansOwnCodesAreRead() {
		assertEquals("plan_limit_reached",
			PlanRefusal.codeIn("LLM call failed (v/ops/langchain/openrouter): HTTP 402, plan_limit_reached: used up"));
		assertEquals("plan_token_expired", PlanRefusal.codeIn("LLM call failed: (HTTP 401, plan_token_expired: This token expired)"));
		assertEquals(PlanRefusal.NOT_FOUND, PlanRefusal.codeIn("(HTTP 404, plan_not_found: x)"));
		assertNull(PlanRefusal.codeIn("HTTP 402, insufficient_credits"));
		assertNull(PlanRefusal.codeIn("HTTP 500 upstream"));
		assertNull(PlanRefusal.codeIn(null));
		// A busy service and a service fault are the plan's own answers too (G-202).
		assertEquals("plan_rate_limited", PlanRefusal.codeIn(
			"Model provider openrouter rate-limited the request for model m (HTTP 429, plan_rate_limited: Too many); retry later"));
		assertEquals("plan_unavailable", PlanRefusal.codeIn("(HTTP 500, plan_unavailable: The plan service hit a problem.)"));
	}

	@Test
	void aFailedConnectionToTheGatewayIsTheUnreachableCase() {
		assertTrue(PlanRefusal.unreachable("LLM call failed (v/ops/langchain/openrouter): Could not reach model provider "
			+ "openrouter for model anthropic/claude-haiku-5.5, or the connection failed; check the url and retry"));
		assertFalse(PlanRefusal.unreachable("Could not reach model provider anthropic for model m, or the connection failed"));
		assertFalse(PlanRefusal.unreachable("HTTP 500 upstream"));
		assertFalse(PlanRefusal.unreachable(null));
	}

	private static final String INCLUDED = "v/ops/langchain/openrouter";

	@Test
	void eachFailureIsReadAsThePlansCaseOrLeftToTheChat() {
		assertEquals(PlanRefusal.UPSTREAM_UNAVAILABLE,
			PlanRefusal.classify("(HTTP 503, plan_upstream_unavailable: x)", false), "the service's own code, on any model");
		assertEquals(PlanRefusal.STOPPED, PlanRefusal.classify(
			"(HTTP 402, plan_paused: plan_paused: Included models are paused for maintenance.)", true));
		assertEquals(PlanRefusal.PAUSED, PlanRefusal.classify("(HTTP 402, plan_paused: plan_paused: x)", true));
		assertEquals(PlanRefusal.NOT_LINKED,
			PlanRefusal.classify("API key not found for provider 'openrouter' at s/TAU_PLAN_TOKEN", false));
		String slow = "Model provider openrouter did not answer in time for model m; retry later";
		assertEquals(PlanRefusal.UNAVAILABLE, PlanRefusal.classify(slow, true), "no claim about what was sent");
		assertNull(PlanRefusal.classify(slow, false));
		String dropped = "Model provider openrouter lost the connection before answering for model m; it may have run the request";
		assertEquals(PlanRefusal.CONNECTION_DROPPED, PlanRefusal.classify(dropped, true));
		assertNull(PlanRefusal.classify(dropped, false), "on the owner's own key it is the provider's");
		String credit = "Model provider openrouter refused the request for model m (HTTP 402: Insufficient credits)";
		assertEquals(PlanRefusal.UPSTREAM_UNAVAILABLE, PlanRefusal.classify(credit, true), "never the user's account");
		assertEquals(PlanRefusal.UPSTREAM_UNAVAILABLE, PlanRefusal.classify("(HTTP 401: No auth credentials found)", true));
		assertNull(PlanRefusal.classify(credit, false), "on the owner's own key it is theirs");
		assertNull(PlanRefusal.classify("(HTTP 403: Input flagged)", true), "a moderation refusal is not the plan's");
		assertEquals(PlanRefusal.UNREACHABLE, PlanRefusal.classify(
			"Could not reach model provider openrouter for model m, or the connection failed", true));
		assertNull(PlanRefusal.classify("HTTP 500 upstream", true));
	}

	@Test
	void theNewCasesOfferTheirNextSteps() {
		var own = java.util.List.of(PlanRefusal.Action.OWN_KEY);
		assertEquals(own, PlanRefusal.of(PlanRefusal.UPSTREAM_UNAVAILABLE, null, null, null, ZoneOffset.UTC).actions());
		assertEquals(own, PlanRefusal.of(PlanRefusal.STOPPED, null, null, null, ZoneOffset.UTC).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.LINK_AGAIN, PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.NOT_LINKED, null, null, null, ZoneOffset.UTC).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.GET_PLAN, PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.INACTIVE, null, null, null, ZoneOffset.UTC).actions(), "an ended plan is not billing");
		PlanRefusal.Context stopped = PlanRefusal.Context.of(null, null, null, ZoneOffset.UTC).stopped(true);
		assertEquals(PlanRefusal.STOPPED, PlanRefusal.of(PlanRefusal.PAUSED, stopped).code(),
			"the operator's stop is never a billing card");
	}

	@Test
	void raiseTodaysLimitIsOfferedOnlyBelowTheFullLimit() {
		Instant reset = Instant.parse("2027-01-15T00:00:00Z");
		PlanRefusal.Context c = PlanRefusal.Context.of(null, reset, null, ZoneOffset.UTC);
		assertEquals(java.util.List.of(PlanRefusal.Action.RAISE_TODAY, PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.DAILY_LIMIT, c.dailyLimitPercent(50)).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY, PlanRefusal.Action.SEE_PLAN),
			PlanRefusal.of(PlanRefusal.DAILY_LIMIT, c.dailyLimitPercent(100)).actions(), "raising changes nothing at 100 %");
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY, PlanRefusal.Action.SEE_PLAN),
			PlanRefusal.of(PlanRefusal.DAILY_LIMIT, c).actions(), "not offered while the limit is unknown");
	}

	@Test
	void theDailyResetIsTodayOrTomorrowWhereTheOwnerIs() {
		Instant reset = Instant.parse("2027-01-15T00:00:00Z");
		Instant now = Instant.parse("2027-01-14T20:00:00Z");
		assertEquals(PlanRefusal.Day.TOMORROW, PlanRefusal.day(reset, now, ZoneOffset.UTC));
		assertEquals(PlanRefusal.Day.TODAY, PlanRefusal.day(reset, now, java.time.ZoneId.of("America/New_York")));
	}

	@Test
	void eachRefusalOffersItsNextSteps() {
		Instant reset = Instant.parse("2027-02-01T00:00:00Z");
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY, PlanRefusal.Action.SEE_PLAN),
			PlanRefusal.of(PlanRefusal.LIMIT, null, reset, null, ZoneOffset.UTC).actions());
		assertEquals(PlanRefusal.Action.OWN_KEY,
			PlanRefusal.of(PlanRefusal.DAILY_LIMIT, null, reset, null, ZoneOffset.UTC).actions().get(0));
		assertEquals(java.util.List.of(PlanRefusal.Action.CHOOSE_MODEL),
			PlanRefusal.of(PlanRefusal.MODEL_NOT_INCLUDED, "M", null, null, ZoneOffset.UTC).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.GET_PLAN, PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.NOT_FOUND, null, null, null, ZoneOffset.UTC).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.SIGN_IN_REFUSED, null, null, null, ZoneOffset.UTC).actions());
		PlanRefusal expired = PlanRefusal.of("plan_token_expired", null, null, null, ZoneOffset.UTC);
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY), expired.actions(), "renewed on its own: nothing to link");
		assertTrue(expired.text().contains("send your message again"));
		assertEquals(PlanRefusal.Action.MANAGE_BILLING,
			PlanRefusal.of(PlanRefusal.PAUSED, null, null, null, ZoneOffset.UTC).actions().get(0));
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.RATE_LIMITED, null, null, null, ZoneOffset.UTC).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.UNAVAILABLE, null, null, null, ZoneOffset.UTC).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY),
			PlanRefusal.of(PlanRefusal.UNREACHABLE, null, null, null, ZoneOffset.UTC).actions());
		assertNull(PlanRefusal.of("plan_something_else", null, null, null, ZoneOffset.UTC));
		assertTrue(PlanRefusal.of(PlanRefusal.LIMIT, null, reset, null, ZoneOffset.UTC).text().contains("1 February"));
	}
}
