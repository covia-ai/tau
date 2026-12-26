package tau.peers;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.auth.ucan.UCAN;
import convex.core.data.AccountKey;
import tau.SharedVenue;

class PeerAttemptsTest {
	private static final String ADDRESS = "tcp://other.example:1234";
	private static final Throwable LATE = new CompletionException(new TimeoutException());

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static PeerConnection peer(String key) {
		return new PeerConnection(shared.venue(), UCAN.toDIDKey(AccountKey.dummy(key)).toString());
	}

	@Test
	void aFailureStaysWithItsPeerUntilItConnectsOrIsTriedAgain() {
		var attempts = new PeerAttempts();
		var first = peer("ab");
		var second = peer("cd");
		assertTrue(attempts.begin(first));
		assertFalse(attempts.begin(first), "one at a time for each peer");
		assertTrue(attempts.begin(second));
		attempts.end(first, ADDRESS, LATE, true);
		assertFalse(attempts.running(first));
		assertTrue(attempts.running(second));
		assertNotNull(attempts.outcome(first));
		assertNull(attempts.outcome(second));

		attempts.connected(second.did());
		assertNotNull(attempts.outcome(first), "another peer's connection says nothing of this one");
		assertTrue(attempts.begin(first));
		assertNull(attempts.outcome(first));
		attempts.end(first, ADDRESS, LATE, true);
		attempts.connected(first.did());
		assertNull(attempts.outcome(first));
	}

	@Test
	void onlyAFailureIsKeptAndOnlyForWhoeverAsked() {
		var attempts = new PeerAttempts();
		var request = peer("ab");
		attempts.begin(request);
		attempts.end(request, ADDRESS, null, true);
		assertNull(attempts.outcome(request), "the live status says a peer is connected");

		attempts.begin(request);
		attempts.end(request, ADDRESS, LATE, false);
		assertNull(attempts.outcome(request));
		assertFalse(attempts.running(request));

		attempts.begin(request);
		attempts.end(request, ADDRESS, new IllegalStateException(), true);
		assertNotNull(attempts.outcome(request));
		attempts.forget();
		assertNull(attempts.outcome(request));
	}
}
