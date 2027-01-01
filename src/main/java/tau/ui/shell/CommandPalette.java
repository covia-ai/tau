package tau.ui.shell;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.IconTile;
import tau.ui.components.IdentityMark;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.Styles;
import tau.ui.components.Theme;

/**
 * Search, the command palette: type to find any screen, Settings page, menu
 * item, or action in {@link Commands}, and the owner's agents, skills, chats
 * and rooms, under headings ({@link Found}). Each row says what it is or where
 * it lives, with its shortcut, so it also teaches the layout. The last row asks
 * the assistant about the words instead. Enter runs the selected row, the arrows
 * move, Esc closes, and so does a click anywhere else in the window. Shown over the
 * window in its layered pane, keeping focus inside while open; closing gives
 * focus back to where it was, unless a click outside took it.
 */
@SuppressWarnings("serial")
public final class CommandPalette extends JPanel {

	private final Commands commands;
	private final JTextField field = new JTextField();
	/** A heading ({@link Found.Section}) and then its rows ({@link Found.Row}), for each. Only a row is ever selected. */
	private final DefaultListModel<Object> model = new DefaultListModel<>();
	private final JList<Object> list = new JList<>(model) {
		@Override
		public boolean getScrollableTracksViewportWidth() {
			return true; // a long second line ends in an ellipsis rather than scrolling sideways
		}
	};
	/** Reads the owner's own things, as Search opens; null when there is nothing but commands. */
	private final Consumer<Consumer<List<Found.Thing>>> reader;
	/** Makes the row that asks the assistant about the words typed; null for none. */
	private final Function<String, Commands.Command> ask;
	/** What was read for this opening: let go on closing. */
	private List<Found.Thing> things = List.of();
	/** Which opening a read is for, so one that ends after it closed is dropped. */
	private int opening;
	/** The owner has moved off the first result: what is read later doesn't move them. */
	private boolean moved;
	private JRootPane root;
	/** What had focus when it opened, given it back on closing. */
	private Component returnTo;
	/** Closes it on a press anywhere else in its window, while it is open. */
	private final java.awt.event.AWTEventListener outside = e -> {
		if (e.getID() == MouseEvent.MOUSE_PRESSED && e.getSource() instanceof Component c
				&& SwingUtilities.getRootPane(c) == root && !SwingUtilities.isDescendingFrom(c, this)) {
			close(false);
		}
	};

	/** What Search is for, on its button and in its field. */
	static final String HINT = "Find anything, or say what you want to do";

	public CommandPalette(Commands commands) {
		this(commands, null, null);
	}

	/**
	 * @param reader reads the owner's agents, skills, chats and rooms, and hands them over on the event thread
	 * @param ask    makes the last row, which asks the assistant about the words typed
	 */
	public CommandPalette(Commands commands, Consumer<Consumer<List<Found.Thing>>> reader, Function<String, Commands.Command> ask) {
		super(new BorderLayout(0, UIScale.scale(6)));
		this.reader = reader;
		this.ask = ask;
		this.commands = commands;
		setOpaque(false);
		setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
		field.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, HINT);
		field.getAccessibleContext().setAccessibleName(HINT);
		field.putClientProperty(FlatClientProperties.TEXT_FIELD_LEADING_ICON, Lucide.icon("search", 16, Theme::muted));
		Styles.classes(field, Styles.LEAD);
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.setCellRenderer(new Row());
		list.setFocusable(false);
		list.addMouseListener(new MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				int i = list.locationToIndex(e.getPoint());
				// A heading does nothing, and neither does the space under the last row.
				if (i >= 0 && list.getCellBounds(i, i).contains(e.getPoint()) && model.get(i) instanceof Found.Row r) run(r.command());
			}
		});
		JScrollPane scroll = new JScrollPane(list, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		add(field, BorderLayout.NORTH);
		add(scroll, BorderLayout.CENTER);

		field.getDocument().addDocumentListener(new DocumentListener() {
			@Override public void insertUpdate(DocumentEvent e) { refilter(); }
			@Override public void removeUpdate(DocumentEvent e) { refilter(); }
			@Override public void changedUpdate(DocumentEvent e) { refilter(); }
		});
		key("ESCAPE", this::close);
		key("ENTER", () -> {
			if (list.getSelectedValue() instanceof Found.Row r) run(r.command());
		});
		key("DOWN", () -> move(1));
		key("UP", () -> move(-1));
		// Focus stays inside while open.
		field.setFocusTraversalKeysEnabled(false);
	}

	private void key(String stroke, Runnable r) {
		field.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(stroke), stroke);
		field.getActionMap().put(stroke, new AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				r.run();
			}
		});
	}

	private void move(int by) {
		int n = model.size();
		if (n == 0) return;
		int i = list.getSelectedIndex();
		if (i < 0 && by < 0) i = 0; // up, with nothing chosen yet, is the last
		// Headings are stepped over. There is no heading without a row, so this ends.
		do i = Math.floorMod(i + by, n); while (!(model.get(i) instanceof Found.Row));
		moved = true;
		select(i);
	}

	private void select(int i) {
		list.setSelectedIndex(i);
		if (i > 0 && model.get(i - 1) instanceof Found.Section) list.ensureIndexIsVisible(i - 1); // its heading too
		list.ensureIndexIsVisible(i);
		// The focus stays in the field, so the field says what Enter would do.
		Commands.Command c = ((Found.Row) model.get(i)).command();
		field.getAccessibleContext().setAccessibleDescription(c.name() + ", " + c.where());
	}

	void refilter() {
		moved = false;
		show(null);
	}

	/** Lists the results again, with {@code keep} still selected if it is there; null for the first. */
	private void show(String keep) {
		String query = field.getText();
		model.clear();
		int selected = -1;
		List<Object> items = new ArrayList<>();
		for (Found.Section s : Found.of(commands, things, query, (ask == null || query.isBlank()) ? null : ask.apply(query))) {
			items.add(s);
			for (Found.Row r : s.rows()) {
				// Nothing is chosen before there are any words or an arrow is pressed: Enter on New chat would clear a message being written.
				if ((selected < 0 && !query.isBlank()) || (keep != null && keep.equals(r.command().id()))) selected = items.size();
				items.add(r);
			}
		}
		model.addAll(items);
		if (selected >= 0) select(selected);
		else field.getAccessibleContext().setAccessibleDescription(null);
		place();
	}

	/** As tall as its results, up to the window's height. */
	private void place() {
		if (root == null || !isOpen()) return;
		JLayeredPane layers = root.getLayeredPane();
		int w = Math.min(UIScale.scale(640), layers.getWidth() - UIScale.scale(32));
		int chrome = getInsets().top + getInsets().bottom + field.getPreferredSize().height + ((BorderLayout) getLayout()).getVgap();
		int h = Math.min(chrome + list.getPreferredSize().height, layers.getHeight() - UIScale.scale(96));
		setBounds((layers.getWidth() - w) / 2, UIScale.scale(64), w, h);
		revalidate();
		layers.repaint();
	}

	/** Opens over {@code root}'s window, with the field empty and focused. */
	public void open(JRootPane root) {
		this.root = root;
		if (!isOpen()) {
			returnTo = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
			java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(outside, java.awt.AWTEvent.MOUSE_EVENT_MASK);
		}
		JLayeredPane layers = root.getLayeredPane();
		if (getParent() != layers) layers.add(this, JLayeredPane.POPUP_LAYER);
		setVisible(true);
		field.setText("");
		refilter();
		layers.revalidate();
		layers.repaint();
		SwingUtilities.invokeLater(field::requestFocusInWindow);
		int mine = ++opening;
		if (reader != null) reader.accept(read -> {
			if (mine != opening || !isOpen()) return;
			things = read;
			show(moved && list.getSelectedValue() instanceof Found.Row r ? r.command().id() : null);
		});
	}

	public boolean isOpen() {
		return isVisible() && getParent() != null;
	}

	/** Closes it, giving focus back to where it was. */
	public void close() {
		close(true);
	}

	/** {@code restore}: give focus back; not after a click outside, which put focus where it wanted. */
	private void close(boolean restore) {
		java.awt.Toolkit.getDefaultToolkit().removeAWTEventListener(outside);
		setVisible(false);
		opening++;
		things = List.of();
		model.clear(); // no chat's title is kept once it has closed
		if (getParent() != null) {
			java.awt.Container p = getParent();
			p.remove(this);
			p.repaint();
		}
		Component back = returnTo;
		returnTo = null;
		if (restore && back != null && back.isShowing()) back.requestFocusInWindow();
	}

	private void run(Commands.Command c) {
		close();
		SwingUtilities.invokeLater(c.action());
	}

	/** For tests: the rows shown for {@code query}. */
	public List<Commands.Command> rowsFor(String query) {
		field.setText(query);
		return java.util.Collections.list(model.elements()).stream()
			.filter(Found.Row.class::isInstance).map(r -> ((Found.Row) r).command()).toList();
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			FlatUIUtils.setRenderingHints(g2);
			int arc = UIScale.scale(24);
			g2.setColor(new Color(0, 0, 0, 60));
			g2.fillRoundRect(2, 4, getWidth() - 4, getHeight() - 4, arc, arc);
			g2.setColor(Theme.card());
			g2.fillRoundRect(0, 0, getWidth() - 2, getHeight() - 4, arc, arc);
			g2.setColor(Theme.line());
			g2.drawRoundRect(0, 0, getWidth() - 3, getHeight() - 5, arc, arc);
		} finally {
			g2.dispose();
		}
	}

	/** A heading, or a row: an icon, the name, then what it is or where it lives, with the shortcut on the right. */
	private static final class Row extends JPanel implements ListCellRenderer<Object> {
		private final IconTile tile = new IconTile("search", IconTile.Family.NEUTRAL, 32);
		private final JLabel name = Labels.heading("");
		private final JLabel where = Labels.small("");
		private final JLabel key = Labels.small("");
		private final JLabel heading = Labels.caption("");
		private boolean selected;

		Row() {
			super(new BorderLayout(UIScale.scale(12), 0));
			setBorder(BorderFactory.createEmptyBorder(6, 12, 6, 10));
			heading.setBorder(BorderFactory.createEmptyBorder(10, 12, 4, 10));
			JPanel text = new JPanel(new BorderLayout());
			text.setOpaque(false);
			text.add(name, BorderLayout.NORTH);
			text.add(where, BorderLayout.SOUTH);
			add(tile, BorderLayout.WEST);
			add(text, BorderLayout.CENTER);
			add(key, BorderLayout.EAST);
		}

		@Override
		public void updateUI() {
			super.updateUI();
			if (heading != null) SwingUtilities.updateComponentTreeUI(heading); // it stands in for the row, so nothing else does
		}

		@Override
		public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected, boolean focus) {
			if (value instanceof Found.Section s) {
				heading.setText(s.more() == 0 ? s.label()
					: s.label() + " · " + s.rows().size() + " of " + (s.rows().size() + s.more()) + ", type more to narrow them down");
				return heading;
			}
			Found.Row r = (Found.Row) value;
			Commands.Command c = r.command();
			this.selected = selected;
			if (r.identity() != null) tile.setIcon(IdentityMark.icon(r.identity(), 18));
			else tile.show(r.icon());
			name.setText(c.name());
			where.setText(c.where());
			key.setText(c.key() != null ? Rail.keyText(c.key()) : "");
			setOpaque(true);
			setBackground(selected ? Theme.warmSurface() : Theme.card());
			name.setForeground(Theme.foreground());
			return this;
		}

		@Override
		protected void paintComponent(Graphics g) {
			super.paintComponent(g);
			if (!selected) return;
			// The edge that marks where you are, as on the sidebar.
			g.setColor(Theme.accentEdge());
			g.fillRect(0, 0, UIScale.scale(3), getHeight());
		}
	}
}
