package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/**
 * A plan key copied off this computer stops working at the next daily
 * rotation (once the service's few minutes of overlap end), and no way a
 * rotation can go wrong leaves the computer without a working key: a lost
 * answer, a key that could not be stored, two rotations at once, or a status
 * call that crosses one.
 */
class PlanKeyTheftTest {

	/** A clock the test moves by hand. */
	static final class Hands extends Clock {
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

	/** The service's overlap: how long a rotated key keeps working. */
	static final Duration OVERLAP = Duration.ofMinutes(5);

	/** One Home, its plan service, and its plan state, linked with the service's first key. */
	private static final class Home implements AutoCloseable {
		final PlanClient.Signer signer = PlanStub.signer();
		final KeyService service;
		final PlanStub.Memory mem = new PlanStub.Memory();
		final Hands clock = new Hands();
		final PlanSettings settings;
		final PlanState state;

		Home() throws Exception {
			this(OVERLAP);
		}

		Home(Duration overlap) throws Exception {
			service = new KeyService(convex.auth.did.DID.forKey(signer.keyPair().getAccountKey()).toString(), clock,
				overlap);
			settings = new PlanSettings(true, service.url(), PlanSettings.DEFAULT_SITE, "Plan");
			mem.key = service.current;
			mem.cache.put(PlanState.CACHE_LINKED, "true");
			mem.cache.put(PlanState.CACHE_ROTATED, clock.now.toString());
			state = new PlanState(settings, new PlanClient(settings, signer), mem, mem, clock);
		}

		/** Whether the service takes this computer's key now. */
		boolean keyWorks() throws Exception {
			return status(mem.key);
		}

		boolean status(String key) {
			try {
				new PlanClient(settings, signer).status(key);
				return true;
			} catch (PlanClient.Failure f) {
				return false;
			}
		}

		@Override
		public void close() {
			service.close();
		}
	}

	@Test
	void aCopiedKeyStopsWorkingAfterTheNextRotation() throws Exception {
		try (Home h = new Home()) {
			String copied = h.mem.key;
			assertTrue(h.status(copied), "the copy works until the key rotates");

			h.clock.forward(PlanState.ROTATE_EVERY.minusHours(1));
			assertFalse(h.state.rotateIfDue(), "not yet due");
			assertTrue(h.status(copied));

			h.clock.forward(Duration.ofHours(1));
			assertTrue(h.state.rotateIfDue());
			assertNotEquals(copied, h.mem.key);
			assertTrue(h.keyWorks());
			h.clock.forward(OVERLAP);
			assertFalse(h.status(copied), "the copied key is retired once its overlap ends");
			assertTrue(h.keyWorks());
			assertEquals(PlanState.Phase.LINKED, h.state.phase());
		}
	}

	@Test
	void whoeverHoldsACopiedKeyCannotRotateItAway() throws Exception {
		try (Home h = new Home()) {
			String copied = h.mem.key;
			// Another computer with the key but not the Home's venue key.
			PlanClient thief = new PlanClient(h.settings, PlanStub.signer());
			PlanClient.Failure f = assertThrows(PlanClient.Failure.class, () -> thief.rotate(copied));
			assertEquals("plan_key_shared", f.code);
			assertTrue(h.keyWorks(), "this computer's key is untouched");

			h.clock.forward(Duration.ofDays(1).plus(OVERLAP));
			assertTrue(h.state.rotateIfDue());
			h.clock.forward(OVERLAP);
			assertFalse(h.status(copied));
		}
	}

	@Test
	void aLostRotateAnswerIsAskedForAgainWithTheSameKey() throws Exception {
		try (Home h = new Home()) {
			String old = h.mem.key;
			h.clock.forward(Duration.ofDays(1));
			h.service.loseRotations.set(1);
			assertTrue(h.state.rotateIfDue(), "asked again at once, within the overlap");
			assertEquals(2, h.service.rotations.get());
			assertEquals(h.service.current, h.mem.key);
			h.clock.forward(OVERLAP);
			assertTrue(h.keyWorks());
			assertFalse(h.status(old));
			assertEquals(0, h.service.restores.get());
		}
	}

	@Test
	void rotateAnswersLostUntilTheOldKeyStoppedEndInARestore() throws Exception {
		try (Home h = new Home()) {
			String old = h.mem.key;
			h.clock.forward(Duration.ofDays(1));
			h.service.loseRotations.set(2);
			assertFalse(h.state.rotateIfDue());
			assertEquals(old, h.mem.key, "nothing kept while no answer came");
			assertEquals(PlanState.Phase.LINKED, h.state.phase());

			// By the next check the old key's overlap has passed: the service refuses it, and Tau restores.
			h.clock.forward(Duration.ofHours(1));
			assertFalse(h.status(old));
			assertTrue(h.state.rotateIfDue());
			assertEquals(1, h.service.restores.get());
			assertTrue(h.keyWorks());
			assertEquals(PlanState.Phase.LINKED, h.state.phase());
		}
	}

	@Test
	void aKeyThatCouldNotBeStoredLeavesTheOldOneWorkingAndIsReplacedLater() throws Exception {
		try (Home h = new Home()) {
			String old = h.mem.key;
			h.clock.forward(Duration.ofDays(1));
			h.mem.refuseStore = true;
			assertFalse(h.state.rotateIfDue());
			assertEquals(old, h.mem.key);
			assertTrue(h.keyWorks(), "the old key works through its overlap");
			assertEquals(PlanState.Phase.LINKED, h.state.phase());

			h.mem.refuseStore = false;
			h.clock.forward(Duration.ofMinutes(1));
			assertTrue(h.state.rotateIfDue(), "unfinished, so the next check rotates again, a day old or not");
			assertTrue(h.keyWorks());
			h.clock.forward(OVERLAP);
			assertFalse(h.status(old));
		}
	}

	@Test
	void rotateNowThatCouldNotKeepItsKeyIsFinishedAtTheNextCheck() throws Exception {
		try (Home h = new Home()) {
			String old = h.mem.key;
			h.mem.refuseStore = true;
			assertThrows(IllegalStateException.class, h.state::rotate);
			h.mem.refuseStore = false;
			h.clock.forward(Duration.ofMinutes(1));
			assertTrue(h.state.rotateIfDue(), "the key is not a day old, but the rotation is unfinished");
			h.clock.forward(OVERLAP);
			assertFalse(h.status(old));
			assertTrue(h.keyWorks());
		}
	}

	@Test
	void aStatusRefusedWhileARotationIsUnfinishedRestoresTheLink() throws Exception {
		try (Home h = new Home()) {
			h.clock.forward(Duration.ofDays(1));
			h.mem.refuseStore = true;
			assertFalse(h.state.rotateIfDue());
			h.mem.refuseStore = false;
			// The overlap passes before the next check: the key here is refused.
			h.clock.forward(OVERLAP);
			h.state.refresh();
			assertEquals(PlanState.Phase.LINKED, h.state.phase(), "never a stopped link");
			assertNotNull(h.state.status());
			assertEquals(1, h.service.restores.get());
			assertTrue(h.keyWorks());
		}
	}

	@Test
	void aRestoreThatCannotFinishLeavesTheComputerLinkedAndIsTriedAgain() throws Exception {
		try (Home h = new Home()) {
			h.clock.forward(Duration.ofDays(1));
			h.mem.refuseStore = true;
			assertFalse(h.state.rotateIfDue());
			h.mem.refuseStore = false;
			h.clock.forward(OVERLAP);
			h.service.restoreFault.set(500);
			h.state.refresh();
			assertEquals(PlanState.Phase.LINKED, h.state.phase(), "a fault at the service is never a stopped link");
			assertTrue(h.state.offline());

			h.clock.forward(Duration.ofHours(1));
			assertTrue(h.state.rotateIfDue(), "the next check restores");
			assertEquals(PlanState.Phase.LINKED, h.state.phase());
			assertTrue(h.keyWorks());
		}
	}

	@Test
	void anUnfinishedRotationIsTriedAgainWhileItsOldKeyStillWorks() throws Exception {
		try (Home h = new Home()) {
			assertEquals(PlanState.CHECK_EVERY, h.state.nextCheck());
			h.clock.forward(Duration.ofDays(1));
			h.mem.refuseStore = true;
			assertFalse(h.state.rotateIfDue());
			assertTrue(h.state.nextCheck().compareTo(OVERLAP) < 0, "the next try comes inside the overlap");
			h.mem.refuseStore = false;
			h.clock.forward(h.state.nextCheck());
			assertTrue(h.state.rotateIfDue());
			assertEquals(0, h.service.restores.get(), "finished with a rotation, never a restore");
			assertEquals(PlanState.CHECK_EVERY, h.state.nextCheck());
		}
	}

	@Test
	void anEndedPlansKeyIsNotRotatedOnATimer() throws Exception {
		try (Home h = new Home()) {
			h.service.planState = "ended";
			h.state.refresh();
			h.clock.forward(Duration.ofDays(2));
			int before = h.service.requests.get();
			assertFalse(h.state.rotateIfDue());
			assertEquals(before, h.service.requests.get());
			assertNotEquals(PlanState.Phase.RELINK, h.state.phase(), "the ended page stays the ended page");
		}
	}

	@Test
	void aRefusedKeyWithNoRotationUnderWayStillShowsTheRelinkState() throws Exception {
		try (Home h = new Home()) {
			// A key the service no longer takes (revoked elsewhere): no restore is tried behind the owner's back.
			h.mem.key = "tpk_revoked";
			h.state.refresh();
			assertEquals(PlanState.Phase.RELINK, h.state.phase());
			assertEquals(0, h.service.restores.get());
		}
	}

	@Test
	void twoRotationsAtOnceEndWithOneWorkingKey() throws Exception {
		try (Home h = new Home()) {
			h.clock.forward(Duration.ofDays(1));
			CountDownLatch go = new CountDownLatch(1);
			Thread timer = new Thread(() -> {
				try {
					go.await();
					h.state.rotateIfDue();
				} catch (Exception e) {
					// the other one rotated
				}
			});
			Thread button = new Thread(() -> {
				try {
					go.await();
					h.state.rotate();
				} catch (Exception e) {
					// the other one rotated
				}
			});
			timer.start();
			button.start();
			go.countDown();
			timer.join(10_000);
			button.join(10_000);
			assertEquals(h.service.current, h.mem.key, "the key kept is the one the service has");
			h.clock.forward(OVERLAP);
			assertTrue(h.keyWorks(), "still working once every older key has stopped");
			assertEquals(PlanState.Phase.LINKED, h.state.phase());
		}
	}

	@Test
	void aStatusCallThatCrossesARotationIsNeverAStoppedLink() throws Exception {
		// A service with no overlap (as it was before the overlap): the old key stops as the new one is issued.
		try (Home h = new Home(Duration.ZERO)) {
			h.clock.forward(Duration.ofDays(1));
			CountDownLatch rotated = new CountDownLatch(1);
			// The status call leaves with the old key; a rotation finishes before the service reads it.
			h.service.beforeStatus = key -> {
				Thread t = new Thread(() -> {
					try {
						h.state.rotateIfDue();
					} catch (Exception e) {
						// the assertion below says what happened
					}
					rotated.countDown();
				});
				t.start();
				try {
					assertTrue(rotated.await(10, TimeUnit.SECONDS));
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			};
			h.state.refresh();
			assertEquals(PlanState.Phase.LINKED, h.state.phase(), "the refused old key was the one before the rotation");
			assertNotNull(h.state.status());
			assertTrue(h.keyWorks());
		}
	}

	@Test
	void noCheckCallsTheServiceWhileThePlanIsOffOrNothingIsLinked() throws Exception {
		Hands clock = new Hands();
		try (KeyService service = new KeyService("did:key:none", clock, OVERLAP)) {
			clock.forward(Duration.ofDays(30));
			for (boolean enabled : new boolean[] { false, true }) {
				PlanSettings s = new PlanSettings(enabled, service.url(), PlanSettings.DEFAULT_SITE, "Plan");
				PlanStub.Memory mem = new PlanStub.Memory();
				PlanState st = new PlanState(s, new PlanClient(s, PlanStub.signer()), mem, mem, clock);
				assertFalse(st.rotateIfDue());
			}
			assertEquals(0, service.requests.get());
		}
	}

	@Test
	void aKeyLinkedBeforeRotationsWereRecordedRotatesAtTheFirstCheck() throws Exception {
		try (Home h = new Home()) {
			h.mem.cache.remove(PlanState.CACHE_ROTATED);
			assertTrue(h.state.rotateIfDue());
			assertNotNull(h.mem.cache.get(PlanState.CACHE_ROTATED));
			assertTrue(h.keyWorks());
		}
	}

	@Test
	void aKeyIsReplacedWellWithinTheServicesDay() {
		// The service refuses a key older than a day (keyMaxAgeSeconds); with an hourly check, a running Tau stays under it.
		assertTrue(PlanState.ROTATE_EVERY.plus(Duration.ofHours(1)).compareTo(Duration.ofHours(24)) < 0);
	}

	@Test
	void aKeyTheServiceRefusedAsOutOfDateIsRenewedAtOnce() throws Exception {
		try (Home h = new Home()) {
			String old = h.mem.key;
			h.clock.forward(Duration.ofDays(3)); // asleep: no timed check ran
			assertTrue(h.state.renewExpired());
			assertNotEquals(old, h.mem.key);
			assertTrue(h.keyWorks());
			assertEquals(1, h.service.rotations.get());
			assertEquals(PlanState.Phase.LINKED, h.state.phase());
		}
	}

	@Test
	void callsRefusedTogetherRenewTheKeyOnce() throws Exception {
		try (Home h = new Home()) {
			h.clock.forward(Duration.ofDays(2));
			assertTrue(h.state.renewExpired());
			assertFalse(h.state.renewExpired(), "the second refusal finds a key replaced a moment ago");
			assertEquals(1, h.service.rotations.get());
			h.clock.forward(Duration.ofMinutes(2));
			assertTrue(h.state.renewExpired(), "a later refusal renews again");
		}
	}

	@Test
	void callsRefusedAtTheSameMomentRenewTheKeyOnce() throws Exception {
		try (Home h = new Home()) {
			h.clock.forward(Duration.ofDays(2));
			CountDownLatch asking = new CountDownLatch(1);
			CountDownLatch answer = new CountDownLatch(1);
			h.service.beforeRotate = () -> {
				asking.countDown();
				try {
					answer.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			};
			CompletableFuture<Boolean> first = CompletableFuture.supplyAsync(h.state::renewExpired);
			asking.await();
			// The second refusal arrives while the first renewal waits for its key.
			Thread second = new Thread(h.state::renewExpired);
			second.start();
			while (second.getState() != Thread.State.BLOCKED && second.isAlive()) Thread.onSpinWait();
			answer.countDown();
			assertTrue(first.get(10, TimeUnit.SECONDS));
			second.join();
			assertEquals(1, h.service.rotations.get(), "the second finds the key the first has just renewed");
		}
	}

	@Test
	void renewingCallsNothingWhileThePlanIsOffOrNothingIsLinked() throws Exception {
		Hands clock = new Hands();
		try (KeyService service = new KeyService("did:key:none", clock, OVERLAP)) {
			for (boolean enabled : new boolean[] { false, true }) {
				PlanSettings s = new PlanSettings(enabled, service.url(), PlanSettings.DEFAULT_SITE, "Plan");
				PlanStub.Memory mem = new PlanStub.Memory();
				PlanState st = new PlanState(s, new PlanClient(s, PlanStub.signer()), mem, mem, clock);
				assertFalse(st.renewExpired());
			}
			assertEquals(0, service.requests.get());
		}
	}
}
