package tau.ui.orbit;

import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Labels;
import tau.ui.orbit.OrbitPainter.Model;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * Where everything on the orbit map goes, worked out without painting, so it
 * can be tested: each orbit is an ellipse round the core, its planets spaced
 * evenly by angle from a phase of its own and drifting slowly round; nearer
 * planets (lower on the screen) are larger and drawn last; and each label
 * takes the first free place below, above, right, or left of its planet,
 * attention first, never over another label, a planet, the core, or the
 * peers caption.
 */
public final class OrbitLayout {

	/** The orbits' radii as fractions of R, and the peers edge's. */
	static final double AGENTS = 0.40, CLIENTS = 0.64, ROOMS = 0.84, PEERS = 0.98;
	/** The peers edge's caption: nothing is ever drawn on that edge until following other homes ships. */
	public static final String PEERS_CAPTION = "Peers · coming";
	/** The most planets drawn on one orbit; the rest are counted in a "+N". */
	public static final int MOST = 24;
	/** The most planets the strip draws; the rest are counted in a "+N". */
	public static final int STRIP_MOST = 4;

	/** Text widths, in points. */
	public interface Measure {
		double name(String s);

		/** A pill's whole width, its padding included. */
		double pill(String s);

		double caption(String s);

		/** {@code s}'s width in {@code font} plus a pill's padding. */
		static double fallback(String s, Graphics2D g, Font font) {
			return g.getFontMetrics(font).getStringBounds(s, g).getWidth() + 16;
		}
	}

	/** A planet where it was placed: its centre, radius, and depth scale, and its angle round the orbit. */
	public record Placed(Planet planet, double x, double y, double r, double scale, double angle) {
	}

	/**
	 * A label's box, the name in it, and its state's words (amber for waiting),
	 * or none; on the map the words sit on a plate, on the strip they are plain.
	 */
	public record Label(String id, Rectangle2D box, String name, String pill, boolean amber, boolean plate, boolean inline) {

		public Label(String id, Rectangle2D box, String name, String pill, boolean amber, boolean plate) {
			this(id, box, name, pill, amber, plate, false);
		}

		public Label(String id, Rectangle2D box, String name, String pill, boolean amber) {
			this(id, box, name, pill, amber, true, false);
		}
	}

	/** A one-line label's height, and its slimmer pill's height and padding, in a small map. */
	static final double INLINE_HEIGHT = 18, INLINE_PILL_HEIGHT = 16, INLINE_PILL_PAD = 10, INLINE_GAP = 4;

	/** "+N" for the planets of a kind beyond {@link #MOST}. */
	public record More(Kind kind, int count, Rectangle2D box) {
	}

	/** One frame's layout. Planets are in painting order, farthest first. */
	public record Frame(double cx, double cy, double core, List<Placed> placed, List<Label> labels, List<More> more,
			Rectangle2D caption) {

		public Placed placed(String id) {
			for (Placed p : placed) if (p.planet().id().equals(id)) return p;
			return null;
		}

		/** The planet under (x, y), nearest first, or null. */
		public Planet planetAt(double x, double y) {
			for (int i = placed.size() - 1; i >= 0; i--) {
				Placed p = placed.get(i);
				double hit = Math.max(p.r() + 4, 10);
				if (Math.hypot(p.x() - x, p.y() - y) <= hit) return p.planet();
			}
			return null;
		}

		/** The "+N" under (x, y), or null. */
		public More moreAt(double x, double y) {
			for (More m : more) if (m.box().contains(x, y)) return m;
			return null;
		}
	}

	private OrbitLayout() {
	}

	static double fraction(Kind k) {
		return switch (k) {
			case AGENT -> AGENTS;
			case CLIENT -> CLIENTS;
			case ROOM -> ROOMS;
		};
	}

	/** Each orbit's starting angle, so the orbits' first planets don't line up. */
	static double phase(Kind k) {
		return switch (k) {
			case AGENT -> 0.3;
			case CLIENT -> 1.4;
			case ROOM -> 2.3;
		};
	}

	/** Seconds per turn: slow, so the map is calm. */
	static double period(Kind k) {
		return switch (k) {
			case AGENT -> 480;
			case CLIENT -> 720;
			case ROOM -> 960;
		};
	}

	/** How many planets an orbit of radius {@code r} holds before they alternate in and out. */
	static int capacity(double r) {
		return Math.max(4, (int) Math.floor(2 * Math.PI * r / 46));
	}

	/** A planet's radius before its depth: 6 for a room's half-width, 10 for an active agent or tool, else 8. */
	static double baseRadius(Planet p) {
		if (p.kind() == Kind.ROOM) return 6;
		return (p.state() == State.WORKING || p.state() == State.ASKING) ? 10 : 8;
	}

	/**
	 * Lays out a frame of {@code m} in {@code b} at time {@code t}.
	 *
	 * @param focus the focused or hovered planet's id, whose label always shows; or null
	 */
	public static Frame layOut(Model m, Style s, Rectangle2D b, double t, String focus, Measure measure) {
		double cx = b.getCenterX(), cy = b.getCenterY(), R = s.radius(), tilt = s.tilt();
		List<Placed> placed = new ArrayList<>();
		List<More> more = new ArrayList<>();
		boolean moving = s.motion() && s.drift();
		for (Kind k : Kind.values()) {
			List<Planet> ring = m.of(k);
			int shown = Math.min(ring.size(), MOST);
			double r = fraction(k) * R;
			int cap = capacity(r);
			for (int i = 0; i < shown; i++) {
				Planet p = ring.get(i);
				double a = (shown == 0 ? 0 : 2 * Math.PI * i / shown) + phase(k);
				if (moving && p.state() != State.SUSPENDED) a += t / period(k) * 2 * Math.PI;
				double rr = r + (shown > cap ? (i % 2 == 1 ? 7 : -7) : 0);
				double depth = 0.86 + 0.14 * Math.sin(a);
				double scale = s.scale() * depth;
				placed.add(new Placed(p, cx + Math.cos(a) * rr, cy + Math.sin(a) * rr * tilt, baseRadius(p) * scale, scale,
					normal(a)));
			}
			if (ring.size() > shown) {
				String text = "+" + (ring.size() - shown);
				double w = measure.pill(text) - 4, h = 20;
				more.add(new More(k, ring.size() - shown, new Rectangle2D.Double(cx + r + 6, cy - h / 2 - (k.ordinal() - 1) * 2, w, h)));
			}
		}
		placed.sort(Comparator.comparingDouble(Placed::y));

		List<Rectangle2D> taken = new ArrayList<>();
		double core = s.core();
		taken.add(new Rectangle2D.Double(cx - core * 1.8, cy - core * 1.8, core * 3.6, core * 3.6));
		Rectangle2D caption = null;
		if (s.labels() == Labels.AUTO && s.field()) {
			double cw = measure.caption(PEERS_CAPTION) + 8, edgeTop = cy - PEERS * R * tilt;
			caption = new Rectangle2D.Double(cx - cw / 2, edgeTop - 22, cw, 20);
			taken.add(caption);
		}
		for (More x : more) taken.add(x.box());
		// What a label must never cover, even when it has nowhere free to go: the core, the caption, the "+N"s,
		// another label, and a planet in an attention state.
		List<Rectangle2D> hard = new ArrayList<>(taken);
		for (Placed q : placed) {
			double e = reach(q);
			Rectangle2D mark = new Rectangle2D.Double(q.x() - e, q.y() - e, 2 * e, 2 * e);
			taken.add(mark);
			if (q.planet().state().attention()) hard.add(mark);
		}

		List<Label> labels = new ArrayList<>();
		if (s.labels() != Labels.NONE) {
			boolean few = m.planets().size() <= 5;
			List<Placed> order = new ArrayList<>(placed);
			order.sort(Comparator.comparingInt((Placed q) -> rank(q, focus)).thenComparingDouble(Placed::angle));
			for (Placed q : order) {
				Planet p = q.planet();
				boolean focused = p.id().equals(focus);
				boolean attention = p.state().attention();
				// The band names only what is focused or hovered, but waiting on you always shows: never by colour and ring alone.
				if (s.labels() == Labels.FOCUS_ONLY && !focused && p.state() != State.WAITING) continue;
				if (!(few || attention || focused)) continue;
				boolean pill = attention && (!s.compact() || p.state() == State.WAITING || focused);
				String words = pill ? p.stateWords() : null;
				// A small map (the band, the compact panel) sets a pill beside the name, on one line, so labels stay short.
				boolean inline = pill && (s.compact() || s.labels() == Labels.FOCUS_ONLY);
				double bw, bh;
				if (inline) {
					bw = measure.name(p.name()) + 6 + INLINE_GAP + measure.pill(words) - 16 + INLINE_PILL_PAD;
					bh = INLINE_HEIGHT;
				} else {
					bw = Math.max(measure.name(p.name()) + 6, pill ? measure.pill(words) : 0) + 2;
					bh = pill ? 40 : 17;
				}
				Rectangle2D box = place(q, bw, bh, b, taken);
				if (box == null) {
					if (!focused && p.state() != State.WAITING) continue;
					// Waiting or focused, with nowhere free: over idle planets if it must, never over anything else.
					box = place(q, bw, bh, b, hard);
					if (box == null) box = search(q, bw, bh, b, hard);
					if (box == null) box = clamp(new Rectangle2D.Double(q.x() - bw / 2, q.y() + reach(q) + 1, bw, bh), b);
				}
				taken.add(box);
				hard.add(box);
				labels.add(new Label(p.id(), box, p.name(), words, p.state() == State.WAITING, true, inline));
			}
		}
		return new Frame(cx, cy, core, List.copyOf(placed), List.copyOf(labels), List.copyOf(more), caption);
	}

	/**
	 * The strip in {@code b}: Tau's core at the left, then up to four planets,
	 * at most 140 points apart, each with its name under it and its state's
	 * words under that, and "+N" for the rest.
	 */
	public static Frame strip(Model m, Rectangle2D b, Measure measure) {
		double cy = b.getY() + 26, cx = b.getX() + 34, core = 16;
		List<Planet> all = m.planets().stream().filter(p -> p.kind() != Kind.ROOM).toList();
		double first = b.getX() + 130, last = b.getMaxX() - 70;
		int n = Math.min(all.size(), stripFits(b.getWidth()));
		double step = (n <= 1) ? 0 : Math.min(140, (last - first) / (n - 1));
		List<Placed> placed = new ArrayList<>();
		List<Label> labels = new ArrayList<>();
		double room = (n <= 1) ? 132 : Math.max(44, step - 6);
		for (int i = 0; i < n; i++) {
			Planet p = all.get(i);
			double x = first + i * step, r = baseRadius(p);
			Placed q = new Placed(p, x, cy, r, 1, 0);
			placed.add(q);
			String words = p.stateWords();
			double w = Math.min(room, Math.max(measure.name(p.name()), words == null ? 0 : measure.pill(words)) + 6);
			double top = cy + 10 + 7;
			labels.add(new Label(p.id(), new Rectangle2D.Double(x - w / 2, top, w, words == null ? 17 : 40), p.name(), words,
				p.state() == State.WAITING, false));
		}
		List<More> more = new ArrayList<>();
		if (all.size() > n) {
			// Beside the last planet, level with it: clear of the labels under the planets.
			double x = (n == 0 ? first : first + (n - 1) * step) + 10 + 12;
			more.add(new More(Kind.AGENT, all.size() - n, new Rectangle2D.Double(x, cy - 10, 30, 20)));
		}
		return new Frame(cx, cy, core, List.copyOf(placed), List.copyOf(labels), List.copyOf(more), null);
	}

	/** How many planets a strip {@code width} points wide shows: as many as keep 132 points each for their words, up to four. */
	public static int stripFits(double width) {
		return Math.min(STRIP_MOST, 1 + (int) Math.max(0, Math.floor((width - 200) / 132)));
	}

	/** Waiting first, then the other states, then the focused planet, then the rest. */
	private static int rank(Placed q, String focus) {
		State st = q.planet().state();
		if (st == State.WAITING) return 0;
		if (st.attention()) return 1;
		if (q.planet().id().equals(focus)) return 2;
		return 3;
	}

	/** How far a planet's marks reach from its centre: the amber ring, the refusal's outline, or the planet itself. */
	static double reach(Placed q) {
		State st = q.planet().state();
		if (st == State.WAITING) return q.r() + 8.5 * q.scale();
		if (st == State.REFUSED) return q.r() + 5.5 * q.scale();
		if (st == State.WORKING) return q.r() + 4.5 * q.scale();
		return q.r() + 2;
	}

	private static double normal(double a) {
		double x = a % (2 * Math.PI);
		return (x < 0) ? x + 2 * Math.PI : x;
	}

	/** The first free place for a {@code w} by {@code h} label: below, above, right, left, then a step further out. */
	static Rectangle2D place(Placed q, double w, double h, Rectangle2D b, List<Rectangle2D> taken) {
		double gap = reach(q) + 1;
		for (double extra : new double[] { 0, 10, 22, 36 }) {
			double d = gap + extra;
			Rectangle2D[] tries = { new Rectangle2D.Double(q.x() - w / 2, q.y() + d, w, h),
				new Rectangle2D.Double(q.x() - w / 2, q.y() - d - h, w, h), new Rectangle2D.Double(q.x() + d, q.y() - h / 2, w, h),
				new Rectangle2D.Double(q.x() - d - w, q.y() - h / 2, w, h),
				// then the corners: below or above, leaning right, or left
				new Rectangle2D.Double(q.x() + d * 0.5, q.y() + d * 0.7, w, h), new Rectangle2D.Double(q.x() - d * 0.5 - w, q.y() + d * 0.7, w, h),
				new Rectangle2D.Double(q.x() + d * 0.5, q.y() - d * 0.7 - h, w, h),
				new Rectangle2D.Double(q.x() - d * 0.5 - w, q.y() - d * 0.7 - h, w, h) };
			for (Rectangle2D c : tries) {
				if (!inside(c, b)) continue;
				if (clashes(c, taken)) continue;
				return c;
			}
		}
		return null;
	}

	/**
	 * A wider search for a label that must show (waiting, or focused) when no
	 * place beside its planet is free: anywhere in the map clear of what it
	 * must never cover and of its own planet, nearest to the planet first.
	 * Null when the map has no free place of that size at all.
	 */
	static Rectangle2D search(Placed q, double w, double h, Rectangle2D b, List<Rectangle2D> taken) {
		Rectangle2D best = null;
		double bestDistance = Double.MAX_VALUE;
		double gap = reach(q) + 1;
		for (double y = b.getMinY() + 4; y + h <= b.getMaxY() - 4; y += 3) {
			for (double x = b.getMinX() + 4; x + w <= b.getMaxX() - 4; x += 6) {
				double d = Math.hypot(x + w / 2 - q.x(), y + h / 2 - q.y());
				if (d >= bestDistance) continue;
				Rectangle2D c = new Rectangle2D.Double(x, y, w, h);
				if (c.intersects(q.x() - gap, q.y() - gap, 2 * gap, 2 * gap) || clashes(c, taken)) continue;
				best = c;
				bestDistance = d;
			}
		}
		return best;
	}

	private static boolean inside(Rectangle2D c, Rectangle2D b) {
		return c.getMinX() >= b.getMinX() + 4 && c.getMaxX() <= b.getMaxX() - 4 && c.getMinY() >= b.getMinY() + 4
			&& c.getMaxY() <= b.getMaxY() - 4;
	}

	static boolean clashes(Rectangle2D c, List<Rectangle2D> taken) {
		for (Rectangle2D o : taken) if (c.intersects(o)) return true;
		return false;
	}

	private static Rectangle2D clamp(Rectangle2D c, Rectangle2D b) {
		double x = Math.max(b.getMinX() + 4, Math.min(c.getX(), b.getMaxX() - 4 - c.getWidth()));
		double y = Math.max(b.getMinY() + 4, Math.min(c.getY(), b.getMaxY() - 4 - c.getHeight()));
		return new Rectangle2D.Double(x, y, c.getWidth(), c.getHeight());
	}
}
