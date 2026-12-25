package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.model.AgentPermissions.Grant;

/** A view lists grants as the caps hold them: what each lets the agent do, and whether it asks first. */
class AgentPermissionsGrantsTest {

	@Test
	void theAssistantsSetHasGrantsThatAskFirstAndGrantsThatDoNot() {
		List<Grant> grants = AgentPermissions.grants(AgentPermissions.ASSISTANT);
		assertTrue(grants.stream().anyMatch(g -> g.asksFirst() != null));
		assertTrue(grants.stream().anyMatch(g -> g.asksFirst() == null));
	}

	@Test
	void theWordsAreTheGrantsSentencesInOrder() {
		List<Grant> grants = AgentPermissions.grants(AgentPermissions.ASSISTANT);
		assertEquals(grants.stream().map(Grant::sentence).toList(), AgentPermissions.words(AgentPermissions.ASSISTANT));
	}

	@Test
	void aSentencePutsWhenItAsksInBrackets() {
		assertEquals("Write (asks you first)", new Grant("Write", "asks you first").sentence());
		assertEquals("Read", new Grant("Read", null).sentence());
	}

	@Test
	void noCapsIsUnrestrictedAlone() {
		List<Grant> grants = AgentPermissions.grants(null);
		assertEquals(1, grants.size());
		assertEquals(AgentPermissions.UNRESTRICTED_WORDS, grants.get(0).words());
		assertNull(grants.get(0).asksFirst());
	}
}
