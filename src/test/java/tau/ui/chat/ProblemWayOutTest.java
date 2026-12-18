package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.AbstractButton;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.Problems;
import tau.ui.ReadsLook;

/** A chat failure that Settings → Models puts right opens it; any other leads nowhere new. */
@ReadsLook
@OnEventThread
class ProblemWayOutTest {

	private final AtomicInteger opened = new AtomicInteger();

	/** The button a failure with this raw text carries, or null. */
	private AbstractButton wayOut(String raw) {
		ChatPanel chat = new ChatPanel();
		chat.setModel("A model", null, opened::incrementAndGet);
		chat.appendProblem(Problems.classify(raw));
		return (AbstractButton) PlanCardTest.find(chat, "open-models");
	}

	@Test
	void aMissingOrRefusedKeyOpensTheModelsPage() {
		wayOut("No API key provided").doClick();
		wayOut("401 Unauthorized: invalid x-api-key").doClick();
		assertEquals(2, opened.get());
	}

	@Test
	void aFailureSettingsCannotFixHasNoButton() {
		assertNull(wayOut("Model provider mistral did not answer in time for model mistral-medium-latest; retry later"));
		assertNull(wayOut("Could not reach model provider mistral for model mistral-medium-latest, or the connection failed"));
		assertNull(wayOut("Tool call failed: HTTP 401 Unauthorized"), "a tool's key is not the model's");
		assertNull(wayOut("zzz"));
	}
}
