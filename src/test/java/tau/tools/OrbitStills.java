package tau.tools;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import tau.ui.orbit.OrbitPainter;
import tau.ui.orbit.OrbitPainter.Kind;
import tau.ui.orbit.OrbitPainter.Model;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Planet;
import tau.ui.orbit.OrbitPainter.Route;
import tau.ui.orbit.OrbitPainter.State;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * Synthetic sheets of the Agents orbit map at 1, 5, and 15 planets, in dark
 * and light: the side panel (380 by 340 points) and the band (820 by 150),
 * painted at 2x, straight from the painter with mock names and states, never
 * from the app. Each sheet says so across its top, so none is mistaken for a
 * capture. Test-only.
 *
 * <p>Run: {@code OrbitStills <outDir>}.
 */
public final class OrbitStills {

	private OrbitStills() {
	}

	private record Mock(String name, Kind kind, String access) {
	}

	private static final List<Mock> MOCKS = List.of(new Mock("scout", Kind.AGENT, "your identity"),
		new Mock("relay", Kind.CLIENT, "token relay"), new Mock("scribe", Kind.AGENT, "your identity"),
		new Mock("release", Kind.ROOM, "private room"), new Mock("ci-runner", Kind.CLIENT, "token ci-runner"),
		new Mock("reviewer", Kind.AGENT, "your identity"), new Mock("planner", Kind.AGENT, "your identity"),
		new Mock("triage", Kind.AGENT, "your identity"), new Mock("notes", Kind.AGENT, "your identity"),
		new Mock("digest", Kind.AGENT, "your identity"), new Mock("editor", Kind.CLIENT, "token editor"),
		new Mock("notebook", Kind.CLIENT, "token notebook"), new Mock("standup", Kind.ROOM, "public room"),
		new Mock("ci-watch", Kind.ROOM, "public room"), new Mock("design", Kind.ROOM, "private room"));

	/** Five things active (only an agent can wait on you: a request records no token), and one suspended. */
	private static final Map<String, State> LIVE = Map.of("scout", State.ASKING, "scribe", State.WORKING, "reviewer",
		State.WAITING, "ci-runner", State.REFUSED, "planner", State.WORKING, "digest", State.SUSPENDED);

	static Model model(int n) {
		List<Planet> planets = new ArrayList<>();
		List<Route> routes = new ArrayList<>();
		for (int i = 0; i < n; i++) {
			Mock m = MOCKS.get(i);
			State st = LIVE.getOrDefault(m.name(), State.IDLE);
			planets.add(new Planet(m.name(), m.name(), m.kind(), st, m.access(), m.name(),
				m.kind() == Kind.CLIENT ? m.name() : null, st == State.REFUSED ? "social/room/post" : null));
			if (st == State.ASKING) routes.add(new Route(m.name(), 0, false));
		}
		return new Model(planets, routes);
	}

	public static void main(String[] args) throws Exception {
		Path out = Path.of(args.length > 0 ? args[0] : "target/orbit-stills");
		Files.createDirectories(out);
		boolean crowd = args.length > 1 && "crowd".equals(args[1]);
		for (String theme : new String[] { "dark", "light" }) {
			Palette p = theme.equals("dark") ? Palette.DARK : Palette.LIGHT;
			if (crowd) {
				Path f = out.resolve("synthetic-orbit-crowd-" + theme + ".png");
				ImageIO.write(crowdSheet(p), "png", f.toFile());
				System.out.println("STILL " + f);
				continue;
			}
			for (int n : new int[] { 1, 5, 15 }) {
				Path f = out.resolve("synthetic-orbit-" + theme + "-" + n + ".png");
				ImageIO.write(sheet(p, model(n), n), "png", f.toFile());
				System.out.println("STILL " + f);
			}
		}
	}

	/** Three agents waiting on you, one refused (marked, as the keyboard marks it), and the rest idle. */
	static Model crowd() {
		List<Planet> planets = new ArrayList<>();
		String[] names = { "scout", "scribe", "relay-bot", "courier", "archivist", "sentinel", "herald", "pilot" };
		for (int i = 0; i < names.length; i++) {
			State st = (i < 3) ? State.WAITING : (i == names.length - 1 ? State.REFUSED : State.IDLE);
			planets.add(new Planet("agent:" + names[i], names[i], Kind.AGENT, st, "your identity", names[i], null,
				st == State.REFUSED ? "secret/use" : null));
		}
		planets.add(Planet.of("client:notes-sync", Kind.CLIENT, "token notes-sync", "notes-sync", "notes-sync"));
		planets.add(Planet.of("room:launch-week", Kind.ROOM, "private room", "launch-week", null));
		return new Model(planets, List.of());
	}

	/**
	 * The crowded map as a 1440 window shows it (the 368 by 340 side panel) and
	 * as a 1200 window shows it (the band, the main column wide), with the
	 * refused agent marked so its words show.
	 */
	static BufferedImage crowdSheet(Palette p) {
		int band = 1200 - tau.ui.shell.ShellLayout.RAIL - 40;
		int w = band + 32, h = 34 + 340 + 20 + 150 + 20, scale = 2;
		Model m = crowd();
		BufferedImage img = new BufferedImage(w * scale, h * scale, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			g.scale(scale, scale);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setColor(p.field());
			g.fillRect(0, 0, w, h);
			g.setColor(p.dark() ? Color.WHITE : new Color(0x1E2642));
			g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
			g.drawString("Synthetic render, not a capture: mock names, three waiting and pilot refused (marked). "
				+ "Side panel at 1440, then band at 1200.", 16, 22);
			OrbitPainter.paint(g, new Rectangle2D.Double(16, 34, tau.ui.orbit.RingMap.PANEL_WIDTH, tau.ui.orbit.RingMap.PANEL_HEIGHT),
				m, Style.map(p, 175, false), 0, "agent:pilot");
			OrbitPainter.paint(g, new Rectangle2D.Double(16, 34 + 340 + 20, band, 150), m,
				Style.band(p, Math.min(520, 0.42 * band), 150, false), 0, "agent:pilot");
		} finally {
			g.dispose();
		}
		return img;
	}

	static BufferedImage sheet(Palette p, Model m, int n) {
		int w = 1260, h = 34 + 340 + 20 + 150 + 20, scale = 2;
		BufferedImage img = new BufferedImage(w * scale, h * scale, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			g.scale(scale, scale);
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g.setColor(p.field());
			g.fillRect(0, 0, w, h);
			g.setColor(p.dark() ? Color.WHITE : new Color(0x1E2642));
			g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
			g.drawString("Synthetic render, not a capture: " + n + (n == 1 ? " planet" : " planets")
				+ " with mock names, straight from the painter. Side panel, then band.", 16, 22);
			OrbitPainter.paint(g, new Rectangle2D.Double(16, 34, 380, 340), m, Style.map(p, 175, false), 0, null);
			OrbitPainter.paint(g, new Rectangle2D.Double(16, 34 + 340 + 20, 820, 150), m, Style.band(p, 0.42 * 820, 150, false), 0,
				null);
		} finally {
			g.dispose();
		}
		return img;
	}
}
