package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.lang.RT;
import tau.chat.AgentSetup;
import tau.model.Providers;

/** How an agent runs an included model, and that nothing changes while the plan is off. */
class IncludedModelsTest {

	private static final PlanSettings ON = new PlanSettings(true, "https://plan.example", PlanSettings.DEFAULT_SITE, "Plan");

	@Test
	void anAgentIsOnThePlanWhenItsRouteCarriesThePlansToken() {
		AMap<AString, ACell> plain = Maps.of("llmOperation", "v/ops/langchain/openrouter", "model", "anthropic/claude-sonnet-5.5");
		assertFalse(IncludedModels.onPlan(plain), "the owner's own OpenRouter key");
		assertTrue(IncludedModels.onPlan(IncludedModels.apply(plain, "v/models/included/anthropic/claude-sonnet-5.5", ON)));
		assertFalse(IncludedModels.onPlan(null));
	}

	@Test
	void offLeavesEveryAgentConfigurationAsItWas() {
		// Tests never turn the plan on globally: the default is off.
		assertFalse(IncludedModels.settings().enabled());
		AMap<AString, ACell> c = Maps.of("llmOperation", "v/models/anthropic/claude-sonnet-5-5");
		assertSame(c, IncludedModels.apply(c, "v/models/anthropic/claude-sonnet-5-5"));
		AMap<AString, ACell> setup = AgentSetup.config("op", "v/models/anthropic/claude-sonnet-5-5", "p", null, null, null, null);
		assertFalse(setup.containsKey(convex.core.data.Strings.create("url")));
		assertFalse(setup.containsKey(convex.core.data.Strings.create("apiKey")));
	}

	@Test
	void anIncludedModelRunsThroughThePlanWithItsToken() {
		{
			String op = IncludedModels.modelOp("anthropic/claude-sonnet-5.5");
			AMap<AString, ACell> c = IncludedModels.apply(AgentSetup.config("op", op, "p", null, null, null, null), op, ON);
			assertEquals(IncludedModels.OPERATION, RT.getIn(c, "llmOperation").toString());
			assertEquals("anthropic/claude-sonnet-5.5", RT.getIn(c, "model").toString());
			assertEquals("https://plan.example/v1/tau", RT.getIn(c, "url").toString());
			assertEquals("s/TAU_PLAN_TOKEN", RT.getIn(c, "apiKey").toString());

			// Back to an own-key model: the plan's url and token are cleared, since an update merges.
			String ownOp = "v/models/anthropic/claude-sonnet-5-5";
			AMap<AString, ACell> own = IncludedModels.apply(AgentSetup.config("op", ownOp, "p", null, null, null, null), ownOp, ON);
			assertTrue(own.containsKey(convex.core.data.Strings.create("url")));
			assertNull(own.get(convex.core.data.Strings.create("url")));
			assertNull(own.get(convex.core.data.Strings.create("apiKey")));

		}
	}

	@Test
	void withThePlanOnAnUpdateKeepsAnAgentsOwnKeyAndTakesOnlyThePlansAway() {
		String mini = "v/models/openai/gpt-5.4-mini", terra = "v/models/openai/gpt-5.6-terra";
		var apiKey = convex.core.data.Strings.create("apiKey");
		AMap<AString, ACell> own = Maps.of("llmOperation", mini, "apiKey", "s/MY_KEY");
		AMap<AString, ACell> update = IncludedModels.apply(Maps.of("llmOperation", terra), terra, ON);
		assertFalse(tau.model.AgentModel.routed(update, own, terra).containsKey(apiKey), "left as it is");

		AMap<AString, ACell> plan = IncludedModels.apply(Maps.empty(), IncludedModels.modelOp("openai/gpt-5.4-mini"), ON);
		AMap<AString, ACell> off = tau.model.AgentModel.routed(update, plan, terra);
		assertTrue(off.containsKey(apiKey) && off.get(apiKey) == null, "the plan's token goes with its route");
		String included = IncludedModels.modelOp("openai/gpt-5.4-mini");
		assertEquals("s/TAU_PLAN_TOKEN", RT.getIn(tau.model.AgentModel.routed(plan, own, included), "apiKey").toString());
	}

	@Test
	void anIncludedModelIsMarkedIncluded() {
		String op = IncludedModels.modelOp("google/gemini-3.6-flash");
		assertEquals("Included", Providers.marker(op));
		IncludedModels.remember(java.util.List.of(new PlanStatus.IncludedModel("google/gemini-3.6-flash", "Gemini 3.6 Flash", "Google", false)));
		assertEquals("Gemini 3.6 Flash", Providers.label(op));
		assertFalse(IncludedModels.isIncluded(IncludedModels.PREFIX));
		assertEquals("Your key", Providers.marker("v/models/openrouter/google/gemini-3.6-flash"));
		assertEquals("Needs your key", Providers.marker("v/models/openrouter/google/gemini-3.6-flash", p -> false));
		assertEquals("Included", Providers.marker(IncludedModels.modelOp("google/gemini-3.6-flash"), p -> false),
			"the plan holds the key");
	}
}
