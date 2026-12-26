package tau.peers;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import tau.EmbeddedVenue;

/**
 * What became of the connections asked for on the map, by Home and node ID.
 * A peer's other details can change, or the map close, during an attempt, and
 * its result still shows. Used on the event thread.
 */
public final class PeerAttempts {
	private final Set<PeerConnection> running = new HashSet<>();
	/** Weak, so a Home that has closed is let go. */
	private final Map<EmbeddedVenue, Map<String, String>> outcomes = new WeakHashMap<>();

	/** Whether {@code request} may start: one attempt at a time for each peer. */
	public boolean begin(PeerConnection request) {
		if (!running.add(request)) return false;
		connected(request.did());
		return true;
	}

	public boolean running(PeerConnection request) {
		return running.contains(request);
	}

	/**
	 * Ends an attempt on {@code address}, with {@code error} null if the peer
	 * answered; {@code keep} is false once somebody else is acting.
	 */
	public void end(PeerConnection request, String address, Throwable error, boolean keep) {
		running.remove(request);
		if (keep && error != null) outcomes.computeIfAbsent(request.home(), home -> new HashMap<>()).put(request.did(), outcome(address, error));
	}

	/** Why the last attempt failed, or null when there is nothing to say. */
	public String outcome(PeerConnection request) {
		return outcomes.getOrDefault(request.home(), Map.of()).get(request.did());
	}

	/** The peer {@code did} is connected, so an earlier failure no longer matters. */
	public void connected(String did) {
		outcomes.values().forEach(known -> known.remove(did));
	}

	/** Another person is acting: results belong to whoever asked. */
	public void forget() {
		outcomes.clear();
	}

	private static String outcome(String address, Throwable error) {
		Throwable cause = error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
		if (cause instanceof TimeoutException) {
			return "No confirmation from " + address + " in " + PeerConnection.TIMEOUT_SECONDS + " seconds. The address may be wrong or"
				+ " unreachable, or the node there may have a different ID. Check both, then retry.";
		}
		return "Couldn’t finish connecting to " + address + ". The node may be busy or refusing connections, so try again later."
			+ " If that doesn’t help, check the address, node ID and network access.";
	}
}
