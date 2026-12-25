package tau;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.venue.Config;

/**
 * The skill catalogue across launches on one store: a child that a later
 * launch no longer publishes under a parent is gone from that parent, so a
 * build that moves a skill leaves no second route to it on an upgraded
 * install.
 */
class SkillsRestartTest {

	private static final String VOICE = SkillLibrary.BRANCH + "interactions/voice";
	private static final String KEPT = SkillLibrary.BRANCH + "interactions/hitl";

	@Test
	void aChildNoLongerPublishedLeavesItsParent() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			AMap<AString, ACell> config = SharedVenue.config(directory.path())
				.assoc(Config.STORE, Strings.create(directory.path().resolve("venue.etch").toString()));
			try (EmbeddedVenue venue = EmbeddedVenue.launch(speech(config, true))) {
				assertNotNull(venue.resolve(venue.did(), VOICE), "with speech on, voice is a child of interactions");
			}
			try (EmbeddedVenue venue = EmbeddedVenue.launch(speech(config, false))) {
				assertNotNull(venue.resolve(venue.did(), KEPT), "what is still published stays");
				assertNull(venue.resolve(venue.did(), VOICE), "what this launch does not publish is gone");
			}
		}
	}

	private static AMap<AString, ACell> speech(AMap<AString, ACell> config, boolean on) {
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		return config.assoc(Config.ADAPTERS, adapters.assoc(Strings.create("speech"), Maps.of("enabled", on)));
	}
}
