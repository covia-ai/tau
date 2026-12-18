package tau.vault;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import tau.ExpectedLogs;

/** Saving a file on plain bytes: each failure leaves the old copy whole and nothing beside it. */
@Execution(ExecutionMode.CONCURRENT)
class SafeFileTest {

	private static final byte[] OLD = { 1, 2, 3, 4, 5, 6, 7, 8 };
	private static final byte[] NEW = { 9, 8, 7, 6, 5, 4, 3, 2, 1, 0 };

	private static Path saved(Path dir) throws IOException {
		Path file = dir.resolve("file.enc");
		SafeFile.write(file, OLD, SafeFile.REAL);
		return file;
	}

	private static void assertOnlyOld(Path file) throws IOException {
		assertArrayEquals(OLD, Files.readAllBytes(file), "the old copy is whole");
		assertFalse(Files.exists(SafeFile.sibling(file, SafeFile.TEMP)), "no temporary file is left");
		assertFalse(Files.exists(SafeFile.sibling(file, SafeFile.ASIDE)), "nothing is left aside");
	}

	@Test
	void aSaveReplacesTheFile(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		SafeFile.write(file, NEW, SafeFile.REAL);
		assertArrayEquals(NEW, Files.readAllBytes(file));
	}

	@Test
	void aSaveThatFailsPartwayKeepsTheOldCopy(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		assertThrows(IOException.class, () -> SafeFile.write(file, NEW, Disks.FAILS_HALFWAY));
		assertOnlyOld(file);
	}

	@Test
	void aSaveWhoseMoveFailsKeepsTheOldCopy(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		assertThrows(IOException.class, () -> SafeFile.write(file, NEW, Disks.MOVE_FAILS));
		assertOnlyOld(file);
	}

	@Test
	void aSaveWithoutAtomicMovesReplacesTheFileAndLeavesNothingAside(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		SafeFile.write(file, NEW, Disks.NO_ATOMIC_MOVE);
		assertArrayEquals(NEW, Files.readAllBytes(file));
		assertFalse(Files.exists(SafeFile.sibling(file, SafeFile.ASIDE)));
		assertFalse(Files.exists(SafeFile.sibling(file, SafeFile.TEMP)));
	}

	@Test
	void aSaveWithoutAtomicMovesThatFailsPutsTheOldCopyBack(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		assertThrows(IOException.class, () -> SafeFile.write(file, NEW, Disks.NO_ATOMIC_MOVE_AND_THE_NEW_COPY_FAILS));
		assertOnlyOld(file);
	}

	@Test
	void settlingPutsBackACopySetAsideOverATornOne(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		// A save without atomic moves set the good copy aside, then stopped with a torn copy in its place.
		Files.move(file, SafeFile.sibling(file, SafeFile.ASIDE));
		Files.write(file, new byte[] { 9, 9 });
		try (var expected = ExpectedLogs.warn(SafeFile.class, "Restoring")) {
			SafeFile.settle(file);
		}
		assertOnlyOld(file);
	}

	@Test
	void settlingRemovesATemporaryFileAndKeepsTheGoodCopy(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		Files.write(SafeFile.sibling(file, SafeFile.TEMP), new byte[] { 1, 2 });
		SafeFile.settle(file);
		assertOnlyOld(file);
	}

	@Test
	void theNextSaveTidiesWhatAnInterruptedOneLeft(@TempDir Path dir) throws Exception {
		Path file = saved(dir);
		Files.write(SafeFile.sibling(file, SafeFile.TEMP), new byte[] { 1, 2 });
		SafeFile.write(file, NEW, SafeFile.REAL);
		assertArrayEquals(NEW, Files.readAllBytes(file));
		assertFalse(Files.exists(SafeFile.sibling(file, SafeFile.TEMP)));
	}
}
