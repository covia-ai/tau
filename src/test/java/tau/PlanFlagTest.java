package tau;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** With the plan off, the app has no plan at all: nothing to draw, nothing to call. */
class PlanFlagTest {

	@Test
	void offMeansNoPlanState(@TempDir Path home) {
		Tau app = new Tau(AppConfig.parse("{}", home), home.resolve("config.json"), Prefs.load(home));
		assertNull(app.planState());
	}
}
