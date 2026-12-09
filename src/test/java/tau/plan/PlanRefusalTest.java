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
		// Rate limiting is retried, never carded.
		assertNull(PlanRefusal.codeIn("HTTP 429, plan_rate_limited"));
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
		assertNull(PlanRefusal.of("plan_rate_limited", null, null, null, ZoneOffset.UTC));
		assertTrue(PlanRefusal.of(PlanRefusal.LIMIT, null, reset, null, ZoneOffset.UTC).text().contains("1 February"));
	}
}
