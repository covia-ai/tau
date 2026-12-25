package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A process {@link WindowsProcess} starts gets exactly the arguments it was
 * given, and was started outside this process's job: from a Claude session,
 * whose job forbids breaking away, through WMI. Run from the desktop, a child
 * WMI starts joins the desktop's own job, which this process is also in, so
 * where it lands is not asserted here.
 * Starts one short-lived Java process; Windows only. Reading a helper's
 * answer within its time is checked on every platform.
 */
class WindowsProcessTest {

	/**
	 * The child: writes its arguments after the first, one per line, to the file
	 * the first names, then waits (a minute at most) for a file beside it named
	 * {@code release}, which the test makes once it holds the child, so the
	 * child is still running when it is opened, however slow WMI is to answer.
	 */
	public static void main(String[] args) throws Exception {
		Path out = Path.of(args[0]);
		Files.write(out, List.of(args).subList(1, args.length), StandardCharsets.UTF_8);
		Path release = out.resolveSibling(RELEASE);
		for (int i = 0; i < 600 && !Files.exists(release); i++) Thread.sleep(100);
	}

	private static final String RELEASE = "release";

	@Test
	void theChildGetsItsArgumentsAndLeavesTheJob(@TempDir Path dir) throws Exception {
		assumeTrue(WindowsProcess.isWindows(), "Windows only");
		List<String> args = List.of("plain", "two words", "", "quote\"inside", "trailing\\", "dir with space\\",
			"back\\slashes", "tab\there", "\\\"", "ünïcødé");
		Path out = dir.resolve("args with space.txt");
		List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString(),
			"-cp", System.getProperty("java.class.path"), WindowsProcessTest.class.getName(), out.toString()));
		command.addAll(args);

		WindowsProcess child = WindowsProcess.start(command);
		Files.createFile(dir.resolve(RELEASE));
		assertTrue(child.brokeAway(), "started outside this process's job: by breaking away, or else through WMI");
		assertTrue(child.waitFor(90, TimeUnit.SECONDS), "it finished");
		assertFalse(child.isAlive());
		assertEquals(0, child.exitValue());
		assertEquals(args, Files.readAllLines(out, StandardCharsets.UTF_8));
	}

	/** A helper that hangs, or prints without end, is stopped in time: on any platform, with no process. */
	@Test
	void aHelperThatNeverFinishesIsStoppedInTime() throws Exception {
		for (boolean endless : List.of(false, true)) {
			java.util.concurrent.CountDownLatch closed = new java.util.concurrent.CountDownLatch(1);
			java.util.concurrent.atomic.AtomicBoolean stopped = new java.util.concurrent.atomic.AtomicBoolean();
			java.io.InputStream out = new java.io.InputStream() {
				@Override
				public int read() throws java.io.IOException {
					if (endless) return 'x';
					try {
						closed.await();
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
					throw new java.io.IOException("closed");
				}

				@Override
				public void close() {
					closed.countDown();
				}
			};
			Throwable t = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
				try {
					WindowsProcess.answer(out, 1000, java.time.Duration.ofMillis(300), () -> stopped.set(Thread.currentThread().isVirtual()));
					return null;
				} catch (Throwable e) {
					return e;
				}
			}, work -> Thread.ofVirtual().start(work)).get(5, TimeUnit.SECONDS);
			assertTrue(t instanceof java.io.IOException, "endless " + endless + ": " + t);
			assertTrue(stopped.get(), "endless " + endless + ": the helper is stopped, by a thread that is not the common pool's");
		}
	}
}
