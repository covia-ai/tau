package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.adapter.DLFSAdapter;

class PersonalDrivesTest {

	@RegisterExtension static final SharedVenue shared = new SharedVenue();

	@Test
	void defaultIsCreatedOnce() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("drive-default").userDID(venue.did());
		PersonalDrives drives = new PersonalDrives(venue, did);
		assertTrue(drives.list().isEmpty());
		drives.initialise();
		assertEquals(List.of(PersonalDrives.DEFAULT), drives.list());
		long jobs = RecordedJobs.of(venue, did);
		new PersonalDrives(venue, did).initialise();
		assertEquals(jobs, RecordedJobs.of(venue, did), "another bind needs no jobs or model calls");
	}

	@Test
	void initialisedUserWithNoDrivesStaysEmpty() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("drive-removed").userDID(venue.did());
		// A saved installation whose initial storage has since been removed.
		venue.clientAs(did).run("v/ops/covia/write", Maps.of("path", PersonalDrives.INITIALISED, "value", true))
			.get(5, TimeUnit.SECONDS);
		PersonalDrives drives = new PersonalDrives(venue, did);
		long jobs = RecordedJobs.of(venue, did);
		drives.initialise();
		assertTrue(drives.list().isEmpty());
		assertEquals(jobs, RecordedJobs.of(venue, did));
	}

	@Test
	void drivesAndTheirContentsBelongToTheUserNotTheAgent() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String owner = Identity.of("drive-owner").userDID(venue.did());
		String other = Identity.of("drive-other").userDID(venue.did());
		PersonalDrives first = new PersonalDrives(venue, owner);
		PersonalDrives second = new PersonalDrives(venue, other);
		first.initialise();
		second.initialise();
		venue.clientAs(owner).run("v/ops/dlfs/write", Maps.of("drive", PersonalDrives.DEFAULT,
			"path", "note.txt", "content", "private note")).get(5, TimeUnit.SECONDS);
		DLFSAdapter adapter = (DLFSAdapter) venue.engine().getAdapter("dlfs");
		assertEquals("private note", Files.readString(adapter.getDriveForIdentity(owner, PersonalDrives.DEFAULT)
			.getPath("/note.txt")));
		assertFalse(Files.exists(adapter.getDriveForIdentity(other, PersonalDrives.DEFAULT).getPath("/note.txt")));
		first.create("projects");
		assertEquals(List.of(PersonalDrives.DEFAULT, "projects"), first.list());
		assertEquals(List.of(PersonalDrives.DEFAULT), second.list());
	}

	@Test
	void existingDrivesAreKeptAndDuplicateCreationDoesNotResetThem() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("drive-existing").userDID(venue.did());
		PersonalDrives drives = new PersonalDrives(venue, did);
		drives.create("work");
		drives.initialise();
		assertEquals(List.of("work"), drives.list(), "existing users need no extra default drive");
		assertThrows(IllegalArgumentException.class, () -> drives.create("work"));
		assertThrows(IllegalArgumentException.class, () -> drives.create("../other"));
		assertEquals(List.of("work"), drives.list());
	}

	@Test
	void aRenamedDriveKeepsItsFilesAndNeverReplacesAnother() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("drive-renamed").userDID(venue.did());
		PersonalDrives drives = new PersonalDrives(venue, did);
		assertThrows(IllegalArgumentException.class, () -> drives.rename("work", "projects"));
		assertNull(venue.secrets(did, false), "asking makes a new user nothing");
		drives.create("work");
		drives.create("home");
		venue.clientAs(did).run("v/ops/dlfs/write", Maps.of("drive", "work", "path", "note.txt", "content", "kept"))
			.get(5, TimeUnit.SECONDS);
		// Allowed in a drive since deleted, whose name is now free
		venue.tau().allow(Strings.create(did), new AllowedChange("helper", true, "dlfs/projects", 1));
		venue.tau().allow(Strings.create(did), new AllowedChange("helper", true, "dlfs/home", 2));
		long jobs = RecordedJobs.of(venue, did);
		drives.rename("work", "projects");
		assertTrue(RecordedJobs.of(venue, did) > jobs, "a rename leaves a record");
		assertEquals(List.of("dlfs/home"), venue.tau().allowedChanges(Strings.create(did)).stream().map(AllowedChange::place).toList(),
			"a drive never comes under what was allowed in another of its name");
		assertEquals(List.of("home", "projects"), drives.list());
		DLFSAdapter adapter = (DLFSAdapter) venue.engine().getAdapter("dlfs");
		assertEquals("kept", Files.readString(adapter.getDriveForIdentity(did, "projects").getPath("/note.txt")));

		assertThrows(IllegalArgumentException.class, () -> drives.rename("projects", "home"));
		assertThrows(IllegalArgumentException.class, () -> drives.rename("projects", "a/b"));
		assertThrows(IllegalArgumentException.class, () -> drives.rename("work", "other"), "the old name is gone");
		assertThrows(IllegalArgumentException.class, () -> drives.rename("projects", ".."));
		assertThrows(IllegalArgumentException.class, () -> drives.rename("projects", PersonalDrives.VAULT));
		drives.create(PersonalDrives.VAULT);
		assertThrows(IllegalArgumentException.class, () -> drives.rename(PersonalDrives.VAULT, "papers"));
		// The refusal of a drive the configuration names, which rename puts in its own words
		Exception configured = assertThrows(java.util.concurrent.ExecutionException.class, () -> venue.clientAs(did)
			.run(ChangeGate.RENAME_DRIVE, Maps.of("drive", PersonalDrives.VAULT, "to", "papers")).get(5, TimeUnit.SECONDS));
		assertTrue(configured.getMessage().contains(DLFSAdapter.DRIVE_NAME_CONFIGURED), configured.getMessage());
		assertEquals("kept", Files.readString(adapter.getDriveForIdentity(did, "projects").getPath("/note.txt")));

		// As an agent's own delete of the drive leaves it
		venue.tau().allow(Strings.create(did), new AllowedChange("helper", true, "dlfs/work", 3));
		drives.create("work");
		assertTrue(venue.tau().allowedChanges(Strings.create(did)).stream().noneMatch(a -> a.place().equals("dlfs/work")));
		assertFalse(Files.exists(adapter.getDriveForIdentity(did, "work").getPath("/note.txt")), "the old name starts afresh");
	}

	@Test
	void aDeletedDriveGoesWithItsFilesAndLeavesARecord() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("drive-deleted").userDID(venue.did());
		PersonalDrives drives = new PersonalDrives(venue, did);
		drives.initialise();
		venue.clientAs(did).run("v/ops/dlfs/write", Maps.of("drive", PersonalDrives.DEFAULT, "path", "note.txt", "content", "x"))
			.get(5, TimeUnit.SECONDS);
		long jobs = RecordedJobs.of(venue, did);
		drives.delete(PersonalDrives.DEFAULT);
		assertTrue(RecordedJobs.of(venue, did) > jobs);
		drives.initialise();
		assertTrue(drives.list().isEmpty(), "the default drive is not made again");
		drives.create(PersonalDrives.DEFAULT);
		DLFSAdapter adapter = (DLFSAdapter) venue.engine().getAdapter("dlfs");
		assertFalse(Files.exists(adapter.getDriveForIdentity(did, PersonalDrives.DEFAULT).getPath("/note.txt")));
	}
}
