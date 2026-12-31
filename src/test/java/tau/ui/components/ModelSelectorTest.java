package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.swing.JComboBox;

import org.junit.jupiter.api.Test;

import tau.model.PrivateAgent;
import tau.model.Providers;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** What the model picker offers once the venue's catalogue arrives. Headless: no window is shown. */
@ReadsLook
@OnEventThread
class ModelSelectorTest {

	private static List<String> ids(JComboBox<Providers.Model> field) {
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < field.getItemCount(); i++) ids.add(field.getItemAt(i).id());
		return ids;
	}

	@Test
	void addsCatalogueModelsAndDropsOnesTheVenueLacks() {
		ModelSelector s = new ModelSelector();
		s.selectModelOp("v/models/openai/gpt-5.4-mini");
		s.offer(Map.of("openai", List.of("gpt-5.4-mini", "gpt-5.6-sol")));
		List<String> ids = ids(s.modelField());
		assertTrue(ids.contains("gpt-5.6-sol"), "a catalogued model is offered");
		assertFalse(ids.contains("gpt-5.6-terra"), "a model the venue does not catalogue is dropped");
		assertEquals("v/models/openai/gpt-5.4-mini", s.selectedModelOp());
	}

	@Test
	void keepsTheModelInUseEvenWhenNotCatalogued() {
		ModelSelector s = new ModelSelector();
		s.selectModelOp("v/models/openai/gpt-5.6-terra");
		s.offer(Map.of("openai", List.of("gpt-5.6-sol")));
		assertTrue(ids(s.modelField()).contains("gpt-5.6-terra"));
		assertEquals("v/models/openai/gpt-5.6-terra", s.selectedModelOp());
	}

	@Test
	void anyModelProviderKeepsItsOwnList() {
		ModelSelector s = new ModelSelector();
		s.selectModelOp("v/models/openrouter/openrouter/auto");
		s.offer(Map.of("openrouter", List.of("google/gemini-x")));
		List<String> ids = ids(s.modelField());
		assertTrue(ids.contains("google/gemini-x"));
		assertTrue(ids.contains("anthropic/claude-sonnet-5"));
	}

	private static ModelSelector ollama(Map<String, List<String>> offered) {
		ModelSelector s = new ModelSelector();
		s.offer(offered);
		choose(s, "ollama");
		return s;
	}

	private static void choose(ModelSelector s, String provider) {
		s.providerField().setSelectedItem(Providers.byId(provider));
	}

	@Test
	void ollamaOffersAndChoosesWhatIsInstalled() {
		ModelSelector s = ollama(Map.of("ollama", List.of("llama3.2:latest", "mistral:7b")));
		assertEquals(List.of("llama3.2:latest", "mistral:7b"), ids(s.modelField()));
		assertEquals("v/models/ollama/llama3.2:latest", s.selectedModelOp());
	}

	private static final String SUGGESTED = Providers.modelOp("ollama", PrivateAgent.RECOMMENDED_MODEL);

	@Test
	void withNothingInstalledTheRecommendedModelIsSuggestedWithHowToGetIt() {
		for (Map<String, List<String>> offered : List.of(Map.of("ollama", List.<String>of()), Map.<String, List<String>>of())) {
			ModelSelector s = ollama(offered);
			assertEquals(SUGGESTED, s.selectedModelOp());
			assertTrue(s.needsInstalling());
			assertTrue(s.guide().isVisible());
			choose(s, "openai");
			assertFalse(s.guide().isVisible(), "only for a model to install");
		}
	}

	@Test
	void aSuggestionGivesWayToAModelThatIsThere() {
		ModelSelector s = ollama(Map.of("ollama", List.of()));
		List<String> heard = new ArrayList<>();
		s.addSelectionListener(() -> heard.add(s.selectedModelOp()));
		s.offer(Map.of("ollama", List.of()));
		assertEquals(SUGGESTED, s.selectedModelOp());
		s.offer(Map.of("ollama", List.of("llama3.2:latest")));
		assertEquals("v/models/ollama/llama3.2:latest", s.selectedModelOp());
		assertEquals(List.of("v/models/ollama/llama3.2:latest"), heard);
		assertFalse(s.guide().isVisible());
	}

	@Test
	void theOllamaModelInForceStaysWhateverIsInstalled() {
		for (String inForce : List.of(SUGGESTED, "v/models/ollama/qwen")) {
			ModelSelector s = new ModelSelector();
			s.selectModelOp(inForce);
			s.offer(Map.of("ollama", List.of()));
			s.offer(Map.of("ollama", List.of("llama3.2:latest")));
			assertEquals(inForce, s.selectedModelOp());
			assertTrue(ids(s.modelField()).contains(Providers.modelOf(inForce)));
			assertTrue(s.needsInstalling(), "it is in use but not there");
		}
	}

	@Test
	void aTypedOllamaModelIsKeptWhenTheListArrives() {
		ModelSelector s = ollama(Map.of());
		((javax.swing.text.JTextComponent) s.modelField().getEditor().getEditorComponent()).setText("mistral");
		s.offer(Map.of("ollama", List.of("llama3.2:latest", "mistral:latest")));
		assertEquals("v/models/ollama/mistral", s.selectedModelOp());
		assertFalse(s.needsInstalling(), "no tag means the latest");
	}

	@Test
	void theSuggestedModelTypedByTheOwnerIsTheirChoice() {
		ModelSelector s = ollama(Map.of());
		var field = (javax.swing.text.JTextComponent) s.modelField().getEditor().getEditorComponent();
		field.setText("mistral");
		field.setText(PrivateAgent.RECOMMENDED_MODEL);
		s.offer(Map.of("ollama", List.of("llama3.2:latest")));
		assertEquals(SUGGESTED, s.selectedModelOp());
	}

	private static final Providers.Model INVENTED = new Providers.Model("gpt-invented", "GPT Invented");

	@Test
	void aModelOnlyTheProviderListsCanBeChosenAndRunsByItsExactId() {
		ModelSelector s = new ModelSelector();
		String usual = Providers.byId("openai").defaultModelId();
		s.selectModelOp(Providers.modelOp("openai", usual));
		s.offerListed("openai", List.of(new Providers.Model(usual, "ignored"), INVENTED));
		assertEquals(Providers.modelOp("openai", usual), s.selectedModelOp(), "the choice in force stands");

		JComboBox<Providers.Model> field = s.modelField();
		Providers.Model offered = field.getItemAt(ids(field).indexOf("gpt-invented"));
		assertEquals("GPT Invented", offered.label(), "by the provider's own label");
		field.setSelectedItem(offered);
		assertEquals("v/models/openai/gpt-invented", s.selectedModelOp());

		var config = tau.chat.AgentSetup.config(tau.AppConfig.DEFAULT_OPERATION, s.selectedModelOp(), "prompt", "Owner",
			"Agent", null, null);
		assertEquals("v/ops/langchain/openai", String.valueOf(convex.core.lang.RT.getIn(config, "llmOperation")));
		assertEquals("gpt-invented", String.valueOf(convex.core.lang.RT.getIn(config, "model")));
	}

	/** The list names a model in words also when only its id is known: in force, or from the venue's catalogue. */
	@Test
	void aModelKnownOnlyByItsIdIsListedByAName() {
		ModelSelector s = new ModelSelector();
		s.selectModelOp("v/models/openai/gpt-withdrawn");
		assertEquals("GPT Withdrawn", s.selectedModel().label());
		s.offer(Map.of("openai", List.of("gpt-withdrawn", "gpt-9-1-mini")));
		assertEquals("GPT 9.1 Mini", s.modelField().getItemAt(ids(s.modelField()).indexOf("gpt-9-1-mini")).label());
		assertEquals("v/models/openai/gpt-withdrawn", s.selectedModelOp(), "a name changes nothing that runs");
	}

	@Test
	void theProvidersListKeepsAWithdrawnOrTypedChoiceAndOutlastsTheCatalogue() {
		ModelSelector s = new ModelSelector();
		s.selectModelOp("v/models/openai/gpt-withdrawn");
		s.offerListed("openai", List.of(INVENTED));
		assertEquals("v/models/openai/gpt-withdrawn", s.selectedModelOp(), "a model the provider dropped stays chosen");
		s.offer(Map.of("openai", List.of("gpt-catalogued")));
		assertEquals(List.of(Providers.byId("openai").defaultModelId(), "gpt-withdrawn", "gpt-invented"), ids(s.modelField()),
			"the venue's catalogue, arriving later, does not replace the provider's list");

		s.selectModelOp("v/models/openrouter/vendor/typed-by-hand");
		s.offerListed("openrouter", List.of(new Providers.Model("vendor/listed", "Listed")));
		assertEquals("v/models/openrouter/vendor/typed-by-hand", s.selectedModelOp(), "a typed id stays chosen");
		assertTrue(ids(s.modelField()).contains("vendor/listed"));
	}

	@Test
	void theUsualModelIsStillTheOneOfferedWhenTheProvidersListLacksIt() {
		ModelSelector s = new ModelSelector();
		s.offerListed("openai", List.of(new Providers.Model("an-embedding", "Embedding"), INVENTED));
		s.providerField().setSelectedItem(Providers.byId("openai"));
		assertEquals(Providers.byId("openai").defaultModelId(), s.selectedModel().id());
	}

	@Test
	void asksAboutTheChosenProviderOnlyWhenLookedAtOrRefreshed() {
		ModelSelector s = new ModelSelector();
		List<String> asks = new ArrayList<>();
		s.discoverWith((provider, refresh) -> asks.add(provider + (refresh ? " refresh" : "")));
		s.selectModelOp("v/models/openai/gpt-invented");
		s.offer(Map.of());
		assertEquals(List.of(), asks, "choosing and offering ask nothing");

		s.opened();
		s.modelField().firePopupMenuWillBecomeVisible();
		s.refreshButton().doClick();
		assertEquals(List.of("openai", "openai", "openai refresh"), asks);

		s.providerField().setSelectedItem(Providers.byId("mistral"));
		assertEquals("mistral", asks.get(asks.size() - 1), "the owner's change of provider asks about the new one");
		assertEquals(4, asks.size());
	}
}
