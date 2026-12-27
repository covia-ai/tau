package tau;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.lang.RT;
import tau.model.Providers;

/** The models Tau lists before it has asked a provider, against a real venue's presets. */
class ModelCatalogueTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void everyBundledModelRunsAsItsPreset() {
		EmbeddedVenue v = shared.venue();
		for (Providers.Provider p : Providers.ALL) {
			for (Providers.Model m : p.models()) {
				String op = Providers.modelOp(p.id(), m.id());
				assertNotNull(RT.getIn(v.resolve(v.did() + ":u:catalogue-reader", op), "operation"), op);
			}
		}
	}
}
