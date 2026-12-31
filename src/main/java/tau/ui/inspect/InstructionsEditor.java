package tau.ui.inspect;

import static tau.Tau.APP_NAME;

import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.ui.FlatTextBorder;

import net.miginfocom.swing.MigLayout;
import tau.ui.components.Buttons;
import tau.ui.components.PressButton;
import tau.ui.components.SelectableText;
import tau.ui.components.SettingCard;
import tau.ui.components.TextArea;

/**
 * The instructions of an agent being changed, on its page: a box as long as
 * what is in it, so the page is all that scrolls, with what saves them and
 * what leaves them. Blank instructions are refused here; whether a save went
 * through is told to it by {@link #failed}, or by its card closing it.
 */
@SuppressWarnings("serial")
final class InstructionsEditor extends JPanel {

	static final String BLANK = "Write something first, or start from " + APP_NAME + "'s default.";
	private static final int ROWS = 8;

	private final String was;
	private final Consumer<String> save;
	private final Runnable close;
	private final TextArea text = new TextArea(ROWS, 0);
	private final PressButton fresh;
	private final JButton keep = Buttons.primary("Save"), cancel = Buttons.secondary("Cancel");
	private final JPanel said = new JPanel(new MigLayout("insets 0, fillx", "[grow,fill]", ""));
	private boolean saving;

	/**
	 * @param was      the instructions as they are kept, or null for none
	 * @param standard Tau's default for this agent
	 * @param save     writes what was typed; {@link #failed} when it doesn't go through
	 * @param cancel   the owner wants to leave; whoever owns the editor asks about unsaved words
	 * @param close    closes the editor: there was nothing to save
	 */
	InstructionsEditor(String name, String was, String standard, Consumer<String> save, Runnable cancel, Runnable close) {
		super(new MigLayout("insets 4 0 0 0, fillx, wrap 1, gapy 8, hidemode 3", "[grow,fill]", ""));
		this.was = (was == null) ? "" : was;
		this.save = save;
		this.close = close;
		setOpaque(false);
		text.setLineWrap(true);
		text.setWrapStyleWord(true);
		text.setBorder(new FlatTextBorder());
		text.setText(this.was);
		text.setCaretPosition(0);
		text.getAccessibleContext().setAccessibleName("How " + name + " works");
		// Tab goes on to the buttons, as from any other field.
		text.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
		text.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
		// How long it is follows how wide it is.
		text.addComponentListener(new ComponentAdapter() {
			private int width = -1;

			@Override
			public void componentResized(ComponentEvent e) {
				if (text.getWidth() == width) return;
				width = text.getWidth();
				text.revalidate();
			}
		});
		// Typed over what is there, so Undo brings that back.
		fresh = Buttons.action(AgentInspector.DEFAULT_TEXT, () -> {
			text.selectAll();
			text.replaceSelection(standard);
			text.setCaretPosition(0);
			text.requestFocusInWindow();
		});
		add(text, "growx, wmin 0, w 10::");
		add(SelectableText.description("They open every turn, scheduled runs included, from the next message.").small().unfocusable(),
			"growx, wmin 0, w 10::");
		said.setOpaque(false);
		said.setVisible(false);
		add(said, "growx, wmin 0, w 10::");
		JPanel row = new JPanel(new MigLayout("insets 0, gap 8", "", ""));
		row.setOpaque(false);
		row.add(keep);
		row.add(this.cancel);
		add(row, "growx 0");
		add(fresh, "growx 0");
		// Reached with Tab from the end of long instructions, a button comes into view.
		FocusAdapter seen = new FocusAdapter() {
			@Override
			public void focusGained(FocusEvent e) {
				JComponent b = (JComponent) e.getComponent();
				b.scrollRectToVisible(new Rectangle(0, 0, b.getWidth(), b.getHeight()));
			}
		};
		for (JComponent b : new JComponent[] { keep, this.cancel, fresh }) b.addFocusListener(seen);
		keep.addActionListener(e -> save());
		this.cancel.addActionListener(e -> cancel.run());
		getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "edit.cancel");
		getActionMap().put("edit.cancel", new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				cancel.run();
			}
		});
	}

	/** Puts the cursor at the start, with the box in view. */
	void start() {
		text.requestFocusInWindow();
		SwingUtilities.invokeLater(() -> scrollRectToVisible(new Rectangle(0, 0, getWidth(), Math.min(getHeight(), 240))));
	}

	/** Whether there are words here that are not kept yet. */
	boolean dirty() {
		return !text.getText().strip().equals(was.strip());
	}

	private void save() {
		if (saving) return;
		String typed = text.getText().strip();
		if (typed.isEmpty()) {
			say(SettingCard.outcome(false, BLANK));
			text.requestFocusInWindow();
			return;
		}
		if (!dirty()) {
			close.run();
			return;
		}
		busy(true);
		say(SelectableText.description("Saving…").small().unfocusable());
		save.accept(typed);
	}

	/** The save didn't go through: the words stay, to try again, with why. */
	void failed(String why) {
		busy(false);
		say(SettingCard.outcome(false, why));
	}

	private void busy(boolean now) {
		saving = now;
		text.setEditable(!now);
		keep.setEnabled(!now);
		cancel.setEnabled(!now);
		fresh.setEnabled(!now);
	}

	private void say(JComponent line) {
		said.removeAll();
		said.add(line, "growx, wmin 0, w 10::");
		said.setVisible(true);
		revalidate();
		repaint();
		// Long instructions leave it far below the first line.
		SwingUtilities.invokeLater(() -> said.scrollRectToVisible(new Rectangle(0, 0, said.getWidth(), said.getHeight())));
	}

	/** The box itself, for tests. */
	TextArea text() {
		return text;
	}

	JButton saveButton() {
		return keep;
	}

	JButton cancelButton() {
		return cancel;
	}
}
