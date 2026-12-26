package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ServerSocketChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.vault.Vault;

import tau.ui.onboarding.BringOver;
import tau.ui.onboarding.BringOver.Answer;

/** Bringing {@code ~/.brightside} over: only when asked, only when it is safe, and never at the original's expense. */
class OlderFolderTest {

	@TempDir
	Path account;

	private Path old;
	private Path now;
	private OlderFolder folder;

	@BeforeEach
	void anOlderInstall() throws IOException {
		old = Files.createDirectories(account.resolve(".brightside"));
		now = account.resolve(".tau");
		folder = new OlderFolder(old, now);
		Files.writeString(old.resolve("identity.enc"), "identity");
		Files.writeString(old.resolve("venue.etch"), "store");
		Files.writeString(old.resolve("config.json"), "{ // mine\n chat: {agentId: 'Brightside'}}");
		Files.createDirectories(old.resolve("skills/mine"));
		Files.writeString(old.resolve("skills/mine/SKILL.md"), "skill");
	}

	@Test
	void everythingComesOverAndTheOriginalIsKept() throws IOException {
		Map<String, String> before = files(old);
		assertTrue(folder.waiting());
		OlderFolder.Moved moved = folder.move();

		assertEquals(before, files(now));
		assertEquals(account.resolve(".brightside-before-tau"), moved.original());
		assertEquals(before, files(moved.original()));
		assertNull(moved.aside());
		assertFalse(Files.exists(old), "the old build can't start on it beside this one");
		assertFalse(folder.waiting(), "nothing left to offer");
		assertNoCopyLeft();
	}

	@Test
	void anInstallOfThisBuildIsNeverReplaced() throws IOException {
		Files.createDirectories(now);
		Files.writeString(now.resolve("identity.enc"), "another");
		assertFalse(folder.waiting());
		Files.move(now.resolve("identity.enc"), now.resolve("venue.etch"));
		assertFalse(folder.waiting(), "a store alone is someone's data too");
		Files.delete(now.resolve("venue.etch"));
		assertTrue(folder.waiting(), "a setup never finished is not an install");
	}

	@Test
	void whatIsInTheWayIsSetAside() throws IOException {
		Files.createDirectories(now);
		Files.writeString(now.resolve("config.json"), "a trial");
		Files.createDirectories(account.resolve(".tau-before-move"));
		Files.createDirectories(account.resolve(".brightside-before-tau"));
		OlderFolder.Moved moved = folder.move();
		assertEquals(Map.of("config.json", "a trial"), files(moved.aside()));
		assertEquals(".tau-before-move-2", moved.aside().getFileName().toString());
		assertEquals(".brightside-before-tau-2", moved.original().getFileName().toString());
		assertEquals("identity", Files.readString(now.resolve("identity.enc")));
	}

	@Test
	void aRunningOldBuildStopsIt() throws IOException {
		Map<String, String> before = files(old);
		try (FileChannel store = FileChannel.open(old.resolve("venue.etch"), StandardOpenOption.WRITE); FileLock held = store.lock()) {
			assertNotNull(held);
			assertThrows(OlderFolder.NotNow.class, folder::move);
		}
		assertUntouched(before);
	}

	@Test
	void aStoreKeptElsewhereIsNotShared() throws IOException {
		Files.writeString(old.resolve("config.json"), "{venue: {store: '" + account.resolve("elsewhere.etch").toString().replace("\\", "/") + "'}}");
		Map<String, String> before = files(old);
		assertThrows(OlderFolder.NotNow.class, folder::move);
		assertUntouched(before);
	}

	@Test
	void aCopyThatFailsPartWayLeavesEverythingAsItWas() throws IOException {
		assumeTrue(posix());
		Map<String, String> before = files(old);
		Files.createDirectories(now);
		Files.writeString(now.resolve("config.json"), "a trial");
		// A socket can't be copied, and it comes after files that can.
		try (ServerSocketChannel socket = ServerSocketChannel.open(StandardProtocolFamily.UNIX)) {
			socket.bind(UnixDomainSocketAddress.of(old.resolve("zz")));
			assertThrows(IOException.class, folder::move);
		}
		assertTrue(folder.waiting());
		assertEquals(before, files(old));
		assertEquals(Map.of("config.json", "a trial"), files(now));
		assertNoCopyLeft();
	}

	@Test
	void aCopyAStoppedMoveLeftIsReplaced() throws IOException {
		Path partial = Files.createDirectories(account.resolve(OlderFolder.COPYING).resolve("skills"));
		Files.writeString(partial.resolve("half"), "ha");
		assertTrue(folder.waiting());
		folder.move();
		assertFalse(Files.exists(now.resolve("skills/half")));
	}

	@Test
	void aCopyLeftWithReadOnlyFilesIsReplacedToo() throws IOException {
		Path objects = Files.createDirectories(old.resolve("code/tau/.git/objects"));
		assertTrue(Files.writeString(objects.resolve("ab"), "object").toFile().setReadOnly());
		Path left = Files.createDirectories(account.resolve(OlderFolder.COPYING).resolve("objects"));
		assertTrue(Files.writeString(left.resolve("ab"), "ob").toFile().setReadOnly());
		if (posix()) Files.setPosixFilePermissions(left, PosixFilePermissions.fromString("r-x------"));
		Map<String, String> before = files(old);
		folder.move();
		assertEquals(before, files(now));
		assertNoCopyLeft();
	}

	@Test
	void onlyOneTauMovesItAtATime() throws Exception {
		for (int i = 0; i < 60; i++) Files.writeString(old.resolve("skills/mine/" + i), "skill " + i);
		Map<String, String> before = files(old);
		try (OlderFolder.Hold other = folder.hold()) {
			assertThrows(OlderFolder.NotNow.class, () -> new OlderFolder(old, now).move());
		}
		assertUntouched(before);

		try (ExecutorService two = Executors.newFixedThreadPool(2)) {
			for (int round = 0; round < 40; round++) {
				CyclicBarrier together = new CyclicBarrier(2);
				Callable<OlderFolder.Moved> move = () -> {
					together.await();
					try {
						return new OlderFolder(old, now).move();
					} catch (OlderFolder.NotNow late) {
						return null;
					}
				};
				List<OlderFolder.Moved> moved = new ArrayList<>();
				for (Future<OlderFolder.Moved> f : two.invokeAll(List.of(move, move))) if (f.get() != null) moved.add(f.get());
				assertEquals(1, moved.size(), "one moves it, and the other is told");
				assertEquals(before, files(now), "whole, in round " + round);
				assertNull(moved.get(0).aside());
				Files.move(now, account.resolve("done-" + round));
				Files.move(moved.get(0).original(), old);
			}
		}
	}

	@Test
	void setupNeverReplacesAnIdentityThatAppearedSinceItBegan() throws IOException {
		char[] passphrase = "correct horse".toCharArray();
		String seed = "01".repeat(32);
		try (OlderFolder.Hold moving = folder.hold()) {
			assertThrows(OlderFolder.NotNow.class, () -> Tau.newVault(now, passphrase, seed, null, folder));
		}
		assertFalse(Files.exists(now), "nothing is written while another Tau moves the folder");
		folder.move();
		Map<String, String> moved = files(now);
		assertThrows(OlderFolder.NotNow.class, () -> Tau.newVault(now, passphrase, seed, null, folder));
		assertEquals(moved, files(now));

		Path fresh = Files.createDirectories(account.resolve("fresh"));
		assertEquals(seed, Tau.newVault(fresh, passphrase, seed, null, folder).seedHex());
	}

	@Test
	void setupTriedAgainKeepsThePassphraseChosenLast() throws IOException {
		Path fresh = Files.createDirectories(account.resolve("fresh"));
		String seed = "01".repeat(32);
		Tau.newVault(fresh, "the first one".toCharArray(), seed, null, folder); // and then the venue failed to start
		byte[] ours = Files.readAllBytes(fresh.resolve(Vault.IDENTITY_FILE));
		Tau.newVault(fresh, "the second one".toCharArray(), seed, ours, folder);

		assertEquals(seed, Vault.open(fresh, "the second one".toCharArray()).seedHex());
		assertThrows(Vault.WrongPassphrase.class, () -> Vault.open(fresh, "the first one".toCharArray()).seedHex());
		assertThrows(OlderFolder.NotNow.class, () -> Tau.newVault(fresh, "a third one".toCharArray(), seed, ours, folder),
			"what is there is no longer what it wrote");
	}

	@Test
	void anOfferAnotherTauHasTakenUpIsNotRepeated() throws IOException {
		Told told = new Told(Answer.BRING) {
			@Override
			public Answer ask(OlderFolder folder, String problem) {
				try {
					new OlderFolder(old, now).move();
				} catch (IOException e) {
					throw new AssertionError(e);
				}
				return super.ask(folder, problem);
			}
		};
		assertTrue(BringOver.offer(folder, told), "on to unlock, with the data in place");
		assertEquals(1, told.problems.size());
		assertNull(told.moved);
	}

	@Test
	void linksAndPermissionsComeOverAsTheyAre() throws IOException {
		assumeTrue(posix());
		Path outside = Files.createDirectories(account.resolve("project"));
		Files.writeString(outside.resolve("mine"), "mine");
		Files.createSymbolicLink(old.resolve("link"), outside);
		Files.setPosixFilePermissions(old, PosixFilePermissions.fromString("rwx------"));
		Files.setPosixFilePermissions(old.resolve("identity.enc"), PosixFilePermissions.fromString("rw-------"));
		folder.move();
		assertEquals(outside, Files.readSymbolicLink(now.resolve("link")));
		assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(now)));
		assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(now.resolve("identity.enc"))));
		assertEquals("mine", Files.readString(outside.resolve("mine")));
	}

	@Test
	void pathsIntoTheOldFolderFollowIt() {
		Path o = Path.of("/home/ada/.brightside"), n = Path.of("/home/ada/.tau");
		assertEquals("{a: '/home/ada/.tau/files', b: '~/.tau', c: \"/home/ada/.tau\"}",
			OlderFolder.renamePaths("{a: '/home/ada/.brightside/files', b: '~/.brightside', c: \"/home/ada/.brightside\"}", o, n));
		String others = "/home/ada/.brightside-old /home/bob/.brightside brightside /home/ada/.brightside.bak";
		assertEquals(others, OlderFolder.renamePaths(others, o, n));
	}

	@Test
	void nothingMovesUntilTheOwnerSaysSo() throws IOException {
		Map<String, String> before = files(old);
		assertFalse(BringOver.offer(folder, new Told(Answer.QUIT)));
		assertUntouched(before);
		assertTrue(BringOver.offer(folder, new Told(Answer.FRESH)));
		assertUntouched(before);

		Told told = new Told(Answer.BRING);
		assertTrue(BringOver.offer(folder, told));
		assertNotNull(told.moved);
		assertEquals(before, files(now));
	}

	@Test
	void aMoveThatCannotGoAheadSaysWhyAndAsksAgain() throws IOException {
		Files.writeString(old.resolve("config.json"), "{venue: {store: '/elsewhere/venue.etch'}}");
		Told told = new Told(Answer.BRING, Answer.QUIT);
		assertFalse(BringOver.offer(folder, told));
		assertNull(told.problems.get(0));
		assertNotNull(told.problems.get(1));
		assertNull(told.moved);
	}

	/** An owner who gives these answers in turn. */
	private static class Told implements BringOver.Owner {
		private final List<Answer> answers;
		final List<String> problems = new ArrayList<>();
		OlderFolder.Moved moved;

		Told(Answer... answers) {
			this.answers = new ArrayList<>(List.of(answers));
		}

		@Override
		public Answer ask(OlderFolder folder, String problem) {
			problems.add(problem);
			return answers.remove(0);
		}

		@Override
		public OlderFolder.Moved during(OlderFolder folder, BringOver.Work work) throws IOException {
			return work.run();
		}

		@Override
		public void done(OlderFolder folder, OlderFolder.Moved moved) {
			this.moved = moved;
		}
	}

	private void assertUntouched(Map<String, String> before) throws IOException {
		assertEquals(before, files(old));
		assertFalse(Files.exists(now));
		assertTrue(folder.waiting(), "the offer stands");
		assertNoCopyLeft();
	}

	private void assertNoCopyLeft() {
		assertFalse(Files.exists(account.resolve(OlderFolder.COPYING)));
	}

	private boolean posix() {
		return account.getFileSystem().supportedFileAttributeViews().contains("posix");
	}

	private static Map<String, String> files(Path folder) throws IOException {
		Map<String, String> out = new TreeMap<>();
		try (var paths = Files.walk(folder)) {
			for (Path p : paths.filter(Files::isRegularFile).toList()) out.put(folder.relativize(p).toString().replace('\\', '/'), Files.readString(p));
		}
		return out;
	}
}
