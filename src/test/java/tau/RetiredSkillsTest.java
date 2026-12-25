package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * The listings an earlier build left in a store: the next launch removes
 * exactly those, and keeps the skill's own address, its new listing and
 * whatever else is in the same directory.
 */
class RetiredSkillsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final String OLD = SkillLibrary.BRANCH + "interactions/rooms";
	private static final String SOMEONE_ELSES = SkillLibrary.BRANCH + "interactions/house-rules";

	@Test
	void noRetiredListingIsOneThisBuildPublishes() {
		Set<String> seen = new HashSet<>();
		for (String path : RetiredSkills.PATHS) {
			assertTrue(path.startsWith(SkillLibrary.BRANCH), path + " is a listing under a parent, never a skill's own address");
			assertTrue(seen.add(path), path + " is listed once");
		}
		EmbeddedVenue venue = shared.venue();
		for (String path : RetiredSkills.PATHS) {
			assertNull(venue.resolve(venue.did(), path), path + " is retired, so this build lists nothing there");
		}
		assertEquals("w/global/skills/tau-interactions/rooms", RetiredSkills.stored(OLD));
	}

	@Test
	void aLaunchRemovesWhatAnEarlierBuildLeftAndNothingElse() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			AMap<AString, ACell> config = SharedVenue.config(directory.path())
				.assoc(covia.venue.Config.STORE, Strings.create(directory.path().resolve("venue.etch").toString()));
			ACell left = Maps.of("name", "rooms", "description", "As an earlier build shipped it.");
			ACell theirs = Maps.of("name", "house-rules", "description", "Not one of Tau's.");
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				assertNull(venue.resolve(venue.did(), OLD), "this build lists rooms under collaboration alone");
				write(venue.engine(), OLD, left);
				write(venue.engine(), SOMEONE_ELSES, theirs);
				assertEquals(left, venue.resolve(venue.did(), OLD), "the store now looks as an earlier build left it");
			}
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				assertNull(venue.resolve(venue.did(), OLD), "the retired listing is gone");
				assertEquals(theirs, venue.resolve(venue.did(), SOMEONE_ELSES), "a skill someone else put beside it stays");
				ACell pinned = venue.resolve(venue.did(), TauSkillsAdapter.SKILLSET + "/rooms");
				assertNotNull(pinned, "the address an agent's setup pins still answers");
				assertEquals(RT.getIn(pinned, "content"),
					RT.getIn(venue.resolve(venue.did(), SkillLibrary.BRANCH + "collaboration/rooms"), "content"),
					"and its new listing holds the same skill");
				assertNotNull(venue.resolve(venue.did(), SkillLibrary.BRANCH + "interactions/hitl"), "what interactions still lists stays");
				assertFalse(RetiredSkills.PATHS.contains(SOMEONE_ELSES));

				// The same removal takes a listing the catalogue itself published, not only one written by hand.
				String published = SkillLibrary.BRANCH + "interactions/introduction";
				assertNotNull(venue.resolve(venue.did(), published));
				RetiredSkills.remove(venue.engine(), List.of(published));
				assertNull(venue.engine().resolvePath(Strings.create(published), RequestContext.of(venue.engine().getDIDString())),
					"a published listing is removed the same way");
			}
		}
	}

	private static void write(Engine engine, String path, ACell value) throws Exception {
		engine.jobs().invokeInternal("v/ops/covia/write",
			Maps.of(Fields.PATH, Strings.create(RetiredSkills.stored(path)), Fields.VALUE, value),
			RequestContext.of(engine.getDIDString())).get(10, TimeUnit.SECONDS);
	}
}
