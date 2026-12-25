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

	/** Where the owner is on the screen reads along the top, each level by its plain name, and each leads back. */
	@Test
	void theWayToASkillIsABreadcrumbThatLeadsBack() {
		SkillsScreen screen = new SkillsScreen();
		var parent = new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Do work. Load when asked.",
			List.of("v/ops/x"), List.of("b/notes"), false);
		var child = new SkillIndex.Skill("notes", "b/notes", "b", "Keep notes.", List.of(), List.of(), false);
		var window = new tau.ui.nav.TestWindow("skills", screen);
		screen.setSkills("Scout", List.of("w/skills"), List.of(parent, child));
		window.nav.go(window.place);
		assertEquals(List.of("skills"), window.names(), "nothing selected is the screen itself");

		screen.reveal("w/skills");
		assertEquals(List.of("skills", "Your skills"), window.names(), "a directory goes by its plain name");
		assertEquals("Your skills", screen.page().title());
		screen.page().rows().get(0).doClick();
		assertEquals(List.of("skills", "Your skills", "work"), window.names());
		screen.page().rows().get(0).doClick();
		assertEquals(List.of("skills", "Your skills", "work", "notes"), window.names(), "a row opens what is beneath");
		assertEquals("skills/w%2Fskills/w%2Fskills%2Fwork/b%2Fnotes", window.nav.current().address());

		window.nav.go(window.nav.trail().get(2).point());
		assertEquals("w/skills/work", screen.selectedPath(), "a level of the breadcrumb opens that level");
		assertEquals(true, window.nav.back());
		assertEquals("b/notes", screen.selectedPath(), "and Back returns to where the owner just was");
	}

	/** Reading the skills again is not a move: the place stays, with no step added to the history. */
	@Test
	void skillsReadAgainAddNoStep() {
		SkillsScreen screen = new SkillsScreen();
		var read = new SkillIndex.Skill("read", "a/read", "a", "first", List.of(), List.of(), false);
		var window = new tau.ui.nav.TestWindow("skills", screen);
		screen.setSkills("Scout", List.of("a"), List.of(read));
		window.nav.go(window.place.to("a").to("a/read"));
		var changed = new SkillIndex.Skill("read", "a/read", "a", "second", List.of(), List.of(), false);
		screen.setSkills("Scout", List.of("a"), List.of(changed));
		assertEquals(List.of("skills", "a", "read"), window.names());
		assertEquals(true, window.nav.back());
		assertEquals(List.of("home"), window.names(), "the rebuild left nothing behind it in the history");

		// A skill that has gone leaves the owner on the nearest level still there.
		window.nav.forward();
		screen.setSkills("Scout", List.of("a"), List.of());
		assertEquals(List.of("skills", "a"), window.names());
	}

	/** A row says what a skill is for in its opening sentence, and a tool goes by the venue's name for it. */
	@Test
	void aRowLeadsWithTheOpeningSentence() {
		assertEquals("Do work.", SkillPage.firstSentence("Do work. Load when asked."));
		assertEquals("One line", SkillPage.firstSentence("One line"));
		assertEquals("", SkillPage.firstSentence(null));
		assertEquals("Your skills", SkillTree.directoryName("w/skills"));
		assertEquals("work skills", SkillTree.directoryName("v/skills/tau-work"));
		assertEquals("x/y", SkillTree.directoryName("x/y"));
	}
}
