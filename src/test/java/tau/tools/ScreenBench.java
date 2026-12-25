package tau.tools;

import java.awt.AWTEvent;
import java.awt.EventQueue;
import java.awt.Toolkit;
import java.lang.management.ManagementFactory;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.grid.Venue;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.AppConfig;
import tau.Tau;
import tau.chat.ChatSession;
import tau.tools.ScreenShots.Screens;
import tau.ui.MainWindow;
import tau.ui.shell.Destination;

/**
 * How long Tau takes to start and to show its screens, on a store with a lot in
 * it. A developer tool, not a test: it puts a window on the desktop while it
 * runs. It uses only the folder it is given, never {@code ~/.tau}, and the
 * offline echo model.
 *
 * <pre>
 * ScreenBench seed &lt;folder&gt; &lt;scale&gt;   makes an install; scale 0 is empty, 1 small, 10 a heavy user's
 * ScreenBench start &lt;folder&gt;          starts Tau on it and prints how long that took
 * ScreenBench run &lt;folder&gt; [rounds]   the same, then opens each screen that many times
 * </pre>
 *
 * <p>For each screen it prints how long until the event thread has nothing
 * left to do ({@code ready}), the longest the event thread was held by one
 * event ({@code held}), and all it did ({@code busy}). With
 * {@code -Dtau.bench.stacks=file} it also writes there where the event
 * thread was while an event held it, one folded stack to a line. Then it prints
 * what each screen costs at rest, and while a chat goes on elsewhere. Compare
 * runs made on the same machine only.
 */
public final class ScreenBench {

	private static final String PASS = "scratch-only-passphrase";
	private static final long QUIET_MILLIS = 400;

	private ScreenBench() {
	}

	public static void main(String[] args) {
		int code = 0;
		try {
			Path home = Path.of(args[1]).toAbsolutePath().normalize();
			Path real = AppConfig.HOME.toAbsolutePath().normalize();
			if (home.equals(real) || Files.exists(home) && Files.exists(real) && Files.isSameFile(home, real)) {
				throw new IllegalArgumentException("not on a real install");
			}
			if (args[0].equals("seed")) seed(home, Integer.parseInt(args[2]));
			else run(home, args[0].equals("start") ? 0 : args.length > 2 ? Integer.parseInt(args[2]) : 3);
		} catch (Throwable t) {
			t.printStackTrace();
			code = 1;
		}
		System.exit(code); // closes the venue through Tau's own shutdown hook
	}

	// ---- seeding ----

	private static void seed(Path home, int scale) throws Exception {
		if (Files.exists(home.resolve("config.json"))) throw new IllegalArgumentException(home + " already holds an install");
		Files.createDirectories(home);
		int port;
		try (ServerSocket s = new ServerSocket(0)) {
			port = s.getLocalPort();
		}
		Path config = home.resolve("config.json");
		Files.writeString(config, """
			{ "theme": "dark", "venue": { "name": "Tau", "port": %d }, "chat": { "llmOperation": "v/test/ops/llm" } }
			""".formatted(port));
		Tau.main(new String[] { config.toString() });
		MainWindow window = ScreenShots.waitFor(() -> ScreenShots.frame(MainWindow.class), 30_000);
		Screens screens = new Screens(window);
		Tau app = screens.app();
		SwingUtilities.invokeAndWait(() -> app.onOnboardingComplete(
			new tau.ui.onboarding.OnboardingWizard.Setup(PASS.toCharArray(), "11".repeat(32), "Sam")));
		ScreenShots.waitFor(() -> screens.chatReady() ? Boolean.TRUE : null, 120_000);
		app.setUnlockWithoutAsking(true);
		remember(home);
		screens.sendMessage("Hello");
		Thread.sleep(3000);
		// Off screen: the seeding is not what is measured.
		SwingUtilities.invokeAndWait(() -> window.setVisible(false));
		if (scale > 0) fill(app, scale);
		Thread.sleep(2000);
		System.out.println("Seeded " + home + " at scale " + scale);
	}

	private static void remember(Path home) throws Exception {
		tau.vault.Vault.class.getName(); // the vault is made by onboarding; only the passphrase is kept here
		Class<?> c = Class.forName("tau.RememberedPassphrase");
		var store = c.getDeclaredMethod("store", Path.class, char[].class);
		store.setAccessible(true);
		store.invoke(null, home, PASS.toCharArray());
	}

	private static void fill(Tau app, int scale) throws Exception {
		tau.EmbeddedVenue v = app.venue();
		Engine engine = v.engine();
		String me = app.actingPrincipal();
		AString meS = Strings.create(me);
		Venue client = v.clientAs(me);
		RequestContext self = RequestContext.of(meS);
		String main = app.mainAgentId();
		String reply = "A sentence of an ordinary answer, with **bold**, `code` and a [link](https://example.org). ".repeat(6)
			+ "\n\n- one thing\n- another thing\n\n```java\nint x = 1;\n```\n";
		long t0 = System.nanoTime();

		// Chats: many short, and one long.
		for (int c = 0; c < 15 * scale; c++) chat(client, main, "Chat " + c + " about topic " + c, 4, reply);
		chat(client, main, "The long chat", 40 * scale, reply);
		System.out.println("  chats " + ms(t0));

		for (int a = 0; a < 3 * scale; a++) {
			new ChatSession(client, new AppConfig.Chat("helper-" + a, AppConfig.DEFAULT_OPERATION,
				AppConfig.ECHO_LLM_OPERATION, "Help."), "Sam", true).named("Helper " + a).ensureAgent();
			if (a % 3 == 0) chat(client, "helper-" + a, "Helper chat " + a, 2, reply);
		}
		System.out.println("  agents " + ms(t0));

		// Jobs of the owner's own.
		for (int j = 0; j < 400 * scale; j++) {
			engine.jobs().invokeInternal("v/ops/covia/write", Maps.of("path", "w/notes/n" + (j % (50 * scale)),
				"value", "Note " + j + " " + reply), self).get(30, TimeUnit.SECONDS);
		}
		System.out.println("  jobs " + ms(t0));

		var tokens = new tau.Tokens(engine, meS);
		List<RequestContext> tools = new ArrayList<>();
		var lookup = ((covia.adapter.token.TokenAdapter) engine.getAdapter(covia.adapter.token.TokenAdapter.NAME)).tokens();
		for (int k = 0; k < 2 * scale; k++) {
			tools.add(engine.tokenContext(lookup.lookup(tokens.create("tool-" + k, tau.TokenPreset.COLLABORATE.scope(main)).bearer())));
		}
		for (int r = 0; r < 2 * scale; r++) {
			new tau.rooms.Rooms(engine, me).create("room-" + r, "Talk about " + r, false, false, null, null);
			for (int p = 0; p < 10 * scale; p++) {
				engine.jobs().invokeInternal("v/ops/room/post", Maps.of("room", "room-" + r, "text", "Post " + p + ". " + reply),
					p % 2 == 0 ? self : tools.get(p % tools.size())).get(20, TimeUnit.SECONDS);
			}
		}
		System.out.println("  rooms " + ms(t0));
		for (int s = 0; s < 2 * scale; s++) {
			tau.Schedule.schedule(client, "v/ops/covia/read", Maps.of("path", "w/notes/n0"), 3_600_000L * (s + 1), 3_600_000L, true);
		}
		for (int f = 0; f < 50 * scale; f++) {
			client.run("v/ops/dlfs/write", Maps.of("drive", tau.PersonalDrives.DEFAULT, "path", "file-" + f + ".md", "content", reply)).get(20, TimeUnit.SECONDS);
		}
		System.out.println("  files " + ms(t0));
		for (int h = 0; h < 2 * scale; h++) {
			engine.jobs().invokeInternal("v/ops/hitl/request", Maps.of("title", "Question " + h, "description", "Which one?",
				"asks", convex.core.data.Vectors.of(Maps.of("id", "x", "type", "text", "prompt", "Which?", "required", false))), self);
		}
	}

	private static void chat(Venue client, String agent, String topic, int turns, String reply) throws Exception {
		ChatSession s = new ChatSession(client, new AppConfig.Chat(agent, AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo."), "Sam", false);
		s.reset();
		for (int i = 0; i < turns; i++) s.send(topic + ", message " + i + ". " + reply);
	}

	private static String ms(long since) {
		return (System.nanoTime() - since) / 1_000_000 + " ms";
	}

	// ---- measuring ----

	/** The event queue Tau runs on, timing each event. */
	private static final class TimedQueue extends EventQueue {
		volatile long started; // nanoTime of the event running now, or 0
		volatile Thread thread;
		volatile long last = System.nanoTime();
		long longest, busy; // under this
		private int depth;

		@Override
		protected void dispatchEvent(AWTEvent event) {
			if (depth++ > 0) { // a dialog's own loop
				try {
					super.dispatchEvent(event);
				} finally {
					depth--;
				}
				return;
			}
			long t = System.nanoTime();
			thread = Thread.currentThread();
			started = t;
			try {
				super.dispatchEvent(event);
			} finally {
				depth--;
				started = 0;
				long took = System.nanoTime() - t;
				synchronized (this) {
					busy += took;
					longest = Math.max(longest, took);
				}
				// Animation frames and the like come round for ever: only real work puts off being ready.
				if (took > 8_000_000L) last = System.nanoTime();
			}
		}

		synchronized void clear() {
			busy = longest = 0;
			last = System.nanoTime();
		}
	}

	private static final TimedQueue QUEUE = new TimedQueue();
	/** Where the event thread was while one event held it: what was being measured and its frames, outermost first, with a count. */
	private static final Map<String, Integer> STACKS = new HashMap<>();
	private static volatile String measuring = "START";

	private static void sampler() {
		Thread t = new Thread(() -> {
			while (true) {
				try {
					Thread.sleep(2);
				} catch (InterruptedException e) {
					return;
				}
				long s = QUEUE.started;
				if (s == 0 || System.nanoTime() - s < 10_000_000L) continue;
				StringBuilder b = new StringBuilder(measuring);
				StackTraceElement[] frames = QUEUE.thread.getStackTrace();
				for (int i = frames.length - 1; i >= 0; i--) {
					String c = frames[i].getClassName();
					b.append(';').append(c.substring(c.lastIndexOf('.') + 1)).append('.').append(frames[i].getMethodName()).append(':').append(frames[i].getLineNumber());
				}
				synchronized (STACKS) {
					STACKS.merge(b.toString(), 1, Integer::sum);
				}
			}
		}, "bench-sampler");
		t.setDaemon(true);
		t.start();
	}

	private static void writeStacks(String file) throws Exception {
		List<String> lines = new ArrayList<>();
		synchronized (STACKS) {
			STACKS.forEach((stack, n) -> lines.add(stack + " " + n));
		}
		Files.write(Path.of(file), lines);
	}

	private static void run(Path home, int rounds) throws Exception {
		long jvm = ManagementFactory.getRuntimeMXBean().getStartTime();
		String stacks = System.getProperty("tau.bench.stacks");
		Toolkit.getDefaultToolkit().getSystemEventQueue().push(QUEUE);
		if (stacks != null) sampler();
		Tau.main(new String[] { home.resolve("config.json").toString() });
		System.out.printf("START first window built %d ms%n", System.currentTimeMillis() - jvm);
		MainWindow window = null;
		while (window == null) {
			window = ScreenShots.frame(MainWindow.class);
			Thread.sleep(5);
		}
		System.out.printf("START main window shown %d ms%n", System.currentTimeMillis() - jvm);
		Screens screens = new Screens(window);
		while (!screens.chatReady()) Thread.sleep(5);
		System.out.printf("START chat ready %d ms%n", System.currentTimeMillis() - jvm);
		settle();
		report("START");
		if (rounds == 0) {
			if (stacks != null) writeStacks(stacks);
			return;
		}
		MainWindow w = window;
		SwingUtilities.invokeAndWait(() -> w.setSize(1440, 900));
		settle();
		Thread.sleep(3000);
		memory();

		Map<String, Open> pages = new LinkedHashMap<>();
		for (Destination d : Destination.values()) pages.put(d.name(), () -> ScreenShots.onEdtGo(w, d.name()));
		pages.put("CHATS", screens::sessions);
		for (String p : List.of("PROFILE", "MODEL", "GENERAL", "INTEGRATIONS", "SCHEDULE", "ACCESS")) pages.put("settings " + p, () -> screens.settings(p));
		Tau app = screens.app();
		String longest = longChat(app);
		if (longest != null) {
			pages.put("long chat", () -> Screens.onEdt(() -> {
				w.openConversation(app.mainAgentId(), longest);
				return null;
			}));
		}
		for (int r = 1; r <= rounds; r++) {
			for (Map.Entry<String, Open> e : pages.entrySet()) {
				measuring = r + " " + e.getKey();
				QUEUE.clear();
				long t = System.nanoTime();
				e.getValue().open();
				long ready = settle() - t;
				report(String.format(Locale.ROOT, "OPEN %d %-22s ready %5.0f ms", r, e.getKey(), Math.max(0, ready) / 1e6));
			}
		}
		if (longest != null) {
			// A reply to a message in the long chat, which leaves it that much longer.
			pages.get("long chat").open();
			settle();
			for (int r = 1; r <= rounds; r++) {
				measuring = r + " reply";
				QUEUE.clear();
				long t = System.nanoTime();
				screens.sendMessage("And another thing, " + t);
				Thread.sleep(1000);
				long ready = settle() - t;
				report(String.format(Locale.ROOT, "REPLY %d in the long chat     ready %5.0f ms", r, ready / 1e6));
			}
		}
		memory();
		if (stacks != null) writeStacks(stacks);
		// At rest on each screen, and while a chat goes on elsewhere.
		String me = app.actingPrincipal();
		Venue client = app.venue().clientAs(me);
		int seconds = Integer.getInteger("tau.bench.rest", 5);
		for (Map.Entry<String, Open> e : pages.entrySet()) {
			e.getValue().open();
			settle();
			rest("REST  " + e.getKey(), seconds, null);
			CompletableFuture<Void> stop = new CompletableFuture<>();
			rest("CHATS " + e.getKey(), seconds, () -> {
				ChatSession s = new ChatSession(client, new AppConfig.Chat("bench", AppConfig.DEFAULT_OPERATION,
					AppConfig.ECHO_LLM_OPERATION, "Echo."), "Sam", true);
				while (!stop.isDone()) {
					s.send("tick");
					Thread.sleep(500);
				}
			});
			stop.complete(null);
			Thread.sleep(700);
		}
	}

	private interface Open {
		void open() throws Exception;
	}

	private static String longChat(Tau app) {
		ACell record = app.venue().agentRecord(app.actingPrincipal(), app.mainAgentId());
		if (record == null) return null;
		for (tau.SessionHistory.Session s : tau.SessionHistory.sessionsOf(record)) {
			if (s.title().startsWith("The long chat")) return s.sessionId();
		}
		return null;
	}

	/** Waits until the event thread has had no real work for a while, or for as long as a screen that keeps moving is given; when the last of it ended. */
	private static long settle() throws Exception {
		long end = System.nanoTime() + 5_000_000_000L;
		while (System.nanoTime() < end) {
			long s = QUEUE.started;
			if (s == 0 && System.nanoTime() - QUEUE.last > QUIET_MILLIS * 1_000_000L) break;
			Thread.sleep(5);
		}
		return QUEUE.last;
	}

	private static void report(String label) {
		synchronized (QUEUE) {
			System.out.printf(Locale.ROOT, "%s held %5.0f ms busy %5.0f ms%n", label, QUEUE.longest / 1e6, QUEUE.busy / 1e6);
		}
		QUEUE.clear();
	}

	private interface Work {
		void run() throws Exception;
	}

	/** The process's CPU by thread over {@code seconds} on the screen as it is. */
	private static void rest(String label, int seconds, Work beside) throws Exception {
		if (beside != null) Thread.ofPlatform().daemon().name("bench-chat").start(() -> {
			try {
				beside.run();
			} catch (Exception e) {
				System.err.println("chat: " + e);
			}
		});
		var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
		var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
		Map<String, Long> before = cpu(threads);
		long cpu = os.getProcessCpuTime();
		long alloc = threads.getTotalThreadAllocatedBytes();
		QUEUE.clear();
		Thread.sleep(seconds * 1000L);
		cpu = os.getProcessCpuTime() - cpu;
		alloc = threads.getTotalThreadAllocatedBytes() - alloc;
		Map<String, Long> after = cpu(threads);
		StringBuilder b = new StringBuilder();
		after.entrySet().stream().map(e -> Map.entry(e.getKey(), e.getValue() - before.getOrDefault(e.getKey(), 0L)))
			.sorted((x, y) -> Long.compare(y.getValue(), x.getValue())).limit(4)
			.forEach(e -> b.append(String.format(Locale.ROOT, "  %s %.0f", e.getKey(), e.getValue() / 1e6 / seconds)));
		System.out.printf(Locale.ROOT, "%-28s cpu %4.0f ms/s alloc %5.1f MB/s |%s%n", label, cpu / 1e6 / seconds, alloc / 1e6 / seconds, b);
		report("        event thread");
	}

	private static Map<String, Long> cpu(java.lang.management.ThreadMXBean threads) {
		Map<String, Long> out = new HashMap<>();
		for (long id : threads.getAllThreadIds()) {
			var info = threads.getThreadInfo(id);
			long t = threads.getThreadCpuTime(id);
			if (info != null && t > 0) out.merge(info.getThreadName().replaceAll("[-#0-9]+$", ""), t, Long::sum);
		}
		return out;
	}

	private static void memory() throws Exception {
		for (int i = 0; i < 3; i++) {
			System.gc();
			Thread.sleep(300);
		}
		var heap = ManagementFactory.getMemoryMXBean();
		String rss = "";
		Path status = Path.of("/proc/self/status");
		if (Files.exists(status)) for (String l : Files.readAllLines(status)) if (l.startsWith("VmRSS")) rss = l.replaceAll("\\s+", " ");
		System.out.printf(Locale.ROOT, "MEMORY heap %.0f MB, other %.0f MB, %s%n", heap.getHeapMemoryUsage().getUsed() / 1e6,
			heap.getNonHeapMemoryUsage().getUsed() / 1e6, rss);
	}
}
