package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.image.BufferedImage;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** What makes a surface read as raised: a card's edge and lit fill, and the tile under an icon. */
@ReadsLook
@OnEventThread
class RaisedSurfacesTest {

	@Test
	void aCardOnTheThemesSurfaceHasAnEdgeOffThatSurface() {
		Card card = new Card();
		assertEquals(Theme.cardEdge(), card.outline());
		assertNotEquals(Theme.surface(), card.outline());
	}

	@Test
	void aCardWithAFillOfItsOwnHasNoEdgeUnlessGivenOne() {
		Card bubble = new Card().fill(Color.BLUE);
		assertNull(bubble.outline());
		Card bare = new Card().fill(() -> null);
		assertNull(bare.outline());
		assertEquals(Color.RED, bubble.outline(Color.RED).outline());
	}

	@Test
	void anOutlineGivenWinsOverTheEdge() {
		assertEquals(Color.RED, new Card().outline(Color.RED).outline());
	}

	@Test
	void aSolidFillIsLitFromAboveAndEndsAsItself() {
		Color fill = new Color(0x151B2E);
		GradientPaint lit = assertInstanceOf(GradientPaint.class, Theme.lit(fill, 40));
		assertEquals(fill, lit.getColor2());
		assertNotEquals(fill, lit.getColor1());
	}

	/** The user's bubble is filled with a colour its white text was measured against, so it is painted as given. */
	@Test
	void aCardWithAFillOfItsOwnIsNotLit() {
		Card bubble = new Card(0).fill(Color.BLUE);
		bubble.setSize(40, 40);
		BufferedImage image = new BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB);
		bubble.paint(image.getGraphics());
		assertEquals(Color.BLUE.getRGB(), image.getRGB(20, 1));
		assertEquals(image.getRGB(20, 1), image.getRGB(20, 38));

		Card card = new Card(0);
		card.setSize(40, 40);
		card.paint(image.getGraphics());
		assertNotEquals(image.getRGB(20, 3), image.getRGB(20, 36), "a card on the theme's surface is lit from above");
	}

	@Test
	void aSeeThroughFillIsLeftAsItIs() {
		Color tint = new Color(0x40, 0x80, 0xC0, 0x30);
		assertSame(tint, Theme.lit(tint, 40));
	}

	@Test
	void anIconStandsOnATileAtListSizeAndAloneBesideALabel() {
		assertTrue(new IconTile("globe", IconTile.Family.NEUTRAL, 32).raised());
		assertTrue(new IconTile("globe", IconTile.Family.NEUTRAL, 28).raised());
		assertFalse(new IconTile("globe", IconTile.Family.NEUTRAL, 24).raised());
	}
}
