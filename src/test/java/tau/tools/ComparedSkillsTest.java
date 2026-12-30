package tau.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.util.JSON;
import tau.tools.ComparedSkills.Finding;

/**
 * The parts of {@link ComparedSkills} that need no venue: what it keeps of a
 * skill, what counts as a change, and that the kept copies in the repository
 * are those of the watched skills. Whether Covia's skills are still as kept
 * is the check's own question, asked on a release under test and by hand,
 * never here.
 */
class ComparedSkillsTest {

	private static final String SKILL = """
		{"name": "a2a", "description": "Talk to agents elsewhere.",
		 "content": {"contentType": "text/markdown", "inline": "## A2A\\nImport it once.\\n\\nThen send.\\n"},
		 "skill": {"tools": ["v/ops/a2a/send", "v/ops/a2a/cancel"], "skillsets": ["v/skills/building"]}}
		""";

	@Test
	void whatIsKeptIsWhatAnAssistantGets() {
		assertEquals("""
			Covia's skill at v/skills/grid/a2a

			description: Talk to agents elsewhere.
			tools:
			- v/ops/a2a/send
			- v/ops/a2a/cancel
			skillsets:
			- v/skills/building

			## A2A
			Import it once.

			Then send.
			""", ComparedSkills.text("v/skills/grid/a2a", JSON.parse(SKILL)));
	}

	@Test
	void wrappingIsNotAChangeAndAWordIs() {
		assertTrue(ComparedSkills.same("Import it once,\nthen send.\n", "Import it  once, then send."));
		assertFalse(ComparedSkills.same("Import it once, then send.", "Import it twice, then send."));
		assertEquals(List.of("a [-b-]{+x y+} c"), ComparedSkills.changes("a\nb\nc\n", "a\nx\ny\nc\n"));
		// Each place on a line of its own, with up to six words of what Covia has now on either side.
		assertEquals(List.of("{+zero+} one two three four five six …", "… three four five six seven eight [-nine-] ten eleven",
			"… four five six seven eight ten {+eleven+}"),
			ComparedSkills.changes("one two three four five six seven eight nine ten", "zero one two three four five six seven eight ten eleven"));
		assertEquals(List.of(), ComparedSkills.changes("a\nb\n", "a b"));
		assertEquals(List.of("{+a b+}"), ComparedSkills.changes("", "a b"), "an empty copy has no words");
		assertEquals(List.of("[-a b-]"), ComparedSkills.changes("a b", "\n"));
	}

	@Test
	void aSkillIsReportedWhenItChangedWentOrWasNeverKept(@TempDir Path kept) throws IOException {
		Map<String, ACell> covias = new HashMap<>();
		for (String address : ComparedSkills.WATCHED.keySet()) covias.put(address, JSON.parse(SKILL));
		assertEquals(ComparedSkills.WATCHED.size(), ComparedSkills.check(kept, covias::get).size(), "nothing is kept yet");
		assertEquals(List.copyOf(ComparedSkills.WATCHED.keySet()), ComparedSkills.record(kept, covias::get));
		assertEquals(List.of(), ComparedSkills.check(kept, covias::get));
		assertEquals(List.of(), ComparedSkills.record(kept, covias::get), "keeping again writes nothing");

		covias.put("v/skills/grid/a2a", JSON.parse(SKILL.replace("Then send.", "Then send, and wait.")));
		covias.remove("v/skills/agents/hitl");
		List<Finding> findings = ComparedSkills.check(kept, covias::get);
		assertEquals(List.of("v/skills/agents/hitl", "v/skills/grid/a2a"), findings.stream().map(Finding::address).toList());
		assertEquals(List.of("… ## A2A Import it once. Then [-send.-]{+send, and wait.+}"), findings.get(1).places());
		String report = ComparedSkills.report(findings);
		assertTrue(report.contains("2 of " + ComparedSkills.WATCHED.size()), report);
		assertTrue(report.contains("v/skills/grid/a2a has changed. Tau's a2a was written against it."), report);
		assertTrue(report.contains("--record"), "the report says how to keep the new text: " + report);

		// Keeping leaves a skill that has gone as it was kept, so the check still reports it.
		assertEquals(List.of("v/skills/grid/a2a"), ComparedSkills.record(kept, covias::get));
		assertEquals(List.of("v/skills/agents/hitl"), ComparedSkills.check(kept, covias::get).stream().map(Finding::address).toList());
	}

	@Test
	void theRepositoryKeepsACopyOfEachWatchedSkillAndNoOther() throws IOException {
		Set<String> expected = new TreeSet<>();
		for (String address : ComparedSkills.WATCHED.keySet()) {
			Path file = ComparedSkills.file(ComparedSkills.KEPT, address);
			expected.add(ComparedSkills.KEPT.relativize(file).toString().replace('\\', '/'));
			assertTrue(Files.exists(file), address + " is watched and has no kept copy. Compare Tau's skill with it, then keep it "
				+ "with ComparedSkills --record");
			assertTrue(Files.readString(file).startsWith("Covia's skill at " + address + "\n"), file + " is the copy of another skill");
		}
		Set<String> found = new TreeSet<>();
		try (Stream<Path> files = Files.walk(ComparedSkills.KEPT)) {
			files.filter(Files::isRegularFile).forEach(f -> found.add(ComparedSkills.KEPT.relativize(f).toString().replace('\\', '/')));
		}
		assertEquals(expected, found, "a kept copy of a skill that is no longer watched is deleted");
	}
}
