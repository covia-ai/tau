package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tau.model.AgentModel;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** What the form that changes one agent's model answers, and what it refuses before anything changes. */
@ReadsLook
@OnEventThread
class AgentModelFormTest {

	private static final String CLAUDE = "v/models/anthropic/claude-sonnet-5-6", GPT = "v/models/openai/gpt-5.6-terra",
		LOCAL = "v/models/ollama/qwen3";

	private static AgentModelForm form(AgentModel now, String defaultOp, boolean isPrivate) {
		return new AgentModelForm(new AgentModelForm.Subject("Scout", now, defaultOp, List.of(), List.of(), isPrivate),
			Map.of(), List.of(), "anthropic"::equals);
	}

	@Test
	void aModelWhoseKeyIsMissingIsRefusedUnlessTheAgentHasItsOwn() {
		AgentModelForm shared = form(new AgentModel(CLAUDE, AgentModel.Source.OWN, null, null), null, false);
		assertNull(shared.problem());
		assertNull(shared.choice(), "nothing changed");
		shared.models().selectModelOp(GPT);
		assertNotNull(shared.problem());
		AgentModelForm own = form(new AgentModel("v/models/openai/gpt-5.4-mini", AgentModel.Source.OWN, null, "MY_KEY"), null, false);
		own.models().selectModelOp(GPT);
		assertNull(own.problem());
		assertEquals(new AgentModelForm.Choice(GPT), own.choice());
	}

	/** Pressing OK never moves an agent off a model the picker doesn't list. */
	@Test
	void aModelThePickerDoesNotListIsNotSwappedForAnother() {
		AgentModelForm plan = form(new AgentModel("v/models/included/acme/big", AgentModel.Source.OWN, null, null), null, false);
		assertNull(plan.problem());
		assertNull(plan.choice());
		AgentModelForm odd = form(new AgentModel("v/ops/langchain/openai", AgentModel.Source.OWN, null, null), null, false);
		assertNotNull(odd.problem(), "nothing chosen yet");
		odd.models().selectModelOp(CLAUDE);
		assertNull(odd.problem());
		assertEquals(new AgentModelForm.Choice(CLAUDE), odd.choice());
	}

	@Test
	void aPrivateAgentStaysOnAModelHere() {
		AgentModelForm form = form(new AgentModel(LOCAL, AgentModel.Source.OWN, null, null), null, true);
		assertNull(form.problem());
		form.models().selectModelOp(CLAUDE);
		assertNotNull(form.problem());
	}

	@Test
	void theStandardAssistantFollowsTheDefaultOrHasItsOwn() {
		AgentModelForm follows = form(new AgentModel(CLAUDE, AgentModel.Source.DEFAULT, null, null), CLAUDE, false);
		assertNull(follows.choice());
		follows.own().doClick();
		assertEquals(new AgentModelForm.Choice(CLAUDE), follows.choice(), "the same model, held when the default changes");
		AgentModelForm own = form(new AgentModel(LOCAL, AgentModel.Source.OWN, null, null), CLAUDE, false);
		own.follow().doClick();
		assertEquals(new AgentModelForm.Choice(null), own.choice());
		AgentModelForm keyless = form(new AgentModel(LOCAL, AgentModel.Source.OWN, null, null), GPT, false);
		keyless.follow().doClick();
		assertNotNull(keyless.problem(), "a default that waits for its key");
	}
}
