package tau;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * Tells the owner when a newer Tau is out: one Inbox notice a version, with a
 * link to its page. At most once a day it asks {@link Releases}, through
 * {@link #OP}, so that each time is a job of the owner's and the Record lists
 * it among what left this computer. It downloads and installs nothing. A check
 * that gets no answer says nothing, and the next is a day later. A development
 * build never asks. The operation takes a ticket only this class is issued, so
 * nothing else can make Tau ask.
 *
 * <p>The choice and the time of the last check are in {@link Prefs}, because
 * they are about the program on this computer, not the owner's data.</p>
 */
public final class UpdateCheck implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(UpdateCheck.class);

	/** Asks once which release is the latest. */
	public static final String OP = "v/ops/tau/check-update";

	/** Whether an owner who has not chosen is told of new versions. */
	static final boolean DEFAULT = true;

	static final String PREF_ON = "updates.check";
	static final String PREF_LAST = "updates.lastCheck";
	/** The version the owner has been told of, so that a notice they have cleared does not come back. */
	static final String PREF_TOLD = "updates.told";

	/** The notice's key: a newer version's takes the last one's place. */
	static final String KEY = "update";

	/** In what {@link #OP} returns: whether GitHub answered, and the latest release if there is one. */
	static final AString ANSWERED = Strings.intern("answered"), LATEST = Strings.intern("latest");

	/** In what {@link #OP} is given: the ticket {@link TauAdapter#issueUpdateTicket} issued for it. */
	static final AString TICKET = Strings.intern("ticket");

	static final long EVERY_MILLIS = TimeUnit.DAYS.toMillis(1);
	/** How long after an unlock to begin, when the network is likely up and the start is over. */
	private static final long FIRST_MINUTES = 2;
	private static final long LOOK_MINUTES = 60;

	/** Whose Tau this is, on the venue now running. */
	public record Home(Engine engine, String owner) {
	}

	private final Prefs prefs;
	private final String version;
	private final Supplier<Home> home;
	private final LongSupplier clock;
	private ScheduledExecutorService timer;
	private boolean closed;
	/** Whether a notice left by a build whose {@link Prefs} are gone has been cleared. */
	private boolean cleared;

	/** {@code home}: the owner's venue, or null while Tau is locked. */
	public UpdateCheck(Prefs prefs, String version, Supplier<Home> home, LongSupplier clock) {
		this.prefs = prefs;
		this.version = version;
		this.home = home;
		this.clock = clock;
	}

	/** Whether the owner wants to be told. */
	public boolean on() {
		return prefs.getBool(PREF_ON, DEFAULT);
	}

	public void setOn(boolean on) {
		prefs.setBool(PREF_ON, on);
	}

	/** Whether this build checks at all: a development build doesn't. */
	public boolean applies() {
		return Releases.published(version);
	}

	/** Begins looking whether a check is due. Once; more calls do nothing. */
	public synchronized void start() {
		if (timer != null || closed) return;
		timer = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "tau-update-check");
			t.setDaemon(true);
			return t;
		});
		timer.scheduleWithFixedDelay(this::look, FIRST_MINUTES, LOOK_MINUTES, TimeUnit.MINUTES);
	}

	private void look() {
		try {
			checkIfDue();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			log.info("Couldn't check for a new version: {}", e.toString());
		}
	}

	/** Takes back a notice this build has caught up with, then checks if the owner wants it and a day has passed. */
	void checkIfDue() throws Exception {
		Home at = home.get();
		if (at == null) return;
		String told = prefs.getString(PREF_TOLD, null);
		if (told != null && !Releases.newer(told, version)) {
			Notifications.withdraw(at.engine(), at.owner(), KEY);
			prefs.setString(PREF_TOLD, null);
			told = null;
		} else if (told == null && !cleared) {
			// prefs.properties may be lost or another computer's, so the Inbox can hold a notice it knows nothing of.
			Notifications.withdraw(at.engine(), at.owner(), KEY);
		}
		cleared = true;
		if (!applies() || !on()) return;
		long now = clock.getAsLong(), last = last();
		if (last <= now && now - last < EVERY_MILLIS) return; // a last check in the future is a clock put right
		if (!(at.engine().getAdapter(TauAdapter.NAME) instanceof TauAdapter tau)) return;
		// Noted before asking, so a check that fails is not tried again until tomorrow.
		prefs.setString(PREF_LAST, Long.toString(now));
		Job job;
		try {
			job = at.engine().jobs().invokeOperation(OP, Maps.of(TICKET, tau.issueUpdateTicket()),
				RequestContext.of(Strings.create(at.owner())));
		} catch (RuntimeException e) {
			prefs.setString(PREF_LAST, Long.toString(last)); // never asked: the venue is closing for a restart, say
			throw e;
		}
		ACell found = job.future().get(1, TimeUnit.MINUTES);
		if (!CVMBool.TRUE.equals(RT.getIn(found, ANSWERED))) return;
		AString latest = RT.ensureString(RT.getIn(found, LATEST));
		if (latest == null || !Releases.newer(latest.toString(), version)) {
			// That release has been withdrawn. One whose notice the owner had already cleared stays told, should it return.
			if (told != null && Notifications.withdraw(at.engine(), at.owner(), KEY)) prefs.setString(PREF_TOLD, null);
		} else if (!latest.toString().equals(told)
			&& Notifications.told(at.engine(), Strings.create(at.owner()), notice(latest.toString(), version))) {
			prefs.setString(PREF_TOLD, latest.toString());
		}
	}

	private long last() {
		try {
			return Long.parseLong(prefs.getString(PREF_LAST, "0").strip());
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	/** What the owner is told of {@code latest} while running {@code version}. */
	static Notifications.Raise notice(String latest, String version) {
		return new Notifications.Raise(Notifications.Kind.NEWS, KEY, Tau.APP_NAME + " " + latest + " is available",
			"You have " + version + ". The release page says what has changed and has the installers. "
				+ Tau.APP_NAME + " hasn't downloaded anything, and your data stays where it is when you install it.")
			.with(Notifications.LINK, Releases.page(latest)).with(Notifications.ACTION, "Open release page");
	}

	/** Stops looking. */
	@Override
	public synchronized void close() {
		closed = true;
		if (timer != null) timer.shutdownNow();
	}
}
