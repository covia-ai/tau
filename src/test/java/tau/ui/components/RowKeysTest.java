package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Dimension;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.KeyStroke;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A column of rows is one stop for Tab, and the arrows walk what can be opened in it. */
@ReadsLook
@OnEventThread
class RowKeysTest {

	private final JPanel column = Panels.column();
	private final PressButton a = row("a"), b = row("b"), c = row("c");

	private PressButton row(String name) {
		PressButton row = new PressButton(name);
		column.add(row);
		return row;
	}

	@Test
	void theArrowsStopAtTheEndsAndPassWhatCannotBeOpened() {
		assertSame(b, RowKeys.next(column, a, i -> i + 1));
		assertSame(a, RowKeys.next(column, a, i -> i - 1));
		assertSame(c, RowKeys.next(column, a, i -> Integer.MAX_VALUE));
		b.setEnabled(false);
		assertSame(c, RowKeys.next(column, a, i -> i + 1));
		b.setEnabled(true);
		b.setVisible(false);
		assertSame(a, RowKeys.next(column, c, i -> i - 1));
		assertNull(RowKeys.next(column, column, i -> i + 1));
	}

	/** Swing keeps the arrows on a toggle button, so a row hands them to its column, and to nothing outside one. */
	@Test
	void aRowsOwnArrowsAreTheColumnsWhileItStandsInOne() {
		Object down = a.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("DOWN"));
		assertFalse(a.getActionMap().get(down).accept(a));
		RowKeys.install(column);
		assertTrue(a.getActionMap().get(down).accept(a));
	}

	@Test
	void rowsInANestedPanelCount() {
		JPanel inner = Panels.column();
		PressButton d = new PressButton("d");
		inner.add(d);
		column.add(inner, 0);
		assertEquals(List.of(d, a, b, c), RowKeys.rows(column));
	}

	/** After a rebuild the keyboard goes to the same row, or to what now stands where it was. */
	@Test
	void theKeyboardKeepsItsPlace() {
		RowKeys.id(a, "1");
		RowKeys.id(b, "2");
		assertSame(b, RowKeys.at(RowKeys.rows(column), "2", 0));
		assertSame(c, RowKeys.at(RowKeys.rows(column), "gone", 2));
		assertSame(c, RowKeys.at(RowKeys.rows(column), "gone", 9));
		assertNull(RowKeys.at(List.of(), "1", 0));
	}

	/** A panel of differing buttons never leaves the keyboard on some other action, and keeps it when it has none. */
	@Test
	void aPanelOfActionsGivesTheFirstWhenOneIsGone() {
		RowKeys.id(b, "2");
		assertSame(b, RowKeys.target(column, new RowKeys.Place("2", 0)));
		assertSame(a, RowKeys.target(column, new RowKeys.Place("gone", 2)));
		assertSame(column, RowKeys.target(column, new RowKeys.Place(null, -1)));
		column.removeAll();
		assertSame(column, RowKeys.target(column, new RowKeys.Place("2", 0)));
		RowKeys.install(column);
		assertNull(RowKeys.target(column, new RowKeys.Place("2", 0)));
	}

	@Test
	void aControlTheKeyboardReachesScrollsIntoView() {
		JPanel tall = new JPanel(null);
		tall.setPreferredSize(new Dimension(100, 1000));
		PressButton low = new PressButton("low");
		low.setBounds(0, 900, 50, 20);
		tall.add(low);
		JScrollPane scroll = new JScrollPane(tall);
		scroll.setSize(120, 200);
		scroll.doLayout();
		scroll.getViewport().doLayout();
		KeyFocus.reveal(low);
		assertTrue(scroll.getViewport().getViewRect().contains(low.getBounds()));
	}

	@Test
	void tabEntersAtTheSelectedRowAndThenLeaves() {
		RowKeys.install(column);
		var policy = column.getFocusTraversalPolicy();
		assertSame(a, policy.getDefaultComponent(column));
		b.setSelected(true);
		assertSame(b, policy.getFirstComponent(column));
		assertSame(b, policy.getLastComponent(column));
		assertNull(policy.getComponentAfter(column, b));
		assertNull(policy.getComponentBefore(column, b));
	}
}
