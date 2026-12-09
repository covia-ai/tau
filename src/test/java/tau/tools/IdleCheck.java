package tau.tools;

import java.lang.management.ManagementFactory;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.swing.SwingUtilities;

import tau.Tau;
import tau.tools.ScreenShots.Screens;
import tau.ui.MainWindow;
import tau.ui.onboarding.OnboardingWizard;

/**
 * Idle cost with the window hidden: seeds the demo Home (so the orbit strip,
 * the room strip, the route line and the ring map all have nodes to draw),
 * shows each of those screens once, then Jobs with its lanes, hides the window, and then samples the
 * process's CPU time for {@code seconds} (default 60). Test-only. Prints the
 * average share of one core, then does the same with the window minimised,
 * and fails when any orbit drawing is still fading, or the orbit clock still
 * runs, in either.
 *
 * <p>Run: {@code IdleCheck [seconds]}.
 */
public final class IdleCheck {

	private IdleCheck() {
	}

	public static void main(String[] args) {
		int code = 0;
		try {
			run(args.length > 0 ? Integer.parseInt(args[0]) : 60);
		} catch (Throwable t) {
			t.printStackTrace();
			System.out.println("The idle check failed: " + t);
			code = 1;
		}
		System.exit(code);
	}

	static void run(int seconds) throws Exception {
		Path scratch = Files.createTempDirectory("tau-idle-");
		int port;
		try (ServerSocket s = new ServerSocket(0)) {
			port = s.getLocalPort();
		}
		Path config = scratch.resolve("config.json");
		Files.writeString(config, """
			{ "theme": "dark", "venue": { "name": "Tau", "port": %d }, "chat": { "llmOperation": "%s" } }
			""".formatted(port, ScriptedModel.OPERATION));
		Tau.main(new String[] { config.toString() });
		MainWindow window = ScreenShots.waitFor(() -> ScreenShots.frame(MainWindow.class), 30_000);
		Screens screens = new Screens(window);
		OnboardingWizard.Setup setup = new OnboardingWizard.Setup("scratch-only-passphrase".toCharArray(), "11".repeat(32),
			"Sam");
		Tau app = screens.app();
		SwingUtilities.invokeAndWait(() -> app.onOnboardingComplete(setup));
		ScreenShots.waitFor(() -> screens.chatReady() ? Boolean.TRUE : null, 120_000);
		Thread.sleep(1500);
		DemoShots.seed(window, screens, app);
		screens.home();
		Thread.sleep(800);
		screens.room("launch-week");
		Thread.sleep(800);
		screens.inbox();
		Thread.sleep(800);
		ScreenShots.onEdtGo(window, "AGENTS");
		Thread.sleep(800);
		screens.home();
		Thread.sleep(800);
		// Last, Jobs with its timeline open: the window hides with the lanes on screen.
		ScreenShots.onEdtGo(window, "JOBS");
		tau.ui.jobs.JobsScreen jobs = Screens.find(window, tau.ui.jobs.JobsScreen.class);
		SwingUtilities.invokeAndWait(() -> jobs.timeline().setOpen(true));
		Thread.sleep(1500);

		SwingUtilities.invokeAndWait(() -> window.setVisible(false));
		Thread.sleep(5000); // let start-up work and the last repaint settle
		stillCheck(window, "hidden");
		sample("window hidden", seconds);

		SwingUtilities.invokeAndWait(() -> {
			window.setVisible(true);
			window.setExtendedState(java.awt.Frame.ICONIFIED);
		});
		Thread.sleep(5000);
		stillCheck(window, "minimised");
		sample("window minimised", seconds);
		System.out.println("IDLE no orbit drawing fading and no orbit clock running: true");
	}

	/** Fails when an orbit drawing is still fading in, or the orbit clock still runs, with the window {@code how}. */
	static void stillCheck(MainWindow window, String how) throws Exception {
		java.util.List<String> fading = new java.util.ArrayList<>();
		Screens.onEdt(() -> {
			for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
				for (String type : new String[] { "tau.ui.orbit.OrbitStrip", "tau.ui.orbit.RingMap", "tau.ui.orbit.JobLanes" }) {
					if (!c.getClass().getName().equals(type)) continue;
					java.lang.reflect.Method f = c.getClass().getDeclaredMethod("fading");
					f.setAccessible(true);
					if ((boolean) f.invoke(c)) fading.add(type);
				}
			}
			if (tau.ui.orbit.OrbitClock.anyRunning()) fading.add("tau.ui.orbit.OrbitClock");
			return null;
		});
		if (!fading.isEmpty()) throw new IllegalStateException("still moving with the window " + how + ": " + fading);
	}

	/** Samples the process's CPU for {@code seconds} and prints it, with the busiest threads. */
	static void sample(String label, int seconds) throws Exception {
		com.sun.management.OperatingSystemMXBean os = (com.sun.management.OperatingSystemMXBean) ManagementFactory
			.getOperatingSystemMXBean();
		java.lang.management.ThreadMXBean threads = ManagementFactory.getThreadMXBean();
		java.util.Map<Long, Long> before = new java.util.HashMap<>();
		for (long id : threads.getAllThreadIds()) before.put(id, threads.getThreadCpuTime(id));
		long cpu0 = os.getProcessCpuTime(), t0 = System.nanoTime();
		Thread.sleep(seconds * 1000L);
		long cpu = os.getProcessCpuTime() - cpu0, wall = System.nanoTime() - t0;
		System.out.printf(java.util.Locale.ROOT, "IDLE %s %d s: %.2f%% of one core (%.0f ms CPU)%n", label, seconds,
			100.0 * cpu / wall, cpu / 1e6);
		java.util.List<long[]> used = new java.util.ArrayList<>();
		long ui = 0;
		for (long id : threads.getAllThreadIds()) {
			long now = threads.getThreadCpuTime(id);
			if (now < 0) continue;
			long d = now - before.getOrDefault(id, 0L);
			java.lang.management.ThreadInfo info = threads.getThreadInfo(id);
			if (info == null) continue;
			String name = info.getThreadName();
			if (name.startsWith("AWT-EventQueue") || name.startsWith("TimerQueue") || name.startsWith("Java2D")) ui += d;
			used.add(new long[] { id, d });
		}
		used.sort((a, b) -> Long.compare(b[1], a[1]));
		System.out.printf(java.util.Locale.ROOT, "IDLE   UI threads (event, timer, Java2D): %.0f ms CPU%n", ui / 1e6);
		for (int i = 0; i < Math.min(8, used.size()); i++) {
			java.lang.management.ThreadInfo info = threads.getThreadInfo(used.get(i)[0]);
			System.out.printf(java.util.Locale.ROOT, "IDLE   %6.0f ms  %s%n", used.get(i)[1] / 1e6,
				info == null ? "?" : info.getThreadName());
		}
	}
}
