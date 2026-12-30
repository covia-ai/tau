package tau.ui.orbit;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.MultipleGradientPaint;
import java.awt.Paint;
import java.awt.RadialGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Transparency;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.QuadCurve2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import javax.swing.UIManager;

import tau.ui.components.Theme;
import tau.ui.peers.Colours;

/**
 * The orbit, painted: Tau at the centre with a glow, your agents on the inner
 * orbit as filled planets, tools connected with an access token on a dashed
 * middle orbit as hollow rings, rooms on the outer orbit as small rounded
 * squares, and a dotted edge for peers, labelled as coming, with nothing on
 * it. Every state has a shape or a word as well as a colour: a working agent
 * glows and grows, Tau asking an agent for help draws a curve with light
 * travelling along it, waiting on you is an amber ring with the words, a
 * refusal is an outline with a slash and the missing permission, and a
 * suspended agent is a dashed outline that never moves.
 *
 * <p>Stateless apart from caches: the field, its stars, and the orbits are
 * drawn once per size, scale, and palette into an image, and the glows' paints
 * are kept per colour and radius. The hosts (the Agents map, the strip, the
 * route line) own the timing; {@link #paint} draws one frame at a time
 * {@code t}, in seconds. With motion off the frame is the same at every
 * {@code t}. No character art, faces, or anything a user can't see in the
 * app is ever drawn here.
 */
public final class OrbitPainter {

	/** What a planet is, and so which orbit it is on and its shape. */
	public enum Kind {
		/** One of your agents: the inner orbit, a filled planet. */
		AGENT("your agent", "of your agents"),
		/** A tool connected with an access token: the dashed middle orbit, a hollow ring. */
		CLIENT("connected tool", "connected tools"),
		/** A room: the outer orbit, a rounded square. */
		ROOM("room", "rooms");

		/** In words, for one. */
		public final String words;
		final String plural;

		Kind(String words, String plural) {
			this.words = words;
			this.plural = plural;
		}
	}

	/** What a planet is doing, each shown by a shape or a word as well as a colour. */
	public enum State {
		IDLE(null), WORKING("working"), ASKING("Tau asked for help"), WAITING("waiting on you"), REFUSED("refused"),
		SUSPENDED("suspended");

		/** Its word on the planet's label, or null for none. */
		public final String words;

		State(String words) {
			this.words = words;
		}

		/** Whether its label shows whenever there is room: every state but idle. */
		public boolean attention() {
			return this != IDLE;
		}
	}

	/**
	 * One body on the orbit.
	 *
	 * @param id        unique on its map: on the Agents map its kind and then the agent id, the token's
	 *                  name, or the room's name; on a strip its colour key
	 * @param name      the name under it
	 * @param kind      which orbit it is on
	 * @param state     what it is doing
	 * @param access    how it acts, in words ("your identity", "token release-bot", "private room")
	 * @param colourKey the key its identity colour comes from, as on the Peers map
	 * @param tokenName the access token it came through, or null; never an identity fingerprint
	 * @param refused   for a refusal, the permission that was missing ("social/room/post"), else null
	 */
	public record Planet(String id, String name, Kind kind, State state, String access, String colourKey, String tokenName,
			String refused) {

		public Planet {
			Objects.requireNonNull(id);
			Objects.requireNonNull(kind);
			name = (name == null || name.isBlank()) ? id : name;
			state = (state == null) ? State.IDLE : state;
		}

		/** A planet doing nothing in particular. */
		public static Planet of(String id, Kind kind, String access, String colourKey, String tokenName) {
			return new Planet(id, id, kind, State.IDLE, access, colourKey, tokenName, null);
		}

		public Planet with(State next, String refusedPermission) {
			return new Planet(id, name, kind, next, access, colourKey, tokenName, next == State.REFUSED ? refusedPermission : null);
		}

		/** Its state as its label says it: "waiting on you", "refused: social/room/post"; null when idle. */
		public String stateWords() {
			if (state == State.REFUSED) return (refused == null || refused.isBlank()) ? "refused" : "refused: " + refused;
			return state.words;
		}

		/** How it is read out and shown on hover: "relay, connected tool, waiting on you, token release-bot". */
		public String spoken() {
			StringBuilder b = new StringBuilder(name).append(", ").append(kind.words);
			if (state != State.IDLE) b.append(", ").append(stateWords());
			if (access != null && !access.isBlank()) b.append(", ").append(access);
			return b.toString();
		}
	}

	/**
	 * Light travelling from Tau to a planet: an agent-request step that is live.
	 *
	 * @param to    the planet's id
	 * @param since when it began, in the host's seconds
	 * @param once  whether the light travels once and rests (the route line) or keeps passing (the map)
	 */
	public record Route(String to, double since, boolean once) {
	}

	/** What to draw: the centre is always Tau. */
	public record Model(List<Planet> planets, List<Route> routes) {

		public static final Model EMPTY = new Model(List.of(), List.of());

		public Model {
			planets = (planets == null) ? List.of() : List.copyOf(planets);
			routes = (routes == null) ? List.of() : List.copyOf(routes);
		}

		public List<Planet> of(Kind kind) {
			return planets.stream().filter(p -> p.kind() == kind).toList();
		}

		public Planet planet(String id) {
			for (Planet p : planets) if (p.id().equals(id)) return p;
			return null;
		}

		/**
		 * The map in words, as a screen reader hears it: "Orbit map: Tau at the
		 * centre, 2 of your agents, 1 connected tool, 1 room. relay waiting on
		 * you; scout, Tau asked for help. Peers are coming."
		 */
		public String summary() {
			StringBuilder b = new StringBuilder("Orbit map: Tau at the centre");
			for (Kind k : Kind.values()) {
				int n = of(k).size();
				if (k == Kind.AGENT) b.append(", ").append(n == 0 ? "none" : String.valueOf(n)).append(" of your agents");
				else b.append(", ").append(n == 0 ? "no" : String.valueOf(n)).append(' ').append(n == 1 ? k.words : k.plural);
			}
			b.append('.');
			List<String> notes = new ArrayList<>();
			for (Planet p : planets) if (p.state() != State.IDLE) notes.add(p.name() + ", " + p.stateWords());
			if (!notes.isEmpty()) b.append(' ').append(String.join("; ", notes)).append('.');
			b.append(" Peers are coming.");
			return b.toString();
		}

		/** Whether anything moves faster than drift: light on a route, or a working glow. */
		public boolean busy() {
			if (!routes.isEmpty()) return true;
			for (Planet p : planets) if (p.state() == State.WORKING || p.state() == State.ASKING) return true;
			return false;
		}
	}

	/**
	 * The colours: from the theme ({@link #fromTheme}), or Tau's own dark and
	 * light ones for stills and tests.
	 */
	public record Palette(boolean dark, Color field, Color field2, Color ring, Color core, Color coreLight, Color glow,
			Color labelPlate, boolean stars, Color ink, Color muted, Color amber, Color amberInk, Color refused,
			Color suspended, Color focus, Color coreInk) {

		public static final Palette DARK = new Palette(true, new Color(0x0B0F1C), new Color(0x111A30), new Color(0x9E, 0xAA, 0xC2, 56),
			new Color(0x72C0FD), new Color(0xB8E0FF), new Color(0x72C0FD), new Color(0x0E, 0x13, 0x22, 209), true, new Color(0xEEF3FB),
			new Color(0x9EAAC2), new Color(0xF2AE30), new Color(0x0E1322), new Color(0xC9D1E3), new Color(0x5E6A88),
			new Color(0x72C0FD), new Color(0x0E1322));
		public static final Palette LIGHT = new Palette(false, new Color(0xFFFFFF), new Color(0xEEF6FE), new Color(0x1E, 0x26, 0x42, 41),
			new Color(0x72C0FD), new Color(0xD6ECFE), new Color(0x72C0FD), new Color(0xFF, 0xFF, 0xFF, 230), false, new Color(0x1E2642),
			new Color(0x5A6072), new Color(0xF2AE30), new Color(0x1E2642), new Color(0x1E2642), new Color(0x8A93A6),
			new Color(0x1D64A6), new Color(0x0E1322));

		/** The installed theme's orbit colours, falling back to Tau's own where a key is missing. */
		public static Palette fromTheme() {
			boolean dark = Theme.isDark();
			Palette d = dark ? DARK : LIGHT;
			Color field = colour("Tau.orbit.field", d.field);
			Object stars = UIManager.get("Tau.orbit.stars");
			Color ink = Theme.readableOn(Theme.foreground(), Theme.AA_CONTRAST, field);
			Color muted = Theme.readableOn(Theme.muted(), Theme.AA_CONTRAST, field);
			Color focus = Theme.readableOn(Theme.accentEdge(), Theme.NON_TEXT_CONTRAST, field);
			return new Palette(dark, field, colour("Tau.orbit.field2", d.field2), colour("Tau.orbit.ring", d.ring),
				colour("Tau.orbit.core", d.core), colour("Tau.orbit.coreLight", d.coreLight), colour("Tau.orbit.glow", d.glow),
				colour("Tau.orbit.labelPlate", d.labelPlate),
				(stars instanceof Boolean b) ? b : (stars != null ? Boolean.parseBoolean(stars.toString()) : d.stars), ink, muted,
				colour("Tau.status.waiting.background", d.amber), colour("Tau.status.waiting.foreground", d.amberInk),
				Theme.readableOn(colour("Tau.status.refused.borderColor", d.refused), Theme.NON_TEXT_CONTRAST, field),
				Theme.readableOn(colour("Component.borderColor", d.suspended), Theme.NON_TEXT_CONTRAST, field), focus, d.coreInk);
		}

		/**
		 * These colours on {@code ground} in place of the orbit's own field: the
		 * strip and the route line sit on the screen behind them, so their text,
		 * caption, and marks are moved until they read there.
		 */
		public Palette onGround(Color ground) {
			if (ground == null) return this;
			Color g = new Color(ground.getRGB());
			return new Palette(dark, g, g, ring, core, coreLight, glow, alpha(g, labelPlate.getAlpha() / 255f), false,
				Theme.readableOn(ink, Theme.AA_CONTRAST, g), Theme.readableOn(muted, Theme.AA_CONTRAST, g), amber, amberInk,
				Theme.readableOn(refused, Theme.NON_TEXT_CONTRAST, g), Theme.readableOn(suspended, Theme.NON_TEXT_CONTRAST, g),
				Theme.readableOn(focus, Theme.NON_TEXT_CONTRAST, g), coreInk);
		}

		private static Color colour(String key, Color fallback) {
			Color c = UIManager.getColor(key);
			return (c != null) ? c : fallback;
		}

		/** Light travelling on a route: the sky, moved to 3:1 on the field. */
		Color comet() {
			return Theme.readableOn(glow, Theme.NON_TEXT_CONTRAST, field);
		}
	}

	/** How the map's labels show. */
	public enum Labels {
		/** As the map shows them: attention states, focus, or hover, or all when five or fewer. */
		AUTO,
		/** Only for the focused or hovered planet, and always for one waiting on you: the band. */
		FOCUS_ONLY,
		/** None. */
		NONE
	}

	/**
	 * How a frame is drawn: the colours, the tilt (the orbits' height over
	 * their width), the outer radius R, the core's radius, the planets' scale,
	 * how labels show, and whether anything may move (motion) and whether the
	 * planets drift round (the map, never the strip).
	 */
	public record Style(Palette palette, double tilt, double radius, double core, double scale, Labels labels, boolean motion,
			boolean drift, boolean field, Function<String, Color> colours) {

		public Style {
			colours = (colours == null) ? Colours::of : colours;
		}

		/** The map as a side panel or a picture, R points across to the dotted edge. */
		public static Style map(Palette p, double radius, boolean motion) {
			return new Style(p, 0.60, radius, Math.max(18, Math.min(26, radius * 0.12)), radius < COMPACT ? 0.95 : 1.2, Labels.AUTO,
				motion, true, true, null);
		}

		/** The map as a band {@code height} points tall, R across: tilted until the dotted edge fits. */
		public static Style band(Palette p, double radius, double height, boolean motion) {
			double tilt = Math.min(0.60, (height / 2 - 19) / (0.98 * radius));
			return new Style(p, tilt, radius, 18, 0.9, Labels.FOCUS_ONLY, motion, true, true, null);
		}

		/** The strip on Home and in rooms, and the route line: no field, no drift, labels by name and state. */
		public static Style strip(Palette p, boolean motion) {
			return new Style(p, 1, 0, 16, 1, Labels.AUTO, motion, false, false, null);
		}

		public Style withColours(Function<String, Color> c) {
			return new Style(palette, tilt, radius, core, scale, labels, motion, drift, field, c);
		}

		public Style withMotion(boolean m) {
			return new Style(palette, tilt, radius, core, scale, labels, m, drift, field, colours);
		}

		/** Whether labels name only and show a pill only for waiting: a small map. */
		public boolean compact() {
			return radius < COMPACT;
		}
	}

	/** Below this outer radius a map is compact: names only, and the amber pill for waiting. */
	public static final double COMPACT = 220;

	/** How many planets a frame needs per second: 30 for light or a glow, 15 for drift alone, 0 for none. */
	public static int framesPerSecond(Model m, Style s) {
		if (!s.motion() || m.planets().isEmpty() && m.routes().isEmpty()) return 0;
		if (m.busy()) return 30;
		if (s.drift()) {
			for (Planet p : m.planets()) if (p.state() != State.SUSPENDED) return 15;
		}
		return 0;
	}

	private OrbitPainter() {
	}

	// ------------------------------------------------------------------
	// Painting
	// ------------------------------------------------------------------

	/**
	 * Paints the map (or band) into {@code bounds}, in user space at time
	 * {@code t}, and returns what was placed, for hit-testing and labels.
	 *
	 * @param focus the focused or hovered planet's id, or null
	 */
	public static OrbitLayout.Frame paint(Graphics2D g0, Rectangle2D bounds, Model m, Style s, double t, String focus) {
		return paint(g0, bounds, m, s, t, focus, id -> 1f);
	}

	/** As {@link #paint(Graphics2D, Rectangle2D, Model, Style, double, String)}, with each planet's opacity by id, for one that is fading in. */
	public static OrbitLayout.Frame paint(Graphics2D g0, Rectangle2D bounds, Model m, Style s, double t, String focus,
			Function<String, Float> alpha) {
		Graphics2D g = (Graphics2D) g0.create();
		try {
			hints(g);
			OrbitLayout.Frame f = OrbitLayout.layOut(m, s, bounds, t, focus, measurer(g));
			background(g, bounds, f, s);
			Palette p = s.palette();
			for (Route r : m.routes()) {
				OrbitLayout.Placed to = f.placed(r.to());
				if (to == null) continue;
				comet(g, f.cx(), f.cy(), to.x(), to.y(), bend(f.cx(), f.cy(), to.x(), to.y(), s.tilt()), progress(r, s, t), p,
					s.scale());
			}
			core(g, f.cx(), f.cy(), f.core(), p, s.motion() && !m.routes().isEmpty() ? t : Double.NaN);
			for (OrbitLayout.Placed q : f.placed()) {
				compose(g, alpha.apply(q.planet().id()));
				planet(g, q, s, t);
			}
			for (OrbitLayout.Label l : f.labels()) {
				compose(g, alpha.apply(l.id()));
				label(g, l, p);
			}
			compose(g, 1f);
			for (OrbitLayout.More more : f.more()) pill(g, more.box(), "+" + more.count(), p, false, false);
			if (focus != null) {
				OrbitLayout.Placed q = f.placed(focus);
				if (q != null) focusRing(g, q.x(), q.y(), q.r() + 4, p);
			}
			return f;
		} finally {
			g.dispose();
		}
	}

	/**
	 * Paints the strip into {@code bounds}: Tau at the left, then each planet
	 * along a gentle curve from it, light travelling on the curve to an agent
	 * Tau is asking, each planet's name under it and its state's words under
	 * that, and "+N" beyond {@link OrbitLayout#STRIP_MOST}.
	 *
	 * @param alpha each planet's opacity by id, for one that is fading in
	 * @param focus the keyboard's planet, ringed; or null
	 */
	public static OrbitLayout.Frame paintStrip(Graphics2D g0, Rectangle2D bounds, Model m, Style s, double t, String focus,
			Function<String, Float> alpha) {
		Graphics2D g = (Graphics2D) g0.create();
		try {
			hints(g);
			OrbitLayout.Frame f = OrbitLayout.strip(m, bounds, measurer(g));
			Palette p = s.palette();
			for (int i = 0; i < f.placed().size(); i++) {
				OrbitLayout.Placed q = f.placed().get(i);
				Route route = null;
				for (Route r : m.routes()) if (r.to().equals(q.planet().id())) route = r;
				Point2D.Double bend = new Point2D.Double(0, -22 - i * 4);
				compose(g, alpha.apply(q.planet().id()));
				double startX = f.cx() + f.core() + 1;
				if (route != null) {
					comet(g, startX, f.cy(), q.x() - q.r() - 2, q.y(), bend, progress(route, s, t), p, 1);
				} else {
					g.setColor(Theme.readableOn(p.ring(), 1.6, p.field()));
					g.setStroke(q.planet().kind() == Kind.CLIENT ? dashes(1.5f, 4f, 4f) : new BasicStroke(1.5f));
					double ex = q.x() - q.r() - 2;
					g.draw(new QuadCurve2D.Double(startX, f.cy(), (startX + ex) / 2, f.cy() + bend.getY(), ex, q.y()));
				}
			}
			compose(g, 1f);
			core(g, f.cx(), f.cy(), f.core(), p, Double.NaN, false);
			g.setFont(captionFont());
			FontMetrics fm = g.getFontMetrics();
			g.setColor(p.muted());
			g.drawString("Tau", (float) (f.cx() - fm.getStringBounds("Tau", g).getWidth() / 2), (float) (f.cy() + f.core() + 4 + fm.getAscent()));
			for (OrbitLayout.Placed q : f.placed()) {
				compose(g, alpha.apply(q.planet().id()));
				planet(g, q, s, t);
			}
			for (OrbitLayout.Label l : f.labels()) {
				compose(g, alpha.apply(l.id()));
				label(g, l, p);
			}
			compose(g, 1f);
			for (OrbitLayout.More more : f.more()) {
				g.setFont(captionFont());
				g.setColor(p.muted());
				g.drawString("+" + more.count(), (float) more.box().getX(), (float) (more.box().getCenterY() + 4));
			}
			if (focus != null) {
				OrbitLayout.Placed q = f.placed(focus);
				if (q != null) focusRing(g, q.x(), q.y(), q.r() + 4, p);
			}
			return f;
		} finally {
			g.dispose();
		}
	}

	private static void compose(Graphics2D g, Float a) {
		float v = (a == null) ? 1f : Math.max(0f, Math.min(1f, a));
		g.setComposite(AlphaComposite.SrcOver.derive(v));
	}

	/**
	 * A route line in {@code b}: the asker at the left, drawn as itself (Tau's
	 * core when Tau asks, so Tau never shows twice; the agent's planet
	 * otherwise), a curve, then you at the right: a ring in the foreground
	 * colour with a person inside, wearing the amber ring while the request is
	 * open, labelled "you". The comet runs once from {@code since}. No pill: the
	 * card's own heading sits right below.
	 *
	 * @param asker the asking agent's planet, or null when Tau (the core) asks
	 * @param name  the asker's display name, shown under it
	 */
	public static void paintRoute(Graphics2D g0, Rectangle2D b, Planet asker, String name, boolean open, Style s, double t,
			double since) {
		Graphics2D g = (Graphics2D) g0.create();
		try {
			hints(g);
			Palette p = s.palette();
			// Low enough for the amber ring round you to clear the top.
			double y = b.getY() + 22, youR = 8, x1 = b.getMaxX() - youR - 14;
			double askR = (asker == null) ? 13 : OrbitLayout.baseRadius(asker);
			double x0 = b.getX() + Math.max(14, askR + 1);
			String id = (asker == null) ? "tau" : asker.id();
			comet(g, x0 + askR + 2, y, x1 - youR - 6, y, new Point2D.Double(0, -14), progress(new Route(id, since, true), s, t), p, 1);
			if (asker == null) core(g, x0, y, askR, p, Double.NaN, false);
			else planet(g, new OrbitLayout.Placed(asker, x0, y, askR, 1, 0), s, t);
			you(g, x1, y, youR, p);
			if (open) {
				g.setColor(p.amber());
				g.setStroke(new BasicStroke(2.5f));
				g.draw(circle(x1, y, youR + 5));
				Color edge = edgeFor(p.amber(), p.field());
				if (edge != null) {
					g.setColor(edge);
					g.setStroke(new BasicStroke(0.75f));
					g.draw(circle(x1, y, youR + 6.6));
				}
			}
			g.setFont(captionFont());
			FontMetrics fm = g.getFontMetrics();
			g.setColor(p.muted());
			String shown = fit(name == null ? "" : name, fm, g, (x1 - x0) - 40);
			g.drawString(shown, (float) Math.max(b.getX(), x0 - askR), (float) (y + askR + 6 + fm.getAscent()));
			String you = "you";
			g.drawString(you, (float) (x1 - fm.getStringBounds(you, g).getWidth() / 2), (float) (y + youR + 9 + fm.getAscent()));
		} finally {
			g.dispose();
		}
	}

	/** You, on a route line: a ring {@code r} points out in the foreground colour, with a person (head and shoulders) inside. */
	static void you(Graphics2D g, double x, double y, double r, Palette p) {
		g.setColor(p.field());
		g.fill(circle(x, y, r));
		g.setColor(p.ink());
		g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(circle(x, y, r));
		double h = r * 0.30;
		g.draw(circle(x, y - r * 0.22, h));
		g.draw(new java.awt.geom.Arc2D.Double(x - r * 0.55, y + r * 0.18, r * 1.1, r * 0.9, 20, 140, java.awt.geom.Arc2D.OPEN));
	}

	/** {@code text}, cut with an ellipsis to {@code room} points. */
	static String fit(String text, FontMetrics fm, Graphics2D g, double room) {
		if (fm.getStringBounds(text, g).getWidth() <= room) return text;
		String t = text;
		while (t.length() > 1 && fm.getStringBounds(t + "…", g).getWidth() > room) t = t.substring(0, t.length() - 1);
		return t.strip() + "…";
	}

	/** A frame of the map as a picture {@code w} by {@code h} points at {@code scale}, for the site and the gallery. */
	public static BufferedImage renderStill(int w, int h, double scale, Palette palette, Model m) {
		return renderStill(w, h, scale, palette, m, null);
	}

	/** As {@link #renderStill(int, int, double, Palette, Model)}, each planet in {@code colours}, as the Agents map has them. */
	public static BufferedImage renderStill(int w, int h, double scale, Palette palette, Model m, Function<String, Color> colours) {
		BufferedImage img = new BufferedImage((int) Math.round(w * scale), (int) Math.round(h * scale), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			g.scale(scale, scale);
			double radius = Math.min(w / 2.0 - 16, (h / 2.0 - 30) / 0.60 / 0.98);
			paint(g, new Rectangle2D.Double(0, 0, w, h), m, Style.map(palette, radius, false).withColours(colours), 0, null);
		} finally {
			g.dispose();
		}
		return img;
	}

	/**
	 * The launch hero, {@code width} pixels across at 1.91 to 1: 1200 for
	 * social cards, a compact map with names and the amber pill for waiting;
	 * 2400 for the site, with every label. Both at twice the point size, so
	 * text stays sharp.
	 */
	public static BufferedImage renderHero(int width, Palette palette, Model m, Function<String, Color> colours) {
		int w = width / 2, h = (int) Math.round(w * 630 / 1200.0);
		return renderStill(w, h, 2, palette, m, colours);
	}

	static void hints(Graphics2D g) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
	}

	/** The labels' fonts: the app's own face, the names at 13 points and the state words at 12, both bold. */
	static Font nameFont() {
		return base().deriveFont(Font.BOLD, 13f);
	}

	static Font pillFont() {
		return base().deriveFont(Font.BOLD, 12f);
	}

	static Font captionFont() {
		return base().deriveFont(Font.PLAIN, 12f);
	}

	private static Font base() {
		Font f = UIManager.getFont("Label.font");
		return (f != null) ? f : new Font(Font.SANS_SERIF, Font.PLAIN, 13);
	}

	static OrbitLayout.Measure measurer(Graphics2D g) {
		FontMetrics name = g.getFontMetrics(nameFont()), pill = g.getFontMetrics(pillFont()), caption = g.getFontMetrics(captionFont());
		return new OrbitLayout.Measure() {
			@Override
			public double name(String s) {
				return name.getStringBounds(s, g).getWidth();
			}

			@Override
			public double pill(String s) {
				return pill.getStringBounds(s, g).getWidth() + 16;
			}

			@Override
			public double caption(String s) {
				return caption.getStringBounds(s, g).getWidth();
			}
		};
	}

	/** How far light has travelled on a route at {@code t}: 0 to 1, or NaN for the still dot. */
	static double progress(Route r, Style s, double t) {
		if (!s.motion()) return Double.NaN;
		double since = Math.max(0, t - r.since());
		if (r.once()) return since >= ONCE ? Double.NaN : since / ONCE;
		return (since % PASS) / PASS;
	}

	/** One pass of light on the map, and the route line's single run, in seconds. */
	static final double PASS = 3.2, ONCE = 1.6;

	/** The control point's offset for a curve from the centre: a quarter of the way out, at right angles. */
	static Point2D.Double bend(double x0, double y0, double x1, double y1, double tilt) {
		return new Point2D.Double(-(y1 - y0) * 0.25, (x1 - x0) * 0.25 * tilt);
	}

	// ---- the field, drawn once per size, scale, and palette ----

	private record FieldKey(int w, int h, double scale, Palette palette, double cx, double cy, double radius, double tilt,
			boolean caption) {
	}

	private static final Map<FieldKey, BufferedImage> FIELDS = new LinkedHashMap<>(8, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<FieldKey, BufferedImage> e) {
			return size() > 6;
		}
	};
	/**
	 * How many fields the calling thread has drawn, for tests: it should not grow while nothing changes. It counts
	 * per thread so that a test counting its own frames is not thrown by other classes painting maps at the same time.
	 */
	private static final ThreadLocal<int[]> FIELDS_DRAWN = ThreadLocal.withInitial(() -> new int[1]);

	static int fieldsDrawn() {
		return FIELDS_DRAWN.get()[0];
	}

	private static void background(Graphics2D g, Rectangle2D b, OrbitLayout.Frame f, Style s) {
		double scale = deviceScale(g);
		int w = (int) Math.ceil(b.getWidth()), h = (int) Math.ceil(b.getHeight());
		if (w <= 0 || h <= 0) return;
		FieldKey key = new FieldKey(w, h, scale, s.palette(), f.cx() - b.getX(), f.cy() - b.getY(), s.radius(), s.tilt(),
			s.labels() == Labels.AUTO && s.field());
		BufferedImage img;
		synchronized (FIELDS) {
			img = FIELDS.get(key);
			if (img == null) {
				img = drawField(key, s, g.getDeviceConfiguration());
				FIELDS.put(key, img);
			}
		}
		g.drawImage(img, (int) Math.round(b.getX()), (int) Math.round(b.getY()), w, h, null);
	}

	static double deviceScale(Graphics2D g) {
		AffineTransform tx = g.getTransform();
		double sc = Math.hypot(tx.getScaleX(), tx.getShearY());
		return (sc <= 0) ? 1 : Math.round(sc * 4) / 4.0;
	}

	private static BufferedImage drawField(FieldKey k, Style s, GraphicsConfiguration gc) {
		FIELDS_DRAWN.get()[0]++;
		int pw = (int) Math.ceil(k.w() * k.scale()), ph = (int) Math.ceil(k.h() * k.scale());
		BufferedImage img = (gc != null && !GraphicsEnvironment.isHeadless())
			? gc.createCompatibleImage(pw, ph, Transparency.TRANSLUCENT)
			: new BufferedImage(pw, ph, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			hints(g);
			g.scale(k.scale(), k.scale());
			Palette p = s.palette();
			double cx = k.cx(), cy = k.cy();
			if (s.field()) {
				Shape plate = new RoundRectangle2D.Double(0, 0, k.w(), k.h(), 16, 16);
				g.setColor(p.field());
				g.fill(plate);
				float rad = (float) (Math.max(k.w(), k.h()) * 0.7);
				g.setPaint(new RadialGradientPaint(new Point2D.Double(cx, cy), rad, new float[] { 0f, 1f },
					new Color[] { p.field2(), p.field() }));
				g.fill(plate);
				if (p.stars()) stars(g, k.w(), k.h(), plate);
			}
			double R = s.radius(), tilt = s.tilt();
			g.setStroke(new BasicStroke(1f));
			g.setColor(p.ring());
			for (Kind kind : Kind.values()) {
				double r = OrbitLayout.fraction(kind) * R;
				if (kind == Kind.CLIENT) g.setStroke(dashes(1f, 5f, 6f));
				else g.setStroke(new BasicStroke(1f));
				g.draw(new Ellipse2D.Double(cx - r, cy - r * tilt, 2 * r, 2 * r * tilt));
			}
			double e = OrbitLayout.PEERS * R;
			g.setStroke(new BasicStroke(1f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, new float[] { 1f, 7f }, 0f));
			g.draw(new Ellipse2D.Double(cx - e, cy - e * tilt, 2 * e, 2 * e * tilt));
			if (k.caption()) {
				g.setFont(captionFont());
				g.setColor(p.muted());
				FontMetrics fm = g.getFontMetrics();
				String c = OrbitLayout.PEERS_CAPTION;
				g.drawString(c, (float) (cx - fm.getStringBounds(c, g).getWidth() / 2), (float) (cy - e * tilt - 8));
			}
		} finally {
			g.dispose();
		}
		return img;
	}

	/** A seeded scatter of faint stars, about one per 2,600 square points. */
	private static void stars(Graphics2D g, int w, int h, Shape clip) {
		Shape was = g.getClip();
		g.clip(clip);
		long seed = 7;
		int n = Math.round(w * h / 2600f);
		for (int i = 0; i < n; i++) {
			seed = (seed * 16807) % 2147483647;
			double a = seed / 2147483647.0;
			seed = (seed * 16807) % 2147483647;
			double r = 0.4 + (seed / 2147483647.0) * 1.1;
			seed = (seed * 16807) % 2147483647;
			double x = seed / 2147483647.0 * w;
			seed = (seed * 16807) % 2147483647;
			double y = seed / 2147483647.0 * h;
			g.setColor(new Color(220, 232, 255, (int) Math.round((0.08 + a * 0.32) * 255)));
			g.fill(new Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r));
		}
		g.setClip(was);
	}

	static BasicStroke dashes(float width, float on, float off) {
		return new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 10f, new float[] { on, off }, 0f);
	}

	// ---- glows, kept per colour and radius ----

	private record GlowKey(int rgb, int radius, int inner, float alpha) {
	}

	private static final Map<GlowKey, Paint> GLOWS = new LinkedHashMap<>(16, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<GlowKey, Paint> e) {
			return size() > 64;
		}
	};

	/** A soft glow of {@code colour} out to {@code radius}, centred at (x, y), {@code breathe} times its size. */
	static void glow(Graphics2D g, double x, double y, double radius, double inner, Color colour, float alpha, double breathe) {
		int r = (int) Math.max(1, Math.round(radius));
		GlowKey key = new GlowKey(colour.getRGB(), r, (int) Math.round(inner * 100 / r), alpha);
		Paint paint;
		synchronized (GLOWS) {
			paint = GLOWS.computeIfAbsent(key, k -> {
				float f = Math.max(0.01f, Math.min(0.9f, k.inner() / 100f));
				return new RadialGradientPaint(new Point2D.Float(0, 0), r, new float[] { 0f, f, 1f },
					new Color[] { alpha(colour, alpha), alpha(colour, alpha * 0.4f), alpha(colour, 0f) },
					MultipleGradientPaint.CycleMethod.NO_CYCLE);
			});
		}
		AffineTransform was = g.getTransform();
		g.translate(x, y);
		g.scale(breathe, breathe);
		g.setPaint(paint);
		g.fill(new Ellipse2D.Double(-r, -r, 2 * r, 2 * r));
		g.setTransform(was);
	}

	static Color alpha(Color c, float a) {
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), Math.max(0, Math.min(255, Math.round(a * 255))));
	}

	static Color lighten(Color c, float k) {
		return new Color(Math.round(c.getRed() + (255 - c.getRed()) * k), Math.round(c.getGreen() + (255 - c.getGreen()) * k),
			Math.round(c.getBlue() + (255 - c.getBlue()) * k));
	}

	// ---- the marks ----

	/** Tau: a glowing sky disc with τ on it; {@code t} breathes the glow while light travels, NaN holds it still. */
	static void core(Graphics2D g, double x, double y, double r, Palette p, double t) {
		core(g, x, y, r, p, t, true);
	}

	/** Tau's core; {@code glowing} false where the drawing is too small for the glow to fade before its edge (the strip, the route line). */
	static void core(Graphics2D g, double x, double y, double r, Palette p, double t, boolean glowing) {
		double pulse = Double.isNaN(t) ? 1 : 1 + 0.25 / 3.4 * Math.sin(t * 2);
		if (glowing) glow(g, x, y, r * 3.4, r * 0.4 * 3.4 * 0.35, p.glow(), 0.55f, pulse);
		g.setPaint(new RadialGradientPaint(new Point2D.Double(x, y), (float) r, new Point2D.Double(x - r * 0.35, y - r * 0.35),
			new float[] { 0.1f, 1f }, new Color[] { p.coreLight(), p.core() }, MultipleGradientPaint.CycleMethod.NO_CYCLE));
		g.fill(new Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r));
		g.setFont(base().deriveFont(Font.BOLD, (float) (r * 1.15)));
		FontMetrics fm = g.getFontMetrics();
		g.setColor(p.coreInk());
		Rectangle2D tb = fm.getStringBounds("τ", g);
		g.drawString("τ", (float) (x - tb.getWidth() / 2), (float) (y + (fm.getAscent() - fm.getDescent()) / 2.0));
	}

	/** The colour a planet's edge is drawn in where its own colour would not show at 3:1 on the field, or null. */
	public static Color edgeFor(Color colour, Color field) {
		return (Theme.contrast(colour, field) >= Theme.NON_TEXT_CONTRAST) ? null
			: Theme.readableOn(colour, Theme.NON_TEXT_CONTRAST, field);
	}

	/** One planet, with its state's marks. */
	static void planet(Graphics2D g, OrbitLayout.Placed q, Style s, double t) {
		Planet n = q.planet();
		Palette p = s.palette();
		Color c = s.colours().apply(n.colourKey() != null ? n.colourKey() : n.id());
		double x = q.x(), y = q.y(), r = q.r(), k = q.scale();
		boolean active = n.state() == State.WORKING || n.state() == State.ASKING;
		if (active && n.kind() != Kind.ROOM) {
			double b = s.motion() ? 1 + 0.18 * Math.sin(t * 1.6 + x) : 1;
			glow(g, x, y, r * 3, r * 0.6, c, 0.45f, b);
		}
		if (n.state() == State.WORKING && n.kind() != Kind.ROOM) {
			// An open arc round it, turning while motion is on: working shows by its shape, never by the glow's colour alone.
			double rr = r + 3.5 * k;
			double start = s.motion() ? Math.toDegrees(-t * 2) % 360 : 90;
			g.setColor(Theme.readableOn(c, Theme.NON_TEXT_CONTRAST, p.field()));
			g.setStroke(new BasicStroke((float) (1.5 * k), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.draw(new java.awt.geom.Arc2D.Double(x - rr, y - rr, 2 * rr, 2 * rr, start, 270, java.awt.geom.Arc2D.OPEN));
		}
		if (n.state() == State.WAITING) {
			double rr = r + 6 * k;
			g.setColor(p.amber());
			g.setStroke(new BasicStroke((float) (2.5 * k)));
			g.draw(circle(x, y, rr));
			Color edge = edgeFor(p.amber(), p.field());
			if (edge != null) {
				g.setColor(edge);
				g.setStroke(new BasicStroke((float) (0.75 * k)));
				g.draw(circle(x, y, rr + 1.6 * k));
			}
		}
		Color edge = edgeFor(c, p.field());
		if (n.state() == State.SUSPENDED) {
			g.setColor(p.suspended());
			g.setStroke(dashes((float) (1.5 * k), (float) (3 * k), (float) (3 * k)));
			if (n.kind() == Kind.ROOM) g.draw(square(x, y, r, k));
			else g.draw(circle(x, y, r));
			return;
		}
		if (n.kind() == Kind.ROOM) {
			Shape sq = square(x, y, r, k);
			g.setColor(alpha(c, 0.25f));
			g.fill(sq);
			g.setColor(edge != null ? edge : c);
			g.setStroke(new BasicStroke((float) (1.5 * k)));
			g.draw(sq);
		} else {
			Paint shade = new RadialGradientPaint(new Point2D.Double(x, y), (float) r, new Point2D.Double(x - r * 0.35, y - r * 0.4),
				new float[] { 0.15f, 1f }, new Color[] { lighten(c, 0.35f), c }, MultipleGradientPaint.CycleMethod.NO_CYCLE);
			if (n.kind() == Kind.CLIENT) {
				double sw = 3 * k;
				g.setColor(alpha(c, 0.18f));
				g.fill(circle(x, y, r - sw / 2));
				g.setPaint(shade);
				g.setStroke(new BasicStroke((float) sw));
				g.draw(circle(x, y, r - sw / 2));
				if (edge != null) {
					g.setColor(edge);
					g.setStroke(new BasicStroke((float) (0.75 * k)));
					g.draw(circle(x, y, r + 0.4 * k));
					g.draw(circle(x, y, r - sw - 0.4 * k));
				}
			} else {
				g.setPaint(shade);
				g.fill(circle(x, y, r));
				if (edge != null) {
					g.setColor(edge);
					g.setStroke(new BasicStroke((float) (0.9 * k)));
					g.draw(circle(x, y, r));
				}
			}
		}
		if (n.state() == State.REFUSED) {
			g.setColor(p.refused());
			g.setStroke(new BasicStroke((float) (1.5 * k), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g.draw(circle(x, y, r + 4 * k));
			double d = (r + 4 * k) * 0.7071;
			g.draw(new Line2D.Double(x - d, y - d, x + d, y + d));
		}
	}

	private static Ellipse2D circle(double x, double y, double r) {
		return new Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r);
	}

	private static Shape square(double x, double y, double half, double k) {
		return new RoundRectangle2D.Double(x - half, y - half, 2 * half, 2 * half, 6 * k, 6 * k);
	}

	/**
	 * Light on a curve from (x0, y0) to (x1, y1), bowed by {@code bend}: the
	 * faint curve, then eighteen dots fading behind the head at {@code u}
	 * (0 to 1), or, for NaN, one still dot most of the way along.
	 */
	static void comet(Graphics2D g, double x0, double y0, double x1, double y1, Point2D bend, double u, Palette p, double k) {
		double cx = (x0 + x1) / 2 + bend.getX(), cy = (y0 + y1) / 2 + bend.getY();
		Color sky = p.comet();
		g.setColor(alpha(sky, 0.35f));
		g.setStroke(new BasicStroke((float) (1.5 * k)));
		g.draw(new QuadCurve2D.Double(x0, y0, cx, cy, x1, y1));
		if (Double.isNaN(u)) {
			Point2D a = along(x0, y0, cx, cy, x1, y1, 0.82);
			g.setColor(sky);
			g.fill(circle(a.getX(), a.getY(), 3.5 * k));
			return;
		}
		for (int i = 17; i >= 0; i--) {
			double v = Math.max(0, u - i * 0.018);
			Point2D a = along(x0, y0, cx, cy, x1, y1, v);
			g.setColor(alpha(sky, (1 - i / 18f) * 0.85f));
			g.fill(circle(a.getX(), a.getY(), (3.6 - i * 0.16) * k));
		}
	}

	static Point2D along(double x0, double y0, double cx, double cy, double x1, double y1, double u) {
		double a = (1 - u) * (1 - u), b = 2 * (1 - u) * u, c = u * u;
		return new Point2D.Double(a * x0 + b * cx + c * x1, a * y0 + b * cy + c * y1);
	}

	/** A label: the name, and under it the state's pill; in a small map, the pill beside the name on one line. */
	static void label(Graphics2D g, OrbitLayout.Label l, Palette p) {
		Rectangle2D b = l.box();
		if (l.inline() && l.pill() != null) {
			double pw = OrbitLayout.Measure.fallback(l.pill(), g, pillFont()) - 16 + OrbitLayout.INLINE_PILL_PAD;
			g.setFont(nameFont());
			FontMetrics fm = g.getFontMetrics();
			String name = fit(l.name(), fm, g, b.getWidth() - 6 - OrbitLayout.INLINE_GAP - pw);
			double nw = fm.getStringBounds(name, g).getWidth();
			double top = b.getY() + (b.getHeight() - 16) / 2;
			g.setColor(p.labelPlate());
			g.fill(new RoundRectangle2D.Double(b.getX(), top, nw + 6, 16, 6, 6));
			g.setColor(p.ink());
			g.drawString(name, (float) (b.getX() + 3), (float) (top + 12.5));
			double ph = OrbitLayout.INLINE_PILL_HEIGHT;
			pill(g, new Rectangle2D.Double(b.getX() + nw + 6 + OrbitLayout.INLINE_GAP, b.getY() + (b.getHeight() - ph) / 2, pw, ph),
				l.pill(), p, l.amber(), true);
			return;
		}
		double lx = b.getCenterX();
		g.setFont(nameFont());
		FontMetrics fm = g.getFontMetrics();
		String name = fit(l.name(), fm, g, b.getWidth() - 6);
		double nw = fm.getStringBounds(name, g).getWidth();
		g.setColor(p.labelPlate());
		g.fill(new RoundRectangle2D.Double(lx - nw / 2 - 3, b.getY(), nw + 6, 16, 6, 6));
		g.setColor(p.ink());
		g.drawString(name, (float) (lx - nw / 2), (float) (b.getY() + 12.5));
		if (l.pill() != null && (l.amber() || l.plate())) {
			double pw = OrbitLayout.Measure.fallback(l.pill(), g, pillFont());
			pill(g, new Rectangle2D.Double(lx - pw / 2, b.getY() + 18, pw, 20), l.pill(), p, l.amber(), true);
		} else if (l.pill() != null) {
			// The strip's state words: plain, under the name.
			g.setFont(captionFont());
			FontMetrics cm = g.getFontMetrics();
			String words = fit(l.pill(), cm, g, b.getWidth());
			double ww = cm.getStringBounds(words, g).getWidth();
			g.setColor(p.muted());
			g.drawString(words, (float) (lx - ww / 2), (float) (b.getY() + 18 + cm.getAscent()));
		}
	}

	/** A rounded pill with {@code text} centred in it: amber with navy text for waiting, else the label plate. */
	static void pill(Graphics2D g, Rectangle2D box, String text, Palette p, boolean amber, boolean ring) {
		Shape s = new RoundRectangle2D.Double(box.getX(), box.getY(), box.getWidth(), box.getHeight(), box.getHeight(),
			box.getHeight());
		g.setColor(amber ? p.amber() : p.labelPlate());
		g.fill(s);
		if (!amber) {
			g.setColor(p.ring());
			g.setStroke(new BasicStroke(1f));
			g.draw(s);
		}
		g.setFont(pillFont());
		FontMetrics fm = g.getFontMetrics();
		g.setColor(amber ? p.amberInk() : p.ink());
		Rectangle2D tb = fm.getStringBounds(text, g);
		g.drawString(text, (float) (box.getCenterX() - tb.getWidth() / 2),
			(float) (box.getCenterY() + (fm.getAscent() - fm.getDescent()) / 2.0));
	}

	/** The keyboard's mark on the focused planet: a 2 point ring in the accent edge. */
	static void focusRing(Graphics2D g, double x, double y, double r, Palette p) {
		g.setComposite(AlphaComposite.SrcOver);
		g.setColor(p.focus());
		g.setStroke(new BasicStroke(2f));
		g.draw(circle(x, y, r));
	}
}
