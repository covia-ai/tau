package tau.ui.components;

import java.awt.Component;
import java.awt.Dimension;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * A row of controls that goes on to a second line when the width runs out,
 * and is as tall as its lines. (A {@link java.awt.FlowLayout} wraps too, but
 * asks for the height of one line, so what wraps is cut off.)
 */
@SuppressWarnings("serial")
public class FlowRow extends JPanel {

	private final int gap;

	/** {@code gap}: between controls, and between lines. */
	public FlowRow(int gap) {
		super(null);
		this.gap = gap;
		setOpaque(false);
	}

	@Override
	public Dimension getPreferredSize() {
		return lines(getWidth() > 0 ? getWidth() : Integer.MAX_VALUE, false);
	}

	/** It can be as narrow as its widest control, each then on a line of its own. */
	@Override
	public Dimension getMinimumSize() {
		return new Dimension(0, getPreferredSize().height);
	}

	@Override
	public void doLayout() {
		lines(getWidth(), true);
	}

	/** The size of the lines in {@code room}, and, with {@code place}, each control put in the middle of its line. */
	private Dimension lines(int room, boolean place) {
		int x = 0;
		int y = 0;
		int tallest = 0;
		int widest = 0;
		List<Component> line = new ArrayList<>();
		for (Component c : getComponents()) {
			if (!c.isVisible()) continue;
			Dimension d = c.getPreferredSize();
			if (x > 0 && x + d.width > room) {
				if (place) centre(line, tallest);
				line.clear();
				x = 0;
				y += tallest + gap;
				tallest = 0;
			}
			if (place) c.setBounds(x, y, Math.min(d.width, room), d.height);
			line.add(c);
			widest = Math.max(widest, x + d.width);
			tallest = Math.max(tallest, d.height);
			x += d.width + gap;
		}
		if (place) centre(line, tallest);
		return new Dimension(widest, y + tallest);
	}

	private static void centre(List<Component> line, int tallest) {
		for (Component c : line) c.setLocation(c.getX(), c.getY() + (tallest - c.getHeight()) / 2);
	}

	@Override
	public void setBounds(int x, int y, int width, int height) {
		super.setBounds(x, y, width, height);
		// The height depends on the width, which is known only now. Asked for once this layout is done,
		// as one asked for during it is lost.
		if (getPreferredSize().height != height) SwingUtilities.invokeLater(this::revalidate);
	}
}
