package tau.ui.orbit;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.geom.CubicCurve2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

import javax.swing.JComponent;

import com.formdev.flatlaf.util.UIScale;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Strings;
import convex.core.lang.RT;
import tau.Tokens;
import tau.ui.components.Theme;
import tau.ui.components.Times;
import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * What your named tokens reach, above their list in Vault → Access: each
 * token at the left as a ringed planet with its name and expiry, what the
 * tokens reach at the right (your workspace, the rooms, an agent they may
 * ask, your jobs), and a curve from each token to each thing it reaches. A
 * solid line can change or post; a dashed one only reads. Everything drawn
 * comes from the tokens' own tools and permissions. An expired token is
 * greyed and says so. Logins are never drawn: they are shown once and kept
 * nowhere. Hovering or focusing a token lights its lines and selects its
 * row. Nothing moves, and the character never appears here.
 */
@SuppressWarnings("serial")
public final class ReachMap extends JComponent {

	/** What a token reaches. */
	public enum Kind2 {
		WORKSPACE, ROOMS, ROOM, AGENT, JOBS, EVERYTHING, OTHER
	}

	/**
	 * One thing tokens reach.
	 *
	 * @param key   what lines name it by
	 * @param label its words at the right ("Your workspace", "Room launch-week")
	 * @param kind  which sort of thing it is, for its mark
	 * @param verb  what a solid line to it can do ("can post", "can change", "can ask")
	 */
	public record Target(String key, String label, Kind2 kind, String verb) {
	}

	/** A line from a token to a target: {@code change} when it can change or post, else read only. */
	public record Line(Target target, boolean change) {
	}

	/** A named token as drawn: its name, when it stops (null for until revoked), and its lines. */
	public record Token(String name, Long expires, List<Line> lines) {
		public Token {
			Objects.requireNonNull(name);
			lines = List.copyOf(lines);
		}

		public boolean expired(long now) {
			return expires != null && now >= expires;
		}

		/** Its expiry in words: "expires in 28 days", "until revoked", "expired". */
		public String expiry(long now) {
			if (expires == null) return "until revoked";
			if (expired(now)) return "expired";
			long left = expires - now;
			if (left >= Times.DAY) return "expires in " + Times.plural(left / Times.DAY, "day");
			if (left >= Times.HOUR) return "expires in " + Times.plural(left / Times.HOUR, "hour");
			return "expires in " + Times.plural(Math.max(1, left / Times.MINUTE), "minute");
		}
	}

	/** The tokens, and every target any of them reaches, in the order first reached. */
	public record Model(List<Token> tokens, List<Target> targets) {
		public static final Model EMPTY = new Model(List.of(), List.of());

		public Model {
			tokens = List.copyOf(tokens);
			targets = List.copyOf(targets);
		}

		/** The model for {@code tokens}, gathering their targets. */
		public static Model of(List<Token> tokens) {
			Map<String, Target> seen = new LinkedHashMap<>();
			for (Token t : tokens) for (Line l : t.lines()) seen.putIfAbsent(l.target().key(), l.target());
			return new Model(tokens, new ArrayList<>(seen.values()));
		}

		Token token(String name) {
			for (Token t : tokens) if (t.name().equals(name)) return t;
			return null;
		}
	}

	// ---- what a token reaches, from its tools and permissions ----

	private static final String READ = "v/ops/covia/read", LIST = "v/ops/covia/list", WRITE = "v/ops/covia/write",
		RUN = "v/ops/grid/run", ROOM_READ = "v/ops/social/room/read", ROOM_WAIT = "v/ops/social/room/wait", ROOM_POST = "v/ops/social/room/post",
		AGENT_REQUEST = "v/ops/agent/request", AGENT_CHAT = "v/ops/agent/chat", JOB_STATUS = "v/ops/job/status",
		JOB_RESULT = "v/ops/job/result";
	private static final AString WITH = Strings.intern("with"), CAN = Strings.intern("can");

	/** Everything, for a token that can do all you can. */
	public static final Target EVERYTHING = new Target("everything", "Everything you can do", Kind2.EVERYTHING, "can change");
	/** Where a token accepted beyond the MCP endpoint reaches: as far as its permissions go, wherever it is accepted. */
	public static final Target BEYOND = new Target("beyond", "Beyond MCP, as far as its permissions go", Kind2.EVERYTHING,
		"can change");

	/** The one line of a token accepted beyond the MCP endpoint: its reach is not one we can draw target by target. */
	public static List<Line> beyond() {
		return List.of(new Line(BEYOND, true));
	}

	/**
	 * The lines for a token with {@code scope}: one per thing a permission
	 * reaches through a tool the token carries, solid where the permission and
	 * the tool both change or post. Nothing is drawn from anywhere else.
	 *
	 * @param agentName an agent's display name by id
	 */
	public static List<Line> reach(Tokens.Scope scope, Function<String, String> agentName) {
		if (scope == null) return List.of();
		java.util.Set<String> tools = new java.util.HashSet<>();
		for (ACell t : scope.tools()) tools.add(String.valueOf(t));
		ACell caps = scope.caps();
		if (caps instanceof AString s && "unrestricted".equals(s.toString())) return List.of(new Line(EVERYTHING, true));
		if (caps != null && caps.equals(covia.lattice.Caps.UNRESTRICTED)) return List.of(new Line(EVERYTHING, true));
		Map<String, Line> out = new LinkedHashMap<>();
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return List.of();
		for (ACell c : list) {
			AMap<AString, ACell> cap = RT.ensureMap(c);
			if (cap == null) continue;
			String with = String.valueOf(cap.get(WITH)), can = String.valueOf(cap.get(CAN));
			boolean writes = !can.endsWith("/read") && !can.equals("job/read");
			Line line = null;
			if (with.startsWith("w/")) {
				boolean reads = tools.contains(READ) || tools.contains(LIST) || tools.contains(RUN);
				boolean changes = writes && (tools.contains(WRITE) || tools.contains(RUN));
				String prefix = with.substring(2);
				Target t = new Target("w/" + prefix, prefix.isEmpty() ? "Your workspace" : "Your workspace · " + prefix,
					Kind2.WORKSPACE, "can change");
				if (changes || reads) line = new Line(t, changes);
			} else if (with.equals("x/social/room") || with.startsWith("x/social/room/")) {
				boolean reads = tools.contains(ROOM_READ) || tools.contains(ROOM_WAIT) || tools.contains(RUN);
				boolean posts = writes && (tools.contains(ROOM_POST) || tools.contains(RUN));
				String room = with.equals("x/social/room") ? null : with.substring("x/social/room/".length());
				Target t = (room == null) ? new Target("x/social/room", "Every room", Kind2.ROOMS, "can post")
					: new Target("x/social/room/" + room, "Room " + room, Kind2.ROOM, "can post");
				if (reads || posts) line = new Line(t, posts);
			} else if (with.startsWith("g/")) {
				if (tools.contains(AGENT_REQUEST) || tools.contains(AGENT_CHAT) || tools.contains(RUN)) {
					String id = with.substring(2);
					line = new Line(new Target("g/" + id, "Ask " + agentName.apply(id), Kind2.AGENT, "can ask"), true);
				}
			} else if (with.startsWith("j/")) {
				if (tools.contains(JOB_STATUS) || tools.contains(JOB_RESULT) || tools.contains(RUN)) {
					line = new Line(new Target("j/", "Your jobs", Kind2.JOBS, "can change"), writes);
				}
			} else if (tools.contains(RUN) || !tools.isEmpty()) {
				line = new Line(new Target("other", "Other operations", Kind2.OTHER, "can change"), writes && tools.contains(RUN));
			}
			if (line == null) continue;
			Line was = out.get(line.target().key());
			out.put(line.target().key(), (was == null) ? line : new Line(was.target(), was.change() || line.change()));
		}
		return List.copyOf(out.values());
	}

	// ---- geometry ----

	/** The room above the first token, each token's row, the least room a target takes, and the legend at the foot, in points. */
	static final int TOP = 24, ROW = 96, TARGET_ROW = 40, LEGEND = 30;
	/** From the top of a token's name to its centre: the first token's name sits {@link #TOP} below the panel's top. */
	static final int HEAD = 16;
	/** How far apart a token's lines start, so no two begin on top of each other. */
	static final double FAN = 12;
	static final double TOKEN_X = 24, TEXT_X = 42, LINE_FROM = 210, TARGET_TEXT = 170, TOKEN_R = 9, TARGET_R = 7;

	/** Where a token or a target sits. */
	record Spot(String key, double x, double y) {
	}

	/** One frame's positions: the tokens' and the targets' centres. */
	record Frame(List<Spot> tokens, List<Spot> targets, double width, double height) {
		Spot token(String name) {
			for (Spot s : tokens) if (s.key().equals(name)) return s;
			return null;
		}

		Spot target(String key) {
			for (Spot s : targets) if (s.key().equals(key)) return s;
			return null;
		}

		/** The token whose row is at (x, y): its mark, name, and expiry. */
		String tokenAt(double x, double y, double spacing) {
			for (Spot s : tokens) if (x < LINE_FROM && Math.abs(y - s.y()) <= spacing / 2) return s.key();
			return null;
		}
	}

	/** The height for {@code m}, sized to what it holds: the top, the tokens a row apart (or room for the targets), the same again below, and the legend. */
	static int height(Model m) {
		return TOP + HEAD + span(m) + HEAD + TOP + LEGEND;
	}

	/** How far the last token or target's centre is below the first's. */
	private static int span(Model m) {
		return Math.max(ROW * Math.max(0, m.tokens().size() - 1), TARGET_ROW * Math.max(0, m.targets().size() - 1));
	}

	/** The first token's centre: its name sits {@link #TOP} below the top, and the rest follow a row apart. */
	static Frame layOut(Model m, double width, double height) {
		List<Spot> tokens = new ArrayList<>(), targets = new ArrayList<>();
		double y0 = TOP + HEAD;
		for (int i = 0; i < m.tokens().size(); i++) tokens.add(new Spot(m.tokens().get(i).name(), TOKEN_X, y0 + ROW * i));
		// The targets spread over the tokens' rows, at least a target row apart, and centred on them when there are fewer.
		int k = m.targets().size();
		double tokenSpan = ROW * Math.max(0, m.tokens().size() - 1);
		double step = (k > 1) ? Math.min(ROW, Math.max(TARGET_ROW, tokenSpan / (k - 1))) : 0;
		double g0 = y0 + Math.max(0, (tokenSpan - step * (k - 1)) / 2);
		double tx = Math.max(LINE_FROM + 80, width - TARGET_TEXT - TARGET_R - 8);
		for (int i = 0; i < k; i++) targets.add(new Spot(m.targets().get(i).key(), tx, g0 + step * i));
		return new Frame(tokens, targets, width, height);
	}

	// ---- the component ----

	private Model model = Model.EMPTY;
	private String marked, hover;
	private Consumer<String> select = n -> {
	};
	LongSupplier millis = System::currentTimeMillis;

	public ReachMap() {
		setOpaque(false);
		setFocusable(true);
		setToolTipText("");
		bind(java.awt.event.KeyEvent.VK_DOWN, "next", () -> step(1));
		bind(java.awt.event.KeyEvent.VK_UP, "previous", () -> step(-1));
		bind(java.awt.event.KeyEvent.VK_ESCAPE, "leave", this::transferFocus);
		addFocusListener(new java.awt.event.FocusAdapter() {
			@Override
			public void focusGained(java.awt.event.FocusEvent e) {
				if (marked == null && !model.tokens().isEmpty()) setMarked(model.tokens().get(0).name(), true);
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
				String n = at(e);
				if (n == null) return;
				requestFocusInWindow();
				setMarked(n, true);
			}

			@Override
			public void mouseExited(MouseEvent e) {
				setHover(null);
			}
		});
		addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			@Override
			public void mouseMoved(MouseEvent e) {
				String n = at(e);
				setHover(n);
				setCursor(java.awt.Cursor.getPredefinedCursor(n != null ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.DEFAULT_CURSOR));
			}
		});
		updateName();
	}

	/** What choosing a token does: the page selects its row. */
	public void onSelect(Consumer<String> select) {
		this.select = (select != null) ? select : n -> {
		};
	}

	public void setModel(Model next) {
		Model m = (next == null) ? Model.EMPTY : next;
		if (m.equals(model)) return;
		model = m;
		if (marked != null && model.token(marked) == null) marked = null;
		if (hover != null && model.token(hover) == null) hover = null;
		updateName();
		revalidate();
		repaint();
	}

	public Model model() {
		return model;
	}

	/** Marks token {@code name} (a row chosen in the list), or none; tells no one. */
	public void setMarked(String name) {
		setMarked(name, false);
	}

	public String marked() {
		return marked;
	}

	private void setMarked(String name, boolean tell) {
		String next = (name != null && model.token(name) != null) ? name : null;
		boolean changed = !Objects.equals(next, marked);
		marked = next;
		if (changed) repaint();
		if (tell && next != null) select.accept(next);
	}

	private void setHover(String name) {
		if (Objects.equals(name, hover)) return;
		hover = name;
		repaint();
	}

	private void step(int by) {
		List<Token> all = model.tokens();
		if (all.isEmpty()) return;
		int at = -1;
		for (int i = 0; i < all.size(); i++) if (all.get(i).name().equals(marked)) at = i;
		int next = (at < 0) ? 0 : Math.max(0, Math.min(all.size() - 1, at + by));
		setMarked(all.get(next).name(), true);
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

	private String at(MouseEvent e) {
		double u = UIScale.getUserScaleFactor();
		double w = getWidth() / u, h = getHeight() / u;
		Frame f = layOut(model, w, h);
		return f.tokenAt(e.getX() / u, e.getY() / u, ROW);
	}

	private void updateName() {
		long now = millis.getAsLong();
		StringBuilder s = new StringBuilder("What your tokens reach: ");
		if (model.tokens().isEmpty()) s.append("no named tokens.");
		for (Token t : model.tokens()) s.append(spoken(t, now)).append(". ");
		getAccessibleContext().setAccessibleName(s.append("The list lists the same.").toString().strip());
	}

	/** A token in words: "writer, expires in 28 days: posts in every room, reads your workspace". */
	static String spoken(Token t, long now) {
		StringBuilder s = new StringBuilder(t.name()).append(", ").append(t.expiry(now));
		if (!t.lines().isEmpty()) s.append(":");
		for (int i = 0; i < t.lines().size(); i++) {
			Line l = t.lines().get(i);
			s.append(i == 0 ? " " : ", ").append(l.change() ? l.target().verb() : "reads").append(" ").append(l.target().label());
		}
		return s.toString();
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

	@Override
	public String getToolTipText(MouseEvent e) {
		String n = at(e);
		Token t = (n == null) ? null : model.token(n);
		return (t == null) ? null : spoken(t, millis.getAsLong());
	}

	@Override
	public Dimension getPreferredSize() {
		return new Dimension(UIScale.scale(520), UIScale.scale(height(model)));
	}

	@Override
	public Dimension getMinimumSize() {
		return new Dimension(UIScale.scale(360), UIScale.scale(height(model)));
	}

	@Override
	public Dimension getMaximumSize() {
		return new Dimension(Integer.MAX_VALUE, UIScale.scale(height(model)));
	}

	@Override
	protected void paintComponent(Graphics g0) {
		Graphics2D g = (Graphics2D) g0.create();
		try {
			double u = UIScale.getUserScaleFactor();
			g.scale(u, u);
			Palette p = Palette.fromTheme().onGround(StepRoute.ground(this));
			String lit = (hover != null) ? hover : marked;
			paint(g, model, p, getWidth() / u, getHeight() / u, millis.getAsLong(), lit, marked, hasFocus());
		} finally {
			g.dispose();
		}
	}

	/** Where line {@code i} of {@code n} leaves a token at {@code y}: fanned {@link #FAN} apart, about its centre. */
	static double start(double y, int i, int n) {
		return y + (i - (n - 1) / 2.0) * FAN;
	}

	/** The lines' colour for token {@code name}. */
	static Color colour(String name) {
		return tau.ui.peers.Colours.of("token:" + name);
	}

	static void paint(Graphics2D g, Model m, Palette p, double w, double h, long now, String lit, String marked, boolean focused) {
		OrbitPainter.hints(g);
		Frame f = layOut(m, w, h);
		Style s = Style.strip(p, false);
		boolean pilled = false;
		// The lines first, a lit token's last so they sit on top.
		List<Token> order = new ArrayList<>(m.tokens());
		if (lit != null) order.sort((a, b) -> Boolean.compare(a.name().equals(lit), b.name().equals(lit)));
		List<Object[]> pills = new ArrayList<>();
		for (Token t : order) {
			Spot from = f.token(t.name());
			boolean expired = t.expired(now);
			float dim = (lit != null && !lit.equals(t.name())) ? 0.25f : 1f;
			Color c = expired ? OrbitPainter.alpha(p.suspended(), 0.45f * dim)
				: OrbitPainter.alpha(Theme.readableOn(colour(t.name()), Theme.NON_TEXT_CONTRAST, p.field()), dim);
			for (int li = 0; li < t.lines().size(); li++) {
				Line l = t.lines().get(li);
				Spot to = f.target(l.target().key());
				if (to == null) continue;
				// Each line starts at its own point on the token's right edge: no two share one.
				double x0 = LINE_FROM - 10, y0 = start(from.y(), li, t.lines().size()), x1 = to.x() - TARGET_R - 6, y1 = to.y();
				CubicCurve2D curve = new CubicCurve2D.Double(x0, y0, (x0 + x1) / 2, y0, (x0 + x1) / 2, y1, x1, y1);
				g.setColor(c);
				g.setStroke(l.change() ? new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
					: OrbitPainter.dashes(1.6f, 5f, 4f));
				g.draw(curve);
				if (l.change() && !pilled && !expired) {
					pilled = true;
					Point2D mid = new Point2D.Double((x0 + x1) / 2, (y0 + y1) / 2);
					pills.add(new Object[] { mid, l.target().verb() });
				}
			}
		}
		// The tokens.
		for (Token t : m.tokens()) {
			Spot sp = f.token(t.name());
			boolean expired = t.expired(now);
			if (expired) {
				g.setColor(OrbitPainter.alpha(p.suspended(), 0.45f));
				g.setStroke(new BasicStroke(3f));
				g.draw(new Ellipse2D.Double(sp.x() - TOKEN_R + 1.5, sp.y() - TOKEN_R + 1.5, 2 * TOKEN_R - 3, 2 * TOKEN_R - 3));
			} else {
				OrbitPainter.planet(g, new OrbitLayout.Placed(new Planet("token:" + t.name(), t.name(), Kind.CLIENT, State.IDLE, null,
					"token:" + t.name(), t.name(), null), sp.x(), sp.y(), TOKEN_R, 1, 0), s, 0);
			}
			if (t.name().equals(marked)) {
				g.setColor(p.focus());
				g.setStroke(new BasicStroke(focused ? 2f : 1.5f));
				g.draw(new Ellipse2D.Double(sp.x() - TOKEN_R - 4, sp.y() - TOKEN_R - 4, 2 * TOKEN_R + 8, 2 * TOKEN_R + 8));
			}
			g.setFont(OrbitPainter.nameFont());
			FontMetrics fm = g.getFontMetrics();
			g.setColor(expired ? p.muted() : p.ink());
			g.drawString(OrbitPainter.fit(t.name(), fm, g, LINE_FROM - TEXT_X - 10), (float) TEXT_X, (float) (sp.y() - 2));
			g.setFont(OrbitPainter.captionFont());
			g.setColor(p.muted());
			g.drawString(t.expiry(now), (float) TEXT_X, (float) (sp.y() + 13));
		}
		// The targets.
		for (Target t : m.targets()) {
			Spot sp = f.target(t.key());
			target(g, t, sp.x(), sp.y(), s);
			g.setFont(OrbitPainter.nameFont());
			FontMetrics fm = g.getFontMetrics();
			g.setColor(p.ink());
			g.drawString(OrbitPainter.fit(t.label(), fm, g, Math.max(40, w - sp.x() - TARGET_R - 14)), (float) (sp.x() + TARGET_R + 8),
				(float) (sp.y() + (fm.getAscent() - fm.getDescent()) / 2.0));
		}
		for (Object[] pill : pills) {
			Point2D mid = (Point2D) pill[0];
			String text = (String) pill[1];
			FontMetrics pm = g.getFontMetrics(OrbitPainter.pillFont());
			double pw = pm.getStringBounds(text, g).getWidth() + 16;
			OrbitPainter.pill(g, new Rectangle2D.Double(mid.getX() - pw / 2, mid.getY() - 10, pw, 18), text, p, false, true);
		}
		// The legend.
		double ly = h - LEGEND / 2.0;
		g.setFont(OrbitPainter.captionFont());
		FontMetrics cm = g.getFontMetrics();
		g.setColor(p.muted());
		g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(new Line2D.Double(TOKEN_X - 6, ly, TOKEN_X + 22, ly));
		String a = "can change or post";
		g.drawString(a, (float) (TOKEN_X + 30), (float) (ly + (cm.getAscent() - cm.getDescent()) / 2.0));
		double bx = TOKEN_X + 30 + cm.getStringBounds(a, g).getWidth() + 24;
		g.setStroke(OrbitPainter.dashes(1.6f, 5f, 4f));
		g.draw(new Line2D.Double(bx, ly, bx + 28, ly));
		g.drawString("read only", (float) (bx + 36), (float) (ly + (cm.getAscent() - cm.getDescent()) / 2.0));
	}

	/** A target's mark: a rounded square for rooms, the agent's planet, else a small disc. */
	private static void target(Graphics2D g, Target t, double x, double y, Style s) {
		Palette p = s.palette();
		switch (t.kind()) {
			case ROOM, ROOMS -> OrbitPainter.planet(g, new OrbitLayout.Placed(new Planet(t.key(), t.label(), Kind.ROOM, State.IDLE,
				null, t.key(), null, null), x, y, TARGET_R, 1, 0), s, 0);
			case AGENT -> OrbitPainter.planet(g, new OrbitLayout.Placed(new Planet(t.key(), t.label(), Kind.AGENT, State.IDLE,
				null, t.key(), null, null), x, y, TARGET_R, 1, 0), s, 0);
			case EVERYTHING -> OrbitPainter.core(g, x, y, TARGET_R + 2, p, Double.NaN, false);
			default -> {
				g.setColor(p.field());
				g.fill(new Ellipse2D.Double(x - TARGET_R, y - TARGET_R, 2 * TARGET_R, 2 * TARGET_R));
				g.setColor(p.ink());
				g.setStroke(new BasicStroke(1.5f));
				g.draw(new Ellipse2D.Double(x - TARGET_R, y - TARGET_R, 2 * TARGET_R, 2 * TARGET_R));
				g.fill(new Ellipse2D.Double(x - 2, y - 2, 4, 4));
			}
		}
	}
}
