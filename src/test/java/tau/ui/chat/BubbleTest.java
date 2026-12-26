package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A bubble keeps the size it measured until its words, its font or the room it has change, and keeps to its width. */
@ReadsLook
@OnEventThread
class BubbleTest {

	private static final String LONG = "Some words that go on for a while, so that they wrap. ".repeat(12);

	@Test
	void aNarrowerChatMakesATallerBubble() {
		for (Bubble bubble : new Bubble[] { Bubble.plain(LONG, true), Bubble.markdown(LONG) }) {
			bubble.setAvailableWidth(1000);
			Dimension wide = bubble.getPreferredSize();
			assertEquals(wide, bubble.getPreferredSize());
			bubble.setAvailableWidth(400);
			Dimension narrow = bubble.getPreferredSize();
			assertTrue(narrow.width < wide.width && narrow.height > wide.height, narrow + " against " + wide);
			bubble.setAvailableWidth(1000);
			assertEquals(wide, bubble.getPreferredSize());
		}
	}

	@Test
	void aReplyGrowsAsItIsWritten() throws Exception {
		Bubble plain = Bubble.plain("A", true);
		int height = plain.getPreferredSize().height;
		plain.textComponent().setText(LONG);
		assertTrue(plain.getPreferredSize().height > height, "words changed in place");

		// A reply is rendered into a new document, which may then change in its turn.
		Bubble reply = Bubble.markdown("A");
		height = reply.getPreferredSize().height;
		javax.swing.text.JTextComponent text = reply.textComponent();
		text.setDocument(Bubble.markdown("B").textComponent().getDocument());
		assertEquals(height, reply.getPreferredSize().height);
		text.getDocument().insertString(0, LONG, null);
		assertTrue(reply.getPreferredSize().height > height);
	}

	@Test
	void aLargerFontIsMeasuredAfresh() {
		Bubble bubble = Bubble.plain(LONG, true);
		int height = bubble.getPreferredSize().height;
		bubble.textComponent().setFont(bubble.textComponent().getFont().deriveFont(30f));
		assertTrue(bubble.getPreferredSize().height > height);
	}

	@Test
	void whatIsAskedForIsNotTheBubblesOwnCopy() {
		Bubble bubble = Bubble.plain("Hello", true);
		Dimension size = bubble.getPreferredSize();
		bubble.getPreferredSize().height = 1;
		assertEquals(size, bubble.getPreferredSize());
	}

	private static final String WORD = "a1b2c3d4e5".repeat(40);

	@Test
	void aLongWordBreaksButCodeKeepsItsWidth() {
		assertTrue(widthNeeded("See https://example.com/" + WORD + " for more") < 400, "prose wraps, whatever the word");
		assertTrue(widthNeeded("```\n" + WORD + "\n```") > 660, "code scrolls instead");
	}

	private static int widthNeeded(String markdown) {
		return Bubble.markdown(markdown).textComponent().getMinimumSize().width;
	}
}
