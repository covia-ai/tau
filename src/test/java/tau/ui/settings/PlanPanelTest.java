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
		PlanStub.Memory mem = new PlanStub.Memory();
		mem.key = "tpk_0123456789abcdef0123456789abcdef";
		mem.cache.put("plan.linked", "true");
		mem.cache.put("plan.status", status);
		return mem;
	}

	@Test
	void freeOffersTheWayInAndTheSitesPlanPage() {
		List<String> opened = new ArrayList<>();
		PlanPanel p = new PlanPanel(state(new PlanStub.Memory()), "did:key:z6MkX:u:sam", opened::add, ZoneOffset.UTC);
		String text = p.text();
		assertTrue(text.contains("Get Plan"));
		assertTrue(text.contains("I already have a plan"));
		assertFalse(text.contains("Manage billing"));
		assertFalse(text.contains("tpk_"));
	}

	@Test
	void paidShowsUsageControlsAndBillingButNeverTheWholeKey() {
		PlanPanel p = new PlanPanel(state(linked(PlanStub.status("active", 85))), "did:key:z6MkX:u:sam", u -> { },
			ZoneOffset.UTC);
		String text = p.text();
		assertTrue(text.contains("85%"));
		assertTrue(text.contains("Manage billing"));
		assertTrue(text.contains("Unlink this computer"));
		assertTrue(text.contains("Renews 1 February 2027"));
		assertFalse(text.contains("0123456789abcdef0123456789abcdef"), "the key is shown by its last characters only");
	}

	@Test
	void eachOtherStateHasItsOwnPage() {
		String pastDue = PlanStub.status("past_due", 10).replace("\"graceUntil\":null", "\"graceUntil\":\"2027-01-17T00:00:00Z\"");
		assertTrue(new PlanPanel(state(linked(pastDue)), "a", u -> { }, ZoneOffset.UTC).text().contains("Update card"));
		String paused = PlanStub.status("paused", 10).replace("\"pausedReason\":null", "\"pausedReason\":\"unpaid\"");
		assertTrue(new PlanPanel(state(linked(paused)), "a", u -> { }, ZoneOffset.UTC).text().contains("paused"));
		String ended = new PlanPanel(state(linked(PlanStub.status("ended", 0))), "a", u -> { }, ZoneOffset.UTC).text();
		assertTrue(ended.contains("Get Plan"), "an ended plan offers the way back in");

		PlanStub.Memory noKey = linked(PlanStub.status("active", 0));
		noKey.key = null;
		assertTrue(new PlanPanel(state(noKey), "a", u -> { }, ZoneOffset.UTC).text().contains("Link again"));
	}
}
