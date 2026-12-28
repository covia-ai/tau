package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Preferences while one instance of Tau takes over from another, both with the file read before the other's last save. */
class PrefsTest {

	@Test
	void takesWhatTheOtherSavedAndKeepsWhatWasChosenHere(@TempDir Path home) {
		Prefs old = Prefs.load(home);
		old.setString("ui.window.bounds", "1,1,800,600");
		old.setBool("startup.atSignIn", true);

		Prefs ours = Prefs.load(home);
		ours.setBool("startup.takeOver", true);
		ours.setBool("startup.atSignIn", false);
		old.setString("ui.window.bounds", "20,30,900,700");

		ours.takeSaved("ui.window.");
		for (Prefs p : new Prefs[] { ours, Prefs.load(home) }) {
			assertEquals("20,30,900,700", p.getString("ui.window.bounds", null));
			assertEquals("true", p.getString("startup.takeOver", null));
			assertEquals("false", p.getString("startup.atSignIn", null));
		}
	}
}
