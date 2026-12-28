package tau.ui.binding;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import convex.core.data.ACell;
import convex.core.data.prim.CVMLong;
import convex.lattice.ALatticeComponent;
import convex.lattice.cursor.Root;
import tau.ui.ReadsLook;

/**
 * The watcher reads a component only while its view is on screen, tells the
 * view of each change once, and lets go of a view that leaves the screen,
 * whether or not Swing said so. A test drives the passes, and decides what is
 * on screen and what is minimised; nothing waits on the clock.
 */
@ReadsLook
class WatcherTest {

	/** A lattice component over a root cursor, counting its reads. */
	private static class Counter extends ALatticeComponent<ACell> {
		final AtomicInteger reads = new AtomicInteger();
		final AtomicBoolean broken = new AtomicBoolean();

		Counter(Root<ACell> root) {
			super(root);
		}

		@Override
		public ACell value() {
			reads.incrementAndGet();
			if (broken.get()) throw new IllegalStateException("unreadable");
			return super.value();
		}
	}

	private final Set<Component> onScreen = ConcurrentHashMap.newKeySet();
	private final Set<Component> minimised = ConcurrentHashMap.newKeySet();
	private final Watcher watcher = new Watcher(false, onScreen::contains, minimised::contains);
	private final Root<ACell> root = Root.create(CVMLong.create(1));
	private final Counter component = new Counter(root);
	private final JPanel view = new JPanel();
	private final List<ACell> seen = new ArrayList<>();

	private Watcher.Watch<ACell> watch() throws Exception {
		List<Watcher.Watch<ACell>> made = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> made.add(watcher.add(view, component::value, seen::add)));
		return made.get(0);
	}

	/** Puts the view on or off screen and tells it, as Swing does. */
	private void show(boolean showing) throws Exception {
		if (showing) onScreen.add(view);
		else onScreen.remove(view);
		SwingUtilities.invokeAndWait(() -> {
			HierarchyEvent e = new HierarchyEvent(view, HierarchyEvent.HIERARCHY_CHANGED, view, null,
				HierarchyEvent.SHOWING_CHANGED);
			for (HierarchyListener l : view.getHierarchyListeners()) l.hierarchyChanged(e);
		});
		settle();
	}

	private void pass() throws Exception {
		watcher.pass();
		settle();
	}

	/** Lets the event thread run what the watcher handed it. */
	private static void settle() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
		});
	}

	@Test
	void aViewOffScreenIsNeverRead() throws Exception {
		watch();
		pass();
		assertEquals(0, watcher.live());
		assertEquals(0, component.reads.get());
		assertTrue(seen.isEmpty());
	}

	@Test
	void aViewOnScreenHearsEachChangeOnce() throws Exception {
		watch();
		show(true);
		assertEquals(1, watcher.live());
		assertEquals(List.of(CVMLong.create(1)), seen, "the value as it comes on screen");
		pass();
		assertEquals(1, seen.size(), "an unchanged value is not told again");
		root.set(CVMLong.create(2));
		pass();
		pass();
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(2)), seen);
	}

	@Test
	void leavingTheScreenStopsTheReads() throws Exception {
		watch();
		show(true);
		show(false);
		assertEquals(0, watcher.live());
		int reads = component.reads.get();
		root.set(CVMLong.create(2));
		pass();
		assertEquals(reads, component.reads.get(), "nothing is read off screen");
		show(true);
		assertEquals(CVMLong.create(2), seen.get(seen.size() - 1), "coming back reads it at once");
	}

	@Test
	void aMissedSwingEventCostsOnePass() throws Exception {
		watch();
		show(true);
		onScreen.remove(view); // gone, and Swing never said
		root.set(CVMLong.create(2));
		pass();
		assertEquals(0, watcher.live(), "the pass found it off screen and let go");
		assertEquals(1, seen.size(), "and told it nothing");
	}

	@Test
	void aMinimisedWindowPausesTheWatch() throws Exception {
		watch();
		show(true);
		minimised.add(view);
		pass(); // finds it minimised
		int reads = component.reads.get();
		root.set(CVMLong.create(2));
		pass();
		assertEquals(reads, component.reads.get(), "nothing is read while minimised");
		assertEquals(1, watcher.live(), "but the watch stays");
		minimised.remove(view);
		pass(); // finds it restored
		pass();
		assertEquals(CVMLong.create(2), seen.get(seen.size() - 1));
	}

	@Test
	void closingEndsTheWatchForGood() throws Exception {
		Watcher.Watch<ACell> watch = watch();
		show(true);
		SwingUtilities.invokeAndWait(watch::close);
		assertEquals(0, watcher.live());
		assertEquals(0, view.getHierarchyListeners().length, "it let go of the view");
		show(true);
		assertEquals(0, watcher.live(), "coming back on screen does not revive it");
	}

	@Test
	void aValueThatGoesLeavesTheViewAsItWas() throws Exception {
		watch();
		show(true);
		root.set(null);
		pass();
		assertEquals(List.of(CVMLong.create(1)), seen, "nothing told when the value goes");
		root.set(CVMLong.create(3));
		pass();
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(3)), seen, "and the value once it is back");
	}

	/** A view that asked is told once that its value has gone, and hears the value again when it returns, even unchanged. */
	@Test
	void aViewThatAskedIsToldItsValueHasGone() throws Exception {
		AtomicInteger gone = new AtomicInteger();
		SwingUtilities.invokeAndWait(() -> watcher.add(view, null, component::value, seen::add, gone::incrementAndGet));
		show(true);
		assertEquals(0, gone.get());
		root.set(null);
		pass();
		pass();
		assertEquals(1, gone.get(), "told once, however many passes find it gone");
		root.set(CVMLong.create(1));
		pass();
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(1)), seen, "the same value coming back is news");
		root.set(null);
		pass();
		assertEquals(2, gone.get(), "and told again when it goes again");
	}

	@Test
	void aViewThatAskedIsToldThereIsNoValueWhenItComesOnScreen() throws Exception {
		root.set(null);
		AtomicInteger gone = new AtomicInteger();
		SwingUtilities.invokeAndWait(() -> watcher.add(view, null, component::value, seen::add, gone::incrementAndGet));
		show(true);
		assertEquals(1, gone.get());
		assertTrue(seen.isEmpty());
	}

	@Test
	void aComponentWithNoValueTellsNothing() throws Exception {
		root.set(null);
		watch();
		show(true);
		assertEquals(1, watcher.live());
		assertTrue(seen.isEmpty());
	}

	@Test
	void anObservationKeepsUpWhateverIsOnScreenUntilClosed() throws Exception {
		List<Watcher.Watch<ACell>> made = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> made.add(watcher.add(null, component::value, seen::add)));
		settle();
		assertEquals(List.of(CVMLong.create(1)), seen, "told at once");
		minimised.add(view);
		root.set(CVMLong.create(2));
		pass();
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(2)), seen, "nothing on screen, and still told");
		SwingUtilities.invokeAndWait(made.get(0)::close);
		root.set(CVMLong.create(3));
		pass();
		assertEquals(2, seen.size(), "until it is closed");
		assertEquals(0, watcher.live());
	}

	@Test
	void aFailedReadKeepsTheLastValue() throws Exception {
		watch();
		show(true);
		component.broken.set(true);
		root.set(CVMLong.create(2));
		try (var logs = tau.ExpectedLogs.warn(Watcher.class, "Could not read a watched lattice component")) {
			pass();
		}
		assertEquals(List.of(CVMLong.create(1)), seen, "nothing told while it cannot be read");
		component.broken.set(false);
		pass();
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(2)), seen, "and the change once it can");
	}

	/** A watch of the component itself, which the lattice tells of changes. */
	private Watcher.Watch<ACell> follow(Component shown) throws Exception {
		List<Watcher.Watch<ACell>> made = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> made.add(watcher.add(shown, component, component::value, seen::add, null)));
		settle();
		return made.get(0);
	}

	private void changes() throws Exception {
		watcher.changes();
		settle();
	}

	@Test
	void aComponentIsReadOnlyWhenItHasChanged() throws Exception {
		follow(view);
		show(true);
		int reads = component.reads.get();
		pass();
		changes();
		assertEquals(reads, component.reads.get(), "nothing changed, nothing read");
		for (int i = 2; i <= 9; i++) root.set(CVMLong.create(i));
		assertEquals(reads, component.reads.get(), "a write reads nothing");
		changes();
		assertEquals(reads + 1, component.reads.get(), "a burst is one read");
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(9)), seen);
	}

	@Test
	@Timeout(30)
	void aSlowReadHoldsUpNoWriter() throws Exception {
		CountDownLatch reading = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		AtomicBoolean slow = new AtomicBoolean();
		SwingUtilities.invokeAndWait(() -> watcher.add(view, component, () -> {
			ACell value = component.value();
			if (slow.get()) {
				reading.countDown();
				try {
					release.await();
				} catch (InterruptedException e) {
					throw new IllegalStateException(e);
				}
			}
			return value;
		}, seen::add, null));
		show(true);
		slow.set(true);
		root.set(CVMLong.create(2));
		Thread reader = Thread.ofVirtual().start(watcher::changes);
		reading.await();
		// The read is held: this thread writes on, and a write that waited for it would never return.
		root.set(CVMLong.create(3));
		root.set(CVMLong.create(4));
		slow.set(false);
		release.countDown();
		reader.join();
		changes();
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(2), CVMLong.create(4)), seen,
			"what was written during the read is read again");
	}

	@Test
	void theLatticeIsLetGoOffScreenAndOnClosing() throws Exception {
		Watcher.Watch<ACell> watch = follow(view);
		assertFalse(watch.subscribed, "not before it is on screen");
		show(true);
		assertTrue(watch.subscribed);
		show(false);
		assertFalse(watch.subscribed);
		root.set(CVMLong.create(2));
		assertFalse(watch.stale, "it hears nothing off screen");
		show(true);
		assertEquals(CVMLong.create(2), seen.get(seen.size() - 1), "coming back reads it at once");
		SwingUtilities.invokeAndWait(watch::close);
		root.set(CVMLong.create(3));
		assertFalse(watch.stale);
	}

	@Test
	void aChangeWhileMinimisedIsReadOnceBack() throws Exception {
		follow(view);
		show(true);
		minimised.add(view);
		pass(); // finds it minimised
		int reads = component.reads.get();
		root.set(CVMLong.create(2));
		changes();
		pass();
		assertEquals(reads, component.reads.get(), "nothing is read while minimised");
		minimised.remove(view);
		pass(); // finds it restored
		settle();
		assertEquals(CVMLong.create(2), seen.get(seen.size() - 1));
	}

	@Test
	void aFailedReadIsTriedAgainAtTheNextPass() throws Exception {
		follow(view);
		show(true);
		component.broken.set(true);
		root.set(CVMLong.create(2));
		try (var logs = tau.ExpectedLogs.warn(Watcher.class, "Could not read a watched lattice component")) {
			changes();
		}
		component.broken.set(false);
		pass();
		assertEquals(List.of(CVMLong.create(1), CVMLong.create(2)), seen);
	}

	@Test
	void whatTheLatticeCannotWatchIsReadOnEveryPass() throws Exception {
		Counter fixed = new Counter(Root.create(CVMLong.create(7))) {
			@Override
			public convex.lattice.Watcher<? extends ALatticeComponent<ACell>> getWatcher() {
				throw new UnsupportedOperationException();
			}
		};
		SwingUtilities.invokeAndWait(() -> watcher.add(view, fixed, fixed::value, seen::add, null));
		show(true);
		int reads = fixed.reads.get();
		pass();
		assertEquals(reads + 1, fixed.reads.get());
	}

	/** A value that comes back while the change from it still waits for a busy event thread must be shown again. */
	@Test
	void aValueThatReturnsWhileTheEventThreadIsBusyIsShown() throws Exception {
		AtomicInteger gone = new AtomicInteger();
		SwingUtilities.invokeAndWait(() -> watcher.add(view, component, component::value, seen::add, gone::incrementAndGet));
		show(true);
		SwingUtilities.invokeAndWait(() -> { // nothing the watcher hands over runs until this returns
			root.set(CVMLong.create(2));
			watcher.changes();
			root.set(CVMLong.create(1));
			watcher.changes();
		});
		settle();
		assertEquals(CVMLong.create(1), seen.get(seen.size() - 1));
		int told = seen.size();
		SwingUtilities.invokeAndWait(() -> {
			root.set(null);
			watcher.changes();
			root.set(CVMLong.create(1));
			watcher.changes();
		});
		settle();
		assertEquals(1, gone.get());
		assertEquals(told + 1, seen.size(), "back after it was told gone");
	}

	@Test
	void aChangeDroppedByMinimisingIsReadOnceBack() throws Exception {
		follow(view);
		show(true);
		SwingUtilities.invokeAndWait(() -> {
			root.set(CVMLong.create(2));
			watcher.changes(); // read, and minimised before it lands
			minimised.add(view);
		});
		settle();
		assertEquals(1, seen.size());
		minimised.remove(view);
		pass(); // finds it restored
		settle();
		assertEquals(CVMLong.create(2), seen.get(seen.size() - 1));
	}

	/** Nothing reads a watch again until its component changes, so one that fails must not cost the others theirs. */
	@Test
	void aFailedReadOrViewCostsTheOthersNothing() throws Exception {
		AtomicBoolean broken = new AtomicBoolean();
		List<ACell> others = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> {
			for (int i = 0; i < 4; i++) {
				watcher.add(view, component, component::value, others::add, null);
				watcher.add(view, component, () -> {
					if (broken.get()) throw new StackOverflowError("a read");
					return component.value();
				}, seen::add, null);
				watcher.add(view, component, component::value, value -> {
					if (broken.get()) throw new StackOverflowError("a view");
				}, null);
			}
		});
		show(true);
		assertEquals(4, others.size());
		broken.set(true);
		root.set(CVMLong.create(2));
		try (var reads = tau.ExpectedLogs.warn(Watcher.class, "Could not read a watched lattice component");
				var views = tau.ExpectedLogs.warn(Watcher.class, "A view failed to take a lattice value")) {
			changes();
		}
		assertEquals(8, others.size());
		broken.set(false);
		pass();
		assertEquals(8, seen.size(), "and those that failed to read are read again");
	}

	/** A callback that opens a dialog runs the event queue inside itself, for as long as the owner leaves it open. */
	@Test
	void aDialogHoldsBackNoOtherView() throws Exception {
		List<ACell> last = new ArrayList<>(List.of(CVMLong.ZERO, CVMLong.ZERO));
		List<ACell> duringDialog = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> {
			for (int i = 0; i < 2; i++) { // whichever comes first opens the dialog
				int mine = i;
				watcher.add(view, component, component::value, value -> {
					last.set(mine, value);
					if (!value.equals(CVMLong.create(2)) || !duringDialog.isEmpty()) return;
					duringDialog.add(value);
					var loop = java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
					SwingUtilities.invokeLater(() -> {
						duringDialog.add(last.get(1 - mine));
						loop.exit();
					});
					loop.enter();
				}, null);
			}
		});
		show(true);
		SwingUtilities.invokeAndWait(() -> { // both views' events are queued before either runs
			root.set(CVMLong.create(2));
			watcher.changes();
		});
		settle(); // the dialog is open, and its last event queued
		settle();
		assertEquals(List.of(CVMLong.create(2), CVMLong.create(2)), duringDialog);
	}

	/** A read that finds nothing may have failed: passes repeat it until it finds something, and changes elsewhere do not. */
	@Test
	void aReadThatFindsNothingIsRepeatedOnlyByPassesUntilItSucceeds() throws Exception {
		AtomicInteger reads = new AtomicInteger();
		SwingUtilities.invokeAndWait(() -> watcher.add(view, component,
			() -> reads.incrementAndGet() < 3 ? null : component.value(), value -> { }, null));
		show(true);
		changes();
		int first = reads.get();
		changes();
		assertEquals(first, reads.get());
		for (int i = 0; i < 5; i++) pass();
		assertEquals(3, reads.get());
	}

	/** With its next pass an hour away, only the change, or a refresh, can have woken the thread. */
	@Test
	void aChangeWakesTheThreadAndARefreshDoesNotWaitForABurst() throws Exception {
		for (boolean gather : new boolean[] { false, true }) {
			root.set(CVMLong.create(1));
			Watcher running = new Watcher(true, onScreen::contains, minimised::contains);
			running.periodMillis = TimeUnit.HOURS.toMillis(1);
			running.gatherMillis = gather ? TimeUnit.HOURS.toMillis(1) : 0;
			running.start();
			try {
				BlockingQueue<ACell> told = new LinkedBlockingQueue<>();
				List<Watcher.Watch<ACell>> made = new ArrayList<>();
				SwingUtilities.invokeAndWait(() -> made.add(running.add(null, component, component::value, told::add, null)));
				assertEquals(CVMLong.create(1), told.poll(10, TimeUnit.SECONDS));
				root.set(CVMLong.create(2));
				if (gather) made.get(0).refresh();
				assertEquals(CVMLong.create(2), told.poll(10, TimeUnit.SECONDS));
			} finally {
				running.stop();
			}
		}
	}
}
