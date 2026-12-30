package tau.ui.components;

import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Color;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import com.formdev.flatlaf.util.UIScale;

import net.miginfocom.swing.MigLayout;

/**
 * One thing that can be set, on a {@link Card}: its icon on a tile, its name,
 * what it is set to now in words, and the button that changes it, at the right
 * where there is room and under the words where there isn't. The card's edge
 * lights under the pointer. On a card with one button, a click on the icon,
 * the name or empty space does as the button does; its other words can be
 * selected and copied. The keyboard reaches the button alone, and a screen
 * reader hears it with the setting it belongs to.
 */
@SuppressWarnings("serial")
public final class SettingCard extends Card {

	/** Below this width, unscaled, the buttons go under the words. */
	static final int NARROW = 480;
	private static final int TILE = 36;

	private final IconTile tile;
	private final SelectableText title;
	private final JPanel words = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 4, hidemode 3", "[grow,fill]", ""));
	private final JPanel actions = new JPanel();
	/** What a {@link Reveal} on the card shows: in line with the words, or across the whole card where it is narrow. */
	private final JPanel more = new JPanel(new MigLayout("insets 0, fillx, wrap 1, gapy 0, hidemode 3", "[grow,fill]", ""));
	private final List<PressButton> buttons = new ArrayList<>();
	private Runnable press;
	/** What the card shows in place of its words and buttons while the setting is being changed on it. */
	private JComponent editor;
	private boolean narrow;
	/** Whether its buttons, under the words, stand one above another: side by side they would run past the card. */
	private boolean stacked;
	private boolean over;
	private JComponent said;

	/** {@code tip} explains the setting on hover; null for none. */
	public SettingCard(IconTile.Concept concept, String name, String tip) {
		super(12);
		setLayout(new MigLayout("insets 16, fillx, hidemode 3", "[]14[grow,fill]14[]", "[top]"));
		tile = new IconTile(concept, TILE);
		title = new SelectableText(name).bold().size(1).unfocusable();
		title.setToolTipText(tip);
		words.setOpaque(false);
		words.add(title, "growx, wmin 0, w 10::");
		actions.setOpaque(false);
		actions.setVisible(false);
		add(tile);
		add(words);
		add(actions);
		more.setOpaque(false);
		more.setVisible(false);
		add(more);
		place();
		MouseAdapter click = new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				if (press != null && editor == null && SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 1) press.run();
			}
		};
		addMouseListener(click);
		tile.addMouseListener(click);
		title.addMouseListener(click);
	}

	/** The name on the card. */
	public String name() {
		return title.getText();
	}

	/** What it is set to, in ordinary text. */
	public SettingCard says(String text) {
		return adds(new SelectableText(text).unfocusable());
	}

	/** A smaller, quieter line: where the setting comes from, what it means. */
	public SettingCard note(String text) {
		return adds(SelectableText.description(text).small().unfocusable());
	}

	/** Anything else that belongs under the name, at the card's width. */
	public SettingCard adds(JComponent part) {
		words.add(part, "growx, wmin 0, w 10::");
		return this;
	}

	/** Something at its own width under the name, such as a chip or a button. */
	public SettingCard addsOwn(JComponent part) {
		words.add(part, "growx 0, wmin 0");
		return this;
	}

	/** The row that shows and hides more of the card, its arrow in line with the words above, and what it shows. */
	public SettingCard addsRow(Reveal row) {
		// Moved by hand: a layout that lets it start outside its line cuts as much from its end.
		JPanel line = new JPanel(null) {
			@Override
			public Dimension getPreferredSize() {
				Dimension d = row.getPreferredSize();
				return new Dimension(d.width - row.getInsets().left, d.height + UIScale.scale(2));
			}

			@Override
			public void doLayout() {
				Dimension d = row.getPreferredSize();
				row.setBounds(-row.getInsets().left, UIScale.scale(2), d.width, d.height);
			}
		};
		line.setOpaque(false);
		line.add(row);
		words.add(line, "growx, wmin 0");
		more.add(row.body(), "growx, wmin 0, w 10::");
		more.setVisible(true);
		return this;
	}

	/**
	 * A button that changes the setting: {@code spoken} names it with what it
	 * changes, for a screen reader and on hover, as in "Change Scout's model".
	 */
	public SettingCard action(String text, String spoken, Runnable run) {
		PressButton b = Buttons.action(text, run);
		b.getAccessibleContext().setAccessibleName(spoken);
		b.setToolTipText(spoken);
		b.setName(spoken);
		buttons.add(b);
		actions.add(b);
		actions.setVisible(true);
		press = (buttons.size() == 1) ? run : null;
		Cursor c = (press == null) ? null : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);
		setCursor(c);
		tile.setCursor(c);
		title.setCursor(c);
		// Its words are to read and select, whatever the card around them does.
		words.setCursor(Cursor.getDefaultCursor());
		more.setCursor(Cursor.getDefaultCursor());
		place();
		return this;
	}

	/**
	 * Changes the setting on the card itself: {@code editor} takes the place of
	 * everything on it but its name, across its whole width, until null puts
	 * that back.
	 */
	public void edit(JComponent editor) {
		if (this.editor != null) remove(this.editor);
		this.editor = editor;
		boolean open = editor != null;
		for (Component c : words.getComponents()) if (c != title) c.setVisible(!open);
		more.setVisible(!open && more.getComponentCount() > 0);
		actions.setVisible(!open && !buttons.isEmpty());
		Cursor c = (open || press == null) ? null : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);
		setCursor(c);
		tile.setCursor(c);
		title.setCursor(c);
		if (open) add(editor, "cell 0 1 3 1, growx, wmin 0, w 10::");
		revalidate();
		repaint();
	}

	/** The buttons, in reading order. */
	public List<PressButton> buttons() {
		return List.copyOf(buttons);
	}

	/** What came of the last change, under everything else, until the next. */
	public void said(boolean ok, String text) {
		if (said != null) words.remove(said);
		said = outcome(ok, text);
		words.add(said, "growx, wmin 0, w 10::, gaptop 4");
		revalidate();
		repaint();
	}

	/** A line that says what came of a change: a check in green, or what went wrong in red. */
	public static JComponent outcome(boolean ok, String text) {
		Tone tone = ok ? Tone.SUCCESS : Tone.ERROR;
		JPanel line = new JPanel(new MigLayout("insets 0, fillx", "[]6[grow,fill]", "[top]"));
		line.setOpaque(false);
		line.add(Labels.icon(Lucide.icon(ok ? "circle-check" : "circle-alert", 14, tone::colour)), "gaptop 1");
		line.add(new SelectableText(text).small().tone(tone.style()).unfocusable(), "growx, wmin 0, w 10::");
		return line;
	}

	/** Whether the buttons are under the words, for tests. */
	boolean narrow() {
		return narrow;
	}

	private void place() {
		MigLayout layout = (MigLayout) getLayout();
		layout.setComponentConstraints(tile, "cell 0 0");
		layout.setComponentConstraints(words, (narrow ? "cell 1 0 2 1" : "cell 1 0") + ", growx, wmin 0, w 10::");
		layout.setComponentConstraints(more, (narrow ? "cell 0 1 3 1" : "cell 1 1 2 1") + ", growx, wmin 0, w 10::");
		layout.setComponentConstraints(actions, narrow ? "cell 1 2 2 1, growx 0, gaptop 4" : "cell 2 0");
		actions.setLayout(new MigLayout("insets 0, gap 8" + (narrow && !stacked ? "" : ", wrap 1"), narrow && !stacked ? "" : "[fill]", ""));
		revalidate();
	}

	/** How wide its buttons are side by side. */
	private int row() {
		int width = UIScale.scale(8) * Math.max(0, buttons.size() - 1);
		for (PressButton b : buttons) width += b.getPreferredSize().width;
		return width;
	}

	@Override
	public void setBounds(int x, int y, int width, int height) {
		boolean now = width > 0 && width < UIScale.scale(NARROW);
		boolean stack = now && row() > width - UIScale.scale(16 + TILE + 14 + 16);
		if (now != narrow || stack != stacked) {
			narrow = now;
			stacked = stack;
			place();
		}
		super.setBounds(x, y, width, height);
	}

	@Override
	public void addNotify() {
		super.addNotify();
		follow(this);
	}

	private final MouseAdapter hover = new MouseAdapter() {
		@Override
		public void mouseEntered(MouseEvent e) {
			lit(true);
		}

		@Override
		public void mouseExited(MouseEvent e) {
			lit(contains(SwingUtilities.convertPoint(e.getComponent(), e.getPoint(), SettingCard.this)));
		}
	};

	/** Watches the pointer over the card and those of its parts that would keep its events from it. */
	private void follow(Container in) {
		in.removeMouseListener(hover);
		if (in == this || in.getMouseListeners().length > 0) in.addMouseListener(hover);
		for (Component c : in.getComponents()) if (c instanceof Container inner) follow(inner);
	}

	private void lit(boolean now) {
		if (over == now) return;
		over = now;
		repaint();
	}

	@Override
	protected Color outline() {
		return (over && editor == null && !buttons.isEmpty()) ? Theme.fade(Theme.accent(), 0.45f) : super.outline();
	}
}
