package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.BorderLayout;
import java.awt.Component;

import javax.swing.JPanel;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;

/** Only the page on view is laid out, and a page shown again is laid out for the room there is then. */
@ReadsLook
class SheetTest {

	@SuppressWarnings("serial")
	private static final class Page extends JPanel {
		int layouts;

		@Override
		public void doLayout() {
			layouts++;
			super.doLayout();
		}
	}

	/** What Swing does to each page of a deck it lays out; headless, there is no window to ask it to. */
	private static void layOut(Deck deck) {
		deck.doLayout();
		for (Component c : deck.getComponents()) layOut((Sheet) c);
	}

	private static void layOut(Sheet sheet) {
		synchronized (sheet.getTreeLock()) {
			sheet.validateTree();
		}
	}

	@Test
	void onlyThePageOnViewIsLaidOut() {
		Deck deck = new Deck();
		Page first = new Page(), second = new Page();
		deck.add(first, "first");
		deck.add(second, "second");
		deck.setSize(400, 300);
		layOut(deck);
		assertEquals(1, first.layouts);
		assertEquals(0, second.layouts, "a page behind another costs nothing");

		deck.show("second");
		deck.setSize(500, 300);
		layOut(deck);
		assertEquals(1, first.layouts, "nor does the one it replaced, whatever the deck's size");
		assertTrue(second.layouts > 0);
		assertEquals(500, second.getWidth());

		deck.show("first");
		layOut(deck);
		assertEquals(500, first.getWidth(), "back on view, it has the room there is now");
	}

	@Test
	void aPageInSomethingHiddenIsNotLaidOut() {
		JPanel outer = new JPanel(new BorderLayout());
		Page page = new Page();
		Sheet sheet = new Sheet(page);
		outer.add(sheet);
		outer.setVisible(false);
		layOut(sheet);
		assertEquals(0, page.layouts);
		outer.setVisible(true);
		layOut(sheet);
		assertEquals(1, page.layouts);
	}

	@Test
	void aPageMovedElsewhereLeavesNoPlaceBehind() {
		Deck deck = new Deck();
		JPanel stays = new JPanel(), moves = new JPanel();
		deck.add(stays, "stays");
		deck.add(moves, "moves");
		JPanel holder = new JPanel(new BorderLayout());
		Panels.adopt(holder, moves, BorderLayout.CENTER);
		assertSame(holder, moves.getParent());
		assertEquals(1, deck.getComponentCount());

		deck.add(moves, "moves");
		deck.show("moves");
		assertTrue(moves.getParent().isVisible(), "and shows by its name when it comes back");
		assertFalse(stays.getParent().isVisible());
	}
}
