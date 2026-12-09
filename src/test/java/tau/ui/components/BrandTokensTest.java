package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import javax.swing.UIManager;

import org.junit.jupiter.api.Test;

import tau.ui.ChangesLook;
import tau.ui.LAF;

/**
 * Tau Dark and Tau Light install their own colour roles over FlatLaf's and
 * Tau's shared defaults, every text role reads at WCAG AA on every
 * ground it sits on, and the pair rules hold: only dark ink on amber, dark
 * ink on the sky fill (never white), Refused never red.
 */
@ChangesLook
class BrandTokensTest {

	private static final Color NAVY = Color.decode("#1E2642");
	private static final Color NIGHT = Color.decode("#0E1322");
	private static final Color AMBER = Color.decode("#F2AE30");
	private static final Color SKY = Color.decode("#72C0FD");

	@Test
	void tauDarkIsTheDefaultAndHasTheNightField() {
		assertEquals(LAF.TAU_DARK, LAF.defaultTheme(LAF.DARK));
		assertEquals(LAF.TAU_LIGHT, LAF.defaultTheme(LAF.LIGHT));
		LAF.init(null, LAF.DARK, null, false, null);
		assertEquals(LAF.TAU_DARK, LAF.current().id());
		assertRgb("#0E1322", Theme.panel());
		assertRgb("#0A0E1A", Theme.sidebar());
		assertRgb("#121829", Theme.chrome());
		assertRgb("#151B2E", Theme.card());
		assertRgb("#1C2440", Theme.codeBackground());
		assertRgb("#EEF3FB", Theme.foreground());
		assertRgb("#8FCDFD", Theme.link());
		assertRgb("#8FCDFD", Theme.accentText());
		assertRgb("#F2AE30", Theme.localNode());
		assertRgb("#F2AE30", Theme.countPill());
		assertRgb("#0E1322", Theme.countPillText());
		assertRgb("#72C0FD", Theme.accent());
		assertRgb("#72C0FD", Theme.primaryFill());
		assertRgb("#0E1322", Theme.primaryText());
		assertRgb("#72C0FD", Theme.accentEdge());
		assertRgb("#72C0FD", Theme.sidebarBar());
		assertRgb("#5E6A88", UIManager.getColor("Component.borderColor"));
		assertRgb("#3D8FD9", Theme.characterShadow());
		assertRgb("#BDE3FF", Theme.sparkGlow());
		assertFalse(Theme.sidebarSelectedFilled(), "the active item is its edge and bold text");
		assertEquals(20, Theme.cardArc());
	}

	@Test
	void tauLightIsTheGoldFamilyWithSkyActions() {
		LAF.init(null, LAF.LIGHT, null, false, null);
		assertEquals(LAF.TAU_LIGHT, LAF.current().id());
		assertRgb("#FFFFFF", Theme.panel());
		assertRgb("#FDF6E7", Theme.sidebar());
		assertRgb("#FBEBC9", Theme.chrome());
		assertRgb("#F4F9FE", Theme.warmSurface());
		assertRgb("#FFFFFF", Theme.card());
		assertRgb("#1E2642", Theme.foreground());
		assertRgb("#1D64A6", Theme.link());
		assertRgb("#1D64A6", Theme.localNode());
		assertRgb("#1E2642", Theme.countPill());
		assertRgb("#F2AE30", Theme.countPillText());
		assertRgb("#72C0FD", Theme.primaryFill());
		assertRgb("#0E1322", Theme.primaryText());
		assertRgb("#1D64A6", Theme.accentEdge());
		assertRgb("#1D64A6", Theme.sidebarBar());
		assertRgb("#D6ECFE", UIManager.getColor("List.selectionBackground"));
		assertFalse(Theme.sidebarSelectedFilled(), "the active item is its edge and bold text");
	}

	@Test
	void everyTextRoleReadsOnEveryGroundInBothTauThemes() {
		for (String id : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			LAF.init(id, null, null, false, null);
			Map<String, Color> grounds = new LinkedHashMap<>();
			grounds.put("panel", Theme.panel());
			grounds.put("sidebar", Theme.sidebar());
			grounds.put("chrome", Theme.chrome());
			grounds.put("warm surface", Theme.warmSurface());
			grounds.put("card", Theme.card());
			grounds.put("sidebar active item", Theme.sidebarSelected());
			for (Map.Entry<String, Color> g : grounds.entrySet()) {
				assertReads(id, "text on " + g.getKey(), Theme.foreground(), g.getValue());
				assertReads(id, "muted text on " + g.getKey(), Theme.muted(), g.getValue());
			}
			// Links sit on content, cards and the warm surface; never on amber.
			for (String where : List.of("panel", "card", "warm surface")) {
				assertReads(id, "link on " + where, Theme.link(), grounds.get(where));
			}
			assertReads(id, "primary text on its fill", Theme.primaryText(), Theme.primaryFill());
			assertReads(id, "primary text on its hover fill", Theme.primaryText(), UIManager.getColor("Tau.primary.hoverBackground"));
			assertReads(id, "primary text on its pressed fill", Theme.primaryText(), UIManager.getColor("Tau.primary.pressedBackground"));
			assertReads(id, "accent text on the panel", Theme.accentText(), Theme.panel());
			assertReads(id, "accent text on its tint", Theme.accentText(), Theme.blend(Theme.panel(), Theme.accent(), 0.22f));
			assertReads(id, "count pill", Theme.countPillText(), Theme.countPill());
			for (Tone t : List.of(Tone.RUNNING, Tone.SIGNED, Tone.WAITING, Tone.REFUSED)) {
				assertReads(id, t + " label", t.text(), t.tint());
			}
			// The accent edge (the sidebar's active bar, the tab underline) and the focus ring are non-text: 3:1.
			for (String where : List.of("panel", "card", "sidebar")) {
				assertTrue(Theme.contrast(Theme.sidebarBar(), grounds.get(where)) >= 3.0, id + " sidebar bar on " + where);
			}
			assertTrue(Theme.contrast(UIManager.getColor("Component.focusColor"), Theme.panel()) >= 3.0, id + " focus");
		}
	}

	@Test
	void pairRulesHold() {
		for (String id : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
			LAF.init(id, null, null, false, null);
			// Only dark ink on amber: navy on Light, the night ink on Dark.
			assertRgb("#F2AE30", Tone.WAITING.tint());
			assertTrue(Tone.WAITING.text().getRGB() == NAVY.getRGB() || Tone.WAITING.text().getRGB() == NIGHT.getRGB(),
				id + " waiting text is dark ink");
			if (Theme.countPill().getRGB() == AMBER.getRGB()) assertRgb("#0E1322", Theme.countPillText());
			// Never white on sky: the sky fill carries dark ink.
			assertEquals(SKY.getRGB(), Theme.primaryFill().getRGB(), id);
			assertNotEquals(Color.WHITE.getRGB(), Theme.primaryText().getRGB(), id);
			// The sky fill is never body text on white.
			if (Theme.panel().getRGB() == Color.WHITE.getRGB()) assertNotEquals(SKY.getRGB(), Theme.link().getRGB(), id);
			// Refused is calm: outlined, never in the error colour.
			assertNotNull(Tone.REFUSED.border(), id + " refused outline");
			assertNotEquals(Theme.error().getRGB(), Tone.REFUSED.text().getRGB(), id);
			assertNotEquals(Theme.error().getRGB(), Tone.REFUSED.tint().getRGB(), id);
			assertNull(Tone.WAITING.border(), id);
		}
	}

	@Test
	void everyAccentOnOfferStillGivesAReadablePrimary() {
		for (String hex : List.of("#72C0FD", "#3B82F6", "#14B8A6", "#3FB950", "#F59E0B", "#EC4899", "#FFFF00")) {
			for (String id : List.of(LAF.TAU_DARK, LAF.TAU_LIGHT)) {
				LAF.init(id, null, hex, false, null);
				assertReads(id + " " + hex, "text on the primary fill", Theme.primaryText(), Theme.primaryFill());
			}
		}
	}

	@Test
	void otherThemesKeepTheirOwnGroundsButGetEveryRole() {
		LAF.init(LAF.FLAT_DARK, LAF.DARK, null, false, null);
		assertNotEquals(NIGHT.getRGB(), Theme.panel().getRGB(), "FlatLaf Dark keeps its own field");
		List<Supplier<Color>> roles = List.of(Theme::sidebar, Theme::chrome, Theme::card, Theme::warmSurface,
			Theme::link, Theme::linkUnderline, Theme::countPill, Theme::countPillText, Theme::localNode, Theme::yours);
		for (Supplier<Color> r : roles) assertNotNull(r.get());
		for (Tone t : Tone.values()) {
			assertNotNull(t.tint(), t.name());
			assertNotNull(t.text(), t.name());
		}
		// A status icon's colour derived from the theme (FlatLaf's shade() and tint()) is read as a colour
		for (String s : List.of("running", "signed", "waiting", "refused", "timedout")) {
			assertNotNull(javax.swing.UIManager.getColor("Tau.status." + s + ".iconColor"), s);
		}
	}

	@Test
	void aRefusalMustNameItsCapability() {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		assertEquals("Refused: billing.write", StatusBadge.refused("billing.write").getText());
		org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> StatusBadge.refused(" "));
		assertEquals("Waiting on you", StatusBadge.waiting().getText());
	}

	private static void assertReads(String theme, String what, Color text, Color ground) {
		double c = Theme.contrast(text, ground);
		assertTrue(c >= Theme.AA_CONTRAST, () -> theme + ": " + what + " reads at only " + String.format("%.2f", c) + ":1");
	}

	private static void assertRgb(String hex, Color c) {
		assertEquals(Color.decode(hex).getRGB() & 0xFFFFFF, c.getRGB() & 0xFFFFFF,
			() -> "expected " + hex + " but was " + String.format("#%06X", c.getRGB() & 0xFFFFFF));
	}
}
