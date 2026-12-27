package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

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

	/** One provider's list, each model named by its id. */
	private static Map<String, List<Providers.Model>> list(String provider, String... ids) {
		return Map.of(provider, Stream.of(ids).map(id -> new Providers.Model(id, id)).toList());
	}

	@Test
	void theProvidersOwnListTakesThePlaceOfTheBundledOne() {
		for (String provider : List.of("openai", "openrouter")) {
			ModelSelector s = new ModelSelector();
			choose(s, provider);
			List<String> bundled = ids(s.modelField());
			s.selectModelOp(Providers.modelOp(provider, "new-1"));
			s.offer(list(provider, "new-2", "new-1"));
			assertEquals(List.of("new-2", "new-1"), ids(s.modelField()));
			assertEquals(Providers.modelOp(provider, "new-1"), s.selectedModelOp());
			s.offer(Map.of());
			assertTrue(ids(s.modelField()).containsAll(bundled), "with no list of its own, the bundled one again");
			assertEquals(Providers.modelOp(provider, "new-1"), s.selectedModelOp());
		}
	}

	@Test
	void keepsTheModelInUseWhenTheProviderNoLongerListsIt() {
		ModelSelector s = new ModelSelector();
		s.selectModelOp("v/models/openai/gpt-5.6-terra");
		s.offer(list("openai", "gpt-9"));
		assertEquals(List.of("gpt-9", "gpt-5.6-terra"), ids(s.modelField()));
		assertEquals("v/models/openai/gpt-5.6-terra", s.selectedModelOp());
	}

	@Test
	void aModelInUseUnderItsDatedIdIsShownOnceUnderThatId() {
		for (boolean listFirst : List.of(true, false)) {
			ModelSelector s = new ModelSelector();
			String inForce = "v/models/anthropic/claude-haiku-4-5-20251001";
			if (listFirst) s.offer(list("anthropic", "claude-9", "claude-haiku-4-5"));
			s.selectModelOp(inForce);
			if (!listFirst) s.offer(list("anthropic", "claude-9", "claude-haiku-4-5"));
			assertEquals(List.of("claude-9", "claude-haiku-4-5-20251001"), ids(s.modelField()));
			assertEquals(inForce, s.selectedModelOp());
		}
	}

	private static ModelSelector ollama(Map<String, List<Providers.Model>> offered) {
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
		ModelSelector s = ollama(list("ollama", "llama3.2:latest", "mistral:7b"));
		assertEquals(List.of("llama3.2:latest", "mistral:7b"), ids(s.modelField()));
		assertEquals("v/models/ollama/llama3.2:latest", s.selectedModelOp());
	}

	private static final String SUGGESTED = Providers.modelOp("ollama", PrivateAgent.RECOMMENDED_MODEL);

	@Test
	void withNothingInstalledTheRecommendedModelIsSuggestedWithHowToGetIt() {
		for (Map<String, List<Providers.Model>> offered : List.of(list("ollama"), Map.<String, List<Providers.Model>>of())) {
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
		ModelSelector s = ollama(list("ollama"));
		List<String> heard = new ArrayList<>();
		s.addSelectionListener(() -> heard.add(s.selectedModelOp()));
		s.offer(list("ollama"));
		assertEquals(SUGGESTED, s.selectedModelOp());
		s.offer(list("ollama", "llama3.2:latest"));
		assertEquals("v/models/ollama/llama3.2:latest", s.selectedModelOp());
		assertEquals(List.of("v/models/ollama/llama3.2:latest"), heard);
		assertFalse(s.guide().isVisible());
	}

	@Test
	void theOllamaModelInForceStaysWhateverIsInstalled() {
		for (String inForce : List.of(SUGGESTED, "v/models/ollama/qwen")) {
			ModelSelector s = new ModelSelector();
			s.selectModelOp(inForce);
			s.offer(list("ollama"));
			s.offer(list("ollama", "llama3.2:latest"));
			assertEquals(inForce, s.selectedModelOp());
			assertTrue(ids(s.modelField()).contains(Providers.modelOf(inForce)));
			assertTrue(s.needsInstalling(), "it is in use but not there");
		}
	}

	@Test
	void aTypedOllamaModelIsKeptWhenTheListArrives() {
		ModelSelector s = ollama(Map.of());
		((javax.swing.text.JTextComponent) s.modelField().getEditor().getEditorComponent()).setText("mistral");
		s.offer(list("ollama", "llama3.2:latest", "mistral:latest"));
		assertEquals("v/models/ollama/mistral", s.selectedModelOp());
		assertFalse(s.needsInstalling(), "no tag means the latest");
	}

	@Test
	void theSuggestedModelTypedByTheOwnerIsTheirChoice() {
		ModelSelector s = ollama(Map.of());
		var field = (javax.swing.text.JTextComponent) s.modelField().getEditor().getEditorComponent();
		field.setText("mistral");
		field.setText(PrivateAgent.RECOMMENDED_MODEL);
		s.offer(list("ollama", "llama3.2:latest"));
		assertEquals(SUGGESTED, s.selectedModelOp());
	}
}
