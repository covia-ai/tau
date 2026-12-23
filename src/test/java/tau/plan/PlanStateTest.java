package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import convex.auth.jwt.JWT;
import convex.core.data.Strings;
import convex.core.lang.RT;

/**
 * Where the plan stands on this computer: no calls at all while it is off or
 * nothing is linked, the sign-up from code to token, how the token is renewed and recovers, and a
 * cache that is display only.
 */
class PlanStateTest {

	private static PlanState state(PlanStub stub, boolean enabled, PlanStub.Memory mem) {
		PlanSettings s = new PlanSettings(enabled, stub.url(), PlanSettings.DEFAULT_SITE, "Plan");
		return new PlanState(s, new PlanClient(s, PlanStub.signer()), mem, mem);
	}

	@Test
	void offOrUnlinkedMakesNoCalls() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState off = state(stub, false, mem);
			off.refresh();
			assertEquals(PlanState.Phase.FREE, off.phase());
			assertFalse(off.includedUsable());
			assertThrows(IllegalStateException.class, off::startLink);

			PlanState free = state(stub, true, mem);
			free.refresh();
			free.refresh();
			assertEquals(PlanState.Phase.FREE, free.phase());
			assertEquals(0, stub.count.get(), "a free install never contacts the plan service");
		}
	}

	@Test
	void anOpenPlanPageSeesACancelMadeInTheBrowserByItself() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 200, PlanStub.status("active", 5));
			PlanStub.Memory mem = PlanStub.Memory.linked(PlanStub.status("active", 5));
			PlanState st = state(stub, true, mem);
			java.util.concurrent.CountDownLatch ended = new java.util.concurrent.CountDownLatch(1);
			st.addListener(() -> {
				if (st.status() != null && st.status().state() == PlanStatus.State.ENDED) ended.countDown();
			});
			st.watch(java.time.Duration.ofMillis(50));
			try {
				assertTrue(st.watching());
				// The owner cancels in the browser; nothing in Tau is touched.
				stub.answer("/v1/plan", 200, PlanStub.status("ended", 5));
				assertTrue(ended.await(5, java.util.concurrent.TimeUnit.SECONDS), "the page turns to Ended by itself");
			} finally {
				st.unwatch();
			}
			assertFalse(st.watching());
			Thread.sleep(200); // a read already under way when the watch stopped finishes
			int after = stub.count.get();
			Thread.sleep(300);
			assertEquals(after, stub.count.get(), "no reads once the page is gone");
		}
	}

	@Test
	void aTimedReadThatFindsNothingNewRedrawsNothing() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			// The same plan each time, read at a later moment.
			stub.answer("/v1/plan", 200, PlanStub.status("active", 5).replace("2027-01-14T09:00:00Z", "2027-01-14T09:05:00Z"));
			PlanStub.Memory mem = PlanStub.Memory.linked(PlanStub.status("active", 5));
			PlanState st = state(stub, true, mem);
			java.util.concurrent.atomic.AtomicInteger heard = new java.util.concurrent.atomic.AtomicInteger();
			st.addListener(heard::incrementAndGet);
			st.watch(java.time.Duration.ofMillis(30));
			try {
				long until = System.currentTimeMillis() + 5000;
				while (stub.count.get() < 3 && System.currentTimeMillis() < until) Thread.sleep(20);
				assertTrue(stub.count.get() >= 3, "the watch kept reading");
				assertEquals(0, heard.get(), "the same plan read again redraws nothing");
			} finally {
				st.unwatch();
			}
			st.refresh();
			assertEquals(1, heard.get(), "a refresh asked for still tells its listeners, as a refusal card waits for it");
		}
	}

	@Test
	void aTimedReadThatFindsTheServiceStillDownRedrawsOnce() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 503, "{\"error\":{\"code\":\"plan_upstream_unavailable\",\"message\":\"busy\"}}");
			PlanStub.Memory mem = PlanStub.Memory.linked(PlanStub.status("active", 5));
			PlanState st = state(stub, true, mem);
			java.util.concurrent.atomic.AtomicInteger heard = new java.util.concurrent.atomic.AtomicInteger();
			st.addListener(heard::incrementAndGet);
			st.watch(java.time.Duration.ofMillis(30));
			try {
				long until = System.currentTimeMillis() + 5000;
				while (stub.count.get() < 4 && System.currentTimeMillis() < until) Thread.sleep(20);
				assertTrue(stub.count.get() >= 4, "the watch kept reading");
				assertTrue(st.offline(), "shown offline");
				assertEquals(1, heard.get(), "going offline redraws once; staying offline redraws nothing");
			} finally {
				st.unwatch();
			}
		}
	}

	@Test
	void watchingAFreeOrOffPlanMakesNoCalls() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState off = state(stub, false, mem);
			off.watch(java.time.Duration.ofMillis(20));
			assertFalse(off.watching(), "the plan is off: no timer at all");
			PlanState free = state(stub, true, mem);
			free.watch(java.time.Duration.ofMillis(20));
			Thread.sleep(200);
			free.unwatch();
			assertEquals(0, stub.count.get(), "a free install never contacts the plan service");
		}
	}

	@Test
	void signingUpWhenThisTauAlreadyHasAPlanRestoresItAndOpensNoCheckout() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 409,
				"{\"error\":{\"code\":\"plan_already_active\",\"message\":\"plan_already_active: x\"}}");
			stub.answer("/v1/plan", 200, PlanStub.status("active", 5));
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			assertNull(st.startLink(), "no checkout to open");
			assertEquals(PlanState.Phase.LINKED, st.phase());
			assertModelToken(mem);
		}
	}

	@Test
	void aSignUpEndsWithATokenInTheSecretsAndNothingElseKept() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 200,
				"{\"code\":\"K7QM3D\",\"checkoutUrl\":\"https://x/link/K7QM3D\",\"expiresAt\":\"2027-01-14T09:15:00Z\",\"fingerprint\":\"8F2A-41C9\"}");
			stub.answer("/v1/link/status", 200, "{\"state\":\"pending\"}");
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			st.startLink();
			assertEquals(PlanState.Phase.WAITING, st.phase());
			assertFalse(st.checkLink(), "pending keeps waiting");

			stub.answer("/v1/link/status", 200,
				"{\"state\":\"active\",\"plan\":" + PlanStub.status("active", 5) + "}");
			assertTrue(st.checkLink());
			assertEquals(PlanState.Phase.LINKED, st.phase());
			assertTrue(st.includedUsable());
			assertModelToken(mem);
			// The cache holds the status for display; never the token.
			assertFalse(mem.cache.containsValue(mem.token));
			assertTrue(stub.requests.get(1).body().contains("K7QM3D"));
		}
	}

	/** The stored token is for model calls alone. */
	private static void assertModelToken(PlanStub.Memory mem) {
		assertEquals("model/use", RT.getIn(JWT.verifyPublic(Strings.create(mem.token)), "scope").toString());
	}

	private static long restores(PlanStub stub) {
		return stub.requests.stream().filter(r -> r.path().equals("/v1/plan")).count();
	}

	@Test
	void anExpiredSignUpWithNoPlanGoesBackToFreeAfterOneRestore() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 200, "{\"code\":\"AAAAAA\",\"checkoutUrl\":\"u\",\"fingerprint\":\"1-2\"}");
			stub.answer("/v1/link/status", 200, "{\"state\":\"expired\"}");
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			st.startLink();
			assertTrue(st.checkLink());
			assertEquals(PlanState.Phase.FREE, st.phase());
			assertEquals(1, restores(stub), "a plan paid late is looked for once");
			assertSame(PlanState.STOPPED_WAITING, st.notice(), "Tau never claims the charge from its own wait");
			assertNull(mem.token);
		}
	}

	@Test
	void anExpiredSignUpThatWasPaidAfterAllIsLinked() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 200, "{\"code\":\"AAAAAA\",\"checkoutUrl\":\"u\",\"fingerprint\":\"1-2\"}");
			stub.answer("/v1/link/status", 200, "{\"state\":\"expired\"}");
			stub.answer("/v1/plan", 200, PlanStub.status("active", 0));
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			st.startLink();
			assertTrue(st.checkLink());
			assertEquals(PlanState.Phase.LINKED, st.phase());
			assertModelToken(mem);
			assertNull(st.notice());
		}
	}

	@Test
	void stoppingTheWaitLooksForAPlanOnceAndOnlyThenGoesBackToFree() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 200, "{\"code\":\"AAAAAA\",\"checkoutUrl\":\"u\",\"fingerprint\":\"1-2\"}");
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			st.startLink();
			st.stopWaiting();
			assertEquals(PlanState.Phase.FREE, st.phase());
			assertEquals(1, restores(stub));
			assertSame(PlanState.STOPPED_WAITING, st.notice());
		}
	}

	@Test
	void aPollThatCannotReachTheServiceShowsOfflineAndKeepsWaiting() throws Exception {
		PlanStub stub = new PlanStub();
		stub.answer("/v1/link/start", 200, "{\"code\":\"AAAAAA\",\"checkoutUrl\":\"u\",\"fingerprint\":\"1-2\"}");
		PlanStub.Memory mem = new PlanStub.Memory();
		PlanState st = state(stub, true, mem);
		st.startLink();
		stub.close();
		assertFalse(st.pollOnce(), "an unreachable poll does not end the wait");
		assertTrue(st.offline());
		assertEquals(PlanState.Phase.WAITING, st.phase());
	}

	private static PlanStub.Memory linkedMemory() {
		return PlanStub.Memory.linked(PlanStub.status("active", 10));
	}

	/** A linked computer whose clock is {@code clock}, with its first token written. */
	private static PlanState linked(PlanStub stub, PlanStub.Memory mem, Clock clock) {
		PlanSettings s = new PlanSettings(true, stub.url(), PlanSettings.DEFAULT_SITE, "Plan");
		PlanState st = new PlanState(s, new PlanClient(s, SAM, PlanClient.ANSWER_TIMEOUT, clock), mem, mem);
		st.renewIfDue();
		return st;
	}

	private static final PlanClient.Signer SAM = PlanStub.signer();

	/** A clock the test moves by hand. */
	private static final class Hands extends Clock {
		volatile Instant now = Instant.parse("2027-01-14T09:00:00Z");

		void forward(Duration d) {
			now = now.plus(d);
		}

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	}

	private static Instant ends(PlanStub.Memory mem) {
		return Instant.ofEpochSecond(PlanStub.seconds(JWT.verifyPublic(Strings.create(mem.token)), "exp"));
	}

	@Test
	void theTokenIsReplacedInItsLastQuarterWithNoCallAtAll() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			Hands clock = new Hands();
			PlanStub.Memory mem = linkedMemory();
			PlanState st = linked(stub, mem, clock);
			String first = mem.token;
			assertEquals(clock.now.plus(Duration.ofDays(1)), ends(mem), "a day by default");
			clock.forward(Duration.ofHours(18));
			assertFalse(st.renewIfDue(), "a quarter is left");
			clock.forward(Duration.ofMinutes(1));
			assertTrue(st.renewIfDue());
			assertNotEquals(first, mem.token);
			assertEquals(clock.now.plus(Duration.ofDays(1)), ends(mem));
			mem.token = "tpk_from_an_older_build";
			assertTrue(st.renewIfDue(), "anything that is not Tau's own token is replaced");
			assertEquals(0, stub.count.get());
		}
	}

	@Test
	void theOwnerChoosesHowLongATokenLastsUpToADay() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			Hands clock = new Hands();
			PlanStub.Memory mem = linkedMemory();
			PlanState st = linked(stub, mem, clock);
			st.setTokenHours(2);
			assertEquals(clock.now.plus(Duration.ofHours(2)), ends(mem), "written at once");
			assertEquals(2, linked(stub, mem, clock).tokenHours(), "and kept for the next start");
			st.setTokenHours(1000);
			assertEquals(clock.now.plus(Duration.ofDays(1)), ends(mem));
			st.setTokenHours(0);
			assertEquals(1, st.tokenHours());
			mem.cache.put(PlanState.CACHE_HOURS, "a while");
			assertEquals(PlanState.MAX_HOURS, st.tokenHours());
		}
	}

	@Test
	void nothingIsWrittenWhileThePlanIsOffOrNothingIsLinked() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			for (boolean enabled : new boolean[] { false, true }) {
				PlanStub.Memory mem = new PlanStub.Memory();
				PlanState st = state(stub, enabled, mem);
				assertFalse(st.renewIfDue());
				st.setTokenHours(4);
				assertEquals(PlanRefusal.NOT_LINKED, st.tokenRefused());
				assertNull(mem.token);
			}
			assertEquals(0, stub.count.get());
		}
	}

	@Test
	void aTokenThatRanOutWhileTheComputerSleptIsReplacedByOneTheServiceTakes() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/models", 200, "{\"models\":[]}");
			Hands clock = new Hands();
			stub.clock = clock;
			PlanStub.Memory mem = linkedMemory();
			PlanState st = linked(stub, mem, clock);
			String old = mem.token;
			clock.forward(Duration.ofDays(3)); // asleep: no timed look ran
			assertNull(st.tokenRefused(), "the message can be sent again");
			assertNotEquals(old, mem.token);
			assertEquals(mem.token, stub.requests.getLast().token());
			int calls = stub.count.get();
			assertNull(st.tokenRefused(), "a call refused with it finds the token already replaced");
			assertEquals(calls, stub.count.get());
		}
	}

	@Test
	void aWrongClockIsRememberedForTheNextStart() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/models", 200, "{\"models\":[]}");
			stub.answer("/v1/plan", 200, PlanStub.status("active", 5));
			// An hour fast, so a token for a day lasts longer than the service takes.
			Clock fast = PlanClientTest.off(Duration.ofHours(1));
			PlanStub.Memory mem = linkedMemory();
			assertNull(linked(stub, mem, fast).tokenRefused());
			assertRightLifetime(mem);

			PlanStub.Memory next = linkedMemory();
			next.cache.putAll(mem.cache);
			linked(stub, next, fast);
			assertRightLifetime(next);
		}
	}

	/** The stored token ends a day from now by the right time, whatever this computer's clock says. */
	private static void assertRightLifetime(PlanStub.Memory mem) {
		Duration left = Duration.between(Instant.now(), ends(mem));
		assertTrue(left.minusDays(1).abs().compareTo(Duration.ofMinutes(1)) < 0, left.toString());
	}

	@Test
	void readingThePlanWithASlowClockPutsTheTokenForModelCallsRightToo() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 200, PlanStub.status("active", 5));
			PlanStub.Memory mem = linkedMemory();
			PlanState st = linked(stub, mem, PlanClientTest.off(Duration.ofHours(-30)));
			st.refresh();
			assertRightLifetime(mem);
		}
	}

	@Test
	void aSignInRefusedTwiceIsNeverAStoppedLink() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/models", 200, "{\"models\":[]}");
			stub.answer("/v1/plan", 200, PlanStub.status("active", 5));
			PlanState st = linked(stub, linkedMemory(), Clock.systemUTC());
			stub.refuseAll = true;
			assertEquals(PlanRefusal.SIGN_IN_REFUSED, st.tokenRefused());
			assertTrue(st.signInRefused());
			assertEquals(PlanState.Phase.LINKED, st.phase());
			stub.refuseAll = false;
			st.refresh();
			assertFalse(st.signInRefused());
		}
	}

	@Test
	void aRenewalThatCannotReachTheServiceStopsNothing() throws Exception {
		PlanStub stub = new PlanStub();
		PlanState st = linked(stub, linkedMemory(), Clock.systemUTC());
		stub.close();
		assertNull(st.tokenRefused(), "nobody knows yet: no lasting refusal to tell the owner about");
		assertTrue(st.offline());
		assertFalse(st.signInRefused());
	}

	@Test
	void anIdentityTheServiceHasNoPlanForIsNotLinked() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 404, "{\"error\":{\"code\":\"plan_not_found\",\"message\":\"x\"}}");
			PlanStub.Memory mem = linkedMemory();
			PlanState st = linked(stub, mem, Clock.systemUTC());
			st.refresh();
			assertEquals(PlanState.Phase.FREE, st.phase());
			assertSame(PlanState.NO_PLAN, st.notice());
			assertNull(mem.token);
			assertFalse(st.includedUsable());
		}
	}

	@Test
	void anEndedPlanIsNoPlanToLink() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 200, PlanStub.status("ended", 0));
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			assertEquals(404, assertThrows(PlanClient.Failure.class, st::restore).status);
			assertEquals(PlanState.Phase.FREE, st.phase());
			assertNull(mem.token);
		}
	}

	@Test
	void aPlanWhoseTokenCouldNotBeStoredIsNotShownAsLinked() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 200, PlanStub.status("active", 0));
			PlanStub.Memory mem = new PlanStub.Memory();
			mem.refuseStore = true;
			PlanState st = state(stub, true, mem);
			st.restore();
			assertEquals(PlanState.Phase.FREE, st.phase());
			assertNotNull(st.notice());
		}
	}

	@Test
	void aStatusTheServiceCouldNotGiveShowsTheCachedOneAsOffline() throws Exception {
		for (int status : new int[] { 500, 429 }) {
			try (PlanStub stub = new PlanStub()) {
				stub.answer("/v1/plan", status, "{\"error\":{\"code\":\"plan_unavailable\",\"message\":\"x\"}}");
				PlanState st = state(stub, true, linkedMemory());
				st.refresh();
				assertTrue(st.offline(), status + " is not a current status");
				assertEquals(PlanState.Phase.LINKED, st.phase());
			}
		}
	}

	@Test
	void theCacheIsShownOfflineAndReplacedByTheService() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			PlanStub.Memory mem = PlanStub.Memory.linked(PlanStub.status("active", 99));
			PlanState st = state(stub, true, mem);
			assertEquals(99, st.status().monthPercent());
			stub.answer("/v1/plan", 200, PlanStub.status("past_due", 40));
			st.refresh();
			assertEquals(40, st.status().monthPercent());
			assertEquals(PlanStatus.State.PAST_DUE, st.status().state());
			assertTrue(st.includedUsable(), "past due keeps working through its grace");
		}
	}

	@Test
	void unlinkForgetsTheTokenAndTellsNoOne() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			PlanStub.Memory mem = linkedMemory();
			PlanState st = linked(stub, mem, Clock.systemUTC());
			assertNotNull(mem.token);
			st.unlink();
			assertNull(mem.token);
			assertEquals(PlanState.Phase.FREE, st.phase());
			assertFalse(st.renewIfDue(), "and none is written after");
			assertEquals(0, stub.count.get());
		}
	}
}
