package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.lang.RT;
import covia.grid.Venue;
import tau.connections.Catalogue;
import tau.connections.Platform;

/**
 * Every provider the venue's {@code connections/list} reports has a card in
 * the Connections catalogue, under the same skill, so a provider Covia adds
 * is caught here until it is given one. Run as a user on the shared venue.
 */
class ConnectionsCoverageTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void everyProviderCoviaListsHasACard() throws Exception {
		EmbeddedVenue venue = shared.venue();
		Venue client = venue.clientAs(Identity.of("connections-coverage").userDID(venue.did()));
		ACell listed = client.run("v/ops/connections/list", Maps.empty()).get(30, TimeUnit.SECONDS);
		AVector<?> providers = (AVector<?>) RT.getIn(listed, "providers");
		assertNotNull(providers);
		assertFalse(providers.isEmpty());
		Set<String> missing = new TreeSet<>();
		for (long i = 0; i < providers.count(); i++) {
			String name = RT.getIn(providers.get(i), "provider").toString();
			Platform card = Catalogue.get().platforms().stream().filter(p -> name.equals(p.core())).findFirst()
				.orElse(null);
			if (card == null) {
				// Discord's card opens the Discord tab, which owns that secret.
				if (!(name.equals("discord") && Catalogue.get().byId("discord") != null)) missing.add(name);
				continue;
			}
			String skill = RT.getIn(providers.get(i), "skill").toString();
			assertTrue(card.skill().equals(skill) || card.skill().startsWith(TauSkillsAdapter.SKILLSET + "/"),
				name + ": " + card.skill() + " or Covia's " + skill);
		}
		assertEquals(Set.of(), missing, "providers with no card in tau/connections/platforms.json");
	}
}
