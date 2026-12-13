package tau.soak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.soak.StallWatch.Event;
import tau.soak.StallWatch.FreezeEnded;
import tau.soak.StallWatch.FreezeStarted;
import tau.soak.StallWatch.Gap;

/** Freezes against sleeps, judged from the wall clock alone, with no pauses and no Swing. */
class StallWatchTest {

	private static final long TICK = 250;
	private final StallWatch watch = new StallWatch(2_000, 1_000);
	private final List<Event> events = new ArrayList<>();
	private long now = 1_000_000;

	/** The watchdog's loop: tick, then post a ping when none is out. */
	private void tick() {
		events.addAll(watch.tick(now));
		if (watch.shouldPing()) watch.pinged(now);
	}

	private void ticksFor(long millis) {
		for (long end = now + millis; now < end;) {
			now += TICK;
			tick();
		}
	}

	@Test
	void aPromptEventThreadIsNoFreeze() {
		tick();
		for (int i = 0; i < 20; i++) {
			now += TICK;
			events.addAll(watch.answered(now - TICK + 5));
			tick();
		}
		assertTrue(events.isEmpty(), events.toString());
		assertEquals(5, watch.takeMaxLatency());
		assertEquals(0, watch.takeMaxLatency(), "taking the maximum starts the next interval afresh");
	}

	@Test
	void anUnansweredPingWhileTheWatchdogKeepsTimeIsAFreeze() {
		tick();
		long sent = now;
		ticksFor(1_750);
		assertTrue(events.isEmpty(), "under the threshold: " + events);
		ticksFor(250);
		assertEquals(List.of(new FreezeStarted(sent)), events, "reported once it crosses the threshold");
		ticksFor(3_000);
		assertEquals(1, events.size(), "a freeze is reported once while it lasts");
		events.addAll(watch.answered(now));
		assertEquals(new FreezeEnded(sent, now - sent), events.get(1));
		assertEquals(now - sent, watch.takeMaxLatency());
	}

	@Test
	void aSleepIsAGapAndNeverAFreeze() {
		tick();
		long before = now;
		now += 3_600_000; // the computer slept for an hour with a ping out
		tick();
		events.addAll(watch.answered(now + 10));
		assertEquals(List.of(new Gap(before, now)), events);
		assertFalse(events.stream().anyMatch(e -> e instanceof FreezeStarted));
	}

	@Test
	void aShortWholeProcessPauseRestartsThePingsClock() {
		tick();
		ticksFor(1_500);
		long before = now;
		now += 1_500; // the watchdog itself was late: the whole process stood still
		tick();
		ticksFor(1_500);
		assertEquals(List.of(new Gap(before, now - 1_500)), events,
			"the pause is a gap; the ping's 4.5 s includes it, so no freeze yet");
		ticksFor(500);
		assertTrue(events.get(1) instanceof FreezeStarted, "2 s of its own after the pause is a freeze: " + events);
	}

	@Test
	void aFreezeThatOutlastsTheRunIsStillReported() {
		tick();
		ticksFor(10_000);
		assertEquals(1, events.stream().filter(e -> e instanceof FreezeStarted).count());
		assertFalse(watch.shouldPing(), "one ping out at a time");
	}

	@Test
	void anAnswerAfterASleepBeforeTheWatchdogWakesIsNoLatency() {
		tick();
		now += 3_600_000; // the event thread runs the ping before the watchdog's first tick after waking
		events.addAll(watch.answered(now));
		assertTrue(events.isEmpty(), events.toString());
		assertEquals(0, watch.takeMaxLatency(), "the hour asleep is not the event thread's");
	}
}
