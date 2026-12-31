package tau.ui.components;

import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.text.JTextComponent;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;

import net.miginfocom.swing.MigLayout;

/**
 * The app's modal questions, all through {@link JOptionPane} so they match the
 * platform and the theme: confirm, confirm something destructive, prompt for a
 * line, show a form, inform.
 *
 * <p>Every message passes through {@link #body}: plain text becomes wrapping,
 * selectable text no wider than {@link #TEXT_WIDTH}, so no pop-up is cut off
 * or runs wider than the screen it sits on. {@link #message} adds a heading
 * line above the text. Where the action has a name, the button says it
 * ("Remove", "Make it Unrestricted"), and a question about something that
 * can't be undone makes Cancel the default, so Enter and Escape both leave
 * things as they are.
 */
public final class Dialogs {

	/** The widest a pop-up's text runs before it wraps, unscaled. */
	public static final int TEXT_WIDTH = 440;

	/** What a dialog adds above and below its form, with a little air: the title bar, the buttons, and the space round them, unscaled. */
	static final int AROUND_FORM = 150;

	/** The shortest a scrolling list is made, and the screen taken where there is none to ask, unscaled. */
	private static final int LEAST_LIST = 120, SMALL_SCREEN = 640;

	private Dialogs() {
	}

	/** A heading line, then the explanation, wrapped: the shape of every question that has more than a line to say. */
	public static JComponent message(String heading, String body) {
		JPanel p = new JPanel(new MigLayout("insets 0, wrap 1, gapy 8", "[]", "[]"));
		p.setOpaque(false);
		// The lead's size, a half-step over the text, in bold.
		p.add(fit(new SelectableText(heading).bold().size(2f)));
		if (body != null && !body.isBlank()) p.add(fit(new SelectableText(body)));
		return p;
	}

	/**
	 * {@code message} as a pop-up shows it: text wrapped at
	 * {@link #TEXT_WIDTH}, each part of an array in turn, and a component as
	 * it is.
	 */
	public static Object body(Object message) {
		// Text already in HTML lays itself out, as JOptionPane shows it.
		if (message instanceof String s) return s.startsWith("<html>") ? s : fit(new SelectableText(s));
		if (message instanceof Object[] parts) {
			Object[] out = new Object[parts.length];
			for (int i = 0; i < parts.length; i++) out[i] = body(parts[i]);
			return out;
		}
		return message;
	}

	/** Wraps {@code text} at its own width when that is narrower than {@link #TEXT_WIDTH}, else at that. */
	static SelectableText fit(SelectableText text) {
		int max = UIScale.scale(TEXT_WIDTH);
		FontMetrics fm = text.getFontMetrics(text.getFont());
		int widest = 0;
		for (String line : text.getText().split("\n", -1)) widest = Math.max(widest, fm.stringWidth(line));
		java.awt.Insets in = text.getInsets();
		// A few pixels to spare, so a line that just fits isn't wrapped by rounding.
		int width = Math.min(max, widest + in.left + in.right + UIScale.scale(4));
		int spare = in.left + in.right + UIScale.scale(4);
		return text.wrapAt(spare + noLonelyWord(text.getText(), width - spare, fm));
	}

	/**
	 * The width, at most {@code width}, at which no paragraph of {@code text}
	 * ends on a line of one word: narrowed a little at a time, never below
	 * two thirds, and left as it was when no narrower width helps.
	 */
	static int noLonelyWord(String text, int width, FontMetrics fm) {
		if (!lonely(text, width, fm)) return width;
		for (int w = width - width / 25; w >= width * 2 / 3; w -= Math.max(1, width / 25)) {
			if (!lonely(text, w, fm)) return w;
		}
		return width;
	}

	/** Whether a paragraph of {@code text}, wrapped at {@code width} by words, ends on a line of one word. */
	static boolean lonely(String text, int width, FontMetrics fm) {
		for (String para : text.split("\n", -1)) {
			String[] words = para.trim().split("\\s+");
			if (words.length < 2) continue;
			int lines = 1, onLast = 0, used = 0;
			int space = fm.charWidth(' ');
			for (String w : words) {
				int ww = fm.stringWidth(w);
				if (onLast > 0 && used + space + ww > width) {
					lines++;
					onLast = 0;
					used = 0;
				}
				used += (onLast > 0 ? space : 0) + ww;
				onLast++;
			}
			if (lines > 1 && onLast == 1) return true;
		}
		return false;
	}

	private static String cancel() {
		String c = UIManager.getString("OptionPane.cancelButtonText");
		return (c == null) ? "Cancel" : c;
	}

	private static String ok() {
		String c = UIManager.getString("OptionPane.okButtonText");
		return (c == null) ? "OK" : c;
	}

	/** An OK/Cancel question; true when confirmed. */
	public static boolean confirm(Component parent, String title, Object message) {
		startIn(message);
		return JOptionPane.showConfirmDialog(parent, body(message), title,
			JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
	}

	/** A question whose OK says what it does ({@code verb}), with Cancel; true when {@code verb} is chosen. */
	public static boolean confirm(Component parent, String title, Object message, String verb) {
		Object[] options = { verb, cancel() };
		startIn(message);
		return JOptionPane.showOptionDialog(parent, body(message), title, JOptionPane.OK_CANCEL_OPTION,
			JOptionPane.PLAIN_MESSAGE, null, options, verb) == 0;
	}

	/**
	 * An OK/Cancel question about something that can't be undone; true when
	 * confirmed. When the message is only words, Cancel is the default; a form
	 * keeps OK, so Enter in its field submits it.
	 */
	public static boolean confirmDanger(Component parent, String title, Object message) {
		boolean words = message instanceof String || message instanceof JComponent c && !hasInput(c);
		Object[] options = { ok(), cancel() };
		startIn(message);
		return JOptionPane.showOptionDialog(parent, body(message), title, JOptionPane.OK_CANCEL_OPTION,
			JOptionPane.WARNING_MESSAGE, null, options, words ? options[1] : options[0]) == 0;
	}

	/**
	 * A question about something that can't be undone, its risky button
	 * named ({@code verb}: "Remove", "Make it Unrestricted"). Cancel is the
	 * default, so Enter and Escape leave things as they are; true only when
	 * {@code verb} is chosen.
	 */
	public static boolean confirmDanger(Component parent, String title, Object message, String verb) {
		Object[] options = { verb, cancel() };
		startIn(message);
		return JOptionPane.showOptionDialog(parent, body(message), title, JOptionPane.OK_CANCEL_OPTION,
			JOptionPane.WARNING_MESSAGE, null, options, options[1]) == 0;
	}

	/**
	 * Puts the cursor in a form's first field once it shows, or in the one
	 * {@link Fields#flag flagged} as at fault, where otherwise the dialog's
	 * button would have the keyboard. A form that opens with a tick or a
	 * choice to make is left as it is.
	 */
	private static void startIn(Object message) {
		if (message instanceof Object[] parts) {
			for (Object part : parts) startIn(part);
			return;
		}
		if (!(message instanceof JComponent form)) return;
		form.addHierarchyListener(new HierarchyListener() {
			@Override
			public void hierarchyChanged(HierarchyEvent e) {
				if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0 || !form.isShowing()) return;
				form.removeHierarchyListener(this);
				Window dialog = SwingUtilities.getWindowAncestor(form);
				if (dialog == null) return;
				dialog.addWindowFocusListener(new WindowAdapter() {
					@Override
					public void windowGainedFocus(WindowEvent opened) {
						dialog.removeWindowFocusListener(this);
						// The option pane gives its default button the keyboard on this same event, so go after it.
						SwingUtilities.invokeLater(() -> {
							JComponent field = firstField(form);
							if (field != null) field.requestFocusInWindow();
						});
					}
				});
			}
		});
	}

	/** The field flagged as at fault, else the first input when it is one to type in or a list to choose from; else null. */
	static JComponent firstField(Component form) {
		List<JComponent> inputs = new ArrayList<>();
		inputs(form, inputs);
		for (JComponent c : inputs) {
			// A text area's outline is on the scroll pane around it.
			if (flagged(c) || SwingUtilities.getUnwrappedParent(c) instanceof JViewport v
				&& v.getParent() instanceof JScrollPane scroll && flagged(scroll)) return c;
		}
		return (inputs.isEmpty() || inputs.getFirst() instanceof AbstractButton) ? null : inputs.getFirst();
	}

	private static boolean flagged(JComponent c) {
		return FlatClientProperties.OUTLINE_ERROR.equals(c.getClientProperty(FlatClientProperties.OUTLINE));
	}

	private static void inputs(Component c, List<JComponent> out) {
		if (!c.isVisible() || !(c instanceof JComponent j)) return;
		if (c instanceof JTextComponent t) {
			if (t.isEditable() && t.isEnabled() && t.isFocusable()) out.add(t);
		} else if (c instanceof JComboBox<?> || c instanceof AbstractButton) {
			if (c.isEnabled() && c.isFocusable()) out.add(j);
		} else {
			for (Component child : j.getComponents()) inputs(child, out);
		}
	}

	/** Whether {@code c} holds a field the person types or chooses in. */
	static boolean hasInput(Component c) {
		if (c instanceof javax.swing.text.JTextComponent t) return t.isEditable();
		if (c instanceof javax.swing.JComboBox<?> || c instanceof javax.swing.AbstractButton) return true;
		if (c instanceof java.awt.Container k) {
			for (Component child : k.getComponents()) if (hasInput(child)) return true;
		}
		return false;
	}

	/**
	 * A question answered with named actions rather than OK/Cancel — "Stop
	 * waiting" / "Keep waiting". True when {@code yes} is chosen; {@code no} is
	 * the default, so Enter and Escape both keep things as they are.
	 */
	public static boolean choose(Component parent, String title, Object message, String yes, String no) {
		Object[] options = {yes, no};
		return JOptionPane.showOptionDialog(parent, body(message), title, JOptionPane.YES_NO_OPTION,
			JOptionPane.QUESTION_MESSAGE, null, options, no) == JOptionPane.YES_OPTION;
	}

	/**
	 * A question answered with one of several named actions. The last is the
	 * default, so Enter keeps things as they are; Escape answers -1.
	 *
	 * @return the index of the chosen action, or -1 when the dialog is closed
	 */
	public static int choose(Component parent, String title, Object message, String... actions) {
		return JOptionPane.showOptionDialog(parent, body(message), title, JOptionPane.DEFAULT_OPTION,
			JOptionPane.QUESTION_MESSAGE, null, actions, actions[actions.length - 1]);
	}

	/** The height left for a window on the screen {@code parent} is on, menu bar and dock taken off. */
	public static int screenHeight(Component parent) {
		GraphicsConfiguration screen = (parent == null) ? null : parent.getGraphicsConfiguration();
		if (screen == null) return UIScale.scale(SMALL_SCREEN);
		Insets taken = Toolkit.getDefaultToolkit().getScreenInsets(screen);
		return screen.getBounds().height - taken.top - taken.bottom;
	}

	/**
	 * The tallest a form's scrolling list may be, so that the dialog's buttons
	 * stay on a screen with {@code screenHeight} left, where the form holds
	 * {@code beside} more. A dialog is as tall as its form asks to be, and the
	 * owner can't make it smaller, so a long list needs this.
	 */
	public static int listHeight(int screenHeight, int beside) {
		return Math.max(UIScale.scale(LEAST_LIST), screenHeight - beside - UIScale.scale(AROUND_FORM));
	}

	/** A form in a dialog with OK and Cancel; true when accepted. */
	public static boolean form(Component parent, String title, JComponent form) {
		return confirm(parent, title, form);
	}

	/** Asks for a line of text, pre-filled with {@code initial}; null when cancelled. */
	public static String prompt(Component parent, String title, String message, String initial) {
		Object answer = JOptionPane.showInputDialog(parent, body(message), title,
			JOptionPane.PLAIN_MESSAGE, null, null, initial);
		return (answer == null) ? null : answer.toString();
	}

	public static void info(Component parent, String title, Object message) {
		JOptionPane.showMessageDialog(parent, body(message), title, JOptionPane.INFORMATION_MESSAGE);
	}

	/** A message with no stock icon, for content that carries its own mark (About). */
	public static void plain(Component parent, String title, Object message) {
		JOptionPane.showMessageDialog(parent, body(message), title, JOptionPane.PLAIN_MESSAGE);
	}

	/** Information with the app's own icon in place of the platform's. */
	public static void info(Component parent, String title, Object message, Icon icon) {
		JOptionPane.showMessageDialog(parent, body(message), title, JOptionPane.INFORMATION_MESSAGE, icon);
	}

	public static void warn(Component parent, String title, Object message) {
		JOptionPane.showMessageDialog(parent, body(message), title, JOptionPane.WARNING_MESSAGE);
	}
}
