package tau.ui;

/**
 * What the owner asks for while the venue is still starting, kept until it can
 * be done: the last thing asked for, and Lock, which nothing asked for later
 * takes the place of and a start that fails doesn't call off. Event thread.
 */
final class WhileStarting {

	private boolean on;
	private Runnable next, lock;

	/** The venue is starting. False when it was already. */
	boolean begin() {
		if (on) return false;
		on = true;
		next = lock = null;
		return true;
	}

	boolean on() {
		return on;
	}

	/** Keeps {@code action} in place of the last one kept. False, keeping nothing, when nothing is starting. */
	boolean keep(Runnable action) {
		if (on) next = action;
		return on;
	}

	/** Keeps {@code lock}, to be done in place of all else. False, keeping nothing, when nothing is starting. */
	boolean keepLock(Runnable lock) {
		if (on) this.lock = lock;
		return on;
	}

	boolean locking() {
		return lock != null;
	}

	/** The last thing asked for is no longer wanted. */
	void forget() {
		next = null;
	}

	/** The start is over: the venue is {@code up}, or it failed. What is to be done now; null for nothing. */
	Runnable end(boolean up) {
		Runnable now = (lock != null) ? lock : up ? next : null;
		on = false;
		next = lock = null;
		return now;
	}
}
