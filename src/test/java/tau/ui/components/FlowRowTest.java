package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Dimension;

import javax.swing.JPanel;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** Whatever the width, a row is as tall as its lines, and every control is inside it. */
@ReadsLook
@OnEventThread
class FlowRowTest {

	@Test
	void everythingFitsAtAnyWidth() {
		FlowRow row = new FlowRow(10);
		for (int w : new int[] { 100, 60, 80 }) {
			JPanel c = new JPanel();
			c.setPreferredSize(new Dimension(w, 20));
			row.add(c);
		}
		assertEquals(new Dimension(260, 20), row.getPreferredSize());
		for (int width = 100; width <= 300; width++) {
			row.setSize(width, 1);
			row.setSize(width, row.getPreferredSize().height);
			row.doLayout();
			for (Component c : row.getComponents()) {
				assertTrue(c.getX() + c.getWidth() <= width && c.getY() + c.getHeight() <= row.getHeight(), width + ": " + c.getBounds());
			}
		}
		row.setSize(259, 20);
		assertEquals(50, row.getPreferredSize().height, "a pixel too narrow for the three");
	}
}
