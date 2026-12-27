package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

/** What is kept of each provider's answer, from hand-written ones in its form. */
class ModelSourcesTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);

	private static ModelSources.Page read(String provider, String json) {
		ModelSources.Source source = ModelSources.of(provider);
		return ModelSources.read(source, source.address(), json.replace('\'', '"'), TODAY);
	}

	private static List<String> ids(String provider, String json) {
		return read(provider, json).models().stream().map(ModelListing.Entry::id).toList();
	}

	private static String data(String... entries) {
		return "{'data': [" + String.join(",", entries) + "]}";
	}

	@Test
	void everyProviderWithAKeyHasASourceOverHttps() {
		for (Providers.Provider p : Providers.ALL) {
			ModelSources.Source source = ModelSources.of(p.id());
			assertEquals(p.needsApiKey(), source != null, p.id());
			if (source != null) assertEquals("https", source.address().getScheme());
		}
	}

	@Test
	void anthropic() {
		ModelSources.Page page = read("anthropic", "{'has_more': true, 'last_id': 'a b', 'data': ["
			+ "{'id': 'claude-opus-5-6', 'display_name': 'Claude Opus 5.6', 'created_at': '2026-12-01T00:00:00Z'},"
			+ "{'id': 'claude-old-1', 'lifecycle': 'retired'}, {'id': 'claude-old-2', 'lifecycle': {'status': 'retired'}},"
			+ "{'id': 'claude-x-1', 'lifecycle': 'active', 'display_name': '<html><img src=http://x>'}]}");
		assertEquals(List.of(new ModelListing.Entry("claude-opus-5-6", "Claude Opus 5.6", 1_796_083_200L),
			new ModelListing.Entry("claude-x-1", null, 0)), page.models());
		assertTrue(page.next().toString().endsWith("&after_id=a+b"), page.next().toString());
		assertNull(read("anthropic", "{'has_more': false, 'last_id': 'a', 'data': []}").next());
	}

	@Test
	void openAiKeepsWhatChatsAndRunsWithTools() {
		assertEquals(List.of("gpt-6.3-astra", "gpt-6-pro", "gpt-6.1-codex", "gpt-5.4-mini", "gpt-4.1", "gpt-5.5"), ids("openai", data(
			"{'id': 'gpt-6.3-astra'}", "{'id': 'gpt-6-pro'}", "{'id': 'gpt-6.1-codex'}", "{'id': 'gpt-5.4-mini'}", "{'id': 'gpt-4.1'}",
			"{'id': 'gpt-5.5', 'shutdown_date': '2026-12-28'}", "{'id': 'gpt-5.3', 'shutdown_date': '2026-12-27'}",
			"{'id': 'gpt-5-pro'}", "{'id': 'gpt-5.2-codex'}", "{'id': 'gpt-4o-audio-preview'}", "{'id': 'gpt-realtime'}",
			"{'id': 'gpt-4o-search-preview'}", "{'id': 'gpt-3.5-turbo-instruct'}", "{'id': 'gpt-image-2'}",
			"{'id': 'text-embedding-3-large'}", "{'id': 'whisper-1'}")));
	}

	@Test
	void xaiAndDeepSeekKeepWhatAnswersInText() {
		assertEquals(List.of("grok-4.5", "grok-5"), ids("xai", "{'models': [{'id': 'grok-4.5', 'output_modalities': ['text']},"
			+ "{'id': 'grok-imagine', 'output_modalities': ['image']}, {'id': 'grok-5'}]}"));
		ModelSources.Page page = read("deepseek", data("{'id': 'deepseek-v4-pro', 'name': 'DeepSeek V4 Pro'}", "{'id': 'd-1', 'name': 'd-1'}"));
		assertEquals("DeepSeek V4 Pro", page.models().get(0).label());
		assertNull(page.models().get(1).label(), "an id is no name");
	}

	@Test
	void gemini() {
		String chat = "'supportedGenerationMethods': ['generateContent', 'countTokens']";
		ModelSources.Page page = read("gemini", "{'nextPageToken': 't/1', 'models': ["
			+ "{'name': 'models/gemini-4-pro', 'displayName': 'Gemini 4 Pro', " + chat + "},"
			+ "{'name': 'models/gemini-4-count', 'supportedGenerationMethods': ['countTokens']},"
			+ "{'name': 'models/gemini-4-flash-image', " + chat + "}, {'name': 'models/gemma-4', " + chat + "}]}");
		assertEquals(List.of(new ModelListing.Entry("gemini-4-pro", "Gemini 4 Pro", 0)), page.models());
		assertTrue(page.next().toString().endsWith("&pageToken=t%2F1"));
	}

	@Test
	void mistralListsEachModelOnceAndOnlyThoseThatChatAndCallTools() {
		String able = "'capabilities': {'completion_chat': true, 'function_calling': true}";
		assertEquals(List.of("m-large-latest", "m-open-1"), ids("mistral", data(
			"{'id': 'm-large-2512', 'aliases': ['m-large-latest'], " + able + "}",
			"{'id': 'm-large-latest', 'aliases': ['m-large-2512'], 'deprecation': null, " + able + "}",
			"{'id': 'm-open-1', 'aliases': [], " + able + "}",
			"{'id': 'm-going', 'deprecation': '2027-01-01T00:00:00Z', " + able + "}",
			"{'id': 'm-embed', 'capabilities': {'completion_chat': false, 'function_calling': true}}",
			"{'id': 'm-plain', 'capabilities': {'completion_chat': true, 'function_calling': false}}")));
	}

	@Test
	void openRouterKeepsToolModelsAndAsksForTheRestOfAFullPage() {
		assertEquals(List.of("a/one", "a/two"), ids("openrouter", data("{'id': 'a/one', 'supported_parameters': ['tools']}", "{'id': 'a/two'}",
			"{'id': 'a/three', 'supported_parameters': ['stop']}",
			"{'id': 'a/four', 'architecture': {'output_modalities': ['image']}}")));
		String[] full = new String[1000];
		java.util.Arrays.setAll(full, i -> "{'id': 'a/" + i + "'}");
		URI second = read("openrouter", data(full)).next();
		assertTrue(second.toString().endsWith("&offset=1000"));
		URI third = ModelSources.read(ModelSources.of("openrouter"), second, data(full).replace('\'', '"'), TODAY).next();
		assertTrue(third.toString().endsWith("&offset=2000"));
		assertNull(read("openrouter", data("{'id': 'a/one'}")).next());
	}

	@Test
	void whatIsNoListIsRefusedAndWhatIsNoModelLeftOut() {
		for (String bad : List.of("", "[]", "{}", "{'data': 1}", "<html>", "[".repeat(100_000))) {
			assertThrows(IllegalArgumentException.class, () -> read("openai", bad));
		}
		assertEquals(List.of(), ids("deepseek", data("1", "{}", "{'id': 7}", "{'id': '<html>'}", "{'id': '../ x'}")));
	}
}
