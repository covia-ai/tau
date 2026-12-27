package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.core.lang.RT;
import tau.ClaudeCodeProjects.Project;

/** The owner's changes to the Claude Code projects are kept in config.json, which a restart reads. */
class ClaudeCodeProjectsTest {

	/** Holds Tau's data directory and, beside it, the owner's folders. */
	@TempDir
	Path outside;

	private Path home;
	private Path file;
	private String covia;

	@BeforeEach
	void folders() throws IOException {
		home = Files.createDirectories(outside.resolve("home"));
		file = home.resolve("config.json");
		covia = Files.createDirectories(outside.resolve("covia")).toRealPath().toString();
	}

	/** The projects as the next launch reads them. */
	private ClaudeCodeProjects restarted() throws IOException {
		return AppConfig.load(file).claudeCodeProjects();
	}

	@Test
	void aProjectAddedToAFreshConfigSurvivesARestart() throws Exception {
		assertEquals(Map.of("tau", ClaudeCode.checkoutDir(home)), restarted().standard(), "Tau's own source, from the start");
		ClaudeCodeProjects added = ClaudeCodeProjects.add(file, "covia", covia);
		assertEquals(Path.of(covia), added.standard().get("covia"));
		assertEquals(added, restarted());
		assertTrue(AppConfig.DEFAULT_TEMPLATE.lines().filter(line -> line.strip().startsWith("//"))
			.allMatch(Files.readString(file).lines().toList()::contains), "every comment is still there");

		assertEquals(Set.of("tau"), ClaudeCodeProjects.remove(file, "covia").standard().keySet());
		assertEquals(Set.of("tau"), restarted().standard().keySet());
		assertTrue(Files.isDirectory(Path.of(covia)), "the folder itself stays");
	}

	@Test
	void tausOwnProjectMovesAndGoesAndComesBack() throws Exception {
		Files.writeString(file, "{}");
		assertEquals(Path.of(covia), ClaudeCodeProjects.setDirectory(file, "tau", covia).standard().get("tau"));
		assertEquals(Path.of(covia), restarted().standard().get("tau"));
		ClaudeCodeProjects.remove(file, "tau");
		assertEquals(List.of(), restarted().list());
		ClaudeCodeProjects.add(file, "tau", covia);
		assertEquals(List.of(new Project("tau", covia, true)), restarted().list());
	}

	@Test
	void aDeclaredProjectKeepsItsOptionsWhenItMoves() throws Exception {
		Files.writeString(file, """
			{ venue: { adapters: { claudecode: { command: "claude", projects: {
				plain: "/old", // read only
				site: { path: "/old", options: { permissionMode: "acceptEdits" } },
				tau: "/old"
			} } } } }""");
		ClaudeCodeProjects.setDirectory(file, "plain", covia);
		ClaudeCodeProjects.setDirectory(file, "site", covia);
		ClaudeCodeProjects.remove(file, "tau");
		ClaudeCodeProjects now = restarted();
		assertEquals(List.of(new Project("plain", covia, false), new Project("site", covia, false)), now.list(),
			"removed, a declared tau doesn't uncover the one Tau starts with");
		assertEquals("acceptEdits", RT.getIn(now.declared(), "site", "options", "permissionMode").toString());
		assertEquals("claude", RT.getIn(AppConfig.load(file).venueConfig(), "adapters", "claudecode", "command").toString());
	}

	@Test
	void whatTheOwnerWroteSinceLaunchIsKept() throws Exception {
		Files.writeString(file, "{}");
		ClaudeCodeProjects.add(file, "covia", covia);
		Files.writeString(file, Files.readString(file).replaceFirst("\\{", "{ theme: 'light',"));
		ClaudeCodeProjects.remove(file, "covia");
		assertEquals("light", AppConfig.load(file).theme());
	}

	@Test
	void refusedChangesLeaveTheFileAlone() throws Exception {
		Path notAFolder = Files.writeString(outside.resolve("notes.txt"), "");
		Files.writeString(file, "{ claudeCode: { projects: { covia: '/x' } } }");
		String before = Files.readString(file);
		for (String directory : List.of("", "relative/folder", outside.resolve("missing").toString(), notAFolder.toString(),
			home.toString(), outside.toString(), "/")) {
			assertThrows(IllegalArgumentException.class, () -> ClaudeCodeProjects.add(file, "new", directory), directory);
			assertThrows(IllegalArgumentException.class, () -> ClaudeCodeProjects.setDirectory(file, "covia", directory), directory);
		}
		for (String name : List.of("", "two words", "a.b", "Covia", "tau")) {
			assertThrows(IllegalArgumentException.class, () -> ClaudeCodeProjects.add(file, name, covia), name);
		}
		assertThrows(IllegalArgumentException.class, () -> ClaudeCodeProjects.setDirectory(file, "unknown", covia));
		assertEquals(before, Files.readString(file));
		try (var left = Files.list(home)) {
			assertFalse(left.anyMatch(p -> p.toString().endsWith(".tmp")));
		}
	}

	@Test
	void aMistakeInTheFileCostsThatProjectAlone() {
		try (var quiet = ExpectedLogs.warn(ClaudeCodeProjects.class, "Claude Code: claudeCode.projects")) {
			ClaudeCodeProjects projects = AppConfig.parse(
				"{claudeCode: {projects: {good: '~/x', number: 3, relative: 'x', 'bad name': '/x'}}}", home).claudeCodeProjects();
			assertEquals(Set.of("good", "tau"), projects.standard().keySet());
			assertEquals(Path.of(System.getProperty("user.home"), "x"), projects.standard().get("good"));
		}
	}

	@Test
	void aSuggestedNameIsOneTheAdapterTakes() {
		for (String folder : List.of("covia", "My Site.v2", "...", "日本")) {
			assertNull(ClaudeCodeProjects.nameProblem(ClaudeCodeProjects.suggestName(Path.of("/x", folder))), folder);
		}
	}
}
