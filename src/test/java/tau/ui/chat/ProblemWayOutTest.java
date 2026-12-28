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

	private final AtomicInteger opened = new AtomicInteger(), changing = new AtomicInteger();

	private AbstractButton wayOut(String raw) {
		return wayOut(raw, "open-models");
	}

	/** The button of this name a failure with this raw text carries, or null. */
	private AbstractButton wayOut(String raw, String name) {
		ChatPanel chat = new ChatPanel();
		chat.setModel("A model", null, changing::incrementAndGet);
		chat.setOpenModels(opened::incrementAndGet);
		chat.appendProblem(Problems.classify(raw));
		return (AbstractButton) PlanCardTest.find(chat, name);
	}

	@Test
	void aMissingOrRefusedKeyOpensTheModelsPage() {
		wayOut("No API key provided").doClick();
		wayOut("401 Unauthorized: invalid x-api-key").doClick();
		assertEquals(2, opened.get());
		assertEquals(0, changing.get(), "a key is no one agent's");
	}

	@Test
	void aModelThatIsGoneIsChangedForTheAgentThatFailed() {
		String gone = "not_found_error: model: old-one";
		assertNull(wayOut(gone), "the default isn't what failed");
		wayOut(gone, "change-model").doClick();
		assertEquals(1, changing.get());
	}

	@Test
	void aFailureSettingsCannotFixHasNoButton() {
		assertNull(wayOut("Model provider mistral did not answer in time for model mistral-medium-latest; retry later"));
		assertNull(wayOut("Could not reach model provider mistral for model mistral-medium-latest, or the connection failed"));
		assertNull(wayOut("Tool call failed: HTTP 401 Unauthorized"), "a tool's key is not the model's");
		assertNull(wayOut("zzz"));
	}
}
