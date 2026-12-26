package tau;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.RememberedPassphrase;

final class RememberedPassphraseTest {

	@TempDir
	Path home;

	@Test
	void storesPlaintextUtf8AndLoadsItExactly() throws Exception {
		char[] passphrase = "correct horse 🐎 battery staple".toCharArray();

		RememberedPassphrase.store(home, passphrase);

		Path file = home.resolve("unlock.passphrase");
		assertTrue(Files.isRegularFile(file));
		assertEquals(new String(passphrase), Files.readString(file, StandardCharsets.UTF_8));
		assertArrayEquals(passphrase, RememberedPassphrase.load(home));
		assertTrue(RememberedPassphrase.exists(home));
	}

	@Test
	void theStoredFileIsOwnerOnly() throws Exception {
		Assumptions.assumeTrue(home.getFileSystem().supportedFileAttributeViews().contains("posix"), "POSIX permissions");
		var ownerOnly = PosixFilePermissions.fromString("rw-------");
		Path file = home.resolve("unlock.passphrase");

		RememberedPassphrase.store(home, "first".toCharArray());
		assertEquals(ownerOnly, Files.getPosixFilePermissions(file));

		Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
		RememberedPassphrase.store(home, "next".toCharArray());
		assertEquals(ownerOnly, Files.getPosixFilePermissions(file));
		assertEquals("next", Files.readString(file), "nothing of a longer one is left");
	}

	@Test
	void clearSaysWhenItCouldNotDelete() throws Exception {
		assertTrue(RememberedPassphrase.clear(home), "nothing stored is nothing left");
		// A folder with something in it stands for a file the system will not delete.
		Files.createDirectories(home.resolve("unlock.passphrase").resolve("in the way"));
		assertFalse(RememberedPassphrase.clear(home));
	}

	@Test
	void clearRemovesRememberedPassphrase() throws Exception {
		Files.createDirectories(home);
		Files.writeString(home.resolve("unlock.passphrase"), "current");

		RememberedPassphrase.clear(home);

		assertFalse(Files.exists(home.resolve("unlock.passphrase")));
	}
}
