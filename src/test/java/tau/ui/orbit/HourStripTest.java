package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;

/**
 * The Record's hour strip: hours are found where they are drawn, a second
 * choice of the same hour or Esc shows all again, its words read the count,
 * and an hour that ended badly draws its notch. Headless.
 */
@ReadsLook
class HourStripTest {

	@Test
	void anHourIsFoundWhereItIsDrawn() {
		double w = 20 + 24 * 30 + 20;
		assertEquals(0, HourStrip.hourAt(21, w));
		assertEquals(23, HourStrip.hourAt(w - 21, w));
		assertEquals(-1, HourStrip.hourAt(5, w), "the margin is no hour");
	}

	@Test
	void choosingTellsTheScreenAndNoneShowsAllAgain() {
		HourStrip strip = new HourStrip();
		List<Integer> told = new ArrayList<>();
		strip.onSelect(told::add);
		strip.choose(14);
		strip.choose(14);
		strip.choose(-1);
		assertEquals(List.of(14, -1), told, "choosing the same hour again changes nothing");
		assertTrue(strip.getAccessibleContext().getAccessibleName().startsWith("Today by hour: 0 entries"));
	}

	@Test
	void itsWordsReadTheCount() {
		int[] e = new int[24], f = new int[24];
		e[9] = 1;
		e[14] = 23;
		f[14] = 2;
		HourStrip.Model m = new HourStrip.Model(e, f);
		assertEquals("09:00 to 10:00 · 1 entry", HourStrip.words(m, 9));
		assertEquals("14:00 to 15:00 · 23 entries · 2 failed", HourStrip.words(m, 14));
		assertEquals("23:00 to 00:00", HourStrip.span(23));
	}

	@Test
	void anHourThatEndedBadlyDrawsItsNotch() {
		int[] e = new int[24], f = new int[24];
		e[10] = 4;
		f[10] = 1;
		OrbitPainter.Palette p = OrbitPainter.Palette.DARK;
		BufferedImage img = new BufferedImage(760, HourStrip.HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		HourStrip.paint(g, new HourStrip.Model(e, f), p, java.awt.Color.WHITE, 760, HourStrip.HEIGHT, -1, -1, false);
		g.dispose();
		double slot = (760 - 2 * HourStrip.PAD) / 24, base = HourStrip.HEIGHT - HourStrip.LABELS - HourStrip.NOTCH - 2;
		int x = (int) (HourStrip.PAD + 10.5 * slot), y = (int) (base + 3);
		assertEquals(p.refused().getRGB(), img.getRGB(x, y), "the notch wears the refused colour");
		assertEquals(0, img.getRGB((int) (HourStrip.PAD + 11.5 * slot), y) >>> 24, "an hour without failures has none");
	}
}
