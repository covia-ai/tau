package tau.ui.orbit;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

import javax.swing.JComponent;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Theme;
import tau.ui.orbit.OrbitPainter.Palette;

/**
 * The Record's hours: one bar for each hour of today, as tall as the entries
 * that started in it, with a notch under it for entries that failed, timed
 * out, or were cancelled. A click on an hour filters the table under it to
 * that hour, and a second click, or Clear, shows all again; the arrow keys
 * move between hours. A pill over the chosen or hovered hour says what it
 * holds. Nothing glows or moves, and the character never appears here.
 */
@SuppressWarnings("serial")
public final class HourStrip extends JComponent {

	/** The strip's height, in points. */
	public static final int HEIGHT = 120;
	static final double PAD = 20, PILL_ROW = 26, LABELS = 20, NOTCH = 3;

	/**
	 * Today's entries counted by hour.
	 *
	 * @param entries how many started in each hour, 24 of them
	 * @param failed  how many of those failed, timed out, or were cancelled
	 */
	public record Model(int[] entries, int[] failed) {
		public static final Model EMPTY = new Model(new int[24], new int[24]);

		public Model {
			entries = entries.clone();
			failed = failed.clone();
		}

		/** Counts {@code rows} that started on {@code day} in {@code zone}, by hour; those {@code failed} also notch. */
		public static <R> Model of(List<R> rows, ToLongFunction<R> time, Predicate<R> failed, LocalDate day, ZoneId zone) {
			int[] e = new int[24], f = new int[24];
			for (R r : rows) {
				int h = hourOf(time.applyAsLong(r), day, zone);
				if (h < 0) continue;
				e[h]++;
				if (failed.test(r)) f[h]++;
			}
			return new Model(e, f);
		}

		int most() {
			int m = 0;
			for (int n : entries) m = Math.max(m, n);
			return m;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Model m && Arrays.equals(entries, m.entries) && Arrays.equals(failed, m.failed);
		}

		@Override
		public int hashCode() {
			return 31 * Arrays.hashCode(entries) + Arrays.hashCode(failed);
		}
	}

	/** The hour of the day {@code time} falls in on {@code day}, or -1 for another day. */
	public static int hourOf(long time, LocalDate day, ZoneId zone) {
		ZonedDateTime at = Instant.ofEpochMilli(time).atZone(zone);
		return at.toLocalDate().equals(day) ? at.getHour() : -1;
	}

	/** An hour in words: "14:00 to 15:00". */
	public static String span(int hour) {
		return String.format("%02d:00 to %02d:00", hour, (hour + 1) % 24);
	}

	/** What hour {@code h} holds, as its pill says it: "14:00 to 15:00 · 23 entries · 2 failed". */
	public static String words(Model m, int h) {
		int n = m.entries()[h], f = m.failed()[h];
		String s = span(h) + " · " + n + (n == 1 ? " entry" : " entries");
		return (f > 0) ? s + " · " + f + " failed" : s;
	}

	private Model model = Model.EMPTY;
	private int selected = -1, hover = -1;
	private IntConsumer select = h -> {
	};

	public HourStrip() {
		setOpaque(false);
		setFocusable(true);
		setToolTipText("");
		bind(java.awt.event.KeyEvent.VK_RIGHT, "later", () -> step(1));
		bind(java.awt.event.KeyEvent.VK_LEFT, "earlier", () -> step(-1));
		bind(java.awt.event.KeyEvent.VK_ESCAPE, "clear", () -> choose(-1));
		addFocusListener(new java.awt.event.FocusAdapter() {
			@Override
			public void focusGained(java.awt.event.FocusEvent e) {
				repaint();
			}

			@Override
			public void focusLost(java.awt.event.FocusEvent e) {
				repaint();
			}
		});
		addMouseListener(new java.awt.event.MouseAdapter() {
			@Override
			public void mouseClicked(MouseEvent e) {
				int h = at(e);
				if (h < 0) return;
				requestFocusInWindow();
				choose(h == selected ? -1 : h);
			}

			@Override
			public void mouseExited(MouseEvent e) {
				setHover(-1);
			}
		});
		addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			@Override
			public void mouseMoved(MouseEvent e) {
				int h = at(e);
				setHover(h);
				setCursor(java.awt.Cursor.getPredefinedCursor(h >= 0 ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
			}
		});
		updateName();
	}

	/** What choosing an hour does: the screen filters its table to it, or shows all again for -1. */
	public void onSelect(IntConsumer select) {
		this.select = (select != null) ? select : h -> {
		};
	}

	public void setModel(Model next) {
		Model m = (next == null) ? Model.EMPTY : next;
		if (m.equals(model)) return;
		model = m;
		updateName();
		repaint();
	}

	public Model model() {
		return model;
	}

	/** The chosen hour, or -1. */
	public int selected() {
		return selected;
	}

	/** Chooses hour {@code h} (-1 for none) and tells the screen. */
	public void choose(int h) {
		int next = (h >= 0 && h < 24) ? h : -1;
		if (next == selected) return;
		selected = next;
		updateName();
		repaint();
		select.accept(next);
	}

	private void step(int by) {
		int from = (selected < 0) ? (by > 0 ? -1 : 24) : selected;
		choose(Math.max(0, Math.min(23, from + by)));
	}

	private void setHover(int h) {
		if (h == hover) return;
		hover = h;
		repaint();
	}

	private void bind(int key, String name, Runnable r) {
		getInputMap(WHEN_FOCUSED).put(javax.swing.KeyStroke.getKeyStroke(key, 0), name);
		getActionMap().put(name, new javax.swing.AbstractAction() {
			@Override
			public void actionPerformed(java.awt.event.ActionEvent e) {
				r.run();
			}
		});
	}

	private void updateName() {
		int total = 0, failed = 0;
		for (int i = 0; i < 24; i++) {
			total += model.entries()[i];
			failed += model.failed()[i];
		}
		String s = "Today by hour: " + total + (total == 1 ? " entry" : " entries") + (failed > 0 ? ", " + failed + " failed" : "")
			+ (selected >= 0 ? ". Showing " + span(selected) + " only." : ". Choose an hour to show only its entries.");
		getAccessibleContext().setAccessibleName(s);
	}

	@Override
	public javax.accessibility.AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) accessibleContext = new AccessibleJComponent() {
			@Override
			public javax.accessibility.AccessibleRole getAccessibleRole() {
				return javax.accessibility.AccessibleRole.PANEL;
			}
		};
		return accessibleContext;
	}

	/** The hour under x, in points across {@code width}, or -1. */
	static int hourAt(double x, double width) {
		double slot = (width - 2 * PAD) / 24;
		int h = (int) Math.floor((x - PAD) / slot);
		return (h >= 0 && h < 24) ? h : -1;
	}

	private int at(MouseEvent e) {
		double u = UIScale.getUserScaleFactor();
		return hourAt(e.getX() / u, getWidth() / u);
	}

	@Override
	public String getToolTipText(MouseEvent e) {
		int h = at(e);
		return (h < 0) ? null : words(model, h) + (h == selected ? ". Click again to show all." : ". Click to show only these.");
	}

	@Override
	public Dimension getPreferredSize() {
		return new Dimension(UIScale.scale(480), UIScale.scale(HEIGHT));
	}

	@Override
	public Dimension getMaximumSize() {
		return new Dimension(Integer.MAX_VALUE, UIScale.scale(HEIGHT));
	}

	@Override
	protected void paintComponent(Graphics g0) {
		Graphics2D g = (Graphics2D) g0.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g.scale(u, u);
			Palette p = Palette.fromTheme().onGround(StepRoute.ground(this));
			paint(g, model, p, Theme.foreground(), getWidth() / u, getHeight() / u, selected, hover, hasFocus());
		} finally {
			g.dispose();
		}
	}

	static void paint(Graphics2D g, Model m, Palette p, Color foreground, double w, double h, int selected, int hover,
			boolean focused) {
		OrbitPainter.hints(g);
		double slot = (w - 2 * PAD) / 24, gap = Math.min(4, slot * 0.25);
		double top = PILL_ROW, base = h - LABELS - NOTCH - 2, tall = base - top;
		int most = Math.max(1, m.most());
		Color bar = OrbitPainter.alpha(foreground, 0.45f), sky = Theme.readableOn(p.core(), Theme.NON_TEXT_CONTRAST, p.field());
		g.setColor(p.ring());
		g.setStroke(new BasicStroke(1f));
		g.draw(new java.awt.geom.Line2D.Double(PAD, base + 0.5, w - PAD, base + 0.5));
		for (int i = 0; i < 24; i++) {
			double x = PAD + i * slot + gap / 2, bw = slot - gap;
			int n = m.entries()[i];
			if (n > 0) {
				double bh = Math.max(3, tall * n / most);
				g.setColor(i == selected ? sky : bar);
				g.fill(new RoundRectangle2D.Double(x, base - bh, bw, bh, 3, 3));
			}
			if (m.failed()[i] > 0) {
				g.setColor(p.refused());
				g.fill(new Rectangle2D.Double(x + bw * 0.2, base + 2, bw * 0.6, NOTCH));
			}
			if (i == selected && focused) {
				g.setColor(p.focus());
				g.setStroke(new BasicStroke(2f));
				g.draw(new RoundRectangle2D.Double(x - 2, top - 2, bw + 4, base - top + 4, 5, 5));
			}
		}
		// Hour labels every three hours.
		g.setFont(OrbitPainter.captionFont());
		FontMetrics cm = g.getFontMetrics();
		g.setColor(p.muted());
		for (int i = 0; i < 24; i += 3) {
			String t = String.format("%02d:00", i);
			g.drawString(t, (float) (PAD + i * slot), (float) (h - 5));
		}
		// The pill over the hovered or chosen hour.
		int shown = (hover >= 0) ? hover : selected;
		if (shown >= 0) {
			String text = words(m, shown);
			FontMetrics pm = g.getFontMetrics(OrbitPainter.pillFont());
			double pw = pm.getStringBounds(text, g).getWidth() + 16;
			double cx = PAD + (shown + 0.5) * slot;
			double x = Math.max(PAD, Math.min(w - PAD - pw, cx - pw / 2));
			OrbitPainter.pill(g, new Rectangle2D.Double(x, 3, pw, 20), text, p, false, true);
		}
	}
}
