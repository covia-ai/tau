package tau.ui.orbit;

import java.awt.Frame;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import tau.ui.character.Motion;

/**
 * The one timer a window's orbit drawings move by: the Agents map, the strip
 * on Home and in rooms, and the route line on Inbox cards. It runs only while
 * all of these hold: the window is showing (not hidden to the tray) and not
 * minimised; it is in front, or was within the last minute; motion is full
 * (not off or reduced); and a drawing on screen has something that moves. It
 * ticks at 30 frames a second while light travels or a glow breathes, 15 when
 * planets only drift, and each tick repaints only the drawings that move.
 * Otherwise it stops and the last frame stays.
 */
public final class OrbitClock {

	/** How long after the window was last in front the orbit keeps moving. */
	static final long AWAY_MS = 60_000;

	/** What the clock needs to know of its window, so tests need no real one. */
	interface WindowState {
		boolean showing();

		boolean minimised();

		boolean active();
	}

	/** A drawing the clock moves, and the frames a second it asked for at the last tick. */
	private static final class Host {
		final JComponent component;
		final IntSupplier fps;
		int last;

		Host(JComponent component, IntSupplier fps) {
			this.component = component;
			this.fps = fps;
		}

		JComponent component() {
			return component;
		}

		IntSupplier fps() {
			return fps;
		}
	}

	private static final Map<Window, OrbitClock> CLOCKS = new WeakHashMap<>();

	private final WindowState window;
	private final List<Host> hosts = new ArrayList<>();
	private final Map<JComponent, Boolean> listened = new WeakHashMap<>();
	private final Timer timer;
	LongSupplier now = System::currentTimeMillis;
	Supplier<Motion> motion = Motion::get;
	private long lastActive;

	OrbitClock(WindowState window) {
		this.window = window;
		this.lastActive = now.getAsLong();
		this.timer = new Timer(1000 / 15, e -> tick());
		timer.setCoalesce(true);
	}

	/** The clock of the window {@code c} is in, made on first use; null while it is in no window. */
	static OrbitClock of(JComponent c) {
		Window w = SwingUtilities.getWindowAncestor(c);
		if (w == null) return null;
		synchronized (CLOCKS) {
			return CLOCKS.computeIfAbsent(w, OrbitClock::forWindow);
		}
	}

	private static OrbitClock forWindow(Window w) {
		OrbitClock clock = new OrbitClock(new WindowState() {
			@Override
			public boolean showing() {
				return w.isShowing();
			}

			@Override
			public boolean minimised() {
				return (w instanceof Frame f) && (f.getExtendedState() & Frame.ICONIFIED) != 0;
			}

			@Override
			public boolean active() {
				return w.isActive();
			}
		});
		w.addWindowListener(new WindowAdapter() {
			@Override
			public void windowActivated(WindowEvent e) {
				clock.poke();
			}

			@Override
			public void windowDeactivated(WindowEvent e) {
				clock.poke();
			}

			@Override
			public void windowIconified(WindowEvent e) {
				clock.poke();
			}

			@Override
			public void windowDeiconified(WindowEvent e) {
				clock.poke();
			}
		});
		w.addComponentListener(new java.awt.event.ComponentAdapter() {
			@Override
			public void componentHidden(java.awt.event.ComponentEvent e) {
				clock.poke();
			}

			@Override
			public void componentShown(java.awt.event.ComponentEvent e) {
				clock.poke();
			}
		});
		return clock;
	}

	/** Moves {@code c} by this clock, asking {@code fps} how many frames a second it needs now (0 for none). */
	void add(JComponent c, IntSupplier fps) {
		hosts.removeIf(h -> h.component() == c);
		hosts.add(new Host(c, fps));
		if (!listened.containsKey(c)) {
			// A screen switch shows or hides the drawing without a window event: look again then.
			java.awt.event.HierarchyListener l = e -> {
				if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0) poke();
			};
			c.addHierarchyListener(l);
			listened.put(c, Boolean.TRUE);
		}
		poke();
	}

	void remove(JComponent c) {
		hosts.removeIf(h -> h.component() == c);
		poke();
	}

	/** Whether any window's orbit clock is running now: for the idle check. */
	public static boolean anyRunning() {
		synchronized (CLOCKS) {
			for (OrbitClock c : CLOCKS.values()) if (c.running()) return true;
		}
		return false;
	}

	/** Whether the timer is running now, for tests. */
	boolean running() {
		return timer.isRunning();
	}

	/** The frames a second the window should draw now: 0 when anything holds the orbit still. */
	int wanted() {
		long t = now.getAsLong();
		if (window.active()) lastActive = t;
		if (!window.showing() || window.minimised()) return 0;
		if (!window.active() && t - lastActive >= AWAY_MS) return 0;
		if (motion.get() != Motion.FULL) return 0;
		int most = 0;
		for (Host h : hosts) {
			if (!h.component().isShowing()) continue;
			most = Math.max(most, h.fps().getAsInt());
		}
		return Math.min(30, most);
	}

	/** Looks again at whether to run, and how fast: on a window's change, a drawing's change or showing, and each tick. */
	void poke() {
		int fps = wanted();
		if (fps <= 0) {
			if (timer.isRunning()) {
				timer.stop();
				for (Host h : hosts) {
					if (h.last > 0) h.component().repaint();
					h.last = 0;
				}
			}
			return;
		}
		int delay = 1000 / fps;
		if (timer.getDelay() != delay) {
			timer.setDelay(delay);
			timer.setInitialDelay(delay);
			if (timer.isRunning()) timer.restart();
		}
		if (!timer.isRunning()) timer.start();
	}

	/** One frame: repaints each drawing that moves, and once more each that has just come to rest, so it settles on its final frame. */
	void tick() {
		for (Host h : hosts) {
			int fps = h.component().isShowing() ? h.fps().getAsInt() : 0;
			if (fps > 0 || h.last > 0) h.component().repaint();
			h.last = fps;
		}
		poke();
	}

	/** Joins {@code c} to its window's clock as it is shown, and leaves as it goes: call from its addNotify and removeNotify. */
	static void follow(JComponent c, IntSupplier fps, boolean adding) {
		OrbitClock clock = of(c);
		if (clock == null) return;
		if (adding) clock.add(c, fps);
		else clock.remove(c);
	}

	/** Pokes the clock of {@code c}'s window, if it has one: after anything that may start or stop the orbit's motion. */
	public static void poke(JComponent c) {
		Window w = SwingUtilities.getWindowAncestor(c);
		if (w == null) return;
		OrbitClock clock;
		synchronized (CLOCKS) {
			clock = CLOCKS.get(w);
		}
		if (clock != null) clock.poke();
	}
}
