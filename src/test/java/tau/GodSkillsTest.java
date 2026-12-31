package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.adapter.agent.Skills;
import covia.api.Fields;
import covia.venue.RequestContext;

/**
 * The skills a god is offered by name, as Covia resolves them for that god
 * from the setup the venue holds: what every god shares is found before a
 * skill of the same name in the venue's library.
 */
class GodSkillsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@BeforeAll
	static void gods() {
		Gods.ensureAll(shared.venue(), SharedVenue.GOD_LLM);
	}

	/**
	 * Each god's {@code convex} is Tau's, which brings the query alone, and beneath it the skill that asks
	 * Njord. It stays Tau's once the god has loaded Covia's own entry, which brings a skill of that name too.
	 */
	@Test
	void everyGodsConvexIsTausAndLeadsToNjord() {
		EmbeddedVenue venue = shared.venue();
		for (God god : Gods.ALL) {
			AMap<AString, ACell> config = RT.ensureMap(RT.getIn(venue.agentRecord(venue.did(), god.id()), Fields.CONFIG));
			assertNotNull(config, god.id() + " is set up");
			RequestContext ctx = GodContexts.of(venue, god.id());
			Skills.SkillSources offered = Skills.sourcesOf(config);

			Skills.ResolvedSkill convex = Skills.resolveByName(venue.engine(), ctx, offered, "convex");
			assertEquals(Strings.create(TauSkillsAdapter.CONVEX), convex.path(), god.id() + "'s convex");
			assertEquals(Vectors.of(Strings.create("v/ops/convex/query")), convex.toolOps(), god.id() + "'s convex brings");

			Skills.ResolvedSkill treasury = Skills.resolveByName(venue.engine(), ctx, Skills.effectiveSources(offered,
				Maps.of(convex.path(), Maps.of("skills", convex.skills(), "skillsets", convex.skillsets()))), "treasury");
			assertTrue(treasury.toolOps().contains(Strings.create(Njord.OP_ASK)), god.id() + " asks Njord: " + treasury.toolOps());

			Skills.ResolvedSkill covia = Skills.resolveByName(venue.engine(), ctx, offered, "covia");
			assertEquals(convex.path(), Skills.resolveByName(venue.engine(), ctx, Skills.effectiveSources(offered,
				Maps.of(covia.path(), Maps.of("skills", covia.skills(), "skillsets", covia.skillsets()))), "convex").path(),
				god.id() + "'s convex after loading Covia's entry");
		}
	}
}
