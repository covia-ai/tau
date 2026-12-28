package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.venue.Config;
import covia.venue.RequestContext;

/**
 * A store an earlier build ran on, which holds Tau's own copy of each skill
 * Covia now ships ({@link TauSkillsAdapter#NOW_COVIAS}): every address there
 * leads to Covia's skill after a launch, and none is lost where the owner has
 * switched Covia's connections off.
 */
class SkillsTakenOverIT {

	@Test
	void theAddressesAnEarlierBuildUsedGoOnAnswering() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			AMap<AString, ACell> config = SharedVenue.config(directory.path())
				.assoc(Config.STORE, Strings.create(directory.path().resolve("venue.etch").toString()));
			AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
			AMap<AString, ACell> without = config.assoc(Config.ADAPTERS,
				adapters.assoc(Strings.create("connections"), Maps.of("enabled", false)));
			try (EmbeddedVenue venue = EmbeddedVenue.launch(without)) {
				// Some where the last build had them, and the rest only where one from before the rename did.
				for (String path : TauSkillsAdapter.NOW_COVIAS) {
					boolean older = TauSkillsAdapter.NOW_COVIAS.indexOf(path) % 2 == 1;
					write(venue, older ? OlderInstall.skillPath(path) : path, earlier(path));
				}
			}
			try (EmbeddedVenue venue = EmbeddedVenue.launch(without)) {
				for (String path : TauSkillsAdapter.NOW_COVIAS) {
					assertEquals(earlier(path), venue.resolve(venue.did(), path), "kept while connections are off");
					assertEquals(earlier(path), venue.resolve(venue.did(), OlderInstall.skillPath(path)), "and at its older address");
				}
			}
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				for (String path : TauSkillsAdapter.NOW_COVIAS) {
					String covias = RT.getIn(venue.resolve(venue.did(),
						TauSkillsAdapter.COVIA_CONNECTIONS + "/" + SkillLibrary.name(path)), "content", "inline").toString();
					assertTrue(RT.getIn(venue.resolve(venue.did(), path), "content", "inline").toString().startsWith(covias), path + " is Covia's");
				}
			}
		}
	}

	private static ACell earlier(String path) {
		return Maps.of("name", SkillLibrary.name(path), "description", "As an earlier build shipped it. Load for a test.",
			"content", Maps.of("contentType", "text/markdown", "inline", "An earlier build's text."),
			"skill", Maps.of("tools", convex.core.data.Vectors.of(Strings.create("v/ops/http/get"))));
	}

	private static void write(EmbeddedVenue venue, String path, ACell value) throws Exception {
		venue.engine().jobs().invokeInternal("v/ops/covia/write",
			Maps.of(Fields.PATH, Strings.create(RetiredSkills.stored(path)), Fields.VALUE, value),
			RequestContext.of(venue.engine().getDIDString())).get(10, TimeUnit.SECONDS);
	}
}
