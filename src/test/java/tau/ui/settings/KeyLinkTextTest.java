package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** The Models link to a provider's key page takes the right article. */
class KeyLinkTextTest {

	@Test
	void aVowelTakesAn() {
		assertEquals("Get an Anthropic key →", ModelPanel.keyLinkText("Anthropic"));
		assertEquals("Get an OpenAI key →", ModelPanel.keyLinkText("OpenAI"));
		assertEquals("Get an OpenRouter key →", ModelPanel.keyLinkText("OpenRouter"));
	}

	@Test
	void aConsonantTakesA() {
		assertEquals("Get a Mistral key →", ModelPanel.keyLinkText("Mistral"));
		assertEquals("Get a DeepSeek key →", ModelPanel.keyLinkText("DeepSeek"));
	}
}
