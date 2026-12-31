package tau.ui.rooms;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.rooms.Rooms;

/** A room's form comes back with what was typed when saving it fails, and only then. Headless. */
class RoomDialogsTest {

	private final List<String> said = new ArrayList<>();
	private final CountDownLatch over = new CountDownLatch(1);
	private volatile boolean here = true;

	/** Runs the form, cancelled once asked more than {@code cancelAfter} times, its saves ending as {@code ends} say, for up to {@code seconds}. */
	private void run(int seconds, int cancelAfter, Exception... ends) throws Exception {
		String name = "Launch";
		var left = new ArrayDeque<>(List.of(ends));
		int[] asked = { 0 };
		SwingUtilities.invokeAndWait(() -> RoomDialogs.save(() -> {
			said.add("asked");
			if (++asked[0] <= cancelAfter) return true;
			over.countDown();
			return false;
		}, () -> name, () -> () -> {
			if (!left.isEmpty()) throw left.poll();
			return new Rooms.Room("id", name, null, "", false, false, 0, 0);
		}, room -> {
			said.add("saved " + room.name());
			over.countDown();
		}, why -> said.add("warned"), () -> here));
		over.await(seconds, TimeUnit.SECONDS);
		SwingUtilities.invokeAndWait(() -> { });
	}

	@Test
	void aSaveThatFailsAsksAgainWithWhatWasTyped() throws Exception {
		run(20, 5, new java.io.IOException("The Home is busy"), new java.io.IOException("Still busy"));
		assertEquals(List.of("asked", "warned", "asked", "warned", "asked", "saved Launch"), said);
	}

	@Test
	void cancellingAfterAFailureEndsIt() throws Exception {
		run(20, 1, new java.io.IOException("The Home is busy"));
		assertEquals(List.of("asked", "warned", "asked"), said);
	}

	@Test
	void aRoomThatHasGoneIsNotAskedAboutAgain() throws Exception {
		run(1, 5, new covia.exception.NotFoundException("Room", "id"));
		assertEquals(List.of("asked", "warned"), said);
	}

	@Test
	void nothingComesUpOnceTheOwnerHasLeft() throws Exception {
		here = false;
		run(1, 5, new java.io.IOException("The Home is busy"));
		assertEquals(List.of("asked"), said);
	}
}
