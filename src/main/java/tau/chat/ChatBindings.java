package tau.chat;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Which binding of the chat is the latest asked for, and whether it has
 * landed. Turning to another agent or principal binds off the event thread,
 * and until it lands the window still holds the last agent's chat. While that
 * is so nothing may be sent: the owner has chosen the next agent, and their
 * words must not reach the last. Safe from any thread.
 */
public final class ChatBindings {

	private final AtomicLong asked = new AtomicLong();
	private final AtomicLong settled = new AtomicLong();

	/** Starts a binding, which overtakes any on its way. */
	public long begin() {
		return asked.incrementAndGet();
	}

	/** Whether {@code binding} is still the latest asked for. */
	public boolean current(long binding) {
		return asked.get() == binding;
	}

	/** {@code binding} has landed on screen, or failed and left the last chat there. One since overtaken changes nothing. */
	public void settle(long binding) {
		settled.accumulateAndGet(binding, Math::max);
	}

	/** Whether the chat on screen is about to be replaced. */
	public boolean pending() {
		return settled.get() != asked.get();
	}
}
