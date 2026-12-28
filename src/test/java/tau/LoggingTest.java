package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ServiceLoader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.Configurator;
import ch.qos.logback.classic.spi.Configurator.ExecutionStatus;
import ch.qos.logback.classic.util.LogbackMDCAdapter;
import covia.venue.Audit;
import covia.venue.server.RequestLog;

/** The app's log files, in a logging context of the test's own. */
class LoggingTest {

	@TempDir
	Path logs;

	@Test
	void eachKindOfLineGoesToItsOwnFile() throws Exception {
		LoggerContext context = new LoggerContext();
		context.setMDCAdapter(new LogbackMDCAdapter()); // as the logging library does for a process's own
		try {
			Logging.toFiles(context, logs);
			context.getLogger("tau.Somewhere").info("an ordinary line");
			context.getLogger(Audit.LOGGER).atInfo().addKeyValue("ip", "192.0.2.7").log("auth.failure");
			context.getLogger(RequestLog.LOGGER).atInfo().addKeyValue("path", "/api/v1/status").log("request");
		} finally {
			context.stop();
		}
		String app = Files.readString(logs.resolve("tau.log")), audit = Files.readString(logs.resolve("audit.log")),
			access = Files.readString(logs.resolve("access.log"));
		assertTrue(app.contains("an ordinary line"), app);
		assertFalse(app.contains("auth.failure") || app.contains("request"), app);
		// Covia logs the details as key-values, not only the event's name.
		assertTrue(audit.contains("auth.failure") && audit.contains("192.0.2.7"), audit);
		assertTrue(access.contains("/api/v1/status"), access);
		assertFalse(audit.contains("request") || access.contains("auth.failure"), audit + access);
	}

	@Test
	void aProcessThatIsNotTheAppIsSetUpAsUsual() {
		Configurator found = ServiceLoader.load(Configurator.class).stream().map(ServiceLoader.Provider::get)
			.filter(Logging.class::isInstance).findFirst().orElseThrow();
		assertEquals(ExecutionStatus.INVOKE_NEXT_IF_ANY, found.configure(new LoggerContext()));
	}
}
