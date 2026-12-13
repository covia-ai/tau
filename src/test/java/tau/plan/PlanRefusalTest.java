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
		assertEquals("plan_key_invalid", PlanRefusal.codeIn("(HTTP 401, plan_key_invalid: x)"));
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

	@Test
	void eachRefusalOffersItsNextSteps() {
		Instant reset = Instant.parse("2027-02-01T00:00:00Z");
		assertEquals(java.util.List.of(PlanRefusal.Action.OWN_KEY, PlanRefusal.Action.SEE_PLAN),
			PlanRefusal.of(PlanRefusal.LIMIT, null, reset, null, ZoneOffset.UTC).actions());
		assertEquals(PlanRefusal.Action.RAISE_TODAY,
			PlanRefusal.of(PlanRefusal.DAILY_LIMIT, null, reset, null, ZoneOffset.UTC).actions().get(0));
		assertEquals(java.util.List.of(PlanRefusal.Action.CHOOSE_MODEL),
			PlanRefusal.of(PlanRefusal.MODEL_NOT_INCLUDED, "M", null, null, ZoneOffset.UTC).actions());
		assertEquals(java.util.List.of(PlanRefusal.Action.LINK_AGAIN),
			PlanRefusal.of(PlanRefusal.KEY_INVALID, null, null, null, ZoneOffset.UTC).actions());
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
