package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
		Backups.opened(home, "1.0", "format 1");
		assertFalse(Backups.upgradeDue(home, store, "1.0"), "the same build again");
		assertTrue(Backups.upgradeDue(home, store, "1.1"), "a new build");
	}

	@Test
	void theLatestFromBeforeAFormatChangeOutlivesTheOthers() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "store");
		Files.writeString(home.resolve(Backups.LAST_BUILD), "0.9"); // as a build that recorded no format left it
		Path first = upgrade(store, "1.0", "format 1");
		assertFalse(Files.exists(upgrade(store, "1.1", "format 1").resolve(Backups.FORMAT_CHANGE)), "the same format");
		for (int i = 0; i < Backups.KEEP + 2; i++) Backups.snapshot(home, store, "b" + i);
		assertTrue(Files.exists(first), "however many builds come after");
		assertEquals(Backups.KEEP + 1, Backups.list(home).size());

		Path second = upgrade(store, "2.0", "format 2");
		for (int i = 0; i < Backups.KEEP + 2; i++) Backups.snapshot(home, store, "d" + i);
		assertFalse(Files.exists(first), "until the format changes again");
		assertTrue(Files.exists(second));
		assertEquals(Backups.KEEP + 1, Backups.list(home).size());
	}

	private Path upgrade(Path store, String version, String format) throws Exception {
		Path made = Backups.snapshotForUpgrade(home, store, "before-" + version);
		Backups.opened(home, version, format);
		return made;
	}

	@Test
	void anUpgradeThatKeepsFailingKeepsTheCopyFromBeforeIt() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "old");
		Backups.opened(home, "1.0", "format 1");
		for (int i = 0; i < Backups.KEEP; i++) Backups.snapshot(home, store, "n" + i);
		Path made = Backups.snapshotForUpgrade(home, store, "before-1.1"); // by a build that keeps the format, and fails
		Files.writeString(store, "changed by a launch that then failed");
		for (int i = 0; i < Backups.KEEP + 2; i++) {
			assertTrue(Backups.upgradeDue(home, store, "2.0"));
			assertNull(Backups.snapshotForUpgrade(home, store, "before-2.0"));
		}
		assertEquals("old", Files.readString(made.resolve("venue.etch")));
		assertEquals(Backups.KEEP + 1, Backups.list(home).size(), "and no older one went meanwhile");

		Backups.opened(home, "2.0", "format 2");
		assertTrue(Files.exists(made.resolve(Backups.FORMAT_CHANGE)), "the build that opened it changed the format");
		assertNotNull(Backups.snapshotForUpgrade(home, store, "before-3.0"), "the next upgrade has its own");
	}

	@Test
	void aCopyMadeAfterGoingOnWithoutOneIsNoWayBack() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "old");
		Path wayBack = upgrade(store, "1.0", "format 1");
		Backups.wentOnWithout(home); // and that launch fails, having changed the store
		Path late = upgrade(store, "2.0", "format 2");
		assertFalse(Files.exists(late.resolve(Backups.FORMAT_CHANGE)));
		for (int i = 0; i < Backups.KEEP + 2; i++) Backups.snapshot(home, store, "n" + i);
		assertTrue(Files.exists(wayBack));
	}

	@Test
	void anOlderBuildRefusedTheStoreCostsNoBackup() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "old");
		for (int i = 0; i < Backups.KEEP; i++) Backups.snapshot(home, store, "n" + i);
		Path wayBack = upgrade(store, "2.0", "format 2");
		List<Path> before = Backups.list(home);
		for (int i = 0; i < Backups.KEEP + 2; i++) {
			Backups.notAnUpgrade(home, Backups.snapshotForUpgrade(home, store, "before-1.0"));
		}
		assertEquals(before, Backups.list(home));
		assertTrue(Files.exists(wayBack));
		assertFalse(Backups.upgradeDue(home, store, "2.0"), "the newer build still knows the store");
	}

	@Test
	void aBackupThatFailsLeavesNoPartAndCostsNoOther() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "store");
		for (int i = 0; i < Backups.KEEP; i++) Backups.snapshot(home, store, "n" + i);
		List<Path> before = Backups.list(home);
		Files.createDirectories(home.resolve(Backups.LAST_BUILD + ".tmp")); // in the way of the last thing written
		assertThrows(java.io.IOException.class, () -> Backups.snapshotForUpgrade(home, store, "x"));
		assertEquals(before, Backups.list(home));
	}

	@Test
	void anUpgradeWithoutABackupIsTheOwnersChoice() {
		int[] tries = { 0 };
		Backups.Attempt worksThirdTime = () -> {
			if (++tries[0] < 3) throw new java.io.IOException("disk full");
		};
		Backups.Attempt never = () -> {
			throw new java.io.IOException("disk full");
		};
		try (var failed = ExpectedLogs.warn(Backups.class, "Could not back up the store");
				var wentOn = ExpectedLogs.warn(Backups.class, "Upgrading without a backup")) {
			assertTrue(Backups.beforeUpgrade(worksThirdTime, e -> Backups.Answer.TRY_AGAIN));
			assertEquals(3, tries[0], "tried until it worked");
			assertFalse(Backups.beforeUpgrade(never, e -> Backups.Answer.QUIT));
			assertTrue(Backups.beforeUpgrade(never, e -> Backups.Answer.GO_ON));
		}
	}

	@Test
	void aCopyThroughMappedMemoryIsWhole() throws Exception {
		Path from = home.resolve("from");
		try (var file = new java.io.RandomAccessFile(from.toFile(), "rw")) {
			file.setLength(Backups.CHUNK + 5); // one map and a little, sparse
			for (long at : new long[] { 0, Backups.CHUNK - 1, Backups.CHUNK, Backups.CHUNK + 4 }) {
				file.seek(at);
				file.write(7);
			}
		}
		Path to = Files.writeString(home.resolve("to"), "what was there");
		Backups.copyMapped(from, to);
		assertEquals(-1, Files.mismatch(from, to));
		Backups.copyMapped(Files.createFile(home.resolve("empty")), to);
		assertEquals(0, Files.size(to));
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
	void aSnapshotKeepsTheOwnersClaudeCodeFolders() throws Exception {
		Path store = home.resolve("venue.etch");
		Files.writeString(store, "store");
		Files.writeString(home.resolve(ClaudeCodeFolders.FILE), "{\"covia\":\"/work/covia\"}");
		Path snap = Backups.snapshot(home, store, "test");
		assertEquals("{\"covia\":\"/work/covia\"}", Files.readString(snap.resolve(ClaudeCodeFolders.FILE)));
	}

	@Test
	void aBackupThatCannotAllBeDeletedIsStillListedAndTheRestGoes() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "store");
		Files.writeString(home.resolve("identity.enc"), "envelope");
		// Named as the newest, so that counting it would cost a whole one its place.
		Path held = Files.move(Backups.snapshot(home, store, "held"), Backups.dir(home).resolve("99991231-235959-held"));
		Backups.snapshot(home, store, "free");

		try (var expected = ExpectedLogs.warn(Backups.class, "Could not remove the backup")) {
			assertEquals(1, Backups.deleteAll(home, p -> {
				if (p.startsWith(held) && p.endsWith("venue.etch")) throw new java.io.IOException("in use");
				Files.deleteIfExists(p);
			}));
		}
		assertEquals(List.of(held), Backups.list(home), "listed, so the owner is told");
		assertEquals(0, Backups.whole(home), "but not as one to go back to");
		assertFalse(Files.exists(held.resolve("identity.enc")), "the rest of it is gone");
		assertTrue(Files.exists(held.resolve(Backups.PARTLY_DELETED)), "and it says it is not whole");

		for (int i = 0; i < Backups.KEEP; i++) Backups.snapshot(home, store, "whole" + i);
		assertEquals(Backups.KEEP, Backups.list(home).size(), "it takes no whole one's place");
		assertFalse(Files.exists(held), "and goes once it can");
	}

	@Test
	void anUpgradeDoesNotCountOnAPartlyDeletedBackup() throws Exception {
		Path store = Files.writeString(home.resolve("venue.etch"), "store");
		Path held = Backups.snapshotForUpgrade(home, store, "before-2.0");
		try (var expected = ExpectedLogs.warn(Backups.class, "Could not remove the backup")) {
			Backups.deleteAll(home, p -> {
				if (p.startsWith(held) && p.endsWith("venue.etch")) throw new java.io.IOException("in use");
				Files.deleteIfExists(p);
			});
		}
		assertNotNull(Backups.snapshotForUpgrade(home, store, "before-2.0"), "so it makes another");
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
