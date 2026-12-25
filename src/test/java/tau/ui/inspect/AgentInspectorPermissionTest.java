package tau.ui.inspect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import tau.ui.inspect.AgentInspector.Permission;

/** How a permission's words are split for the list: what it may do, and when it asks first. */
class AgentInspectorPermissionTest {

	@Test
	void whatItMayDoOutrightHasNoAside() {
		Permission p = Permission.of("Read your workspace");
		assertEquals("Read your workspace", p.words());
		assertNull(p.asksFirst());
	}

	@Test
	void whenItAsksFirstFollowsTheWords() {
		Permission p = Permission.of("Write to your drives (asks you first before overwriting or deleting)");
		assertEquals("Write to your drives", p.words());
		assertEquals("Asks you first before overwriting or deleting", p.asksFirst());
	}

	@Test
	void noWordsAreAnEmptyLine() {
		assertEquals("", Permission.of(null).words());
	}

	@Test
	void otherBracketsStayInTheWords() {
		Permission p = Permission.of("Everything you can do (Unrestricted)");
		assertEquals("Everything you can do (Unrestricted)", p.words());
		assertNull(p.asksFirst());
	}

	@Test
	void anAsideInTheMiddleIsNotSplitOff() {
		Permission p = Permission.of("Make tokens (asks you first) for tools");
		assertEquals("Make tokens (asks you first) for tools", p.words());
		assertNull(p.asksFirst());
	}
}
