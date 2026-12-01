package tau.ui.files;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletionException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.Maps;
import tau.EmbeddedVenue;
import tau.ExpectedLogs;
import tau.FileRoots;
import tau.Identity;
import tau.PersonalDrives;
import tau.SharedVenue;
import tau.files.FileSource;
import tau.files.VenueFiles;
import tau.ui.Problems;

/**
 * Why a change on the Files screen failed, as its reason line says
 * ({@link Problems#fileLine}): a refusal one of Tau's own checks wrote for
 * the owner reaches the screen as written, directly or handed on by a
 * future; a failure from the venue or the platform is described, without its
 * raw text.
 */
class FileReasonTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	Path dir;

	@Test
	void aChecksOwnWordsReachTheScreenUnchanged() throws Exception {
		EmbeddedVenue venue = shared.venue();
		PersonalDrives drives = new PersonalDrives(venue, Identity.of("file-reasons").userDID(venue.did()));
		drives.create("notes");
		Exception duplicate = assertThrows(Exception.class, () -> drives.create("notes"));
		assertEquals(duplicate.getMessage(), Problems.fileLine(duplicate));
		assertEquals(duplicate.getMessage(), Problems.fileLine(new CompletionException(duplicate)));

		FileRoots roots = new FileRoots(dir, Maps.empty());
		Path folder = Files.createDirectory(dir.resolve("folder"));
		roots.add("docs", folder, true);
		Exception taken = assertThrows(Exception.class, () -> roots.add("docs", folder, true));
		assertEquals(taken.getMessage(), Problems.fileLine(taken));
		Path file = Files.writeString(dir.resolve("note.txt"), "a note");
		Exception notAFolder = assertThrows(Exception.class, () -> roots.add("note", file, true));
		assertEquals(notAFolder.getMessage(), Problems.fileLine(notAFolder));

		// Tau's own words on an IOException too: the saved folders, unreadable.
		Path other = Files.createDirectory(dir.resolve("other"));
		Files.writeString(other.resolve(FileRoots.FILE), "[]");
		Exception unreadable = assertThrows(Exception.class, () -> new FileRoots(other, Maps.empty()).list());
		assertEquals(unreadable.getMessage(), Problems.fileLine(unreadable));
	}

	@Test
	void aFailureFromElsewhereIsDescribedWithoutItsRawText() throws Exception {
		EmbeddedVenue venue = shared.venue();
		VenueFiles files = new VenueFiles(venue, Identity.of("file-reasons-elsewhere").userDID(venue.did()));
		FileSource.Root nowhere = new FileSource.Root("dlfs:nowhere", "nowhere", "drive", false, null);
		Exception fromVenue = assertThrows(Exception.class, () -> files.list(nowhere, ""));
		Exception badPath = assertThrows(Exception.class, () -> Path.of("a\0b"));
		// A plain IllegalArgumentException, as Tau's checks raise, but raised by the platform.
		Exception fromPlatform = assertThrows(IllegalArgumentException.class, () -> new java.util.ArrayList<>(-1));
		try (var logs = ExpectedLogs.warn(Problems.class, "problem")) {
			for (Exception e : new Exception[] { fromVenue, badPath, fromPlatform }) {
				String line = Problems.fileLine(new CompletionException(e));
				assertFalse(line.isBlank(), e.toString());
				assertFalse(line.contains(e.getMessage()), line);
			}
		}
	}
}
