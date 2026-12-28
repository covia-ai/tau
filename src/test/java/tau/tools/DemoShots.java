package tau.tools;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.AppConfig;
import tau.Tau;
import tau.TokenPreset;
import tau.chat.ChatSession;
import tau.tools.ScreenShots.Screens;
import tau.ui.MainWindow;
import tau.ui.onboarding.OnboardingWizard;

/**
 * The screenshot harness's demo seed ({@value #SEED}): a believable first
 * week on a new Home, seeded through the venue's own operations, then shot.
 * Test-only: nothing here ships, no real key is used anywhere, and the model
 * is {@link ScriptedModel}, whose replies claim only what their steps did.
 *
 * <ul>
 * <li>Home: a first chat in which Tau asks scout, another of your agents, for
 * an order of work, so the orbit strip draws from the chat's own steps.</li>
 * <li>Rooms: {@code launch-week}, with you, Tau, scout, and writer, an outside
 * agent posting through a named token, all in ordinary text.</li>
 * <li>Inbox: three real requests your agents asked through the venue.</li>
 * <li>Agents: Tau and scout, and two named tokens, writer and notes-sync.</li>
 * <li>Jobs and Record: the jobs all of that ran, including notes-sync's
 * refused write.</li>
 * </ul>
 *
 * <p>Run: {@code DemoShots <outDir> [light|dark] [nameFilter]}. Shots go to
 * {@code <outDir>/<mode>/demo-<screen>-<w>x<h>.png}; in light, the site's
 * slots are cut to {@code <outDir>/site/} at their exact sizes. Before each
 * shot the visible text is checked for anything that must not show (the
 * scripted model's path, test paths, key-shaped text, a client this seed
 * avoids), and the walk fails on a hit.
 */
public final class DemoShots {

	public static final String SEED = "demo-week-1";

	/** Text that must never show in a demo shot. */
	static final List<String> NEVER = List.of("demo/llm", "v/test/", "sk-", "Cursor", "cursor", "relay");

	/** The site's slots: file, width and height in pixels. */
	record Slot(String file, int w, int h) {
	}

	static final Slot HOME = new Slot("home-chat.png", 2880, 1736), ROOMS = new Slot("rooms.png", 2880, 1736),
		REFUSED = new Slot("refused.png", 1800, 190), AGENT = new Slot("agent.png", 640, 835),
		RECORD = new Slot("record.png", 2511, 260), MODELS = new Slot("models.png", 2880, 1736),
		PEERS = new Slot("peers.png", 2880, 1736), CONNECT = new Slot("connect-top.png", 1880, 930);

	private DemoShots() {
	}

	public static void main(String[] args) {
		int code = 0;
		try {
			walk(args);
		} catch (Throwable t) {
			t.printStackTrace();
			System.out.println("The demo walk failed: " + t);
			code = 1;
		}
		if (!ScreenShots.WRONG_SIZE.isEmpty()) {
			System.out.println("Shots at the wrong size: " + ScreenShots.WRONG_SIZE);
			code = 1;
		}
		System.exit(code);
	}

	static void walk(String[] args) throws Exception {
		Path out = Path.of(args.length > 0 ? args[0] : "target/demo-shots");
		String mode = args.length > 1 ? args[1] : "light";
		ScreenShots.filter = args.length > 2 ? args[2] : "";
		Files.createDirectories(out);
		Path scratch = Files.createTempDirectory("tau-demo-");
		int port;
		try (ServerSocket s = new ServerSocket(0)) {
			port = s.getLocalPort();
		}
		Path config = scratch.resolve("config.json");
		Files.writeString(config, """
			{
				"theme": "%s",
				"venue": { "name": "Tau", "port": %d },
				"chat": { "llmOperation": "%s" }
			}
			""".formatted(mode, port, ScriptedModel.OPERATION));
		System.out.println("Scratch data directory: " + scratch + " · seed " + SEED);

		Tau.main(new String[] { config.toString() });
		MainWindow window = ScreenShots.waitFor(() -> ScreenShots.frame(MainWindow.class), 30_000);
		Screens screens = new Screens(window);
		char[] pass = "scratch-only-passphrase".toCharArray();
		OnboardingWizard.Setup setup = new OnboardingWizard.Setup(pass, "11".repeat(32), "Sam");
		Tau app = screens.app();
		SwingUtilities.invokeAndWait(() -> app.onOnboardingComplete(setup));
		ScreenShots.waitFor(() -> screens.chatReady() ? Boolean.TRUE : null, 120_000);
		Thread.sleep(1500);

		Seeded seeded = seed(window, screens, app);

		Map<String, Shot> shots = shots(window, screens, seeded);
		for (Dimension size : ScreenShots.SIZES) {
			if (size.width < 1040) continue;
			screens.resize(size);
			for (Map.Entry<String, Shot> e : shots.entrySet()) {
				e.getValue().show();
				Thread.sleep(600);
				guard(window, e.getKey());
				ScreenShots.shoot(window, out, mode, "demo-" + e.getKey(), size);
			}
		}
		if ("light".equals(mode) && ScreenShots.filter.isEmpty()) site(window, screens, out, seeded, shots);
		if (ScreenShots.filter.isEmpty() || "orbit-hero".startsWith(ScreenShots.filter) || ScreenShots.filter.startsWith("orbit-hero")) {
			stills(window, out, mode);
		}
		System.out.println("Demo shots written to " + out.toAbsolutePath());
	}

	/** What the seed made that the shots need. */
	record Seeded(String refusal) {
	}

	/** Seeds the Home through the venue's own operations, before any shot, so every screen agrees. */
	static Seeded seed(MainWindow window, Screens screens, Tau app) throws Exception {
		tau.EmbeddedVenue v = app.venue();
		Engine engine = v.engine();
		engine.registerAdapter(new ScriptedModel());
		String me = app.actingPrincipal();
		AString meS = Strings.create(me);
		String tauId = (String) Screens.field(window, "currentAgentId");

		// scout, another agent of yours, on the same scripted model.
		new ChatSession(v.clientAs(me), new AppConfig.Chat(ScriptedModel.HELPER, AppConfig.DEFAULT_OPERATION,
			ScriptedModel.OPERATION, ScriptedModel.HELPER_PROMPT), "Sam", true).named("Scout").ensureAgent();

		// Two connected tools with neutral names: writer posts in rooms, notes-sync only reads.
		tau.Tokens tokens = new tau.Tokens(engine, meS);
		String writerKey = tokens.create("writer", TokenPreset.COLLABORATE.scope("launch-week")).bearer();
		String notesKey = tokens.create("notes-sync", TokenPreset.READ_ONLY.scope(tauId)).bearer();
		var lookup = ((covia.adapter.token.TokenAdapter) engine.getAdapter(covia.adapter.token.TokenAdapter.NAME)).tokens();
		RequestContext writer = engine.tokenContext(lookup.lookup(writerKey));
		RequestContext notes = engine.tokenContext(lookup.lookup(notesKey));
		RequestContext self = RequestContext.of(meS);
		RequestContext tau = engine.context(meS, covia.grid.Principals.agentDID(meS, Strings.create(tauId)));
		RequestContext scout = engine.context(meS, covia.grid.Principals.agentDID(meS, Strings.create(ScriptedModel.HELPER)));

		// The first chat: Tau asks scout and passes on its plan.
		screens.sendMessage(ScriptedModel.ASK);
		ScreenShots.waitFor(() -> textShowing(window, "I asked Scout") ? Boolean.TRUE : null, 60_000);

		// A room where you, Tau, scout and writer work on the week.
		new tau.rooms.Rooms(engine, me).create("launch-week", "Getting next week's release out", false, false, null, null);
		post(engine, self, "launch-week", "Release notes are due Wednesday. Scout, can you keep an eye on the order?");
		post(engine, scout, "launch-week", "Yes. Pull request reviews first, then the notes, then the demo run-through.");
		post(engine, writer, "launch-week", "I have a first draft of the notes' introduction. Shall I post it here?");
		post(engine, self, "launch-week", "Please do.");
		post(engine, writer, "launch-week", "Here it is: this build makes rooms easier to follow and the Inbox quicker "
			+ "to answer.");
		post(engine, tau, "launch-week", "Thanks, writer. I'll add it to the notes draft when Sam has read it.");

		// notes-sync, which may only read, tries a write: the venue refuses it and names the missing permission.
		String refusal = null;
		try {
			engine.jobs().invokeInternal("v/ops/covia/write", Maps.of("path", "w/notes/draft", "value", "Draft notes"),
				notes).get(20, TimeUnit.SECONDS);
		} catch (Exception e) {
			refusal = root(e);
		}
		System.out.println("  notes-sync's write: " + (refusal == null ? "NOT refused" : refusal));
		if (refusal == null) throw new IllegalStateException("a Read only token's write was not refused");

		// Three requests your agents really ask, left open for you.
		ask(engine, scout, "Where should the release notes go?", "The draft is ready to save.", Maps.of("id", "folder",
			"type", "choice", "prompt", "Which folder should the release notes go in?", "required", true, "options",
			Vectors.of(Maps.of("id", "releases", "label", "Projects/releases"), Maps.of("id", "notes", "label",
				"Projects/notes"))));
		ask(engine, scout, "Which pull request first?", "Both are ready for review.", Maps.of("id", "first", "type",
			"choice", "prompt", "Which pull request should I summarise first?", "required", true, "options",
			Vectors.of(Maps.of("id", "rooms", "label", "Room list tidy-up"), Maps.of("id", "inbox", "label",
				"Inbox keyboard shortcuts"))));
		ask(engine, tau, "Anything for Thursday's demo?", "I'm putting the demo outline together.", Maps.of("id",
			"outline", "type", "text", "prompt", "Anything you want in Thursday's demo outline?", "required", false));
		Thread.sleep(3000);
		SwingUtilities.invokeAndWait(app::refreshAgents);
		Thread.sleep(2000);
		return new Seeded(refusal);
	}

	/** The screens to shoot, in order, each brought on screen by its runnable. */
	static Map<String, Shot> shots(MainWindow window, Screens screens, Seeded seeded) throws Exception {
		Map<String, Shot> shots = new LinkedHashMap<>();
		shots.put("home", () -> {
			screens.home();
			yourModel(window);
			dropRefusal(window);
			toolSteps(window, false);
		});
		// The plan chat with its tool steps opened, the route to Scout drawn; closed again by the next home shot.
		shots.put("home-steps", () -> {
			screens.home();
			yourModel(window);
			dropRefusal(window);
			toolSteps(window, true);
		});
		shots.put("room", () -> screens.room("launch-week"));
		shots.put("inbox", screens::inbox);
		shots.put("agents", () -> ScreenShots.onEdtGo(window, "AGENTS"));
		shots.put("jobs", () -> ScreenShots.onEdtGo(window, "JOBS"));
		shots.put("record", () -> recordHour(window, false));
		// The Record with this hour chosen on its strip: the table shows only that hour's rows.
		shots.put("record-hour", () -> recordHour(window, true));
		shots.put("peers", () -> {
			ScreenShots.onEdtGo(window, "PEERS");
			hideExamples(window);
		});
		shots.put("settings-models", () -> models(window, screens));
		shots.put("connect", () -> connectForm(window, screens));
		shots.put("access", () -> access(window, screens));
		shots.put("refused", () -> refused(window, screens, seeded.refusal()));
		// Each visual closed and open (filter "fold"): Jobs, Access and the Record, then a chat with two turns'
		// tool lines, the newest opened on its route and the earlier closed. Asked for by name only, since the chat's
		// second turn would show in every later Home shot.
		if (ScreenShots.filter.startsWith("fold")) {
			for (boolean open : new boolean[] { false, true }) {
				String how = open ? "open" : "closed";
				shots.put("fold-jobs-" + how, () -> jobsFold(window, open));
				shots.put("fold-access-" + how, () -> accessFold(window, screens, open));
				shots.put("fold-record-" + how, () -> recordFold(window, open));
			}
			shots.put("fold-chat-routes", () -> chatRoutes(window, screens));
		}
		// A question job's detail (filter "job-detail-hitl"): it leaves Jobs on a detail, which other shots must not show.
		if ("job-detail-hitl".equals(ScreenShots.filter)) shots.put("job-detail-hitl", () -> hitlDetail(window));
		// The chat's agents row closed and open (filter "agents-fold"), on the seed's plan chat.
		if (ScreenShots.filter.startsWith("agents-fold")) {
			for (boolean open : new boolean[] { false, true }) {
				shots.put("agents-fold-chat-" + (open ? "open" : "closed"), () -> chatAgents(window, screens, open));
			}
		}
		// Asked for by name only (filter "agent-detail"): it leaves the inspector open, which the other shots must not show.
		if ("agent-detail".equals(ScreenShots.filter)) {
			shots.put("agent-detail", () -> {
				dropRefusal(window);
				screens.inspect("AGENT");
				agentModel(window);
			});
		}
		return shots;
	}

	interface Shot {
		void show() throws Exception;
	}

	// ---- the site's slots ----

	/** Cuts the site's slots from 1440 px light shots, each at its exact size. */
	static void site(MainWindow window, Screens screens, Path out, Seeded seeded, Map<String, Shot> shots) throws Exception {
		Path dir = out.resolve("site");
		Files.createDirectories(dir);
		screens.resize(SITE_SIZE);
		whole(window, screens, dir, shots.get("home"), HOME, "home");
		whole(window, screens, dir, shots.get("room"), ROOMS, "room");
		whole(window, screens, dir, shots.get("settings-models"), MODELS, "settings-models");
		whole(window, screens, dir, shots.get("peers"), PEERS, "peers");

		// The refusal row is wider than the main column beside the docked Inbox at 1440: laid out wider, it reads on
		// one line. The row is a card as wide as the column, so the slot holds its left end and may cut its
		// right: look at the picture when it is next made, and size the slot to the card if it reads badly.
		paintSize = new Dimension(1920, 1080);
		screens.resize(paintSize);
		shots.get("refused").show();
		ScreenShots.fit(window, paintSize);
		cut(window, dir, REFUSED, named(window, "problem"), 16, 10);
		paintSize = SITE_SIZE;
		screens.resize(SITE_SIZE);
		shots.get("record").show();
		cut(window, dir, RECORD, table(window, tau.ui.record.RecordScreen.class), 0, 8);
		// The Agent view, cut to end above its Model row: the scripted model's path is the harness's own.
		screens.inspect("AGENT");
		agentModel(window);
		cut(window, dir, AGENT, inspectorHeader(window), 0, 0);
		shots.get("connect").show();
		// End just above Named tokens, so no key row (even masked) shows.
		JComponent section = connectSection(window), named = labelled(window, "Named tokens");
		if (section == null || named == null) throw new IllegalStateException("nothing to anchor " + CONNECT.file() + " on");
		Rectangle a = SwingUtilities.convertRectangle(section.getParent(), section.getBounds(), window.getRootPane());
		Rectangle n = SwingUtilities.convertRectangle(named.getParent(), named.getBounds(), window.getRootPane());
		cutAt(window, dir, CONNECT, a.x - 16, (int) Math.floor(n.y + 2 - CONNECT.h() / scale(window)));
	}

	private static void whole(MainWindow window, Screens screens, Path dir, Shot shot, Slot slot, String name) throws Exception {
		shot.show();
		Thread.sleep(600);
		guard(window, name);
		BufferedImage img = paint(window);
		write(dir, slot, img);
	}

	/** Paints the window at the screen's scale and cuts {@code slot} from it, anchored at {@code anchor}'s top-left. */
	private static void cut(MainWindow window, Path dir, Slot slot, JComponent anchor, int padX, int padY) throws Exception {
		if (anchor == null) throw new IllegalStateException("nothing to anchor " + slot.file() + " on");
		Rectangle r = SwingUtilities.convertRectangle(anchor.getParent(), anchor.getBounds(), window.getRootPane());
		cutAt(window, dir, slot, r.x - padX, r.y - padY);
	}

	/** Cuts {@code slot} with its top-left at ({@code x}, {@code y}) in the window's points, checking only what it shows. */
	private static void cutAt(MainWindow window, Path dir, Slot slot, int x0, int y0) throws Exception {
		BufferedImage img = paint(window);
		double s = scale(window);
		int x = Math.max(0, Math.min((int) Math.round(x0 * s), img.getWidth() - slot.w()));
		int y = Math.max(0, Math.min((int) Math.round(y0 * s), img.getHeight() - slot.h()));
		guard(window, slot.file(), new Rectangle((int) (x / s), (int) (y / s), (int) Math.ceil(slot.w() / s),
			(int) Math.ceil(slot.h() / s)));
		write(dir, slot, img.getSubimage(x, y, slot.w(), slot.h()));
	}

	private static void write(Path dir, Slot slot, BufferedImage img) throws Exception {
		if (img.getWidth() != slot.w() || img.getHeight() != slot.h()) {
			throw new IllegalStateException(slot.file() + " came out " + img.getWidth() + "x" + img.getHeight() + ", not "
				+ slot.w() + "x" + slot.h());
		}
		Path f = dir.resolve(slot.file());
		ImageIO.write(img, "png", f.toFile());
		System.out.println("  " + f);
	}

	private static double scale(MainWindow window) {
		return window.getGraphicsConfiguration().getDefaultTransform().getScaleX();
	}

	/** The window size the site's slots are laid out at: 1440 by 900, 2880 by 1736 of content at 2x. */
	static final Dimension SITE_SIZE = new Dimension(1440, 900);
	/** The size a cut is laid out at: the site size, or wider for a row the slot shows on one line. */
	static Dimension paintSize = SITE_SIZE;

	private static BufferedImage paint(MainWindow window) throws Exception {
		ScreenShots.fit(window, paintSize);
		java.util.concurrent.atomic.AtomicReference<BufferedImage> img = new java.util.concurrent.atomic.AtomicReference<>();
		SwingUtilities.invokeAndWait(() -> {
			JComponent root = window.getRootPane();
			root.validate();
			double s = scale(window);
			BufferedImage b = new BufferedImage((int) Math.ceil(root.getWidth() * s), (int) Math.ceil(root.getHeight() * s),
				BufferedImage.TYPE_INT_RGB);
			java.awt.Graphics2D g = b.createGraphics();
			g.scale(s, s);
			root.printAll(g);
			g.dispose();
			img.set(b);
		});
		return img.get();
	}

	// ---- screen set-ups ----

	/** The model chip reads "Your model": the scripted model is the harness's stand-in, never named. */
	static void yourModel(MainWindow window) throws Exception {
		tau.ui.chat.ChatPanel chat = (tau.ui.chat.ChatPanel) Screens.field(window, "chatPanel");
		Runnable click = (Runnable) Screens.field(chat, "onModelChip");
		Screens.onEdt(() -> {
			chat.setModel("Your model", null, click);
			return null;
		});
	}

	/**
	 * The Agent page's Model row reads "Your model", as the chat's chip does:
	 * the scripted test model's path is not something a user would see.
	 */
	static void agentModel(MainWindow window) throws Exception {
		Screens.onEdt(() -> {
			for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
				if (!(c instanceof JTextComponent tc) || !c.isShowing()) continue;
				javax.swing.text.Document d = tc.getDocument();
				String t = d.getText(0, d.getLength());
				int at = t.indexOf(ScriptedModel.OPERATION);
				if (at < 0) continue;
				javax.swing.text.AttributeSet style = (d instanceof javax.swing.text.StyledDocument sd)
					? sd.getCharacterElement(at).getAttributes() : null;
				d.remove(at, ScriptedModel.OPERATION.length());
				d.insertString(at, "Your model", style);
			}
			return null;
		});
		Thread.sleep(300);
	}

	/** Unticks Peers' own "Show examples", so only your Home shows. */
	static void hideExamples(MainWindow window) throws Exception {
		Screens.onEdt(() -> {
			for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
				if (c instanceof javax.swing.JCheckBox b && "Show examples".equals(b.getText()) && b.isShowing()
					&& b.isSelected()) b.doClick();
			}
			return null;
		});
		Thread.sleep(800);
	}

	/**
	 * Settings › Models with a hosted provider chosen and a placeholder in the
	 * key field, which shows only as dots. Nothing is saved and Test is never
	 * pressed, so the placeholder goes nowhere.
	 */
	static void models(MainWindow window, Screens screens) throws Exception {
		screens.settings("MODEL");
		Thread.sleep(800);
		tau.ui.settings.ModelPanel panel = Screens.find(window, tau.ui.settings.ModelPanel.class);
		if (panel == null) throw new IllegalStateException("no Models panel");
		javax.swing.JPasswordField key = (javax.swing.JPasswordField) Screens.field(panel, "keyField");
		Screens.onEdt(() -> {
			panel.preselect("v/models/anthropic/claude-sonnet-5-5");
			key.setText("placeholder-not-a-key-000");
			return null;
		});
	}

	/** Settings › Access › Connect a tool, filled in: the tool, Read only, 30 days. No token is made. */
	static void connectForm(MainWindow window, Screens screens) throws Exception {
		screens.settings("ACCESS");
		Thread.sleep(800);
		tau.ui.settings.AccessPanel panel = Screens.find(window, tau.ui.settings.AccessPanel.class);
		@SuppressWarnings("unchecked")
		javax.swing.JComboBox<TokenPreset> preset = (javax.swing.JComboBox<TokenPreset>) Screens.field(panel, "connectPreset");
		javax.swing.JComboBox<?> expiry = (javax.swing.JComboBox<?>) Screens.field(panel, "connectExpiry");
		java.lang.reflect.Method choose = panel.getClass().getDeclaredMethod("chooseClient", tau.ConnectTool.Client.class);
		choose.setAccessible(true);
		Screens.onEdt(() -> {
			choose.invoke(panel, tau.ConnectTool.Client.CLAUDE_CODE);
			preset.setSelectedItem(TokenPreset.READ_ONLY);
			for (int i = 0; i < expiry.getItemCount(); i++) {
				if (String.valueOf(expiry.getItemAt(i)).startsWith("30 days")) expiry.setSelectedIndex(i);
			}
			for (java.awt.Component c : Screens.allComponents(panel)) {
				if (c instanceof javax.swing.JScrollPane sp && sp.getParent() == panel) sp.getVerticalScrollBar().setValue(0);
			}
			return null;
		});
		Thread.sleep(400);
	}

	/** Vault → Access scrolled to the named tokens, the reach map above their list. */
	static void access(MainWindow window, Screens screens) throws Exception {
		screens.settings("ACCESS");
		Thread.sleep(1200);
		tau.ui.settings.AccessPanel panel = Screens.find(window, tau.ui.settings.AccessPanel.class);
		Screens.onEdt(() -> {
			tau.ui.orbit.ReachMap map = Screens.find(window, tau.ui.orbit.ReachMap.class);
			if (map != null && map.getParent() instanceof javax.swing.JComponent parent) {
				java.awt.Rectangle r = javax.swing.SwingUtilities.convertRectangle(map.getParent(), map.getBounds(), parent);
				r.y -= 60;
				r.height += 260;
				parent.scrollRectToVisible(r);
			}
			return null;
		});
		Thread.sleep(400);
	}

	/** Home with notes-sync's real refusal shown as the chat shows a refusal: the calm badge naming the permission. */
	static void refused(MainWindow window, Screens screens, String refusal) throws Exception {
		screens.home();
		yourModel(window);
		tau.ui.chat.ChatPanel chat = (tau.ui.chat.ChatPanel) Screens.field(window, "chatPanel");
		if (named(window, "problem") == null) Screens.onEdt(() -> {
			chat.appendProblem(tau.ui.Problems.classify(refusal));
			return null;
		});
		Thread.sleep(800);
	}

	/**
	 * Takes the refusal row that {@link #refused} added back out of the Home
	 * chat, so the Home shots show only what happened in that chat.
	 */
	/** Opens, or closes, every "Used N tools · Show steps" line in the chat. */
	static void toolSteps(MainWindow window, boolean open) throws Exception {
		Screens.onEdt(() -> {
			for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
				if (!c.getClass().getName().equals("tau.ui.chat.ExpandableActivity") || !c.isShowing()) continue;
				java.awt.Component first = ((java.awt.Container) c).getComponent(0);
				if (first instanceof tau.ui.components.Reveal r) r.setOpen(open);
			}
			window.getRootPane().revalidate();
			return null;
		});
		Thread.sleep(600);
	}

	static void dropRefusal(MainWindow window) throws Exception {
		Screens.onEdt(() -> {
			JComponent box = named(window, "problem");
			if (box != null && box.getParent() instanceof JComponent row && row.getParent() instanceof JComponent column) {
				column.remove(row);
				column.revalidate();
				column.repaint();
			}
			return null;
		});
		Thread.sleep(300);
	}

	// ---- finding things ----

	static JComponent named(MainWindow window, String name) {
		for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
			if (name.equals(c.getName()) && c.isShowing() && c instanceof JComponent j) return j;
		}
		return null;
	}

	/**
	 * The launch hero, drawn by the orbit's own painter from the seeded Agents
	 * map, in this theme: orbit-hero-{mode}-{1200,2400}.png under site/. No
	 * hand edits.
	 */
	static void stills(MainWindow window, Path out, String mode) throws Exception {
		ScreenShots.onEdtGo(window, "AGENTS");
		Thread.sleep(800);
		tau.ui.orbit.RingMap map = Screens.find(window, tau.ui.orbit.RingMap.class);
		if (map == null) throw new IllegalStateException("no Agents map to draw the stills from");
		Path dir = out.resolve("site");
		Files.createDirectories(dir);
		tau.ui.orbit.OrbitPainter.Palette palette = "dark".equals(mode) ? tau.ui.orbit.OrbitPainter.Palette.DARK
			: tau.ui.orbit.OrbitPainter.Palette.LIGHT;
		for (int width : new int[] { 1200, 2400 }) {
			java.awt.image.BufferedImage img = tau.ui.orbit.OrbitPainter.renderHero(width, palette, map.model(), map.colours());
			javax.imageio.ImageIO.write(img, "png", dir.resolve("orbit-hero-" + mode + "-" + width + ".png").toFile());
		}
	}

	/** Opens the Record with the current hour chosen on its strip, opened for it, or with none. */
	static void recordHour(MainWindow window, boolean chosen) throws Exception {
		ScreenShots.onEdtGo(window, "RECORD");
		tau.ui.record.RecordScreen record = Screens.find(window, tau.ui.record.RecordScreen.class);
		if (record == null) return;
		int hour = java.time.LocalTime.now().getHour();
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			if (chosen) record.byHour().setOpen(true);
			record.hours().choose(chosen ? hour : -1);
		});
		Thread.sleep(300);
	}

	/** The Record with its hour strip closed or open, and no hour chosen. */
	static void recordFold(MainWindow window, boolean open) throws Exception {
		ScreenShots.onEdtGo(window, "RECORD");
		tau.ui.record.RecordScreen record = Screens.find(window, tau.ui.record.RecordScreen.class);
		if (record == null) throw new IllegalStateException("no Record to shoot");
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			record.hours().choose(-1);
			record.byHour().setOpen(open);
		});
		Thread.sleep(400);
	}

	/** Jobs with its timeline closed or open. */
	static void jobsFold(MainWindow window, boolean open) throws Exception {
		ScreenShots.onEdtGo(window, "JOBS");
		tau.ui.jobs.JobsScreen jobs = Screens.find(window, tau.ui.jobs.JobsScreen.class);
		if (jobs == null) throw new IllegalStateException("no Jobs to shoot");
		javax.swing.SwingUtilities.invokeAndWait(() -> jobs.timeline().setOpen(open));
		Thread.sleep(1200);
	}

	/** Vault → Access with its reach map closed or open, scrolled to the named tokens. */
	static void accessFold(MainWindow window, Screens screens, boolean open) throws Exception {
		screens.settings("ACCESS");
		Thread.sleep(1200);
		tau.ui.settings.AccessPanel panel = Screens.find(window, tau.ui.settings.AccessPanel.class);
		if (panel == null) throw new IllegalStateException("no Access page to shoot");
		Screens.onEdt(() -> {
			panel.reach().setOpen(open);
			return null;
		});
		Thread.sleep(400);
		Screens.onEdt(() -> {
			javax.swing.JComponent row = panel.reach();
			if (row.getParent() instanceof javax.swing.JComponent parent && parent.getParent() instanceof javax.swing.JComponent card) {
				java.awt.Rectangle r = javax.swing.SwingUtilities.convertRectangle(parent.getParent(), parent.getBounds(), card);
				r.y -= 60;
				r.height += 200;
				card.scrollRectToVisible(r);
			}
			return null;
		});
		Thread.sleep(400);
	}

	/**
	 * Home with two turns that used a tool: the line whose steps hold the
	 * route to Scout opened, the other closed. The second turn is asked once.
	 */
	static void chatRoutes(MainWindow window, Screens screens) throws Exception {
		screens.home();
		yourModel(window);
		dropRefusal(window);
		if (lines(window).size() < 2) {
			screens.sendMessage(ScriptedModel.ASK);
			ScreenShots.waitFor(() -> lines(window).size() >= 2 && !lines(window).get(1).getText().startsWith("Using")
				? Boolean.TRUE : null, 60_000);
			Thread.sleep(800);
		}
		Screens.onEdt(() -> {
			List<tau.ui.components.Reveal> lines = lines(window);
			boolean opened = false;
			for (tau.ui.components.Reveal line : lines) {
				boolean route = !opened && holdsRoute(line.getParent());
				line.setOpen(route);
				opened |= route;
			}
			window.getRootPane().revalidate();
			return null;
		});
		Thread.sleep(800);
	}

	/** Jobs, opened on the detail of the oldest question the seed asked through the venue. */
	static void hitlDetail(MainWindow window) throws Exception {
		ScreenShots.onEdtGo(window, "JOBS");
		tau.ui.jobs.JobsScreen jobs = Screens.find(window, tau.ui.jobs.JobsScreen.class);
		if (jobs == null) throw new IllegalStateException("no Jobs to shoot");
		String id = ScreenShots.waitFor(() -> {
			String[] found = new String[1];
			javax.swing.SwingUtilities.invokeAndWait(() -> {
				for (java.awt.Component c : Screens.allComponents(jobs)) {
					if (!(c instanceof javax.swing.JList<?> l)) continue;
					for (int i = 0; i < l.getModel().getSize(); i++) {
						if (l.getModel().getElementAt(i) instanceof tau.JobList.Job j && "HITL Request".equals(j.name())) found[0] = j.id();
					}
				}
			});
			return found[0];
		}, 30_000);
		javax.swing.SwingUtilities.invokeAndWait(() -> jobs.open(id));
		Thread.sleep(1200);
	}

	/** Home's plan chat with the agents row closed, or opened on the strip. */
	static void chatAgents(MainWindow window, Screens screens, boolean open) throws Exception {
		screens.home();
		yourModel(window);
		dropRefusal(window);
		Screens.onEdt(() -> {
			tau.ui.chat.ChatPanel chat = Screens.find(window, tau.ui.chat.ChatPanel.class);
			chat.agents().setOpen(open);
			for (tau.ui.components.Reveal line : lines(window)) line.setOpen(false);
			window.getRootPane().revalidate();
			return null;
		});
		Thread.sleep(800);
	}

	/** Whether a tool line's steps include one that asked another agent, drawn as a route. */
	static boolean holdsRoute(java.awt.Container activity) {
		for (java.awt.Component c : Screens.allComponents(activity)) if (c instanceof tau.ui.orbit.StepRoute) return true;
		return false;
	}

	/** The chat's tool lines that are on screen, top to bottom. */
	static List<tau.ui.components.Reveal> lines(MainWindow window) {
		List<tau.ui.components.Reveal> out = new java.util.ArrayList<>();
		for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
			if (!c.getClass().getName().equals("tau.ui.chat.ExpandableActivity") || !c.isShowing()) continue;
			if (((java.awt.Container) c).getComponent(0) instanceof tau.ui.components.Reveal r) out.add(r);
		}
		return out;
	}

	/** The scroll pane holding {@code screen}'s table, header and all. */
	static JComponent table(MainWindow window, Class<?> screen) {
		Object s = Screens.find(window, screen);
		if (!(s instanceof java.awt.Container k)) return null;
		for (java.awt.Component c : Screens.allComponents(k)) {
			if (c instanceof javax.swing.JScrollPane sp && sp.getViewport().getView() instanceof javax.swing.JTable && sp.isShowing()) {
				return sp;
			}
		}
		return null;
	}

	/** The Agent view on Sessions: its header (name, fingerprint, where it lives) opens it. */
	static JComponent inspectorHeader(MainWindow window) {
		try {
			Object views = Screens.field(window, "views");
			Object slots = Screens.field(views, "slots");
			Class<?> viewType = Class.forName("tau.ui.inspect.SessionViews$View");
			@SuppressWarnings({ "unchecked", "rawtypes" })
			Object agent = ((java.util.Map) slots).get(Enum.valueOf((Class) viewType, "AGENT"));
			return (agent instanceof JComponent j && j.isShowing()) ? j : null;
		} catch (Exception e) {
			return null;
		}
	}

	/** Connect a tool's section of Settings › Access. */
	static JComponent connectSection(MainWindow window) {
		tau.ui.settings.AccessPanel panel = Screens.find(window, tau.ui.settings.AccessPanel.class);
		if (panel == null) return null;
		try {
			JComponent client = (JComponent) Screens.field(panel, "client");
			return (JComponent) client.getParent();
		} catch (Exception e) {
			return panel;
		}
	}

	/** The showing label whose whole text is {@code text}. */
	static JComponent labelled(MainWindow window, String text) {
		for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
			if (!c.isShowing()) continue;
			String t = (c instanceof javax.swing.JLabel l) ? l.getText() : (c instanceof JTextComponent tc) ? tc.getText() : null;
			if (t != null && t.strip().equals(text) && c instanceof JComponent j) return j;
		}
		return null;
	}

	static boolean textShowing(MainWindow window, String text) {
		for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
			if (!c.isShowing()) continue;
			String t = (c instanceof javax.swing.JLabel l) ? l.getText() : (c instanceof JTextComponent tc) ? tc.getText() : null;
			if (t != null && t.contains(text)) return true;
		}
		return false;
	}

	/** Fails the walk when anything in {@link #NEVER} shows, or Verify signatures is enabled. */
	static void guard(MainWindow window, String shot) throws Exception {
		guard(window, shot, null);
	}

	/** As {@link #guard(MainWindow, String)}, checking only what lies inside {@code clip} (window points) when given. */
	static void guard(MainWindow window, String shot, Rectangle clip) throws Exception {
		List<String> hits = new ArrayList<>();
		Screens.onEdt(() -> {
			for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
				if (!c.isShowing()) continue;
				if (clip != null && !clip.intersects(SwingUtilities.convertRectangle(c.getParent(), c.getBounds(),
					window.getRootPane()))) continue;
				List<String> texts = new ArrayList<>();
				if (c instanceof javax.swing.JLabel l && l.getText() != null) texts.add(l.getText());
				if (c instanceof javax.swing.AbstractButton b && b.getText() != null) {
					texts.add(b.getText());
					if (b.getText().contains("Verify") && b.isEnabled()) hits.add("an enabled " + b.getText());
				}
				if (c instanceof JTextComponent tc && !(c instanceof javax.swing.JPasswordField)) texts.add(clip == null ? tc.getText()
					: visibleText(tc, SwingUtilities.convertRectangle(window.getRootPane(), clip, tc)));
				if (c instanceof javax.swing.JTable t) {
					for (int r = 0; r < t.getRowCount(); r++) {
						for (int k = 0; k < t.getColumnCount(); k++) texts.add(String.valueOf(t.getValueAt(r, k)));
					}
				}
				for (String t : texts) for (String n : NEVER) if (t != null && t.contains(n)) hits.add("\"" + n + "\" in " + clip(t));
			}
			return null;
		});
		if (!hits.isEmpty()) throw new IllegalStateException("shot " + shot + " shows what it must not: " + hits);
	}

	/** The part of {@code tc}'s text laid out inside {@code r} (its own coordinates). */
	private static String visibleText(JTextComponent tc, Rectangle r) {
		Rectangle in = r.intersection(new Rectangle(0, 0, tc.getWidth(), tc.getHeight()));
		if (in.isEmpty()) return "";
		int from = tc.viewToModel2D(new java.awt.Point(0, in.y));
		int to = tc.viewToModel2D(new java.awt.Point(tc.getWidth(), in.y + in.height - 1));
		try {
			return tc.getDocument().getText(Math.max(0, from), Math.max(0, to - from));
		} catch (javax.swing.text.BadLocationException e) {
			return tc.getText();
		}
	}

	private static String clip(String t) {
		String one = t.replaceAll("\\s+", " ");
		return one.length() > 120 ? one.substring(0, 120) + "…" : one;
	}

	private static void post(Engine engine, RequestContext ctx, String room, String text) throws Exception {
		engine.jobs().invokeInternal("v/ops/room/post", Maps.of("room", room, "text", text), ctx).get(20, TimeUnit.SECONDS);
	}

	/** A request to you from {@code ctx}, left open: its job waits for your answer, so it is not awaited. */
	private static void ask(Engine engine, RequestContext ctx, String title, String description, ACell ask) {
		engine.jobs().invokeInternal("v/ops/hitl/request", Maps.of("title", title, "description", description, "asks",
			Vectors.of(ask)), ctx);
	}

	private static String root(Throwable t) {
		while (t.getCause() != null && t.getCause() != t) t = t.getCause();
		return String.valueOf(t.getMessage());
	}
}
