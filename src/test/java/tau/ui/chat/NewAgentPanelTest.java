package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tau.model.AgentTemplate;
import tau.model.PrivateAgent;
import tau.ui.ReadsLook;

/**
 * The instructions follow the name and template until the owner edits them, and are what the agent is given.
 * The private template offers only the models Ollama has on this computer, never Unrestricted, and holds
 * Create, with guidance shown, while Ollama has none here.
 */
@ReadsLook
@org.junit.jupiter.api.parallel.ResourceLock(value = "tau.model.PrivateAgent.ollamaUrl", mode = org.junit.jupiter.api.parallel.ResourceAccessMode.READ)
class NewAgentPanelTest {

	@Test
	void instructionsFollowNameAndTemplateUntilEdited() {
		NewAgentPanel panel = new NewAgentPanel(null, Map.of());
		AgentTemplate first = AgentTemplate.values()[0];
		AgentTemplate last = AgentTemplate.values()[AgentTemplate.values().length - 1];
		panel.nameField().setText("Scout");
		panel.templateField().setSelectedItem(last);
		assertEquals(last.systemPrompt("Scout"), panel.instructionsField().getText());

		panel.instructionsField().setText("You scout the shared task list.");
		panel.templateField().setSelectedItem(first);
		panel.nameField().setText("Scout two");
		assertEquals("You scout the shared task list.", panel.instructionsField().getText());
	}

	@Test
	void blankInstructionsFallBackToTheTemplate() {
		AgentTemplate t = AgentTemplate.values()[0];
		assertEquals(t.systemPrompt("Editor"), new NewAgentPanel.Options("Editor", t, "op", " ", false).systemPrompt());
		assertEquals("Edit.", new NewAgentPanel.Options("Editor", t, "op", "Edit.", false).systemPrompt());
	}

	private static final PrivateAgent.Ollama READY = new PrivateAgent.Ollama(true, "http://localhost:11434",
		List.of("qwen3:8b", "llama3.2"));

	@Test
	void whileSomethingIsConnectedUnrestrictedIsOffAndSaysWhy() {
		NewAgentPanel panel = new NewAgentPanel("v/models/anthropic/claude-opus-5-5", Map.of());
		panel.nameField().setText("f1");
		panel.unrestrictedField().setSelected(true);
		panel.blockUnrestricted(java.util.List.of("GitHub", "Tavily"));
		assertFalse(panel.unrestrictedField().isEnabled());
		assertFalse(panel.unrestrictedField().isSelected(), "a choice made before is let go");
		assertFalse(panel.options().unrestricted());
		assertEquals(java.util.List.of("GitHub", "Tavily"), panel.unrestrictedBlockers());
		panel.blockUnrestricted(java.util.List.of());
		assertTrue(panel.unrestrictedField().isEnabled(), "offered again once nothing is connected");
	}

	@Test
	void thePrivateTemplateOffersOnlyLocalModelsAndNoUnrestricted() {
		NewAgentPanel panel = new NewAgentPanel("v/models/anthropic/claude-opus-5-5", Map.of(), READY, null);
		panel.nameField().setText("Quiet");
		panel.unrestrictedField().setSelected(true);
		panel.templateField().setSelectedItem(AgentTemplate.PRIVATE);
		assertFalse(panel.unrestrictedField().isVisible());
		assertFalse(panel.modelField().isVisible(), "the cloud picker is not offered");
		assertEquals(2, panel.localModelField().getItemCount());
		assertNull(panel.guideText());
		assertTrue(panel.canCreate());
		NewAgentPanel.Options o = panel.options();
		assertNotNull(o);
		assertTrue(o.isPrivate());
		assertEquals("v/models/ollama/qwen3:8b", o.modelOp());
		assertTrue(PrivateAgent.localModel(o.modelOp()) || !PrivateAgent.loopback(PrivateAgent.ollamaUrl()));
		assertFalse(o.unrestricted(), "Unrestricted chosen earlier does not carry over");
		assertEquals(PrivateAgent.CAPS, o.caps());

		panel.templateField().setSelectedItem(AgentTemplate.GENERAL);
		assertTrue(panel.modelField().isVisible());
		assertTrue(panel.unrestrictedField().isVisible());
		assertEquals("v/models/anthropic/claude-opus-5-5", panel.options().modelOp());
	}

	@Test
	void withoutOllamaCreateWaitsAndSaysHow() {
		NewAgentPanel panel = new NewAgentPanel(null, Map.of(), PrivateAgent.Ollama.UNKNOWN, null);
		panel.nameField().setText("Quiet");
		panel.templateField().setSelectedItem(AgentTemplate.PRIVATE);
		assertFalse(panel.canCreate());
		assertNotNull(panel.guideText());
		assertNull(panel.options(), "no model, so nothing to create");

		panel.setOllama(new PrivateAgent.Ollama(true, "http://localhost:11434", List.of()));
		assertFalse(panel.canCreate(), "running with no model");
		assertNotNull(panel.guideText());
		panel.setOllama(new PrivateAgent.Ollama(true, "http://gpu-box.lan:11434", List.of("qwen3:8b")));
		assertFalse(panel.canCreate(), "Ollama on another computer");
		panel.setOllama(READY);
		assertTrue(panel.canCreate(), "after Check again finds a model");
		assertNull(panel.guideText());

		panel.templateField().setSelectedItem(AgentTemplate.WRITING);
		panel.setOllama(PrivateAgent.Ollama.UNKNOWN);
		assertTrue(panel.canCreate(), "other templates never wait for Ollama");
	}

	@Test
	void theGuidanceDiffersByWhatIsMissing() {
		String none = NewAgentPanel.guidance(PrivateAgent.Ollama.UNKNOWN, true);
		String empty = NewAgentPanel.guidance(new PrivateAgent.Ollama(true, "http://localhost:11434", List.of()), true);
		String away = NewAgentPanel.guidance(new PrivateAgent.Ollama(true, "http://gpu-box.lan:11434", List.of("m")), true);
		assertTrue(none.contains(PrivateAgent.RECOMMENDED_MODEL) && empty.contains(PrivateAgent.RECOMMENDED_MODEL));
		assertTrue(away.contains("gpu-box.lan"));
		assertEquals(3, java.util.Set.of(none, empty, away).size());
		assertFalse(NewAgentPanel.guidance(PrivateAgent.Ollama.UNKNOWN, false).contains("Check again"));
	}

	@Test
	void openConnectionsShowsOnlyWhileSomethingConnectedKeepsUnrestrictedOff() {
		NewAgentPanel form = new NewAgentPanel("v/models/anthropic/claude-opus-5-5", java.util.Map.of());
		form.offerConnections(() -> { });
		form.blockUnrestricted(java.util.List.of("GitHub"));
		org.junit.jupiter.api.Assertions.assertTrue(button(form, "Open Connections").isVisible());
		form.blockUnrestricted(java.util.List.of());
		org.junit.jupiter.api.Assertions.assertFalse(button(form, "Open Connections").isVisible());
	}

	private static javax.swing.AbstractButton button(java.awt.Container c, String text) {
		for (java.awt.Component k : c.getComponents()) {
			if (k instanceof javax.swing.AbstractButton b && text.equals(b.getText())) return b;
			if (k instanceof java.awt.Container sub) {
				javax.swing.AbstractButton found = button(sub, text);
				if (found != null) return found;
			}
		}
		return null;
	}

	private static boolean offersIncluded(NewAgentPanel panel) {
		var providers = panel.modelField().providerField();
		for (int i = 0; i < providers.getItemCount(); i++) {
			if (tau.plan.IncludedModels.PROVIDER.equals(providers.getItemAt(i).id())) return true;
		}
		return false;
	}

	private static final List<tau.model.Providers.Model> INCLUDED = List.of(
		new tau.model.Providers.Model("anthropic/claude-sonnet-5.5", "Claude Sonnet 5.5"));

	@Test
	void withNoPlanLinkedTheIncludedModelsAreNotOffered() {
		NewAgentPanel panel = new NewAgentPanel(null, Map.of());
		panel.offerIncluded(List.of());
		assertFalse(offersIncluded(panel));
	}

	@Test
	void aModelOnThisComputerNeedsNoSavedKey() {
		NewAgentPanel panel = new NewAgentPanel(tau.model.Providers.modelOp("ollama", "qwen"), Map.of());
		assertFalse(panel.noteText().contains("key you saved"), "Ollama takes no key");
	}

	@Test
	void aLinkedPlansModelsAreOfferedAndCreateAnAgentOnThePlan() {
		String op = tau.plan.IncludedModels.modelOp("anthropic/claude-sonnet-5.5");
		NewAgentPanel panel = new NewAgentPanel("v/models/anthropic/claude-opus-5-5", Map.of());
		panel.offerIncluded(INCLUDED);
		assertTrue(offersIncluded(panel));
		panel.modelField().selectModelOp(op);
		panel.nameField().setText("Planner");
		assertEquals(op, panel.options().modelOp());
		// The agent made from it runs on the plan, as one switched to an included model does.
		var config = tau.plan.IncludedModels.apply(convex.core.data.Maps.empty(), panel.options().modelOp(),
			new tau.plan.PlanSettings(true, "https://plan.example", tau.plan.PlanSettings.DEFAULT_SITE, "Plan"));
		assertTrue(tau.plan.IncludedModels.onPlan(config));
		assertFalse(panel.noteText().contains("key you saved"), "the plan holds the key, not Settings");
	}

	@Test
	void anIncludedModelInForceIsTheNewAgentsModelToo() {
		String op = tau.plan.IncludedModels.modelOp("anthropic/claude-sonnet-5.5");
		NewAgentPanel panel = new NewAgentPanel(op, Map.of());
		panel.offerIncluded(INCLUDED);
		panel.nameField().setText("Planner");
		assertEquals(op, panel.options().modelOp());
	}
}
