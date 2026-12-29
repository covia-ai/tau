package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.Maps;

/** A skill is changed by one write as its owner, and only when it is still what the edit began from. */
class SkillStoreTest {
	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();
	private static EmbeddedVenue venue;

	@BeforeAll
	static void boot() {
		venue = shared.venue();
	}

	@Test
	void aWriteLandsOnlyOnWhatTheEditBeganFrom() throws Exception {
		String owner = Identity.of("skill-editor").userDID(venue.did());
		String path = "w/skills/weekly-report";
		assertNull(SkillStore.read(venue, owner, path));
		ACell first = Maps.of("name", "weekly-report", "description", "First.");
		SkillStore.write(venue, owner, path, null, first);
		assertEquals(first, SkillStore.read(venue, owner, path));

		ACell second = Maps.of("name", "weekly-report", "description", "Second.");
		SkillStore.write(venue, owner, path, first, second);
		assertEquals(second, SkillStore.read(venue, owner, path));

		// An edit that began from the first value finds the skill has moved on, and writes nothing.
		ACell stale = Maps.of("name", "weekly-report", "description", "Stale.");
		assertThrows(IllegalStateException.class, () -> SkillStore.write(venue, owner, path, first, stale));
		assertThrows(IllegalStateException.class, () -> SkillStore.write(venue, owner, path, null, stale));
		assertEquals(second, SkillStore.read(venue, owner, path));

		assertThrows(IllegalStateException.class, () -> SkillStore.delete(venue, owner, path, first));
		assertEquals(second, SkillStore.read(venue, owner, path));
		SkillStore.delete(venue, owner, path, second);
		assertNull(SkillStore.read(venue, owner, path));
	}

	@Test
	void whatTheVenueRefusesIsNotWritten() {
		String owner = Identity.of("skill-editor-2").userDID(venue.did());
		// The venue's own skills are not the owner's to write: the venue says so, not Tau.
		String path = "v/skills/tau/coding";
		ACell before = SkillStore.read(venue, owner, path);
		assertThrows(Exception.class, () -> SkillStore.write(venue, owner, path, before, Maps.of("name", "coding")));
		assertEquals(before, SkillStore.read(venue, owner, path));
	}
}
