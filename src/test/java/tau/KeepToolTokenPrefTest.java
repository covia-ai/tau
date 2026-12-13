package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

/**
 * The MCP bridge starts Tau unattended only when the owner keeps a login for
 * local tools, and it reads that before any store is open, from
 * prefs.properties. The store's flag is the source; the pref must follow it,
 * including after an earlier install's pref is adopted into the store. Each
 * test has a home of its own, so the tests run side by side.
 */
@Execution(ExecutionMode.CONCURRENT)
class KeepToolTokenPrefTest {

	@Test
	void anEarlierInstallsChoiceStillLetsTheBridgeStartTau(@TempDir Path home) throws Exception {
		Prefs.load(home).setBool(McpStartup.KEEP_TOOL_TOKEN_PREF, true);
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home.resolve("venue")))) {
			TauAdapter app = venue.tau();
			Tau.adoptKeepToolToken(Prefs.load(home), app);
			assertEquals(Boolean.TRUE, app.flag(TauAdapter.KEEP_TOOL_TOKEN), "adopted into the store");
			assertTrue(Prefs.load(home).getBool(McpStartup.KEEP_TOOL_TOKEN_PREF, false),
				"still readable before the store opens");
		}
	}

	@Test
	void theStoresChoiceWinsOverAnOlderPref(@TempDir Path home) throws Exception {
		Prefs.load(home).setBool(McpStartup.KEEP_TOOL_TOKEN_PREF, true);
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(home.resolve("venue")))) {
			TauAdapter app = venue.tau();
			app.saveFlag(TauAdapter.KEEP_TOOL_TOKEN, false);
			Tau.adoptKeepToolToken(Prefs.load(home), app);
			assertEquals(Boolean.FALSE, app.flag(TauAdapter.KEEP_TOOL_TOKEN));
			assertFalse(Prefs.load(home).getBool(McpStartup.KEEP_TOOL_TOKEN_PREF, true), "the pref follows the store");
		}
	}

	@Test
	void eachChangeIsMirrored(@TempDir Path home) {
		Tau.mirrorKeepToolToken(Prefs.load(home), true);
		assertTrue(Prefs.load(home).getBool(McpStartup.KEEP_TOOL_TOKEN_PREF, false));
		Tau.mirrorKeepToolToken(Prefs.load(home), false);
		assertFalse(Prefs.load(home).getBool(McpStartup.KEEP_TOOL_TOKEN_PREF, true));
	}
}
