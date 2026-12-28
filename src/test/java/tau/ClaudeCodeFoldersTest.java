package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/**
 * The folders the owner chooses for Claude Code: kept across launches, and
 * never one that would show a job Tau's settings or data, whatever links lead
 * there. Each test has a data folder of its own, so the tests run side by side.
 */
@Execution(ExecutionMode.CONCURRENT)
class ClaudeCodeFoldersTest {

	private static final Set<String> NONE_DECLARED = Set.of();

	@TempDir Path root;

	private Path home;
	private Path work;
	private ClaudeCodeFolders folders;

	@BeforeEach
	void layOut() throws IOException {
		home = Files.createDirectories(root.resolve("user/data"));
		Files.createDirectories(home.resolve("code/tau"));
		Files.createDirectories(home.resolve("files"));
		work = Files.createDirectories(root.resolve("user/work/covia"));
		folders = new ClaudeCodeFolders(home, home.resolve("venue.etch"));
	}

	@Test
	void aChosenFolderIsKeptAcrossLaunchesUntilRemoved() throws Exception {
		Path tau = Files.createDirectories(root.resolve("user/work/tau"));
		assertNull(folders.save("covia", work, NONE_DECLARED));
		assertNull(folders.save("tau", tau, NONE_DECLARED));

		ClaudeCodeFolders relaunched = new ClaudeCodeFolders(home, home.resolve("venue.etch"));
		assertEquals(Map.of("covia", work.toRealPath(), "tau", tau.toRealPath()), relaunched.saved());
		assertEquals(relaunched.saved(), relaunched.usable());

		Path moved = Files.createDirectories(root.resolve("user/work/covia-2"));
		assertNull(relaunched.save("covia", moved, NONE_DECLARED), "choosing again changes the folder");
		assertEquals(moved.toRealPath(), relaunched.saved().get("covia"));

		relaunched.remove("covia");
		assertEquals(Set.of("tau"), folders.saved().keySet());
		assertTrue(Files.isDirectory(moved), "removing forgets the folder and deletes nothing");
		relaunched.remove("covia");
		assertEquals(Set.of("tau"), folders.saved().keySet(), "removing twice changes nothing");
	}

	@Test
	void aFolderThatShowsTausSettingsOrDataIsRefused() throws Exception {
		assertNull(folders.folderProblem(work), "an ordinary folder");
		assertNull(folders.folderProblem(home.resolve("code/tau")), "a checkout under the data folder");
		assertNull(folders.folderProblem(home.resolve("code")));

		assertNotNull(folders.folderProblem(home), "the data folder holds config.json and the store");
		assertNotNull(folders.folderProblem(home.resolve("files")), "inside the data folder, outside the checkouts");
		assertNotNull(folders.folderProblem(root.resolve("user")), "a folder that holds the data folder");
		assertNotNull(folders.folderProblem(root), "however far up");
		assertNotNull(folders.folderProblem(root.resolve("user/nowhere")), "a folder that is not there");
		assertNotNull(folders.folderProblem(Files.writeString(root.resolve("user/work/notes.txt"), "a file")));

		assertNotNull(folders.save("data", home, NONE_DECLARED));
		assertTrue(folders.saved().isEmpty(), "a refused folder is not kept");
	}

	@Test
	void aStoreKeptOutsideTheDataFolderIsGuardedToo() throws Exception {
		Path vault = Files.createDirectories(root.resolve("user/vault"));
		ClaudeCodeFolders elsewhere = new ClaudeCodeFolders(home, vault.resolve("venue.etch"));
		assertNotNull(elsewhere.folderProblem(vault), "the folder holding the store, not yet written");
		assertNull(folders.folderProblem(vault), "the same folder when the store is not in it");
		assertNull(elsewhere.folderProblem(work));
		assertNull(new ClaudeCodeFolders(home, null).folderProblem(vault), "no store on disk to guard");
	}

	@Test
	void aLinkIsJudgedByWhereItLeads() throws Exception {
		Path toData = link(root.resolve("user/work/innocent"), home);
		Path toParent = link(root.resolve("user/work/upwards"), root.resolve("user"));
		Path toWork = link(root.resolve("user/work/alias"), work);
		assertNotNull(folders.folderProblem(toData), "a link to the data folder");
		assertNotNull(folders.folderProblem(toParent), "a link to a folder holding it");
		assertNotNull(folders.folderProblem(toData.resolve("files")), "a path through such a link");

		assertNull(folders.save("covia", toWork, NONE_DECLARED));
		assertEquals(work.toRealPath(), folders.saved().get("covia"), "kept as the folder itself, so a link moved later changes nothing");
	}

	@Test
	void aDataFolderReachedThroughALinkIsStillGuarded() throws Exception {
		Path alias = link(root.resolve("alias"), home);
		ClaudeCodeFolders throughLink = new ClaudeCodeFolders(alias, alias.resolve("venue.etch"));
		assertNotNull(throughLink.folderProblem(home));
		assertNotNull(throughLink.folderProblem(root.resolve("user")));
		assertNull(throughLink.folderProblem(home.resolve("code/tau")));
	}

	@Test
	void aFolderHoldingASettingsFileTheDataFolderLinksToIsRefused() throws Exception {
		Path dotfiles = Files.createDirectories(root.resolve("user/dotfiles/tau"));
		Path unlinked = Files.createDirectories(root.resolve("user/dotfiles/other"));
		assertNull(folders.folderProblem(dotfiles), "an ordinary folder until a settings file is kept there");

		link(home.resolve("config.json"), Files.writeString(dotfiles.resolve("config.json"), "{}"));
		assertNotNull(folders.folderProblem(dotfiles), "the folder config.json really is in");
		assertNotNull(folders.folderProblem(root.resolve("user/dotfiles")), "and one that holds it");
		assertNull(folders.folderProblem(unlinked), "a folder beside it");
		assertNull(folders.folderProblem(work));

		Files.delete(home.resolve("config.json"));
		assertNull(folders.folderProblem(dotfiles), "the link alone made the difference");
		link(home.resolve("mine.json"), dotfiles.resolve("config.json"));
		assertNotNull(folders.folderProblem(dotfiles), "a settings file under any name");
	}

	@Test
	void aSavedFolderIsCheckedAgainEachTimeItIsApplied() throws Exception {
		Path other = Files.createDirectories(root.resolve("user/work/other"));
		assertNull(folders.save("covia", work, NONE_DECLARED));
		assertNull(folders.save("other", other, NONE_DECLARED));

		try (var expected = ExpectedLogs.warn(ClaudeCodeFolders.class, "Claude Code: leaving out the folder for covia")) {
			Files.delete(work);
			assertEquals(Set.of("other"), folders.usable().keySet(), "a folder that has gone is left out");
			link(work, home);
			assertEquals(Set.of("other"), folders.usable().keySet(), "and so is one that now leads to the data folder");
		}
		assertEquals(Set.of("covia", "other"), folders.saved().keySet(), "it stays saved for the owner to change or remove");
	}

	@Test
	void addingNeverReplacesAProject() throws Exception {
		Path other = Files.createDirectories(root.resolve("user/work/other"));
		assertNull(folders.add("covia", work, NONE_DECLARED));
		assertNotNull(folders.add("covia", other, NONE_DECLARED));
		assertNotNull(folders.add(ClaudeCode.PROJECT, other, NONE_DECLARED), "Tau's own project is always there");
		assertEquals(Map.of("covia", work.toRealPath()), folders.saved());
		assertNull(folders.savedProblem("covia"));
		assertNull(folders.savedProblem("never-chosen"));
		assertFalse(folders.chose("never-chosen"));
		Files.delete(work);
		assertNotNull(folders.savedProblem("covia"));
		assertTrue(folders.chose("covia"), "still the owner's choice, though it has gone");
		Files.writeString(home.resolve(ClaudeCodeFolders.FILE), "{");
		assertTrue(folders.chose(ClaudeCode.PROJECT));
		assertNotNull(folders.savedProblem(ClaudeCode.PROJECT), "it may have held any project");
	}

	@Test
	void aNameMustBePlainAndNotOneConfigJsonDeclares() throws Exception {
		assertNotNull(folders.problem("", work, NONE_DECLARED));
		assertNotNull(folders.problem("../up", work, NONE_DECLARED));
		assertNotNull(folders.problem("site", work, Set.of("site")), "config.json's project stays as written");
		assertNull(folders.problem("site", work, Set.of("notes")));
		assertNotNull(folders.save("site", work, Set.of("site")));
		assertTrue(folders.saved().isEmpty());
	}

	@Test
	void aFileThatIsNotFoldersByNameGivesNoFolders() throws Exception {
		for (String text : new String[] { "[]", "{", "{\"covia\": 3}", "{\"../up\": \"/tmp\"}",
			"{\"covia\": {\"path\": \"/tmp\", \"options\": {\"permissionMode\": \"bypassPermissions\"}}}" }) {
			Files.writeString(home.resolve(ClaudeCodeFolders.FILE), text);
			assertThrows(IOException.class, folders::saved, text);
			try (var expected = ExpectedLogs.warn(ClaudeCodeFolders.class, "Claude Code: could not read")) {
				assertTrue(folders.usable().isEmpty(), "nothing unchecked reaches Claude Code: " + text);
			}
		}
		assertFalse(Files.readString(home.resolve(ClaudeCodeFolders.FILE)).isEmpty(), "the file is left for the owner to mend");
	}

	@Test
	void aFolderThatDoesNotAnswerIsAProblemAndIsLookedAtOnce() throws Exception {
		var of = new ClaudeCodeFolders.Check.Of(home, null, Path.of("/a/drive/that/went"));
		var looks = new java.util.concurrent.atomic.AtomicInteger();
		var answers = new java.util.concurrent.CountDownLatch(1);
		java.util.function.Supplier<String> find = () -> {
			looks.incrementAndGet();
			try {
				answers.await();
			} catch (InterruptedException e) {
				throw new IllegalStateException(e);
			}
			return null;
		};
		var first = ClaudeCodeFolders.check(of, find, 0);
		var applied = new java.util.concurrent.CountDownLatch(1);
		first.whenUsable(applied::countDown);
		first.whenUsable(() -> fail("one follow-up, however many changes wait"));
		assertEquals(ClaudeCodeFolders.NOT_ANSWERING, first.answer());
		assertSame(first, ClaudeCodeFolders.check(of, find, 0), "no second thread while the first is held");
		answers.countDown();
		assertNull(first.found().get());
		assertNull(first.answer(), "it can be used once it has answered");
		applied.await();
		assertEquals(1, looks.get());

		var again = ClaudeCodeFolders.check(of, () -> "gone", 60_000);
		assertNotSame(first, again, "an answered folder is looked at again");
		assertEquals("gone", again.answer());
	}

	/** A link at {@code at} to {@code target}; the test is skipped where this computer does not allow making one. */
	private static Path link(Path at, Path target) {
		try {
			return Files.createSymbolicLink(at, target);
		} catch (IOException | UnsupportedOperationException e) {
			assumeTrue(false, "no symbolic links here: " + e);
			return null;
		}
	}
}
