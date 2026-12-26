package tau.vault;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import tau.ExpectedLogs;

/** Changing the passphrase: the owner is never locked out, whatever goes wrong and whichever build made the vault. */
@Execution(ExecutionMode.CONCURRENT)
class ChangePassphraseTest {

	private static final String SEED = "5e".repeat(32);
	private static final String OLD = "the old passphrase", NEW = "a new passphrase";

	/** What the first build to have a vault (c15c52f, 30 August 2026) wrote for {@link #SEED} and one provider key. */
	private static final String FIRST_PASSPHRASE = "the first owner's passphrase";
	private static final String FIRST_SALT = "de690926ee49c46db97c79475dad09e4";
	private static final String FIRST_IDENTITY = "0369feb8151673872d36c706a6e5bbbf1199a7bc85221d6ba687be0292d45ddc"
		+ "af41c4123555967d6e598bedeec25ccd86db4c741a24eb764f8f9583";
	private static final String FIRST_KEYS = "aad5696609c36fcf12975c651d580c4566e42126bade5b0d6f2d092c7172ac80"
		+ "70a11278e697d502bd11a0944baf9d4bb479c15e4ede1ef0f9744591531373cafcc86d4b5c0f69";

	private static Vault open(Path home, String passphrase) throws IOException {
		return Vault.open(home, passphrase.toCharArray());
	}

	private static void change(Vault vault, String current, String next) throws IOException {
		vault.changePassphrase(current.toCharArray(), next.toCharArray(), SEED);
	}

	private static byte[] identity(Path home) throws IOException {
		return Files.readAllBytes(home.resolve(Vault.IDENTITY_FILE));
	}

	private static boolean opens(Vault vault) throws IOException {
		try {
			return vault.seedHex().equals(SEED);
		} catch (Vault.WrongPassphrase e) {
			return false;
		}
	}

	@Test
	void theNewPassphraseOpensTheSameIdentityAndTheOldOneNoLongerDoes(@TempDir Path home) throws Exception {
		Vault vault = open(home, OLD);
		vault.storeSeed(SEED);
		byte[] salt = Files.readAllBytes(home.resolve(Vault.SALT_FILE));

		change(vault, OLD, NEW);

		assertTrue(opens(open(home, NEW)));
		assertThrows(Vault.WrongPassphrase.class, open(home, OLD)::seedHex);
		assertTrue(opens(vault), "the open vault goes on under the new passphrase");
		assertArrayEquals(salt, Files.readAllBytes(home.resolve(Vault.SALT_FILE)), "one file changes, never two");
	}

	@Test
	void aWrongCurrentPassphraseOrAnotherIdentityChangesNothing(@TempDir Path home) throws Exception {
		Vault vault = open(home, OLD);
		vault.storeSeed(SEED);
		byte[] before = identity(home);

		assertThrows(Vault.WrongPassphrase.class, () -> change(vault, "not the passphrase", NEW));
		assertThrows(IOException.class,
			() -> vault.changePassphrase(OLD.toCharArray(), NEW.toCharArray(), "7f".repeat(32)));

		assertArrayEquals(before, identity(home));
	}

	@Test
	void aMissingSaltIsNeverReplacedByAChange(@TempDir Path home) throws Exception {
		Vault vault = open(home, OLD);
		vault.storeSeed(SEED);
		Path salt = home.resolve(Vault.SALT_FILE);
		Files.delete(salt);

		assertThrows(Vault.FilesUnusable.class, () -> change(vault, OLD, NEW));
		assertFalse(Files.exists(salt), "or the right passphrase would look wrong once the real one is put back");
	}

	@Test
	void aDamagedFileIsNotBlamedOnThePassphrase(@TempDir Path home) throws Exception {
		Vault vault = open(home, OLD);
		vault.storeSeed(SEED);
		for (String name : new String[] { Vault.SALT_FILE, Vault.IDENTITY_FILE }) {
			Path file = home.resolve(name);
			byte[] whole = Files.readAllBytes(file);
			Files.write(file, java.util.Arrays.copyOf(whole, whole.length / 2));
			assertThrows(Vault.FilesUnusable.class, () -> change(vault, OLD, NEW), name + " cut short");
			Files.write(file, whole);
		}
		byte[] bad = identity(home);
		bad[bad.length - 1] ^= 1;
		Files.write(home.resolve(Vault.IDENTITY_FILE), bad);

		assertThrows(Vault.FilesUnusable.class, () -> change(vault, OLD, NEW), "one bit changed");

		assertArrayEquals(bad, identity(home), "left as it is, for the owner to put right");
	}

	@Test
	void aPowerCutAtAnyMomentLeavesOnePassphraseWorking(@TempDir Path home) throws Exception {
		powerCuts(home, true);
	}

	@Test
	void soItDoesWhereTheDiskCannotRenameInOneStep(@TempDir Path home) throws Exception {
		powerCuts(home, false);
	}

	/** Cuts the power at each moment of a change in turn, then starts again as Tau does. */
	private static void powerCuts(Path home, boolean atomicMoves) throws Exception {
		Vault old = open(home, OLD);
		Vault changed = open(home, NEW); // the same salt, so the key a change arrives at
		int cuts = 0, kept = 0;
		try (var expected = ExpectedLogs.warn(SafeFile.class, "Restoring")) {
			for (boolean cut = true; cut; cuts++) {
				old.storeSeed(SEED);
				try {
					// Both keys are derived once, above: deriving is slow and touches no file.
					old.handOver(changed.savingThrough(new Disks.Failing(cuts, atomicMoves)), SEED);
					cut = false;
				} catch (Disks.PowerCut e) {
					// what is on the disk now is what the next start finds
				}
				assertTrue(Vault.exists(home), "cut " + cuts + ": the next start unlocks, never sets up afresh");
				boolean oldOpens = opens(old), newOpens = opens(changed);
				assertTrue(oldOpens ^ newOpens, "cut " + cuts + ": old opens " + oldOpens + ", new opens " + newOpens);
				if (oldOpens) kept++;
				if (!cut) assertTrue(newOpens, "uninterrupted, the new passphrase is in place");
				assertFalse(Files.exists(SafeFile.sibling(home.resolve(Vault.IDENTITY_FILE), SafeFile.TEMP)));
				assertFalse(Files.exists(SafeFile.sibling(home.resolve(Vault.IDENTITY_FILE), SafeFile.ASIDE)));
			}
		}
		assertTrue(cuts > 5 && kept >= 4, "the power was cut before and during the save: " + cuts + ", " + kept);
	}

	@Test
	void aFullDiskKeepsTheOldPassphraseAndTheChangeCanBeTriedAgain(@TempDir Path home) throws Exception {
		Vault old = open(home, OLD), changed = open(home, NEW);
		old.storeSeed(SEED);

		assertThrows(IOException.class, () -> old.handOver(changed.savingThrough(Disks.FAILS_HALFWAY), SEED));
		assertTrue(opens(old));

		old.handOver(changed, SEED);
		assertTrue(opens(changed));
	}

	@Test
	void aVaultFromTheFirstBuildChangesOnceItsProviderKeysHaveMovedOut(@TempDir Path home) throws Exception {
		Files.write(home.resolve(Vault.SALT_FILE), HexFormat.of().parseHex(FIRST_SALT));
		Files.write(home.resolve(Vault.IDENTITY_FILE), HexFormat.of().parseHex(FIRST_IDENTITY));
		Files.write(home.resolve(Vault.KEYS_FILE), HexFormat.of().parseHex(FIRST_KEYS));
		Vault first = open(home, FIRST_PASSPHRASE), changed = open(home, NEW);
		assertTrue(opens(first));

		assertThrows(Vault.KeysStillInside.class, () -> first.handOver(changed, SEED));
		assertTrue(opens(first));
		assertEquals("not-a-real-key", first.apiKeys().get("ANTHROPIC_API_KEY"), "no key is lost");

		first.clearApiKeys(); // as the launch does once the keys are in the secret stores
		first.handOver(changed, SEED);
		assertTrue(opens(changed));
		assertFalse(opens(first));
	}

	@Test
	void keysThatNoPassphraseOpensDoNotStandInTheWay(@TempDir Path home) throws Exception {
		Vault old = open(home, OLD), changed = open(home, NEW);
		old.storeSeed(SEED);
		Files.write(home.resolve(Vault.KEYS_FILE), new byte[40]);

		old.handOver(changed, SEED);

		assertTrue(opens(changed));
	}
}
