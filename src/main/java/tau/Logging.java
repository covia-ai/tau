package tau;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.encoder.PatternLayoutEncoder;
import ch.qos.logback.classic.spi.Configurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.rolling.RollingFileAppender;
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy;
import ch.qos.logback.core.spi.ContextAwareBase;
import ch.qos.logback.core.util.FileSize;

/**
 * The app's logging: the console, and files under the data folder that roll
 * over daily and are deleted as they age. Set up here rather than from a
 * logback.xml, which takes a quarter of a second to read before the window can
 * show.
 *
 * <p>Logback finds this class as a {@link Configurator} the moment the first
 * logger is made. In a process that has not said it {@link #ofTheApp is the
 * app} it stands aside, for the logback.xml or logback-test.xml on the
 * classpath to count as usual.
 */
public final class Logging extends ContextAwareBase implements Configurator {

	private static final String CONSOLE = "%date{HH:mm:ss.SSS} %-5level %logger{30} - %msg%n";
	private static final String LINE = "%date{yyyy-MM-dd'T'HH:mm:ss.SSSX, UTC} %-5level [%thread] %logger{36} - %msg%n";
	/** Covia's audit and access lines: the message is only the event's name, and its details are key-values. */
	private static final String EVENT = "%date{yyyy-MM-dd'T'HH:mm:ss.SSSX, UTC} %msg %kvp%n";

	private static volatile boolean app;

	/** This process is the app: its first logger writes to the console alone, until {@link #toFiles}. Before any logger is made. */
	static void ofTheApp() {
		app = true;
	}

	@Override
	public ExecutionStatus configure(LoggerContext context) {
		if (!app) return ExecutionStatus.INVOKE_NEXT_IF_ANY;
		toConsole(context);
		return ExecutionStatus.DO_NOT_INVOKE_NEXT_IF_ANY;
	}

	/** Logs to the console and to {@code logs} in {@code home}, whatever was set up before. */
	static void toFiles(Path home) {
		Path logs = ((home != null) ? home.toAbsolutePath().normalize() : AppConfig.HOME).resolve("logs");
		try {
			Files.createDirectories(logs);
		} catch (IOException e) {
			System.err.println(APP_NAME + ": could not create log directory: " + e);
		}
		try {
			LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
			context.reset();
			toConsole(context);
			toFiles(context, logs);
		} catch (RuntimeException e) {
			System.err.println(APP_NAME + ": logging configuration failed: " + e);
		}
	}

	/** Adds the files in {@code logs}; package-visible for its test. */
	static void toFiles(LoggerContext context, Path logs) {
		context.getLogger(Logger.ROOT_LOGGER_NAME).addAppender(file(context, logs, "tau", LINE, 7, "100MB"));
		// Covia's security audit trail and per-request access lines, switched on
		// by Tau's venue defaults (AppConfig), each kept in a file of its own.
		alone(context, "AUDIT", file(context, logs, "audit", EVENT, 30, "100MB"));
		alone(context, "ACCESS", file(context, logs, "access", EVENT, 7, "50MB"));
	}

	private static void toConsole(LoggerContext context) {
		ConsoleAppender<ILoggingEvent> console = new ConsoleAppender<>();
		console.setName("STDOUT");
		console.setContext(context);
		console.setEncoder(encoder(context, CONSOLE));
		console.start();
		Logger root = context.getLogger(Logger.ROOT_LOGGER_NAME);
		root.setLevel(Level.INFO);
		root.addAppender(console);
		for (String busy : new String[] { "io.javalin", "org.eclipse.jetty", "dev.langchain4j" }) {
			context.getLogger(busy).setLevel(Level.WARN);
		}
		// Spurious noise from the MCP SDK's reactive plumbing (as in covia.jar)
		for (String noise : new String[] { "io.modelcontextprotocol", "reactor.core.publisher" }) {
			context.getLogger(noise).setLevel(Level.OFF);
		}
	}

	/** What {@code logger} is told goes to {@code to} and nowhere else. */
	private static void alone(LoggerContext context, String logger, Appender<ILoggingEvent> to) {
		Logger l = context.getLogger(logger);
		l.setLevel(Level.INFO);
		l.setAdditive(false);
		l.addAppender(to);
	}

	/** {@code name}.log in {@code logs}, a new one each day or 10 MB, the old ones kept for {@code days} and up to {@code all} in total. */
	private static Appender<ILoggingEvent> file(LoggerContext context, Path logs, String name, String pattern, int days, String all) {
		RollingFileAppender<ILoggingEvent> file = new RollingFileAppender<>();
		file.setName(name);
		file.setContext(context);
		file.setFile(logs.resolve(name + ".log").toString());
		SizeAndTimeBasedRollingPolicy<ILoggingEvent> rolling = new SizeAndTimeBasedRollingPolicy<>();
		rolling.setContext(context);
		rolling.setParent(file);
		rolling.setFileNamePattern(logs.resolve(name).toString().replace('\\', '/') + ".%d{yyyy-MM-dd}.%i.log");
		rolling.setMaxFileSize(FileSize.valueOf("10MB"));
		rolling.setMaxHistory(days);
		rolling.setTotalSizeCap(FileSize.valueOf(all));
		rolling.start();
		file.setRollingPolicy(rolling);
		file.setEncoder(encoder(context, pattern));
		file.start();
		return file;
	}

	private static PatternLayoutEncoder encoder(LoggerContext context, String pattern) {
		PatternLayoutEncoder encoder = new PatternLayoutEncoder();
		encoder.setContext(context);
		encoder.setPattern(pattern);
		encoder.start();
		return encoder;
	}
}
