package tau.ui.settings;

import java.awt.BorderLayout;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSeparator;

import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Card;
import tau.ui.components.HintLabel;
import tau.ui.components.Labels;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;
import tau.ui.components.Styles;
import net.miginfocom.swing.MigLayout;

/**
 * Common structure shared by every settings page: a scrolling two-column form on
 * top and a fixed action bar at the bottom (a status note and one primary button)
 * that stays put while the form scrolls. Subclasses populate the form with
 * {@link #addField} and {@link #addSpan}, drive the single {@link #primary}
 * action, and report status with {@link #setNote}. A page has no opening
 * paragraph: each explanation lives at the control it explains, as a hint, a
 * tooltip, or a note only where a consequence must be seen before acting.
 *
 * <p>A page that calls {@link #group} sets what follows on a {@link Card} — the
 * settings that belong together, under an optional heading, each labelled row
 * ruled off from the one above — until the next group or {@link #endGroup}.
 * Cards are opt-in: a page that never groups (Schedule, whose content is its
 * own cards) lays out flat as before.
 */
@SuppressWarnings("serial")
abstract class SettingsPage extends JPanel {

	/** The widest a card gets: on a wide window it keeps a readable measure. */
	static final int CARD_WIDTH = 720;

	/** The columns of a form: labels, then the fields. */
	private static final String COLUMNS = "[]16[grow,fill]";
	/** In a card: a common least label width, so neighbouring cards' fields line up. */
	private static final String CARD_COLUMNS = "[140:pref]16[grow,fill]";

	private final JPanel form = new JPanel(new MigLayout("insets 24 28 14 28, fillx, wrap 2", COLUMNS, ""));
	/** Where rows go: the form, or the card of the group being filled. */
	private JPanel target = form;
	/** Whether the current card has a row yet, so the next labelled row is ruled off from it. */
	private boolean cardHasRow;
	private boolean anyGroup;
	protected final JLabel note = Labels.small(" ");
	protected final JButton primary;

	/** {@code primaryLabel}: the one action's label, or null for a page with nothing to save (General), which then has no action bar. */
	protected SettingsPage(String primaryLabel) {
		super(new BorderLayout());
		primary = (primaryLabel != null) ? Buttons.primary(primaryLabel) : null;
		add(Scrolls.vertical(form), BorderLayout.CENTER);
		if (primary != null) add(actionBar(note, primary), BorderLayout.SOUTH);
	}

	/**
	 * Starts a group: the rows that follow sit on one card, under
	 * {@code title} (null for none). Capped in width, so on a wide window the
	 * cards keep a readable measure rather than stretching edge to edge.
	 */
	protected final void group(String title) {
		// The space between groups goes above the heading, or above the card when there is none.
		int gap = anyGroup ? 20 : 0;
		if (title != null) {
			form.add(Labels.heading(title), "span 2, gapbottom 2, gaptop " + gap);
			gap = 0;
		}
		Card card = new Card();
		card.setLayout(new MigLayout("insets 12 16 12 16, fillx, wrap 2, gapy 10, hidemode 3", CARD_COLUMNS, ""));
		form.add(card, "span 2, growx, wmin 0, wmax " + CARD_WIDTH + ", gaptop " + gap);
		target = card;
		cardHasRow = false;
		anyGroup = true;
	}

	/** Starts a part of the page with a heading and no card: what follows sits on the page itself. */
	protected final void heading(String title) {
		form.add(Labels.heading(title), "span 2, gapbottom 2, gaptop " + ((form.getComponentCount() > 0) ? 20 : 0));
		endGroup();
		anyGroup = true;
	}

	/**
	 * A box or a radio button with what it does in view under it, so nobody has
	 * to hover to read it: a screen reader reads the same words with it.
	 */
	protected static final class Choice extends JPanel {
		private final javax.swing.JToggleButton button;
		private final SelectableText hint = SelectableText.description("").small().unfocusable();

		Choice(javax.swing.JToggleButton button, String hint) {
			super(new MigLayout("insets 0, fillx, wrap 1, gapy 2, hidemode 3", "[grow]", ""));
			setOpaque(false);
			button.setOpaque(false);
			this.button = button;
			add(button, "wmin 0");
			// In line with the button's words.
			add(this.hint, "gapleft 21, growx, wmin 0, w 10::");
			setHint(hint);
		}

		/** What it does, as things stand; null for nothing to say. */
		void setHint(String text) {
			boolean any = text != null && !text.isBlank();
			hint.setText(any ? text : "");
			hint.setVisible(any);
			button.getAccessibleContext().setAccessibleDescription(any ? text : null);
		}

		/** In a narrow window the button's words can be cut; then they show whole on hover. */
		@Override
		public void setBounds(int x, int y, int width, int height) {
			super.setBounds(x, y, width, height);
			button.setToolTipText((width > 0 && button.getPreferredSize().width > width) ? button.getText() : null);
		}
	}

	/** A box or a radio button across the page, with {@code hint} in view under it; null for none. */
	protected final Choice addChoice(javax.swing.JToggleButton button, String hint) {
		Choice c = new Choice(button, hint);
		addSpan(c);
		return c;
	}

	/** Back to the flat form, below the last card. */
	protected final void endGroup() {
		target = form;
	}

	/** A label + field on one row (field grows, capped so it doesn't sprawl). */
	protected final void addField(String label, JComponent field) {
		row(label(label), "", field, "growx, wmax 400");
		new HintLabel(label, null).labels(input(field));
	}

	/** What a label beside {@code field} speaks for: the one input inside it, such as a text area in its scroll pane, else {@code field} itself. */
	static JComponent input(JComponent field) {
		java.util.List<JComponent> inputs = new java.util.ArrayList<>();
		inputs(field, inputs);
		return (inputs.size() == 1) ? inputs.getFirst() : field;
	}

	private static void inputs(JComponent c, java.util.List<JComponent> out) {
		if (c instanceof javax.swing.JComboBox<?> || c instanceof javax.swing.text.JTextComponent t && t.isEditable()) {
			out.add(c);
			return;
		}
		for (java.awt.Component child : c.getComponents()) {
			if (child instanceof JComponent j) inputs(j, out);
		}
	}

	/** A label with a ⓘ hint + field on one row; the label is returned so its text or hint can follow the app's state. */
	protected final HintLabel addField(String label, String hint, JComponent field) {
		HintLabel l = hintLabel(label, hint);
		row(l, "", field, "growx, wmax 400");
		l.labels(input(field));
		// The hint shows under the field as well as on the ⓘ, so nobody has to hover to read it.
		if (hint != null && !hint.isBlank()) {
			SelectableText under = SelectableText.description(hint).small();
			target.add(new javax.swing.JLabel(), "");
			target.add(under, "growx, wmin 0, w 10::, wmax 400, gaptop 0");
			l.showsHintIn(under);
		}
		return l;
	}

	/** A label with a ⓘ hint + a value row that takes whatever width it is given (an identity, a key). */
	protected final HintLabel addValueRow(String label, String hint, JComponent value) {
		HintLabel l = hintLabel(label, hint);
		row(l, "", value, "growx, wmin 0");
		return l;
	}

	/** A label (top-aligned) + a taller/multi-line value on one row; the label is returned so it can be shown and hidden with the value. */
	protected final JLabel addFieldTop(String label, JComponent value) {
		JLabel l = label(label);
		row(l, "aligny top, gaptop 3", value, "growx, wmin 0");
		return l;
	}

	/** A component spanning the full width of the form. */
	protected final void addSpan(JComponent c) {
		span(c, "span 2, growx, wmin 0");
	}

	/** A component spanning both columns but at its natural size, left-aligned. */
	protected final void addSpanLeft(JComponent c) {
		span(c, "span 2");
	}

	/** A full-width component with extra MigLayout constraints (e.g. {@code "h 96!"}). */
	protected final void addSpan(JComponent c, String extra) {
		span(c, "span 2, growx, wmin 0, " + extra);
	}

	/** Rows that show and hide as one, with the rules that set them off ({@link #rows}). */
	protected static final class Rows {
		private final java.util.List<java.awt.Component> parts;

		private Rows(java.util.List<java.awt.Component> parts) {
			this.parts = parts;
		}

		public void setVisible(boolean visible) {
			parts.forEach(c -> c.setVisible(visible));
		}
	}

	/**
	 * Adds the rows {@code add} adds, as one group that shows and hides
	 * together, so a hidden group leaves no stray rule behind on its card.
	 */
	protected final Rows rows(Runnable add) {
		JPanel into = target;
		int before = into.getComponentCount();
		add.run();
		java.util.List<java.awt.Component> parts = new java.util.ArrayList<>();
		for (int i = before; i < into.getComponentCount(); i++) parts.add(into.getComponent(i));
		return new Rows(parts);
	}

	/**
	 * Adds whole groups ({@link #group} and their rows) that show and hide as
	 * one, headings and cards together: a section of the page.
	 */
	protected final Rows section(Runnable add) {
		int before = form.getComponentCount();
		add.run();
		java.util.List<java.awt.Component> parts = new java.util.ArrayList<>();
		for (int i = before; i < form.getComponentCount(); i++) parts.add(form.getComponent(i));
		return new Rows(parts);
	}

	/** A labelled row; on a card, ruled off from the row above. */
	private void row(JComponent label, String labelConstraints, JComponent field, String fieldConstraints) {
		// A row with no label of its own (a link, a Test button) carries on the row above, so no rule parts them.
		boolean carriesOn = label instanceof JLabel l && (l.getText() == null || l.getText().isBlank());
		if (target != form && cardHasRow) {
			// Something spans the card before every row, so a row hidden above cannot shift this one's columns.
			if (carriesOn) target.add(javax.swing.Box.createVerticalStrut(0), "span 2, growx, h 0!");
			else target.add(new JSeparator(), "span 2, growx");
		}
		target.add(label, labelConstraints);
		target.add(field, fieldConstraints);
		cardHasRow = true;
	}

	/** A full-width part of a row group: a list, a note, a row of buttons — never ruled off on its own. */
	private void span(JComponent c, String constraints) {
		target.add(c, constraints);
		cardHasRow = true;
	}

	/** On a card a label reads at full strength; on the flat form, muted beside its field. */
	private JLabel label(String text) {
		return (target != form) ? Labels.text(text) : Labels.muted(text);
	}

	private HintLabel hintLabel(String text, String hint) {
		HintLabel l = new HintLabel(text, hint);
		return (target != form) ? l.unmuted() : l;
	}

	protected final void onPrimary(Runnable action) {
		primary.addActionListener(e -> action.run());
	}

	/** The error the page's note shows, as a fact for {@link tau.ui.nav.NavPage#facts}; none while it shows no error. */
	protected final java.util.List<String> shownError() {
		return noteIsError ? java.util.List.of("The page shows an error: " + note.getText()) : java.util.List.of();
	}

	private boolean noteIsError;

	protected final void setNote(String text, boolean error) {
		noteIsError = error;
		Styles.classes(note, Styles.SMALL, error ? Styles.ERROR : Styles.MUTED);
		note.setText(text);
	}

	protected final void clearNote() {
		setNote(" ", false);
	}

	/**
	 * The fixed action bar for the bottom of a settings screen (excluded from the
	 * scroll): the status note on the left, one primary action on the right, with
	 * a hairline above.
	 */
	private static JComponent actionBar(JComponent note, JButton primary) {
		JPanel bar = new JPanel(new MigLayout("insets 10 28 12 28, fillx", "[grow]12[]", ""));
		bar.setBorder(Borders.hairlineTop());
		bar.add(note, "growx");
		bar.add(primary, "");
		return bar;
	}
}
