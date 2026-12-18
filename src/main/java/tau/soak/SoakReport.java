package tau.soak;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.LongPredicate;
import java.util.stream.Collectors;

import tau.soak.SoakLog.Entry;
import tau.soak.SoakLog.Sample;

/**
 * {@code --soak-report <data folder>}: judges a recorded soak against the
 * launch bar and writes {@value #REPORT} and one {@code day-<date>.txt} per UTC
 * day beside the recording. Headless and read-only: it reads the soak's files
 * and lists the folder, never opens the store, so it is safe to run while the
 * app is still running.
 *
 * <p>The bar: no freeze, no store repair, no fork of the venue's record, the
 * process never ending or going quiet without its stop line, and the venue,
 * once it has answered, never failing to answer three samples running. Seven
 * days must be covered with the venue answering for at least half of the
 * minutes, and at least one quit must be followed by a launch that found the
 * store closed cleanly; less is {@link Verdict#INCOMPLETE}, never a pass. Log
 * errors, sleeps, short stalls, CPU, and growth in memory, threads, or store
 * are listed for a person to judge.
 */
public final class SoakReport {

	public static final String OPTION = "--soak-report";
	public static final String REPORT = "report.txt";
	/** Exit codes: passed; failed the bar; no soak recorded in the folder; not yet enough; wrong arguments. */
	public static final int PASSED = 0, FAILED = 1, NOTHING = 2, INCOMPLETE_EXIT = 3, USAGE = 64;

	static final Duration REQUIRED = Duration.ofDays(7);
	static final double MIN_COVERAGE = 0.5;
	static final int OUTAGE_SAMPLES = 3;
	static final Duration SLEEP = Duration.ofMinutes(1);
	/** An event-thread answer this slow is a stall worth a look, short of a freeze. */
	static final long STALL_MILLIS = 500;
	/** Idle CPU above this share of one core is marked for review. */
	static final double CPU_REVIEW = 2.0;
	/** A run that has written nothing for this long, and left no stop line, is no longer recording. */
	static final Duration STALE = Duration.ofMinutes(15);
	private static final DateTimeFormatter KEPT_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
	private static final String KEPT = "venue.etch.unclean-";

	public enum Verdict { PASS, FAIL, INCOMPLETE }

	/** One process's part of the soak, from its start line. */
	private static final class Run {
		final long pid;
		final Instant started;
		Instant lastSeen;
		Instant stoppedAt;
		Instant firstAnswer;
		boolean stopped;
		boolean repaired;

		Run(long pid, Instant started) {
			this.pid = pid;
			this.started = started;
			this.lastSeen = started;
		}
	}

	private static Run latest(List<Run> runs, long pid) {
		for (int i = runs.size() - 1; i >= 0; i--) {
			if (runs.get(i).pid == pid) return runs.get(i);
		}
		return null;
	}

	private final Path home;
	private final Instant now;
	private final List<Sample> samples;
	private final List<Entry> events;
	private final Instant first;
	private final Instant last;
	private final int unexpectedEnds;
	private final int repairs;
	private final int outages;
	private final String state;
	private final List<Run> runs;

	private SoakReport(Path home, Instant now, List<Sample> samples, List<Entry> events, LongPredicate alive) {
		this.home = home;
		this.now = now;
		this.samples = samples;
		this.events = events;
		Instant f = null, l = null;
		for (Entry e : events) {
			if (e.kind().equals(SoakLog.START) && (f == null || e.utc().isBefore(f))) f = e.utc();
			l = later(l, e.utc());
		}
		for (Sample s : samples) l = later(l, s.utc());
		// Without a start line, the first sample marks the start.
		if (f == null && !samples.isEmpty()) f = samples.get(0).utc();
		this.first = f;
		this.last = l;

		// Each start line opens a run of its process. A second launch on the same
		// configuration, which steps aside or takes over, is a run of its own, so
		// runs are told apart by process, never by order. A run ended unexpectedly
		// when its process left no stop line and is gone, or has written nothing
		// for longer than a sample's worth of slack (hung, or its number reused).
		List<Run> runs = new ArrayList<>();
		for (Entry e : events) {
			if (e.kind().equals(SoakLog.START)) {
				runs.add(new Run(e.pid(), e.utc()));
			} else {
				Run r = latest(runs, e.pid());
				if (r != null) {
					r.lastSeen = later(r.lastSeen, e.utc());
					if (e.kind().equals(SoakLog.STOP)) {
						r.stopped = true;
						r.stoppedAt = e.utc();
					}
					if (e.kind().equals(SoakLog.REPAIR)) r.repaired = true;
				}
			}
		}
		for (Sample smp : samples) {
			Run r = latest(runs, smp.pid());
			if (r != null) {
				r.lastSeen = later(r.lastSeen, smp.utc());
				if (smp.venue() && r.firstAnswer == null) r.firstAnswer = smp.utc();
			}
		}
		int ends = 0;
		Run running = null;
		for (Run r : runs) {
			if (r.stopped) continue;
			boolean stale = Duration.between(r.lastSeen, now).compareTo(STALE) > 0;
			if (!alive.test(r.pid) || stale) ends++;
			else running = r;
		}
		this.unexpectedEnds = ends;
		this.runs = runs;
		Run lastRun = runs.isEmpty() ? null : runs.get(runs.size() - 1);
		this.state = (running != null) ? "running (process " + running.pid + ")"
			: (lastRun == null) ? "no start recorded"
			: lastRun.stopped ? "stopped cleanly (process " + lastRun.pid + ")"
			: "ended, or stopped recording, without its stop line (process " + lastRun.pid + ")";

		this.repairs = (int) Math.max(count(SoakLog.REPAIR), keptSince(home, first));

		// The venue is not up while setup or unlock waits for the owner: only a
		// process whose venue has answered once can lose it.
		int outs = 0, run = 0;
		java.util.Set<Long> answered = new java.util.HashSet<>();
		for (Sample s : samples) {
			if (s.venue()) answered.add(s.pid());
			run = (s.venue() || !answered.contains(s.pid())) ? 0 : run + 1;
			if (run == OUTAGE_SAMPLES) outs++;
		}
		this.outages = outs;
	}

	/** Reads the soak recorded in {@code home}; {@code alive} says whether a process id still runs. */
	public static SoakReport build(Path home, Instant now, LongPredicate alive) {
		SoakLog log = SoakLog.existing(home);
		try {
			List<Sample> s = (log == null) ? List.of() : log.samples();
			List<Entry> e = (log == null) ? List.of() : log.events();
			return new SoakReport(home, now, s, e, alive);
		} catch (IOException ex) {
			throw new java.io.UncheckedIOException(ex);
		}
	}

	/** Whether {@code pid} is a running process that could be Tau, so a reused number is not taken for it. */
	public static boolean alive(long pid) {
		return ProcessHandle.of(pid).filter(ProcessHandle::isAlive).map(p -> {
			String cmd = p.info().command().orElse("").toLowerCase(Locale.ROOT);
			return cmd.isEmpty() || cmd.contains("tau") || cmd.contains("java");
		}).orElse(false);
	}

	public int freezes() {
		return count(SoakLog.FREEZE);
	}

	public int forks() {
		return count(SoakLog.FORK);
	}

	public int errors() {
		return count(SoakLog.ERROR);
	}

	public int repairs() {
		return repairs;
	}

	public int unexpectedEnds() {
		return unexpectedEnds;
	}

	/** Gaps of a minute or more: the computer slept and woke. */
	public int sleeps() {
		return (int) gaps().stream().filter(g -> g >= SLEEP.toMillis()).count();
	}

	private List<Long> gaps() {
		List<Long> out = new ArrayList<>();
		for (Entry e : events) {
			if (e.kind().equals(SoakLog.GAP)) {
				try {
					out.add(Long.parseLong(e.detail()));
				} catch (NumberFormatException ex) {
					// not a duration; skip it
				}
			}
		}
		return out;
	}

	private Duration covered() {
		return (first == null || last == null) ? Duration.ZERO : Duration.between(first, last);
	}

	/** The share of the covered minutes with a sample in which the venue answered: a soak sitting at setup covers nothing. */
	private double coverage() {
		long minutes = covered().toMinutes();
		long up = samples.stream().filter(Sample::venue).count();
		return (minutes <= 0) ? 0 : Math.min(1.0, (double) up * SoakRecorder.SAMPLE_SECONDS / 60 / minutes);
	}

	/** The idle part of the bar: seven days covered with nothing failing, before the close is checked. */
	public Verdict idleVerdict() {
		if (freezes() > 0 || repairs > 0 || forks() > 0 || unexpectedEnds > 0 || outages > 0) return Verdict.FAIL;
		if (covered().compareTo(REQUIRED) < 0 || coverage() < MIN_COVERAGE) return Verdict.INCOMPLETE;
		return Verdict.PASS;
	}

	/**
	 * The whole bar: the idle part, and at least one quit whose store a later
	 * launch opened as closed cleanly. Only reopening the store proves the close;
	 * the stop line alone says only that the process chose to exit.
	 */
	public Verdict verdict() {
		Verdict idle = idleVerdict();
		if (idle != Verdict.PASS) return idle;
		return (closesConfirmed() > 0) ? Verdict.PASS : Verdict.INCOMPLETE;
	}

	/**
	 * Stops followed by a launch whose venue answered without repairing the
	 * store first: each a clean close, proved by the store reopening.
	 */
	public int closesConfirmed() {
		int n = 0;
		for (Run r : runs) {
			if (!r.stopped || r.stoppedAt == null) continue;
			Run next = null;
			for (Run c : runs) {
				if (c != r && !c.started.isBefore(r.stoppedAt) && (next == null || c.started.isBefore(next.started))) next = c;
			}
			if (next != null && next.firstAnswer != null && !next.repaired
					&& keptBetween(home, r.stoppedAt, next.firstAnswer.plusSeconds(60)) == 0) {
				n++;
			}
		}
		return n;
	}

	/** Stops not yet followed by a launch that got as far as the venue answering. */
	private int closesUnchecked() {
		int n = 0;
		for (Run r : runs) {
			if (!r.stopped || r.stoppedAt == null) continue;
			boolean checked = runs.stream().anyMatch(c -> c != r && !c.started.isBefore(r.stoppedAt) && c.firstAnswer != null);
			if (!checked) n++;
		}
		return n;
	}

	/** The CPU the process used while awake, as a percentage of one core: pairs of samples across a sleep are left out. */
	public double cpuPercent() {
		return cpuPercent(samples);
	}

	private static double cpuPercent(List<Sample> list) {
		long cpu = 0, wall = 0;
		for (int i = 1; i < list.size(); i++) {
			Sample a = list.get(i - 1), b = list.get(i);
			long dt = Duration.between(a.utc(), b.utc()).toMillis();
			if (a.pid() != b.pid() || a.cpuMillis() < 0 || b.cpuMillis() < a.cpuMillis() || dt <= 0
					|| dt > 3 * SoakRecorder.SAMPLE_SECONDS * 1000) {
				continue;
			}
			cpu += b.cpuMillis() - a.cpuMillis();
			wall += dt;
		}
		return (wall == 0) ? -1 : 100.0 * cpu / wall;
	}

	/** Samples in which the event thread took half a second or more to answer: short of a freeze, worth a look. */
	public int stalls() {
		return (int) samples.stream().filter(x -> x.eventThreadMaxMillis() >= STALL_MILLIS).count();
	}

	/** The report, as written to {@value #REPORT}. */
	public String text() {
		StringBuilder sb = new StringBuilder();
		sb.append("Tau soak report\n");
		sb.append("Data folder: ").append(home).append('\n');
		sb.append("Written: ").append(now).append('\n');
		sb.append("From ").append(first).append(" to ").append(last).append('\n');
		sb.append("Tau now: ").append(state).append('\n');
		sb.append("\nVerdict: ").append(verdict()).append("\n\n");
		sb.append("The bar\n");
		bar(sb, "Freezes (the event thread unanswered for 2 s or more)", freezes());
		bar(sb, "Store repairs", repairs);
		bar(sb, "Forks (the venue's record changed by another writer)", forks());
		bar(sb, "Times Tau ended, or stopped recording, without its stop line", unexpectedEnds);
		bar(sb, "Times the venue did not answer " + OUTAGE_SAMPLES + " samples running", outages);
		events.stream().filter(e -> e.kind().equals(SoakLog.FREEZE))
			.forEach(e -> sb.append("    freeze at ").append(e.utc()).append(": ").append(e.detail()).append('\n'));
		int confirmed = closesConfirmed(), unchecked = closesUnchecked();
		sb.append(String.format(Locale.ROOT, "  %-58s %d%s%n", "Quits a later launch found closed cleanly", confirmed,
			confirmed == 0 ? "  NOT YET: quit Tau, open it again on this folder, then run the report" : ""));
		if (unchecked > 0) sb.append("    ").append(unchecked).append(" stop(s) not yet followed by a launch\n");
		sb.append(String.format(Locale.ROOT, "  %-58s %.1f of %d days, the venue answering for %d%% of the minutes%s%n",
			"Time covered", covered().toMinutes() / 1440.0, REQUIRED.toDays(), Math.round(coverage() * 100),
			covered().compareTo(REQUIRED) < 0 || coverage() < MIN_COVERAGE ? "  NOT YET" : ""));

		sb.append("\nFor review\n");
		sb.append("  Log errors: ").append(errors()).append('\n');
		Map<String, Long> distinct = events.stream().filter(e -> e.kind().equals(SoakLog.ERROR))
			.collect(Collectors.groupingBy(Entry::detail, LinkedHashMap::new, Collectors.counting()));
		distinct.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue(), a.getValue())).limit(10)
			.forEach(e -> sb.append("    ").append(e.getValue()).append(" × ").append(e.getKey()).append('\n'));
		if (distinct.size() > 10) sb.append("    and ").append(distinct.size() - 10).append(" more kinds\n");
		List<Long> gaps = gaps();
		long longest = gaps.stream().mapToLong(Long::longValue).max().orElse(0);
		sb.append("  Sleeps and wakes (gaps of a minute or more): ").append(sleeps());
		if (longest > 0) sb.append(", the longest ").append(human(Duration.ofMillis(longest)));
		sb.append('\n');
		sb.append("  Shorter pauses (the whole process late by a second or more): ").append(gaps.size() - sleeps())
			.append('\n');
		double cpu = cpuPercent();
		sb.append("  CPU while awake: ").append(cpu < 0 ? "not known" : String.format(Locale.ROOT, "%.2f%% of one core", cpu));
		if (cpu >= CPU_REVIEW) sb.append("  REVIEW: more than ").append((int) CPU_REVIEW).append("% while idle");
		sb.append('\n');
		sb.append("  Event-thread stalls of ").append(STALL_MILLIS).append(" ms or more, short of a freeze: ").append(stalls())
			.append(" minutes\n");
		long silences = count(SoakLog.SILENT);
		if (silences > 0) sb.append("  The venue fell silent ").append(silences).append(" time(s); the stacks are in venue-silent-*.txt\n");
		Map<LocalDate, List<Sample>> days = byDay();
		if (!days.isEmpty()) {
			List<Sample> a = days.values().iterator().next(), z = ((TreeMap<LocalDate, List<Sample>>) days).lastEntry().getValue();
			trend(sb, "Heap in use, lowest of the first and last day", mb(min(a, Sample::heapUsed)), mb(min(z, Sample::heapUsed)), "MB", 1.5);
			long rssA = min(a, Sample::rss), rssZ = min(z, Sample::rss);
			if (rssA > 0 && rssZ > 0) trend(sb, "Resident memory, lowest of the first and last day", mb(rssA), mb(rssZ), "MB", 1.5);
			else sb.append("  Resident memory: not known on this system\n");
			trend(sb, "Threads, highest of the first and last day", max(a, s -> s.threads()), max(z, s -> s.threads()), "", 1.3);
			trend(sb, "Store, first and last sample", mb(samples.get(0).store()), mb(samples.get(samples.size() - 1).store()), "MB", 2.0);
			sb.append("  Longest the event thread took to answer: ").append(max(samples, Sample::eventThreadMaxMillis))
				.append(" ms\n");
		}
		sb.append("\nDays (UTC)\n");
		for (LocalDate d : allDays()) sb.append("  ").append(dayLine(d)).append('\n');
		return sb.toString();
	}

	/** The summary of one UTC day, as written to {@code day-<date>.txt}. */
	String dayText(LocalDate d) {
		StringBuilder sb = new StringBuilder("Tau soak, ").append(d).append(" (UTC)\n").append(dayLine(d)).append("\n\n");
		for (Entry e : events) {
			if (dayOf(e.utc()).equals(d)) sb.append(e.utc()).append("  ").append(e.kind()).append("  ").append(e.detail()).append('\n');
		}
		return sb.toString();
	}

	private String dayLine(LocalDate d) {
		List<Sample> s = byDay().getOrDefault(d, List.of());
		List<Entry> e = events.stream().filter(x -> dayOf(x.utc()).equals(d)).toList();
		long freezes = e.stream().filter(x -> x.kind().equals(SoakLog.FREEZE)).count();
		long errors = e.stream().filter(x -> x.kind().equals(SoakLog.ERROR)).count();
		long sleeps = e.stream().filter(x -> x.kind().equals(SoakLog.GAP)).filter(x -> parse(x.detail()) >= SLEEP.toMillis()).count();
		long repairs = e.stream().filter(x -> x.kind().equals(SoakLog.REPAIR)).count();
		long forks = e.stream().filter(x -> x.kind().equals(SoakLog.FORK)).count();
		long down = s.stream().filter(x -> !x.venue()).count();
		String mem = s.isEmpty() ? "no samples"
			: String.format(Locale.ROOT, "heap %d–%d MB, resident %s MB, threads %d–%d, store %d MB, event thread up to %d ms",
				mb(min(s, Sample::heapUsed)), mb(max(s, Sample::heapUsed)),
				min(s, Sample::rss) > 0 ? mb(min(s, Sample::rss)) + "–" + mb(max(s, Sample::rss)) : "unknown",
				min(s, x -> x.threads()), max(s, x -> x.threads()), mb(s.get(s.size() - 1).store()),
				max(s, Sample::eventThreadMaxMillis));
		double cpu = cpuPercent(s);
		return String.format(Locale.ROOT, "%s: %d samples, %d freezes, %d repairs, %d forks, %d errors, %d sleeps, venue down %d, CPU %s; %s",
			d, s.size(), freezes, repairs, forks, errors, sleeps, down,
			cpu < 0 ? "unknown" : String.format(Locale.ROOT, "%.2f%%", cpu), mem);
	}

	/** Writes the report and every day's summary into the soak folder of {@code home}. */
	public void write(Path home) throws IOException {
		Path folder = SoakLog.open(home).folder();
		for (LocalDate d : allDays()) writeDay(home, d);
		Files.writeString(folder.resolve(REPORT), text(), StandardCharsets.UTF_8);
	}

	/** Writes one day's summary into the soak folder of {@code home}. */
	public void writeDay(Path home, LocalDate d) throws IOException {
		Path folder = SoakLog.open(home).folder();
		Files.writeString(folder.resolve("day-" + d + ".txt"), dayText(d), StandardCharsets.UTF_8);
	}

	/** Entry point from {@code Main}: {@code --soak-report <data folder>}. Returns the exit code. */
	public static int run(String[] args, PrintStream out, PrintStream err) {
		return run(args, Instant.now(), out, err);
	}

	/** The command, judging the soak as of {@code now}. */
	static int run(String[] args, Instant now, PrintStream out, PrintStream err) {
		Path folder = null;
		for (int i = 0; i < args.length; i++) {
			if (args[i].equals(OPTION) && i + 1 < args.length && !args[i + 1].startsWith("--")) folder = Path.of(args[i + 1]);
		}
		if (folder == null) {
			err.println("Usage: tau " + OPTION + " <data folder of the soak>");
			return USAGE;
		}
		Path home = folder.toAbsolutePath().normalize();
		if (Files.isRegularFile(home)) home = home.getParent(); // its config.json named instead
		if (SoakLog.existing(home) == null) {
			err.println("No soak is recorded in " + home.resolve(SoakLog.FOLDER) + ". Set \"soak\": true in its config.json and run Tau.");
			return NOTHING;
		}
		SoakReport r = build(home, now, SoakReport::alive);
		String text = r.text();
		try {
			r.write(home);
		} catch (IOException e) {
			err.println("The report could not be written to " + home.resolve(SoakLog.FOLDER) + ": " + e.getMessage());
		}
		out.print(text);
		out.println("Written to " + home.resolve(SoakLog.FOLDER).resolve(REPORT));
		return switch (r.verdict()) {
			case PASS -> PASSED;
			case FAIL -> FAILED;
			case INCOMPLETE -> INCOMPLETE_EXIT;
		};
	}

	private int count(String kind) {
		return (int) events.stream().filter(e -> e.kind().equals(kind)).count();
	}

	/** Store files a repair kept, made at or after {@code since}: their names carry the local time of the repair. */
	static long keptSince(Path home, Instant since) {
		return keptBetween(home, since, Instant.MAX);
	}

	/** Store files a repair kept, made from {@code from} to {@code to}. */
	static long keptBetween(Path home, Instant from, Instant to) {
		if (from == null) return 0;
		long n = 0;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(home, KEPT + "*")) {
			for (Path f : files) {
				Instant made = keptTime(f);
				// The name's stamp is to the second, in local time.
				if (made != null && !made.isBefore(from.minusSeconds(1)) && !made.isAfter(to)) n++;
			}
		} catch (IOException e) {
			return 0;
		}
		return n;
	}

	private static Instant keptTime(Path f) {
		String name = f.getFileName().toString().substring(KEPT.length());
		try {
			return LocalDateTime.parse(name.substring(0, Math.min(15, name.length())), KEPT_STAMP)
				.atZone(ZoneId.systemDefault()).toInstant();
		} catch (RuntimeException e) {
			try {
				return Files.getLastModifiedTime(f).toInstant();
			} catch (IOException io) {
				return null;
			}
		}
	}

	private Map<LocalDate, List<Sample>> byDay() {
		Map<LocalDate, List<Sample>> m = new TreeMap<>();
		for (Sample s : samples) m.computeIfAbsent(dayOf(s.utc()), d -> new ArrayList<>()).add(s);
		return m;
	}

	private TreeSet<LocalDate> allDays() {
		TreeSet<LocalDate> days = new TreeSet<>(byDay().keySet());
		for (Entry e : events) days.add(dayOf(e.utc()));
		return days;
	}

	private static void bar(StringBuilder sb, String what, int n) {
		sb.append(String.format(Locale.ROOT, "  %-58s %d%s%n", what, n, n > 0 ? "  FAIL" : ""));
	}

	private static void trend(StringBuilder sb, String what, long a, long z, String unit, double flag) {
		String u = unit.isEmpty() ? "" : " " + unit;
		sb.append("  ").append(what).append(": ").append(a).append(u).append(" then ").append(z).append(u);
		if (a > 0 && z > a * flag) sb.append("  REVIEW: grew more than ").append(Math.round((flag - 1) * 100)).append('%');
		sb.append('\n');
	}

	private static long min(List<Sample> s, java.util.function.ToLongFunction<Sample> f) {
		return s.stream().mapToLong(f).filter(v -> v >= 0).min().orElse(-1);
	}

	private static long max(List<Sample> s, java.util.function.ToLongFunction<Sample> f) {
		return s.stream().mapToLong(f).max().orElse(-1);
	}

	private static long mb(long bytes) {
		return (bytes < 0) ? bytes : Math.round(bytes / 1_048_576.0);
	}

	private static long parse(String n) {
		try {
			return Long.parseLong(n);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static String human(Duration d) {
		long h = d.toHours(), m = d.toMinutesPart();
		return (h > 0) ? h + " h " + m + " min" : d.toMinutes() + " min " + d.toSecondsPart() + " s";
	}

	private static LocalDate dayOf(Instant t) {
		return t.atZone(ZoneOffset.UTC).toLocalDate();
	}

	private static Instant later(Instant a, Instant b) {
		return (a == null || b.isAfter(a)) ? b : a;
	}
}
