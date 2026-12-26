package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;
import tau.ui.orbit.FirstRunOrbit.Stage;
import tau.ui.orbit.OrbitPainter.Palette;

/**
 * The orbit onboarding builds: each stage adds its mark and nothing else,
 * a new mark draws in over a quarter second (at once with reduced motion),
 * the name follows the typing, and no planet is ever drawn. Headless.
 */
@ReadsLook
class FirstRunOrbitTest {

	private static final int W = FirstRunOrbit.WIDTH, H = FirstRunOrbit.HEIGHT;

	private static BufferedImage frame(Palette p, Stage stage, double drawn, String name) {
		BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		FirstRunOrbit.paint(g, p, W, H, stage, drawn, name);
		g.dispose();
		return img;
	}

	/** How far a pixel is from the field's own colour there, summed over the channels. */
	private static int ink(BufferedImage img, Palette p, int x, int y) {
		BufferedImage empty = frame(p, Stage.FIELD, 1, "");
		int a = img.getRGB(x, y), b = empty.getRGB(x, y);
		return Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)) + Math.abs(((a >> 8) & 255) - ((b >> 8) & 255))
			+ Math.abs((a & 255) - (b & 255));
	}

	/** The ink over the core's area, summed. */
	private static int area(BufferedImage img, Palette p, int cx, int cy) {
		int sum = 0;
		for (int y = cy - 12; y <= cy + 12; y += 2) {
			for (int x = cx - 12; x <= cx + 12; x += 2) sum += ink(img, p, x, y);
		}
		return sum;
	}

	/** The ring's leftmost point, on its line. */
	private static final int RING_X = (int) Math.round(W / 2.0 - W * 0.40), RING_Y = (int) Math.round(H * 0.44);

	@Test
	void eachStageAddsItsMark() {
		for (Palette p : new Palette[] { Palette.DARK, Palette.LIGHT }) {
			BufferedImage field = frame(p, Stage.FIELD, 1, ""), ring = frame(p, Stage.RING, 1, ""),
				core = frame(p, Stage.CORE, 1, "");
			assertEquals(0, ink(field, p, RING_X, RING_Y), "Welcome has no ring yet");
			assertTrue(ink(ring, p, RING_X, RING_Y) > 20, "the passphrase closes the ring");
			int cx = W / 2, cy = RING_Y;
			assertTrue(area(core, p, cx, cy) > area(ring, p, cx, cy) * 3 + 2000, "the identity lights the core");
		}
	}

	@Test
	void theRingClosesAsItDraws() {
		Palette p = Palette.DARK;
		// The ring starts at the top and sweeps clockwise: the left side is the last quarter.
		assertEquals(0, ink(frame(p, Stage.RING, 0.5, ""), p, RING_X, RING_Y), "half drawn, the left is still open");
		assertTrue(ink(frame(p, Stage.RING, 1, ""), p, RING_X, RING_Y) > 20);
	}

	@Test
	void aNewMarkDrawsInAQuarterSecondAndAtOnceWithReducedMotion() {
		FirstRunOrbit orbit = new FirstRunOrbit();
		long[] now = { 1000 };
		boolean[] full = { true };
		orbit.clock = () -> now[0];
		orbit.moving = () -> full[0];
		orbit.setStage(Stage.RING);
		assertEquals(30, orbit.fps(), "drawing in");
		assertTrue(orbit.drawn() < 0.01);
		now[0] += 125;
		assertTrue(orbit.drawn() > 0.8 && orbit.drawn() < 1, "eased out: most of it drawn at half time");
		now[0] += 200;
		assertEquals(1, orbit.drawn());
		assertEquals(0, orbit.fps(), "at rest, the clock stops");

		full[0] = false;
		orbit.setStage(Stage.CORE);
		assertEquals(1, orbit.drawn(), "reduced motion: the final state at once");
		assertEquals(0, orbit.fps());

		full[0] = true;
		orbit.setStage(Stage.FIELD);
		assertEquals(1, orbit.drawn(), "a step back shows the earlier state at once");
	}

	@Test
	void theNameFollowsTheTypingFromTheNameStep() {
		FirstRunOrbit orbit = new FirstRunOrbit();
		orbit.setName("Sa");
		assertEquals("", orbit.shownName(), "no name before the Name step");
		orbit.setStage(Stage.NAME);
		assertEquals("Sa", orbit.shownName());
		orbit.setName("Sam ");
		assertEquals("Sam", orbit.shownName());
		assertTrue(orbit.getAccessibleContext().getAccessibleName().endsWith("named Sam."));
		BufferedImage named = frame(Palette.DARK, Stage.NAME, 1, "Sam"), none = frame(Palette.DARK, Stage.NAME, 1, "");
		boolean differs = false;
		for (int y = RING_Y + 20; y < H && !differs; y++) {
			for (int x = 0; x < W; x++) if (named.getRGB(x, y) != none.getRGB(x, y)) differs = true;
		}
		assertTrue(differs, "the name is drawn under the core");
	}

	@Test
	void noPlanetIsEverDrawn() {
		// Everything drawn at the last stage is the field, the ring, the core, and the name: away from those, the
		// frame matches the empty field.
		Palette p = Palette.DARK;
		BufferedImage full = frame(p, Stage.NAME, 1, ""), ring = frame(p, Stage.RING, 1, "");
		int cx = W / 2, cy = RING_Y;
		for (int y = 4; y < H - 4; y++) {
			for (int x = 4; x < W - 4; x++) {
				if (Math.hypot(x - cx, y - cy) < 60) continue; // the core and its glow
				assertEquals(ring.getRGB(x, y), full.getRGB(x, y), "nothing beyond the ring and core at " + x + "," + y);
			}
		}
	}
}
