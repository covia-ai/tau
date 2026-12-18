package tau.soak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ch.qos.logback.classic.Level;
import covia.venue.VenueState;
import tau.soak.SoakLog.Entry;
import tau.soak.SoakLog.Sample;

/** The in-process recorder: what one sample holds, what it keeps from the log, and its start and stop lines. */
class SoakRecorderTest {

	@TempDir
	Path home;
	private final AtomicLong clock = new AtomicLong(Instant.parse("2026-12-17T23:58:30Z").toEpochMilli());

	/** A port nothing answers on: bound, then closed. */
	private static int closedPort() throws IOException {
		try (ServerSocket s = new ServerSocket(0)) {
			return s.getLocalPort();
		}
	}

	/** An event queue that never runs what it is given: the event thread is stuck. */
	private SoakRecorder recorder() throws IOException {
		return SoakRecorder.open(home, closedPort(), clock::get, task -> { });
	}

	@Test
	void openingWritesAStartLineAndClosingAStopLine() throws IOException {
		try (SoakRecorder r = recorder()) {
			List<Entry> events = SoakLog.open(home).events();
			assertEquals(SoakLog.START, events.get(0).kind());
			assertEquals(ProcessHandle.current().pid(), events.get(0).pid());
		}
		List<Entry> events = SoakLog.open(home).events();
		assertEquals(SoakLog.STOP, events.get(events.size() - 1).kind());
	}

	@Test
	void aSampleHoldsHeapThreadsStoreAndWhetherTheVenueAnswers() throws IOException {
		Files.write(home.resolve("venue.etch"), new byte[3000]);
		Files.write(home.resolve("venue.etch.unclean-20261201-000000"), new byte[500]);
		Files.write(home.resolve("other.bin"), new byte[9000]);
		try (SoakRecorder r = recorder()) {
			r.sample();
			Sample s = SoakLog.open(home).samples().get(0);
			assertEquals(ProcessHandle.current().pid(), s.pid());
			assertTrue(s.heapUsed() > 0 && s.heapMax() >= s.heapUsed(), s.toString());
			assertTrue(s.threads() > 0);
			assertEquals(3500, s.store(), "every venue.etch file, and nothing else");
			assertFalse(s.venue(), "nothing answers on the port");
		}
	}

	@Test
	void aStuckEventThreadIsRecordedAsAFreezeWithItsStack() throws IOException {
		try (SoakRecorder r = recorder()) {
			for (int i = 0; i < 12; i++) {
				r.watchTick();
				clock.addAndGet(250);
			}
			List<Entry> events = SoakLog.open(home).events();
			assertEquals(1, events.stream().filter(e -> e.kind().equals(SoakLog.FREEZE)).count(), events.toString());
			try (Stream<Path> files = Files.list(home.resolve(SoakLog.FOLDER))) {
				assertTrue(files.anyMatch(p -> p.getFileName().toString().startsWith("freeze-")));
			}
		}
	}

	@Test
	void aSampleAfterMidnightSummarisesTheDayBefore() throws IOException {
		try (SoakRecorder r = recorder()) {
			r.sample();
			clock.addAndGet(120_000); // 00:00:30 the next day
			r.sample();
			assertTrue(Files.exists(home.resolve(SoakLog.FOLDER).resolve("day-2026-12-17.txt")));
		}
	}

	@Test
	void aFreezeSoonAfterAWakeSaysSo() throws IOException {
		try (SoakRecorder r = recorder()) {
			r.watchTick();
			clock.addAndGet(600_000); // asleep for ten minutes
			for (int i = 0; i < 12; i++) {
				r.watchTick();
				clock.addAndGet(250);
			}
			Entry freeze = SoakLog.open(home).events().stream().filter(e -> e.kind().equals(SoakLog.FREEZE))
				.findFirst().orElseThrow();
			assertTrue(freeze.detail().contains(SoakRecorder.AFTER_WAKE), freeze.detail());
		}
	}

	@Test
	void startingTapsTheLog() throws IOException {
		SoakRecorder r = SoakRecorder.start(home, closedPort());
		try {
			String mark = "soak tap check " + System.nanoTime();
			org.slf4j.LoggerFactory.getLogger("tau.soak.TapCheck").error(mark);
			assertTrue(SoakLog.open(home).events().stream().anyMatch(e -> e.kind().equals(SoakLog.ERROR)
				&& e.detail().equals("tau.soak.TapCheck: " + mark)), "the running app's log reaches the soak");
		} finally {
			r.close();
		}
		assertEquals(SoakLog.STOP, SoakLog.open(home).events().getLast().kind());
	}

	/** The app exits while a sample waits for the venue's answer, which then comes. */
	@Test
	void nothingIsWrittenAfterTheStopLine() throws IOException {
		SoakRecorder[] r = new SoakRecorder[1];
		r[0] = SoakRecorder.open(home, 0, clock::get, task -> { }, () -> {
			r[0].close();
			return SoakLog.UP;
		});
		r[0].sample();
		r[0].note(Level.ERROR, "tau.Example", "Something broke");
		assertEquals(List.of(), SoakLog.open(home).samples());
		assertEquals(SoakLog.STOP, SoakLog.open(home).events().getLast().kind());
	}

	@Test
	void aSampleCountsTheCpuUsedAndWhyTheVenueWasSilent() throws IOException {
		try (SoakRecorder r = recorder()) {
			r.sample();
			Sample s = SoakLog.open(home).samples().get(0);
			assertTrue(s.cpuMillis() >= 0, "this JVM reports its CPU time: " + s);
			assertEquals(SoakLog.REFUSED, s.venueState(), "nothing listens on the port");
		}
	}

	@Test
	void aVenueThatFallsSilentLeavesEveryThreadsStackOnce() throws IOException {
		java.util.ArrayDeque<String> answers = new java.util.ArrayDeque<>(
			List.of(SoakLog.UP, SoakLog.TIMEOUT, SoakLog.TIMEOUT, SoakLog.TIMEOUT, SoakLog.UP));
		try (SoakRecorder r = SoakRecorder.open(home, 0, clock::get, task -> { }, answers::poll)) {
			for (int i = 0; i < 5; i++) {
				r.sample();
				clock.addAndGet(60_000);
			}
			List<Entry> events = SoakLog.open(home).events();
			List<String> kinds = events.stream().map(Entry::kind).toList();
			assertEquals(1, kinds.stream().filter(SoakLog.SILENT::equals).count(), kinds.toString());
			assertEquals(1, kinds.stream().filter(SoakLog.ANSWERING::equals).count(), kinds.toString());
			try (Stream<Path> files = Files.list(home.resolve(SoakLog.FOLDER))) {
				assertEquals(1, files.filter(p -> p.getFileName().toString().startsWith("venue-silent-")).count());
			}
		}
	}

	@Test
	void aVenueSilentBeforeItEverAnsweredLeavesNoStack() throws IOException {
		java.util.ArrayDeque<String> answers = new java.util.ArrayDeque<>(
			List.of(SoakLog.REFUSED, SoakLog.REFUSED, SoakLog.REFUSED, SoakLog.UP));
		try (SoakRecorder r = SoakRecorder.open(home, 0, clock::get, task -> { }, answers::poll)) {
			for (int i = 0; i < 4; i++) r.sample();
			assertFalse(SoakLog.open(home).events().stream().anyMatch(e -> e.kind().equals(SoakLog.SILENT)),
				"setup or unlock was still waiting for the owner");
		}
	}

	@Test
	void theLogIsReadForErrorsRepairsAndForks() {
		assertEquals(SoakLog.ERROR, SoakRecorder.classify(Level.ERROR, "anything at all"));
		assertNull(SoakRecorder.classify(Level.WARN, "a warning of no interest"));
		assertNull(SoakRecorder.classify(Level.INFO, "Configuration loaded"));
		assertEquals(SoakLog.REPAIR,
			SoakRecorder.classify(Level.WARN, "The store was not closed cleanly; repairing it before launch"));
		String fork = String.format(VenueState.FORKED, "0xabc", 2L, "0xdef", 3L);
		assertEquals(SoakLog.FORK, SoakRecorder.classify(Level.ERROR, fork), "Covia's own wording: " + fork);
	}

	@Test
	void anErrorReachesTheEventsWithItsLogger() throws IOException {
		try (SoakRecorder r = recorder()) {
			r.note(Level.ERROR, "tau.Example", "Something broke\n\tat a stack line");
			Entry e = SoakLog.open(home).events().stream().filter(x -> x.kind().equals(SoakLog.ERROR)).findFirst().orElseThrow();
			assertEquals("tau.Example: Something broke", e.detail());
		}
	}
}
