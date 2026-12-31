package tau.ui.components;

import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

import javax.swing.JComponent;

/** The system clipboard. */
public final class Clipboard {

	private Clipboard() {
	}

	/** Puts {@code text} on the clipboard; nothing happens for null or empty text. */
	public static void copy(String text) {
		if (text == null || text.isEmpty()) return;
		Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
	}

	/** How long a secret stays on the clipboard before {@link #copySecret} clears it. */
	public static final int SECRET_SECONDS = 60;

	/**
	 * Puts a secret on the clipboard, says so over {@code near}, and clears it
	 * after {@link #SECRET_SECONDS} unless something else has been copied since.
	 */
	public static void copySecret(String text, JComponent near) {
		if (text == null || text.isEmpty()) return;
		copySecret(text);
		Toast.copied(near);
	}

	/** As {@link #copySecret(String, JComponent)}, for a control with words of its own to say. */
	public static void copySecret(String text) {
		if (text == null || text.isEmpty()) return;
		copy(text);
		javax.swing.Timer clear = new javax.swing.Timer(SECRET_SECONDS * 1000,
			e -> clearIfUnchanged(Toolkit.getDefaultToolkit().getSystemClipboard(), text));
		clear.setRepeats(false);
		clear.start();
	}

	/** Empties {@code clipboard} if it still holds exactly {@code text}; true when it did. */
	static boolean clearIfUnchanged(java.awt.datatransfer.Clipboard clipboard, String text) {
		try {
			Object now = clipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor);
			if (!text.equals(now)) return false;
			clipboard.setContents(new StringSelection(""), null);
			return true;
		} catch (Exception e) {
			return false;
		}
	}

	/** Puts {@code text} on the clipboard and says so briefly over {@code near}, the control that asked. */
	public static void copy(String text, JComponent near) {
		if (text == null || text.isEmpty()) return;
		copy(text);
		Toast.copied(near);
	}
}
