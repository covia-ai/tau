package tau.ui.agents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tau.LinkedAgents;
import tau.ui.ReadsLook;
import tau.ui.OnEventThread;
import tau.model.LinkedAgent;

/** The Link an agent form gathers a request and offers Link only when it can be tried. */
@ReadsLook
@OnEventThread
class LinkAgentPanelTest {

	@Test
	void linkWaitsForAnAddressAndANameAndTheKeyIsOptional() {
		LinkAgentPanel form = new LinkAgentPanel();
		assertFalse(form.ready());
		form.fill("agents.example.org", "", "Mina", LinkAgentPanel.MY_AGENTS);
		assertFalse(form.ready(), "an address names its scheme");
		form.fill("https://agents.example.org/a2a", "", "", LinkAgentPanel.MY_AGENTS);
		assertFalse(form.ready());
		form.fill("https://agents.example.org/a2a", "", "Mina", LinkAgentPanel.MY_AGENTS);
		assertTrue(form.ready());
		assertEquals(new LinkedAgents.Link("Mina", "https://agents.example.org/a2a", "", LinkedAgent.Accepts.AGENTS),
			form.request());
	}

	@Test
	void eachAnswerToWhoMayMessageItIsExplainedAndCarried() {
		LinkAgentPanel form = new LinkAgentPanel();
		String agents = form.explanation();
		form.fill("https://agents.example.org/a2a", "key", "Mina", LinkAgentPanel.ONLY_ME);
		assertEquals(LinkedAgent.Accepts.OWNER, form.request().accepts());
		assertNotEquals(agents, form.explanation());
		assertEquals("key", form.request().key());
		form.fill("https://agents.example.org/a2a", "key", "Mina", LinkAgentPanel.ANYONE);
		assertEquals(LinkedAgent.Accepts.ANYONE, form.request().accepts());
		assertEquals(LinkAgentPanel.meaning(LinkedAgent.Accepts.ANYONE), form.explanation());
	}

	@Test
	void aKeyForAnAddressWithoutHttpsIsWarnedOf() {
		LinkAgentPanel form = new LinkAgentPanel();
		form.fill("http://agents.example.org/a2a", "", "Mina", LinkAgentPanel.MY_AGENTS);
		assertEquals(LinkAgentPanel.NO_KEY, form.keyNote(), "with no key there is nothing to expose");
		form.fill("http://agents.example.org/a2a", "key", "Mina", LinkAgentPanel.MY_AGENTS);
		assertEquals(LinkAgentPanel.UNPROTECTED, form.keyNote());
		form.fill("https://agents.example.org/a2a", "key", "Mina", LinkAgentPanel.MY_AGENTS);
		assertEquals(LinkAgentPanel.NO_KEY, form.keyNote());
	}
}
