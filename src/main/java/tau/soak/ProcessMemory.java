package tau.soak;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * This process's resident memory, which Java has no portable call for: Linux's
 * {@code /proc/self/status}, {@code ps} on macOS and {@code tasklist} on
 * Windows. A system that does not answer gives {@link #UNKNOWN}, never a guess.
 */
public final class ProcessMemory {

	/** Resident size not known. */
	public static final long UNKNOWN = -1;
	private static final Pattern VM_RSS = Pattern.compile("(?m)^VmRSS:\\s*(\\d+)\\s*kB");
	private static final long TIMEOUT_SECONDS = 10;

	private ProcessMemory() {
	}

	/** This process's resident memory in bytes, or {@link #UNKNOWN}. */
	public static long current() {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		long pid = ProcessHandle.current().pid();
		try {
			if (os.contains("linux")) return fromProcStatus(Files.readString(Path.of("/proc/self/status")));
			if (os.contains("mac")) return fromPs(run(List.of("ps", "-o", "rss=", "-p", Long.toString(pid))));
			if (os.contains("windows")) {
				return fromTasklist(run(List.of("tasklist", "/FI", "PID eq " + pid, "/FO", "CSV", "/NH")));
			}
		} catch (IOException e) {
			return UNKNOWN;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return UNKNOWN;
		}
		return UNKNOWN;
	}

	/** {@code VmRSS} from the text of {@code /proc/self/status}. */
	static long fromProcStatus(String status) {
		Matcher m = VM_RSS.matcher(status);
		return m.find() ? Long.parseLong(m.group(1)) * 1024 : UNKNOWN;
	}

	/** {@code ps -o rss=}: kilobytes, alone on the line. */
	static long fromPs(String out) {
		String s = out.strip();
		return s.matches("\\d+") ? Long.parseLong(s) * 1024 : UNKNOWN;
	}

	/**
	 * {@code tasklist /FO CSV /NH}: the last quoted field is the memory in
	 * kilobytes, grouped by whatever separator the computer's language uses.
	 */
	static long fromTasklist(String out) {
		String line = out.strip();
		if (!line.startsWith("\"")) return UNKNOWN;
		int open = line.lastIndexOf(",\"");
		if (open < 0) return UNKNOWN;
		String digits = line.substring(open + 2).replaceAll("\\D", "");
		return digits.isEmpty() ? UNKNOWN : Long.parseLong(digits) * 1024;
	}

	private static String run(List<String> command) throws IOException, InterruptedException {
		// The answer is one short line, well inside the pipe's buffer, so waiting first
		// cannot block the command, and a command that hangs cannot hold the sampler.
		Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
		p.getOutputStream().close();
		if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
			p.destroyForcibly();
			return "";
		}
		return new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
	}
}
