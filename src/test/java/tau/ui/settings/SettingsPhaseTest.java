package tau.ui.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.LAF;
import tau.ui.ReadsLook;
import tau.ui.settings.SettingsScreen.Tab;

/**
 * Settings: the sections in their order, search by name or by what is on a
 * page, and Match the system resolving to a mode. Headless.
 */
@ReadsLook
class SettingsPhaseTest {

	@Test
	void sectionsComeInTheirOrder() {
		assertEquals(List.of(Tab.PROFILE, Tab.MODEL, Tab.PLAN, Tab.PEERS, Tab.TREASURY, Tab.GENERAL, Tab.THEME,
			Tab.INTEGRATIONS, Tab.SCHEDULE, Tab.FEEDBACK, Tab.JOBS, Tab.SECRETS, Tab.VAULT, Tab.ACCESS, Tab.DEVELOPER), Arrays.asList(Tab.values()));
	}

	@Test
	void searchFindsASectionByWhatIsOnIt() {
		assertTrue(SettingsScreen.matches(Tab.GENERAL, "lock"));
		assertTrue(SettingsScreen.matches(Tab.VAULT, "passphrase"));
		assertTrue(SettingsScreen.matches(Tab.ACCESS, "Token"));
		assertTrue(SettingsScreen.matches(Tab.TREASURY, "budget"));
		assertTrue(SettingsScreen.matches(Tab.MODEL, "Models"));
		assertFalse(SettingsScreen.matches(Tab.THEME, "discord"));
		for (Tab t : Tab.values()) assertTrue(SettingsScreen.matches(t, ""), "an empty search shows " + t);
	}

	/** Match the system asks the operating system, which no test controls, so only a chosen mode is checked. */
	@Test
	void aChosenModeIsTheModeInEffect() {
		assertEquals(LAF.LIGHT, LAF.effective(LAF.LIGHT));
		assertEquals(LAF.DARK, LAF.effective(LAF.DARK));
	}
}
