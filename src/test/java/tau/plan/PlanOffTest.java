package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.AppConfig;

/** config.json's plan section: off unless turned on, and its parts read. */
class PlanOffTest {

	@Test
	void thePlanIsOffUnlessTheFileTurnsItOn(@TempDir Path home) {
		AppConfig c = AppConfig.parse("{}", home);
		assertFalse(c.plan().enabled());
		assertEquals(PlanSettings.DEFAULT_URL, c.plan().url());
		assertFalse(AppConfig.DEFAULT_TEMPLATE.contains("\"plan\""), "the template a new install gets leaves it out");
	}

	@Test
	void thePlanSectionIsRead(@TempDir Path home) {
		AppConfig c = AppConfig.parse("""
			{ plan: { enabled: true, url: "http://localhost:8090/", siteUrl: "https://site.example", name: "P" } }
			""", home);
		assertTrue(c.plan().enabled());
		assertEquals("http://localhost:8090/v1/tau", c.plan().modelBase());
		assertEquals("https://site.example/app/plan", c.plan().appLink("plan"));
		assertEquals("P", c.plan().name());
	}
}
