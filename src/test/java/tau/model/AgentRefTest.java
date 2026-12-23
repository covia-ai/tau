package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import convex.core.data.Maps;
import tau.Tau;

class AgentRefTest {

	@Test
	void aNewAgentsIdIsItsNameInPlainLetters() {
		assertEquals("Research-helper", id("Research helper"));
		assertEquals("Zoe", id("Zoë"));
		assertEquals("Jose-Maria", id(" José María "));
		assertEquals("Lodz-Strasse", id("Łódź Straße"));
		assertEquals("v1.2_beta", id("v1.2_beta"));
		assertEquals("agent", id("研究"));
		assertEquals("agent", id("Дмитрий"));
		assertEquals("agent", id("..."));
	}

	@Test
	void aTakenIdGetsANumber() {
		Set<String> taken = Set.of("Zoe", "Zoe-2", "agent");
		assertEquals("Zoe-3", AgentRef.newId("Zoé", taken::contains));
		assertEquals("agent-2", AgentRef.newId("研究", taken::contains));
	}

	@Test
	void anAgentIsFoundByTheNameShown() {
		List<AgentRef> agents = List.of(new AgentRef("Zo", "Zoë"), new AgentRef("Zoe", "Zoé"));
		assertEquals("Zo", AgentRef.named(agents, "Zoë").id());
		assertNull(AgentRef.named(agents, "Zoe"));
	}

	private static String id(String name) {
		return AgentRef.newId(name, id -> false);
	}

	@Test
	void standardAssistantGoesByTheAppNameUntilNamed() {
		assertEquals(Tau.APP_NAME, AgentRef.displayName(null, "Brightside", "Brightside"),
			"an implicit Brightside id is shown as the app");
		assertEquals("Jarvis", AgentRef.displayName(Maps.of("config", Maps.of("name", "Jarvis")),
			"Brightside", "Brightside"));
		assertEquals(Tau.APP_NAME, AgentRef.displayName(Maps.of("config", Maps.of("name", "  ")),
			"Brightside", "Brightside"), "a blank name is no name");
	}

	@Test
	void otherAgentsGoByTheirId() {
		assertEquals("Helper", AgentRef.displayName(null, "Helper", "Brightside"));
		assertEquals("Helper", AgentRef.displayName(null, "Helper", null));
	}
}
