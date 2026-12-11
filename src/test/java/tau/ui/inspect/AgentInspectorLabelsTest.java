package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.AgentInfo;
import tau.ui.ReadsLook;
import tau.ui.components.Readout;

/** The agent's details name its identifier "Agent ID"; the term DID stays in the tooltip. Headless. */
@ReadsLook
class AgentInspectorLabelsTest {

	@Test
	void theAgentsDetailsCallItsIdentifierAgentId() throws Exception {
		AgentInfo.Summary a = new AgentInfo.Summary("scout", "scout", "did:key:zScout", "did:key:zMe", "Sam", true, "SLEEPING",
			null, 0, 0, null, null, null, true, List.of(), List.of(), List.of(), List.of(), List.of(), 0, 0, "{}", List.of());
		Readout d = AgentInspector.document(a, s -> {
		});
		java.lang.reflect.Method render = Readout.class.getDeclaredMethod("render");
		render.setAccessible(true);
		render.invoke(d); // as it is drawn once shown
		String text = d.getDocument().getText(0, d.getDocument().getLength());
		assertTrue(text.contains("Agent ID"), text);
		assertFalse(text.contains("Agent DID"), text);
	}

	@Test
	void thePagePrivacyLineFollowsTheState() {
		org.junit.jupiter.api.Assertions.assertNull(AgentInspector.privacyLine(tau.model.PrivateAgent.State.NOT_PRIVATE));
		String now = AgentInspector.privacyLine(tau.model.PrivateAgent.State.PRIVATE);
		String gone = AgentInspector.privacyLine(tau.model.PrivateAgent.State.NO_LONGER_PRIVATE);
		org.junit.jupiter.api.Assertions.assertNotNull(now);
		org.junit.jupiter.api.Assertions.assertNotNull(gone);
		org.junit.jupiter.api.Assertions.assertNotEquals(now, gone);
	}
}
