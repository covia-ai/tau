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
		assertEquals("Tau's skills (earlier list)", SkillTree.directoryName("v/skills/brightside"));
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

	/** A host that keeps skills in a map, and counts what it was asked to write. */
	private static final class Kept implements SkillsScreen.Host {
		final java.util.Map<String, convex.core.data.ACell> at = new java.util.HashMap<>();
		final List<String> writes = new java.util.ArrayList<>();
		String refusal;
		int changes;
		String file;

		@Override
		public String file(String path) {
			return file;
		}

		@Override
		public convex.core.data.ACell read(String path) {
			return at.get(path);
		}

		@Override
		public void write(String path, convex.core.data.ACell base, convex.core.data.ACell value) {
			if (refusal != null) throw new IllegalStateException(refusal);
			if (!java.util.Objects.equals(at.get(path), base)) throw new IllegalStateException("changed");
			at.put(path, value);
			writes.add(path);
		}

		@Override
		public void delete(String path, convex.core.data.ACell base) {
			if (!java.util.Objects.equals(at.get(path), base)) throw new IllegalStateException("changed");
			at.remove(path);
		}

		@Override
		public void changed() {
			changes++;
		}
	}

	private static <T extends java.awt.Component> T named(java.awt.Container in, String name, Class<T> type) {
		for (java.awt.Component c : in.getComponents()) {
			if (name.equals(c.getName()) && type.isInstance(c)) return type.cast(c);
			if (c instanceof java.awt.Container inner) {
				T found = named(inner, name, type);
				if (found != null) return found;
			}
		}
		return null;
	}

	private static SkillsScreen editable(Kept kept) {
		SkillsScreen screen = new SkillsScreen();
		screen.inline = true;
		screen.setHost(kept);
		return screen;
	}

	/** The owner's own skill is changed where it is: one write of the whole value, what the editor does not show kept. */
	@Test
	void savingAnEditIsOneWriteOfTheWholeSkill() {
		Kept kept = new Kept();
		var value = convex.core.data.Maps.of("name", "work", "description", "Old.",
			"content", convex.core.data.Maps.of("contentType", "text/markdown", "inline", "Old text"),
			"skill", convex.core.data.Maps.of("tools", convex.core.data.Vectors.of(convex.core.data.Strings.create("v/ops/x"))));
		kept.at.put("w/skills/work", value);
		SkillsScreen screen = editable(kept);
		var work = new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Old.", List.of("v/ops/x"), List.of(), false);
		screen.setSkills("Scout", List.of("w/skills"), List.of(work));
		screen.reveal("w/skills/work");
		SkillPage page = screen.page();
		javax.swing.JButton edit = named(page, "edit-skill", javax.swing.JButton.class);
		assertEquals("Edit", edit.getText());
		edit.doClick();
		assertEquals(true, page.editing());

		// The skills are read again while the editor is open: what is being typed stays.
		screen.setSkills("Scout", List.of("w/skills"), List.of(new SkillIndex.Skill("work", "w/skills/work", "w/skills",
			"Old.", List.of("v/ops/x", "v/ops/y"), List.of(), false)));
		assertSame(page, screen.page());

		named(page, "edit-description", javax.swing.JTextArea.class).setText("New.");
		named(page, "edit-instructions", javax.swing.JTextArea.class).setText("New text");
		named(page, "save-skill", javax.swing.JButton.class).doClick();
		assertEquals(List.of("w/skills/work"), kept.writes, "one write");
		assertEquals(1, kept.changes, "and the skills are read again");
		var now = kept.at.get("w/skills/work");
		assertEquals("New.", convex.core.lang.RT.getIn(now, "description").toString());
		assertEquals("New text", convex.core.lang.RT.getIn(now, "content", "inline").toString());
		assertEquals("text/markdown", convex.core.lang.RT.getIn(now, "content", "contentType").toString());
		assertEquals(convex.core.lang.RT.getIn(value, "skill"), convex.core.lang.RT.getIn(now, "skill"), "its tools are as they were");
		assertNotSame(page, screen.page(), "the page is made again from what is kept");
		assertEquals(false, screen.page().editing());
	}

	/** What the venue refuses is said beside Save, and the editor stays open with what was typed. */
	@Test
	void aRefusedSaveKeepsWhatWasTyped() {
		Kept kept = new Kept();
		kept.at.put("w/skills/work", convex.core.data.Maps.of("name", "work", "description", "Old."));
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills"), List.of(
			new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Old.", List.of(), List.of(), false)));
		screen.reveal("w/skills/work");
		SkillPage page = screen.page();
		named(page, "edit-skill", javax.swing.JButton.class).doClick();
		named(page, "edit-description", javax.swing.JTextArea.class).setText("New.");
		kept.refusal = "Not allowed to write w/skills/work";
		named(page, "save-skill", javax.swing.JButton.class).doClick();
		assertEquals(true, page.editing());
		assertEquals("Not allowed to write w/skills/work", named(page, "skill-status", javax.swing.JLabel.class).getText());
		assertEquals("New.", named(page, "edit-description", javax.swing.JTextArea.class).getText());
		assertEquals(List.of(), kept.writes);

		named(page, "cancel-edit", javax.swing.JButton.class).doClick();
		assertEquals(false, page.editing(), "cancel puts the page back");
	}

	/** A skill that is not the owner's is not changed: a copy is made in their own skills, where it takes its place. */
	@Test
	void aShippedSkillIsCopiedNotChanged() {
		Kept kept = new Kept();
		var shipped = convex.core.data.Maps.of("name", "coding", "description", "Write code.");
		kept.at.put("v/skills/tau-work/coding", shipped);
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills", "v/skills/tau-work"), List.of(
			new SkillIndex.Skill("coding", "v/skills/tau-work/coding", "v/skills/tau-work", "Write code.", List.of(), List.of(), false)));
		screen.reveal("v/skills/tau-work/coding");
		javax.swing.JButton copy = named(screen.page(), "edit-skill", javax.swing.JButton.class);
		assertEquals("Copy to edit", copy.getText());
		copy.doClick();
		assertEquals(List.of("w/skills/coding"), kept.writes);
		assertEquals("Write code.", convex.core.lang.RT.getIn(kept.at.get("w/skills/coding"), "description").toString());
		assertEquals(shipped, kept.at.get("v/skills/tau-work/coding"), "the shipped one is as it was");

		copy.doClick();
		assertEquals(List.of("w/skills/coding"), kept.writes, "a second copy does not overwrite the first");
	}

	private static final String SHIPPED = "v/skills/tau-work/coding", MINE = "w/skills/coding";

	private static SkillIndex.Skill coding(String path, boolean shadowed, tau.SkillCopies.Origin origin) {
		return new SkillIndex.Skill("coding", path, path.substring(0, path.lastIndexOf('/')), "Write code.", List.of(), List.of(), shadowed, origin);
	}

	private static javax.swing.JButton button(SkillsScreen screen, String name) {
		return named(screen.page(), name, javax.swing.JButton.class);
	}

	/** Any skill the owner was given can be switched off, and on again: a note of theirs stands in its place meanwhile. */
	@Test
	void aSkillIsSwitchedOffAndOnAgain() {
		Kept kept = new Kept();
		kept.at.put(SHIPPED, convex.core.data.Maps.of("name", "coding", "description", "Write code."));
		SkillsScreen screen = editable(kept);
		List<String> libraries = List.of("w/skills", "v/skills/tau-work");
		screen.setSkills("Scout", libraries, List.of(coding(SHIPPED, false, null)));
		screen.reveal(SHIPPED);
		assertEquals(null, button(screen, "delete-skill"), "what isn't the owner's isn't theirs to delete");
		button(screen, "switch-off-skill").doClick();
		assertEquals(List.of(MINE), kept.writes);

		var off = new tau.SkillCopies.Origin(SHIPPED, true, false);
		screen.setSkills("Scout", libraries, List.of(coding(MINE, false, off), coding(SHIPPED, true, null)));
		assertEquals(MINE, screen.selectedPath(), "the note is shown once it is there");
		assertEquals(null, button(screen, "edit-skill"));
		screen.delete = (name, then) -> {
			throw new AssertionError("nothing of the owner's is lost, so nothing is asked");
		};
		button(screen, "switch-on-skill").doClick();
		assertEquals(java.util.Set.of(SHIPPED), kept.at.keySet());
	}

	/** A skill of the owner's goes only on their word, and one that stood for another gives way to it. */
	@Test
	void theOwnersSkillIsDeletedOnTheirWord() {
		Kept kept = new Kept();
		var original = convex.core.data.Maps.of("name", "coding", "description", "Write code.");
		kept.at.put(SHIPPED, original);
		kept.at.put(MINE, tau.SkillCopies.of(SHIPPED, original, original));
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills", "v/skills/tau-work"), List.of(
			coding(MINE, false, new tau.SkillCopies.Origin(SHIPPED, false, false)), coding(SHIPPED, true, null)));
		screen.reveal(MINE);
		screen.delete = (name, then) -> false;
		button(screen, "delete-skill").doClick();
		assertEquals(true, kept.at.containsKey(MINE));
		screen.delete = (name, then) -> true;
		button(screen, "delete-skill").doClick();
		assertEquals(java.util.Set.of(SHIPPED), kept.at.keySet());
		assertEquals(SHIPPED, screen.selectedPath());
	}

	/** What is kept inside a skill goes with it, so the owner is told, and a note somebody wrote in is not thrown away unasked. */
	@Test
	void deletingSaysWhatElseGoes() {
		Kept kept = new Kept();
		kept.at.put(MINE, convex.core.data.Maps.of("name", "coding", "description", "Mine.",
			"skill", convex.core.data.Maps.of("tools", convex.core.data.Vectors.empty()),
			"styles", convex.core.data.Maps.of("java-style", convex.core.data.Maps.of("description", "Java."))));
		SkillsScreen screen = editable(kept);
		List<String> asked = new java.util.ArrayList<>();
		screen.delete = (name, then) -> {
			asked.add(then);
			return false;
		};
		screen.setSkills("Scout", List.of("w/skills"), List.of(coding(MINE, false, null)));
		screen.reveal(MINE);
		button(screen, "delete-skill").doClick();
		assertEquals(true, asked.get(0).contains("java-style"));
		assertEquals(List.of("java-style"), tau.SkillCopies.inside(kept.at.get(MINE)), "its own parts are not skills");

		kept.at.put(MINE, convex.core.lang.RT.ensureMap(tau.SkillCopies.off("coding", SHIPPED))
			.assoc(convex.core.data.Strings.create("description"), convex.core.data.Strings.create("Written since.")));
		screen.setSkills("Scout", List.of("w/skills"), List.of(coding(MINE, false, new tau.SkillCopies.Origin(SHIPPED, true, false))));
		screen.switchOn = (name, then) -> {
			asked.add(then);
			return false;
		};
		button(screen, "switch-on-skill").doClick();
		assertEquals(2, asked.size());
		assertEquals(true, kept.at.containsKey(MINE));
	}

	private static SkillIndex.Finder agent(String name) {
		return new SkillIndex.Finder(name, "did:key:z6Mk:g:" + name);
	}

	private static SkillIndex.Skill instead(SkillIndex.Skill s, String path, SkillIndex.Why why) {
		return new SkillIndex.Skill(s.name(), s.path(), s.skillset(), s.description(), s.tools(), s.children(), true, s.origin(),
			new SkillIndex.Instead(path, why));
	}

	/** Every word on the page, for what it says. */
	private static String words(java.awt.Container in) {
		StringBuilder out = new StringBuilder();
		for (java.awt.Component c : in.getComponents()) {
			if (!c.isVisible()) continue;
			if (c instanceof javax.swing.JLabel l && l.getText() != null) out.append(l.getText()).append('\n');
			if (c instanceof javax.swing.text.JTextComponent t) out.append(t.getText()).append('\n');
			if (c instanceof javax.swing.AbstractButton b && b.getText() != null) out.append('[').append(b.getText()).append("]\n");
			if (c instanceof java.awt.Container inner) out.append(words(inner));
		}
		return out.toString();
	}

	private static List<String> buttons(SkillsScreen screen) {
		return words(screen.page()).lines().filter(l -> l.startsWith("[") && l.length() > 2).toList();
	}

	/** A copy, and a skill the owner wrote, can be switched off like any other: what they wrote comes back exactly as it was. */
	@Test
	void switchingOffTheOwnersOwnSkillKeepsWhatTheyWrote() {
		var original = convex.core.data.Maps.of("name", "coding", "description", "Write code.");
		var text = convex.core.data.Maps.of("name", "coding", "description", "My way.",
			"styles", convex.core.data.Maps.of("java-style", convex.core.data.Maps.of("description", "Java.")));
		for (convex.core.data.ACell mine : List.of(tau.SkillCopies.of(SHIPPED, original, text), text)) {
			Kept kept = new Kept();
			kept.at.put(MINE, mine);
			SkillsScreen screen = editable(kept);
			screen.delete = (name, then) -> {
				throw new AssertionError("nothing is lost, so nothing is asked");
			};
			screen.switchOn = screen.delete;
			boolean copy = mine != text;
			screen.setSkills("Scout", List.of("w/skills"), List.of(coding(MINE, false,
				copy ? new tau.SkillCopies.Origin(SHIPPED, false, false) : null)));
			screen.reveal(MINE);
			assertEquals(List.of("[Switch off]", "[Edit]", copy ? "[Delete my copy…]" : "[Delete…]"), buttons(screen).subList(0, 3));
			button(screen, "switch-off-skill").doClick();
			var note = kept.at.get(MINE);
			assertEquals(true, tau.SkillCopies.isOff(note));
			assertEquals(mine, tau.SkillCopies.kept(note));
			assertEquals(copy ? SHIPPED : MINE, convex.core.lang.RT.getIn(note, "standsFor", "path").toString());
			assertEquals(List.of("java-style"), tau.SkillCopies.inside(convex.core.data.Maps.of("coding", note)).stream()
				.filter(n -> !n.equals("coding")).toList(), "what the note keeps is counted when it would go");
			assertEquals(List.of(), tau.SkillCopies.added(note));

			screen.setSkills("Scout", List.of("w/skills"), List.of(coding(MINE, false, new tau.SkillCopies.Origin(copy ? SHIPPED : MINE,
				true, false, new tau.SkillCopies.Was("My way.", List.of("v/ops/x"), List.of("v/skills/a/deeper"), true)))));
			assertEquals(List.of("[Switch on]"), buttons(screen));
			String says = words(screen.page());
			assertEquals(true, says.contains("My way.") && says.contains("v/ops/x") && says.contains("deeper"), "it says what the skill is: " + says);
			assertEquals(true, says.contains("Your text is kept"), says);
			assertEquals(false, says.contains("no tools of its own") || says.contains("Nothing further"), says);
			button(screen, "switch-on-skill").doClick();
			assertEquals(mine, kept.at.get(MINE), "byte for byte");
			assertEquals(List.of(MINE, MINE), kept.writes, "one write each way");
		}
	}

	/** Someone changes the skill between the look and the press: nothing of either is lost. */
	@Test
	void switchingOnStopsWhenTheSkillIsNoLongerOff() {
		Kept kept = new Kept();
		var mine = convex.core.data.Maps.of("name", "coding", "description", "Mine.");
		kept.at.put(MINE, mine);
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills"), List.of(coding(MINE, false, new tau.SkillCopies.Origin(MINE, true, false))));
		screen.reveal(MINE);
		button(screen, "switch-on-skill").doClick();
		assertEquals(mine, kept.at.get(MINE));
		assertEquals("This skill is not switched off now.", named(screen.page(), "skill-status", javax.swing.JLabel.class).getText());
	}

	/** An agent wrote in the note meanwhile: the owner is asked, and told what goes, and their own text still comes back. */
	@Test
	void whatWasAddedToANoteGoesOnlyOnTheOwnersWord() {
		Kept kept = new Kept();
		var mine = convex.core.data.Maps.of("name", "coding", "description", "Mine.");
		var changed = convex.core.lang.RT.ensureMap(tau.SkillCopies.off("coding", MINE, mine)).assoc(convex.core.data.Strings.create("extra"),
			convex.core.data.Maps.of("description", "Added."));
		kept.at.put(MINE, changed);
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills"), List.of(coding(MINE, false, new tau.SkillCopies.Origin(MINE, true, false))));
		screen.reveal(MINE);
		String[] told = new String[1];
		boolean[] word = { false };
		screen.switchOn = (name, then) -> {
			told[0] = then;
			return word[0];
		};
		button(screen, "switch-on-skill").doClick();
		assertEquals(true, told[0].contains("extra"), told[0]);
		assertEquals(changed, kept.at.get(MINE));
		word[0] = true;
		button(screen, "switch-on-skill").doClick();
		assertEquals(mine, kept.at.get(MINE));
	}

	/** The page of a skill that isn't the one found says why, and offers what helps. */
	@Test
	void aSkillNotInUseSaysWhyAndLeadsToTheOneThatIs() {
		Kept kept = new Kept();
		var original = convex.core.data.Maps.of("name", "coding", "description", "Write code.");
		kept.at.put(SHIPPED, original);
		kept.at.put(MINE, tau.SkillCopies.of(SHIPPED, original, original));
		SkillsScreen screen = editable(kept);
		List<String> libraries = List.of("w/skills", "v/skills/tau-work");
		var copy = coding(MINE, false, new tau.SkillCopies.Origin(SHIPPED, false, false));
		screen.setSkills("Scout", libraries, List.of(copy, instead(coding(SHIPPED, true, null), MINE, SkillIndex.Why.COPY)));
		screen.reveal(SHIPPED);
		assertEquals(List.of("[Open my copy]"), buttons(screen));
		assertEquals(true, words(screen.page()).contains("your agents use that one"));
		button(screen, "open-copy").doClick();
		assertEquals(MINE, screen.selectedPath());
		button(screen, "see-original").doClick();
		assertEquals(SHIPPED, screen.selectedPath());

		// Switched off, the original's page puts it on again, and stays where the owner is.
		kept.at.put(MINE, tau.SkillCopies.off("coding", SHIPPED));
		screen.setSkills("Scout", libraries, List.of(coding(MINE, false, new tau.SkillCopies.Origin(SHIPPED, true, false)),
			instead(coding(SHIPPED, true, null), MINE, SkillIndex.Why.OFF)));
		assertEquals(List.of("[Switch on]"), buttons(screen));
		button(screen, "switch-on-skill").doClick();
		assertEquals(java.util.Set.of(SHIPPED), kept.at.keySet());
		assertEquals(SHIPPED, screen.selectedPath());

		// Another skill of the name: one of the owner's leaves no room for a copy, any other does.
		screen.setSkills("Scout", libraries, List.of(coding(MINE, false, null), instead(coding(SHIPPED, true, null), MINE, SkillIndex.Why.NAME)));
		assertEquals(List.of("[Open the one in use]"), buttons(screen));
		screen.setSkills("Scout", List.of("v/x", "v/skills/tau-work"), List.of(coding("v/x/coding", false, null),
			instead(coding(SHIPPED, true, null), "v/x/coding", SkillIndex.Why.NAME)));
		assertEquals(List.of("[Open the one in use]", "[Copy to edit]"), buttons(screen));
	}

	/** Nothing on the screen says "shadowed", and the figures under a skill are never cut short. */
	@Test
	void theWordsArePlainAndFit() {
		SkillsScreen screen = editable(new Kept());
		for (SkillIndex.Skill s : List.of(coding(SHIPPED, false, null), instead(coding(SHIPPED, true, null), MINE, SkillIndex.Why.COPY),
				instead(coding(SHIPPED, true, null), MINE, SkillIndex.Why.OFF), instead(coding(SHIPPED, true, null), "v/x/coding", SkillIndex.Why.NAME),
				coding(SHIPPED, true, null))) {
			screen.setSkills("Scout", List.of("v/skills/tau-work"), List.of(s));
			screen.reveal("v/skills/tau-work");
			assertEquals(false, words(screen.page()).toLowerCase().contains("shadow"), words(screen.page()));
			screen.reveal(SHIPPED);
			SkillPage page = screen.page();
			assertEquals(false, words(page).toLowerCase().contains("shadow"), words(page));
			// The narrowest at which the figures stand side by side.
			page.setSize(com.formdev.flatlaf.util.UIScale.scale(3 * 200 + 48 + 2), 2000);
			for (int pass = 0; pass < 3; pass++) layOut(page);
			for (javax.swing.JLabel l : labels(page)) {
				if (javax.swing.SwingUtilities.getAncestorOfClass(tau.ui.components.StatTile.class, l) == null) continue;
				assertEquals(true, l.getWidth() >= l.getPreferredSize().width, "cut short: " + l.getText() + " " + l.getWidth()
					+ " of " + l.getPreferredSize().width);
			}
		}
	}

	/** Choosing a skill whose name runs past the edge leaves the list where it is: nothing would bring it back. */
	@Test
	void choosingALongNameDoesNotPushTheListAside() {
		SkillsScreen screen = new SkillsScreen();
		var s = new SkillIndex.Skill("a-skill-with-a-name-much-too-long-for-the-side-of-the-screen-it-is-listed-on", "a/long", "a", "", List.of(), List.of(), false);
		screen.setSkills("Scout", List.of("a"), List.of(s));
		screen.setSize(700, 400);
		for (int pass = 0; pass < 3; pass++) layOut(screen);
		javax.swing.JTree tree = (javax.swing.JTree) find(screen, javax.swing.JTree.class);
		assertEquals(true, tree.getUI().getPreferredSize(tree).width > tree.getParent().getWidth(), "the name is longer than the list is wide");
		screen.reveal("a/long");
		assertEquals(0, ((javax.swing.JViewport) tree.getParent()).getViewPosition().x);
	}

	/** The list gives way in a small window and widens again with it, so it says in full how a skill stands; dragged, it stays where its owner put it. */
	@Test
	void theListHasRoomToSayHowASkillStands() {
		SkillsScreen screen = new SkillsScreen();
		screen.setSkills("Scout", List.of("v/skills/tau-work"), List.of(instead(coding(SHIPPED, true, null), MINE, SkillIndex.Why.COPY)));
		screen.reveal(SHIPPED);
		javax.swing.JTree tree = (javax.swing.JTree) find(screen, javax.swing.JTree.class);
		javax.swing.JSplitPane split = (javax.swing.JSplitPane) find(screen, javax.swing.JSplitPane.class);
		size(split, screen, 300);
		int narrow = split.getDividerLocation();
		size(split, screen, 856);
		assertEquals(true, split.getDividerLocation() > narrow, narrow + " then " + split.getDividerLocation());
		assertEquals(true, tree.getRowBounds(1).getMaxX() <= tree.getParent().getWidth(), tree.getRowBounds(1) + " of " + tree.getParent().getWidth());

		java.awt.Component divider = find(split, javax.swing.plaf.basic.BasicSplitPaneDivider.class);
		int at = split.getDividerLocation();
		for (int[] step : new int[][] { { java.awt.event.MouseEvent.MOUSE_PRESSED, 2 }, { java.awt.event.MouseEvent.MOUSE_DRAGGED, -60 },
				{ java.awt.event.MouseEvent.MOUSE_RELEASED, -60 } }) {
			java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new java.awt.event.MouseEvent(divider, step[0], 0,
				java.awt.event.InputEvent.BUTTON1_DOWN_MASK, step[1], 50, 1, false, java.awt.event.MouseEvent.BUTTON1));
		}
		// The test is on the event thread itself, so it lets those events through before going on.
		java.awt.SecondaryLoop events = java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
		java.awt.EventQueue.invokeLater(events::exit);
		events.enter();
		int dragged = split.getDividerLocation();
		assertEquals(true, dragged < at, at + " then " + dragged);
		size(split, screen, 1100);
		assertEquals(dragged, split.getDividerLocation());
	}

	/** Lays the screen out at a new width before it hears that it was resized, as a window does. */
	private static void size(javax.swing.JSplitPane split, SkillsScreen screen, int width) {
		screen.setSize(com.formdev.flatlaf.util.UIScale.scale(width), 400);
		for (int pass = 0; pass < 3; pass++) layOut(screen);
		for (var l : split.getComponentListeners()) l.componentResized(new java.awt.event.ComponentEvent(split, java.awt.event.ComponentEvent.COMPONENT_RESIZED));
		for (int pass = 0; pass < 3; pass++) layOut(screen);
	}

	private static java.awt.Component find(java.awt.Container in, Class<?> type) {
		for (java.awt.Component c : in.getComponents()) {
			if (type.isInstance(c)) return c;
			java.awt.Component found = (c instanceof java.awt.Container inner) ? find(inner, type) : null;
			if (found != null) return found;
		}
		return null;
	}

	private static void layOut(java.awt.Container in) {
		in.doLayout();
		for (java.awt.Component c : in.getComponents()) if (c instanceof java.awt.Container inner) layOut(inner);
	}

	private static List<javax.swing.JLabel> labels(java.awt.Container in) {
		List<javax.swing.JLabel> out = new java.util.ArrayList<>();
		for (java.awt.Component c : in.getComponents()) {
			if (c instanceof javax.swing.JLabel l) out.add(l);
			if (c instanceof java.awt.Container inner) out.addAll(labels(inner));
		}
		return out;
	}

	/** A copy whose original has changed says so until the owner keeps theirs. */
	@Test
	void aCopySaysItsOriginalChangedUntilTheOwnerKeepsTheirs() {
		Kept kept = new Kept();
		var before = convex.core.data.Maps.of("name", "coding", "description", "Before.");
		var after = convex.core.data.Maps.of("name", "coding", "description", "After.");
		kept.at.put(SHIPPED, after);
		kept.at.put(MINE, tau.SkillCopies.of(SHIPPED, before, before));
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills", "v/skills/tau-work"), List.of(
			coding(MINE, false, new tau.SkillCopies.Origin(SHIPPED, false, true)), coding(SHIPPED, true, null)));
		screen.reveal(MINE);
		button(screen, "edit-skill").doClick();
		assertEquals(false, button(screen, "keep-copy").isEnabled(), "an edit under way is saved or cancelled first");
		assertEquals(false, button(screen, "delete-skill").isEnabled());
		button(screen, "cancel-edit").doClick();
		button(screen, "keep-copy").doClick();
		assertEquals(tau.SkillCopies.of(SHIPPED, after, before), kept.at.get(MINE), "the text is the owner's, and it is marked as seen");
		button(screen, "see-original").doClick();
		assertEquals(SHIPPED, screen.selectedPath());
	}

	/** With no host, the screen only shows: nothing offers a change. */
	@Test
	void withoutAHostNothingIsOffered() {
		SkillsScreen screen = new SkillsScreen();
		screen.setSkills("Scout", List.of("w/skills"), List.of(
			new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Old.", List.of(), List.of(), false)));
		screen.reveal("w/skills/work");
		assertEquals(null, named(screen.page(), "edit-skill", javax.swing.JButton.class));
	}

	/** Choosing something else while an edit is unsaved asks first; staying keeps the editor and the selection. */
	@Test
	void leavingAnUnsavedEditAsksFirst() {
		Kept kept = new Kept();
		kept.at.put("w/skills/work", convex.core.data.Maps.of("name", "work", "description", "Old."));
		SkillsScreen screen = editable(kept);
		List<String> asked = new java.util.ArrayList<>();
		boolean[] leave = { false };
		screen.discard = name -> {
			asked.add(name);
			return leave[0];
		};
		var work = new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Old.", List.of(), List.of(), false);
		var other = new SkillIndex.Skill("other", "w/skills/other", "w/skills", "Other.", List.of(), List.of(), false);
		screen.setSkills("Scout", List.of("w/skills"), List.of(work, other));
		screen.reveal("w/skills/work");
		SkillPage page = screen.page();
		named(page, "edit-skill", javax.swing.JButton.class).doClick();

		screen.reveal("w/skills/other");
		screen.reveal("w/skills/work");
		assertEquals(List.of(), asked, "nothing typed: nothing to ask");
		assertNotSame(page, screen.page());

		page = screen.page();
		named(page, "edit-skill", javax.swing.JButton.class).doClick();
		named(page, "edit-description", javax.swing.JTextArea.class).setText("Typed.");
		screen.reveal("w/skills/other");
		assertEquals(List.of("work"), asked);
		assertSame(page, screen.page(), "staying keeps the editor");
		assertEquals("w/skills/work", screen.selectedPath(), "and the selection");
		assertEquals("Typed.", named(page, "edit-description", javax.swing.JTextArea.class).getText());

		// The skill goes while it is being edited: what was typed is still there to copy.
		screen.setSkills("Scout", List.of("w/skills"), List.of(other));
		assertSame(page, screen.page());

		leave[0] = true;
		screen.reveal("w/skills/other");
		assertEquals("w/skills/other", screen.selectedPath());
		assertEquals("other", screen.page().title());
	}

	/** Cancel after the skills were read again shows the skill as it is now, not as it was when the edit began. */
	@Test
	void cancelShowsTheSkillAsItIsNow() {
		Kept kept = new Kept();
		kept.at.put("w/skills/work", convex.core.data.Maps.of("name", "work", "description", "Old."));
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills"), List.of(
			new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Old.", List.of(), List.of(), false)));
		screen.reveal("w/skills/work");
		SkillPage page = screen.page();
		named(page, "edit-skill", javax.swing.JButton.class).doClick();
		screen.setSkills("Scout", List.of("w/skills"), List.of(
			new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Old.", List.of(), List.of("b/x"), false)));
		assertEquals(0, page.rows().size());
		named(page, "cancel-edit", javax.swing.JButton.class).doClick();
		assertNotSame(page, screen.page());
		assertEquals(1, screen.page().rows().size(), "what it leads to now");
	}

	/** A skill read from a file at each start is changed in the file: the page says where, and offers no edit. */
	@Test
	void aSkillKeptInAFileIsChangedThere() {
		Kept kept = new Kept();
		kept.file = "/home/sam/.tau/skills/work/SKILL.md";
		SkillsScreen screen = editable(kept);
		screen.setSkills("Scout", List.of("w/skills", "v/x"), List.of(
			new SkillIndex.Skill("work", "w/skills/work", "w/skills", "Old.", List.of(), List.of(), false),
			new SkillIndex.Skill("coding", "v/x/coding", "v/x", "Code.", List.of(), List.of(), false)));
		screen.reveal("w/skills/work");
		assertEquals(null, named(screen.page(), "edit-skill", javax.swing.JButton.class));
		assertEquals(true, named(screen.page(), "skill-status", javax.swing.JLabel.class).getText().contains(kept.file));
		screen.reveal("v/x/coding");
		assertEquals("Copy to edit", named(screen.page(), "edit-skill", javax.swing.JButton.class).getText(),
			"one that is not the owner's is still copied");
	}

	/** A copy is opened once the skills read again hold it. */
	@Test
	void aCopyIsOpenedWhenTheSkillsHoldIt() {
		Kept kept = new Kept();
		kept.at.put("v/x/coding", convex.core.data.Maps.of("name", "Coding / style", "description", "Code."));
		SkillsScreen screen = editable(kept);
		var shipped = new SkillIndex.Skill("Coding / style", "v/x/coding", "v/x", "Code.", List.of(), List.of(), false);
		screen.setSkills("Scout", List.of("w/skills", "v/x"), List.of(shipped));
		screen.reveal("v/x/coding");
		named(screen.page(), "edit-skill", javax.swing.JButton.class).doClick();
		assertEquals(List.of("w/skills/coding"), kept.writes, "by the name it is kept under, not the one it shows");
		assertEquals("v/x/coding", screen.selectedPath(), "not there to open yet");
		screen.setSkills("Scout", List.of("w/skills", "v/x"), List.of(
			new SkillIndex.Skill("Coding / style", "w/skills/coding", "w/skills", "Code.", List.of(), List.of(), false),
			new SkillIndex.Skill("Coding / style", "v/x/coding", "v/x", "Code.", List.of(), List.of(), true)));
		assertEquals("w/skills/coding", screen.selectedPath());
		assertEquals("Edit", named(screen.page(), "edit-skill", javax.swing.JButton.class).getText());
	}

	/** A skill's page names the owner's agents that can find it, and follows a change in who can. */
	@Test
	void theAgentsThatCanFindASkillAreNamed() {
		SkillsScreen screen = new SkillsScreen();
		var work = new SkillIndex.Skill("work", "a/work", "a", "Work.", List.of(), List.of(), false);
		screen.setSkills("Tau", List.of("a"), List.of(work), java.util.Map.of(), java.util.Map.of("a/work", List.of(agent("Editor"), agent("Tau"))));
		screen.reveal("a/work");
		SkillPage page = screen.page();
		assertEquals("Editor", named(page, "agent-Editor", javax.swing.JComponent.class).getName().substring(6));
		assertEquals(true, named(page, "agent-Tau", javax.swing.JComponent.class) != null);

		screen.setSkills("Tau", List.of("a"), List.of(work), java.util.Map.of(), java.util.Map.of("a/work", List.of(agent("Tau"))));
		assertNotSame(page, screen.page());
		assertEquals(null, named(screen.page(), "agent-Editor", javax.swing.JComponent.class));
	}
}
