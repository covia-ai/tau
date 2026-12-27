package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tau.KeyCheck;
import tau.model.Providers;
import tau.plan.IncludedModels;
import tau.ui.ReadsLook;

/**
 * Settings → Models with the paid plan: the included models in a group of
 * their own, never under the own-keys provider list, and one choice in force
 * across both groups.
 */
@ReadsLook
class ModelPanelPlanTest {

	private static final String SONNET = "anthropic/claude-sonnet-5.5";
	private static final List<Providers.Model> INCLUDED = List.of(new Providers.Model(SONNET, "Claude Sonnet 5.5"),
		new Providers.Model("openai/gpt-5.2", "GPT 5.2"));

	/** Records what Save applied. */
	private static final class Applied implements ModelPanel.Handler {
		final List<String> ops = new ArrayList<>();
		final List<String> keys = new ArrayList<>();

		public void applyModel(String providerId, String modelId) {
			ops.add(Providers.modelOp(providerId, modelId));
		}

		public boolean storeApiKey(String providerId, String apiKey) {
			keys.add(providerId);
			return true;
		}

		public KeyCheck.Result testModel(String providerId, String modelId, String apiKey) {
			return null;
		}
	}

	private static boolean ownListHasIncluded(ModelPanel p) {
		var field = p.ownModels().providerField();
		for (int i = 0; i < field.getItemCount(); i++) {
			if (IncludedModels.PROVIDER.equals(field.getItemAt(i).id())) return true;
		}
		return false;
	}

	private static String own() {
		return Providers.modelOp(Providers.defaultProvider().id(), Providers.defaultProvider().models().get(0).id());
	}

	@Test
	void withNoPlanThereIsNoIncludedGroup() {
		ModelPanel p = new ModelPanel(new Applied(), own());
		assertFalse(p.includedShown());
		assertFalse(ownListHasIncluded(p));
	}

	@Test
	void includedModelsHaveTheirOwnGroupAndAreNotAProviderOfYourOwn() {
		ModelPanel p = new ModelPanel(new Applied(), own());
		p.offerIncluded(INCLUDED, null, () -> { });
		assertTrue(p.includedShown());
		assertFalse(ownListHasIncluded(p), "the own-keys list stays your providers");
		assertEquals(2, p.includedField().getItemCount());
		assertEquals(-1, p.includedField().getSelectedIndex(), "nothing included is in force yet");
	}

	@Test
	void choosingAnIncludedModelSavesItWithNoKey() {
		Applied h = new Applied();
		ModelPanel p = new ModelPanel(h, own());
		p.offerIncluded(INCLUDED, null, () -> { });
		p.includedField().setSelectedIndex(0);
		assertFalse(p.keyField().isEnabled(), "the plan holds the key");
		assertTrue(p.primary.isEnabled());
		p.primary.doClick();
		assertEquals(List.of(IncludedModels.modelOp(SONNET)), h.ops);
		assertTrue(h.keys.isEmpty());
	}

	@Test
	void anIncludedModelInForceIsShownInTheIncludedGroupAndAnOwnChoiceReplacesIt() {
		Applied h = new Applied();
		ModelPanel p = new ModelPanel(h, IncludedModels.modelOp(SONNET));
		p.offerIncluded(INCLUDED, null, () -> { });
		p.preselect(IncludedModels.modelOp(SONNET));
		assertEquals(SONNET, ((Providers.Model) p.includedField().getSelectedItem()).id());
		assertFalse(p.primary.isEnabled(), "nothing changed");

		// Choosing among your own providers takes over from the included model.
		var providers = p.ownModels().providerField();
		providers.setSelectedIndex(providers.getSelectedIndex() == 0 ? 1 : 0);
		assertEquals(-1, p.includedField().getSelectedIndex());
		p.primary.doClick();
		assertFalse(IncludedModels.isIncluded(h.ops.get(0)));
	}

	@Test
	void modelsTheVenueOffersLaterLeaveTheIncludedChoiceInForce() {
		ModelPanel p = new ModelPanel(new Applied(), own());
		p.offerIncluded(INCLUDED, null, () -> { });
		p.includedField().setSelectedIndex(1);
		p.offer(java.util.Map.of(Providers.defaultProvider().id(), List.of(new Providers.Model("another-model", "Another"))));
		assertEquals(1, p.includedField().getSelectedIndex());
	}

	@Test
	void withoutAWorkingPlanTheGroupIsAWayToThePlan() {
		ModelPanel p = new ModelPanel(new Applied(), own());
		AtomicInteger opened = new AtomicInteger();
		p.offerIncluded(List.of(), "See Plan", opened::incrementAndGet);
		assertTrue(p.includedShown());
		assertFalse(p.includedField().isVisible(), "nothing to choose");
		p.freeRow().doClick();
		assertEquals(1, opened.get());
	}

	@Test
	void anIncludedModelInForceWhileNoneAreOfferedStaysShownAsTheChoice() {
		ModelPanel p = new ModelPanel(new Applied(), own());
		p.offerIncluded(List.of(), "See Plan", () -> { });
		p.preselect(IncludedModels.modelOp(SONNET));
		assertTrue(p.includedField().isVisible());
		Providers.Model shown = (Providers.Model) p.includedField().getSelectedItem();
		assertEquals(SONNET, shown.id(), "never swapped for another model");
		assertFalse(p.primary.isEnabled());
	}

	@Test
	void takingTheEntryAwayHidesTheGroup() {
		ModelPanel p = new ModelPanel(new Applied(), own());
		p.offerIncluded(INCLUDED, null, () -> { });
		p.offerIncluded(List.of(), null, () -> { });
		assertFalse(p.includedShown());
	}
}
