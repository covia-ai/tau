package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import tau.ui.character.CharacterArt;

/**
 * The self-test's character step: a pack in use passes when every pose
 * decodes and names its directory, a pose that will not decode fails, and no
 * pack is a skip, since builds from this repository carry none. Stand-in
 * shapes only.
 */
class SelfTestCharacterTest {

	@TempDir
	Path dir;

	@Test
	void reportsThePackInUseOrTheGlyph() throws IOException {
		SelfTest.Step none = SelfTest.character(CharacterArt.NONE);
		assertEquals("SKIP", none.result());
		assertTrue(none.detail().contains("glyph"), none.detail());

		Files.createDirectories(dir);
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", dir.resolve("rest.png").toFile());
		Files.writeString(dir.resolve(CharacterArt.INDEX), "{\"poses\": {\"rest\": {\"base\": \"rest.png\"}}}");
		SelfTest.Step pack = SelfTest.character(CharacterArt.load(dir));
		assertEquals("PASS", pack.result());
		assertTrue(pack.detail().contains(dir.toString()) && pack.detail().contains("1 pose"), pack.detail());

		Files.writeString(dir.resolve("rest.png"), "not an image");
		assertEquals("FAIL", SelfTest.character(CharacterArt.load(dir)).result());
	}
}
