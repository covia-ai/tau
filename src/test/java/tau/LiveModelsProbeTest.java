package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.prim.CVMBool;
import covia.grid.Venue;
import tau.model.ModelDiscovery;
import tau.model.Providers;

/** Temporary: asks real providers through the real venue, with a made-up key. Never merged. */
class LiveModelsProbeTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void probe(@TempDir Path dir) throws Exception {
		EmbeddedVenue venue = shared.venue();
		String did = Identity.of("live-models-probe").userDID(venue.did());
		Venue owner = venue.clientAs(did);
		List<String> said = new ArrayList<>();
		List<List<Providers.Model>> shown = new ArrayList<>();
		Path file = dir.resolve("probe.json");
		ModelDiscovery discovery = new ModelDiscovery(file, System::currentTimeMillis,
			p -> owner.run("v/ops/langchain/models", Maps.of("provider", p, "live", CVMBool.TRUE)),
			(p, models) -> shown.add(models), (p, why) -> said.add(p + ": " + why), Runnable::run);

		discovery.refresh("openai").get(60, TimeUnit.SECONDS);
		System.out.println("PROBE no key: said " + said + ", shown " + shown.size());
		assertEquals(1, said.size());
		assertTrue(shown.isEmpty());
		assertFalse(Files.exists(file));

		for (String secret : List.of("OPENAI_API_KEY", "OPENROUTER_API_KEY")) {
			venue.secrets(did, true).store(secret, "made-up", venue.secretKey());
		}
		discovery.refresh("openai").get(60, TimeUnit.SECONDS);
		System.out.println("PROBE wrong key: said " + said + ", shown " + shown.size());
		assertEquals(2, said.size());
		assertTrue(shown.isEmpty());

		ACell raw = null;
		try {
			raw = owner.run("v/ops/langchain/models", Maps.of("provider", "openrouter", "live", CVMBool.TRUE)).get(60, TimeUnit.SECONDS);
		} catch (Exception e) {
			System.out.println("PROBE openrouter failed: " + e);
		}
		String text = String.valueOf(raw);
		System.out.println("PROBE raw: " + text.substring(0, Math.min(900, text.length())));
		discovery.refresh("openrouter").get(60, TimeUnit.SECONDS);
		System.out.println("PROBE openrouter: said " + said + ", lists " + shown.size());
		List<Providers.Model> models = shown.get(shown.size() - 1);
		long named = models.stream().filter(m -> !m.label().equals(m.id())).count();
		System.out.println("PROBE openrouter: " + models.size() + " models, " + named + " named, first " + models.subList(0, 3));
		System.out.println("PROBE kept: " + Files.readString(file).contains(models.get(0).label()));
		assertTrue(named > models.size() / 2);
	}
}
