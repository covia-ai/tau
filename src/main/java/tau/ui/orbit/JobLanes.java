package tau.ui.orbit;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.ToDoubleFunction;

import javax.swing.JComponent;

import com.formdev.flatlaf.util.UIScale;

import tau.ui.components.Theme;
import tau.ui.components.Times;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * Jobs as lanes: one lane per agent (Tau's own first among them, in the
 * sidebar's order), then you, then everyone else, across a window of the
 * last hour, the last two hours, or today. Each job is a bar from when it
 * was submitted to when it ended, or to now while it is still going, with a
 * mark for its state as well as its colour, and a pill under it where there
 * is room; the "waiting on you" pill always shows. A dashed line marks now.
 *
 * <p>It summarises the job list under it and never replaces it: a click on a
 * bar selects the job's row, a row chosen in the list marks its bar, and a
 * double-click or Enter opens the job's details. The lanes are one focus
 * stop: the arrow keys move along a lane and between lanes, and each bar is
 * an accessible child. Running bars breathe on the window's orbit clock,
 * only under full motion; nothing else moves. The character never appears
 * here.
 */
@SuppressWarnings("serial")
public final class JobLanes extends JComponent implements javax.accessibility.Accessible {

	/** How far back the lanes look: Fit spans the jobs shown, the rest a fixed time back from now. */
	public enum Span {
		FIT("Fit", 0), HOUR("1 h", Times.HOUR), TWO_HOURS("2 h", 2 * Times.HOUR), TODAY("Today", 0);

		public final String label;
		final long millis;

		Span(String label, long millis) {
			this.label = label;
			this.millis = millis;
		}

		/**
		 * Where this window starts at {@code now}, with today starting at
		 * {@code midnight}. Fit has no fixed start: it takes every job the
		 * list shows, and {@link #fit} places the window around them.
		 */
		public long from(long now, long midnight) {
			return switch (this) {
				case FIT -> 0;
				case TODAY -> Math.min(midnight, now - Times.HOUR);
				default -> now - millis;
			};
		}
	}

	/** The shortest window Fit shows, and the room it leaves before the first job, as a share of the jobs' spread. */
	static final long FIT_LEAST = Times.MINUTE;
	static final double FIT_PAD = 0.10;

	/**
	 * Where Fit starts for {@code m} at {@code now}: before the earliest job
	 * by a tenth of the jobs' spread, and at least a minute back from now.
	 * With no jobs, an hour back.
	 */
	public static long fit(Model m, long now) {
		if (m.bars().isEmpty()) return now - Times.HOUR;
		long first = Long.MAX_VALUE, last = now;
		for (Bar b : m.bars()) {
			first = Math.min(first, b.start());
			last = Math.max(last, b.until(now));
		}
		long from = first - Math.round((last - first) * FIT_PAD);
		return Math.min(from, now - FIT_LEAST);
	}

	/** Whose lane it is. */
	public enum Who {
		/** Tau, your main agent: drawn with the core. */
		MAIN,
		/** Another of your agents: its planet. */
		AGENT,
		/** Jobs you started yourself. */
		YOU,
		/** Jobs started by anyone else. */
		OTHERS
	}

	/**
	 * One lane.
	 *
	 * @param key       what bars name it by: an agent's colour key, "you", or "others"
	 * @param name      its label (an agent's display name is read again as each frame is drawn)
	 * @param colourKey the key its identity colour comes from, or null
	 */
	public record Lane(String key, String name, Who who, String colourKey) {
		public Lane {
			Objects.requireNonNull(key);
			Objects.requireNonNull(who);
		}

		/** Its label now: an agent's display name as the sidebar gives it. */
		String shown() {
			return (who == Who.MAIN || who == Who.AGENT) ? Orbit.nameOf(colourKey, name) : name;
		}
	}

	/** How a job stands, each with its own mark as well as a colour, and its pill's words (none for completed and running). */
	public enum Mark {
		COMPLETED(null), RUNNING(null), QUEUED("queued"), WAITING("waiting on you"), REFUSED("refused"), FAILED("failed"),
		TIMED_OUT("timed out"), CANCELLED("cancelled"), PAUSED("paused"), OTHER(null);

		public final String words;

		Mark(String words) {
			this.words = words;
		}
	}

	/**
	 * One job's bar.
	 *
	 * @param id      the job id, in hex
	 * @param lane    its lane's key
	 * @param start   when it was submitted, epoch millis
	 * @param end     when it ended, epoch millis, or 0 while it is still going
	 * @param refused for a refusal, the permission that was missing ("room/post"), else null
	 * @param title   its title, as the list shows it
	 * @param status  its status in the list's words ("Waiting on you")
	 */
	public record Bar(String id, String lane, long start, long end, Mark mark, String refused, String title, String status) {
		public Bar {
			Objects.requireNonNull(id);
			Objects.requireNonNull(lane);
			mark = (mark == null) ? Mark.OTHER : mark;
		}

		/** Its pill's words: "refused: room/post", "waiting on you"; null for none. */
		public String pill() {
			if (mark == Mark.REFUSED && refused != null && !refused.isBlank()) return "refused: " + refused;
			return mark.words;
		}

		/** When it stops, or {@code now} while it is still going. */
		long until(long now) {
			return (end > 0) ? Math.max(start, end) : Math.max(start, now);
		}
	}

	/** What the lanes show: the lanes in order, and the bars. */
	public record Model(List<Lane> lanes, List<Bar> bars) {
		public static final Model EMPTY = new Model(List.of(), List.of());

		public Model {
			lanes = List.copyOf(lanes);
			bars = List.copyOf(bars);
		}

		Lane lane(String key) {
			for (Lane l : lanes) if (l.key().equals(key)) return l;
			return null;
		}

		Bar bar(String id) {
			if (id == null) return null;
			for (Bar b : bars) if (b.id().equals(id)) return b;
			return null;
		}

		/** Whether any bar is running: the only thing that breathes. */
		boolean running() {
			for (Bar b : bars) if (b.mark() == Mark.RUNNING) return true;
			return false;
		}

		/** The lanes in words, for the accessible name. */
		String summary() {
			int waiting = 0;
			for (Bar b : bars) if (b.mark() == Mark.WAITING) waiting++;
			String s = Times.plural(bars.size(), "job") + " in " + Times.plural(lanes.size(), "lane");
			return (waiting > 0) ? s + ", " + waiting + " waiting on you." : s + ".";
		}
	}

	// ---- geometry, in points ----

	/** The label column, the right margin, the time row, a lane's height, and a bar's minimum width. */
	static final double LABEL = 136, PAD = 16, HEADER = 22, LANE = 64, MIN_BAR = 6;
	/** Bars stack in up to three tracks in a lane, so jobs that overlap in time sit apart. */
	static final int TRACKS = 3;
	static final double TRACK_TOP = 6, TRACK_H = 10, TRACK_GAP = 3, PILL_TOP = 44, PILL_H = 16;
	/** The room left after now, as a share of the window, so the marks at a bar's end stay on screen. */
	static final double AFTER_NOW = 0.06;

	/**
	 * A bar where it was laid out: its box, and its lane's row. Bars whose
	 * marks would fall within {@link #MERGE} points of each other are one
	 * placed bar: {@code bar} is the one that leads (the most pressing state,
	 * then the newest), and {@code group} holds them all, newest first.
	 */
	public record Placed(Bar bar, Rectangle2D box, int row, List<Bar> group) {
		public Placed {
			group = (group == null || group.isEmpty()) ? List.of(bar) : List.copyOf(group);
		}

		public Placed(Bar bar, Rectangle2D box, int row) {
			this(bar, box, row, List.of(bar));
		}

		/** Whether {@code id} is this bar or one merged into it. */
		boolean holds(String id) {
			for (Bar b : group) if (b.id().equals(id)) return true;
			return false;
		}

		/** Its pill's words: one bar's own, or for a group the count of the leading state, "2 waiting on you · 1 more". */
		public String pill() {
			if (group.size() == 1) return bar.pill();
			int same = 0;
			for (Bar b : group) if (b.mark() == bar.mark()) same++;
			String words = switch (bar.mark()) {
				case COMPLETED -> "completed";
				case RUNNING -> "running";
				case OTHER -> same == 1 ? "job" : "jobs";
				default -> bar.mark().words;
			};
			int rest = group.size() - same;
			return same + " " + words + (rest > 0 ? " · " + rest + " more" : "");
		}
	}

	/** Bars whose start and end both fall within this many points of a group's first are merged into it. */
	static final double MERGE = 12;

	/** How pressing each state is, most first: the leading bar of a group wears the most pressing. */
	private static final List<Mark> PRESSING = List.of(Mark.WAITING, Mark.REFUSED, Mark.FAILED, Mark.TIMED_OUT, Mark.RUNNING,
		Mark.QUEUED, Mark.PAUSED, Mark.CANCELLED, Mark.COMPLETED, Mark.OTHER);

	/** A pill where it was laid out. */
	public record Pill(String id, Rectangle2D box, String text, boolean amber) {
	}

	/** One frame's layout: where every bar and pill is, and the window it covers. */
	public record Frame(List<Placed> bars, List<Pill> pills, long from, long to, double left, double right) {

		/** The x of time {@code t}. */
		public double x(long t) {
			return left + (t - from) * (right - left) / Math.max(1, to - from);
		}

		/** The placed bar that is, or holds, job {@code id}. */
		public Placed find(String id) {
			for (Placed p : bars) if (p.bar().id().equals(id)) return p;
			for (Placed p : bars) if (p.holds(id)) return p;
			return null;
		}

		/** The bar at (x, y), the end marks included, or null. */
		public Placed barAt(double x, double y) {
			for (int i = bars.size() - 1; i >= 0; i--) {
				Placed p = bars.get(i);
				Rectangle2D b = p.box();
				if (x >= b.getX() - 2 && x <= b.getMaxX() + 14 && y >= b.getY() - 3 && y <= b.getMaxY() + 3) return p;
			}
			return null;
		}

		public Pill pill(String id) {
			for (Pill p : pills) if (p.id().equals(id)) return p;
			return null;
		}
	}

	/**
	 * Lays out {@code m} across {@code width} points for the window
	 * {@code from} to {@code to}: bars in their lanes and tracks, at least
	 * {@link #MIN_BAR} wide, and the pills, waiting ones first (always
	 * shown), then the rest where they clear every pill already placed.
	 *
	 * @param pillWidth a pill's whole width for its words
	 */
	public static Frame layOut(Model m, double width, long from, long to, long now, ToDoubleFunction<String> pillWidth) {
		double left = LABEL, right = Math.max(left + 40, width - PAD);
		Frame frame = new Frame(new ArrayList<>(), new ArrayList<>(), from, to, left, right);
		List<Placed> bars = frame.bars();
		List<Pill> pills = frame.pills();
		for (int row = 0; row < m.lanes().size(); row++) {
			Lane lane = m.lanes().get(row);
			List<Bar> mine = new ArrayList<>();
			for (Bar b : m.bars()) {
				if (!b.lane().equals(lane.key())) continue;
				if (b.until(now) < from || b.start() > to) continue;
				mine.add(b);
			}
			mine.sort(Comparator.comparingLong(Bar::start).thenComparing(Bar::id));
			double top = HEADER + row * LANE;
			double[] ends = new double[TRACKS];
			java.util.Arrays.fill(ends, Double.NEGATIVE_INFINITY);
			// Bars that would draw on top of each other become one, with a count.
			List<List<Bar>> groups = new ArrayList<>();
			List<double[]> spans = new ArrayList<>();
			for (Bar b : mine) {
				double x0 = frame.x(Math.max(b.start(), from)), x1 = frame.x(Math.min(b.until(now), to));
				if (x1 - x0 < MIN_BAR) x1 = x0 + MIN_BAR;
				int into = -1;
				for (int k = 0; k < groups.size() && into < 0; k++) {
					double[] g0 = spans.get(k);
					if (Math.abs(g0[0] - x0) < MERGE && Math.abs(g0[1] - x1) < MERGE) into = k;
				}
				if (into < 0) {
					groups.add(new ArrayList<>(List.of(b)));
					spans.add(new double[] { x0, x1, x0, x1 });
				} else {
					groups.get(into).add(b);
					double[] g0 = spans.get(into);
					g0[2] = Math.min(g0[2], x0);
					g0[3] = Math.max(g0[3], x1);
				}
			}
			List<Placed> placed = new ArrayList<>();
			for (int gi = 0; gi < groups.size(); gi++) {
				List<Bar> group = groups.get(gi);
				group.sort(Comparator.comparingLong(Bar::start).reversed().thenComparing(Bar::id));
				Bar b = group.get(0);
				for (Bar o : group) if (PRESSING.indexOf(o.mark()) < PRESSING.indexOf(b.mark())) b = o;
				// The lead is the first row its tooltip lists and the one a click selects.
				group.remove(b);
				group.add(0, b);
				double x0 = spans.get(gi)[2], x1 = spans.get(gi)[3];
				if (x1 > right) {
					x0 = Math.max(left, x0 - (x1 - right));
					x1 = Math.max(x0 + MIN_BAR, right);
				}
				int track = -1;
				for (int k = 0; k < TRACKS && track < 0; k++) if (ends[k] + 2 <= x0) track = k;
				if (track < 0) {
					track = 0;
					for (int k = 1; k < TRACKS; k++) if (ends[k] < ends[track]) track = k;
				}
				ends[track] = Math.max(ends[track], x1 + 12);
				Placed p = new Placed(b, new Rectangle2D.Double(x0, top + TRACK_TOP + track * (TRACK_H + TRACK_GAP), x1 - x0, TRACK_H),
					row, group);
				placed.add(p);
			}
			bars.addAll(placed);
			double py = top + PILL_TOP;
			List<Pill> laneP = new ArrayList<>();
			// Waiting first: always shown, nudged right past each other.
			for (Placed p : placed) {
				if (p.bar().mark() != Mark.WAITING) continue;
				String text = p.pill();
				double w = pillWidth.applyAsDouble(text);
				double x = Math.max(left, Math.min(p.box().getX(), right - w));
				x = free(laneP, x, w, left, right + PAD);
				laneP.add(new Pill(p.bar().id(), new Rectangle2D.Double(x, py, w, PILL_H), text, true));
			}
			for (Placed p : placed) {
				String text = p.pill();
				if (text == null || p.bar().mark() == Mark.WAITING) continue;
				double w = pillWidth.applyAsDouble(text);
				double x = Math.max(left, Math.min(p.box().getX(), right - w));
				Rectangle2D box = new Rectangle2D.Double(x, py, w, PILL_H);
				boolean clash = false;
				for (Pill q : laneP) if (box.getX() < q.box().getMaxX() + 4 && box.getMaxX() + 4 > q.box().getX()) clash = true;
				if (!clash) laneP.add(new Pill(p.bar().id(), box, text, false));
			}
			pills.addAll(laneP);
		}
		return new Frame(List.copyOf(bars), List.copyOf(pills), from, to, left, right);
	}

	/**
	 * Where a waiting pill {@code w} wide goes near {@code x}: there if it
	 * clears the pills placed, else just right of the one it meets while
	 * that still fits before {@code edge}, else just left of the leftmost.
	 */
	static double free(List<Pill> placed, double x, double w, double left, double edge) {
		double at = x;
		for (int guard = 0; guard <= placed.size(); guard++) {
			Pill hit = null;
			for (Pill q : placed) if (at < q.box().getMaxX() + 4 && at + w > q.box().getX() - 4) hit = q;
			if (hit == null) return at;
			at = hit.box().getMaxX() + 4;
			if (at + w > edge) break;
		}
		double leftmost = Double.POSITIVE_INFINITY;
		for (Pill q : placed) leftmost = Math.min(leftmost, q.box().getX());
		return Math.max(left, leftmost - 4 - w);
	}

	// ---- the component ----

	private Model model = Model.EMPTY;
	private Span span = Span.FIT;
	private Consumer<Bar> select = b -> {
	};
	private Consumer<Bar> open = b -> {
	};
	private Function<String, Color> colours = tau.ui.peers.Colours::of;
	private String marked, hover;
	private Frame frame;
	private double framedWidth = -1;
	/** The motion setting, read as each frame is drawn: running bars breathe only under full motion. */
	java.util.function.Supplier<tau.ui.character.Motion> motion = tau.ui.character.Motion::get;
	/** The time a frame is drawn at, in seconds, for the breathing. */
	DoubleSupplier time = () -> System.nanoTime() / 1e9;
	/** The wall clock in milliseconds: now, the window's right edge. */
	LongSupplier millis = System::currentTimeMillis;
	/** The zone the times are told in. */
	ZoneId zone = ZoneId.systemDefault();

	public JobLanes() {
		setOpaque(false);
		setFocusable(true);
		setToolTipText("");
		bind(java.awt.event.KeyEvent.VK_RIGHT, "later", () -> along(1));
		bind(java.awt.event.KeyEvent.VK_LEFT, "earlier", () -> along(-1));
		bind(java.awt.event.KeyEvent.VK_DOWN, "lane below", () -> across(1));
		bind(java.awt.event.KeyEvent.VK_UP, "lane above", () -> across(-1));
		bind(java.awt.event.KeyEvent.VK_ENTER, "open", () -> {
			Bar b = model.bar(marked);
			if (b != null) open.accept(b);
		});
		bind(java.awt.event.KeyEvent.VK_ESCAPE, "leave", this::transferFocus);
		addFocusListener(new java.awt.event.FocusAdapter() {
			@Override
			public void focusGained(java.awt.event.FocusEvent e) {
				if (marked == null || frame().find(marked) == null) {
					List<Placed> order = order();
					if (!order.isEmpty()) setMarked(order.get(order.size() - 1).bar().id(), true);
				}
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
				Placed p = at(e);
				if (p == null) return;
				requestFocusInWindow();
				setMarked(p.bar().id(), true);
				if (e.getClickCount() == 2) open.accept(p.bar());
			}

			@Override
			public void mouseExited(MouseEvent e) {
				setHover(null);
			}
		});
		addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			@Override
			public void mouseMoved(MouseEvent e) {
				Placed p = at(e);
				setHover(p == null ? null : p.bar().id());
				setCursor(java.awt.Cursor.getPredefinedCursor(p != null ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
			}
		});
		updateName();
	}

	/** What choosing a bar does (a click, or the arrow keys): the screen selects its row. */
	public void onSelect(Consumer<Bar> select) {
		this.select = (select != null) ? select : b -> {
		};
	}

	/** What a double-click or Enter on a bar does: the screen opens its details. */
	public void onOpen(Consumer<Bar> open) {
		this.open = (open != null) ? open : b -> {
		};
	}

	/** Each lane's identity colour by its key; the window supplies the Peers map's. */
	public void setColours(Function<String, Color> colours) {
		this.colours = (colours != null) ? colours : tau.ui.peers.Colours::of;
		repaint();
	}

	/** What the lanes show. */
	public void setModel(Model next) {
		Model m = (next == null) ? Model.EMPTY : next;
		if (m.equals(model)) return;
		model = m;
		if (hover != null && model.bar(hover) == null) hover = null;
		if (marked != null && model.bar(marked) == null) marked = null;
		frame = null;
		updateName();
		revalidate();
		OrbitClock.poke(this);
		repaint();
	}

	public Model model() {
		return model;
	}

	/** The window shown. */
	public void setSpan(Span next) {
		if (next == null || next == span) return;
		span = next;
		frame = null;
		updateName();
		repaint();
	}

	public Span span() {
		return span;
	}

	/** Marks the bar for job {@code id} (a row chosen in the list), or none; tells no one, so the list and the lanes never chase each other. */
	public void setMarked(String id) {
		setMarked(id, false);
	}

	/** The marked bar's job id, or null. */
	public String marked() {
		return marked;
	}

	private void setMarked(String id, boolean tell) {
		String next = (model.bar(id) != null) ? id : null;
		if (Objects.equals(next, marked)) {
			if (tell && next != null) select.accept(model.bar(next));
			return;
		}
		String before = marked;
		marked = next;
		repaint();
		getAccessibleContext().firePropertyChange(javax.accessibility.AccessibleContext.ACCESSIBLE_ACTIVE_DESCENDANT_PROPERTY,
			child(before), child(next));
		if (tell && next != null) select.accept(model.bar(next));
	}

	private void setHover(String id) {
		if (Objects.equals(id, hover)) return;
		hover = id;
		repaint();
	}

	/** The bars in the order the keys visit them: lane by lane, earliest first. */
	List<Placed> order() {
		List<Placed> out = new ArrayList<>(frame().bars());
		out.sort(Comparator.comparingInt(Placed::row).thenComparingDouble(p -> p.box().getX()).thenComparing(p -> p.bar().id()));
		return out;
	}

	private void along(int by) {
		List<Placed> order = order();
		if (order.isEmpty()) return;
		Placed at = frame().find(marked);
		if (at == null) {
			setMarked(order.get(order.size() - 1).bar().id(), true);
			return;
		}
		List<Placed> lane = new ArrayList<>();
		for (Placed p : order) if (p.row() == at.row()) lane.add(p);
		int i = lane.indexOf(at);
		int next = Math.max(0, Math.min(lane.size() - 1, i + by));
		setMarked(lane.get(next).bar().id(), true);
	}

	private void across(int by) {
		List<Placed> order = order();
		if (order.isEmpty()) return;
		Placed at = frame().find(marked);
		if (at == null) {
			setMarked(order.get(order.size() - 1).bar().id(), true);
			return;
		}
		int rows = model.lanes().size();
		for (int row = at.row() + by; row >= 0 && row < rows; row += by) {
			Placed best = null;
			for (Placed p : order) {
				if (p.row() != row) continue;
				if (best == null || Math.abs(p.box().getCenterX() - at.box().getCenterX()) < Math.abs(
					best.box().getCenterX() - at.box().getCenterX())) best = p;
			}
			if (best != null) {
				setMarked(best.bar().id(), true);
				return;
			}
		}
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

	private Placed at(MouseEvent e) {
		double u = UIScale.getUserScaleFactor();
		return frame().barAt(e.getX() / u, e.getY() / u);
	}

	private void updateName() {
		getAccessibleContext().setAccessibleName("Jobs by lane, " + span.label + ": " + model.summary() + " The list lists the same.");
	}

	/** The window now: its start and its right edge, a little after now. */
	long[] window() {
		long now = millis.getAsLong();
		long midnight = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone).atStartOfDay(zone).toInstant().toEpochMilli();
		long from = (span == Span.FIT) ? fit(model, now) : span.from(now, midnight);
		long to = now + Math.round((now - from) * AFTER_NOW);
		return new long[] { from, to, now };
	}

	/** The layout at this moment, for hit-testing, keys, and tests. */
	public Frame frame() {
		long[] w = window();
		if (frame == null || frame.from() != w[0] || frame.to() != w[1] || framedWidth != width()) {
			framedWidth = width();
			Graphics2D g = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB).createGraphics();
			try {
				OrbitPainter.hints(g);
				FontMetrics fm = g.getFontMetrics(OrbitPainter.pillFont());
				frame = layOut(model, width(), w[0], w[1], w[2], s -> fm.getStringBounds(s, g).getWidth() + 16);
			} finally {
				g.dispose();
			}
		}
		return frame;
	}

	private double width() {
		return getWidth() / UIScale.getUserScaleFactor();
	}

	/** The frames a second the lanes need: 30 while a running bar breathes under full motion, else none. */
	int framesPerSecond() {
		return (model.running() && motion.get() == tau.ui.character.Motion.FULL) ? 30 : 0;
	}

	/** Whether anything is moving now, for the idle check. */
	boolean fading() {
		return false;
	}

	@Override
	public void addNotify() {
		super.addNotify();
		OrbitClock.follow(this, this::framesPerSecond, true);
	}

	@Override
	public void removeNotify() {
		OrbitClock.follow(this, this::framesPerSecond, false);
		super.removeNotify();
	}

	@Override
	public void setBounds(int x, int y, int w, int h) {
		if (w != getWidth()) frame = null;
		super.setBounds(x, y, w, h);
	}

	@Override
	public Dimension getPreferredSize() {
		int lanes = Math.max(1, model.lanes().size());
		return new Dimension(UIScale.scale(360), UIScale.scale((int) Math.round(HEADER + lanes * LANE + 4)));
	}

	@Override
	public Dimension getMinimumSize() {
		return new Dimension(UIScale.scale(240), UIScale.scale((int) Math.round(HEADER + LANE)));
	}

	@Override
	public String getToolTipText(MouseEvent e) {
		Placed p = at(e);
		if (p == null) return null;
		if (p.group().size() == 1) return spoken(p.bar());
		StringBuilder s = new StringBuilder("<html>").append(escape(p.pill()));
		for (Bar b : p.group()) s.append("<br>").append(escape(spoken(b)));
		return s.append("</html>").toString();
	}

	private static String escape(String s) {
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/** A bar in words: "Weekly digest, Running, started 14:05, for 3 minutes". */
	String spoken(Bar b) {
		long now = millis.getAsLong();
		StringBuilder s = new StringBuilder(b.title() == null ? "Job" : b.title());
		if (b.status() != null) s.append(", ").append(b.status());
		if (b.mark() == Mark.REFUSED && b.refused() != null) s.append(": ").append(b.refused());
		if (b.start() > 0) {
			s.append(", started ").append(clock(b.start()));
			s.append(", ").append(b.end() > 0 ? "took " : "for ").append(Times.elapsed(b.until(now) - b.start()));
		}
		Lane l = model.lane(b.lane());
		if (l != null) s.append(", ").append(l.who() == Who.YOU ? "started by you" : l.shown());
		return s.toString();
	}

	private String clock(long t) {
		return DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.ofEpochMilli(t));
	}

	// ---- painting ----

	@Override
	protected void paintComponent(Graphics g0) {
		if (getWidth() <= 0 || getHeight() <= 0) return;
		Graphics2D g = (Graphics2D) g0.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g.scale(u, u);
			OrbitPainter.hints(g);
			Palette p = Palette.fromTheme().onGround(groundBehind());
			Style s = Style.strip(p, motion.get() == tau.ui.character.Motion.FULL).withColours(colours);
			Frame f = frame();
			paint(g, f, model, s, time.getAsDouble(), millis.getAsLong(), marked, hover, hasFocus(), zone,
				getHeight() / u);
		} finally {
			g.dispose();
		}
	}

	private Color groundBehind() {
		for (java.awt.Container c = getParent(); c != null; c = c.getParent()) {
			if (c.isOpaque()) return c.getBackground();
		}
		return Theme.panel();
	}

	/** Paints frame {@code f} of {@code m}: the time row, the lanes and their labels, the bars and their marks, the pills, and now. */
	static void paint(Graphics2D g, Frame f, Model m, Style s, double t, long now, String marked, String hover, boolean focused,
			ZoneId zone, double height) {
		Palette p = s.palette();
		double bottom = HEADER + m.lanes().size() * LANE;
		// The time row and its ticks.
		g.setFont(OrbitPainter.captionFont());
		FontMetrics cm = g.getFontMetrics();
		long step = tick(f.to() - f.from());
		DateTimeFormatter hhmm = DateTimeFormatter.ofPattern(step < Times.MINUTE ? "HH:mm:ss" : "HH:mm").withZone(zone);
		double lastText = Double.NEGATIVE_INFINITY;
		for (long at = (f.from() / step + 1) * step; at < f.to(); at += step) {
			double x = f.x(at);
			g.setColor(p.ring());
			g.setStroke(new BasicStroke(1f));
			g.draw(new Line2D.Double(x, HEADER - 4, x, bottom));
			String text = hhmm.format(Instant.ofEpochMilli(at));
			double w = cm.getStringBounds(text, g).getWidth();
			if (x - w / 2 > lastText + 8 && x + w / 2 < f.right() + PAD) {
				g.setColor(p.muted());
				g.drawString(text, (float) (x - w / 2), (float) (HEADER - 8));
				lastText = x + w / 2;
			}
		}
		// The lanes: a hairline under each, its mark, and its name.
		for (int row = 0; row < m.lanes().size(); row++) {
			Lane lane = m.lanes().get(row);
			double top = HEADER + row * LANE, cy = top + LANE / 2 - 4;
			g.setColor(p.ring());
			g.setStroke(new BasicStroke(1f));
			g.draw(new Line2D.Double(0, top + LANE, f.right() + PAD, top + LANE));
			laneMark(g, lane, 16, cy, s, t);
			g.setFont(OrbitPainter.nameFont());
			FontMetrics fm = g.getFontMetrics();
			g.setColor(p.ink());
			String name = OrbitPainter.fit(lane.shown(), fm, g, LABEL - 44);
			g.drawString(name, 32f, (float) (cy + (fm.getAscent() - fm.getDescent()) / 2.0));
		}
		// The bars, then their marks.
		for (Placed q : f.bars()) {
			Lane lane = m.lanes().get(q.row());
			Color c = laneColour(lane, s);
			bar(g, q, c, s, t);
		}
		// Now.
		double nx = f.x(now);
		g.setColor(p.focus());
		g.setStroke(OrbitPainter.dashes(1.5f, 4f, 3f));
		g.draw(new Line2D.Double(nx, HEADER - 4, nx, bottom));
		// The pills.
		for (Pill pill : f.pills()) OrbitPainter.pill(g, pill.box(), pill.text(), p, pill.amber(), true);
		// Hover and the keyboard's mark.
		Placed h = (hover != null) ? f.find(hover) : null;
		if (h != null) outline(g, h.box(), p.ink(), 1f, 2);
		Placed k = (marked != null) ? f.find(marked) : null;
		if (k != null) outline(g, k.box(), p.focus(), 2f, focused ? 3 : 2);
	}

	/** A picture of {@code m} {@code w} points wide at {@code scale} on {@code ground}, at {@code now}, still: for review sheets. */
	public static BufferedImage still(Model m, Palette palette, java.awt.Color ground, int w, double scale, long from, long now,
			ZoneId zone) {
		int h = (int) Math.round(HEADER + Math.max(1, m.lanes().size()) * LANE + 4);
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage((int) Math.round(w * scale), (int) Math.round(h * scale),
			java.awt.image.BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			g.scale(scale, scale);
			OrbitPainter.hints(g);
			g.setColor(ground);
			g.fillRect(0, 0, w, h);
			Palette p = palette.onGround(ground);
			long to = now + Math.round((now - from) * AFTER_NOW);
			FontMetrics fm = g.getFontMetrics(OrbitPainter.pillFont());
			Frame f = layOut(m, w, from, to, now, s -> fm.getStringBounds(s, g).getWidth() + 16);
			paint(g, f, m, Style.strip(p, false), 0, now, null, null, false, zone, h);
		} finally {
			g.dispose();
		}
		return img;
	}

	/**
	 * The step between ticks for a window {@code span} long: 15 seconds up to
	 * three minutes, a minute up to ten, five minutes up to half an hour, a quarter hour up to an hour, half
	 * an hour up to two, an hour up to half a day, then three hours.
	 */
	static long tick(long span) {
		if (span <= 3 * Times.MINUTE) return 15_000;
		if (span <= 11 * Times.MINUTE) return Times.MINUTE;
		if (span <= 35 * Times.MINUTE) return 5 * Times.MINUTE;
		if (span <= 75 * Times.MINUTE) return 15 * Times.MINUTE;
		if (span <= 150 * Times.MINUTE) return 30 * Times.MINUTE;
		if (span <= 13 * Times.HOUR) return Times.HOUR;
		return 3 * Times.HOUR;
	}

	static Color laneColour(Lane lane, Style s) {
		Palette p = s.palette();
		return switch (lane.who()) {
			case MAIN -> p.core();
			case AGENT -> s.colours().apply(lane.colourKey() != null ? lane.colourKey() : lane.key());
			case YOU -> p.ink();
			case OTHERS -> p.muted();
		};
	}

	private static void laneMark(Graphics2D g, Lane lane, double x, double y, Style s, double t) {
		Palette p = s.palette();
		switch (lane.who()) {
			case MAIN -> OrbitPainter.core(g, x, y, 9, p, Double.NaN, false);
			case AGENT -> OrbitPainter.planet(g, new OrbitLayout.Placed(new Planet(lane.key(), lane.shown(), OrbitPainter.Kind.AGENT,
				OrbitPainter.State.IDLE, null, lane.colourKey(), null, null), x, y, 7, 1, 0), s, t);
			case YOU -> OrbitPainter.you(g, x, y, 8, p);
			case OTHERS -> {
				g.setColor(p.muted());
				g.setStroke(new BasicStroke(1.5f));
				g.draw(new Ellipse2D.Double(x - 7, y - 7, 14, 14));
				g.fill(new Ellipse2D.Double(x - 2, y - 2, 4, 4));
			}
		}
	}

	/** One bar and its state's mark. */
	static void bar(Graphics2D g, Placed q, Color c, Style s, double t) {
		Palette p = s.palette();
		Rectangle2D b = q.box();
		RoundRectangle2D shape = new RoundRectangle2D.Double(b.getX(), b.getY(), b.getWidth(), b.getHeight(), 5, 5);
		Color solid = Theme.readableOn(c, Theme.NON_TEXT_CONTRAST, p.field());
		double ex = b.getMaxX(), cy = b.getCenterY();
		// A merged group carries its lane's fill under its lead's mark, so an outline-only lead
		// (failed, refused, queued) still reads as jobs in that lane, as the other lanes' marks do.
		if (q.group().size() > 1 && !fills(q.bar().mark())) fill(g, shape, c, 0.35f, null);
		switch (q.bar().mark()) {
			case COMPLETED -> fill(g, shape, c, 0.55f, OrbitPainter.edgeFor(c, p.field()));
			case RUNNING -> {
				if (s.motion()) {
					double breathe = 1 + 0.18 * Math.sin(t * 1.6 + b.getX());
					OrbitPainter.glow(g, ex, cy, 16, 4, c, 0.45f, breathe);
				}
				fill(g, shape, c, 0.35f, solid);
				// An open arc at the leading end, as on the map: running shows by its shape.
				double rr = 5.5, start = s.motion() ? Math.toDegrees(-t * 2) % 360 : 90;
				g.setColor(solid);
				g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new java.awt.geom.Arc2D.Double(ex + 4 - rr, cy - rr, 2 * rr, 2 * rr, start, 270, java.awt.geom.Arc2D.OPEN));
			}
			case QUEUED -> {
				g.setColor(p.muted());
				g.setStroke(OrbitPainter.dashes(1.2f, 1.2f, 2.4f));
				g.draw(shape);
			}
			case WAITING -> {
				fill(g, shape, c, 0.35f, solid);
				g.setColor(p.amber());
				g.setStroke(new BasicStroke(2.5f));
				g.draw(new Ellipse2D.Double(ex + 2 - 6, cy - 6, 12, 12));
				Color edge = OrbitPainter.edgeFor(p.amber(), p.field());
				if (edge != null) {
					g.setColor(edge);
					g.setStroke(new BasicStroke(0.75f));
					g.draw(new Ellipse2D.Double(ex + 2 - 7.6, cy - 7.6, 15.2, 15.2));
				}
			}
			case REFUSED -> {
				outline(g, b, p.refused(), 1.5f, 0);
				// ⊘ after the bar.
				double mx = ex + 9;
				g.setColor(p.refused());
				g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new Ellipse2D.Double(mx - 5, cy - 5, 10, 10));
				g.draw(new Line2D.Double(mx - 3.5, cy - 3.5, mx + 3.5, cy + 3.5));
			}
			case FAILED -> outline(g, b, p.refused(), 1.5f, 0);
			case TIMED_OUT -> {
				outline(g, b, p.suspended(), 1.5f, 0);
				// A clock after the bar.
				double mx = ex + 9;
				g.setColor(p.suspended());
				g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
				g.draw(new Ellipse2D.Double(mx - 5, cy - 5, 10, 10));
				g.draw(new Line2D.Double(mx, cy, mx, cy - 3));
				g.draw(new Line2D.Double(mx, cy, mx + 2.5, cy));
			}
			case CANCELLED -> {
				g.setColor(p.suspended());
				g.setStroke(OrbitPainter.dashes(1.5f, 4f, 3f));
				g.draw(shape);
			}
			case PAUSED -> {
				fill(g, shape, c, 0.30f, solid);
				// A pause mark at the end.
				g.setColor(solid);
				g.fill(new Rectangle2D.Double(ex + 4, cy - 4, 2, 8));
				g.fill(new Rectangle2D.Double(ex + 8, cy - 4, 2, 8));
			}
			case OTHER -> outline(g, b, p.muted(), 1f, 0);
		}
	}

	/** Whether a state's own mark already fills its bar. */
	static boolean fills(Mark m) {
		return m == Mark.COMPLETED || m == Mark.RUNNING || m == Mark.WAITING || m == Mark.PAUSED;
	}

		private static void fill(Graphics2D g, RoundRectangle2D shape, Color c, float a, Color edge) {
		g.setColor(OrbitPainter.alpha(c, a));
		g.fill(shape);
		if (edge != null) {
			g.setColor(edge);
			g.setStroke(new BasicStroke(1f));
			g.draw(shape);
		}
	}

	private static void outline(Graphics2D g, Rectangle2D b, Color c, float width, double grow) {
		g.setColor(c);
		g.setStroke(new BasicStroke(width));
		g.draw(new RoundRectangle2D.Double(b.getX() - grow, b.getY() - grow, b.getWidth() + 2 * grow, b.getHeight() + 2 * grow,
			5 + grow, 5 + grow));
	}

	// ---- accessibility ----

	@Override
	public javax.accessibility.AccessibleContext getAccessibleContext() {
		if (accessibleContext == null) {
			accessibleContext = new AccessibleJComponent() {
				@Override
				public javax.accessibility.AccessibleRole getAccessibleRole() {
					return javax.accessibility.AccessibleRole.PANEL;
				}

				@Override
				public int getAccessibleChildrenCount() {
					return model.bars().size();
				}

				@Override
				public javax.accessibility.Accessible getAccessibleChild(int i) {
					return (i >= 0 && i < model.bars().size()) ? new BarAccessible(i) : null;
				}
			};
		}
		return accessibleContext;
	}

	private javax.accessibility.Accessible child(String id) {
		if (id == null) return null;
		List<Bar> all = model.bars();
		for (int i = 0; i < all.size(); i++) if (all.get(i).id().equals(id)) return new BarAccessible(i);
		return null;
	}

	/** A bar as an accessible child: the job in words, as the list gives it. */
	private final class BarAccessible extends javax.accessibility.AccessibleContext implements javax.accessibility.Accessible {

		private final int index;
		private final Bar bar;

		BarAccessible(int index) {
			this.index = index;
			this.bar = model.bars().get(index);
			setAccessibleParent(JobLanes.this);
		}

		@Override
		public javax.accessibility.AccessibleContext getAccessibleContext() {
			return this;
		}

		@Override
		public String getAccessibleName() {
			return spoken(bar);
		}

		@Override
		public javax.accessibility.AccessibleRole getAccessibleRole() {
			return javax.accessibility.AccessibleRole.LABEL;
		}

		@Override
		public javax.accessibility.AccessibleStateSet getAccessibleStateSet() {
			javax.accessibility.AccessibleStateSet set = new javax.accessibility.AccessibleStateSet();
			set.add(javax.accessibility.AccessibleState.VISIBLE);
			set.add(javax.accessibility.AccessibleState.FOCUSABLE);
			if (bar.id().equals(marked)) {
				set.add(javax.accessibility.AccessibleState.SELECTED);
				if (JobLanes.this.hasFocus()) set.add(javax.accessibility.AccessibleState.FOCUSED);
			}
			return set;
		}

		@Override
		public int getAccessibleIndexInParent() {
			return index;
		}

		@Override
		public int getAccessibleChildrenCount() {
			return 0;
		}

		@Override
		public javax.accessibility.Accessible getAccessibleChild(int i) {
			return null;
		}

		@Override
		public java.util.Locale getLocale() {
			return JobLanes.this.getLocale();
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof BarAccessible other && other.bar.id().equals(bar.id());
		}

		@Override
		public int hashCode() {
			return bar.id().hashCode();
		}
	}
}
