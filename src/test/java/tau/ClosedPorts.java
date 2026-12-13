package tau;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;

/**
 * A loopback port nothing listens on, for a test that checks how a refused
 * connection reads.
 *
 * <p>A port closed after binding to port 0 is free for the next server any
 * class starts on port 0, and classes run in parallel, so one may be listening
 * there by the time the check connects. Ports handed out for port 0 come from
 * the system's ephemeral range (49152 and up on macOS and Windows, 32768 and up
 * on Linux), so a free port below it stays closed for the whole run.</p>
 */
public final class ClosedPorts {

	private static final int FIRST = 20_000;
	private static final int LAST = 30_000;

	private ClosedPorts() {
	}

	/** A free loopback port below every system's ephemeral range. */
	public static int closed() {
		for (int port = FIRST; port <= LAST; port++) {
			try (ServerSocket s = new ServerSocket(port, 1, InetAddress.getLoopbackAddress())) {
				return s.getLocalPort();
			} catch (IOException taken) {
				// in use: try the next
			}
		}
		throw new IllegalStateException("No free loopback port between " + FIRST + " and " + LAST);
	}
}
