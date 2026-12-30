package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.plan.PlanClient;
import tau.plan.PlanSettings;
import tau.plan.PlanState;
import tau.plan.PlanStub;
import tau.ui.ReadsLook;

/**
 * Settings → Plan draws each state from the plan as it stands, with no call
 * made to draw it, and opens only the site's {@code /app/} pages and the
 * pages the service hands back.
 */
@ReadsLook
class PlanPanelTest {

	private static final String AWAY = "http://127.0.0.1:1";

	private static PlanState state(PlanStub.Memory mem) {
		PlanSettings s = new PlanSettings(true, AWAY, "https://site.example", "Plan");
		return new PlanState(s, new PlanClient(s, PlanStub.signer()), mem, mem);
	}

	private static PlanStub.Memory linked(String status) {
		return PlanStub.Memory.linked(status);
	}

	@Test
	void freeOffersTheWayInAndTheSitesPlanPage() {
		List<String> opened = new ArrayList<>();
		PlanPanel p = new PlanPanel(state(new PlanStub.Memory()), "did:key:z6MkX:u:sam", opened::add, ZoneOffset.UTC);
		String text = p.text();
		assertTrue(text.contains("Get Plan"));
		assertTrue(text.contains("I already have a plan"));
		assertFalse(text.contains("Manage billing"));
	}

	@Test
	void paidShowsUsageControlsAndBillingButNeverTheToken() {
		PlanStub.Memory mem = linked(PlanStub.status("active", 85));
		PlanState st = state(mem);
		assertTrue(st.renewIfDue());
		PlanPanel p = new PlanPanel(st, "did:key:z6MkX:u:sam", u -> { },
			ZoneOffset.UTC);
		String text = p.text();
		assertTrue(text.contains("85%"));
		assertTrue(text.contains("Manage billing"));
		assertTrue(text.contains("Unlink this computer"));
		assertTrue(text.contains("Renews 1 February 2027"));
		assertFalse(text.contains(mem.token));
		assertFalse(text.contains(mem.token.substring(mem.token.length() - 8)), "not even its last characters");
	}

	@Test
	void whatIsSetAsideForCallsBeingCheckedIsShown() {
		String s = PlanStub.status("active", 62);
		assertFalse(new PlanPanel(state(linked(s)), "a", u -> { }, ZoneOffset.UTC).text().contains("set aside"), "an older service doesn't say");
		String both = s.replace("\"dailyLimitPercent\":100", "\"dailyLimitPercent\":100,\"monthCheckingPercent\":2,\"dayCheckingPercent\":8");
		String text = new PlanPanel(state(linked(both)), "a", u -> { }, ZoneOffset.UTC).text();
		assertTrue(text.contains("Also set aside: 2% of this month's usage and 8% of today's limit"), text);
		assertTrue(text.contains("62% of this month's included usage"), "beside what is used, not in it");
		assertTrue(PlanPanel.checking(tau.plan.PlanStatus.parse(both.replace("dayCheckingPercent\":8", "dayCheckingPercent\":0")))
			.startsWith("Also set aside: 2% of this month's usage, for"));
		assertTrue(PlanPanel.checking(tau.plan.PlanStatus.parse(both.replace("monthCheckingPercent\":2", "monthCheckingPercent\":0")))
			.startsWith("Also set aside: 8% of today's limit, for"));
	}

	@Test
	void eachOtherStateHasItsOwnPage() {
		String pastDue = PlanStub.status("past_due", 10).replace("\"graceUntil\":null", "\"graceUntil\":\"2027-01-17T00:00:00Z\"");
		assertTrue(new PlanPanel(state(linked(pastDue)), "a", u -> { }, ZoneOffset.UTC).text().contains("Update card"));
		String paused = PlanStub.status("paused", 10).replace("\"pausedReason\":null", "\"pausedReason\":\"unpaid\"");
		assertTrue(new PlanPanel(state(linked(paused)), "a", u -> { }, ZoneOffset.UTC).text().contains("paused"));
		String ended = new PlanPanel(state(linked(PlanStub.status("ended", 0))), "a", u -> { }, ZoneOffset.UTC).text();
		assertTrue(ended.contains("Get Plan"), "an ended plan offers the way back in");
	}

	@Test
	void anEndedPlanSaysTheDayItEndedNotItsPeriodsEnd() {
		String atOnce = PlanStub.status("ended", 0).replace("\"graceUntil\":null", "\"endedAt\":\"2026-12-21T09:30:00Z\",\"graceUntil\":null");
		String text = new PlanPanel(state(linked(atOnce)), "a", u -> { }, ZoneOffset.UTC).text();
		assertTrue(text.contains("Your plan ended on 21 December 2026."), text);
		assertFalse(text.contains("1 February 2027"), "never the end of a period it did not reach");

		// A service that does not send endedAt, for a plan that ended before its period would have: no date at all.
		String older = new PlanPanel(state(linked(PlanStub.status("ended", 0))), "a", u -> { }, ZoneOffset.UTC).text();
		assertTrue(older.contains("Your plan has ended."), older);
		assertFalse(older.contains("1 February 2027"));

		// Cancelled at its period's end, read after that end: the period's end is the day.
		String atPeriodEnd = PlanStub.status("ended", 0).replace("\"fetchedAt\":\"2027-01-14T09:00:00Z\"",
			"\"fetchedAt\":\"2027-02-02T09:00:00Z\"");
		assertTrue(new PlanPanel(state(linked(atPeriodEnd)), "a", u -> { }, ZoneOffset.UTC).text()
			.contains("Your plan ended on 1 February 2027."));
	}

	private static PlanClient.Failure failure(int status, String code) {
		return new PlanClient.Failure(status, code, "x");
	}

	@Test
	void eachFailureIsReadByItsStatusAndCode() {
		assertEquals(PlanPanel.Trouble.UNREACHABLE, PlanPanel.trouble(failure(0, null)));
		assertEquals(PlanPanel.Trouble.BUSY, PlanPanel.trouble(failure(429, "plan_rate_limited")));
		assertEquals(PlanPanel.Trouble.FAULT, PlanPanel.trouble(failure(500, "plan_unavailable")));
		assertEquals(PlanPanel.Trouble.FAULT, PlanPanel.trouble(failure(503, null)), "a fault is never a refusal");
		assertEquals(PlanPanel.Trouble.SIGN_IN, PlanPanel.trouble(failure(401, "plan_token_invalid")));
		assertEquals(PlanPanel.Trouble.NOT_FOUND, PlanPanel.trouble(failure(404, "plan_not_found")));
		assertEquals(PlanPanel.Trouble.REFUSED, PlanPanel.trouble(failure(403, "plan_forbidden")));
		java.util.Set<String> words = new java.util.HashSet<>();
		for (PlanPanel.Trouble t : PlanPanel.Trouble.values()) words.add(PlanPanel.words(t));
		assertEquals(PlanPanel.Trouble.values().length, words.size(), "each has its own line");
	}

	@Test
	void pastDueBeyondItsGraceReadsAsPaused() {
		java.time.Instant now = java.time.Instant.parse("2027-01-20T00:00:00Z");
		String within = PlanStub.status("past_due", 10).replace("\"graceUntil\":null", "\"graceUntil\":\"2027-01-27T00:00:00Z\"");
		String beyond = PlanStub.status("past_due", 10).replace("\"graceUntil\":null", "\"graceUntil\":\"2027-01-17T00:00:00Z\"");
		assertFalse(PlanPanel.graceOver(tau.plan.PlanStatus.parse(within), now));
		assertTrue(PlanPanel.graceOver(tau.plan.PlanStatus.parse(beyond), now));
		assertTrue(PlanPanel.graceOver(tau.plan.PlanStatus.parse(PlanStub.status("past_due", 10)), now),
			"with no date there is no until to show");
	}

	@Test
	void billingThatCannotOpenSaysSoAndOpensNothing() throws Exception {
		List<String> opened = new ArrayList<>();
		PlanPanel p = new PlanPanel(state(linked(PlanStub.status("active", 10))), "a", opened::add, ZoneOffset.UTC);
		p.openBilling().join();
		assertTrue(opened.isEmpty(), "no silent fallback to the site");
		assertEquals(PlanPanel.BILLING_FAILED, p.problem());
	}

	@Test
	void aSignUpThatCannotReachTheServiceSaysSoAndOpensNothing() throws Exception {
		List<String> opened = new ArrayList<>();
		PlanPanel p = new PlanPanel(state(new PlanStub.Memory()), "a", opened::add, ZoneOffset.UTC);
		p.startLink().join();
		assertTrue(opened.isEmpty());
		assertEquals(PlanPanel.words(PlanPanel.Trouble.UNREACHABLE), p.problem());
	}

	@Test
	void choosingHowLongASignInLastsWritesATokenThatLong() throws Exception {
		PlanStub.Memory mem = linked(PlanStub.status("active", 10));
		PlanState st = state(mem);
		PlanPanel p = new PlanPanel(st, "a", u -> { }, ZoneOffset.UTC);
		javax.swing.JComboBox<?> box = (javax.swing.JComboBox<?>) find(p, "plan-token-hours");
		assertEquals(24, box.getSelectedItem());
		java.util.concurrent.CountDownLatch changed = new java.util.concurrent.CountDownLatch(1);
		st.addListener(changed::countDown);
		box.setSelectedItem(4);
		assertTrue(changed.await(10, java.util.concurrent.TimeUnit.SECONDS));
		assertEquals(4, st.tokenHours());
		assertNotNull(mem.token);
	}

	private static java.awt.Component find(java.awt.Container c, String name) {
		for (java.awt.Component k : c.getComponents()) {
			if (name.equals(k.getName())) return k;
			java.awt.Component f = k instanceof java.awt.Container cc ? find(cc, name) : null;
			if (f != null) return f;
		}
		return null;
	}
}
