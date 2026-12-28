package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.EventQueue;
import java.awt.AWTEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import tau.ui.EventThread;

/** Parts of a window built when they are asked for, or in turn once it is up. */
class LaterTest {

	@Test
	void builtOnceAndPutInItsPlaceWhenAskedFor() throws Exception {
		EventThread.get(() -> {
			List<Object> placed = new ArrayList<>();
			Later<?>[] self = new Later<?>[1];
			Later<Object> part = new Later<>(Object::new, p -> {
				assertSame(p, self[0].get(), "it can be asked for while it is being placed");
				placed.add(p);
			});
			self[0] = part;
			assertFalse(part.built());
			Object first = part.get();
			assertTrue(part.built());
			assertSame(first, part.get());
			assertEquals(List.of(first), placed);
			return null;
		});
	}

	@Test
	void theRestAreBuiltInOrderEachInAnEventOfItsOwn() throws Exception {
		List<String> built = new ArrayList<>();
		List<AWTEvent> events = new ArrayList<>();
		CountDownLatch last = new CountDownLatch(1);
		EventThread.get(() -> {
			Later<String> asked = later("asked", built, events), a = later("a", built, events), b = later("b", built, events);
			Later<String> end = new Later<>(() -> {
				last.countDown();
				return "end";
			});
			Later.buildInTurn(List.of(a, asked, b, end));
			assertTrue(built.isEmpty(), "not in this event");
			asked.get();
			return null;
		});
		assertTrue(last.await(20, TimeUnit.SECONDS));
		EventThread.get(() -> {
			assertEquals(List.of("asked", "a", "b"), built);
			assertEquals(3, events.stream().distinct().count());
			return null;
		});
	}

	private static Later<String> later(String name, List<String> built, List<AWTEvent> events) {
		return new Later<>(() -> {
			built.add(name);
			events.add(EventQueue.getCurrentEvent());
			return name;
		});
	}
}
