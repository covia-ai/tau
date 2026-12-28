package tau.ui.chat;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.swing.SwingWorker;

import tau.SessionHistory;
import convex.core.data.ACell;

/**
 * Live data for one session-view binding. All methods and deliveries run on
 * the event thread; lattice reads and projections run in a single worker.
 * It reads when it is asked to: whoever binds it says when the record may
 * have changed, and a record equal to the last one shown delivers nothing.
 * Selection changes invalidate pending results. Closing is permanent.
 */
public final class SessionFeed implements AutoCloseable {

	/** @param failed the selected session's latest turn when it failed, else null */
	public record Update(ACell record, List<SessionHistory.Session> sessions,
			String selectedId, SessionHistory.Snapshot selected, boolean active, SessionHistory.FailedTurn failed) {
	}

	private final String account;
	private final Supplier<ACell> read;
	private final BooleanSupplier visible;
	private final Consumer<Update> changed;
	private SwingWorker<Update, Void> worker;
	/** Completes on the event thread once no read is in flight and none is pending. */
	private CompletableFuture<Void> idle = CompletableFuture.completedFuture(null);
	private ACell lastRecord;
	private String selectedId;
	private long generation;
	private boolean pending;
	/** Whether the read that failed last has had its one further try. */
	private boolean retried;
	private static final int RETRY_MS = 2_000;
	private boolean closed;

	/** @param account whose agent it is, so that another user's messages are told from theirs */
	public SessionFeed(String account, Supplier<ACell> read, BooleanSupplier visible, Consumer<Update> changed) {
		this.account = account;
		this.read = read;
		this.visible = visible;
		this.changed = changed;
	}

	/** Shows a session; the returned future settles as {@link #refresh()} describes. */
	public CompletableFuture<Void> select(String sessionId) {
		if (closed) return idle;
		selectedId = sessionId;
		generation++;
		lastRecord = null;
		retried = false;
		return refresh();
	}

	/**
	 * Coalesce event bursts, with a final read after any work already in
	 * flight. The returned future completes on the event thread once the feed
	 * is quiet again — every read this and any coalesced calls asked for has
	 * finished and delivered what it had to — so a caller can follow a refresh
	 * to its end without guessing at timings.
	 */
	public CompletableFuture<Void> refresh() {
		if (closed || !visible.getAsBoolean()) return idle;
		if (worker != null) {
			pending = true;
			return idle;
		}
		pending = false;
		if (idle.isDone()) idle = new CompletableFuture<>();
		CompletableFuture<Void> settled = idle;
		long expected = generation;
		String sid = selectedId;
		ACell baseline = lastRecord;
		worker = new SwingWorker<>() {
			@Override
			protected Update doInBackground() {
				ACell record = read.get();
				if (record == null || Objects.equals(record, baseline)) return null;
				SessionHistory.Snapshot selected = sid == null ? null : SessionHistory.snapshotOf(record, sid, account);
				// A removed session must never fall back to a different conversation.
				if (selected != null && !sid.equals(selected.sessionId())) selected = null;
				return new Update(record, SessionHistory.sessionsOf(record), sid, selected,
					SessionHistory.isSessionActive(record, sid), SessionHistory.failedTurn(record, sid));
			}

			@Override
			protected void done() {
				worker = null;
				try {
					Update update = get();
					retried = false;
					if (!closed && expected == generation && update != null) {
						lastRecord = update.record();
						changed.accept(update);
					}
				} catch (Exception e) {
					// A failed read keeps the current view. Nothing says the record changed again, so it is
					// tried once more shortly, and after that on the next change.
					if (!closed && expected == generation && !retried) {
						retried = true;
						javax.swing.Timer again = new javax.swing.Timer(RETRY_MS, x -> {
							if (expected == generation) refresh();
						});
						again.setRepeats(false);
						again.start();
					}
				} finally {
					if (pending) refresh();
					// A follow-up read carries the same future on; none, and it is settled.
					if (worker == null) settled.complete(null);
				}
			}
		};
		worker.execute();
		return settled;
	}

	@Override
	public void close() {
		closed = true;
		generation++;
		if (worker != null) worker.cancel(true);
	}
}
