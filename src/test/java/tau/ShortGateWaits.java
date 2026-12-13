package tau;

import convex.core.data.AString;

/**
 * Shortens the change gate's wait while any test class that answers its
 * cards runs, and restores it when the last one finishes: classes run in
 * parallel in one JVM, so each holds the short wait rather than setting and
 * restoring a shared value of its own.
 */
final class ShortGateWaits {

	private static int holders;
	private static long saved;

	private ShortGateWaits() {
	}

	static synchronized void hold() {
		if (holders++ == 0) {
			saved = ChangeGate.waitMillis;
			ChangeGate.waitMillis = 1500;
		}
	}

	static synchronized void release() {
		if (--holders == 0) ChangeGate.waitMillis = saved;
	}

	/**
	 * How long {@link #givingUpSoon} owners' calls wait on a card: for tests
	 * that answer only after the call has given up, as an owner may, the
	 * wait itself is all a longer one would add.
	 */
	static final long GIVE_UP_MILLIS = 100;

	/**
	 * {@code owner}, whose calls give up on an unanswered card after
	 * {@link #GIVE_UP_MILLIS}; every other owner keeps the shared wait, which
	 * answers that must come in time rely on.
	 */
	static AString givingUpSoon(AString owner) {
		ChangeGate.ownerWaitMillis.put(owner.toString(), GIVE_UP_MILLIS);
		return owner;
	}
}
