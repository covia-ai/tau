package tau.soak;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.soak.SoakLog.Entry;
import tau.soak.SoakLog.Sample;
import tau.soak.SoakReport.Verdict;

/** The final report judged against the bar: 0 freezes, 0 store repairs, the process alive, 7 days covered. */
class SoakReportTest {

	private static final Instant START = Instant.parse("2026-12-17T09:00:00Z");
	private static final long PID = 4242;

	@TempDir
	Path home;
	private SoakLog log;

	@BeforeEach
	void open() throws IOException {
		log = SoakLog.open(home);
	}

	/** A quiet run: started, then one sample a minute for {@code length}. */
	private Instant quietRun(long pid, Instant from, Duration length) throws IOException {
		log.event(new Entry(from, pid, SoakLog.START, "Tau test"));
		Instant t = from;
		List<Sample> rows = new ArrayList<>();
		for (long m = 1; m <= length.toMinutes(); m++) {
			t = from.plusSeconds(60 * m);
			rows.add(new Sample(t, pid, 80_000_000 + (m % 7) * 1_000_000, 1_000_000_000, 300_000_000, 60, 3_000_000, true, 3));
		}
		log.samples(rows);
		return t;
	}

	/**
	 * The end of a soak as the run sheet asks: Tau quit, then opened again on
	 * the same folder until its venue answered. Returns the last sample's time.
	 */
	private Instant quitAndReopen(Instant last, boolean repaired) throws IOException {
		log.event(new Entry(last.plusSeconds(10), PID, SoakLog.STOP, ""));
		log.event(new Entry(last.plusSeconds(60), PID + 9, SoakLog.START, "Tau test"));
		if (repaired) log.event(new Entry(last.plusSeconds(61), PID + 9, SoakLog.REPAIR, "repairing"));
		Instant up = last.plusSeconds(120);
		log.sample(new Sample(up, PID + 9, 1, 1, 1, 60, 1, true, 1));
		return up;
	}

	private SoakReport report(Instant now, boolean alive) {
		return SoakReport.build(home, now, pid -> alive);
	}

	@Test
	void sevenQuietDaysThenACleanQuitPass() throws IOException {
		Instant last = quitAndReopen(quietRun(PID, START, Duration.ofDays(7)), false);
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(Verdict.PASS, r.verdict(), r.text());
		assertEquals(1, r.closesConfirmed());
		assertEquals(0, r.freezes());
		assertEquals(0, r.repairs());
	}

	@Test
	void sevenDaysWithoutAQuitAndReopenAreNotYetAPass() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(Verdict.INCOMPLETE, r.verdict(), "a clean close on quit is part of the bar: " + r.text());
		assertEquals(0, r.closesConfirmed());
	}

	@Test
	void aReopenThatHadToRepairTheStoreFails() throws IOException {
		Instant last = quitAndReopen(quietRun(PID, START, Duration.ofDays(7)), true);
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(Verdict.FAIL, r.verdict());
		assertEquals(0, r.closesConfirmed(), "the quit left the store unclean");
	}

	@Test
	void aReopenWhoseRepairOnlyItsKeptFileShowsIsNoCleanClose() throws IOException {
		Instant quit = quietRun(PID, START, Duration.ofDays(7));
		Instant last = quitAndReopen(quit, false);
		// The repair's kept file, stamped in local time between the quit and the reopen's first answer
		String stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(quit.plusSeconds(70));
		Path kept = Files.writeString(home.resolve("venue.etch.unclean-" + stamp), "x");
		Files.setLastModifiedTime(kept, FileTime.from(quit.plusSeconds(70)));
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(0, r.closesConfirmed(), r.text());
		assertEquals(Verdict.FAIL, r.verdict(), r.text());
	}

	@Test
	void cpuIsAveragedOverAwakeTimeAndHighIdleUseIsMarked() throws IOException {
		log.event(new Entry(START, PID, SoakLog.START, "Tau test"));
		List<Sample> rows = new ArrayList<>();
		for (long m = 1; m <= 7 * 1440 + 10; m++) {
			// 1.8 s of CPU a minute is 3% of one core; an eight-hour sleep in the middle adds no CPU
			long t = 60 * m + (m > 3000 ? 8 * 3600 : 0);
			rows.add(new Sample(START.plusSeconds(t), PID, 1, 1, 1, 60, 1, SoakLog.UP, 1, 1_800 * m));
		}
		log.samples(rows);
		Instant last = quitAndReopen(rows.get(rows.size() - 1).utc(), false);
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(3.0, r.cpuPercent(), 0.01, "the sleep is not idle time: " + r.text());
		assertTrue(r.text().contains("REVIEW"), r.text());
	}

	@Test
	void shortEventThreadStallsAreCountedForReview() throws IOException {
		log.event(new Entry(START, PID, SoakLog.START, "Tau test"));
		List<Sample> rows = new ArrayList<>();
		for (long m = 1; m <= 7 * 1440 + 10; m++) {
			rows.add(new Sample(START.plusSeconds(60 * m), PID, 1, 1, 1, 60, 1, SoakLog.UP, m % 1000 == 0 ? 900 : 4, 0));
		}
		log.samples(rows);
		SoakReport r = report(quitAndReopen(rows.get(rows.size() - 1).utc(), false).plusSeconds(30), true);
		assertEquals(Verdict.PASS, r.verdict(), "under 2 s is not a freeze");
		assertEquals(10, r.stalls());
	}

	@Test
	void fewerThanSevenDaysIsIncompleteNeverAPass() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(3));
		assertEquals(Verdict.INCOMPLETE, report(last.plusSeconds(30), true).verdict());
	}

	@Test
	void sevenDaysMostlyUnrecordedIsIncomplete() throws IOException {
		log.event(new Entry(START, PID, SoakLog.START, "Tau test"));
		for (int d = 1; d <= 7; d++) {
			log.sample(new Sample(START.plus(Duration.ofDays(d)), PID, 1, 1, 1, 60, 1, true, 1));
		}
		SoakReport r = report(START.plus(Duration.ofDays(7)).plusSeconds(30), true);
		assertEquals(Verdict.INCOMPLETE, r.verdict(), "seven samples are not seven days of evidence: " + r.text());
	}

	@Test
	void oneFreezeFails() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		log.event(new Entry(START.plus(Duration.ofDays(2)), PID, SoakLog.FREEZE, "event thread unanswered"));
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(Verdict.FAIL, r.verdict());
		assertEquals(1, r.freezes());
	}

	@Test
	void aStoreRepairFailsEvenWhenOnlyItsKeptFileShowsIt() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		Path kept = Files.writeString(home.resolve("venue.etch.unclean-20261219-101500"), "x");
		Files.setLastModifiedTime(kept, FileTime.from(START.plus(Duration.ofDays(2))));
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(Verdict.FAIL, r.verdict(), r.text());
		assertEquals(1, r.repairs());
	}

	@Test
	void aRepairFromBeforeTheSoakIsNotCounted() throws IOException {
		Path kept = Files.writeString(home.resolve("venue.etch.unclean-20261201-101500"), "x");
		Files.setLastModifiedTime(kept, FileTime.from(START.minus(Duration.ofDays(5))));
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		assertEquals(Verdict.PASS, report(last.plusSeconds(30), true).idleVerdict());
	}

	@Test
	void aForkFails() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		log.event(new Entry(START.plus(Duration.ofDays(4)), PID, SoakLog.FORK, "changed by another writer"));
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(Verdict.FAIL, r.verdict());
		assertEquals(1, r.forks());
	}

	@Test
	void aProcessThatEndedWithoutStoppingFails() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		SoakReport r = report(last.plusSeconds(30), false);
		assertEquals(Verdict.FAIL, r.verdict(), "no stop line and no process: it died");
		assertEquals(1, r.unexpectedEnds());
	}

	@Test
	void aRestartAfterACrashIsCountedEvenWhenTheNewProcessRuns() throws IOException {
		Instant crash = quietRun(PID, START, Duration.ofDays(2));
		Instant last = quietRun(PID + 1, crash.plusSeconds(120), Duration.ofDays(5).plusHours(1));
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(1, r.unexpectedEnds());
		assertEquals(Verdict.FAIL, r.verdict());
	}

	@Test
	void aCleanStopIsNoDeath() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		log.event(new Entry(last.plusSeconds(10), PID, SoakLog.STOP, ""));
		SoakReport r = report(last.plusSeconds(3600), false);
		assertEquals(0, r.unexpectedEnds());
		assertEquals(Verdict.PASS, r.idleVerdict(), r.text());
	}

	@Test
	void aSecondLaunchThatStepsAsideIsNoDeath() throws IOException {
		log.event(new Entry(START.plusSeconds(30), PID + 1, SoakLog.START, "Tau test"));
		log.event(new Entry(START.plusSeconds(31), PID + 1, SoakLog.STOP, ""));
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		SoakReport r = SoakReport.build(home, last.plusSeconds(30), pid -> pid == PID);
		assertEquals(0, r.unexpectedEnds(), r.text());
		assertEquals(Verdict.PASS, r.idleVerdict());
		assertTrue(r.text().contains("running (process " + PID + ")"), r.text());
	}

	@Test
	void aTakeoverHandsOverCleanly() throws IOException {
		Instant handover = quietRun(PID, START, Duration.ofDays(2));
		log.event(new Entry(handover.plusSeconds(5), PID + 1, SoakLog.START, "Tau test"));
		log.event(new Entry(handover.plusSeconds(10), PID, SoakLog.STOP, ""));
		List<Sample> rows = new ArrayList<>();
		for (long m = 1; m <= 5 * 1440 + 60; m++) {
			rows.add(new Sample(handover.plusSeconds(10 + 60 * m), PID + 1, 1, 1, 1, 60, 1, true, 1));
		}
		log.samples(rows);
		SoakReport r = SoakReport.build(home, rows.get(rows.size() - 1).utc().plusSeconds(30), pid -> pid == PID + 1);
		assertEquals(0, r.unexpectedEnds(), r.text());
		assertEquals(Verdict.PASS, r.idleVerdict());
	}

	@Test
	void aProcessThatStoppedRecordingWhileStillThereFails() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		SoakReport r = report(last.plus(Duration.ofHours(1)), true);
		assertEquals(1, r.unexpectedEnds(), "an hour with no sample and no stop line: hung, or the number was reused");
		assertEquals(Verdict.FAIL, r.verdict());
	}

	@Test
	void aWakeJustBeforeTheReportIsNotStale() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		Instant woke = last.plus(Duration.ofHours(8));
		log.event(new Entry(woke, PID, SoakLog.GAP, Long.toString(Duration.ofHours(8).toMillis())));
		assertEquals(Verdict.PASS, report(woke.plusSeconds(20), true).idleVerdict());
	}

	@Test
	void aVenueThatNeverAnsweredIsIncomplete() throws IOException {
		log.event(new Entry(START, PID, SoakLog.START, "Tau test"));
		List<Sample> rows = new ArrayList<>();
		for (long m = 1; m <= 7 * 1440 + 10; m++) rows.add(new Sample(START.plusSeconds(60 * m), PID, 1, 1, 1, 60, 1, false, 1));
		log.samples(rows);
		SoakReport r = report(rows.get(rows.size() - 1).utc().plusSeconds(30), true);
		assertEquals(Verdict.INCOMPLETE, r.verdict(), "left at the setup wizard for a week is no soak: " + r.text());
	}

	@Test
	void theVenueDownForThreeSamplesRunningFails() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		for (int i = 1; i <= 3; i++) {
			log.sample(new Sample(last.plusSeconds(60 * i), PID, 1, 1, 1, 60, 1, false, 1));
		}
		assertEquals(Verdict.FAIL, report(last.plusSeconds(200), true).verdict());
	}

	@Test
	void theVenueNotYetUpWhileSetupWaitsIsNoOutage() throws IOException {
		log.event(new Entry(START, PID, SoakLog.START, "Tau test"));
		for (int i = 1; i <= 5; i++) {
			log.sample(new Sample(START.plusSeconds(60 * i), PID, 1, 1, 1, 60, 1, false, 1));
		}
		List<Sample> up = new ArrayList<>();
		for (int m = 6; m <= 6 + 7 * 1440; m++) up.add(new Sample(START.plusSeconds(60L * m), PID, 1, 1, 1, 60, 1, true, 1));
		log.samples(up);
		SoakReport r = report(up.get(up.size() - 1).utc().plusSeconds(30), true);
		assertEquals(Verdict.PASS, r.idleVerdict(), "the wizard or unlock was still open: " + r.text());
	}

	@Test
	void errorsAndSleepsAreForReviewNotTheVerdict() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		log.event(new Entry(START.plusSeconds(600), PID, SoakLog.ERROR, "tau.Foo: something broke"));
		log.event(new Entry(START.plusSeconds(700), PID, SoakLog.ERROR, "tau.Foo: something broke"));
		log.event(new Entry(START.plusSeconds(900), PID, SoakLog.GAP, "3600000"));
		SoakReport r = report(last.plusSeconds(30), true);
		assertEquals(Verdict.PASS, r.idleVerdict());
		assertEquals(2, r.errors());
		assertEquals(1, r.sleeps());
		assertTrue(r.text().contains("tau.Foo: something broke"), r.text());
	}

	@Test
	void writesADailySummaryForEachDayAndTheReport() throws IOException {
		Instant last = quietRun(PID, START, Duration.ofDays(7));
		SoakReport r = report(last.plusSeconds(30), true);
		r.write(home);
		Path soak = home.resolve(SoakLog.FOLDER);
		assertTrue(Files.exists(soak.resolve(SoakReport.REPORT)));
		assertTrue(Files.exists(soak.resolve("day-2026-12-17.txt")));
		assertTrue(Files.exists(soak.resolve("day-2026-12-24.txt")));
		assertFalse(Files.exists(soak.resolve("day-2026-12-25.txt")));
	}

	@Test
	void theCommandNeedsAFolderThatHoldsASoak() throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
		PrintStream o = new PrintStream(out, true, StandardCharsets.UTF_8), e = new PrintStream(err, true, StandardCharsets.UTF_8);
		assertEquals(SoakReport.USAGE, SoakReport.run(new String[] { "--soak-report" }, o, e));
		Path empty = Files.createDirectory(home.resolve("empty"));
		assertEquals(SoakReport.NOTHING, SoakReport.run(new String[] { "--soak-report", empty.toString() }, o, e));
		Instant last = quietRun(ProcessHandle.current().pid(), START, Duration.ofDays(1));
		assertEquals(SoakReport.INCOMPLETE_EXIT,
			SoakReport.run(new String[] { "--soak-report", home.toString() }, last.plusSeconds(30), o, e));
		assertTrue(Files.exists(home.resolve(SoakLog.FOLDER).resolve(SoakReport.REPORT)));
	}
}
