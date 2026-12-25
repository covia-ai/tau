package tau.ui.skills;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.SkillIndex;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.components.Readout;

@ReadsLook
@OnEventThread
class SkillsScreenTest {
	@Test
	void linksFollowTheIndexedPathEvenWhenNamesCoincide() {
		SkillsScreen screen = new SkillsScreen();
		var first = new SkillIndex.Skill("read", "a/read", "a", "first", List.of(), List.of("b/read", "missing"), false);
		var second = new SkillIndex.Skill("read", "b/read", "b", "second", List.of(), List.of(), true);
		screen.reveal("a/read");
		screen.setSkills("Scout", List.of("a", "b"), List.of(first, second));
		assertEquals("a/read", screen.selectedPath());
		assertInstanceOf(String.class, screen.skillRef("a/read"));
		assertInstanceOf(String.class, screen.skillRef("missing"));
		assertInstanceOf(Readout.Link.class, screen.skillRef("b/read")).action().run();
		assertEquals("b/read", screen.selectedPath());
		assertInstanceOf(Readout.Link.class, screen.skillRef("b")).action().run();
		assertEquals("b", screen.selectedPath());
		screen.setSkills("Scout", List.of("a"), List.of(first));
		assertInstanceOf(String.class, screen.skillRef("b/read"));
	}

	/** The screen is read again on every change it follows: the same skills leave the tree, and what is open in it, alone. */
	@Test
	void theSameSkillsReadAgainLeaveTheTreeAsItIs() {
		SkillsScreen screen = new SkillsScreen();
		var read = new SkillIndex.Skill("read", "a/read", "a", "first", List.of(), List.of(), false);
		screen.setSkills("Scout", List.of("a"), List.of(read));
		screen.reveal("a/read");
		Object node = screen.selectedNode();
		screen.setSkills("Scout", List.of("a"), List.of(read));
		assertSame(node, screen.selectedNode(), "nothing was rebuilt");

		var changed = new SkillIndex.Skill("read", "a/read", "a", "second", List.of(), List.of(), false);
		screen.setSkills("Scout", List.of("a"), List.of(changed));
		assertNotSame(node, screen.selectedNode(), "a skill that changed is shown");
		assertEquals("a/read", screen.selectedPath(), "and what was selected stays selected");
	}
}
