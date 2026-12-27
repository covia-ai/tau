package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tau.model.Providers;
import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Vectors;

class ProvidersTest {

	@Test
	void mapsModelOpsAndProviders() {
		assertEquals("v/models/anthropic/claude-sonnet-5-5",
			Providers.modelOp("anthropic", "claude-sonnet-5-5"));
		assertEquals("anthropic", Providers.providerOf("v/models/anthropic/claude-sonnet-5-5"));
		assertEquals("openrouter", Providers.providerOf("v/models/openrouter/anthropic/claude-sonnet-5"));
		assertEquals("anthropic/claude-sonnet-5", Providers.modelOf("v/models/openrouter/anthropic/claude-sonnet-5"));
		assertNull(Providers.providerOf("not a model path"));
		assertNull(Providers.modelOf("not a model path"));
	}

	@Test
	void theEchoBotIsAProviderThatNeedsNoKey() {
		Providers.Provider echo = Providers.byId(Providers.ECHO);
		assertFalse(echo.needsApiKey());
		String op = Providers.modelOp(echo.id(), echo.defaultModelId());
		assertEquals(Providers.ECHO_OPERATION, op);
		assertEquals(echo.id(), Providers.providerOf(op), "a stored echo choice selects the echo bot again");
		assertEquals(echo.defaultModelId(), Providers.modelOf(op));
	}

	@Test
	void routesAModelTheCatalogDoesNotListThroughItsProvider() {
		assertEquals(new Providers.Route("v/models/openrouter/anthropic/claude-sonnet-5", null),
			Providers.route("v/models/openrouter/anthropic/claude-sonnet-5"), "a listed model runs as its preset");
		assertEquals(new Providers.Route("v/ops/langchain/openrouter", "google/gemini-3.6-flash"),
			Providers.route("v/models/openrouter/google/gemini-3.6-flash"));
		assertEquals(new Providers.Route("v/ops/langchain/ollama", "llama3.2:3b"),
			Providers.route("v/models/ollama/llama3.2:3b"));
		assertEquals(new Providers.Route("v/test/ops/llm", null), Providers.route("v/test/ops/llm"));
	}

	@Test
	void anyProvidersNewModelRunsAndIsKnownAgainByTheChoiceItWasMadeFrom() {
		for (Providers.Provider p : Providers.ALL) {
			if (p.id().equals(Providers.ECHO)) continue;
			String choice = Providers.modelOp(p.id(), "not-out-yet-9");
			Providers.Route route = Providers.route(choice);
			assertEquals(new Providers.Route("v/ops/langchain/" + p.id(), "not-out-yet-9"), route);
			assertEquals(choice, Providers.fromRoute(route.operation(), route.model()));
		}
		assertEquals(new Providers.Route("v/models/anthropic/claude-haiku-4-5-20251001", null),
			Providers.route("v/models/anthropic/claude-haiku-4-5-20251001"), "a preset runs though the picker lists its twin");
	}

	@Test
	void eachListStartsWithItsDefaultAndHasNoModelOrNameTwice() {
		for (Providers.Provider p : Providers.ALL) {
			assertFalse(p.models().isEmpty(), p.id());
			assertEquals(p.models().size(), p.models().stream().map(Providers.Model::label).distinct().count(), p.id());
			for (Providers.Model a : p.models()) {
				for (Providers.Model b : p.models()) assertFalse(ModelNames.sameModel(a.id(), b.id()), a.id() + " " + b.id());
			}
			if (!p.id().equals(Providers.ECHO)) assertEquals(p.defaultModelId(), Providers.leading(p.id()).get(0));
		}
	}

	private static ACell ollamaHas(ACell ids) {
		return Maps.of("providers", Vectors.of(
			Maps.of("provider", "ollama", "installedModels", ids),
			Maps.of("provider", "openai", "installedModels", Vectors.of("gpt-uncatalogued"))));
	}

	@Test
	void offersOllamaOnlyTheChatModelsInstalled() {
		Map<String, List<Providers.Model>> installed = Providers.installed(ollamaHas(
			Vectors.of("zephyr:7b", "nomic-embed-text:latest", PrivateAgent.RECOMMENDED_MODEL, "llama3.2:3b")));
		assertEquals(List.of(PrivateAgent.RECOMMENDED_MODEL, "llama3.2:3b", "zephyr:7b"),
			installed.get("ollama").stream().map(Providers.Model::id).toList());
		assertEquals(Map.of("ollama", List.of()), Providers.installed(ollamaHas(Vectors.empty())), "it has none");
		assertTrue(Providers.installed(ollamaHas(null)).isEmpty(), "the venue did not say");
		assertTrue(Providers.installed(null).isEmpty());
	}

	@Test
	void anIdWithoutATagIsTheLatest() {
		List<Providers.Model> latest = List.of(new Providers.Model("llama3.2:latest", ""));
		List<Providers.Model> tagged = List.of(new Providers.Model("llama3.2:3b", ""));
		assertTrue(Providers.has(latest, "llama3.2"));
		assertTrue(Providers.has(tagged, "llama3.2:3b"));
		assertFalse(Providers.has(tagged, "llama3.2"));
	}

	@Test
	void openRouterDefaultsToAPinnedModel() {
		Providers.Provider openrouter = Providers.byId("openrouter");
		assertTrue(openrouter.anyModel());
		assertNotEquals("openrouter/auto", openrouter.defaultModelId(), "auto may route a turn to a model without tools");
		assertNotNull(openrouter.model("openrouter/auto"), "auto stays a choice");
	}

	@Test
	void carriesSecretNamesAndDefaults() {
		Providers.Provider anthropic = Providers.byId("anthropic");
		assertEquals("ANTHROPIC_API_KEY", anthropic.secretName());
		assertTrue(anthropic.needsApiKey());
		assertEquals("claude-opus-5-5", anthropic.defaultModelId(), "Opus 5.5 is the default (strong tool use)");

		Providers.Provider ollama = Providers.byId("ollama");
		assertFalse(ollama.needsApiKey(), "local provider needs no key");

		assertEquals("GOOGLE_API_KEY", Providers.byId("gemini").secretName(), "Gemini uses GOOGLE_API_KEY");
		assertEquals("XAI_API_KEY", Providers.byId("xai").secretName());
		assertEquals("anthropic", Providers.defaultProvider().id());
	}

	@Test
	void shortLabelDropsThePickersExplanation() {
		assertEquals("Echo bot", Providers.shortLabel(Providers.ECHO_OPERATION));
		assertEquals("Claude Opus 5.5", Providers.shortLabel("v/models/anthropic/claude-opus-5-5"));
	}
}
