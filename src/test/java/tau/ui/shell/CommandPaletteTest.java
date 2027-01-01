package tau.ui.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.ui.ReadsLook;

/** The command palette closes on a click elsewhere in its window, not on one inside it. Headless. */
@ReadsLook
class CommandPaletteTest {

	@Test
	void aClickElsewhereClosesIt() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			CommandPalette palette = new CommandPalette(new Commands().add("one", "One", "Here", null, null, () -> {}));
			JRootPane root = new JRootPane();
			root.setSize(800, 600);
			root.getLayeredPane().setSize(800, 600);
			JPanel content = new JPanel();
			root.getContentPane().add(content);
			palette.open(root);
			assertTrue(palette.isOpen());
			press(palette);
			assertTrue(palette.isOpen(), "a click inside keeps it open");
			press(content);
			assertFalse(palette.isOpen(), "a click elsewhere closes it");
		});
	}

	private static final Commands THREE = new Commands().add("one", "One", "Here", null, null, () -> {})
		.add("two", "Two", "There", null, null, () -> {}).add("go:home", "Home", "Sidebar", null, null, () -> {});

	private static JRootPane window() {
		JRootPane root = new JRootPane();
		root.setSize(800, 600);
		root.getLayeredPane().setSize(800, 600);
		return root;
	}

	private static Found.Thing chat(String title) {
		return new Found.Thing(Found.Group.CHATS, new Commands.Command("chat:" + title, title, "Chat with Scout", null, null,
			List.of(), () -> {}), title, null, "messages-square", null);
	}

	private static <T> T part(java.awt.Container in, Class<T> type) {
		for (Component c : in.getComponents()) {
			if (type.isInstance(c)) return type.cast(c);
			T found = (c instanceof java.awt.Container k) ? part(k, type) : null;
			if (found != null) return found;
		}
		return null;
	}

	private static void key(CommandPalette p, String key) {
		part(p, JTextField.class).getActionMap().get(key).actionPerformed(null);
	}

	private static String selected(CommandPalette p) {
		return part(p, JList.class).getSelectedValue() instanceof Found.Row r ? r.command().id() : null;
	}

	@Test
	void theArrowsStepOverHeadingsAndGoRound() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			CommandPalette palette = new CommandPalette(THREE);
			palette.open(window());
			assertNull(selected(palette), "nothing until an arrow or a word");
			key(palette, "ENTER");
			assertTrue(palette.isOpen(), "and Enter does nothing");
			for (String next : List.of("one", "two", "go:home", "one")) {
				key(palette, "DOWN");
				assertEquals(next, selected(palette));
			}
			for (String next : List.of("go:home", "two")) {
				key(palette, "UP");
				assertEquals(next, selected(palette));
			}
			assertEquals("Two, There", part(palette, JTextField.class).getAccessibleContext().getAccessibleDescription());
			palette.close();
			palette.open(window());
			key(palette, "UP");
			assertEquals("go:home", selected(palette), "up from nothing is the last");
			part(palette, JTextField.class).setText("o");
			assertEquals("one", selected(palette), "with a word, the best match");
			palette.close();
		});
	}

	@Test
	void aClickOnAHeadingDoesNothing() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			CommandPalette palette = new CommandPalette(THREE);
			palette.open(window());
			layout(palette);
			JList<?> list = part(palette, JList.class);
			click(list, 0);
			assertTrue(palette.isOpen(), "a heading");
			click(list, 1);
			assertFalse(palette.isOpen(), "a row");
		});
	}

	@Test
	void whatIsReadLaterIsAddedAndLeavesYourPlace() throws Exception {
		List<Consumer<List<Found.Thing>>> waiting = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> {
			CommandPalette palette = new CommandPalette(THREE, waiting::add, null);
			palette.open(window());
			part(palette, JTextField.class).setText("o");
			key(palette, "DOWN");
			String was = selected(palette);
			waiting.getFirst().accept(List.of(chat("On holiday")));
			assertEquals(was, selected(palette));
			assertTrue(palette.rowsFor("holiday").stream().anyMatch(c -> c.name().equals("On holiday")));
			palette.close();
			assertEquals(0, part(palette, JList.class).getModel().getSize(), "no title is kept once it closes");
			assertTrue(palette.rowsFor("holiday").isEmpty());

			// One that is still being read when it closes is dropped, even if it opens again.
			palette.open(window());
			palette.close();
			palette.open(window());
			waiting.get(1).accept(List.of(chat("On holiday")));
			assertTrue(palette.rowsFor("holiday").isEmpty());
			palette.close();
		});
	}

	@Test
	void itIsAsTallAsItsResultsAndStaysInTheWindow() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			Commands many = new Commands();
			for (int i = 0; i < 60; i++) many.add("c" + i, "Command " + i, "Here", null, null, () -> {});
			CommandPalette palette = new CommandPalette(many);
			palette.open(window());
			int all = palette.getHeight();
			assertTrue(palette.getY() + all <= 600, "in the window");
			part(palette, JTextField.class).setText("Command 59");
			assertTrue(palette.getHeight() < all / 2, "one result");
			part(palette, JTextField.class).setText("");
			assertEquals(all, palette.getHeight());
			palette.close();
		});
	}

	@Test
	void theHeadingsChangeWithTheTheme() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			CommandPalette palette = new CommandPalette(THREE);
			palette.open(window());
			@SuppressWarnings("unchecked")
			JList<Object> list = part(palette, JList.class);
			JLabel heading = (JLabel) list.getCellRenderer().getListCellRendererComponent(list, list.getModel().getElementAt(0), 0, false, false);
			javax.swing.plaf.ComponentUI was = heading.getUI();
			heading.setUI(new javax.swing.plaf.basic.BasicLabelUI());
			SwingUtilities.updateComponentTreeUI(palette);
			assertEquals(was.getClass(), heading.getUI().getClass());
			palette.close();
		});
	}

	@Test
	void aLongLineNeverScrollsSideways() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			CommandPalette palette = new CommandPalette(new Commands().add("one", "One", "Here ".repeat(200), null, null, () -> {}));
			palette.open(window());
			layout(palette);
			assertEquals(part(palette, javax.swing.JViewport.class).getWidth(), part(palette, JList.class).getWidth());
			palette.close();
		});
	}

	@Test
	void markupInANameShowsAsItIs() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			CommandPalette palette = new CommandPalette(THREE, done -> done.accept(List.of(chat("<html><b>loud"))), w -> Found.ask("<html>T", w, () -> {}));
			palette.open(window());
			part(palette, JTextField.class).setText("<html>");
			@SuppressWarnings("unchecked")
			JList<Object> list = part(palette, JList.class);
			assertEquals(4, list.getModel().getSize());
			for (int i = 0; i < 4; i++) {
				Component row = list.getCellRenderer().getListCellRendererComponent(list, list.getModel().getElementAt(i), i, false, false);
				for (JLabel l : labels(row, new ArrayList<>())) {
					assertNull(l.getClientProperty(javax.swing.plaf.basic.BasicHTML.propertyKey), l.getText());
				}
			}
			palette.close();
		});
	}

	private static List<JLabel> labels(Component c, List<JLabel> out) {
		if (c instanceof JLabel l) out.add(l);
		if (c instanceof java.awt.Container k) for (Component child : k.getComponents()) labels(child, out);
		return out;
	}

	private static void layout(java.awt.Container c) {
		c.doLayout();
		for (Component child : c.getComponents()) if (child instanceof java.awt.Container k) layout(k);
	}

	private static void click(JList<?> list, int row) {
		java.awt.Rectangle at = list.getCellBounds(row, row);
		list.dispatchEvent(new MouseEvent(list, MouseEvent.MOUSE_CLICKED, System.currentTimeMillis(), 0, at.x + 5, at.y + 5, 1, false));
	}

	private static void press(Component c) {
		c.dispatchEvent(new MouseEvent(c, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, 1, 1, 1, false));
	}
}
