package tau.ui.components;

import java.awt.AWTEvent;
import java.awt.Color;
import java.awt.Component;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;

import javax.swing.JComponent;
import javax.swing.JViewport;
import javax.swing.UIManager;

/**
 * What the app does for someone working by keyboard, wherever the focus is.
 * It knows whether the last input was a key or the mouse, so a control can
 * show its focus ring only to someone who is using the keyboard, and once
 * {@link #follow following} it scrolls a control that Tab reaches into view.
 */
public final class KeyFocus {

	private static volatile boolean key;
	private static boolean following;

	static {
		try {
			Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
				if (e.getID() == KeyEvent.KEY_PRESSED) key = true;
				else if (e.getID() == MouseEvent.MOUSE_PRESSED) key = false;
			}, AWTEvent.KEY_EVENT_MASK | AWTEvent.MOUSE_EVENT_MASK);
		} catch (RuntimeException e) {
			// Headless or restricted: the ring then never shows, which errs on the quiet side.
		}
	}

	private KeyFocus() {
	}

	/**
	 * Whether the last input was a key press rather than the mouse. A window's
	 * first focus also arrives "by traversal", and must not show the ring.
	 */
	public static boolean wasKey() {
		return key;
	}

	/** Whether {@code c} has the focus and should show it. */
	public static boolean shows(Component c) {
		return key && c.isFocusOwner();
	}

	/** The colour of a focus ring, read when painting. */
	public static Color ring() {
		Color c = UIManager.getColor("Component.focusColor");
		return (c != null) ? c : Theme.blue();
	}

	/** From now on, a control the keyboard moves the focus to is scrolled into view. Event thread only. */
	public static void follow() {
		if (following) return;
		following = true;
		KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("permanentFocusOwner", e -> {
			if (wasKey() && e.getNewValue() instanceof Component c) reveal(c);
		});
	}

	/**
	 * Scrolls {@code c} into view. A list, table or text that fills a scroll
	 * pane of its own is left to scroll itself, and one taller than what is on
	 * view shows its top.
	 */
	static void reveal(Component c) {
		if (!(c instanceof JComponent j) || c.getParent() instanceof JViewport) return;
		if (!(javax.swing.SwingUtilities.getAncestorOfClass(JViewport.class, c) instanceof JViewport port)) return;
		j.scrollRectToVisible(new Rectangle(0, 0, Math.min(j.getWidth(), port.getExtentSize().width),
			Math.min(j.getHeight(), port.getExtentSize().height)));
	}
}
