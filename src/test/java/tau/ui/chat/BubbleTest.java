package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A reply's bubble keeps to its width. Headless. */
@ReadsLook
@OnEventThread
class BubbleTest {

	private static final String LONG = "a1b2c3d4e5".repeat(40);

	@Test
	void aLongWordBreaksButCodeKeepsItsWidth() {
		assertTrue(widthNeeded("See https://example.com/" + LONG + " for more") < 400, "prose wraps, whatever the word");
		assertTrue(widthNeeded("```\n" + LONG + "\n```") > 660, "code scrolls instead");
	}

	private static int widthNeeded(String markdown) {
		return Bubble.markdown(markdown).textComponent().getMinimumSize().width;
	}
}
