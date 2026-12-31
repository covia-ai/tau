package tau.ui.inspect;

import java.awt.Dimension;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;

import com.formdev.flatlaf.util.UIScale;

import convex.core.data.ACell;
import net.miginfocom.swing.MigLayout;
import tau.model.AgentRights;
import tau.model.AgentRights.Choice;
import tau.model.AgentRights.Right;
import tau.ui.components.Dialogs;
import tau.ui.components.Labels;
import tau.ui.components.Scrolls;
import tau.ui.components.SelectableText;

/**
 * Setting what an agent may do, permission by permission, from its page: a
 * line for each of {@link AgentRights#all}, with a button for each choice there
 * is. One that a wider permission decides says so and can't be pressed, unless
 * its own could still allow what the wider one only asks about.
 */
final class RightsEditor {

	/** The narrowest the words above the choices run, unscaled. */
	private static final int WIDTH = 520;

	private final ACell caps;
	private final Map<Right, Choice> chosen;
	private final Map<Right, Map<Choice, JRadioButton>> buttons = new LinkedHashMap<>();
	private final Map<Right, SelectableText> notes = new LinkedHashMap<>();
	final JPanel form = new JPanel(new MigLayout("insets 4 8 8 16, fillx, gapy 2, hidemode 3", "[grow,fill]12[center]8[center]8[center]", ""));

	/** @param caps what the agent holds, or starts from when it is Unrestricted */
	RightsEditor(ACell caps, boolean isPrivate, boolean standard) {
		this.caps = caps;
		this.chosen = AgentRights.of(caps);
		form.setOpaque(false);
		String group = null;
		for (Right right : AgentRights.all(caps)) {
			java.util.List<Choice> offered = AgentRights.offered(right, chosen.get(right), isPrivate, standard);
			if (offered == null) continue;
			if (!right.group().equals(group)) {
				group = right.group();
				form.add(Labels.heading(group), "gaptop 10");
				for (Choice c : Choice.values()) form.add(Labels.small(c.label), (c == Choice.OFF) ? "wrap" : "");
			}
			line(right, offered);
		}
		refresh();
	}

	private void line(Right right, java.util.List<Choice> offered) {
		JPanel words = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
		words.setOpaque(false);
		JLabel label = Labels.text(right.words());
		words.add(label, "wmin 0");
		SelectableText note = SelectableText.description("").small();
		words.add(note, "wmin 0, w 10::");
		notes.put(right, note);
		form.add(words, "wmin 0");
		ButtonGroup one = new ButtonGroup();
		Map<Choice, JRadioButton> row = new EnumMap<>(Choice.class);
		for (Choice c : Choice.values()) {
			String place = (c == Choice.OFF) ? "wrap" : "";
			if (!offered.contains(c)) {
				form.add(new JLabel(), place);
				continue;
			}
			JRadioButton button = new JRadioButton();
			button.setOpaque(false);
			button.getAccessibleContext().setAccessibleName(right.words() + ": " + c.label);
			button.setToolTipText(c.label);
			button.addActionListener(e -> {
				chosen.put(right, c);
				refresh();
			});
			one.add(button);
			row.put(c, button);
			form.add(button, place);
		}
		buttons.put(right, row);
	}

	/** Shows each choice as it stands: a permission a wider one decides follows it, and gets its own back when that goes. */
	private void refresh() {
		ACell now = AgentRights.choose(caps, chosen);
		buttons.forEach((right, row) -> {
			AgentRights.Decided decided = AgentRights.decided(now, right);
			// Allowed outright is enough beside a wider one that asks, so that stays open to choose, and the note says what holds without it.
			boolean own = decided == null || decided.choice() == Choice.ASKS && row.containsKey(Choice.ALLOWED);
			Choice shown = own ? chosen.get(right) : decided.choice();
			row.forEach((choice, button) -> {
				button.setSelected(choice == shown);
				button.setEnabled(own);
			});
			notes.get(right).setText((decided == null) ? "" : own && chosen.get(right) == Choice.OFF ? "Asks you first instead, as part of: " + decided.by() : "Comes with: " + decided.by());
			notes.get(right).setVisible(decided != null);
		});
	}

	/** What the owner chose for each permission. */
	Map<Right, Choice> chosen() {
		return new LinkedHashMap<>(chosen);
	}

	/** The button for {@code choice} of {@code right}, or null when it isn't offered. */
	JRadioButton button(Right right, Choice choice) {
		Map<Choice, JRadioButton> row = buttons.get(right);
		return (row == null) ? null : row.get(choice);
	}

	/**
	 * Asks what {@code name}, which holds {@code caps}, may do, and gives
	 * {@code save} the choices that differ, or when it is Unrestricted, all of
	 * them. Nothing when none does.
	 *
	 * @param maker the agent that made it, whose permissions limit its own, or null
	 */
	static void ask(JComponent parent, String name, ACell caps, boolean unrestricted, boolean isPrivate, boolean standard, String maker,
			Consumer<Map<Right, Choice>> save) {
		RightsEditor editor = new RightsEditor(caps, isPrivate, standard);
		if (!Dialogs.form(parent, "What " + name + " may do", editor.under(words(name, unrestricted, isPrivate, maker), Dialogs.screenHeight(parent)))) return;
		Map<Right, Choice> before = AgentRights.of(caps), next = editor.chosen();
		if (!unrestricted) next.entrySet().removeIf(e -> before.get(e.getKey()) == e.getValue());
		if (!next.isEmpty()) save.accept(next);
	}

	/** The choices under {@code words}, scrolling where they don't all fit a dialog on a screen {@code screenHeight} tall. */
	JPanel under(String words, int screenHeight) {
		SelectableText intro = SelectableText.description(words).small();
		// Sized first, as its height follows its width.
		intro.setSize(UIScale.scale(WIDTH), Short.MAX_VALUE);
		int most = Dialogs.listHeight(screenHeight, intro.getPreferredSize().height + UIScale.scale(24));
		JScrollPane list = Scrolls.vertical(form);
		Dimension whole = list.getPreferredSize();
		// The bar takes its width from the choices, which would cut the longest short.
		if (whole.height > most) list.setPreferredSize(new Dimension(whole.width + list.getVerticalScrollBar().getPreferredSize().width, most));
		JPanel all = new JPanel(new MigLayout("insets 8, fillx, wrap 1, gapy 8", "[grow,fill]", ""));
		all.setOpaque(false);
		all.add(intro, "wmin 0, w " + WIDTH + "::");
		all.add(list, "wmin 0, hmin 0");
		return all;
	}

	static String words(String name, boolean unrestricted, boolean isPrivate, String maker) {
		return (unrestricted ? name + " is Unrestricted now. Once saved, it may do only what is chosen here. " : "")
			+ (maker != null ? AgentInspector.madeBy(name, maker) + " " : "")
			+ "Ask me first waits in your Inbox, scheduled runs included. For writing, it asks before replacing something, not for something new. "
			+ "Allowed never asks. "
			+ (isPrivate ? "It stays on this computer, so it can be given less here, and no more."
				: "Changing other agents and replacing keys can't be allowed without asking, since either could give it more than you chose. "
					+ "Rooms open to everyone stay open to it. Its connections are set in Settings.");
	}
}
