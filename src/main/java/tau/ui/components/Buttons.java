package tau.ui.components;

import java.awt.AWTEvent;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.EventQueue;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.function.Supplier;

import javax.accessibility.AccessibleContext;
import javax.swing.AbstractButton;
import javax.swing.ButtonGroup;
import javax.swing.DefaultButtonModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JToggleButton;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;

/**
 * The app's buttons by role. FlatLaf paints each state from the active theme.
 * A JButton takes keyboard focus and fires on release. A PressButton acts on
 * press, and a click on it leaves focus in place, like navigation rows. Tab
 * reaches both.
 */
public final class Buttons {

	private Buttons() {
	}

	/** The one call to action on a screen: Save, Continue, Send. */
	public static JButton primary(String text) {
		return hand(Styles.classes(new Labelled(text), Styles.PRIMARY));
	}

	/**
	 * The button that heads a list — the accent on its own faint tint, the
	 * navigation's selected look — with an icon before its text: New
	 * conversation, New agent. Draw the icon in {@link Theme#accentText} so it
	 * matches the text.
	 */
	public static JButton tinted(String text, Icon icon) {
		JButton b = hand(Styles.classes(new Labelled(text), Styles.TINTED));
		b.setIcon(icon);
		return b;
	}

	/** A quiet action beside the primary one: Back, Cancel, Copy. */
	public static JButton secondary(String text) {
		return hand(Styles.classes(new Labelled(text), Styles.SECONDARY));
	}

	/** An ordinary rounded button for an everyday action. */
	public static JButton plain(String text) {
		JButton b = new Labelled(text);
		b.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_ROUND_RECT);
		return hand(b);
	}

	/** An ordinary rounded button with an icon before its text. */
	public static JButton plain(String text, Icon icon) {
		JButton b = plain(text);
		b.setIcon(icon);
		return b;
	}

	/** A small ordinary button that sits beside a value: Copy, Test. */
	public static JButton small(String text) {
		return hand(Styles.classes(new Labelled(text), Styles.SMALL));
	}

	/** A compact toolbar control, with its text and icon supplied by the host. */
	public static JButton toolbar() {
		return Styles.classes(toolbar(new Labelled(null)), Styles.SMALL);
	}

	/**
	 * A compact control that shows a choice and opens it to be changed, as the
	 * chat's model does: a {@link #toolbar} control with the arrow a drop-down
	 * has after its text, so it reads as something to press.
	 */
	public static JButton opens() {
		return Styles.classes(toolbar(new Opens()), Styles.SMALL);
	}

	/** A {@link Labelled} button with an arrow after its text, stronger under the pointer. */
	@SuppressWarnings("serial")
	private static final class Opens extends Labelled {
		private static final int ARROW = 12, GAP = 4;
		private final Icon arrow = Lucide.icon("chevron-down", ARROW,
			() -> (getModel().isRollover() || isFocusOwner()) ? Theme.foreground() : Theme.muted());

		Opens() {
			super(null);
			setHorizontalAlignment(LEADING);
		}

		@Override
		public Dimension getPreferredSize() {
			Dimension d = super.getPreferredSize();
			return new Dimension(d.width + UIScale.scale(GAP + ARROW), d.height);
		}

		@Override
		protected void paintComponent(java.awt.Graphics g) {
			super.paintComponent(g);
			int end = getWidth() - Math.max(getInsets().right, UIScale.scale(GAP));
			arrow.paintIcon(this, g, end - arrow.getIconWidth(), (getHeight() - arrow.getIconHeight()) / 2);
		}
	}

	/** A filter on the current view. Use a ButtonGroup for mutually exclusive choices. */
	public static JToggleButton filter(String text, boolean selected) {
		return toolbar(new Filter(text, selected));
	}

	/**
	 * A {@link #filter}. In a group the arrow keys choose the next one, which
	 * Swing marks as selected without running its action, so that is done here.
	 */
	@SuppressWarnings("serial")
	static final class Filter extends JToggleButton {
		Filter(String text, boolean selected) {
			super(text, selected);
			tau.ui.shell.Keys.onEnter(this);
		}

		@Override
		public Dimension getPreferredSize() {
			return labelSize(this, super.getPreferredSize());
		}

		@Override
		public void setSelected(boolean selected) {
			boolean was = isSelected();
			super.setSelected(selected);
			if (selected && !was && arrowed(EventQueue.getCurrentEvent())) {
				fireActionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, getActionCommand()));
			}
		}

		/** Whether {@code e} is an arrow key pressed on another filter of this group. */
		boolean arrowed(AWTEvent e) {
			if (!(e instanceof KeyEvent k) || k.getID() != KeyEvent.KEY_PRESSED) return false;
			if (!(k.getComponent() instanceof Filter from) || from == this) return false;
			ButtonGroup group = ((DefaultButtonModel) getModel()).getGroup();
			if (group == null || group != ((DefaultButtonModel) from.getModel()).getGroup()) return false;
			return switch (k.getKeyCode()) {
				case KeyEvent.VK_LEFT, KeyEvent.VK_RIGHT, KeyEvent.VK_UP, KeyEvent.VK_DOWN -> true;
				default -> false;
			};
		}
	}

	static <B extends AbstractButton> B toolbar(B button) {
		button.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
		return hand(button);
	}

	/** An icon-only button with no chrome until hovered; the tooltip names it. */
	public static JButton icon(Icon icon, String tooltip) {
		JButton b = toolbar(new Labelled(null));
		b.setIcon(icon);
		b.setToolTipText(tooltip);
		return b;
	}

	/**
	 * The copy icon beside a value: takes the whole value to the clipboard,
	 * saying so briefly over the button, or does nothing while there is none.
	 * {@code subject} names the value in the tooltip — "the Covia DID".
	 */
	public static JButton copy(String subject, Supplier<String> value) {
		JButton b = icon(Lucide.icon("copy", 16, Theme::muted), "Copy " + subject + " to the clipboard");
		b.getAccessibleContext().setAccessibleName("Copy " + subject);
		b.addActionListener(e -> {
			String v = value.get();
			if (v != null && !v.isBlank()) Clipboard.copy(v, b);
		});
		return b;
	}

	/**
	 * As {@link #copy}, for a secret: the clipboard is cleared again after
	 * {@link Clipboard#SECRET_SECONDS} unless something else was copied since.
	 */
	public static JButton copySecret(String subject, Supplier<String> value) {
		JButton b = icon(Lucide.icon("copy", 16, Theme::muted),
			"Copy " + subject + " (cleared from the clipboard after " + Clipboard.SECRET_SECONDS + " seconds)");
		b.getAccessibleContext().setAccessibleName("Copy " + subject);
		b.addActionListener(e -> {
			String v = value.get();
			if (v != null && !v.isBlank()) Clipboard.copySecret(v, b);
		});
		return b;
	}

	/** Marks a control that draws an outline, so {@link #flush} leaves its edge on the text's line. */
	private static final String OUTLINED = "tau.outlined";

	private static <B extends AbstractButton> B outlined(B button, String role) {
		button.putClientProperty(FlatClientProperties.BUTTON_TYPE, null);
		button.putClientProperty(OUTLINED, Boolean.TRUE);
		return Styles.classes(button, role);
	}

	/** A small outlined action that takes keyboard focus and fires on release. */
	public static JButton action(String text) {
		return outlined(hand(new Labelled(text)), Styles.ACTION);
	}

	/** A removal or other destructive action that fires on release. */
	public static JButton danger(String text) {
		return outlined(hand(new Labelled(text)), Styles.ACTION_DANGER);
	}

	/** A labelled action with a leading icon that fades with the text when unavailable. */
	public static JButton withIcon(JButton button, String icon, Runnable run) {
		button.setIcon(Lucide.icon(icon, 14, Theme::muted));
		button.setDisabledIcon(Lucide.icon(icon, 14, () -> Theme.fade(Theme.muted(), 0.4f)));
		button.addActionListener(e -> run.run());
		return button;
	}

	/**
	 * An action inside the app: a small outlined button that acts on the
	 * press, like the app's other navigation (Change permissions, Open
	 * Connections, Replace token…, Show in Jobs).
	 */
	public static PressButton action(String text, Runnable action) {
		return outlined(new PressButton(text), Styles.ACTION).onPress(action);
	}

	/** As {@link #action}, for one that removes or ends something (Remove…, Sign out…): red text on the outline. */
	public static PressButton danger(String text, Runnable action) {
		return outlined(new PressButton(text), Styles.ACTION_DANGER).onPress(action);
	}

	/**
	 * A link that opens a web page or a doc: small, in the link colour and
	 * underlined, so it reads as leaving the app. {@code open} opens it.
	 */
	public static PressButton web(String text, Runnable open) {
		PressButton b = new WebLink(text);
		Styles.classes(b, Styles.LINK, Styles.SMALL);
		b.onPress(open);
		return b;
	}

	/**
	 * A {@link #web} link: its font underlined whatever size the theme gives
	 * it. Public, so FlatLaf's styling can reach its font by reflection.
	 */
	@SuppressWarnings("serial")
	public static final class WebLink extends PressButton {
		public WebLink(String text) {
			super(text);
		}

		@Override
		public java.awt.Font getFont() {
			java.awt.Font f = super.getFont();
			return (f == null) ? null
				: f.deriveFont(java.util.Map.of(java.awt.font.TextAttribute.UNDERLINE, java.awt.font.TextAttribute.UNDERLINE_ON));
		}

		@Override
		public void setFont(java.awt.Font font) {
			super.setFont(font);
		}
	}

	/** A link that opens {@code url} in the browser. */
	public static PressButton web(String text, String url) {
		return web(text, () -> Links.open(url));
	}

	/**
	 * Quiet text in the accent that shows or moves within what is already on
	 * screen: Show more, Show earlier posts. Neither an action
	 * nor a way out of the app, so neither outlined nor underlined.
	 */
	public static PressButton quiet(String text, Runnable action) {
		PressButton b = new PressButton(text);
		Styles.classes(b, Styles.LINK, Styles.SMALL);
		b.onPress(action);
		return b;
	}

	/** A disclosure in a column of text, such as Show more. */
	public static PressButton inlineQuiet(String text, Runnable action) {
		return Styles.add(quiet(text, action), Styles.INLINE_QUIET);
	}

	/**
	 * The MiG constraint that lines {@code link} (or a row holding links, by
	 * its first) up with the text above: a quiet or web link moves left by its
	 * border and focus insets, twice its left inset, so its words line up; an
	 * outlined action stays put, so its edge does.
	 */
	public static String flush(javax.swing.JComponent link) {
		javax.swing.JComponent first = link;
		if (link instanceof javax.swing.JPanel row && row.getComponentCount() > 0
			&& row.getComponent(0) instanceof javax.swing.JComponent c) first = c;
		if (Boolean.TRUE.equals(first.getClientProperty(OUTLINED))) return "pad 0";
		int in = 2 * first.getInsets().left;
		return "pad 0 -" + in + " 0 -" + in;
	}

	/**
	 * A row of actions or links, each following its label and the current theme.
	 * Add it with {@link #flush} of its first, so it lines up with the text above.
	 */
	public static javax.swing.JPanel linkRow(java.util.List<? extends javax.swing.JComponent> links) {
		javax.swing.JPanel row = new javax.swing.JPanel(new net.miginfocom.swing.MigLayout("insets 0, gapx 8", "", ""));
		row.setOpaque(false);
		for (javax.swing.JComponent a : links) row.add(a, "w pref!");
		return row;
	}

	private static <B extends AbstractButton> B hand(B button) {
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		return button;
	}

	/**
	 * Allow for the difference between measured and painted text at fractional
	 * scales. Even a single missing pixel turns a short label into an ellipsis.
	 * Leave icon-only controls and deliberate sizes alone.
	 */
	static Dimension labelSize(AbstractButton button, Dimension size) {
		if (button.isPreferredSizeSet() || button.getText() == null || button.getText().isEmpty()) return size;
		return new Dimension(size.width + UIScale.scale(4), size.height);
	}

	/** A button named for a screen reader by its text, or by its tooltip when it shows only an icon. */
	@SuppressWarnings("serial")
	static class Labelled extends JButton {
		Labelled(String text) {
			super(text);
		}

		@Override
		public Dimension getPreferredSize() {
			return labelSize(this, super.getPreferredSize());
		}

		@Override
		public AccessibleContext getAccessibleContext() {
			if (accessibleContext == null) {
				accessibleContext = new AccessibleJButton() {
					@Override
					public String getAccessibleName() {
						String name = super.getAccessibleName();
						return (name == null || name.isBlank()) ? getToolTipText() : name;
					}
				};
			}
			return accessibleContext;
		}
	}
}
