package tau.ui.components;

import java.awt.Cursor;
import java.util.function.Supplier;

import javax.swing.AbstractButton;
import javax.swing.Icon;
import javax.swing.JButton;

import com.formdev.flatlaf.FlatClientProperties;

/**
 * The app's action buttons, by role. Their looks are FlatLaf style classes
 * ({@code Button.primary}, {@code Button.tinted}, {@code Button.secondary},
 * {@code Button.link} in {@code tau/ui/FlatLaf.properties}) and FlatLaf
 * button types, so the theme paints every state. Navigation and list rows are not buttons in this
 * sense — they are {@link PressButton}s.
 */
public final class Buttons {

	private Buttons() {
	}

	/** The one call to action on a screen — white on the accent's dark shade: Save, Continue, Send. */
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

	/** A small ordinary button that sits beside a value: Copy, Remove. */
	public static JButton small(String text) {
		return hand(Styles.classes(new Labelled(text), Styles.SMALL));
	}

	/** An icon-only button with no chrome until hovered; the tooltip names it. */
	public static JButton icon(Icon icon, String tooltip) {
		JButton b = new JButton(icon);
		b.putClientProperty(FlatClientProperties.BUTTON_TYPE, FlatClientProperties.BUTTON_TYPE_TOOLBAR_BUTTON);
		b.setToolTipText(tooltip);
		return hand(b);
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

	/**
	 * A small link-like control in the accent that acts on the press, like the
	 * app's other navigation.
	 */
	public static PressButton link(String text, Runnable action) {
		PressButton b = new PressButton(text);
		Styles.classes(b, Styles.LINK, Styles.SMALL);
		b.onPress(action);
		return b;
	}

	/**
	 * A link set in a column of text, as a card's quiet actions are: no left
	 * margin, so its words line up with the text above, and a few pixels to
	 * spare on the right, since a scaled font can measure wider than it was
	 * laid out and the label would be cut to "Replace toke…".
	 */
	public static PressButton inlineLink(String text, Runnable action) {
		PressButton b = link(text, action);
		Styles.style(b, "toolbar.margin: 4,0,4,5");
		return b;
	}

	/**
	 * The MiG constraint that moves {@code link} (or a row holding links, by
	 * its first) left by its border and focus insets, twice its left inset, so
	 * an {@link #inlineLink}'s words line up with the text above it.
	 */
	public static String flush(javax.swing.JComponent link) {
		int in = 2 * link.getInsets().left;
		return "pad 0 -" + in + " 0 -" + in;
	}

	/**
	 * A row of {@link #inlineLink}s, as a card's quiet actions sit: each a few
	 * pixels wider than it measures, fourteen apart. Add it with
	 * {@link #flush} of its first link, so the first word lines up with the
	 * text above.
	 */
	public static javax.swing.JPanel linkRow(java.util.List<? extends javax.swing.JComponent> links) {
		javax.swing.JPanel row = new javax.swing.JPanel(new net.miginfocom.swing.MigLayout("insets 0, gapx 14", "", ""));
		row.setOpaque(false);
		for (javax.swing.JComponent a : links) row.add(a, "w " + (a.getPreferredSize().width + 4) + "!");
		return row;
	}

	/** A link that opens {@code url} in the browser. */
	public static PressButton link(String text, String url) {
		return link(text, () -> Links.open(url));
	}

	private static <B extends AbstractButton> B hand(B button) {
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		return button;
	}

	/**
	 * A button with a label that asks for two pixels more than it needs:
	 * layouts can round a width down by a pixel at fractional UI scales, and a
	 * label one pixel short is cut to "Cre…".
	 */
	@SuppressWarnings("serial")
	static final class Labelled extends JButton {
		Labelled(String text) {
			super(text);
		}

		@Override
		public java.awt.Dimension getPreferredSize() {
			java.awt.Dimension d = super.getPreferredSize();
			if (isPreferredSizeSet() || getText() == null || getText().isEmpty()) return d;
			return new java.awt.Dimension(d.width + 2, d.height);
		}
	}
}
