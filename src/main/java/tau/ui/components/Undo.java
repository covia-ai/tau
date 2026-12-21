package tau.ui.components;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.HeadlessException;
import java.awt.KeyboardFocusManager;
import java.awt.Toolkit;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.Locale;

import javax.swing.AbstractAction;
import javax.swing.ActionMap;
import javax.swing.InputMap;
import javax.swing.JPasswordField;
import javax.swing.KeyStroke;
import javax.swing.event.UndoableEditListener;
import javax.swing.text.Document;
import javax.swing.text.JTextComponent;
import javax.swing.undo.CannotRedoException;
import javax.swing.undo.CannotUndoException;
import javax.swing.undo.UndoManager;

/**
 * Undo and redo in the app's text inputs. Swing's text components keep no
 * edit history of their own, so without this the platform's undo keys
 * (Cmd-Z, Cmd-Shift-Z on macOS; Ctrl-Z, Ctrl-Y elsewhere) do nothing, though
 * cut, copy and paste work. {@link #installEverywhere} gives every text
 * component a history the first time it takes focus, so the chat composer,
 * settings fields and dialogs all get it without each wiring its own.
 *
 * <p>A history holds only what the person at the keyboard typed and may see
 * again, never a secret:
 * <ul>
 * <li>a password field has none, nor has an input marked with
 * {@link #keepNoHistory}, for a secret that shows as it is typed;
 * <li>read-only text has none: the app sets it, and it may be a key or a seed;
 * <li>text the app takes out of an input is forgotten ({@link #forget}), as
 * {@link TextArea#setText} does, so undo cannot bring back a key moved into a
 * secret or a message already sent;
 * <li>a lock forgets every input ({@link #forgetAllIn}), so the next person
 * cannot bring back what the last one typed.
 * </ul>
 */
public final class Undo {

	/** The client property holding a component's {@link UndoManager}, once installed. */
	public static final String KEY = "tau.undo";

	static final String UNDO = "tau-undo";
	static final String REDO = "tau-redo";

	/** The client property marking an input that keeps no history ({@link #keepNoHistory}). */
	private static final String NO_HISTORY = "tau.undo.none";

	/** How many edits each input remembers. */
	private static final int LIMIT = 200;

	private static boolean everywhere;

	private Undo() {
	}

	/** Gives every text component undo and redo when it first takes focus. Once per process; idempotent. */
	public static synchronized void installEverywhere() {
		if (everywhere) return;
		everywhere = true;
		KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("permanentFocusOwner", e -> {
			if (e.getNewValue() instanceof JTextComponent text) install(text);
		});
	}

	/** Gives {@code text} an edit history and binds the platform's undo and redo keys to it; a second call does nothing. */
	public static void install(JTextComponent text) {
		if (!mayKeepHistory(text)) return;
		if (text.getClientProperty(KEY) != null) return;
		UndoManager history = new UndoManager();
		history.setLimit(LIMIT);
		// An edit that is not remembered also ends the history before it: those edits describe text that has since changed.
		UndoableEditListener record = e -> {
			if (text.isEditable() && mayKeepHistory(text)) history.addEdit(e.getEdit());
			else history.discardAllEdits();
		};
		text.getDocument().addUndoableEditListener(record);
		// A replaced document starts a fresh history: the old edits belong to the old text.
		text.addPropertyChangeListener("document", e -> {
			if (e.getOldValue() instanceof Document old) old.removeUndoableEditListener(record);
			if (e.getNewValue() instanceof Document now) now.addUndoableEditListener(record);
			history.discardAllEdits();
		});

		ActionMap actions = text.getActionMap();
		actions.put(UNDO, new AbstractAction("Undo") {
			@Override
			public void actionPerformed(ActionEvent e) {
				if (!text.isEditable() || !history.canUndo()) return;
				try {
					history.undo();
				} catch (CannotUndoException ignored) {
					// Nothing left that can be undone.
				}
			}
		});
		actions.put(REDO, new AbstractAction("Redo") {
			@Override
			public void actionPerformed(ActionEvent e) {
				if (!text.isEditable() || !history.canRedo()) return;
				try {
					history.redo();
				} catch (CannotRedoException ignored) {
					// Nothing left that can be redone.
				}
			}
		});

		int menu = menuShortcutMask();
		InputMap keys = text.getInputMap();
		keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu), UNDO);
		keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menu | InputEvent.SHIFT_DOWN_MASK), REDO);
		keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_Y, menu), REDO);
		text.putClientProperty(KEY, history);
	}

	/**
	 * Marks {@code text} as taking a secret that shows as it is typed, such as
	 * a recovery phrase: it keeps no history and loses any it has. A password
	 * field needs no mark.
	 */
	public static <T extends JTextComponent> T keepNoHistory(T text) {
		text.putClientProperty(NO_HISTORY, Boolean.TRUE);
		forget(text);
		return text;
	}

	/** Drops what {@code text} remembers, so undo cannot bring back what it held. */
	public static void forget(JTextComponent text) {
		if (text.getClientProperty(KEY) instanceof UndoManager history) history.discardAllEdits();
	}

	/** Drops the history of every text input under {@code root}. */
	public static void forgetAllIn(Component root) {
		if (root instanceof JTextComponent text) forget(text);
		if (root instanceof Container container) {
			for (Component child : container.getComponents()) forgetAllIn(child);
		}
	}

	private static boolean mayKeepHistory(JTextComponent text) {
		return !(text instanceof JPasswordField) && text.getClientProperty(NO_HISTORY) == null;
	}

	/**
	 * The platform's menu shortcut modifier: Cmd on macOS, Ctrl elsewhere. A
	 * headless toolkit (the tests) refuses to say, so the platform decides there.
	 */
	static int menuShortcutMask() {
		if (!GraphicsEnvironment.isHeadless()) {
			try {
				return Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx();
			} catch (HeadlessException ignored) {
				// Fall through to the platform's convention.
			}
		}
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		return os.startsWith("mac") ? InputEvent.META_DOWN_MASK : InputEvent.CTRL_DOWN_MASK;
	}
}
