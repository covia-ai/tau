package tau.vault;

import java.util.Arrays;

/** The rule for a vault passphrase being set, the same at first run, in recovery and in Settings. */
public final class NewPassphrase {

	/** The fewest characters a passphrase may have. */
	public static final int MIN_LENGTH = 8;

	private NewPassphrase() {
	}

	/** Why {@code chosen}, typed a second time as {@code again}, cannot be the passphrase, or null when it can. */
	public static String problem(char[] chosen, char[] again) {
		if (chosen.length < MIN_LENGTH) return "Use at least " + MIN_LENGTH + " characters.";
		if (!Arrays.equals(chosen, again)) return "The passphrases don't match.";
		return null;
	}
}
