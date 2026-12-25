package tau.ui.shell;

import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;

/** Shortcut keys: ⌘ on macOS, Ctrl elsewhere, and how a shortcut is written. */
public final class Keys {

	private Keys() {
	}

	public static boolean mac() {
		return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("mac");
	}

	/** The menu shortcut modifier; works headless too, where the toolkit cannot be asked. */
	public static int menu() {
		if (!GraphicsEnvironment.isHeadless()) {
			try {
				return Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
			} catch (RuntimeException e) {
				// fall through
			}
		}
		return mac() ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
	}

	/** Back to the last place: ⌘[ on macOS, Alt+Left elsewhere, as browsers have it. */
	public static KeyStroke back() {
		return mac() ? KeyStroke.getKeyStroke(KeyEvent.VK_OPEN_BRACKET, menu())
			: KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK);
	}

	/** Forward again after {@link #back}. */
	public static KeyStroke forward() {
		return mac() ? KeyStroke.getKeyStroke(KeyEvent.VK_CLOSE_BRACKET, menu())
			: KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, InputEvent.ALT_DOWN_MASK);
	}

	/** Runs {@code open} on Shift F10 or the menu key while {@code c} has the focus, where a right-click opens a menu. */
	public static void onMenu(JComponent c, Runnable open) {
		c.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK), "menu");
		c.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), "menu");
		c.getActionMap().put("menu", new AbstractAction() {
			private static final long serialVersionUID = 1L;

			@Override
			public void actionPerformed(ActionEvent e) {
				open.run();
			}
		});
	}

	/** Lets Enter press a toggle button, as Space does: Swing gives it to other buttons alone. */
	public static <B extends JToggleButton> B onEnter(B button) {
		button.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "pressed");
		button.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("released ENTER"), "released");
		return button;
	}

	/**
	 * Lets the keyboard press {@code c}, which is drawn rather than a button:
	 * Tab reaches it, Enter and Space run {@code action}, and it is repainted
	 * as the focus comes and goes, for it to draw its ring.
	 */
	public static void onPress(JComponent c, Runnable action) {
		c.setFocusable(true);
		c.setRequestFocusEnabled(false);
		c.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "press");
		c.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "press");
		c.getActionMap().put("press", new AbstractAction() {
			private static final long serialVersionUID = 1L;

			@Override
			public void actionPerformed(ActionEvent e) {
				action.run();
			}
		});
		c.addFocusListener(new FocusAdapter() {
			@Override
			public void focusGained(FocusEvent e) {
				c.repaint();
			}

			@Override
			public void focusLost(FocusEvent e) {
				c.repaint();
			}
		});
	}

	/** A shortcut as the platform writes it: ⌘K on macOS, Ctrl+K elsewhere. */
	public static String text(KeyStroke k) {
		if (k == null) return "";
		String mods = KeyEvent.getModifiersExText(k.getModifiers());
		String key = KeyEvent.getKeyText(k.getKeyCode());
		if (!mac()) return mods + "+" + key;
		String t = mods.replace("+", "") + key;
		// Write the symbols out where the UI font has no glyph for them.
		java.awt.Font font = javax.swing.UIManager.getFont("defaultFont");
		if (font == null) font = javax.swing.UIManager.getFont("Label.font");
		if (font != null && font.canDisplayUpTo(t) >= 0) {
			t = t.replace("⌘", "Cmd+").replace("⌃", "Ctrl+").replace("⌥", "Opt+").replace("⇧", "Shift+");
		}
		return t;
	}
}
