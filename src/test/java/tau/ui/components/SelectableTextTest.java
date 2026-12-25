package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** Read-only text asks nobody to scroll to it. Headless. */
@ReadsLook
@OnEventThread
class SelectableTextTest {

	@Test
	void theCaretNeverFollowsTheTextItIsGiven() {
		// A caret at the end scrolls to itself once shown, so a page of these opened at its bottom.
		SelectableText text = new SelectableText("What this setting is for");
		assertEquals(0, text.getCaretPosition());
		text.setText("Something longer than it said before");
		assertEquals(0, text.getCaretPosition());
	}
}
