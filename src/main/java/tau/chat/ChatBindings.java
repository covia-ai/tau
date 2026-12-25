package tau.chat;

/**
 * Which binding of the chat is the latest asked for, and whether it has
 * landed. Turning to another agent or principal binds off the event thread,
 * and until it lands the window still holds the last agent's chat. While that
 * is so nothing may be sent: the owner has chosen the next agent, and their
 * words must not reach the last. Safe from any thread.
 */
public final class ChatBindings {

	private long asked;
	private long settled;
	/** Whether what is on its way changes more than the agent. */
	private boolean whole;

	/**
	 * Starts a binding, which overtakes any on its way. {@code agentOnly}: it
	 * turns to another agent of the same principal, name and venue, so the
	 * owner can still {@linkplain #turnBack turn back} from it.
	 */
	public synchronized long begin(boolean agentOnly) {
		whole = !agentOnly || replacing();
		return ++asked;
	}

	/** Whether {@code binding} is still the latest asked for. */
	public synchronized boolean current(long binding) {
		return asked == binding;
	}

	/** {@code binding} has landed on screen, or failed and left the last chat there. One since overtaken changes nothing. */
	public synchronized void settle(long binding) {
		settled = Math.max(settled, binding);
	}

	/** Whether the chat on screen is about to be replaced. */
	public synchronized boolean pending() {
		return settled != asked;
	}

	/** Whether more than the agent is about to change: the principal, their name or the venue. */
	public synchronized boolean replacing() {
		return pending() && whole;
	}

	/** Calls off a switch of agent, so the chat on screen stays. False when more than the agent is changing, which goes on. */
	public synchronized boolean turnBack() {
		if (replacing()) return false;
		if (pending()) settled = ++asked;
		return true;
	}
}
