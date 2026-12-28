package tau.ui.components;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.Timer;

/**
 * A part of a window built when it is first wanted, or before then in a quiet
 * moment ({@link #buildInTurn}), so that the window need not wait for all of
 * its parts to show. Whoever asks for it gets it built. Event thread.
 */
public final class Later<T> implements Supplier<T> {

	/** Before the first part of several, for a window just shown to be painted. */
	private static final int FIRST_MILLIS = 100;
	/** Between one part and the next, for the clicks, keys and repaints that came meanwhile. */
	private static final int GAP_MILLIS = 10;

	private final Supplier<? extends T> build;
	private final Consumer<? super T> then;
	private T part;

	public Later(Supplier<? extends T> build) {
		this(build, part -> {
		});
	}

	/** {@code then} puts the part in its place once it is built, when it may be asked for. */
	public Later(Supplier<? extends T> build, Consumer<? super T> then) {
		this.build = Objects.requireNonNull(build);
		this.then = Objects.requireNonNull(then);
	}

	/** The part, built now if it has not been. */
	@Override
	public T get() {
		if (part == null) {
			part = Objects.requireNonNull(build.get());
			then.accept(part);
		}
		return part;
	}

	/** Whether the part has been built: for what only matters to one that has. */
	public boolean built() {
		return part != null;
	}

	/** Builds those of {@code parts} not yet built, in order, each in an event of its own. */
	public static void buildInTurn(List<? extends Later<?>> parts) {
		Deque<Later<?>> left = new ArrayDeque<>(parts);
		Timer timer = new Timer(GAP_MILLIS, null);
		timer.setInitialDelay(FIRST_MILLIS);
		timer.setRepeats(false);
		timer.addActionListener(e -> {
			while (!left.isEmpty() && left.peek().built()) left.poll();
			if (left.isEmpty()) return;
			Later<?> next = left.poll();
			try {
				next.get();
			} finally {
				// A timer, not another event at once: those go ahead of repaints, which would wait for every part.
				timer.setInitialDelay(GAP_MILLIS);
				timer.restart();
			}
		});
		timer.start();
	}
}
