package tau.ui.components;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.accessibility.AccessibleContext;
import javax.accessibility.AccessibleState;
import javax.accessibility.AccessibleStateSet;
import javax.swing.AbstractAction;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.Timer;
import javax.swing.UIManager;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.character.Motion;

/**
 * A quiet row that shows or hides a visual: a chevron and a plain label
 * ("Show timeline", "Hide timeline") in the secondary text colour, with no
 * tile and no button chrome. It is focusable; Enter and Space toggle it; its
 * accessible name is its label and its state reads as expanded or collapsed.
 *
 * <p>The visual sits in {@link #body()}, which the caller places where it
 * belongs (the row in a header, the body under it). A click opens or closes
 * the body over {@value #MILLIS} ms, or at once when motion is reduced. A
 * closed body is not visible at all, so nothing in it is showing and nothing
 * in it animates or ticks.
 *
 * <p>Given a {@link Memory} and a key, the row remembers whether it was left
 * open. It starts closed otherwise.
 */
@SuppressWarnings("serial")
public class Reveal extends JButton {

	/** How long opening or closing takes, at full motion. */
	public static final int MILLIS = 150;
	private static final int FRAME = 15;
	private static final int CHEVRON = 12;

	/** Where a row remembers whether it was left open. */
	public interface Memory {
		/** The value kept under {@code key}, or null. */
		String get(String key);

		/** Keeps {@code value} under {@code key}. */
		void put(String key, String value);

		/** Remembers nothing: every row starts closed. */
		Memory NONE = new Memory() {
			@Override
			public String get(String key) {
				return null;
			}

			@Override
			public void put(String key, String value) {
			}
		};
	}

	private final String noun;
	private final Body body;
	private final Icon openIcon = Lucide.icon("chevron-down", CHEVRON, Theme::muted);
	private final Icon closedIcon = Lucide.icon("chevron-right", CHEVRON, Theme::muted);
	private final List<Consumer<Boolean>> listeners = new ArrayList<>();
	private String lead = "";
	private Memory memory = Memory.NONE;
	private String key;
	private boolean open;
	private java.util.function.Supplier<Motion> motion = Motion::get;

	/** A row reading "Show {@code noun}" or "Hide {@code noun}" over {@code content}. */
	public Reveal(String noun, JComponent content) {
		super("");
		this.noun = noun;
		this.body = new Body(content);
		setContentAreaFilled(false);
		setBorderPainted(false);
		setFocusPainted(false);
		setOpaque(false);
		setRolloverEnabled(true);
		// A click leaves the focus where it was (the chat's composer keeps it); Tab still reaches the row.
		setRequestFocusEnabled(false);
		setHorizontalAlignment(LEFT);
		setIconTextGap(UIScale.scale(4));
		setMargin(new java.awt.Insets(2, 2, 2, 4));
		putClientProperty("FlatLaf.styleClass", Styles.SMALL);
		addActionListener(e -> toggle());
		getInputMap(WHEN_FOCUSED).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "reveal.toggle");
		getActionMap().put("reveal.toggle", new AbstractAction() {
			@Override
			public void actionPerformed(ActionEvent e) {
				toggle();
			}
		});
		apply();
	}

	/**
	 * Remembers whether the row was left open under {@code key} in
	 * {@code memory}, and opens it now if it was.
	 */
	public Reveal remembered(Memory memory, String key) {
		this.memory = (memory != null) ? memory : Memory.NONE;
		this.key = key;
		setOpen("open".equals(this.memory.get(key)));
		return this;
	}

	/** Words before the label, as in "Used 3 tools · Show steps". */
	public Reveal lead(String words) {
		this.lead = (words == null) ? "" : words;
		apply();
		return this;
	}

	/** Runs with the new state after every open or close. */
	public Reveal onChange(Consumer<Boolean> action) {
		listeners.add(action);
		return this;
	}

	/**
	 * For a row in a dialog: fits the window to what it holds after every open
	 * or close, moved up where it would pass the foot of the screen. It opens
	 * at once, since a window fitted while the body still moves cuts it off.
	 */
	public Reveal fitsWindow() {
		motion = () -> Motion.OFF;
		return onChange(open -> {
			java.awt.Window w = javax.swing.SwingUtilities.getWindowAncestor(this);
			if (w == null) return;
			w.pack();
			java.awt.Rectangle screen = w.getGraphicsConfiguration().getBounds();
			java.awt.Insets in = w.getToolkit().getScreenInsets(w.getGraphicsConfiguration());
			int over = w.getY() + w.getHeight() - (screen.y + screen.height - in.bottom);
			if (over > 0) w.setLocation(w.getX(), Math.max(screen.y + in.top, w.getY() - over));
		});
	}

	/** The panel that holds the visual: place it where the visual belongs. */
	public JComponent body() {
		return body;
	}

	public boolean isOpen() {
		return open;
	}

	/** Opens or closes at once, as when a screen is restored or a test asks. */
	public void setOpen(boolean open) {
		change(open, false);
	}

	/** Opens or closes as a click does: over {@value #MILLIS} ms at full motion, and remembered. */
	public void toggle() {
		change(!open, motion.get() == Motion.FULL);
		if (key != null) memory.put(key, open ? "open" : "closed");
	}

	/** Where the row reads the motion level, for tests. */
	Reveal motion(java.util.function.Supplier<Motion> level) {
		this.motion = level;
		return this;
	}

	/** Whether the body is moving now, for tests. */
	boolean moving() {
		return body.timer.isRunning();
	}

	private void change(boolean to, boolean animate) {
		if (open == to) return;
		boolean was = open;
		open = to;
		apply();
		body.go(to, animate);
		AccessibleContext ac = accessibleContext;
		if (ac != null) {
			ac.firePropertyChange(AccessibleContext.ACCESSIBLE_STATE_PROPERTY,
				was ? AccessibleState.EXPANDED : AccessibleState.COLLAPSED,
				to ? AccessibleState.EXPANDED : AccessibleState.COLLAPSED);
		}
		for (Consumer<Boolean> l : List.copyOf(listeners)) l.accept(to);
	}

	private void apply() {
		setText(lead + (open ? "Hide " : "Show ") + noun);
		setIcon(open ? openIcon : closedIcon);
		revalidate();
		repaint();
	}

	@Override
	public Color getForeground() {
		// Secondary text, a step stronger under the pointer.
		return (getModel() != null && getModel().isRollover()) ? Theme.foreground() : Theme.muted();
	}

	@Override
	public Dimension getMaximumSize() {
		return getPreferredSize();
	}

	@Override
	protected void paintComponent(Graphics g) {
		super.paintComponent(g);
		if (!isFocusOwner()) return;
		Color ring = UIManager.getColor("Component.focusColor");
		if (ring == null) ring = Theme.blue();
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setColor(ring);
			float w = UIScale.scale(1.5f);
			g2.setStroke(new BasicStroke(w));
			int arc = UIScale.scale(6);
			g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, arc, arc);
		} finally {
			g2.dispose();
		}
	}

	@Override
	public AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) {
			accessibleContext = new AccessibleJButton() {
				@Override
				public AccessibleStateSet getAccessibleStateSet() {
					AccessibleStateSet s = super.getAccessibleStateSet();
					s.add(AccessibleState.EXPANDABLE);
					s.add(open ? AccessibleState.EXPANDED : AccessibleState.COLLAPSED);
					return s;
				}
			};
		}
		return accessibleContext;
	}

	/**
	 * The holder of the visual: as tall as the visual when open, nothing and
	 * not visible when closed, and a share of its height while it moves.
	 */
	private static final class Body extends JPanel {
		private final JComponent content;
		private final Timer timer;
		private float shown;
		private float from;
		private float to;
		private long started;

		Body(JComponent content) {
			super(null);
			this.content = content;
			setOpaque(false);
			setAlignmentX(LEFT_ALIGNMENT);
			add(content);
			timer = new Timer(FRAME, e -> step());
			setVisible(false);
		}

		void go(boolean open, boolean animate) {
			to = open ? 1f : 0f;
			if (!animate) {
				timer.stop();
				shown = to;
				setVisible(open);
				reflow();
				return;
			}
			from = shown;
			started = System.nanoTime();
			setVisible(true);
			if (!timer.isRunning()) timer.start();
			reflow();
		}

		private void step() {
			float t = Math.min(1f, (System.nanoTime() - started) / (MILLIS * 1_000_000f));
			float eased = 1f - (1f - t) * (1f - t);
			shown = from + (to - from) * eased;
			if (t >= 1f) {
				timer.stop();
				shown = to;
				if (to == 0f) setVisible(false);
			}
			reflow();
		}

		private void reflow() {
			revalidate();
			java.awt.Container p = getParent();
			if (p instanceof JComponent j) j.revalidate();
			repaint();
		}

		@Override
		public Dimension getPreferredSize() {
			Dimension d = content.getPreferredSize();
			return new Dimension(d.width, Math.round(d.height * shown));
		}

		@Override
		public Dimension getMinimumSize() {
			Dimension d = content.getMinimumSize();
			return new Dimension(d.width, Math.round(d.height * shown));
		}

		@Override
		public Dimension getMaximumSize() {
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}

		@Override
		public void doLayout() {
			int full = content.getPreferredSize().height;
			int h = timer.isRunning() ? Math.max(getHeight(), full) : getHeight();
			content.setBounds(0, 0, getWidth(), h);
		}
	}
}
