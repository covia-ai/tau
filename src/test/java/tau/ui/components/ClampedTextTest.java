package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;

/**
 * Long text shows its first lines and offers Show more, which opens it in
 * full and closes it again; short text offers nothing; the whole text is
 * always there to select and copy.
 */
@ReadsLook
class ClampedTextTest {

	private static final String LONG = "word ".repeat(120).strip();

	/** Lays {@code c} out at {@code width}, twice, so it can settle whether its link shows. */
	private static void layOut(ClampedText c, int width) {
		for (int i = 0; i < 3; i++) {
			c.setSize(width, c.getPreferredSize().height);
			c.validate();
			c.doLayout();
		}
	}

	@Test
	void longTextShowsTwoLinesAndOpensInFull() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			SelectableText text = SelectableText.description(LONG).small();
			ClampedText c = new ClampedText(text, 2);
			layOut(c, 260);
			assertTrue(c.clamps(), "it runs past two lines, so the link is offered");
			assertEquals(text.linesHeight(2), text.getHeight(), "two lines shown");
			int closed = c.getHeight();
			c.flip();
			layOut(c, 260);
			assertTrue(c.isOpen());
			assertEquals(ClampedText.LESS, c.toggle().getText());
			assertTrue(c.getHeight() > closed, "opened, it takes the room the whole text needs");
			assertEquals(text.fullHeight(), text.getHeight());
			c.flip();
			layOut(c, 260);
			assertEquals(ClampedText.MORE, c.toggle().getText());
			assertEquals(closed, c.getHeight(), "closed again, back to two lines");
			assertEquals(LONG, text.getText(), "the whole text is always there to copy");
		});
	}

	@Test
	void shortTextOffersNothing() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			ClampedText c = new ClampedText(SelectableText.description("Lists issues.").small(), 2);
			layOut(c, 260);
			assertFalse(c.clamps());
		});
	}
}
