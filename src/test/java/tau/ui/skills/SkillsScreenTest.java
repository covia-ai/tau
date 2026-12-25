package tau.ui.skills;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import org.junit.jupiter.api.Test;

import tau.SkillIndex;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

@ReadsLook
@OnEventThread
class SkillsScreenTest {
	@Test
	void rowsFollowTheIndexedPathEvenWhenNamesCoincide() {
		SkillsScreen screen = new SkillsScreen();
		var first = new SkillIndex.Skill("read", "a/read", "a", "first", List.of(), List.of("b/read", "missing"), false);
		var second = new SkillIndex.Skill("read", "b/read", "b", "second", List.of(), List.of(), true);
		screen.reveal("a/read");
		screen.setSkills("Scout", List.of("a", "b"), List.of(first, second));
		assertEquals("a/read", screen.selectedPath());
		assertEquals(2, screen.page().rows().size(), "what it leads to, the one not found included");
		screen.page().rows().get(0).doClick();
		assertEquals("b/read", screen.selectedPath(), "the namesake, by its own path");
		screen.reveal("a/read");
		screen.page().rows().get(1).doClick();
		assertEquals("missing", screen.selectedPath());
		assertEquals("missing", screen.page().title(), "something not found has a page that says so");
		assertEquals(0, screen.page().rows().size());
	}

	/** A reference that names nothing, and a description that opens like markup, are both harmless. */
	@Test
	void whatAnAgentWroteIsShownLiterally() {
		assertEquals("\u200B<html><img src=x>", tau.ui.components.Labels.tip("<html><img src=x>"));
		assertEquals("plain", tau.ui.components.Labels.tip("plain"));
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

	/** A row says what a skill is for in its opening sentence, and a directory goes by a plain name. */
	@Test
	void aRowLeadsWithTheOpeningSentence() {
		assertEquals("Do work.", SkillPage.firstSentence("Do work. Load when asked."));
		assertEquals("One line", SkillPage.firstSentence("One line"));
		assertEquals("", SkillPage.firstSentence(null));
		assertEquals("Your skills", SkillTree.directoryName("w/skills"));
		assertEquals("work skills", SkillTree.directoryName("v/skills/tau-work"));
		assertEquals("x/y", SkillTree.directoryName("x/y"));
	}

	/** Moving down the tree with the keys is not a journey: the path follows, and Back still leads out. */
	@Test
	void arrowKeysAddNoSteps() {
		SkillsScreen screen = new SkillsScreen();
		var a = new SkillIndex.Skill("one", "a/one", "a", "", List.of(), List.of(), false);
		var b = new SkillIndex.Skill("two", "a/two", "a", "", List.of(), List.of(), false);
		var window = new tau.ui.nav.TestWindow("skills", screen);
		screen.setSkills("Scout", List.of("a"), List.of(a, b));
		window.nav.go(window.place.to("a").to("a/one"));
		screen.byKeys = () -> true;
		screen.reveal("a/two");
		assertEquals(List.of("skills", "a", "two"), window.names(), "the path follows the selection");
		assertEquals(true, window.nav.back());
		assertEquals(List.of("home"), window.names(), "and no step was left behind");
	}

	/** A link to a skill from elsewhere, taken as one move, is one step back. */
	@Test
	void aSkillOpenedWithThePointerIsAStep() {
		SkillsScreen screen = new SkillsScreen();
		var a = new SkillIndex.Skill("one", "a/one", "a", "", List.of(), List.of(), false);
		var window = new tau.ui.nav.TestWindow("skills", screen);
		screen.setSkills("Scout", List.of("a"), List.of(a));
		window.nav.go(window.place);
		screen.reveal("a/one");
		assertEquals(true, window.nav.back());
		assertEquals(List.of("skills"), window.names());
		window.nav.go(window.place);
		assertEquals(null, screen.selectedPath(), "the screen itself is the screen with nothing open");
	}
}
