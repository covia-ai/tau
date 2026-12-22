package tau.ui.shell;

import static tau.Tau.APP_NAME;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Insets;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;

import com.formdev.flatlaf.ui.FlatUIUtils;
import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Borders;
import tau.ui.components.Buttons;
import tau.ui.components.Labels;
import tau.ui.components.Lucide;
import tau.ui.components.Styles;
import tau.ui.components.Theme;

/**
 * The sidebar: "With you" (the agents working with you now: Tau, then your
 * agents at work or waiting on you, from {@link WithYou}), then the places in
 * their order, then at the foot the status slot and, ruled off below it,
 * Settings, an item like the places. The active one is
 * its 3 px accent edge and bold text; network
 * screens carry a globe and private ones a lock, each with its word in the
 * tooltip and accessible name. The Inbox carries the count pill. Collapsed,
 * the rail shows icons only, and each label moves to the tooltip and the
 * accessible name. Colours are the theme's, read when painting.
 */
@SuppressWarnings("serial")
public final class Rail extends JPanel {

	/** What the rail asks of the window. */
	public interface Host {
		void go(Destination d);

		void openSettings();

		/** Opens agent {@code id}, as the Agents roster's Open does. */
		default void openAgent(String id) {
		}

		/** The Agents roster's menu for agent {@code id}, or null for none. */
		default JPopupMenu agentMenu(String id) {
			return null;
		}
	}

	private final Host host;
	private final Map<Destination, Item> items = new EnumMap<>(Destination.class);
	private final StatusSlot slot = new StatusSlot();
	private final Item settings;
	private Destination active = Destination.HOME;
	private boolean settingsActive;
	private boolean collapsed;
	private int inboxCount;
	private News inboxNews = News.NONE;
	private final JLabel withYouHeader = groupLabel("With you");
	private final JLabel placesHeader = groupLabel("Places");
	private final JPanel withYouRows = column();
	private final List<CrewRow> crew = new ArrayList<>();
	private final JButton more = Buttons.toolbar();
	private WithYou.Rows withYou = WithYou.Rows.NONE;

	public Rail(Host host) {
		super(new BorderLayout());
		this.host = host;
		setOpaque(true);

		JPanel top = column();
		top.setBorder(BorderFactory.createEmptyBorder(8, 0, 0, 0));
		top.add(withYouHeader);
		withYouRows.setAlignmentX(LEFT_ALIGNMENT);
		top.add(withYouRows);
		more.setHorizontalAlignment(SwingConstants.LEFT);
		more.setAlignmentX(LEFT_ALIGNMENT);
		more.setMargin(new Insets(2, 14, 2, 10));
		Styles.classes(more, Styles.SMALL, Styles.MUTED);
		more.addActionListener(e -> host.go(Destination.AGENTS));
		top.add(placesHeader);
		int shortcut = Keys.menu();
		for (Destination d : Destination.values()) {
			Item item = new Item(d.name().toLowerCase(java.util.Locale.ROOT), d.label, d.icon, d.hint, d.register,
				d.keyStroke(shortcut), () -> {
					setActive(d); // a press always lands on the destination
					host.go(d);
				});
			items.put(d, item);
			top.add(item);
			top.add(Box.createVerticalStrut(UIScale.scale(2)));
		}

		JPanel foot = column();
		JPanel status = new JPanel(new BorderLayout());
		status.setOpaque(false);
		status.setBorder(BorderFactory.createEmptyBorder(6, 8, 8, 8));
		status.setAlignmentX(LEFT_ALIGNMENT);
		status.add(slot, BorderLayout.CENTER);
		foot.add(status);
		settings = new Item("settings", "Settings", "settings", "How " + APP_NAME + " looks, runs, and connects",
			Destination.Register.NONE, KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, shortcut), () -> {
				setSettingsActive();
				host.openSettings();
			});
		JPanel last = new JPanel(new BorderLayout());
		last.setOpaque(false);
		last.setBorder(BorderFactory.createCompoundBorder(Borders.hairlineTop(), BorderFactory.createEmptyBorder(6, 0, 8, 0)));
		last.setAlignmentX(LEFT_ALIGNMENT);
		last.add(settings, BorderLayout.CENTER);
		foot.add(last);

		// The destinations scroll if the window is ever too short for them all, so none is out of reach.
		javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(top,
			javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
			javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		scroll.setOpaque(false);
		scroll.getViewport().setOpaque(false);
		scroll.getVerticalScrollBar().setUnitIncrement(UIScale.scale(16));
		scroll.getVerticalScrollBar().setPreferredSize(new Dimension(UIScale.scale(6), 0));
		JPanel holder = new JPanel(new BorderLayout());
		holder.setOpaque(false);
		holder.add(top, BorderLayout.NORTH);
		scroll.setViewportView(holder);
		add(scroll, BorderLayout.CENTER);
		add(foot, BorderLayout.SOUTH);
		setActive(Destination.HOME);
		setWithYou(WithYou.Rows.NONE);
	}

	/** A small muted label over a group of the sidebar's items. */
	private static JLabel groupLabel(String text) {
		JLabel l = Styles.classes(Labels.text(text), Styles.OVERLINE);
		l.setBorder(BorderFactory.createEmptyBorder(10, 16, 4, 8));
		l.setAlignmentX(LEFT_ALIGNMENT);
		return l;
	}

	/**
	 * The agents working with you now. The group and the "Places" label over the
	 * destinations show only while there is a row; collapsed, the rows are a
	 * stack of nodes, each named in its tooltip and accessible name.
	 */
	public void setWithYou(WithYou.Rows rows) {
		withYou = (rows == null) ? WithYou.Rows.NONE : rows;
		withYouRows.removeAll();
		crew.clear();
		for (WithYou.Row r : withYou.shown()) {
			CrewRow row = new CrewRow(r);
			crew.add(row);
			withYouRows.add(row);
		}
		if (withYou.more() > 0) withYouRows.add(more);
		updateGroups();
		revalidate();
		repaint();
	}

	private void updateGroups() {
		boolean any = !withYou.isEmpty();
		withYouHeader.setVisible(any && !collapsed);
		placesHeader.setVisible(any && !collapsed);
		withYouRows.setVisible(any);
		int n = withYou.more();
		more.setText(collapsed ? "+" + n : "+" + n + " more");
		more.setHorizontalAlignment(collapsed ? SwingConstants.CENTER : SwingConstants.LEFT);
		more.setToolTipText(n + " more agents with you: open Agents");
		more.getAccessibleContext().setAccessibleName(n + " more agents with you, open Agents");
		more.setMaximumSize(new Dimension(Integer.MAX_VALUE, more.getPreferredSize().height));
		for (CrewRow r : crew) r.updateLabel();
	}

	/** The "With you" rows on view, for tests and focus. */
	public List<? extends JButton> withYouRows() {
		return List.copyOf(crew);
	}

	/** The "+N more" button, for tests. */
	public JButton withYouMore() {
		return more;
	}

	private static JPanel column() {
		JPanel p = new JPanel();
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		p.setOpaque(false);
		return p;
	}

	@Override
	public Color getBackground() {
		return Theme.sidebar();
	}

	@Override
	public Dimension getPreferredSize() {
		Dimension d = super.getPreferredSize();
		// Window points, as ShellLayout reckons them.
		return new Dimension(collapsed ? ShellLayout.RAIL_ICONS : ShellLayout.RAIL, d.height);
	}

	@Override
	public Dimension getMinimumSize() {
		return new Dimension(getPreferredSize().width, 0);
	}

	/** Labels or icons only; the window decides from {@link ShellLayout} and the person's choice. */
	public void setCollapsed(boolean collapsed) {
		if (this.collapsed == collapsed) return;
		this.collapsed = collapsed;
		for (Item i : items.values()) i.updateLabel();
		settings.updateLabel();
		updateGroups();
		slot.setCollapsed(collapsed);
		revalidate();
		repaint();
	}

	public boolean isCollapsed() {
		return collapsed;
	}

	public void setActive(Destination d) {
		active = d;
		settingsActive = false;
		for (Map.Entry<Destination, Item> e : items.entrySet()) e.getValue().setSelected(e.getKey() == d);
		settings.setSelected(false);
		repaint();
	}

	/** Settings is open: no destination is active, Settings is. */
	public void setSettingsActive() {
		settingsActive = true;
		for (Item i : items.values()) i.setSelected(false);
		settings.setSelected(true);
		repaint();
	}

	public Destination active() {
		return settingsActive ? null : active;
	}

	public void setInboxCount(int count) {
		inboxCount = Math.max(0, count);
		items.get(Destination.INBOX).updateLabel();
		repaint();
	}

	/** The dot beside the Inbox for what is new there and needs no answer. */
	public void setInboxNews(News news) {
		if (news == inboxNews) return;
		inboxNews = news;
		items.get(Destination.INBOX).updateLabel();
		items.get(Destination.INBOX).repaint();
	}

	public News inboxNews() {
		return inboxNews;
	}

	public int inboxCount() {
		return inboxCount;
	}

	public StatusSlot slot() {
		return slot;
	}

	/** The item for a destination, for tests and focus. */
	public JToggleButton item(Destination d) {
		return items.get(d);
	}

	public JToggleButton settingsButton() {
		return settings;
	}

	static String keyText(KeyStroke k) {
		return Keys.text(k);
	}

	/** One place, or Settings: icon, label, register marker, and for the Inbox the count pill. */
	private final class Item extends JToggleButton {
		private final String label;
		private final String hint;
		private final Destination.Register register;
		private final KeyStroke key;
		private final Icon on, off;
		private final Icon marker;
		/** Focus arrived from the keyboard (Tab and friends): only then does the ring show. */
		private boolean keyboardFocus;

		Item(String place, String label, String icon, String hint, Destination.Register register, KeyStroke key,
				Runnable open) {
			this.label = label;
			this.hint = hint;
			this.register = register;
			this.key = key;
			on = tau.ui.components.PlaceIcons.of(place, icon, 18, Theme::accentEdge);
			off = tau.ui.components.PlaceIcons.of(place, icon, 18, Theme::foreground);
			marker = (register.icon != null) ? Lucide.icon(register.icon, 12, Theme::muted) : null;
			setContentAreaFilled(false);
			setBorderPainted(false);
			setFocusPainted(false);
			setRolloverEnabled(true);
			setHorizontalAlignment(SwingConstants.LEFT);
			setIconTextGap(UIScale.scale(10));
			setMargin(new Insets(4, 14, 4, 10));
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			setAlignmentX(LEFT_ALIGNMENT);
			addFocusListener(new java.awt.event.FocusAdapter() {
				@Override
				public void focusGained(java.awt.event.FocusEvent e) {
					java.awt.event.FocusEvent.Cause cause = e.getCause();
					keyboardFocus = LastInput.wasKey() && (cause == java.awt.event.FocusEvent.Cause.TRAVERSAL
						|| cause == java.awt.event.FocusEvent.Cause.TRAVERSAL_FORWARD
						|| cause == java.awt.event.FocusEvent.Cause.TRAVERSAL_BACKWARD
						|| cause == java.awt.event.FocusEvent.Cause.TRAVERSAL_UP
						|| cause == java.awt.event.FocusEvent.Cause.TRAVERSAL_DOWN);
					repaint();
				}

				@Override
				public void focusLost(java.awt.event.FocusEvent e) {
					keyboardFocus = false;
					repaint();
				}
			});
			addActionListener(e -> open.run());
			updateLabel();
		}

		/** How many wait here: the Inbox's count, and nothing for the others. */
		private int count() {
			return (this == items.get(Destination.INBOX)) ? inboxCount : 0;
		}

		private News news() {
			return (this == items.get(Destination.INBOX)) ? inboxNews : News.NONE;
		}

		void updateLabel() {
			setText(collapsed ? null : label);
			setHorizontalAlignment(collapsed ? SwingConstants.CENTER : SwingConstants.LEFT);
			String reg = (register.word != null) ? " · " + register.word : "";
			String count = (count() > 0) ? " · " + count() + " waiting" : "";
			if (news() != News.NONE) count += " · " + news().words;
			setToolTipText(label + reg + count + ": " + hint + " (" + keyText(key) + ")");
			getAccessibleContext().setAccessibleName(label + reg + count);
		}

		@Override
		public Icon getIcon() {
			return isSelected() ? on : off;
		}

		@Override
		public Color getForeground() {
			return Theme.foreground();
		}

		@Override
		public Font getFont() {
			Font f = super.getFont();
			return (f != null && isSelected()) ? f.deriveFont(Font.BOLD) : f;
		}

		@Override
		public Dimension getPreferredSize() {
			Dimension d = super.getPreferredSize();
			return new Dimension(d.width, UIScale.scale(32));
		}

		@Override
		public Dimension getMinimumSize() {
			return new Dimension(0, getPreferredSize().height);
		}

		@Override
		public Dimension getMaximumSize() {
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}

		@Override
		protected void paintComponent(Graphics g) {
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g2);
				int inset = UIScale.scale(8), w = getWidth() - 2 * inset, h = getHeight();
				if (isSelected()) {
					if (Theme.sidebarSelectedFilled()) {
						g2.setColor(Theme.sidebarSelected());
						g2.fill(FlatUIUtils.createComponentRectangle(inset, 0, w, h, UIScale.scale(16f)));
					}
					Borders.paintSelection(g2, inset, h);
				} else if (getModel().isRollover() || (hasFocus() && keyboardFocus)) {
					g2.setColor(Theme.warmSurface());
					g2.fill(FlatUIUtils.createComponentRectangle(inset, 0, w, h, UIScale.scale(16f)));
				}
				if (hasFocus() && keyboardFocus) {
					g2.setColor(UIManagerColor.focus());
					FlatUIUtils.paintOutline(g2, inset, 0, w, h, UIScale.scale(1.5f), UIScale.scale(16f));
				}
			} finally {
				g2.dispose();
			}
			super.paintComponent(g);
			Graphics2D g3 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g3);
				int right = getWidth() - UIScale.scale(16);
				if (count() > 0) {
					right = paintPill(g3, count() > 99 ? "99+" : Integer.toString(count()), right);
				}
				if (news() != News.NONE) {
					// Left of the count; on the collapsed bar, on the icon's other corner.
					int x = collapsed ? getWidth() / 2 - UIScale.scale(12) : right - News.size() - (count() > 0 ? UIScale.scale(6) : 0);
					news().paint(g3, x, collapsed ? UIScale.scale(4) : (getHeight() - News.size()) / 2);
					right = x;
				}
				if (marker != null && !collapsed) {
					marker.paintIcon(this, g3, right - marker.getIconWidth(), (getHeight() - marker.getIconHeight()) / 2);
				}
			} finally {
				g3.dispose();
			}
		}

		/** The count pill, right-aligned (top-right of the icon when collapsed); returns the x left of it. */
		private int paintPill(Graphics2D g2, String text, int right) {
			g2.setFont(getFont().deriveFont(Font.BOLD, UIScale.scale(10f)));
			FontMetrics fm = g2.getFontMetrics();
			int h = UIScale.scale(16);
			int w = Math.max(h, fm.stringWidth(text) + UIScale.scale(8));
			int x = collapsed ? getWidth() / 2 + UIScale.scale(2) : right - w;
			int y = collapsed ? UIScale.scale(2) : (getHeight() - h) / 2;
			g2.setColor(Theme.countPill());
			g2.fillRoundRect(x, y, w, h, h, h);
			g2.setColor(Theme.countPillText());
			g2.drawString(text, x + (w - fm.stringWidth(text)) / 2f, y + (h + fm.getAscent() - fm.getDescent()) / 2f);
			return x - UIScale.scale(6);
		}
	}

	/**
	 * One agent with you: its node in its identity colour (Tau's is the accent),
	 * its name, and its state on the right, "waiting" on the amber pill.
	 * Collapsed, the node alone. A press opens the agent; the context menu (the
	 * right button, Shift F10 or the menu key) is the Agents roster's.
	 */
	private final class CrewRow extends JButton {
		private final WithYou.Row row;

		CrewRow(WithYou.Row row) {
			this.row = row;
			setContentAreaFilled(false);
			setBorderPainted(false);
			setFocusPainted(false);
			setRolloverEnabled(true);
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			setAlignmentX(LEFT_ALIGNMENT);
			addActionListener(e -> host.openAgent(row.id()));
			addMouseListener(new java.awt.event.MouseAdapter() {
				@Override
				public void mousePressed(java.awt.event.MouseEvent e) {
					popup(e);
				}

				@Override
				public void mouseReleased(java.awt.event.MouseEvent e) {
					popup(e);
				}

				private void popup(java.awt.event.MouseEvent e) {
					if (e.isPopupTrigger()) showMenu(e.getX(), e.getY());
				}
			});
			javax.swing.InputMap keys = getInputMap(WHEN_FOCUSED);
			keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_F10, java.awt.event.InputEvent.SHIFT_DOWN_MASK), "menu");
			keys.put(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), "menu");
			getActionMap().put("menu", new javax.swing.AbstractAction() {
				@Override
				public void actionPerformed(java.awt.event.ActionEvent e) {
					showMenu(UIScale.scale(16), getHeight());
				}
			});
			updateLabel();
		}

		WithYou.Row row() {
			return row;
		}

		private void showMenu(int x, int y) {
			JPopupMenu menu = host.agentMenu(row.id());
			if (menu != null) menu.show(this, x, y);
		}

		void updateLabel() {
			setToolTipText(row.spoken());
			getAccessibleContext().setAccessibleName(row.spoken());
		}

		private java.awt.Color node() {
			return row.main() ? Theme.accent() : tau.ui.peers.Colours.of(row.colourKey());
		}

		@Override
		public Dimension getPreferredSize() {
			return new Dimension(UIScale.scale(collapsed ? 40 : 160), UIScale.scale(28));
		}

		@Override
		public Dimension getMinimumSize() {
			return new Dimension(0, getPreferredSize().height);
		}

		@Override
		public Dimension getMaximumSize() {
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}

		@Override
		protected void paintComponent(Graphics g) {
			Graphics2D g2 = (Graphics2D) g.create();
			try {
				FlatUIUtils.setRenderingHints(g2);
				int inset = UIScale.scale(8), w = getWidth() - 2 * inset, h = getHeight();
				boolean keyFocus = hasFocus() && LastInput.wasKey();
				if (getModel().isRollover() || keyFocus) {
					g2.setColor(Theme.warmSurface());
					g2.fill(FlatUIUtils.createComponentRectangle(inset, 0, w, h, UIScale.scale(16f)));
				}
				if (keyFocus) {
					g2.setColor(UIManagerColor.focus());
					FlatUIUtils.paintOutline(g2, inset, 0, w, h, UIScale.scale(1.5f), UIScale.scale(16f));
				}
				float cy = h / 2f;
				float cx = collapsed ? getWidth() / 2f : UIScale.scale(14 + 9);
				tau.ui.components.OrbitMarks.node(g2, cx, cy, tau.ui.components.OrbitMarks.ROW_NODE, node(), Theme.sidebar());
				if (collapsed) {
					if (row.state() == WithYou.State.WAITING) {
						// A small amber dot at the node's upper right: waiting, said in words in the tooltip.
						float d = UIScale.scale(6);
						g2.setColor(tau.ui.components.Tone.WAITING.tint());
						g2.fill(new java.awt.geom.Ellipse2D.Float(cx + UIScale.scale(3), cy - UIScale.scale(9), d, d));
					}
					return;
				}
				Font font = getFont();
				g2.setFont(font);
				FontMetrics fm = g2.getFontMetrics();
				int textY = Math.round(cy + (fm.getAscent() - fm.getDescent()) / 2f);
				int right = getWidth() - UIScale.scale(16);
				String state = row.state().words;
				if (row.state() == WithYou.State.WAITING) {
					Font pillFont = font.deriveFont(Font.BOLD, font.getSize2D() - 2f);
					FontMetrics pm = g2.getFontMetrics(pillFont);
					int ph = UIScale.scale(16), pw = pm.stringWidth(state) + UIScale.scale(12);
					int px = right - pw, py = Math.round(cy - ph / 2f);
					g2.setColor(tau.ui.components.Tone.WAITING.tint());
					g2.fillRoundRect(px, py, pw, ph, ph, ph);
					g2.setColor(tau.ui.components.Tone.WAITING.text());
					g2.setFont(pillFont);
					g2.drawString(state, px + UIScale.scale(6), Math.round(cy + (pm.getAscent() - pm.getDescent()) / 2f));
					right = px - UIScale.scale(6);
				} else {
					Font small = font.deriveFont(font.getSize2D() - 1f);
					FontMetrics sm = g2.getFontMetrics(small);
					g2.setFont(small);
					g2.setColor(Theme.muted());
					int sw = sm.stringWidth(state);
					g2.drawString(state, right - sw, Math.round(cy + (sm.getAscent() - sm.getDescent()) / 2f));
					right -= sw + UIScale.scale(6);
				}
				g2.setFont(font);
				g2.setColor(Theme.foreground());
				int x = Math.round(cx + UIScale.scale(5 + 10));
				String name = row.name();
				int room = right - x;
				if (fm.stringWidth(name) > room) {
					while (name.length() > 1 && fm.stringWidth(name + "…") > room) name = name.substring(0, name.length() - 1);
					name = name + "…";
				}
				g2.drawString(name, x, textY);
			} finally {
				g2.dispose();
			}
		}
	}

	/**
	 * Whether the person's last input was a key press rather than the mouse: a
	 * window's first focus also arrives "by traversal", and must not show the ring.
	 */
	static final class LastInput {
		private static volatile boolean key;

		static {
			try {
				java.awt.Toolkit.getDefaultToolkit().addAWTEventListener(e -> {
					if (e.getID() == java.awt.event.KeyEvent.KEY_PRESSED) key = true;
					else if (e.getID() == java.awt.event.MouseEvent.MOUSE_PRESSED) key = false;
				}, java.awt.AWTEvent.KEY_EVENT_MASK | java.awt.AWTEvent.MOUSE_EVENT_MASK);
			} catch (RuntimeException e) {
				// Headless or restricted: the ring then never shows, which errs on the quiet side.
			}
		}

		static boolean wasKey() {
			return key;
		}
	}

	/** The focus colour, read when painting. */
	private static final class UIManagerColor {
		static Color focus() {
			Color c = javax.swing.UIManager.getColor("Component.focusColor");
			return (c != null) ? c : Theme.blue();
		}
	}
}
