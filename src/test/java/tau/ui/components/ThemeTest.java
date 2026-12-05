package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The contrast arithmetic behind Tau's derived colours: pure colour maths, no look and feel. */
class ThemeTest {

	/** The accents on offer in Settings → Theme, and a few pale ones an owner might choose. */
	private static final List<Color> ACCENTS = List.of(
		Color.decode("#72C0FD"), Color.decode("#6B46C1"), Color.decode("#3B82F6"), Color.decode("#14B8A6"), Color.decode("#3FB950"),
		Color.decode("#F59E0B"), Color.decode("#EC4899"), Color.decode("#FFFF00"), Color.decode("#FFFFFF"));

	@Test
	void contrastIsWcagRatio() {
		assertEquals(21.0, Theme.contrast(Color.BLACK, Color.WHITE), 0.01);
		assertEquals(21.0, Theme.contrast(Color.WHITE, Color.BLACK), 0.01);
		assertEquals(1.0, Theme.contrast(Color.RED, Color.RED), 0.0001);
		// The canonical checks: white on pure blue is 8.59:1, on #767676 is 4.54:1.
		assertEquals(8.59, Theme.contrast(Color.WHITE, Color.BLUE), 0.01);
		assertEquals(4.54, Theme.contrast(Color.WHITE, Color.decode("#767676")), 0.01);
	}

	@Test
	void skyFillsAsItIsWithDarkInk() {
		Theme.Primary p = Theme.primary(Color.decode("#72C0FD"), Theme.AA_CONTRAST);
		assertEquals(Color.decode("#72C0FD"), p.fill());
		assertEquals(Theme.INK, p.text());
		assertEquals(9.4, Theme.contrast(p.text(), p.fill()), 0.05);
		assertTrue(Theme.contrast(p.hover(), Color.BLACK) > Theme.contrast(p.fill(), Color.BLACK), "hover lighter");
		assertTrue(Theme.contrast(p.pressed(), Color.BLACK) < Theme.contrast(p.fill(), Color.BLACK), "pressed darker");
		// Higher contrast keeps the sky as it is: dark ink reaches AAA on it.
		assertEquals(Color.decode("#72C0FD"), Theme.primary(Color.decode("#72C0FD"), Theme.AAA_CONTRAST).fill());
	}

	@Test
	void aDarkAccentTakesWhiteAndAMidOneDarkensUntilWhiteReads() {
		Theme.Primary purple = Theme.primary(Color.decode("#6B46C1"), Theme.AA_CONTRAST);
		assertEquals(Color.decode("#6B46C1"), purple.fill(), "white reads on it as it is");
		assertEquals(Color.WHITE, purple.text());
		// Neither dark ink nor white reaches 4.5:1 on a mid grey: the fill darkens for white.
		Color mid = Color.decode("#777777");
		assertTrue(Theme.contrast(Theme.INK, mid) < Theme.AA_CONTRAST && Theme.contrast(Color.WHITE, mid) < Theme.AA_CONTRAST);
		Theme.Primary grey = Theme.primary(mid, Theme.AA_CONTRAST);
		assertEquals(Color.WHITE, grey.text());
		assertTrue(Theme.contrast(grey.fill(), Color.BLACK) < Theme.contrast(mid, Color.BLACK), "darkened");
	}

	@Test
	void everyPrimaryReadsOnItsFillUnderThePointerAndPressed() {
		List<Color> customs = List.of(Color.decode("#1A237E"), Color.decode("#777777"), Color.decode("#E0F7FA"));
		for (double target : List.of(Theme.AA_CONTRAST, Theme.AAA_CONTRAST)) {
			for (Color accent : java.util.stream.Stream.concat(ACCENTS.stream(), customs.stream()).toList()) {
				Theme.Primary p = Theme.primary(accent, target);
				for (Color fill : List.of(p.fill(), p.hover(), p.pressed())) {
					assertTrue(Theme.contrast(p.text(), fill) >= target,
						() -> accent + " at " + target + ": " + p.text() + " on " + fill + " reads at only " + Theme.contrast(p.text(), fill));
				}
			}
		}
	}

	@Test
	void everyAccentDarkensUntilWhiteReadsOnIt() {
		for (Color accent : ACCENTS) {
			Color dark = Theme.darkenFor(accent, Color.WHITE, Theme.AAA_CONTRAST);
			assertTrue(Theme.contrast(Color.WHITE, dark) >= Theme.AAA_CONTRAST,
				() -> accent + " darkened to " + dark + " reads at only " + Theme.contrast(Color.WHITE, dark));
		}
	}

	@Test
	void darkeningKeepsTheHue() {
		Color amber = Color.decode("#F59E0B");
		Color dark = Theme.darkenFor(amber, Color.WHITE, Theme.AAA_CONTRAST);
		float[] before = Color.RGBtoHSB(amber.getRed(), amber.getGreen(), amber.getBlue(), null);
		float[] after = Color.RGBtoHSB(dark.getRed(), dark.getGreen(), dark.getBlue(), null);
		assertEquals(before[0], after[0], 0.02, "hue");
		assertTrue(after[2] < before[2], "darker");
	}

	@Test
	void anAlreadyDarkColourIsLeftAlone() {
		Color navy = Color.decode("#101040");
		assertEquals(navy, Theme.darkenFor(navy, Color.WHITE, Theme.AAA_CONTRAST));
	}

	@Test
	void everyAccentReadsOnEitherGround() {
		Color darkPanel = Color.decode("#1E1E1E");
		Color lightPanel = Color.decode("#F2F2F2");
		for (Color accent : ACCENTS) {
			for (Color panel : List.of(darkPanel, lightPanel)) {
				Color ground = Theme.blend(panel, accent, 0.22f);
				Color text = Theme.readableOn(accent, Theme.AA_CONTRAST, ground);
				assertTrue(Theme.contrast(ground, text) >= Theme.AA_CONTRAST,
					() -> accent + " on " + ground + " became " + text + " at only " + Theme.contrast(ground, text));
				float[] before = Color.RGBtoHSB(accent.getRed(), accent.getGreen(), accent.getBlue(), null);
				float[] after = Color.RGBtoHSB(text.getRed(), text.getGreen(), text.getBlue(), null);
				// White and yellow have no hue to keep once they pass through grey or black.
				if (before[1] > 0.1f && after[1] > 0.1f) assertEquals(before[0], after[0], 0.02, "hue of " + accent);
			}
		}
	}

	@Test
	void readableMovesTowardsTheLightOnADarkGroundAndAwayOnALightOne() {
		Color purple = Color.decode("#6B46C1");
		Color onDark = Theme.readableOn(purple, Theme.AA_CONTRAST, Color.decode("#1E1E1E"));
		Color onLight = Theme.readableOn(purple, Theme.AA_CONTRAST, Color.decode("#F2F2F2"));
		// Lighter than the accent it started from on a dark ground, never lighter on a light one, and readable on each.
		assertTrue(Theme.contrast(onDark, Color.BLACK) > Theme.contrast(purple, Color.BLACK), "lighter");
		assertTrue(Theme.contrast(onLight, Color.BLACK) <= Theme.contrast(purple, Color.BLACK), "darker, or already readable");
		assertTrue(Theme.contrast(onDark, Color.decode("#1E1E1E")) >= Theme.AA_CONTRAST, "readable on dark");
		assertTrue(Theme.contrast(onLight, Color.decode("#F2F2F2")) >= Theme.AA_CONTRAST, "readable on light");
	}

	@Test
	void readableOnSeveralGroundsReadsOnTheHardest() {
		Color red = Color.decode("#E55353");
		// A dark panel and the lighter card on it; then a light panel and its darker card.
		List<List<Color>> sets = List.of(
			List.of(Color.decode("#1E1E1E"), Color.decode("#3A3A3A")),
			List.of(Color.decode("#F2F2F2"), Color.decode("#DCDCDC")));
		for (List<Color> grounds : sets) {
			Color text = Theme.readableOn(red, Theme.AA_CONTRAST, grounds.toArray(Color[]::new));
			for (Color g : grounds) {
				assertTrue(Theme.contrast(text, g) >= Theme.AA_CONTRAST, () -> text + " on " + g);
			}
		}
	}

	@Test
	void textKeepsItsSideOfAMidToneGround() {
		// On a mid-tone ground neither white nor black reaches 7:1; white text stays white rather than turning dark.
		Color mid = Color.decode("#4B6EAF");
		assertEquals(Color.WHITE, Theme.readableOn(Color.WHITE, Theme.AAA_CONTRAST, mid));
		// Dark text where black gets there stays on the dark side, though white would read a little better.
		Color ground = Color.decode("#757575");
		assertTrue(Theme.contrast(Color.WHITE, ground) > Theme.contrast(Color.BLACK, ground), "white reads better here");
		Color dark = Theme.readableOn(Color.decode("#303030"), Theme.AA_CONTRAST, ground);
		assertTrue(Theme.contrast(dark, ground) >= Theme.AA_CONTRAST);
		assertTrue(Color.RGBtoHSB(dark.getRed(), dark.getGreen(), dark.getBlue(), null)[2] < 0.2f, "still dark");
	}

	@Test
	void aColourThatAlreadyReadsIsLeftAlone() {
		Color white = Color.WHITE;
		assertEquals(white, Theme.readableOn(white, Theme.AA_CONTRAST, Color.decode("#1E1E1E"), Color.decode("#2B2B2B")));
	}

	@Test
	void aGroundStepsBackTowardsThePanelUntilTextReads() {
		Color panel = Color.decode("#1E1E1E");
		Color dim = Color.decode("#8A8A8A");
		Color card = Color.decode("#4A4A4A");
		assertTrue(Theme.contrast(dim, card) < Theme.AA_CONTRAST, "the card starts too light for the text");
		Color ground = Theme.readableGround(panel, card, Theme.AA_CONTRAST, Color.WHITE, dim);
		assertTrue(Theme.contrast(dim, ground) >= Theme.AA_CONTRAST);
		assertTrue(Theme.contrast(ground, panel) > 1.0, "still a step off the panel");
		assertEquals(card, Theme.readableGround(panel, card, Theme.AA_CONTRAST, Color.WHITE), "a card text reads on stays");
	}

	@Test
	void aTintFadesWhenItsTextCanGoNoFurther() {
		Color card = Color.decode("#545758");
		Color tint = new Color(0x7C, 0x6C, 0xF5, 56);
		assertTrue(Theme.contrast(Color.WHITE, Theme.over(tint, card)) < Theme.AAA_CONTRAST, "white falls short on the full tint");
		Color faded = Theme.readableTint(tint, Color.WHITE, Theme.AAA_CONTRAST, card);
		assertTrue(Theme.contrast(Color.WHITE, Theme.over(faded, card)) >= Theme.AAA_CONTRAST);
		assertTrue(faded.getAlpha() > 0 && faded.getAlpha() < tint.getAlpha(), "faded, not gone");
		assertEquals(tint, Theme.readableTint(tint, Color.WHITE, Theme.AA_CONTRAST, card), "a tint its text reads on stays");
	}

	@Test
	void aTranslucentColourShowsAsItsMixWithTheGround() {
		Color half = new Color(255, 255, 255, 128);
		Color shown = Theme.over(half, Color.BLACK);
		assertEquals(128, shown.getRed(), 1);
		assertEquals(255, shown.getAlpha());
		assertEquals(Color.RED, Theme.over(Color.RED, Color.BLUE));
	}
}
