package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Names made from ids, and lists in which each model is there once. */
class ModelNamesTest {

	@Test
	void namesAModelFromItsId() {
		Map<String, String> names = Map.of(
			"claude-opus-5-5", "Claude Opus 5.5",
			"claude-haiku-4-5-20251001", "Claude Haiku 4.5",
			"claude-3-5-sonnet-20241022", "Claude 3.5 Sonnet",
			"gpt-6.3-astra", "GPT-6.3 Astra",
			"openai/gpt-5.4-mini", "GPT-5.4 Mini",
			"deepseek-v4-flash", "DeepSeek V4 Flash",
			"mistral-medium-latest", "Mistral Medium",
			"ministral-8b-latest", "Ministral 8B",
			"-", "-");
		names.forEach((id, name) -> assertEquals(name, ModelNames.label(id)));
	}

	@Test
	void aDatedIdAndItsStandingOneAreTheSameModel() {
		assertTrue(ModelNames.sameModel("claude-haiku-4-5", "claude-haiku-4-5-20251001"));
		assertTrue(ModelNames.sameModel("mistral-large-2411", "mistral-large-latest"));
		assertTrue(ModelNames.sameModel("gpt-5.4-mini-2026-03-01", "gpt-5.4-mini"));
		assertFalse(ModelNames.sameModel("mistral-large-2411", "mistral-large-2407"), "two snapshots");
		assertFalse(ModelNames.sameModel("claude-opus-5", "claude-opus-5-5"));
		assertFalse(ModelNames.sameModel("gpt-5", "gpt-5"), "one id is no twin of itself");
	}

	private static List<String> ids(List<String> leading, ModelListing.Entry... entries) {
		return ModelListing.arrange(leading, List.of(entries)).stream().map(Providers.Model::id).toList();
	}

	private static ModelListing.Entry entry(String id, long created) {
		return new ModelListing.Entry(id, null, created);
	}

	@Test
	void listsTheLeadingModelsThenTheNewestWithoutDatedTwins() {
		assertEquals(List.of("m-9", "m-7", "m-3", "m-4"), ids(List.of("m-9", "absent", "m-7"),
			entry("m-3", 30), entry("m-4", 20), entry("m-7", 1), entry("m-9", 2), entry("m-9-20250101", 99)));
		assertEquals(List.of("x-latest"), ids(List.of(), entry("x", 0), entry("x-2411", 0), entry("x-latest", 0)));
		assertEquals(List.of("x-2411", "x-2407"), ids(List.of(), entry("x-2411", 0), entry("x-2407", 0), entry("x-2411", 0)));
	}

	@Test
	void modelsThatReadAlikeShowTheirIds() {
		List<Providers.Model> list = ModelListing.arrange(List.of(), List.of(
			new ModelListing.Entry("a-1", "Same", 0), new ModelListing.Entry("b-1", "Same", 0), new ModelListing.Entry("c-1", " ", 0)));
		assertEquals(List.of("Same (a-1)", "Same (b-1)", "C 1"), list.stream().map(Providers.Model::label).toList());
	}
}
