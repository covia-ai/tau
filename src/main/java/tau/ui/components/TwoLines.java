package tau.ui.components;

import java.util.function.IntPredicate;

import javax.swing.JPanel;

import net.miginfocom.swing.MigLayout;

/**
 * A row that lays itself out a second way where it is too narrow for the
 * first, as when text is larger: {@code tight} says so for a width, and
 * {@code place} puts its parts in the layout for either.
 */
@SuppressWarnings("serial")
public final class TwoLines extends JPanel {

	/** Sets the constraints of the row's parts, in one line or in two. */
	public interface Place {
		void in(MigLayout layout, boolean two);
	}

	private final IntPredicate tight;
	private final Place place;
	private boolean two;

	public TwoLines(MigLayout layout, IntPredicate tight, Place place) {
		super(layout);
		this.tight = tight;
		this.place = place;
		setOpaque(false);
	}

	/** Whether it is laid out the second way now. */
	public boolean two() {
		return two;
	}

	@Override
	public void setBounds(int x, int y, int width, int height) {
		boolean now = width > 0 && tight.test(width);
		if (now != two) {
			two = now;
			place.in((MigLayout) getLayout(), two);
			revalidate();
		}
		super.setBounds(x, y, width, height);
	}
}
