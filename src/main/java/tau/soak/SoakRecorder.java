package tau.soak;

import java.awt.EventQueue;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import tau.BuildInfo;
import tau.StoreRepair;
import tau.soak.SoakLog.Entry;
import tau.soak.SoakLog.Sample;

/**
 * Records a soak from inside the running app, when {@code config.json} sets
 * {@code "soak": true}: once a minute a {@link SoakLog.Sample} (heap, resident
 * memory, threads, store size, whether the venue answers), and as they happen
 * the events the bar judges: event-thread freezes ({@link StallWatch}), sleeps
 * and pauses, store repairs, a fork of the venue's record, and every error
 * the log takes. It writes only under {@code <data folder>/soak/}, opens no
 * store and changes nothing else. Each day, after midnight UTC, it writes
 * that day's summary; {@link SoakReport} reads the same files for the report.
 */
public final class SoakRecorder implements AutoCloseable {

	static final long SAMPLE_SECONDS = 60;
	static final long TICK_MILLIS = 250;
	/** An event thread that leaves a ping this long is frozen. */
	static final long FREEZE_MILLIS = 2_000;
	/** A watchdog tick this late means the whole process stood still. */
	static final long PAUSE_MILLIS = 1_000;
	/** Covia's words when a venue's record was changed by another writer (its {@code VenueState.FORKED}). */
	static final String FORK_PHRASE = " was changed by another writer while it ran";
	/** What a freeze's detail adds when it began soon after the process woke: a likely side effect of waking. */
	static final String AFTER_WAKE = "after a sleep or pause";
	/** Samples running without an answer, after the venue first answered, before its silence is recorded. */
	static final int SILENT_SAMPLES = 2;
	/** How soon after waking a freeze is marked as such. */
	static final long WAKE_WINDOW_MILLIS = 60_000;
	private static final int DETAIL_LIMIT = 300;
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
		.withZone(ZoneOffset.UTC);

	private final Path home;
	private final int port;
	private final LongSupplier clock;
	private final Executor eventQueue;
	private final Supplier<String> probe;
	private final SoakLog log;
	private final StallWatch watch = new StallWatch(FREEZE_MILLIS, PAUSE_MILLIS);
	private final long pid = ProcessHandle.current().pid();
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
	private LocalDate day;
	private long lastWake = -1;
	private boolean venueAnswered;
	private int silentSamples;
	private boolean silentReported;
	private long lastSilentStacks = -1;
	private boolean closed;
	private ScheduledExecutorService threads;
	private Tap tap;

	private SoakRecorder(Path home, int port, LongSupplier clock, Executor eventQueue, Supplier<String> probe,
			SoakLog log) {
		this.home = home;
		this.port = port;
		this.clock = clock;
		this.eventQueue = eventQueue;
		this.probe = (probe != null) ? probe : this::askVenue;
		this.log = log;
		this.day = dayOf(clock.getAsLong());
	}

	/**
	 * A recorder for the data folder {@code home}, whose venue listens on
	 * {@code port}, reading the wall clock from {@code clock} and pinging the
	 * event thread through {@code eventQueue}. Writes the start line; runs
	 * nothing until {@link #sample} and {@link #watchTick} are called.
	 */
	static SoakRecorder open(Path home, int port, LongSupplier clock, Executor eventQueue) throws IOException {
		return open(home, port, clock, eventQueue, null);
	}

	/** As {@link #open(Path, int, LongSupplier, Executor)}, asking {@code probe} how the venue answered instead of its port. */
	static SoakRecorder open(Path home, int port, LongSupplier clock, Executor eventQueue, Supplier<String> probe)
			throws IOException {
		SoakRecorder r = new SoakRecorder(home, port, clock, eventQueue, probe, SoakLog.open(home));
		r.record(SoakLog.START, "Tau " + BuildInfo.version() + ", Covia " + BuildInfo.coviaVersion() + ", Java "
			+ Runtime.version() + ", " + System.getProperty("os.name") + " " + System.getProperty("os.version") + " "
			+ System.getProperty("os.arch"));
		return r;
	}

	/**
	 * Starts recording in the running app: a sample a minute, the event-thread
	 * watchdog, a tap on the log, and the stop line when the process exits.
	 * Never throws: a soak that cannot record says so on standard error and
	 * leaves the app to run.
	 */
	public static SoakRecorder start(Path home, int port) {
		try {
			SoakRecorder r = open(home, port, System::currentTimeMillis, EventQueue::invokeLater);
			r.threads = Executors.newScheduledThreadPool(2, task -> {
				Thread t = new Thread(task, "tau-soak");
				t.setDaemon(true);
				return t;
			});
			r.threads.scheduleWithFixedDelay(r::sampleQuietly, 0, SAMPLE_SECONDS, TimeUnit.SECONDS);
			r.threads.scheduleWithFixedDelay(r::watchTick, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
			r.tap = new Tap(r);
			r.tap.install();
			Runtime.getRuntime().addShutdownHook(new Thread(r::close, "tau-soak-stop"));
			return r;
		} catch (IOException | RuntimeException e) {
			System.err.println("Tau: the soak cannot be recorded in " + home.resolve(SoakLog.FOLDER) + ": " + e);
			return null;
		}
	}

	/** Takes one sample, and after midnight UTC writes the summary of the day before. */
	void sample() throws IOException {
		long now = clock.getAsLong();
		MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
		long max = heap.getMax() > 0 ? heap.getMax() : heap.getCommitted();
		String venue = probe.get();
		Sample s = new Sample(Instant.ofEpochMilli(now), pid, heap.getUsed(), max, ProcessMemory.current(),
			ManagementFactory.getThreadMXBean().getThreadCount(), storeBytes(home), venue, watch.takeMaxLatency(),
			cpuMillis());
		write(() -> log.sample(s));
		venueSeen(venue, now);
		LocalDate today = dayOf(now);
		if (!today.equals(day)) {
			LocalDate finished = day;
			day = today;
			SoakReport report = SoakReport.build(home, Instant.ofEpochMilli(now), SoakReport::alive);
			write(() -> report.writeDay(home, finished));
		}
	}

	private void sampleQuietly() {
		try {
			sample();
		} catch (IOException | RuntimeException e) {
			System.err.println("Tau: soak sample failed: " + e);
		}
	}

	/** One tick of the event-thread watchdog. */
	void watchTick() {
		long now = clock.getAsLong();
		for (StallWatch.Event e : watch.tick(now)) seen(e);
		if (watch.shouldPing()) {
			watch.pinged(now);
			eventQueue.execute(() -> {
				for (StallWatch.Event e : watch.answered(clock.getAsLong())) seen(e);
			});
		}
	}

	private void seen(StallWatch.Event e) {
		switch (e) {
			case StallWatch.Gap g -> {
				lastWake = g.to();
				record(SoakLog.GAP, Long.toString(g.to() - g.from()));
			}
			case StallWatch.FreezeStarted f -> {
				String stack = writeStacks("freeze-", f.since(), "Event thread unanswered since " + Instant.ofEpochMilli(f.since()));
				// Waking can stall the event thread for a moment; say so, and leave the judgement to a person.
				long sinceWake = (lastWake >= 0) ? f.since() - lastWake : Long.MAX_VALUE;
				String woke = (sinceWake >= 0 && sinceWake <= WAKE_WINDOW_MILLIS)
					? "; began " + sinceWake / 1000 + " s " + AFTER_WAKE : "";
				record(SoakLog.FREEZE, "the event thread has not answered for " + FREEZE_MILLIS / 1000
					+ " s" + woke + "; every thread's stack is in " + stack);
			}
			case StallWatch.FreezeEnded f -> record(SoakLog.FREEZE_END, Long.toString(f.millis()));
		}
	}

	/** Keeps what the log said, when it is something the soak counts. */
	void note(Level level, String logger, String message) {
		String kind = classify(level, message);
		if (kind == null) return;
		String first = (message == null) ? "" : message.lines().findFirst().orElse("").strip();
		String detail = (logger == null || logger.isEmpty()) ? first : logger + ": " + first;
		record(kind, detail.length() > DETAIL_LIMIT ? detail.substring(0, DETAIL_LIMIT) + "…" : detail);
	}

	/** What the soak counts a log line as: a fork, a store repair, an error, or nothing (null). */
	static String classify(Level level, String message) {
		String m = (message == null) ? "" : message;
		if (m.contains(FORK_PHRASE)) return SoakLog.FORK;
		if (m.contains(StoreRepair.REPAIRING)) return SoakLog.REPAIR;
		return level.isGreaterOrEqual(Level.ERROR) ? SoakLog.ERROR : null;
	}

	private interface Write {
		void run() throws IOException;
	}

	/**
	 * Writes to the soak's files, one write at a time, and nothing once closed:
	 * a sample or a watchdog tick can outlast {@link #close}.
	 */
	private synchronized void write(Write w) throws IOException {
		if (!closed) w.run();
	}

	private void record(String kind, String detail) {
		try {
			write(() -> log.event(new Entry(Instant.ofEpochMilli(clock.getAsLong()), pid, kind, detail)));
		} catch (IOException e) {
			System.err.println("Tau: soak event not recorded (" + kind + "): " + e);
		}
	}

	/** Every thread's stack, the event thread's first, in a file of its own under {@code heading}; its name. */
	private String writeStacks(String prefix, long at, String heading) {
		String name = prefix + STAMP.format(Instant.ofEpochMilli(at)) + ".txt";
		StringBuilder sb = new StringBuilder(heading).append("\n\n");
		Map<Thread, StackTraceElement[]> all = Thread.getAllStackTraces();
		all.entrySet().stream()
			.sorted((a, b) -> Boolean.compare(!isEventThread(a.getKey()), !isEventThread(b.getKey())))
			.forEach(en -> {
				sb.append('"').append(en.getKey().getName()).append("\" ").append(en.getKey().getState()).append('\n');
				for (StackTraceElement el : en.getValue()) sb.append("\tat ").append(el).append('\n');
				sb.append('\n');
			});
		try {
			write(() -> Files.writeString(log.folder().resolve(name), sb, StandardCharsets.UTF_8));
		} catch (IOException e) {
			return "(not written: " + e.getMessage() + ")";
		}
		return name;
	}

	private static boolean isEventThread(Thread t) {
		return t.getName().startsWith("AWT-EventQueue");
	}

	/**
	 * Follows the venue's answers. A venue that answered once and then gives
	 * no answer for {@value #SILENT_SAMPLES} samples running has fallen silent
	 * while the app may still look alive: every thread's stack is saved then,
	 * at most once an hour, as the evidence. Before its first answer the venue
	 * is still waiting on setup or unlock, which is no silence.
	 */
	private void venueSeen(String venue, long now) {
		if (SoakLog.UP.equals(venue)) {
			if (silentReported) record(SoakLog.ANSWERING, "the venue answers again");
			venueAnswered = true;
			silentSamples = 0;
			silentReported = false;
			return;
		}
		if (!venueAnswered) return;
		silentSamples++;
		if (silentSamples >= SILENT_SAMPLES && !silentReported) {
			silentReported = true;
			String stacks = "(not saved: one was saved within the hour)";
			if (lastSilentStacks < 0 || now - lastSilentStacks >= 3_600_000) {
				lastSilentStacks = now;
				stacks = writeStacks("venue-silent-", now, "The venue's status route has not answered (" + venue + ") for "
					+ silentSamples + " samples, at " + Instant.ofEpochMilli(now));
			}
			record(SoakLog.SILENT, "the venue has not answered (" + venue + ") for " + silentSamples
				+ " samples; every thread's stack is in " + stacks);
		}
	}

	/** How the venue's open status route answered on loopback: {@link SoakLog#UP}, or why not. */
	private String askVenue() {
		try {
			HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/status"))
				.timeout(Duration.ofSeconds(10)).GET().build();
			int code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
			return (code == 200) ? SoakLog.UP : "status-" + code;
		} catch (java.net.http.HttpTimeoutException e) {
			return SoakLog.TIMEOUT;
		} catch (java.net.ConnectException e) {
			return SoakLog.REFUSED;
		} catch (IOException e) {
			return SoakLog.ERRORED;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return SoakLog.ERRORED;
		}
	}

	/** The CPU time this process has used, in milliseconds, or -1 where Java cannot say. */
	static long cpuMillis() {
		if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
			long nanos = os.getProcessCpuTime();
			return (nanos < 0) ? -1 : nanos / 1_000_000;
		}
		return -1;
	}

	/** The size of every {@code venue.etch} file in {@code home}: the store and anything a repair or compaction left. */
	static long storeBytes(Path home) {
		long total = 0;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(home, "venue.etch*")) {
			for (Path f : files) {
				if (Files.isRegularFile(f)) total += Files.size(f);
			}
		} catch (IOException e) {
			// a file that went away mid-count; the next sample counts again
		}
		return total;
	}

	private static LocalDate dayOf(long millis) {
		return Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate();
	}

	/** Writes the stop line, once, and nothing after it. The process is exiting by its own choice. */
	@Override
	public synchronized void close() {
		if (closed) return;
		if (tap != null) tap.uninstall();
		if (threads != null) threads.shutdownNow();
		record(SoakLog.STOP, "");
		closed = true;
	}

	/** The recorder's ear on the log: every event reaches {@link #note}. */
	private static final class Tap extends AppenderBase<ILoggingEvent> {

		private final SoakRecorder recorder;

		Tap(SoakRecorder recorder) {
			this.recorder = recorder;
			setName("TAU_SOAK");
		}

		void install() {
			if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext ctx)) return;
			setContext(ctx);
			start();
			ctx.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(this);
		}

		void uninstall() {
			if (LoggerFactory.getILoggerFactory() instanceof LoggerContext ctx) {
				ctx.getLogger(Logger.ROOT_LOGGER_NAME).detachAppender(this);
			}
			stop();
		}

		@Override
		protected void append(ILoggingEvent e) {
			if (e.getLevel().isGreaterOrEqual(Level.WARN)) {
				recorder.note(e.getLevel(), e.getLoggerName(), e.getFormattedMessage());
			}
		}
	}
}
