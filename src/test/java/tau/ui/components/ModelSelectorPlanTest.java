package tau.ui.components;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import tau.model.Providers;
import tau.plan.IncludedModels;
import tau.ui.ReadsLook;

/** The plan's entry in the provider list: absent unless offered, its models chosen by name, the free row a way to the plan. */
@ReadsLook
class ModelSelectorPlanTest {

	private static boolean listed(ModelSelector s) {
		for (int i = 0; i < s.providerField().getItemCount(); i++) {
			if (s.providerField().getItemAt(i).id().equals(IncludedModels.PROVIDER)) return true;
		}
		return false;
	}

	@Test
	void notOfferedMeansTodaysList() {
		ModelSelector s = new ModelSelector();
		assertFalse(listed(s));
		assertEquals(Providers.ALL.size(), s.providerField().getItemCount());
	}

	@Test
	void includedModelsAreChosenAsIncludedNames() {
		ModelSelector s = new ModelSelector();
		s.offerIncluded(List.of(new Providers.Model("anthropic/claude-sonnet-5.5", "Claude Sonnet 5.5")), null, () -> { });
		assertTrue(listed(s));
		assertEquals(Providers.ECHO, s.providerField().getItemAt(s.providerField().getItemCount() - 1).id(),
			"the echo bot stays last");
		s.selectModelOp(IncludedModels.modelOp("anthropic/claude-sonnet-5.5"));
		assertEquals(IncludedModels.modelOp("anthropic/claude-sonnet-5.5"), s.selectedModelOp());
	}

	@Test
	void theFreeRowOpensThePlanAndIsNeverChosen() {
		ModelSelector s = new ModelSelector();
		AtomicInteger opened = new AtomicInteger();
		s.offerIncluded(List.of(), "See Plan", opened::incrementAndGet);
		String before = s.selectedModelOp();
		for (int i = 0; i < s.providerField().getItemCount(); i++) {
			if (s.providerField().getItemAt(i).id().equals(IncludedModels.PROVIDER)) s.providerField().setSelectedIndex(i);
		}
		assertEquals(1, opened.get());
		assertEquals(before, s.selectedModelOp());
	}

	@Test
	void anIncludedModelInForceWhileNoneAreOfferedStaysShown() {
		ModelSelector s = new ModelSelector();
		AtomicInteger opened = new AtomicInteger();
		s.offerIncluded(List.of(), "See Plan", opened::incrementAndGet);
		String op = IncludedModels.modelOp("anthropic/claude-sonnet-5.5");
		s.selectModelOp(op);
		assertEquals(0, opened.get(), "showing the choice in force is not a click on the free row");
		assertEquals(op, s.selectedModelOp(), "never swapped for another model");
	}
}
