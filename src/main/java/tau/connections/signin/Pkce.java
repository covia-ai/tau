package tau.connections.signin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * One sign-in's proof key (RFC 7636, S256 only) and its {@code state}: a
 * fresh random verifier of 43 characters, its SHA-256 challenge, and a
 * separate random state the callback must carry back unchanged. Never
 * reused, never stored, never logged.
 */
record Pkce(String verifier, String challenge, String state) {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

	/** A fresh verifier, its challenge and a state. */
	static Pkce create() {
		String verifier = random(32);
		return new Pkce(verifier, challenge(verifier), random(24));
	}

	/** The S256 challenge for {@code verifier}: base64url, unpadded, of its SHA-256. */
	static String challenge(String verifier) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
			return B64.encodeToString(hash);
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	static String random(int bytes) {
		byte[] b = new byte[bytes];
		RANDOM.nextBytes(b);
		return B64.encodeToString(b);
	}

	@Override
	public String toString() {
		return "Pkce[S256]";
	}
}
