package tau.ui.settings;

import java.awt.event.HierarchyEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;

/**
 * The secret values a page is showing, which go back behind their masks when
 * the page leaves view, however it is left: another tab, another screen, or
 * the window itself put away.
 */
final class ShownSecrets {

	private final List<Runnable> masks = new ArrayList<>();
	private int visit;

	ShownSecrets(JComponent page) {
		page.addHierarchyListener(e -> {
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !page.isShowing()) left();
		});
	}

	/** {@code mask} hides one row's value, if it is shown. */
	void add(Runnable mask) {
		masks.add(mask);
	}

	/** The rows are about to be built again. */
	void clear() {
		masks.clear();
	}

	/** Which visit to the page this is, so a value that arrives after its owner has left is not shown. */
	int visit() {
		return visit;
	}

	void left() {
		visit++;
		masks.forEach(Runnable::run);
	}
}
