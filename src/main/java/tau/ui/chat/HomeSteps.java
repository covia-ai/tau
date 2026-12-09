package tau.ui.chat;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import javax.swing.SwingUtilities;

/**
 * Whether the chat shows the steps from Home, the exchanges the venue makes
 * itself (memory it hands the agent), in every reply. Off, they are folded
 * away and each reply's opened steps offer them on a link; on, they show
 * in every reply. The owner's choice for this computer, set from the View
 * menu; event thread only.
 */
public final class HomeSteps {

	private static boolean shown;
	private static final Set<ExpandableActivity> CHIPS = Collections.newSetFromMap(new WeakHashMap<>());

	private HomeSteps() {
	}

	/** Whether every reply shows its steps from Home. */
	public static boolean shown() {
		return shown;
	}

	/** Shows or folds away the steps from Home in every open chat. */
	public static void show(boolean on) {
		if (shown == on) return;
		shown = on;
		Runnable redraw = () -> {
			for (ExpandableActivity chip : java.util.List.copyOf(CHIPS)) chip.homeStepsChanged();
		};
		if (SwingUtilities.isEventDispatchThread()) redraw.run();
		else SwingUtilities.invokeLater(redraw);
	}

	static void track(ExpandableActivity chip) {
		CHIPS.add(chip);
	}
}
