package tau.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** What is asked for during a start, and what becomes of it. */
class WhileStartingTest {

	private static final Runnable FILES = () -> {
	}, JOBS = () -> {
	}, LOCK = () -> {
	};

	private final WhileStarting start = new WhileStarting();

	@Test
	void keepsNothingWhenNothingIsStarting() {
		assertFalse(start.keep(FILES));
		assertFalse(start.keepLock(LOCK));
		assertTrue(start.begin());
		assertNull(start.end(true));
	}

	@Test
	void theLastThingAskedForIsDoneOnceUp() {
		start.begin();
		assertTrue(start.keep(FILES));
		assertTrue(start.keep(JOBS));
		assertFalse(start.begin(), "already starting, so nothing is forgotten");
		assertSame(JOBS, start.end(true));
		assertFalse(start.on());
	}

	@Test
	void aStartThatFailsOrAChangeOfMindDropsIt() {
		start.begin();
		start.keep(FILES);
		assertNull(start.end(false));
		start.begin();
		start.keep(FILES);
		start.forget();
		assertNull(start.end(true));
	}

	@Test
	void lockIsKeptWhateverIsAskedForNextAndHoweverTheStartEnds() {
		for (boolean up : new boolean[] { true, false }) {
			start.begin();
			start.keepLock(LOCK);
			start.keep(FILES);
			start.forget();
			assertTrue(start.locking());
			assertSame(LOCK, start.end(up));
			assertFalse(start.locking());
		}
	}
}
