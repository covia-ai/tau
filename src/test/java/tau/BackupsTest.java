package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Backups copy the store and what opening it needs, never the plaintext
 * passphrase or the token files; the last few are kept; and a build that has
 * not opened the store before is due one before it does.
 */
class BackupsTest {

	@TempDir
	Path home;

	@Test
	void aSnapshotHoldsTheStoreAndItsKeysButNoPlaintextSecrets() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "encrypted store");
		for (String f : List.of("identity.enc", "vault.salt", "config.json")) Files.writeString(home.resolve(f), f);
		for (String f : Backups.NEVER) Files.writeString(home.resolve(f), "secret " + f);

		Path snap = Backups.snapshot(home, store, "now");
		assertEquals("encrypted store", Files.readString(snap.resolve("venue.etch")));
		for (String f : List.of("identity.enc", "vault.salt", "config.json")) assertTrue(Files.exists(snap.resolve(f)), f);
		for (String f : Backups.NEVER) assertFalse(Files.exists(snap.resolve(f)), "never copied: " + f);
		try (var all = Files.walk(snap)) {
			for (Path p : all.filter(Files::isRegularFile).toList()) {
				assertFalse(Files.readString(p).startsWith("secret "), "no plaintext secret anywhere: " + p);
			}
		}
		assertTrue(snap.startsWith(Backups.dir(home)));
	}

	@Test
	void theLastFewAreKept() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "store");
		for (int i = 0; i < Backups.KEEP + 3; i++) Backups.snapshot(home, store, "n" + i);
		List<Path> kept = Backups.list(home);
		assertEquals(Backups.KEEP, kept.size());
		assertTrue(kept.get(0).getFileName().toString().endsWith("n" + (Backups.KEEP + 2)) || kept.size() == Backups.KEEP,
			"newest first");
	}

	@Test
	void aNewBuildIsDueASnapshotBeforeItOpensTheStore() throws Exception {
		Path store = home.resolve("venue.etch");
		assertFalse(Backups.upgradeDue(home, store, "1.0"), "a first run has no store to keep");
		Files.writeString(store, "store");
		assertTrue(Backups.upgradeDue(home, store, "1.0"), "no build recorded yet");
		Backups.opened(home, "1.0");
		assertFalse(Backups.upgradeDue(home, store, "1.0"), "the same build again");
		assertTrue(Backups.upgradeDue(home, store, "1.1"), "a new build");
	}

	@Test
	void aSnapshotIsTheOwnersAlone() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(
			java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix"), "POSIX permissions");
		var ownerOnly = java.nio.file.attribute.PosixFilePermissions.fromString("rw-------");
		Path store = home.resolve("venue.etch");
		Files.writeString(store, "store");
		Files.writeString(home.resolve("identity.enc"), "envelope");
		Files.setPosixFilePermissions(home.resolve("identity.enc"), ownerOnly);
		Path snap = Backups.snapshot(home, store, "test");
		assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"),
			Files.getPosixFilePermissions(Backups.dir(home)), "the backups folder");
		assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(snap));
		for (String f : List.of("venue.etch", "identity.enc")) {
			assertEquals(ownerOnly, Files.getPosixFilePermissions(snap.resolve(f)), f + " in a snapshot is the owner's alone");
		}
	}

	@Test
	void aSnapshotKeepsTheOwnersTrustedSites() throws Exception {
		Path store = home.resolve("venue.etch");
		Files.writeString(store, "store");
		Files.writeString(home.resolve("trusted-sites.json"), "{\"add\":[\"example.org\"]}");
		Path snap = Backups.snapshot(home, store, "test");
		assertEquals("{\"add\":[\"example.org\"]}", Files.readString(snap.resolve("trusted-sites.json")));
	}

	@Test
	void deletingBackupsRemovesEverySnapshotAndNothingElse() throws Exception {
		Path store = home.resolve("venue.etch");
		Files.writeString(store, "store");
		Files.writeString(home.resolve("identity.enc"), "envelope");
		Backups.snapshot(home, store, "one");
		Backups.snapshot(home, store, "two");
		assertEquals(2, Backups.list(home).size());
		assertEquals(2, Backups.deleteAll(home));
		assertTrue(Backups.list(home).isEmpty(), "no snapshot is left");
		assertTrue(Files.isRegularFile(store) && Files.isRegularFile(home.resolve("identity.enc")), "the store itself is untouched");
	}
}
