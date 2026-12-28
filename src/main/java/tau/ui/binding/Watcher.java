package tau.ui.binding;

import java.awt.Component;
import java.awt.Frame;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.lattice.ALatticeComponent;
import convex.lattice.cursor.MissingValueException;

/**
 * Keeps views up to date with the lattice components they show. A view wraps
 * its domain component with one call, {@link #watch}, and is told on the event
 * thread whenever the component's value changes.
 *
 * <p>One thread serves every watch. The lattice says when a watched component
 * has changed, on the thread that wrote it, and there the watcher does the
 * least it can: it marks the watch and wakes its own thread, which reads the
 * value and hands it to the event thread. A burst of changes is one read, no
 * sooner than {@link #GATHER_MILLIS} after the last. What names no component,
 * or one the lattice cannot watch, is read on every pass instead; the next
 * pass starts a full period after the last one finished, so a slow pass
 * stretches the cycle rather than piling passes up. Values are compared as
 * cells, which is cheap. A component with no value, such as a
 * record that has gone, tells a view nothing unless the view asked to be told
 * it has {@linkplain #watch(Component, ALatticeComponent, Consumer, Runnable)
 * gone}: without that it keeps what it showed.
 *
 * <p>A watch exists only while its view is on screen: it joins when Swing says
 * the view is showing and leaves when it is not, whether the page changed, the
 * view was replaced or the window went to the tray or closed. While the window
 * is minimised the watch stays but reads nothing. Each batch checks every
 * watch's view again on the event thread, so a missed Swing event costs at
 * most one pass. Closing a watch ({@link Watch#close}) ends it for good: a view
 * given another component closes the old watch.
 *
 * <p>What is not a view, such as a notification that something has arrived,
 * {@link #observe observes} instead: on the same thread, but live from the
 * call until it is closed, whatever is on screen.
 */
public final class Watcher {

	private static final Logger log = LoggerFactory.getLogger(Watcher.class);

	/** How long after one pass the next starts. */
	static final long PERIOD_MILLIS = 1000;
	/**
	 * How long a read of what has changed puts off the next. The first change
	 * after a quiet spell is read at once; a chat turn makes several a second,
	 * and a view may do real work for each it is told of.
	 */
	static final long GATHER_MILLIS = 1000;

	private static final Watcher SHARED = startShared();

	private final Set<Watch<?>> live = ConcurrentHashMap.newKeySet();
	private final Thread thread; // null when a test drives the passes
	/** Some watch is marked, and the thread knows or has been woken. Set by whichever thread wrote to the lattice. */
	private final AtomicBoolean marked = new AtomicBoolean();
	/** A view asked for a read now, which does not wait for a burst to gather. */
	private volatile boolean asked;
	private volatile boolean stopped;
	/** How long after one pass the next starts; a test may put it off to see what wakes the thread. */
	long periodMillis = PERIOD_MILLIS;
	long gatherMillis = GATHER_MILLIS;
	final Predicate<Component> showing;
	final Predicate<Component> minimised;

	/**
	 * @param threaded  whether to start the thread that reads, or false for a
	 *                  test that calls {@link #pass} and {@link #changes} itself
	 * @param showing   whether a view is on screen
	 * @param minimised whether a view's window is minimised
	 */
	Watcher(boolean threaded, Predicate<Component> showing, Predicate<Component> minimised) {
		this.showing = Objects.requireNonNull(showing);
		this.minimised = Objects.requireNonNull(minimised);
		this.thread = threaded ? new Thread(this::run, "tau-watcher") : null;
	}

	private static Watcher startShared() {
		Watcher watcher = new Watcher(true, Component::isShowing, Watcher::inMinimisedWindow);
		watcher.start();
		return watcher;
	}

	void start() {
		thread.setDaemon(true);
		thread.start();
	}

	/** Ends the thread: for tests. The shared watcher runs as long as Tau does. */
	void stop() {
		stopped = true;
		LockSupport.unpark(thread);
	}

	/** The watcher's thread: sleeps until the next pass is due or something is marked. */
	private void run() {
		long period = TimeUnit.MILLISECONDS.toNanos(periodMillis);
		long gather = TimeUnit.MILLISECONDS.toNanos(gatherMillis);
		long passed = System.nanoTime();
		long read = passed - gather;
		while (!stopped) {
			long now = System.nanoTime();
			long wait = passed + period - now;
			if (wait <= 0) {
				boolean changed = pass();
				passed = System.nanoTime();
				if (changed) read = passed;
				continue;
			}
			if (marked.get()) {
				long gathering = read + gather - now;
				if (asked || gathering <= 0) {
					changes();
					read = System.nanoTime();
					continue;
				}
				wait = Math.min(wait, gathering);
			}
			LockSupport.parkNanos(this, wait);
		}
	}

	private static boolean inMinimisedWindow(Component view) {
		return SwingUtilities.getWindowAncestor(view) instanceof Frame frame
			&& (frame.getExtendedState() & Frame.ICONIFIED) != 0;
	}

	/**
	 * Calls {@code changed} on the event thread with {@code component}'s value
	 * while {@code view} is on screen: first when it comes on screen, then
	 * whenever the value changes. While the component has no value it is not
	 * called, so the view keeps what it last showed. Call on the event thread.
	 */
	public static <V extends ACell> Watch<V> watch(Component view, ALatticeComponent<V> component,
			Consumer<? super V> changed) {
		return SHARED.add(view, component, component::value, changed, null);
	}

	/**
	 * As {@link #watch(Component, ALatticeComponent, Consumer)}, and calls
	 * {@code gone} on the event thread when the component has no value: once
	 * when a value it showed goes away, or when there is none the first time the
	 * view comes on screen. A value that returns is given to {@code changed} again, even
	 * the same one. For a view of one record, which must not go on showing a
	 * record that has been deleted as if it were still there.
	 */
	public static <V extends ACell> Watch<V> watch(Component view, ALatticeComponent<V> component,
			Consumer<? super V> changed, Runnable gone) {
		return SHARED.add(view, component, component::value, changed, Objects.requireNonNull(gone));
	}

	/**
	 * As {@link #watch(Component, ALatticeComponent, Consumer)} for a view of
	 * a part of {@code component}, or of something worked out from it alone:
	 * {@code read} is called when the component changes. It runs on the
	 * watcher's thread, so it must only read.
	 */
	public static <V extends ACell> Watch<V> watch(Component view, ALatticeComponent<?> component, Supplier<V> read,
			Consumer<? super V> changed) {
		return SHARED.add(view, component, read, changed, null);
	}

	/**
	 * As {@link #watch(Component, ALatticeComponent, Consumer)} for a view of
	 * more than one component: {@code read} combines their values into one,
	 * and runs on the watcher's thread, so it must only read. It is called on
	 * every pass, so prefer a component where there is one.
	 */
	public static <V extends ACell> Watch<V> watch(Component view, Supplier<V> read, Consumer<? super V> changed) {
		return SHARED.add(view, read, changed);
	}

	/**
	 * As {@link #watch(Component, ALatticeComponent, Consumer)} for a view that
	 * reads its component itself as it paints: a change revalidates and
	 * repaints it.
	 */
	public static Watch<?> watch(Component view, ALatticeComponent<?> component) {
		return SHARED.add(view, component, component::value, value -> {
			view.revalidate();
			view.repaint();
		}, null);
	}

	/**
	 * Calls {@code changed} on the event thread with what {@code read} returns,
	 * from now until the watch is closed, whatever is on screen: at once, then
	 * whenever the value changes. For what must keep up while the window is
	 * minimised or in the tray, such as noticing that something has arrived;
	 * {@code read} may combine several components. Call on the event thread.
	 */
	public static <V extends ACell> Watch<V> observe(Supplier<V> read, Consumer<? super V> changed) {
		return SHARED.add(null, read, changed);
	}

	/** As {@link #observe(Supplier, Consumer)} for one component, read when it changes rather than on every pass. */
	public static <V extends ACell> Watch<V> observe(ALatticeComponent<V> component, Consumer<? super V> changed) {
		return SHARED.add(null, component, component::value, changed, null);
	}

	/**
	 * {@code component}'s value, or null where it has none: a component
	 * bound to a place nothing has been written to, such as a record that has
	 * gone, reports that by throwing.
	 */
	public static <V extends ACell> V valueOf(ALatticeComponent<V> component) {
		try {
			return component.value();
		} catch (MissingValueException e) {
			return null;
		}
	}

	/** A watch of {@code view}, or with no view one that observes until closed. */
	<V extends ACell> Watch<V> add(Component view, Supplier<V> read, Consumer<? super V> changed) {
		return add(view, null, read, changed, null);
	}

	/**
	 * As {@link #add(Component, Supplier, Consumer)}, reading when
	 * {@code source} changes, or on every pass when it is null, and telling
	 * {@code gone}, when it is not null, that there is no value.
	 */
	<V extends ACell> Watch<V> add(Component view, ALatticeComponent<?> source, Supplier<V> read,
			Consumer<? super V> changed, Runnable gone) {
		Watch<V> watch = new Watch<>(this, view, source, read, changed, gone);
		if (view == null) {
			join(watch);
		} else {
			view.addHierarchyListener(watch.listener);
			if (showing.test(view)) join(watch);
		}
		return watch;
	}

	/** How many watches are live: their views are on screen, or they observe. */
	int live() {
		return live.size();
	}

	/** Event thread: the watch's view has come on screen; read it now. */
	void join(Watch<?> watch) {
		if (watch.closed || !live.add(watch)) return;
		watch.active = watch.view == null || !minimised.test(watch.view);
		watch.subscribe(); // before the read, so that no change falls between them
		refresh(watch);
	}

	/** Event thread: the watch's view has left the screen, or the watch has closed. */
	void leave(Watch<?> watch) {
		live.remove(watch);
		watch.unsubscribe();
	}

	/**
	 * Something marked a watch. Runs on whichever thread wrote to the lattice,
	 * which may hold a claim others wait for: it takes no lock, reads nothing
	 * and never waits.
	 */
	void mark() {
		if (marked.compareAndSet(false, true) && thread != null) LockSupport.unpark(thread);
	}

	/** Reads {@code watch} now, on the watcher's thread, rather than at the next pass. */
	void refresh(Watch<?> watch) {
		if (thread == null) post(List.of(watch.sample()));
		else {
			watch.stale = true;
			asked = true;
			marked.set(true);
			LockSupport.unpark(thread);
		}
	}

	/**
	 * One pass over every live watch, reading those that are not told of
	 * changes, and any marked, and checking that each view is still on screen.
	 * On the watcher's thread, or a test's. Returns whether any was marked.
	 */
	boolean pass() {
		return read(true);
	}

	/** Reads the watches marked since they were last read. On the watcher's thread, or a test's. */
	void changes() {
		read(false);
	}

	private boolean read(boolean all) {
		boolean changed = false;
		// Lowered before the marks are read: a change from here on raises it again.
		marked.set(false);
		asked = false;
		try {
			List<Runnable> work = new ArrayList<>();
			for (Watch<?> watch : live) {
				changed |= watch.stale && watch.subscribed && watch.active;
				if (watch.stale || (all && (watch.retry || !watch.subscribed))) work.add(watch.sample());
				else if (all) work.add(watch::check);
			}
			post(work);
		} catch (Throwable t) {
			// A pass must never end the thread that serves every view.
			log.warn("A watcher pass failed", t);
		}
		return changed;
	}

	private static void post(List<Runnable> work) {
		if (work.isEmpty()) return;
		SwingUtilities.invokeLater(() -> {
			for (Runnable step : work) {
				try {
					step.run();
				} catch (Throwable t) {
					log.warn("A view failed to take a lattice value", t); // the other views still have theirs to come
				}
			}
		});
	}

	/**
	 * One view's watch on one component, or an observation with no view. Ends
	 * when closed; a view's watch leaves and rejoins the watcher as the view
	 * leaves and comes back on screen.
	 */
	public static final class Watch<V extends ACell> implements AutoCloseable {
		private final Watcher watcher;
		final Component view; // null for an observation
		/** What says when to read again, or null to read on every pass. */
		private final ALatticeComponent<?> source;
		/** Event thread. Weak, so a watch nobody closed does not outlive the last hold on it. */
		private convex.lattice.Watch subscription;
		/** Whether the lattice says when {@link #source} changes. */
		volatile boolean subscribed;
		/** The lattice says the value has changed since it was last read, or a view has asked. */
		volatile boolean stale;
		/** The last read came to nothing, so the next pass reads again. */
		volatile boolean retry;
		private final Supplier<V> read;
		private final Consumer<? super V> changed;
		/** Told that there is no value, or null for a view that keeps what it showed. */
		private final Runnable gone;
		/** Event thread: {@link #gone} has been told, and no value has come since. */
		private boolean absent;
		final HierarchyListener listener;
		/** False while the view's window is minimised: nothing is read. */
		volatile boolean active = true;
		volatile boolean closed;
		private volatile V last;
		/** Values on their way to the event thread: until they land, {@link #last} is not what the view will show. */
		private final AtomicInteger underWay = new AtomicInteger();
		/** The watcher's thread: how many it has sent. */
		private long sent;
		/** Event thread: the newest to have landed. */
		private long landed;
		private volatile boolean delivered;
		private boolean failing; // the watcher's thread only

		Watch(Watcher watcher, Component view, ALatticeComponent<?> source, Supplier<V> read,
				Consumer<? super V> changed, Runnable gone) {
			this.source = source;
			this.gone = gone;
			this.watcher = watcher;
			this.view = view;
			this.read = Objects.requireNonNull(read);
			this.changed = Objects.requireNonNull(changed);
			this.listener = e -> {
				if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
				if (watcher.showing.test(view)) watcher.join(this);
				else watcher.leave(this);
			};
		}

		private void subscribe() {
			if (source == null || subscription != null) return;
			try {
				subscription = source.watchWeak((before, after) -> {
					stale = true;
					watcher.mark();
				});
				subscribed = true;
			} catch (UnsupportedOperationException e) {
				// A computed or fixed component has nothing to say when it changes: it is read on every pass.
			} catch (RuntimeException e) {
				log.warn("Could not watch a lattice component; reading it on every pass", e);
			}
		}

		private void unsubscribe() {
			subscribed = false;
			if (subscription != null) subscription.close();
			subscription = null;
		}

		/** Reads the value now rather than at the next pass, as after an action on it. */
		public void refresh() {
			if (!closed && watcher.live.contains(this)) watcher.refresh(this);
		}

		/** Ends the watch for good. Event thread. */
		@Override
		public void close() {
			closed = true;
			watcher.leave(this);
			if (view != null) view.removeHierarchyListener(listener);
		}

		/**
		 * On the watcher's thread: reads the value if the view is in a window
		 * that is not minimised, and returns what the event thread does next.
		 */
		Runnable sample() {
			if (closed || !active) return this::check;
			stale = false; // before the read: a change during it is read again
			retry = false;
			V value;
			try {
				value = read.get();
			} catch (MissingValueException e) {
				value = null; // nothing written there: the view keeps what it showed
			} catch (Throwable e) { // whatever it is, it must not take the other watches' values with it
				if (!failing) log.warn("Could not read a watched lattice component; showing its last value", e);
				failing = true;
				retry = true;
				return this::check;
			}
			failing = false;
			if (value == null) {
				if (gone != null) return landing(this::departed);
				retry = true; // some reads give null when they fail
				return this::check;
			}
			if (delivered && underWay.get() == 0 && Objects.equals(value, last)) return this::check;
			V next = value;
			return landing(() -> deliver(next));
		}

		/** {@code step} for the event thread to run if the view still wants values. */
		private Runnable landing(Runnable step) {
			underWay.incrementAndGet();
			long number = ++sent;
			return () -> {
				try {
					// A view that opens a dialog lets later values land before the rest of its own batch.
					if (number < landed) return;
					landed = number;
					if (check()) step.run();
					else retry = true; // minimised meanwhile: read once it is back
				} finally {
					underWay.decrementAndGet();
				}
			};
		}

		/**
		 * Event thread: whether the view still wants values. One no longer on
		 * screen leaves the watcher; one in a minimised window pauses.
		 */
		private boolean check() {
			if (closed) return false;
			if (view == null) return true;
			if (!watcher.showing.test(view)) {
				watcher.leave(this);
				return false;
			}
			boolean was = active;
			active = !watcher.minimised.test(view);
			if (active && !was && (stale || retry)) watcher.refresh(this); // changed while minimised
			return active;
		}

		/** Event thread: there is no value. Tells the view once, and forgets the last value so that its return is news. */
		private void departed() {
			if (absent) return;
			absent = true;
			last = null;
			delivered = false;
			try {
				gone.run();
			} catch (RuntimeException e) {
				log.warn("A view failed to take the loss of its lattice value", e);
			}
		}

		private void deliver(V value) {
			if (delivered && Objects.equals(value, last)) return;
			last = value;
			delivered = true;
			absent = false;
			try {
				changed.accept(value);
			} catch (RuntimeException e) {
				log.warn("A view failed to take a new lattice value", e);
			}
		}
	}
}
