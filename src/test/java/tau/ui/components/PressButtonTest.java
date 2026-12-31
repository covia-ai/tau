package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.ActionEvent;
import java.util.concurrent.atomic.AtomicInteger;

import javax.accessibility.AccessibleRole;
import javax.accessibility.AccessibleState;
import javax.accessibility.AccessibleStateSet;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

@ReadsLook
@OnEventThread
class PressButtonTest {

	@Test
	void selectingTheDestinationDuringAPressDoesNotOpenItTwice() {
		PressButton row = new PressButton("A").listRow();
		AtomicInteger opens = new AtomicInteger();
		row.onPress(() -> {
			opens.incrementAndGet();
			row.setSelected(true);
		});
		row.doClick(0);
		assertTrue(row.isSelected());
		assertEquals(1, opens.get());
		row.doClick(0);
		assertTrue(row.isSelected());
		assertEquals(2, opens.get());
	}

	@Test
	void aButtonWhoseActionAskedInADialogLetsGoAndTakesTheNextPress() {
		AtomicInteger opens = new AtomicInteger(), clicks = new AtomicInteger();
		PressButton row = new PressButton("A").onPress(() -> {
			opens.incrementAndGet();
			// A dialog runs the events behind it until it is answered, and has the mouse's release.
			var dialog = java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
			javax.swing.SwingUtilities.invokeLater(dialog::exit);
			dialog.enter();
		});
		row.addActionListener(e -> clicks.incrementAndGet());
		var model = row.getModel();
		model.setArmed(true);
		model.setPressed(true);
		assertFalse(model.isPressed());
		assertFalse(model.isArmed());
		assertEquals(0, clicks.get(), "letting go is not a click");
		model.setArmed(true);
		model.setPressed(true);
		assertEquals(2, opens.get(), "the next press is taken");
	}

	@Test
	void draggingOutAndBackInDuringOnePressDoesNotRepeatIt() {
		AtomicInteger opens = new AtomicInteger();
		PressButton row = new PressButton("A").onPress(opens::incrementAndGet);
		var model = row.getModel();
		model.setArmed(true);
		model.setPressed(true);
		assertEquals(1, opens.get());
		model.setArmed(false);
		model.setArmed(true);
		model.setPressed(false);
		model.setArmed(false);
		assertEquals(1, opens.get());
		assertFalse(row.isSelected());
		row.doClick(0);
		assertEquals(2, opens.get());
	}

	/** The composer keeps the keyboard through a click, but Tab still gets to the button. */
	@Test
	void aClickLeavesTheFocusAndTabReachesIt() {
		PressButton row = new PressButton("A");
		assertTrue(row.isFocusable());
		assertFalse(row.isRequestFocusEnabled());
	}

	@Test
	void enterAndSpaceEachPressItOnce() {
		AtomicInteger opens = new AtomicInteger();
		PressButton row = new PressButton("A").onPress(opens::incrementAndGet);
		int expected = 0;
		for (String key : new String[] { "ENTER", "SPACE" }) {
			type(row, key);
			assertEquals(++expected, opens.get(), key);
			type(row, "released " + key);
			assertEquals(expected, opens.get(), key + " released");
		}
	}

	@Test
	void theMenuKeysOpenItsMenu() {
		AtomicInteger menus = new AtomicInteger();
		PressButton row = new PressButton("A").onPopup(() -> {
			menus.incrementAndGet();
			return null;
		});
		type(row, "shift F10");
		type(row, "CONTEXT_MENU");
		assertEquals(2, menus.get());
	}

	@Test
	void aScreenReaderHearsWhatItShows() {
		PressButton row = new PressButton("");
		row.setToolTipText("tip");
		assertEquals("tip", name(row), "nothing else to say");
		JPanel inner = new JPanel();
		inner.add(new JLabel("title"));
		JLabel hidden = new JLabel("hidden");
		hidden.setVisible(false);
		inner.add(hidden);
		row.add(inner);
		row.add(new JLabel("when"));
		assertEquals("title, when", name(row));
		row.getAccessibleContext().setAccessibleName("given");
		assertEquals("given", name(row));
		assertEquals(AccessibleRole.PUSH_BUTTON, row.getAccessibleContext().getAccessibleRole());
		assertEquals("tip", name(Buttons.icon(null, "tip")));
	}

	@Test
	void aDisclosureSaysWhetherItIsOpen() {
		Disclosure d = new Disclosure(new JLabel("a"), new JLabel("b"));
		assertTrue(states(d).contains(AccessibleState.COLLAPSED));
		type(d.header(), "ENTER");
		assertTrue(d.isExpanded());
		assertTrue(states(d).contains(AccessibleState.EXPANDED));
		assertFalse(states(d).contains(AccessibleState.COLLAPSED));
	}

	private static AccessibleStateSet states(Disclosure d) {
		return d.header().getAccessibleContext().getAccessibleStateSet();
	}

	private static String name(JComponent c) {
		return c.getAccessibleContext().getAccessibleName();
	}

	/** Runs what {@code key} is bound to on {@code c} while it has the focus. */
	private static void type(JComponent c, String key) {
		Object name = c.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(key));
		c.getActionMap().get(name).actionPerformed(new ActionEvent(c, ActionEvent.ACTION_PERFORMED, null));
	}
}
