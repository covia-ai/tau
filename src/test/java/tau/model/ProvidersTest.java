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

import tau.AppConfig;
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
		assertEquals(new Providers.Route("v/ops/langchain/anthropic", "claude-new"),
			Providers.route("v/models/anthropic/claude-new"), "an id Tau does not list goes to its provider as it is");
		assertEquals(new Providers.Route("v/models/anthropic/" + Providers.defaultProvider().defaultModelId(), null),
			Providers.route(Providers.modelOp("anthropic", Providers.defaultProvider().defaultModelId())));
		assertEquals(new Providers.Route("v/test/ops/llm", null), Providers.route("v/test/ops/llm"));
	}

	@Test
	void listsTheDefaultThenWhatCoviasCatalogueNames() {
		ACell catalogue = Maps.of("providers", Vectors.of(
			Maps.of("name", "openai", "models", Vectors.of(
				Maps.of("id", "gpt-5.4-mini", "tags", Vectors.of("previous")),
				Maps.of("id", "gpt-6.2-sol", "tags", Vectors.of("balanced")),
				Maps.of("tags", Vectors.of("no id")))),
			Maps.of("name", "anthropic", "models", "not a list")));
		assertEquals(List.of(new Providers.Model("gpt-5.4-mini", "GPT 5.4 Mini (previous)"),
			new Providers.Model("gpt-6.2-sol", "GPT 6.2 Sol")), Providers.catalogueModels(catalogue, "openai"));
		assertEquals(List.of(), Providers.catalogueModels(catalogue, "anthropic"));
		assertEquals(List.of(), Providers.catalogueModels(null, "openai"));

		for (Providers.Provider p : Providers.ALL) {
			List<String> ids = p.models().stream().map(Providers.Model::id).toList();
			assertEquals(ids.stream().distinct().toList(), ids, p.id() + " lists each model once");
		}
		assertTrue(Providers.byId("anthropic").models().size() > 1, "the bundled catalogue is read");
	}

	@Test
	void namesAModelFromItsId() {
		assertEquals("Claude Opus 5.6", Providers.label("claude-opus-5-6", false));
		assertEquals("Claude Haiku 4.5 20251001 (previous)", Providers.label("claude-haiku-4-5-20251001", true));
		assertEquals("GPT 5.4 Mini", Providers.label("openai/gpt-5.4-mini", false), "without OpenRouter's vendor");
		assertEquals("DeepSeek V4 Pro", Providers.label("deepseek-v4-pro", false));
		assertEquals("Mistral Large 4.0", Providers.label("mistralai/mistral-large-4-0", false));
		assertEquals("Qwen2.5", Providers.label("qwen2.5", false));
	}

	@Test
	void offersWhatTheVenueServesOnlyWhereAnyModelCanRun() {
		ACell report = Maps.of("providers", Vectors.of(
			Maps.of("provider", "ollama", "installedModels", Vectors.of("qwen2.5:7b", "llama3.2:3b")),
			Maps.of("provider", "openai", "installedModels", Vectors.of("gpt-uncatalogued")),
			Maps.of("provider", "openrouter", "models", Vectors.of("openrouter/auto"))));
		assertEquals(Map.of("ollama", List.of("qwen2.5:7b", "llama3.2:3b")), Providers.served(report));
		assertTrue(Providers.served(null).isEmpty());
	}

	@Test
	void readsTheCatalogueIncludingNestedVendorIds() {
		ACell preset = Maps.of("operation", Maps.of("adapter", "langchain:x"));
		ACell catalogue = Maps.of(
			"openai", Maps.of("gpt-new", preset, "gpt-5.4-mini", preset),
			"openrouter", Maps.of("google", Maps.of("gemini-x", preset)),
			"unknown-provider", Maps.of("m", preset));
		Map<String, List<String>> catalogued = Providers.catalogued(catalogue);
		assertEquals(2, catalogued.get("openai").size());
		assertTrue(catalogued.get("openai").containsAll(List.of("gpt-new", "gpt-5.4-mini")));
		assertEquals(List.of("google/gemini-x"), catalogued.get("openrouter"));
		assertFalse(catalogued.containsKey("unknown-provider"));
		assertTrue(Providers.catalogued(null).isEmpty());
	}

	@Test
	void offersTheCatalogueThenWhatIsServedBeyondIt() {
		Map<String, List<String>> offered = Providers.offered(
			Map.of("openrouter", List.of("openrouter/auto")),
			Map.of("openrouter", List.of("openrouter/auto", "vendor/new")));
		assertEquals(List.of("openrouter/auto", "vendor/new"), offered.get("openrouter"));
	}

	@Test
	void offersOllamaOnlyWhatIsInstalled() {
		Map<String, List<String>> catalogued = Map.of("ollama", List.of("qwen", "qwen2.5"));
		assertEquals(List.of(PrivateAgent.RECOMMENDED_MODEL, "llama3.2:3b", "zephyr:7b"),
			Providers.offered(catalogued, Map.of("ollama",
				List.of("zephyr:7b", PrivateAgent.RECOMMENDED_MODEL, "llama3.2:3b"))).get("ollama"));
		assertEquals(List.of(), Providers.offered(catalogued, Map.of("ollama", List.of())).get("ollama"), "it has none");
		assertFalse(Providers.offered(catalogued, Map.of()).containsKey("ollama"), "the venue did not say");
	}

	@Test
	void anIdWithoutATagIsTheLatest() {
		assertTrue(Providers.has(List.of("llama3.2:latest"), "llama3.2"));
		assertTrue(Providers.has(List.of("llama3.2:3b"), "llama3.2:3b"));
		assertFalse(Providers.has(List.of("llama3.2:3b"), "llama3.2"));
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
		assertEquals(AppConfig.DEFAULT_LLM_OPERATION, Providers.modelOp("anthropic", anthropic.defaultModelId()),
			"the picker suggests the model a new install starts on");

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
