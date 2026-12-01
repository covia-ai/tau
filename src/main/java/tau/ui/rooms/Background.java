package tau.ui.rooms;

import java.util.function.Consumer;

import javax.swing.SwingUtilities;

/**
 * Room calls made off the event thread, since one may wait on the venue for
 * as long as {@link tau.rooms.Rooms} allows: each on a daemon thread of its
 * own, with its answer or its failure handed back on the event thread.
 */
final class Background {

	/** A room call, which may fail. */
	interface Call<T> {
		T call() throws Exception;
	}

	private Background() {
	}

	/** Makes {@code call} on a thread named {@code thread}, then tells {@code done} or {@code failed} on the event thread. */
	static <T> void run(String thread, Call<T> call, Consumer<? super T> done, Consumer<Exception> failed) {
		Thread t = new Thread(() -> {
			try {
				T out = call.call();
				SwingUtilities.invokeLater(() -> done.accept(out));
			} catch (Exception e) {
				SwingUtilities.invokeLater(() -> failed.accept(e));
			}
		}, thread);
		t.setDaemon(true);
		t.start();
	}
}
