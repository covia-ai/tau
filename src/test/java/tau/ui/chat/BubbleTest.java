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
		assertTrue(widthNeeded("```\n" + WORD + "\n```") > 1000, "code scrolls instead");
	}

	@Test
	void onlyTheAssistantsBubbleGrowsPastTheUsersWidth() {
		Bubble user = Bubble.plain(LONG, true);
		Bubble reply = Bubble.markdown(LONG);
		for (Bubble bubble : new Bubble[] { user, reply }) bubble.setAvailableWidth(5000);
		assertEquals(660, user.getPreferredSize().width);
		assertEquals(1000, reply.getPreferredSize().width);
		reply.setAvailableWidth(1000);
		assertEquals(780, reply.getPreferredSize().width, "a share of the chat below the cap");
	}

	private static final String PROSE = "Prose beside something wide still wraps where it can be read. ".repeat(8).trim();
	/** Words in both wide blocks and nowhere in the prose. */
	private static final String WIDE_MARK = "wide block";
	private static final String WIDE_TABLE = "| " + "a wide block heading | ".repeat(14) + "\n|" + "---|".repeat(14) + "\n| " + "cell | ".repeat(14);
	private static final String WIDE_CODE = "```\n" + "int value = compute(\"wide block\"); ".repeat(14) + "\n```";

	@Test
	void proseStaysInViewBesideAWideTableOrCode() throws Exception {
		for (String wide : new String[] { WIDE_TABLE, WIDE_CODE }) {
			Bubble bubble = Bubble.markdown(PROSE + "\n\n" + wide + "\n\n" + PROSE);
			// Narrower and wider again: the prose follows the bubble, whose text stays the wide block's width throughout.
			for (int chat : new int[] { 900, 500, 1200 }) assertProseInViewAroundTheWideBlock(bubble, chat);
		}
	}

	@Test
	void proseStaysInViewWhenAWideBlockArrivesInAReplyBeingWritten() throws Exception {
		Bubble bubble = Bubble.markdown(PROSE);
		layOut(bubble, 900);
		assertEquals(1, proseInView(bubble).size(), "the prose alone");
		assertTrue(bubble.textComponent().getWidth() <= bubble.getWidth(), "nothing to scroll to yet");

		// A pane out of view keeps its last render, so the reply's next render is given as the pane would set it: a new document.
		String grown = PROSE + "\n\n" + WIDE_TABLE + "\n\n" + PROSE;
		bubble.textComponent().setDocument(Bubble.markdown(grown).textComponent().getDocument());
		assertProseInViewAroundTheWideBlock(bubble, 900);
	}

	/** Lays the bubble out in a chat so wide, and checks the prose before the wide block and the prose after it are both in view. */
	private static void assertProseInViewAroundTheWideBlock(Bubble bubble, int chat) throws Exception {
		layOut(bubble, chat);
		javax.swing.text.JTextComponent text = bubble.textComponent();
		assertTrue(text.getWidth() > bubble.getWidth(), "the wide block keeps its width, to be scrolled to");
		java.util.List<Integer> prose = proseInView(bubble);
		assertEquals(2, prose.size(), "prose before the wide block and after it, chat " + chat);
		int block = words(text).indexOf(WIDE_MARK);
		assertTrue(prose.get(0) < block && block < prose.get(1), "the wide block sits between them");
	}

	/** Where each run of the prose starts, having checked that every one wraps and keeps within the bubble. */
	private static java.util.List<Integer> proseInView(Bubble bubble) throws Exception {
		javax.swing.text.JTextComponent text = bubble.textComponent();
		String words = words(text);
		java.util.List<Integer> starts = new java.util.ArrayList<>();
		for (int at = words.indexOf(PROSE); at >= 0; at = words.indexOf(PROSE, at + 1)) {
			starts.add(at);
			int end = at + PROSE.length();
			assertTrue(text.modelToView2D(end).getY() > text.modelToView2D(at).getY(), "the prose wraps");
			int rightmost = rightmost(text, at, end);
			assertTrue(rightmost <= bubble.getWidth(), "prose reaches " + rightmost + " in a bubble " + bubble.getWidth() + " wide");
		}
		return starts;
	}

	/** The furthest right, in the bubble, that any position from {@code start} to {@code end} is drawn. */
	private static int rightmost(javax.swing.text.JTextComponent text, int start, int end) throws Exception {
		int rightmost = 0;
		for (int offset = start; offset <= end; offset++) {
			rightmost = Math.max(rightmost, (int) Math.ceil(text.modelToView2D(offset).getMaxX()) + text.getX());
		}
		return rightmost;
	}

	private static String words(javax.swing.text.JTextComponent text) throws Exception {
		return text.getDocument().getText(0, text.getDocument().getLength());
	}

	/** Gives the bubble the size it asks for in a chat so wide and lays out all within it, as the transcript would. */
	private static void layOut(Bubble bubble, int chat) {
		bubble.setAvailableWidth(chat);
		bubble.setSize(bubble.getPreferredSize());
		layOutWithin(bubble);
	}

	private static void layOutWithin(java.awt.Container container) {
		container.doLayout();
		for (java.awt.Component child : container.getComponents()) {
			if (child instanceof java.awt.Container within) layOutWithin(within);
		}
	}

	private static int widthNeeded(String markdown) {
		return Bubble.markdown(markdown).textComponent().getMinimumSize().width;
	}
}
