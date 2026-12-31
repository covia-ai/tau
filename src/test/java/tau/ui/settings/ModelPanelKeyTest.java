package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.swing.AbstractButton;

import org.junit.jupiter.api.Test;

import tau.KeyCheck;
import tau.model.Providers;
import tau.ui.EventThread;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.KeyTest;

/**
 * A key typed on Settings → Models is never lost without a word: a passed Test
 * offers to save it and go to the chat, and leaving the page asks.
 */
@ReadsLook
class ModelPanelKeyTest {

	private static final String KEY = "made-up";
	private static final int SAVE = 0, DISCARD = 1, KEY_ONLY = 2, CLOSED = -1;

	/** Records what the page does, with the outcomes a test chooses. */
	private static final class Recorded implements ModelPanel.Handler {
		final List<String> done = new ArrayList<>();
		boolean stores = true;

		public void applyModel(String providerId, String modelId) {
			done.add("model");
		}

		public boolean storeApiKey(String providerId, String apiKey) {
			done.add("key " + apiKey);
			return stores;
		}

		public KeyCheck.Result testModel(String providerId, String modelId, String apiKey) {
			return new KeyCheck.Result(KeyCheck.Outcome.WORKS, null, 10);
		}

		public void startChatting() {
			done.add("chat");
		}
	}

	private final Recorded handler = new Recorded();
	private final ModelPanel page = EventThread.get(() -> new ModelPanel(handler,
		Providers.modelOp(Providers.defaultProvider().id(), Providers.defaultProvider().defaultModelId())));

	@Test
	void thePageTellsTheModelInForceEvenOneItDoesNotListAndNeverATypedKey() {
		String own = "v/ops/my/model";
		List<String> facts = EventThread.get(() -> {
			page.preselect(own);
			page.keyField().setText(KEY);
			return page.facts();
		});
		assertTrue(facts.toString().contains(own), facts.toString());
		assertFalse(facts.toString().contains(KEY));
		EventThread.get(() -> {
			page.clearSensitive();
			return null;
		});
		assertEquals(facts, EventThread.get(page::facts));
	}

	private AbstractButton named(String name) {
		return (AbstractButton) find(page, name);
	}

	private static Component find(Container c, String name) {
		for (Component k : c.getComponents()) {
			if (name.equals(k.getName())) return k;
			if (k instanceof Container cc) {
				Component f = find(cc, name);
				if (f != null) return f;
			}
		}
		return null;
	}

	/** Types {@link #KEY} and presses Test, waiting until the passed test offers its next step. */
	private void passTest() throws InterruptedException {
		CountDownLatch offered = new CountDownLatch(1);
		EventThread.get(() -> {
			page.keyField().setText(KEY);
			named(KeyTest.NEXT).addComponentListener(new ComponentAdapter() {
				@Override
				public void componentShown(ComponentEvent e) {
					offered.countDown();
				}
			});
			named(KeyTest.TEST).doClick();
			return null;
		});
		assertTrue(offered.await(10, TimeUnit.SECONDS), "a passed test of something unsaved offers the next step");
	}

	@Test
	void aPassedTestSavesNothingUntilItsButtonSavesAndOpensTheChat() throws Exception {
		passTest();
		assertEquals(List.of(), handler.done, "Test saves nothing by itself");
		EventThread.get(() -> {
			named(KeyTest.NEXT).doClick();
			return null;
		});
		assertEquals(List.of("key " + KEY, "model", "chat"), handler.done);
		EventThread.get(() -> {
			assertFalse(named(KeyTest.NEXT).isVisible(), "nothing is left to save");
			page.leaving((title, text) -> fail("nothing is left to ask about"));
			return null;
		});
	}

	@Test
	void anEditAfterAPassedTestWithdrawsItsButton() throws Exception {
		passTest();
		EventThread.get(() -> {
			page.keyField().setText(KEY + "-edited");
			assertFalse(named(KeyTest.NEXT).isVisible(), "the new key was never tested");
			return null;
		});
	}

	@Test
	void aChangeOfUserForgetsTheKeyAndWithdrawsTheButton() throws Exception {
		passTest();
		EventThread.get(() -> {
			page.clearSensitive();
			assertEquals(0, page.keyField().getPassword().length);
			assertFalse(named(KeyTest.NEXT).isVisible());
			return null;
		});
	}

	@Test
	void aKeyThatCannotBeStoredKeepsThePageOpen() throws Exception {
		handler.stores = false;
		passTest();
		EventThread.get(() -> {
			named(KeyTest.NEXT).doClick();
			return null;
		});
		assertFalse(handler.done.contains("chat"));
	}

	@Test
	@OnEventThread
	void leavingWithATypedKeyAsksAndSavesIt() {
		page.keyField().setText(KEY);
		assertTrue(page.leaving((title, text) -> SAVE));
		assertEquals(List.of("key " + KEY, "model"), handler.done, "saved, and the person goes where they were going");
	}

	/** Pastes a key for a provider other than the default's, which chooses one of its models on the form. */
	private String pasteAnotherProvidersKey() {
		String before = page.ownModels().selectedModelOp();
		page.ownModels().providerField().setSelectedItem(Providers.byId("openrouter"));
		page.keyField().setText(KEY);
		return before;
	}

	@Test
	@OnEventThread
	void aKeySavedByItselfChangesNoModel() {
		String before = pasteAnotherProvidersKey();
		assertTrue(page.onSaveKey());
		assertEquals(List.of("key " + KEY), handler.done);
		assertEquals(before, page.ownModels().selectedModelOp(), "the form shows the default still in force");
		page.leaving((title, text) -> fail("nothing is left to save"));
	}

	@Test
	@OnEventThread
	void aKeySavedByItselfKeepsAnotherModelOfTheDefaultsProviderOnTheForm() {
		Providers.Provider p = Providers.defaultProvider();
		page.ownModels().modelField().setSelectedItem(p.models().get(1));
		page.keyField().setText(KEY);
		assertTrue(page.onSaveKey());
		assertEquals(List.of("key " + KEY), handler.done);
		assertEquals(p.models().get(1).id(), page.ownModels().selectedModel().id(), "still chosen");
		List<String> asked = new ArrayList<>();
		page.leaving((title, text) -> {
			asked.add(title);
			return CLOSED;
		});
		assertEquals(1, asked.size(), "and still to be saved");
	}

	@Test
	@OnEventThread
	void leavingWithAKeyForAnotherProviderCanSaveTheKeyAlone() {
		pasteAnotherProvidersKey();
		assertTrue(page.leaving((title, text) -> KEY_ONLY));
		assertEquals(List.of("key " + KEY), handler.done);
	}

	@Test
	@OnEventThread
	void leavingWithTheKeySavedAloneIsAskedAboutOnce() {
		Providers.Provider p = Providers.defaultProvider();
		String inUse = page.ownModels().selectedModel().id();
		page.ownModels().modelField().setSelectedItem(p.models().get(1));
		page.keyField().setText(KEY);
		assertTrue(page.leaving((title, text) -> KEY_ONLY));
		assertEquals(inUse, page.ownModels().selectedModel().id());
		assertTrue(page.leaving((title, text) -> fail("nothing is left to ask about")));
		assertEquals(List.of("key " + KEY), handler.done);
	}

	@Test
	@OnEventThread
	void aKeyThatCouldNotBeStoredByItselfStaysInTheField() {
		handler.stores = false;
		pasteAnotherProvidersKey();
		assertFalse(page.onSaveKey());
		assertEquals(KEY.length(), page.keyField().getPassword().length);
	}

	@Test
	@OnEventThread
	void aDiscardedKeyIsForgottenAndAClosedQuestionKeepsIt() {
		page.keyField().setText(KEY);
		assertFalse(page.leaving((title, text) -> CLOSED), "they stay");
		assertEquals(KEY.length(), page.keyField().getPassword().length, "no answer discards nothing");
		assertTrue(page.leaving((title, text) -> DISCARD));
		assertEquals(0, page.keyField().getPassword().length);
		assertEquals(List.of(), handler.done);
	}

	@Test
	@OnEventThread
	void openingSettingsAgainKeepsAnUnsavedKey() {
		String own = Providers.modelOp(Providers.defaultProvider().id(), Providers.defaultProvider().defaultModelId());
		page.keyField().setText(KEY);
		page.refresh(own);
		assertEquals(KEY.length(), page.keyField().getPassword().length);
		page.clearSensitive();
		assertEquals(0, page.keyField().getPassword().length, "a change of user does not");
		page.refresh(Providers.ECHO_OPERATION);
		assertEquals(Providers.ECHO, page.ownModels().selectedProvider().id(), "with nothing unsaved it follows the choice in force");
	}

	@Test
	@OnEventThread
	void leavingSaysWhenTheKeyCouldNotBeStored() {
		handler.stores = false;
		page.keyField().setText(KEY);
		assertFalse(page.leaving((title, text) -> SAVE));
	}

	@Test
	@OnEventThread
	void aKeyLeftInTheFieldOfAProviderThatTakesNoneIsNotAskedAbout() {
		page.preselect(Providers.ECHO_OPERATION);
		page.keyField().setText(KEY);
		page.leaving((title, text) -> fail("the echo bot takes no key"));
	}

	@Test
	@OnEventThread
	void aSuggestedOllamaModelGivesWayToAnInstalledOneAndIsWhatSaveUses() {
		page.ownModels().providerField().setSelectedItem(Providers.byId("ollama"));
		assertTrue(page.ownModels().guide().isVisible());
		page.offer(java.util.Map.of("ollama", List.of("llama3.2:latest")));
		assertFalse(page.ownModels().guide().isVisible());
		assertEquals("v/models/ollama/llama3.2:latest", page.ownModels().selectedModelOp());
		assertEquals(0, handler.done.size(), "nothing is saved by itself");
		List<String> asked = new ArrayList<>();
		page.leaving((title, text) -> {
			asked.add(title);
			return CLOSED;
		});
		assertTrue(asked.get(0).contains("llama3.2:latest"), "the page asks about the model it now shows");
	}

	@Test
	@OnEventThread
	void aSuggestedOllamaModelOnceSavedStaysTheOneShown() {
		page.ownModels().providerField().setSelectedItem(Providers.byId("ollama"));
		String suggested = page.ownModels().selectedModelOp();
		page.leaving((title, text) -> SAVE);
		assertEquals(List.of("model"), handler.done);
		page.offer(java.util.Map.of("ollama", List.of("llama3.2:latest")));
		assertEquals(suggested, page.ownModels().selectedModelOp(), "the chats use it");
	}

	@Test
	@OnEventThread
	void setupsLastStepSavesAndGoesToTheChatOnce() {
		page.finishSetup();
		page.keyField().setText(KEY);
		page.savePressed();
		assertEquals(List.of("key " + KEY, "model", "chat"), handler.done);
		page.keyField().setText(KEY);
		page.savePressed();
		assertEquals(1, handler.done.stream().filter("chat"::equals).count(), "afterwards Save only saves");
	}

	@Test
	@OnEventThread
	void setupsLastStepStaysOnThePageWithoutAKeyItNeeds() {
		page.finishSetup();
		page.savePressed();
		assertEquals(List.of(), handler.done);
		page.preselect(Providers.ECHO_OPERATION);
		page.savePressed();
		assertEquals(List.of("model", "chat"), handler.done, "a provider that needs no key goes on as it is");
	}

	@Test
	@OnEventThread
	void setupsLastStepWaitsForAKeyThatCouldNotBeStored() {
		handler.stores = false;
		page.finishSetup();
		page.keyField().setText(KEY);
		page.savePressed();
		assertFalse(handler.done.contains("chat"));
		handler.stores = true;
		page.keyField().setText(KEY);
		page.savePressed();
		assertTrue(handler.done.contains("chat"), "still the last step until it is saved");
	}
}
