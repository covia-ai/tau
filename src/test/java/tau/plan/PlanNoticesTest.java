package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.api.Fields;
import covia.grid.Job;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.OwnAsks;
import tau.SharedVenue;

/**
 * Work that runs without the owner and is refused by the plan leaves one
 * Inbox note a day, and one notification, unless the chat showed the card.
 */
class PlanNoticesTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final String REFUSED = "LLM call failed: (HTTP 402, plan_limit_reached: Monthly limit)";

	private static Job failed(String caller, String error) {
		return Job.create(Maps.of(Fields.STATUS, covia.grid.Status.FAILED, Fields.ERROR, error, Fields.CALLER, caller,
			Fields.ID, convex.core.data.Blob.fromHex("0102")));
	}

	private static int notes(EmbeddedVenue venue, String did) {
		int n = 0;
		for (OwnAsks.Open o : OwnAsks.open(venue.engine(), Strings.create(did))) {
			if (PlanNotices.TITLE.equals(String.valueOf(o.record().get(covia.grid.hitl.Hitl.TITLE)))) n++;
		}
		return n;
	}

	private record Setup(PlanNotices notices, List<String> notified, AtomicReference<Instant> now, String did) {
	}

	private static Setup setup(String name) {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of(name).userDID(venue.did());
		List<String> notified = new CopyOnWriteArrayList<>();
		AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2027-01-14T09:00:00Z"));
		PlanNotices n = new PlanNotices(venue.engine(), () -> did, () -> null, notified::add, now::get, 0);
		return new Setup(n, notified, now, did);
	}

	@Test
	void aRefusalWithNobodyThereLeavesOneNoteADay() throws Exception {
		Setup s = setup("plan-notices-daily");
		assertTrue(s.notices().failed(failed(s.did(), REFUSED)).get(10, TimeUnit.SECONDS));
		assertFalse(s.notices().failed(failed(s.did() + ":a:writer", REFUSED)).get(10, TimeUnit.SECONDS),
			"one a day, whichever agent");
		assertEquals(1, notes(shared.venue(), s.did()));
		assertEquals(1, s.notified().size(), "and one notification");

		s.now().set(Instant.parse("2027-01-15T00:00:01Z"));
		assertTrue(s.notices().failed(failed(s.did(), REFUSED)).get(10, TimeUnit.SECONDS), "a new UTC day");
		assertEquals(2, notes(shared.venue(), s.did()));
	}

	@Test
	void aRefusalTheChatShowedLeavesNoNote() throws Exception {
		Setup s = setup("plan-notices-chat");
		s.notices().shownInChat();
		assertFalse(s.notices().failed(failed(s.did(), REFUSED)).get(10, TimeUnit.SECONDS));
		assertEquals(0, notes(shared.venue(), s.did()));
		assertTrue(s.notified().isEmpty());
	}

	@Test
	void onlyThePlansFailuresOfTheOwnersOwnWorkCount() throws Exception {
		Setup s = setup("plan-notices-other");
		assertFalse(s.notices().failed(failed(s.did(), "HTTP 500 upstream")).get(10, TimeUnit.SECONDS));
		assertFalse(s.notices().failed(failed("did:key:z6MkSomeoneElse", REFUSED)).get(10, TimeUnit.SECONDS),
			"the venue's own helpers are not the owner's tasks");
		assertEquals(0, notes(shared.venue(), s.did()));
	}
}
