package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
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
import tau.Notifications;
import tau.OwnAsks;
import tau.SharedVenue;
import tau.ui.settings.SettingsScreen;

/**
 * Work that runs without the owner and is refused by the plan leaves one
 * Inbox notice a day, unless the chat showed the card.
 */
class PlanNoticesTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final String REFUSED = "LLM call failed: (HTTP 402, plan_limit_reached: Monthly limit)";

	private static Job failed(String caller, String error) {
		return Job.create(Maps.of(Fields.STATUS, covia.grid.Status.FAILED, Fields.ERROR, error, Fields.CALLER, caller,
			Fields.ID, convex.core.data.Blob.fromHex("0102")));
	}

	private static List<Notifications.Notice> told(EmbeddedVenue venue, String did) {
		return new Notifications.Source(venue.engine(), did, did).project().notices();
	}

	private record Setup(PlanNotices notices, AtomicReference<Instant> now, String did) {
	}

	private static Setup setup(String name) {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of(name).userDID(venue.did());
		venue.clientAs(did); // registers this local user, as the app does for its owner
		AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2027-01-14T09:00:00Z"));
		PlanNotices n = new PlanNotices(venue.engine(), () -> did, () -> null, now::get, 0);
		return new Setup(n, now, did);
	}

	@Test
	void aRefusalWithNobodyThereLeavesOneNoteADay() throws Exception {
		Setup s = setup("plan-notices-daily");
		assertTrue(s.notices().failed(failed(s.did(), REFUSED)).get(10, TimeUnit.SECONDS));
		assertFalse(s.notices().failed(failed(s.did() + ":g:writer", REFUSED)).get(10, TimeUnit.SECONDS),
			"one a day, whichever agent");
		Notifications.Notice first = told(shared.venue(), s.did()).get(0);
		assertEquals(PlanNotices.TITLE, first.title());
		assertEquals("settings/" + SettingsScreen.step(SettingsScreen.Tab.PLAN), first.place());
		assertEquals(0, OwnAsks.open(shared.venue().engine(), Strings.create(s.did())).size(), "nothing waits for the owner");

		s.now().set(Instant.parse("2027-01-15T00:00:01Z"));
		assertTrue(s.notices().failed(failed(s.did() + ":g:writer", REFUSED)).get(10, TimeUnit.SECONDS),
			"a new UTC day, and an agent's work is the owner's");
		List<Notifications.Notice> now = told(shared.venue(), s.did());
		assertEquals(1, now.size(), "in place of the last day's");
		assertNotEquals(first.id(), now.get(0).id(), "and news again, in the same words");
	}

	@Test
	void aRefusalTheChatShowedLeavesNoNote() throws Exception {
		Setup s = setup("plan-notices-chat");
		s.notices().shownInChat();
		assertFalse(s.notices().failed(failed(s.did(), REFUSED)).get(10, TimeUnit.SECONDS));
		assertEquals(List.of(), told(shared.venue(), s.did()));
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
		assertFalse(s.notices().failed(failed(s.did() + ":else", REFUSED)).get(10, TimeUnit.SECONDS),
			"nor is someone whose name begins the same");
		assertEquals(List.of(), told(shared.venue(), s.did()));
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
			assertEquals(1, told(venue, s.did()).size());
		} finally {
			venue.engine().jobs().removeJobUpdateListener(listener);
		}
	}

	@Test
	void itTellsOnlyOfAFailedJobThePlanStopped() {
		Setup s = setup("plan-notices-tells");
		assertTrue(s.notices().tells(failed(s.did(), REFUSED)));
		assertFalse(s.notices().tells(failed(s.did(), "HTTP 500 upstream")), "not the plan's");
		assertFalse(s.notices().tells(failed(s.did(), "(HTTP 429, plan_rate_limited: x)")), "a passing refusal");
		assertFalse(s.notices().tells(Job.create(Maps.of(Fields.STATUS, covia.grid.Status.REJECTED, Fields.ERROR, REFUSED,
			Fields.CALLER, s.did()))), "it follows failed jobs alone");
	}

	private static final String TOKEN_REFUSED = "LLM call failed: (HTTP 401, plan_token_expired: This token expired.)";

	@Test
	void aTokenThatIsReplacedLeavesNoNotice() throws Exception {
		Setup s = setup("plan-notices-expired");
		java.util.concurrent.atomic.AtomicInteger replaced = new java.util.concurrent.atomic.AtomicInteger();
		s.notices().onTokenRefused(() -> {
			replaced.incrementAndGet();
			return null;
		});
		assertFalse(s.notices().failed(failed(s.did(), TOKEN_REFUSED)).get(10, TimeUnit.SECONDS));
		assertEquals(1, replaced.get());
		assertEquals(List.of(), told(shared.venue(), s.did()));
	}

	@Test
	void aSignInTheServiceKeepsRefusingLeavesTheDaysNotice() throws Exception {
		Setup s = setup("plan-notices-refused");
		s.notices().onTokenRefused(() -> PlanRefusal.SIGN_IN_REFUSED);
		assertTrue(s.notices().failed(failed(s.did(), TOKEN_REFUSED)).get(10, TimeUnit.SECONDS));
		assertEquals(1, told(shared.venue(), s.did()).size());
	}

	@Test
	void anotherIdentitysRefusedTokenReplacesNothingHere() throws Exception {
		Setup s = setup("plan-notices-expired-other");
		s.notices().onTokenRefused(() -> fail("not this owner's token"));
		assertFalse(s.notices().failed(failed("did:key:someone-else", TOKEN_REFUSED)).get(10, TimeUnit.SECONDS));
	}
}
