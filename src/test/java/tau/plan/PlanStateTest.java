package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Where the plan stands on this computer: no calls at all while it is off or
 * nothing is linked, the sign-up from code to key, a revoked key, and a cache
 * that is display only.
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
			PlanStub.Memory mem = new PlanStub.Memory();
			mem.key = "tpk_0123456789abcdef0123456789abcdef";
			mem.cache.put("plan.linked", "true");
			mem.cache.put("plan.status", PlanStub.status("active", 5));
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
			PlanStub.Memory mem = new PlanStub.Memory();
			mem.key = "tpk_0123456789abcdef0123456789abcdef";
			mem.cache.put("plan.linked", "true");
			mem.cache.put("plan.status", PlanStub.status("active", 5));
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
			PlanStub.Memory mem = new PlanStub.Memory();
			mem.key = "tpk_0123456789abcdef0123456789abcdef";
			mem.cache.put("plan.linked", "true");
			mem.cache.put("plan.status", PlanStub.status("active", 5));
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
			stub.answer("/v1/link/restore", 200,
				"{\"state\":\"active\",\"planKey\":\"tpk_0123456789abcdef0123456789abcdef\",\"plan\":" + PlanStub.status("active", 5) + "}");
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			assertNull(st.startLink(), "no checkout to open");
			assertEquals(PlanState.Phase.LINKED, st.phase());
			assertEquals("tpk_0123456789abcdef0123456789abcdef", mem.key);
		}
	}

	@Test
	void aSignUpEndsWithTheKeyInTheSecretsAndNothingElseKept() throws Exception {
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
				"{\"state\":\"active\",\"planKey\":\"tpk_0123456789abcdef0123456789abcdef\",\"plan\":" + PlanStub.status("active", 5) + "}");
			assertTrue(st.checkLink());
			assertEquals(PlanState.Phase.LINKED, st.phase());
			assertTrue(st.includedUsable());
			assertEquals("tpk_0123456789abcdef0123456789abcdef", mem.key);
			assertEquals("tpk_…cdef", st.keyHint());
			// The cache holds the status for display; never the key.
			assertFalse(mem.cache.values().stream().anyMatch(v -> v.contains("tpk_")));
			assertTrue(stub.requests.get(1).body().contains("K7QM3D"));
		}
	}

	private static long restores(PlanStub stub) {
		return stub.requests.stream().filter(r -> r.path().equals("/v1/link/restore")).count();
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
			assertNull(mem.key);
		}
	}

	@Test
	void anExpiredSignUpThatWasPaidAfterAllIsLinked() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 200, "{\"code\":\"AAAAAA\",\"checkoutUrl\":\"u\",\"fingerprint\":\"1-2\"}");
			stub.answer("/v1/link/status", 200, "{\"state\":\"expired\"}");
			stub.answer("/v1/link/restore", 200,
				"{\"state\":\"active\",\"planKey\":\"tpk_0123456789abcdef0123456789abcdef\",\"plan\":" + PlanStub.status("active", 0) + "}");
			PlanStub.Memory mem = new PlanStub.Memory();
			PlanState st = state(stub, true, mem);
			st.startLink();
			assertTrue(st.checkLink());
			assertEquals(PlanState.Phase.LINKED, st.phase());
			assertEquals("tpk_0123456789abcdef0123456789abcdef", mem.key);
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

	@Test
	void aRevokedKeyShowsTheRelinkState() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 401, "{\"error\":{\"code\":\"plan_key_invalid\",\"message\":\"plan_key_invalid: x\"}}");
			PlanStub.Memory mem = new PlanStub.Memory();
			mem.key = "tpk_revoked";
			mem.cache.put(PlanState.CACHE_LINKED, "true");
			PlanState st = state(stub, true, mem);
			assertEquals(PlanState.Phase.LINKED, st.phase());
			st.refresh();
			assertEquals(PlanState.Phase.RELINK, st.phase());
			assertFalse(st.includedUsable());
		}
	}

	private static PlanStub.Memory linkedMemory() {
		PlanStub.Memory mem = new PlanStub.Memory();
		mem.key = "tpk_k";
		mem.cache.put(PlanState.CACHE_LINKED, "true");
		mem.cache.put(PlanState.CACHE_STATUS, PlanStub.status("active", 10));
		return mem;
	}

	@Test
	void aClockTheServiceRefusesIsNeverAStoppedLink() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/key/rotate", 401,
				"{\"error\":{\"code\":\"plan_signature_invalid\",\"message\":\"plan_signature_invalid: x\"}}");
			PlanState st = state(stub, true, linkedMemory());
			PlanClient.Failure f = assertThrows(PlanClient.Failure.class, st::rotate);
			assertEquals("plan_signature_invalid", f.code);
			assertEquals(PlanState.Phase.LINKED, st.phase(), "the key still works: only the clock is off");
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
	void aRotatedKeyThatCouldNotBeKeptLeavesTheOldOneInUse() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/key/rotate", 200, "{\"planKey\":\"tpk_fresh\"}");
			PlanStub.Memory mem = linkedMemory();
			String old = mem.key;
			mem.refuseStore = true;
			PlanState st = state(stub, true, mem);
			assertThrows(IllegalStateException.class, st::rotate);
			// The service keeps the old key working for a few minutes: still linked, tried again at the next check.
			assertEquals(old, mem.key);
			assertEquals(PlanState.Phase.LINKED, st.phase());
		}
	}

	@Test
	void aCacheSayingLinkedWithNoKeyIsNotBelieved() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			PlanStub.Memory mem = new PlanStub.Memory();
			mem.cache.put(PlanState.CACHE_LINKED, "true");
			mem.cache.put(PlanState.CACHE_STATUS, PlanStub.status("active", 0));
			PlanState st = state(stub, true, mem);
			assertEquals(PlanState.Phase.RELINK, st.phase());
			assertFalse(st.includedUsable(), "an edited cache offers nothing");
			st.refresh();
			assertEquals(0, stub.count.get());
		}
	}

	@Test
	void theCacheIsShownOfflineAndReplacedByTheService() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			PlanStub.Memory mem = new PlanStub.Memory();
			mem.key = "tpk_k";
			mem.cache.put(PlanState.CACHE_LINKED, "true");
			mem.cache.put(PlanState.CACHE_STATUS, PlanStub.status("active", 99));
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
	void unlinkForgetsTheKeyEvenIfTheServiceIsAway() {
		PlanStub.Memory mem = new PlanStub.Memory();
		mem.key = "tpk_k";
		mem.cache.put(PlanState.CACHE_LINKED, "true");
		PlanSettings s = new PlanSettings(true, "http://127.0.0.1:1", PlanSettings.DEFAULT_SITE, "Plan");
		PlanState st = new PlanState(s, new PlanClient(s, PlanStub.signer()), mem, mem);
		assertThrows(PlanClient.Failure.class, st::unlink);
		assertNull(mem.key);
		assertEquals(PlanState.Phase.FREE, st.phase());
	}
}
