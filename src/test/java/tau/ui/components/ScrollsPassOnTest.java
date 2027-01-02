package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Dimension;
import java.awt.event.MouseWheelEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JScrollPane;

import org.junit.jupiter.api.Test;

import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A list inside a page hands the wheel to the page at its ends alone, by whole notches or a trackpad's parts of one. */
@ReadsLook
@OnEventThread
class ScrollsPassOnTest {

	private final List<Double> page = new ArrayList<>();
	private final JScrollPane list = list();

	@Test
	void thePageMovesOnlyWhenTheListCant() {
		JScrollBar bar = list.getVerticalScrollBar();
		for (double turn : new double[] { 1, 0.3 }) {
			page.clear();
			bar.setValue(bar.getMaximum() / 2);
			wheel(0);
			wheel(turn);
			wheel(-turn);
			assertEquals(List.of(), page, "in the middle");
			bar.setValue(bar.getMaximum());
			wheel(0);
			page.clear();
			wheel(turn);
			assertEquals(List.of(turn), page, "down, at the bottom");
			bar.setValue(0);
			wheel(0);
			page.clear();
			wheel(turn / 100);
			assertEquals(List.of(), page, "down, at the top");
			bar.setValue(0);
			wheel(-turn);
			assertEquals(List.of(-turn), page, "up, at the top");
		}
	}

	private JScrollPane list() {
		JPanel rows = new JPanel();
		rows.setPreferredSize(new Dimension(100, 1000));
		JScrollPane inner = new JScrollPane(rows);
		inner.setWheelScrollingEnabled(false); // placed by the test
		Scrolls.passesOn(inner);
		JScrollPane outer = new JScrollPane(inner);
		outer.setWheelScrollingEnabled(false);
		outer.addMouseWheelListener(e -> page.add(e.getPreciseWheelRotation()));
		inner.getVerticalScrollBar().setValues(0, 100, 0, 1000);
		return inner;
	}

	private void wheel(double turn) {
		MouseWheelEvent e = new MouseWheelEvent(list, MouseWheelEvent.MOUSE_WHEEL, 0, 0, 5, 5, 5, 5, 0, false,
			MouseWheelEvent.WHEEL_UNIT_SCROLL, 3, (int) turn, turn);
		for (var l : list.getMouseWheelListeners()) l.mouseWheelMoved(e);
	}
}
