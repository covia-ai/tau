package tau.ui.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import tau.chat.LiveTurn;
import tau.ui.ReadsLook;

/** What the reply's progress line says about a long-running step, beside the step line. */
@ReadsLook
class ThinkingBubbleStepTest {

	private static final LiveTurn.Running SEARCH = new LiveTurn.Running("Searching the web", 74_000);

	@Test
	void aStepTheSummaryAlreadyNamesShowsOnlyItsTime() {
		assertEquals("1:14", ThinkingBubble.stepText(SEARCH, "Searching the web…"));
	}

	@Test
	void anotherStepIsNamedWithItsTime() {
		assertEquals("Searching the web · 1:14", ThinkingBubble.stepText(SEARCH, "Reading notes.md…"));
		assertEquals("Searching the web · 1:14", ThinkingBubble.stepText(SEARCH, null));
	}
}
