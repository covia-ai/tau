package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import tau.KeyCheck.Outcome;
import tau.KeyCheck.Result;

/** Which model test answers carry a what-to-try hint. */
class KeyTestHintTest {

	private static Result result(Outcome outcome, String message) {
		return new Result(outcome, message, 10);
	}

	@Test
	void aRecognisedFailureSaysWhatToTry() {
		assertNotNull(KeyTest.hint(result(Outcome.SETUP, "401 Unauthorized: invalid x-api-key")));
		assertNotNull(KeyTest.hint(result(Outcome.SETUP, "No API key provided")));
		assertNotNull(KeyTest.hint(result(Outcome.SETUP, "insufficient_quota: You exceeded your current quota")));
		assertNotNull(KeyTest.hint(result(Outcome.SETUP, "model_not_found: The model does not exist")));
		assertNotNull(KeyTest.hint(result(Outcome.FAILED,
			"Could not reach model provider mistral for model mistral-medium-latest, or the connection failed")));
		assertNotNull(KeyTest.hint(result(Outcome.FAILED, "Ollama not reachable at http://localhost:11434")));
		assertNotNull(KeyTest.hint(result(Outcome.FAILED,
			"Model provider ollama has no model qwen3:8b, or the url names no model API; check the model id and the url")));
		assertNotNull(KeyTest.hint(result(Outcome.FAILED,
			"Model provider mistral did not answer in time for model mistral-medium-latest; retry later")));
	}

	@Test
	void aPassOrAnUnrecognisedReasonHasNoHint() {
		assertNull(KeyTest.hint(result(Outcome.WORKS, null)));
		assertNull(KeyTest.hint(result(Outcome.FAILED, null)));
		assertNull(KeyTest.hint(result(Outcome.FAILED, "zzz")));
	}
}
