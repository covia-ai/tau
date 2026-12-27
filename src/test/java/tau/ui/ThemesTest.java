package tau.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;

import javax.swing.UIManager;

import org.junit.jupiter.api.Test;

import tau.ui.components.Tone;

/**
 * Every theme on offer in Settings installs with Tau's defaults over it. A
 * theme's own colours can refer to a key Tau sets: one of Tau's that refers
 * back makes a loop, which overflows the stack as the theme loads.
 */
@ChangesLook
@OnEventThread
class ThemesTest {

	@Test
	void everyThemeOnOfferInstalls() {
		LAF.init(null, LAF.DARK, null, false, null);
		for (LAF.Choice theme : List.copyOf(LAF.themes())) {
			LAF.init(theme.id(), null, null, false, null);
			assertEquals(theme.id(), LAF.current().id());
			assertNotNull(UIManager.getColor("Component.accentColor"), theme.name() + " has an accent");
			assertNotNull(Tone.REFUSED.border(), theme.name() + " outlines a refusal");
		}
	}
}
