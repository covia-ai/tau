package tau.ui.components;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import javax.accessibility.Accessible;
import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleRole;
import javax.swing.ButtonModel;
import javax.swing.DefaultButtonModel;
import javax.swing.JPopupMenu;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;

import tau.ui.shell.Keys;

/**
 * The app's one button-like control for navigation and item lists: the bottom
 * tabs, the Settings sections, the agent and conversation rows. FlatLaf's
 * tool-bar style supplies the hover and pressed backgrounds and the selected
 * tint; the control adds what those surfaces need and plain buttons lack.
 *
 * <ul>
 *   <li><b>It acts on the press.</b> The {@link #onPress} action runs the moment the button model becomes armed
 *       and pressed — once per press, by mouse or programmatically.</li>
 *   <li><b>Its selected state belongs to its host.</b> A click never toggles it:
 *       the host marks the current tab or row with {@link #setSelected}, and the
 *       theme paints it. (A plain {@link DefaultButtonModel} instead of the
 *       toggle model, which would flip on every release.)</li>
 *   <li><b>A click leaves the keyboard where it was</b>, so the chat composer
 *       keeps it. Tab still reaches the button, Enter and Space press it, and
 *       its focus ring shows only to someone using the keyboard
 *       ({@link KeyFocus#wasKey}).</li>
 *   <li><b>A right-click can open a menu</b> ({@link #onPopup}), on whichever of
 *       press and release the platform treats as the popup trigger. So can
 *       Shift F10 and the menu key.</li>
 *   <li><b>A screen reader hears its words</b>: its text, else that of the labels
 *       laid out in it, else its tooltip.</li>
 * </ul>
 */
@SuppressWarnings("serial")
public class PressButton extends JToggleButton {

	private Runnable onPress;
	private Supplier<JPopupMenu> onPopup;
	private boolean handled;

	public PressButton(String text) {
		super(text);
		setModel(new DefaultButtonModel());
		Buttons.toolbar(this);
		setRequestFocusEnabled(false);
		RowKeys.row(this);
		// FlatLaf leaves Enter to a dialog's default button on a Mac; the actions are the button UI's own.
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"), "pressed");
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke("released ENTER"), "released");
		getModel().addChangeListener(e -> {
			ButtonModel m = getModel();
			// Selection can change inside the callback, and a drag can re-arm the same press.
			if (!m.isPressed()) handled = false;
			else if (m.isArmed() && !handled) {
				handled = true;
				if (onPress != null) press();
			}
		});
		addMouseListener(new MouseAdapter() {
			@Override
			public void mousePressed(MouseEvent e) {
				popup(e);
			}

			@Override
			public void mouseReleased(MouseEvent e) {
				popup(e);
			}
		});
	}

	/**
	 * Runs the action. One that asked something in a dialog took the release of
	 * the press with it, so the button lets go by itself; otherwise it would
	 * stay pressed and miss the next press.
	 */
	private void press() {
		boolean[] waited = new boolean[1];
		javax.swing.SwingUtilities.invokeLater(() -> waited[0] = true); // runs before the action ends only if a dialog did
		onPress.run();
		if (!waited[0]) return;
		getModel().setArmed(false); // first, so letting go is not a click
		getModel().setPressed(false);
	}

	/** Wears the list-row selection: the warm surface with a 3 px bar on the left, as the sidebar marks its item. */
	private boolean listRow;

	/**
	 * The selected look of a row in a list beside the content (the Chats
	 * column): the warm surface, since the column's ground is the content's
	 * own and a white selection would not show on it, plus the sidebar's 3 px
	 * bar, so selection reads the same everywhere.
	 */
	public PressButton listRow() {
		listRow = true;
		return Styles.add(this, Styles.LIST_ROW);
	}

	@Override
	public Dimension getPreferredSize() {
		return Buttons.labelSize(this, super.getPreferredSize());
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		if (listRow && isSelected()) Borders.paintSelection(g, 0, getHeight());
	}

	/** What a press does. */
	public PressButton onPress(Runnable action) {
		this.onPress = action;
		return this;
	}

	/** The menu a right-click opens, built on demand; null for none. */
	public PressButton onPopup(Supplier<JPopupMenu> menu) {
		this.onPopup = menu;
		Keys.onMenu(this, () -> popup(0, getHeight()));
		return this;
	}

	private void popup(MouseEvent e) {
		if (e.isPopupTrigger()) popup(e.getX(), e.getY());
	}

	private void popup(int x, int y) {
		JPopupMenu menu = (onPopup == null) ? null : onPopup.get();
		if (menu != null) menu.show(this, x, y);
	}

	@Override
	public boolean isFocusPainted() {
		return super.isFocusPainted() && KeyFocus.wasKey();
	}

	@Override
	public AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) accessibleContext = new Spoken();
		return accessibleContext;
	}

	/** A push button, since a press never toggles it, named by the words on it. */
	protected class Spoken extends AccessibleAbstractButton {
		@Override
		public AccessibleRole getAccessibleRole() {
			return AccessibleRole.PUSH_BUTTON;
		}

		@Override
		public String getAccessibleName() {
			String name = super.getAccessibleName();
			if (name != null && !name.isBlank()) return name;
			List<String> words = new ArrayList<>();
			words(PressButton.this, words);
			return words.isEmpty() ? getToolTipText() : String.join(", ", words);
		}
	}

	/** What every label and badge showing in {@code in} says, in the order they were added. */
	private static void words(Container in, List<String> out) {
		for (Component c : in.getComponents()) {
			if (!c.isVisible()) continue;
			String said = (c instanceof Accessible a) ? a.getAccessibleContext().getAccessibleName() : null;
			if (said != null && !said.isBlank()) out.add(said.strip());
			else if (c instanceof Container k) words(k, out);
		}
	}
}
