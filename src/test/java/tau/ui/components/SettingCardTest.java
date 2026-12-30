package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A setting's card acts as its one button does, and puts its buttons under the words where it is narrow. */
@ReadsLook
@OnEventThread
class SettingCardTest {

	private int presses;

	private static void click(Component c) {
		c.dispatchEvent(new MouseEvent(c, MouseEvent.MOUSE_CLICKED, 0, 0, 5, 5, 1, false, MouseEvent.BUTTON1));
	}

	private static <T> T first(Container in, Class<T> type) {
		for (Component c : in.getComponents()) {
			if (type.isInstance(c)) return type.cast(c);
			if (c instanceof Container inner && first(inner, type) instanceof T found) return found;
		}
		return null;
	}

	@Test
	void aPressOnTheCardOrItsNameDoesAsItsOneButtonDoes() {
		SettingCard card = new SettingCard(IconTile.Concept.MODEL, "Model", null).action("Change", "Change Scout's model", () -> presses++);
		click(card);
		click(first(card, SelectableText.class)); // its name
		click(first(card, IconTile.class));
		assertEquals(3, presses);
		assertEquals("Change Scout's model", card.buttons().getFirst().getAccessibleContext().getAccessibleName());
	}

	@Test
	void aCardWithTwoButtonsLeavesTheChoiceToThem() {
		SettingCard card = new SettingCard(IconTile.Concept.TOOLS, "Tools", null)
			.action("Change tools", "a", () -> presses++).action("Change skills", "b", () -> presses++);
		click(card);
		click(first(card, SelectableText.class));
		assertEquals(0, presses);
		card.buttons().getLast().doClick();
		assertEquals(1, presses);
	}

	@Test
	void itsButtonsGoUnderTheWordsWhereItIsNarrow() {
		SettingCard card = new SettingCard(IconTile.Concept.MODEL, "Model", null).says("Claude").action("Change", "Change it", () -> { });
		card.setSize(com.formdev.flatlaf.util.UIScale.scale(700), 200);
		assertFalse(card.narrow());
		card.setSize(com.formdev.flatlaf.util.UIScale.scale(300), 200);
		assertTrue(card.narrow());
	}
}
