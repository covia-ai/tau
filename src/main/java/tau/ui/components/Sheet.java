package tau.ui.components;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Window;
import java.awt.event.HierarchyEvent;

import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Holds one page of several that share a place, such as a tab's, and lays it
 * out only while it is on view. Swing lays out what is hidden behind another
 * page too, whenever the window or the hidden page itself changes size: a long
 * chat takes a good part of a second, on every change to any other page. A
 * page in a sheet keeps the layout it had while hidden, and is laid out again
 * as it comes on view, before it is painted.
 */
@SuppressWarnings("serial")
public class Sheet extends JPanel {

	/** An empty sheet, for a page still to come. */
	public Sheet() {
		super(new BorderLayout());
		setOpaque(false);
		addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0 || !isShowing() || isValid()) return;
			// Something further out was hidden, and was laid out without this: Swing takes all within it as done.
			if (getParent() != null) getParent().invalidate();
			revalidate();
		});
	}

	public Sheet(JComponent page) {
		this();
		add(page, BorderLayout.CENTER);
	}

	@Override
	protected void validateTree() {
		if (onView()) super.validateTree();
	}

	/** Whether nothing up to the window hides this. The window itself may be hidden: it is laid out before it shows. */
	private boolean onView() {
		for (Component c = this; c != null && !(c instanceof Window); c = c.getParent()) {
			if (!c.isVisible()) return false;
		}
		return true;
	}
}
