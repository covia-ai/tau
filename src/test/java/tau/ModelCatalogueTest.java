package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.model.Providers;

/** The model pickers' catalogue, read from a real venue's {@code v/models}. */
class ModelCatalogueTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	/** A new install's model is one the pickers offer and the venue can run. */
	@Test
	void aNewInstallsModelIsOfferedAndCatalogued() {
		EmbeddedVenue v = shared.venue();
		String provider = Providers.providerOf(AppConfig.DEFAULT_LLM_OPERATION);
		String model = Providers.modelOf(AppConfig.DEFAULT_LLM_OPERATION);
		assertTrue(Providers.byId(provider).model(model) != null, model + " is offered");
		Map<String, List<String>> catalogued =
			Providers.catalogued(v.resolve(v.did() + ":u:catalogue-reader", "v/models"));
		assertTrue(catalogued.getOrDefault(provider, List.of()).contains(model), model + " is catalogued");
	}

	@Test
	void everyListedModelIsCatalogued() {
		EmbeddedVenue v = shared.venue();
		Map<String, List<String>> catalogued =
			Providers.catalogued(v.resolve(v.did() + ":u:catalogue-reader", "v/models"));
		assertFalse(catalogued.isEmpty(), "the venue catalogues models");
		for (Providers.Provider p : Providers.ALL) {
			// A listed model runs as the venue's preset, OpenRouter's too (Providers.route).
			// Ollama offers what is installed, and the echo bot is Covia's test model, outside v/models.
			if (p.runsInstalled() || p.id().equals(Providers.ECHO)) continue;
			List<String> ids = catalogued.getOrDefault(p.id(), List.of());
			for (Providers.Model m : p.models()) {
				assertTrue(ids.contains(m.id()), p.id() + "/" + m.id() + " is offered but not catalogued");
			}
		}
	}

	/** A preset keeps its own settings only when run as itself; an id the venue has no preset for needs its provider. */
	@Test
	void aVenuePresetRunsAsItselfAndAnInventedIdThroughItsProvider() {
		EmbeddedVenue v = shared.venue();
		Map<String, List<String>> catalogued =
			Providers.catalogued(v.resolve(v.did() + ":u:catalogue-reader", "v/models"));
		for (Map.Entry<String, List<String>> provider : catalogued.entrySet()) {
			for (String id : provider.getValue()) {
				String preset = Providers.modelOp(provider.getKey(), id);
				assertEquals(new Providers.Route(preset, null), Providers.route(preset), "Tau names no such model itself");
			}
			assertEquals(new Providers.Route("v/ops/langchain/" + provider.getKey(), "tau-invented-model"),
				Providers.route(Providers.modelOp(provider.getKey(), "tau-invented-model")));
		}
	}
}
