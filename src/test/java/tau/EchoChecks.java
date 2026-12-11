package tau;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.AppenderBase;

/**
 * For tests of a stub that echoes the secret it was sent: the forms an echo
 * carries it in, a check that none is in some text, and the log lines
 * written meanwhile. Each test uses a key of its own, so lines other classes
 * log in parallel never match.
 */
public final class EchoChecks {

	private EchoChecks() {
	}

	/** What an echoing server says back: the header as it came, and the key URL-encoded, base64 and as basic auth. */
	public static String echo(String header, String key, String query) {
		String k = (key == null) ? "" : key;
		return "header=" + header + " query=" + query
			+ " url=" + URLEncoder.encode(k, StandardCharsets.UTF_8)
			+ " b64=" + Base64.getEncoder().encodeToString(k.getBytes(StandardCharsets.UTF_8))
			+ " basic=Basic " + Base64.getEncoder().encodeToString(("someone:" + k).getBytes(StandardCharsets.UTF_8));
	}

	/** The forms of {@code key} that must never come back. */
	public static List<String> forms(String key) {
		return List.of(key, URLEncoder.encode(key, StandardCharsets.UTF_8),
			Base64.getEncoder().encodeToString(key.getBytes(StandardCharsets.UTF_8)),
			Base64.getEncoder().encodeToString(("someone:" + key).getBytes(StandardCharsets.UTF_8)));
	}

	/** Fails when {@code text} holds {@code key} in any of its forms. */
	public static void assertNoKey(String what, String text, String key) {
		if (text == null) return;
		for (String f : forms(key)) assertFalse(text.contains(f), what + " holds the key as " + f + ": " + text);
	}

	/** The log lines, with any stack trace's messages, written while open. */
	public static final class Logs extends AppenderBase<ILoggingEvent> implements AutoCloseable {
		private final List<String> lines = new CopyOnWriteArrayList<>();
		private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

		public Logs() {
			setContext(root.getLoggerContext());
			start();
			root.addAppender(this);
		}

		@Override
		protected void append(ILoggingEvent e) {
			StringBuilder b = new StringBuilder(e.getFormattedMessage());
			for (IThrowableProxy t = e.getThrowableProxy(); t != null; t = t.getCause()) b.append(" | ").append(t.getMessage());
			lines.add(b.toString());
		}

		public String all() {
			return String.join("\n", lines);
		}

		@Override
		public void close() {
			root.detachAppender(this);
			stop();
		}
	}
}
