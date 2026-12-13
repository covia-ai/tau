package tau.soak;

import java.util.List;

/**
 * Tells an event-thread freeze from a sleeping computer, by the wall clock
 * alone. A watchdog thread ticks every quarter second and keeps one ping out
 * on the event thread. A ping left unanswered while the watchdog itself keeps
 * time is a freeze. When the watchdog's own tick comes late, the whole process
 * stood still (the computer slept, or the system paused it): that is a gap,
 * and the ping's clock starts again, so a sleep is never counted as a freeze.
 * {@code System.nanoTime} is not used, because whether it runs during sleep
 * differs from one system to the next.
 *
 * <p>Every method takes the wall time in milliseconds; the caller owns the
 * clock and the event queue, so this class holds no thread and no Swing.
 */
public final class StallWatch {

	/** Something the watch saw. */
	public sealed interface Event permits Gap, FreezeStarted, FreezeEnded {
	}

	/** The watchdog's own ticks stopped from {@code from} to {@code to}: the computer slept, or the process was paused. */
	public record Gap(long from, long to) implements Event {
	}

	/** The ping posted at {@code since} has gone unanswered past the threshold. */
	public record FreezeStarted(long since) implements Event {
	}

	/** The event thread answered the ping posted at {@code since}, {@code millis} later. */
	public record FreezeEnded(long since, long millis) implements Event {
	}

	private final long freezeMillis;
	private final long pauseMillis;
	private long lastTick = -1;
	private long pingSent = -1;
	private boolean freezeReported;
	private long maxLatency;

	/**
	 * @param freezeMillis how long an unanswered ping is a freeze
	 * @param pauseMillis how late the watchdog's own tick must be to count as a gap
	 */
	public StallWatch(long freezeMillis, long pauseMillis) {
		this.freezeMillis = freezeMillis;
		this.pauseMillis = pauseMillis;
	}

	/** The watchdog's tick at {@code now}: what it saw since the last one. */
	public synchronized List<Event> tick(long now) {
		Event gap = null;
		if (lastTick >= 0 && now - lastTick >= pauseMillis) {
			gap = new Gap(lastTick, now);
			// The event thread stood still with everything else; its ping's wait starts again.
			if (pingSent >= 0 && !freezeReported) pingSent = now;
		}
		lastTick = now;
		Event freeze = null;
		if (pingSent >= 0 && !freezeReported && now - pingSent >= freezeMillis) {
			freezeReported = true;
			freeze = new FreezeStarted(pingSent);
		}
		if (gap != null && freeze != null) return List.of(gap, freeze);
		if (gap != null) return List.of(gap);
		return (freeze != null) ? List.of(freeze) : List.of();
	}

	/** Whether no ping is out, so the watchdog should post one. */
	public synchronized boolean shouldPing() {
		return pingSent < 0;
	}

	/** A ping was posted to the event thread at {@code now}. */
	public synchronized void pinged(long now) {
		pingSent = now;
		freezeReported = false;
	}

	/** The event thread ran the ping at {@code now}. */
	public synchronized List<Event> answered(long now) {
		if (pingSent < 0) return List.of();
		if (lastTick >= 0 && now - lastTick >= pauseMillis) {
			// Answered on waking, before the watchdog's first tick: the wait was the
			// whole process's, not the event thread's. A freeze already under way
			// ended no later than the last tick before the pause.
			Event ended = freezeReported ? new FreezeEnded(pingSent, Math.max(0, lastTick - pingSent)) : null;
			pingSent = -1;
			freezeReported = false;
			return (ended != null) ? List.of(ended) : List.of();
		}
		long latency = Math.max(0, now - pingSent);
		maxLatency = Math.max(maxLatency, latency);
		Event ended = freezeReported ? new FreezeEnded(pingSent, latency) : null;
		pingSent = -1;
		freezeReported = false;
		return (ended != null) ? List.of(ended) : List.of();
	}

	/** The longest ping answered since the last call, in milliseconds; starts the next interval at zero. */
	public synchronized long takeMaxLatency() {
		long m = maxLatency;
		maxLatency = 0;
		return m;
	}
}
