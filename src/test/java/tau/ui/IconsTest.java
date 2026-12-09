package tau.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

/** The icon's two forms: the tile in colour, and the macOS template in black and alpha only. */
class IconsTest {

	@Test
	void theTileIsNavyAtItsCornerInsetAndTheTauSitsInTheMiddle() {
		BufferedImage icon = (BufferedImage) Icons.icon(256);
		int inside = icon.getRGB(256 / 10 + 20, 256 / 10 + 20);
		assertEquals(Icons.NAVY.getRGB(), inside, "the tile");
		assertEquals(0, icon.getRGB(2, 2) >>> 24, "the grid's margin is clear");
		assertNotEquals(Icons.NAVY.getRGB(), icon.getRGB(128, 90), "the τ's stem crosses the middle");
	}

	@Test
	void theTemplateIsBlackAndAlphaOnly() {
		for (boolean waiting : new boolean[] { false, true }) {
			BufferedImage t = (BufferedImage) Icons.template(32, waiting);
			int ink = 0;
			for (int x = 0; x < 32; x++) {
				for (int y = 0; y < 32; y++) {
					int p = t.getRGB(x, y);
					if ((p >>> 24) == 0) continue;
					ink++;
					assertEquals(0, p & 0xFFFFFF, "black at " + x + "," + y);
				}
			}
			assertTrue(ink > 50, "the τ is drawn");
		}
	}

	@Test
	void waitingAddsTheDot() {
		BufferedImage plain = (BufferedImage) Icons.icon(32), marked = (BufferedImage) Icons.marked(32);
		assertNotEquals(plain.getRGB(27, 5), marked.getRGB(27, 5), "the dot at the upper right");
		BufferedImage t = (BufferedImage) Icons.template(32, false), tw = (BufferedImage) Icons.template(32, true);
		int changed = 0;
		for (int x = 16; x < 32; x++) for (int y = 0; y < 16; y++) if (t.getRGB(x, y) != tw.getRGB(x, y)) changed++;
		assertTrue(changed > 10, "the template's dot, cut free of the τ, changes its upper right");
	}

	@Test
	void everyWindowSizeIsOffered() {
		assertEquals(8, Icons.appIcons().size());
	}
}
