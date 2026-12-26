package tau.vault;

import convex.core.crypto.AKeyPair;
import convex.core.crypto.BIP39;
import convex.core.crypto.SLIP10;
import convex.core.data.Blob;

/**
 * The identity's BIP39 recovery phrase — the offline backup of the venue's
 * Ed25519 key. A thin, friendly wrapper over Convex's {@link BIP39}/{@link SLIP10}
 * so the onboarding UI can generate, validate and derive without touching the
 * crypto directly. The phrase reconstructs the same 32-byte Ed25519 seed the
 * venue runs under, independent of the vault passphrase.
 */
public final class Mnemonic {

	public static final int DEFAULT_WORDS = 12;

	/** The fewest words a phrase may have when setting up. */
	static final int MIN_WORDS = 12;

	private Mnemonic() {
	}

	/** A fresh, cryptographically-random phrase ({@code words} must be a multiple of 3). */
	public static String generate(int words) {
		return BIP39.createSecureMnemonic(words);
	}

	/** True if {@code phrase} is a recovery phrase to take: 12 to 24 BIP39 words, with their checksum. */
	public static boolean isValid(String phrase) {
		return checkReason(phrase) == null;
	}

	/** Null if {@code phrase} is one {@link #isValid} takes, otherwise a human-readable reason. */
	public static String checkReason(String phrase) {
		String words = normalise(phrase);
		int n = words.isEmpty() ? 0 : words.split(" ").length;
		if (n < MIN_WORDS) return "a recovery phrase has at least " + MIN_WORDS + " words, not " + n;
		return BIP39.checkMnemonic(words);
	}

	/**
	 * True if {@code phrase} is a BIP39 mnemonic of any length. Only for
	 * reopening data that the phrase is then checked against; setting up asks
	 * for one {@link #isValid} takes.
	 */
	public static boolean isAnyLength(String phrase) {
		return BIP39.checkMnemonic(normalise(phrase)) == null;
	}

	/**
	 * Derives the 32-byte Ed25519 seed (hex) the venue runs under from a phrase —
	 * BIP39 seed (PBKDF2-HMAC-SHA512) then the SLIP-10 ed25519 master. Matches
	 * what the venue writes for its own key.
	 *
	 * @throws IllegalArgumentException if the phrase is not a BIP39 mnemonic ({@link #isAnyLength})
	 */
	public static String toSeedHex(String phrase) {
		String reason = BIP39.checkMnemonic(normalise(phrase));
		if (reason != null) throw new IllegalArgumentException("invalid recovery phrase: " + reason);
		Blob seed64 = BIP39.getSeed(normalise(phrase), "");
		AKeyPair keyPair = SLIP10.deriveKeyPair(seed64);
		return keyPair.getSeed().toHexString();
	}

	/** Lower-cased, single-spaced, trimmed — how BIP39 wants the words. */
	static String normalise(String phrase) {
		return (phrase == null) ? "" : phrase.strip().replaceAll("\\s+", " ").toLowerCase(java.util.Locale.ROOT);
	}
}
