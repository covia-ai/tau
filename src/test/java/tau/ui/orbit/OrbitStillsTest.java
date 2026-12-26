package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;
import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Model;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.State;

/**
 * The launch stills: drawn by the map's own painter at both sizes, 1200 and
 * 2400 across at 1.91 to 1, each showing the amber pill for an agent waiting
 * on you, in both themes. Headless.
 */
@ReadsLook
@org.junit.jupiter.api.parallel.ResourceLock(OrbitStillsTest.FIELDS)
class OrbitStillsTest {

	/** The painter's field cache and its count: held while a test draws fields that another test counts. */
	static final String FIELDS = "tau.ui.orbit.OrbitPainter.fields";


	/** The demo's orbit: Scout waiting on you, notes-sync and writer on the token orbit, and the room launch-week. */
	static final Model SEED = new Model(List.of(
		new Planet("scout", "Scout", Kind.AGENT, State.WAITING, "your identity", "scout", null, null),
		Planet.of("notes-sync", Kind.CLIENT, "token notes-sync", "notes-sync", "notes-sync"),
		Planet.of("writer", Kind.CLIENT, "token writer", "writer", "writer"),
		Planet.of("launch-week", Kind.ROOM, "private room", "launch-week", null)), List.of());

	private static int amber(BufferedImage img, Palette p) {
		int n = 0;
		Color a = p.amber();
		for (int y = 0; y < img.getHeight(); y += 2) {
			for (int x = 0; x < img.getWidth(); x += 2) {
				int c = img.getRGB(x, y);
				if (Math.abs(((c >> 16) & 255) - a.getRed()) < 6 && Math.abs(((c >> 8) & 255) - a.getGreen()) < 6
					&& Math.abs((c & 255) - a.getBlue()) < 6) n++;
			}
		}
		return n;
	}

	@Test
	void bothSizesShowTheWaitingPillInBothThemes() {
		for (Palette p : new Palette[] { Palette.DARK, Palette.LIGHT }) {
			BufferedImage small = OrbitPainter.renderHero(1200, p, SEED, null), large = OrbitPainter.renderHero(2400, p, SEED, null);
			assertEquals(1200, small.getWidth());
			assertEquals(630, small.getHeight());
			assertEquals(2400, large.getWidth());
			assertEquals(1260, large.getHeight());
			assertTrue(amber(small, p) > 40, "the social card shows the waiting pill");
			assertTrue(amber(large, p) > 40, "the site hero shows the waiting pill");
		}
	}

	@Test
	void theStillsAreTheMapsOwnPainting() {
		BufferedImage hero = OrbitPainter.renderHero(1200, Palette.DARK, SEED, null);
		BufferedImage still = OrbitPainter.renderStill(600, 315, 2, Palette.DARK, SEED);
		for (int y = 0; y < hero.getHeight(); y += 7) {
			for (int x = 0; x < hero.getWidth(); x += 7) assertEquals(still.getRGB(x, y), hero.getRGB(x, y), "no edits at " + x + "," + y);
		}
	}
}
