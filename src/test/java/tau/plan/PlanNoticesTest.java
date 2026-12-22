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
		venue.clientAs(did); // registers this local user, as the app does for its owner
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
		for (String passing : new String[] { "(HTTP 429, plan_rate_limited: x)", "(HTTP 500, plan_unavailable: x)",
			"(HTTP 503, plan_upstream_unavailable: x)" }) {
			assertFalse(s.notices().failed(failed(s.did(), passing)).get(10, TimeUnit.SECONDS),
				"a passing failure stops nothing and keeps the day's note: " + passing);
		}
		assertFalse(s.notices().failed(failed("did:key:z6MkSomeoneElse", REFUSED)).get(10, TimeUnit.SECONDS),
			"the venue's own helpers are not the owner's tasks");
		assertEquals(0, notes(shared.venue(), s.did()));
	}

	@Test
	void aRealAgentTurnRefusedForWantOfATokenLeavesANote() throws Exception {
		EmbeddedVenue venue = shared.venue();
		Setup s = setup("plan-notices-agent");
		java.util.concurrent.CompletableFuture<Boolean> raised = new java.util.concurrent.CompletableFuture<>();
		java.util.function.Consumer<Job> listener = j -> {
			if (covia.grid.Status.FAILED.equals(j.getStatus())) s.notices().failed(j).thenAccept(r -> {
				if (r) raised.complete(true);
			});
		};
		venue.engine().jobs().addJobUpdateListener(listener);
		try {
			tau.chat.ChatSession chat = new tau.chat.ChatSession(venue.clientAs(s.did()), new tau.AppConfig.Chat(
				"plan-notices-agent", tau.AppConfig.DEFAULT_OPERATION, IncludedModels.OPERATION, "Echo the user."));
			assertThrows(Exception.class, () -> chat.send("one"));
			venue.clientAs(s.did()).run("v/ops/agent/update", Maps.of(Fields.AGENT_ID, "plan-notices-agent", Fields.CONFIG,
				Maps.of("model", "anthropic/claude-haiku-5.5", "apiKey", IncludedModels.TOKEN_REF))).get(30, TimeUnit.SECONDS);
			assertThrows(Exception.class, () -> chat.send("two"));
			assertTrue(raised.get(30, TimeUnit.SECONDS), "a failed job of the owner's agent carried the plan's refusal");
			assertEquals(1, notes(venue, s.did()));
		} finally {
			venue.engine().jobs().removeJobUpdateListener(listener);
		}
	}

	private static final String TOKEN_REFUSED = "LLM call failed: (HTTP 401, plan_token_expired: This token expired.)";

	@Test
	void aTokenThatIsReplacedLeavesNoNote() throws Exception {
		Setup s = setup("plan-notices-expired");
		java.util.concurrent.atomic.AtomicInteger replaced = new java.util.concurrent.atomic.AtomicInteger();
		s.notices().onTokenRefused(() -> {
			replaced.incrementAndGet();
			return null;
		});
		assertFalse(s.notices().failed(failed(s.did(), TOKEN_REFUSED)).get(10, TimeUnit.SECONDS));
		assertEquals(1, replaced.get());
		assertEquals(0, notes(shared.venue(), s.did()));
		assertTrue(s.notified().isEmpty());
	}

	@Test
	void aSignInTheServiceKeepsRefusingLeavesTheDaysNote() throws Exception {
		Setup s = setup("plan-notices-refused");
		s.notices().onTokenRefused(() -> PlanRefusal.SIGN_IN_REFUSED);
		assertTrue(s.notices().failed(failed(s.did(), TOKEN_REFUSED)).get(10, TimeUnit.SECONDS));
		assertEquals(1, notes(shared.venue(), s.did()));
	}

	@Test
	void anotherIdentitysRefusedTokenReplacesNothingHere() throws Exception {
		Setup s = setup("plan-notices-expired-other");
		s.notices().onTokenRefused(() -> fail("not this owner's token"));
		assertFalse(s.notices().failed(failed("did:key:someone-else", TOKEN_REFUSED)).get(10, TimeUnit.SECONDS));
	}
}
