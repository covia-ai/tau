package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import tau.AppConfig;

/**
 * The plan service is reached over https, or on this computer: signed calls and
 * the plan key are never sent in the clear to another host. A plain-http url
 * elsewhere leaves the plan off.
 */
class PlanSettingsTest {

	private static PlanSettings parse(String url) {
		return AppConfig.parse("{\"plan\":{\"enabled\":true,\"url\":\"" + url + "\"}}", Path.of("unused")).plan();
	}

	@Test
	void httpsOrThisComputerTurnsThePlanOn() {
		assertTrue(parse("https://plan.example").enabled());
		assertTrue(parse("http://localhost:8090").enabled());
		assertTrue(parse("http://127.0.0.1:8090").enabled());
		assertTrue(parse("http://[::1]:8090").enabled());
	}

	@Test
	void plainHttpToAnotherHostLeavesThePlanOff() {
		assertFalse(parse("http://plan.example").enabled());
		assertFalse(parse("http://localhost.example:8090").enabled(), "a name that only starts like this computer's");
		assertFalse(parse("ftp://plan.example").enabled());
		assertFalse(parse("not a url").enabled());
	}

	@Test
	void theCheckIsOnTheUrlAsGiven() {
		assertTrue(PlanSettings.reachableSafely("https://plan.example/"));
		assertFalse(PlanSettings.reachableSafely(null));
	}
}
