package tau.ui.components;

import java.awt.Component;
import java.awt.event.ContainerAdapter;
import java.awt.event.ContainerEvent;

import javax.swing.JComponent;
import javax.swing.JPasswordField;
import javax.swing.JToggleButton;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.Document;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatClientProperties;

/** What the app's text fields do beyond taking text: let a pasted secret be checked, point out the one at fault. */
public final class Fields {

	private Fields() {
	}

	/**
	 * A field for pasting a secret (an API key, a bot token): hidden as it is
	 * typed, with FlatLaf's reveal button to check it before saving.
	 */
	public static <F extends JPasswordField> F secret(F field) {
		Styles.style(field, "showRevealButton: true");
		for (Component c : field.getComponents()) reveal(c);
		// A change of theme makes a new one, and can leave one it no longer uses behind it.
		field.addContainerListener(new ContainerAdapter() {
			@Override
			public void componentAdded(ContainerEvent e) {
				if (!(e.getChild() instanceof JToggleButton)) return;
				for (Component c : field.getComponents()) {
					if (c instanceof JToggleButton && c != e.getChild()) field.remove(c);
				}
				reveal(e.getChild());
			}
		});
		return field;
	}

	/** FlatLaf's reveal button takes no focus, which its style says again on each change of theme, and has no name of its own. */
	private static void reveal(Component c) {
		if (!(c instanceof JToggleButton b)) return;
		b.setFocusable(true);
		b.addPropertyChangeListener("focusable", e -> {
			if (!b.isFocusable()) b.setFocusable(true);
		});
		b.setRequestFocusEnabled(false);
		b.setToolTipText("Show what you typed");
		b.getAccessibleContext().setAccessibleName("Show what you typed");
	}

	/** Outlines {@code field} as the one at fault until its text next changes, and puts the caret there. */
	public static void flag(JTextComponent field) {
		flag(field, field);
	}

	/**
	 * Outlines {@code outlined} (a text area's scroll pane, which carries its
	 * border) as at fault until {@code edited}'s text next changes.
	 */
	public static void flag(JComponent outlined, JTextComponent edited) {
		outlined.putClientProperty(FlatClientProperties.OUTLINE, FlatClientProperties.OUTLINE_ERROR);
		edited.requestFocusInWindow();
		Document document = edited.getDocument();
		document.addDocumentListener(new DocumentListener() {
			private void clear() {
				outlined.putClientProperty(FlatClientProperties.OUTLINE, null);
				document.removeDocumentListener(this);
			}

			@Override
			public void insertUpdate(DocumentEvent e) {
				clear();
			}

			@Override
			public void removeUpdate(DocumentEvent e) {
				clear();
			}

			@Override
			public void changedUpdate(DocumentEvent e) {
				clear();
			}
		});
	}
}
