package tau.ui.inbox;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import javax.swing.Timer;

import tau.Inbox;
import tau.Notifications;
import tau.ui.binding.Watcher;
import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.data.Vectors;

/**
 * One principal's Inbox, observed from the venue's lattice for as long as it
 * is bound, whatever is on screen ({@link Watcher#observe}), so a request or a
 * notice that arrives while the window is minimised or in the tray is still
 * noticed. Cards, counts and alerts consume the same projection. What is
 * already there forms a quiet initial baseline; only newly observed open
 * requests and unread notices are announced. All methods run on the event
 * thread.
 */
public final class InboxBinding implements AutoCloseable {

	/** What hears of something new, once for each. */
	public interface Arrivals {
		/** What the Inbox held when it was bound, none of which is announced by itself. */
		default void begin(List<Inbox.Request> requests, Notifications.Snapshot told) {
		}

		void request(Inbox.Request request);

		void notice(Notifications.Notice notice);

		/** Called every few seconds with the requests as they stand. */
		default void tick(List<Inbox.Request> requests) {
		}
	}

	private static final int TICK_MILLIS = 5_000;

	private final Inbox.Source source;
	private final Notifications.Source notices;
	private final BiConsumer<List<Inbox.Request>, Notifications.Snapshot> changed;
	private final Arrivals arrivals;
	private final Set<String> announced = new HashSet<>();
	private final Timer clock;
	private Watcher.Watch<AVector<ACell>> watch;
	private List<Inbox.Request> requests = List.of();
	private Notifications.Snapshot told = Notifications.Snapshot.NONE;
	private ACell lastNotices;
	private boolean initial = true;

	public InboxBinding(Inbox.Source source, Notifications.Source notices,
			BiConsumer<List<Inbox.Request>, Notifications.Snapshot> changed, Arrivals arrivals) {
		this.source = source;
		this.notices = notices;
		this.changed = changed;
		this.arrivals = arrivals;
		clock = new Timer(TICK_MILLIS, e -> arrivals.tick(requests));
	}

	/** The requests alone. */
	InboxBinding(Inbox.Source source, Consumer<List<Inbox.Request>> changed, Consumer<Inbox.Request> arrived) {
		this(source, null, (requests, told) -> changed.accept(requests), new Arrivals() {
			@Override
			public void request(Inbox.Request request) {
				arrived.accept(request);
			}

			@Override
			public void notice(Notifications.Notice notice) {
				// no notices are read
			}
		});
	}

	/** Owner and id together identify a request, including in a composed inbox. */
	public static String key(Inbox.Request request) {
		return request.owner() + "/" + request.id();
	}

	public static String key(Notifications.Notice notice) {
		return notice.owner() + "/" + notice.id();
	}

	public List<Inbox.Request> requests() {
		return requests;
	}

	public Notifications.Snapshot notices() {
		return told;
	}

	/** Only an open request in the current snapshot may supply the authority for a response. */
	public boolean canRespond(Inbox.Request request) {
		return request != null && request.open() && requests.contains(request);
	}

	/** Starts observing the inbox. */
	public void start() {
		if (watch != null) return;
		watch = Watcher.observe(this::read, this::accept);
		clock.start();
	}

	/** The requests, and the stored value the notices are read from. */
	AVector<ACell> read() {
		return Vectors.of(source.read(), notices == null ? null : notices.read());
	}

	/** Reads the inbox now rather than at the next pass, as after a response. */
	public void refresh() {
		if (watch != null) watch.refresh();
	}

	/** A new value of the inbox, as the watcher reads it. */
	@SuppressWarnings("unchecked")
	void accept(AVector<ACell> value) {
		List<Inbox.Request> next = source.project((AVector<ACell>) value.get(0));
		// Reading the notices checks what the owner may see of them, so only when one has changed.
		if (notices != null && (initial || !java.util.Objects.equals(lastNotices, value.get(1)))) {
			lastNotices = value.get(1);
			told = notices.project();
		}
		requests = next;
		changed.accept(next, told);
		for (Inbox.Request request : next) {
			if (request.open() && announced.add(key(request)) && !initial) arrivals.request(request);
		}
		for (Notifications.Notice notice : told.notices()) {
			if (notice.unread() && announced.add(key(notice)) && !initial) arrivals.notice(notice);
		}
		if (initial) arrivals.begin(next, told);
		initial = false;
	}

	@Override
	public void close() {
		if (watch != null) watch.close();
		clock.stop();
		requests = List.of();
		told = Notifications.Snapshot.NONE;
		announced.clear();
	}
}
