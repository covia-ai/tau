package tau.soak;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The soak's two files in {@code <data folder>/soak/}: {@value #SAMPLES}, one
 * row a minute, and {@value #EVENTS}, one row for each thing that happened.
 * Both are tab-separated text with a header, so a spreadsheet opens them as
 * they are, and both are only ever appended to.
 */
public final class SoakLog {

	/** The folder beside the store that holds everything the soak writes. */
	public static final String FOLDER = "soak";
	public static final String SAMPLES = "samples.tsv";
	public static final String EVENTS = "events.tsv";

	/** Event kinds. */
	public static final String START = "start", STOP = "stop", FREEZE = "freeze", FREEZE_END = "freeze-end",
		GAP = "gap", REPAIR = "repair", FORK = "fork", ERROR = "error", SILENT = "venue-silent",
		ANSWERING = "venue-answering";

	/** How the venue answered its status route: it did; nothing listened; no answer in time; another status; another failure. */
	public static final String UP = "up", REFUSED = "refused", TIMEOUT = "timeout", ERRORED = "error";

	static final String SAMPLES_HEADER = "utc\tpid\theap_used\theap_max\trss\tthreads\tstore\tvenue\tevent_thread_max_ms\tcpu_ms";
	static final String EVENTS_HEADER = "utc\tpid\tkind\tdetail";

	/**
	 * One minute's sample: the process, its heap in use and its ceiling, its
	 * resident memory ({@link ProcessMemory#UNKNOWN} when the system would not
	 * say), its threads, the store's size, how the venue answered
	 * ({@link #UP}, or why not), the longest the event thread took to answer a
	 * ping since the last sample, and the CPU time the process has used, in
	 * milliseconds (-1 when Java cannot say).
	 */
	public record Sample(Instant utc, long pid, long heapUsed, long heapMax, long rss, int threads, long store,
			String venueState, long eventThreadMaxMillis, long cpuMillis) {

		/** A sample that only says whether the venue answered, with no CPU time. */
		public Sample(Instant utc, long pid, long heapUsed, long heapMax, long rss, int threads, long store,
				boolean venue, long eventThreadMaxMillis) {
			this(utc, pid, heapUsed, heapMax, rss, threads, store, venue ? UP : ERRORED, eventThreadMaxMillis, -1);
		}

		/** Whether the venue answered. */
		public boolean venue() {
			return UP.equals(venueState);
		}

		String row() {
			return utc + "\t" + pid + "\t" + heapUsed + "\t" + heapMax + "\t" + rss + "\t" + threads + "\t" + store
				+ "\t" + oneLine(venueState) + "\t" + eventThreadMaxMillis + "\t" + cpuMillis;
		}

		static Sample parse(String[] f) {
			return new Sample(Instant.parse(f[0]), Long.parseLong(f[1]), Long.parseLong(f[2]), Long.parseLong(f[3]),
				Long.parseLong(f[4]), Integer.parseInt(f[5]), Long.parseLong(f[6]), f[7], Long.parseLong(f[8]),
				Long.parseLong(f[9]));
		}
	}

	/** One thing that happened: its {@code kind} and a line of {@code detail}. */
	public record Entry(Instant utc, long pid, String kind, String detail) {

		String row() {
			return utc + "\t" + pid + "\t" + kind + "\t" + oneLine(detail);
		}

		static Entry parse(String[] f) {
			return new Entry(Instant.parse(f[0]), Long.parseLong(f[1]), f[2], f.length > 3 ? f[3] : "");
		}
	}

	private final Path folder;

	private SoakLog(Path folder) {
		this.folder = folder;
	}

	/** The soak files of the data folder {@code home}, made if absent. */
	public static SoakLog open(Path home) throws IOException {
		Path folder = home.resolve(FOLDER);
		Files.createDirectories(folder);
		return new SoakLog(folder);
	}

	/** The soak files of {@code home}, or null when no soak was ever recorded there. Makes nothing. */
	public static SoakLog existing(Path home) {
		Path folder = home.resolve(FOLDER);
		return Files.isRegularFile(folder.resolve(EVENTS)) ? new SoakLog(folder) : null;
	}

	public Path folder() {
		return folder;
	}

	public synchronized void sample(Sample s) throws IOException {
		append(SAMPLES, SAMPLES_HEADER, s.row());
	}

	/** Several samples in one write. */
	public synchronized void samples(List<Sample> list) throws IOException {
		if (list.isEmpty()) return;
		StringBuilder rows = new StringBuilder();
		for (Sample s : list) rows.append(rows.isEmpty() ? "" : "\n").append(s.row());
		append(SAMPLES, SAMPLES_HEADER, rows.toString());
	}

	public synchronized void event(Entry e) throws IOException {
		append(EVENTS, EVENTS_HEADER, e.row());
	}

	public List<Sample> samples() throws IOException {
		List<Sample> out = new ArrayList<>();
		for (String[] f : rows(SAMPLES)) {
			// A row cut short by a crash mid-write is skipped, never a reason to give up.
			if (f.length >= 10) {
				try {
					out.add(Sample.parse(f));
				} catch (RuntimeException e) {
					// skip it
				}
			}
		}
		return out;
	}

	public List<Entry> events() throws IOException {
		List<Entry> out = new ArrayList<>();
		for (String[] f : rows(EVENTS)) {
			if (f.length >= 3) {
				try {
					out.add(Entry.parse(f));
				} catch (RuntimeException e) {
					// skip it
				}
			}
		}
		return out;
	}

	private List<String[]> rows(String name) throws IOException {
		Path file = folder.resolve(name);
		if (!Files.isRegularFile(file)) return List.of();
		List<String[]> out = new ArrayList<>();
		boolean header = true;
		for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
			if (header) {
				header = false;
				continue;
			}
			if (!line.isBlank()) out.add(line.split("\t", -1));
		}
		return out;
	}

	private void append(String name, String header, String row) throws IOException {
		Path file = folder.resolve(name);
		String text = (Files.exists(file) ? "" : header + "\n") + row + "\n";
		Files.writeString(file, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
	}

	/** {@code text} on one line, with no tabs, so it fits a row. */
	static String oneLine(String text) {
		if (text == null) return "";
		return text.replaceAll("[\\t\\r\\n]+", " ").strip();
	}
}
