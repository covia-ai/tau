package tau.vault;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import tau.ExpectedLogs;

/**
 * A crash or a failure while the vault saves a file leaves the last good copy
 * in place, and the next start tidies whatever the save left behind, end to end
 * through the vault. Argon2id is deliberately slow, so the save itself is
 * tested on plain bytes in {@link SafeFileTest}.
 */
@Execution(ExecutionMode.CONCURRENT)
class VaultSavingTest {

	private static final char[] PASSPHRASE = "a passphrase".toCharArray();

	private static String newSeed() {
		return Mnemonic.toSeedHex(Mnemonic.generate(12));
	}

	private static Path identity(Path home) {
		return home.resolve(Vault.IDENTITY_FILE);
	}

	@Test
	void aSaveThatFailsPartwayKeepsTheOldIdentity(@TempDir Path home) throws Exception {
		String seed = newSeed();
		Vault vault = Vault.open(home, PASSPHRASE);
		vault.storeSeed(seed);
		byte[] before = Files.readAllBytes(identity(home));

		assertThrows(IOException.class, () -> vault.savingThrough(Disks.FAILS_HALFWAY).storeSeed(newSeed()));

		assertArrayEquals(before, Files.readAllBytes(identity(home)), "the saved identity is untouched");
		assertFalse(Files.exists(SafeFile.sibling(identity(home), SafeFile.TEMP)), "the half-written copy is gone");
		assertEquals(seed, Vault.open(home, PASSPHRASE).seedHex(), "the old identity still opens");
	}

	@Test
	void startUpRemovesATemporaryFileACrashLeftBehind(@TempDir Path home) throws Exception {
		String seed = newSeed();
		Vault.open(home, PASSPHRASE).storeSeed(seed);
		// A crash after part of the new copy reached the disk, before it was moved into place.
		Path temp = SafeFile.sibling(identity(home), SafeFile.TEMP);
		Files.write(temp, new byte[] { 1, 2, 3, 4, 5 });

		assertTrue(Vault.exists(home));
		assertFalse(Files.exists(temp), "start-up removed the unfinished copy");
		assertEquals(seed, Vault.open(home, PASSPHRASE).seedHex(), "the good copy still opens");
	}

	@Test
	void aTemporaryFileOnItsOwnIsNoVault(@TempDir Path home) throws Exception {
		// A crash during the very first save: nothing was ever stored, so the next start onboards.
		Path temp = SafeFile.sibling(identity(home), SafeFile.TEMP);
		Files.write(temp, new byte[60]);

		assertFalse(Vault.exists(home));
		assertFalse(Files.exists(temp));
	}

	@Test
	void aCopySetAsideWithNoIdentityIsStillTheVault(@TempDir Path home) throws Exception {
		String seed = newSeed();
		Vault.open(home, PASSPHRASE).storeSeed(seed);
		Files.move(identity(home), SafeFile.sibling(identity(home), SafeFile.ASIDE));

		try (var expected = ExpectedLogs.warn(SafeFile.class, "Restoring")) {
			assertTrue(Vault.exists(home), "start-up unlocks the identity set aside, never onboards over it");
		}
		assertEquals(seed, Vault.open(home, PASSPHRASE).seedHex());
	}

	@Test
	void aFailedFirstSaltLeavesNoSaltToBlockTheNextStart(@TempDir Path home) throws Exception {
		assertThrows(IOException.class, () -> Vault.open(home, PASSPHRASE, Disks.FAILS_HALFWAY));

		Path salt = home.resolve(Vault.SALT_FILE);
		assertFalse(Files.exists(salt), "no torn salt for the next start to refuse");
		assertFalse(Files.exists(SafeFile.sibling(salt, SafeFile.TEMP)));
		String seed = newSeed();
		Vault.open(home, PASSPHRASE).storeSeed(seed);
		assertEquals(seed, Vault.open(home, PASSPHRASE).seedHex());
	}

	@Test
	void aSavedIdentityIsReadableByItsOwnerAlone(@TempDir Path home) throws Exception {
		if (!home.getFileSystem().supportedFileAttributeViews().contains("posix")) return;
		Vault.open(home, PASSPHRASE).storeSeed(newSeed());
		assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(identity(home)));
	}
}
