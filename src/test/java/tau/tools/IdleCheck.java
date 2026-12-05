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
 * shows each of those screens once, hides the window, and then samples the
 * process's CPU time for {@code seconds} (default 60). Test-only. Prints the
 * average share of one core, and fails when any orbit drawing is still
 * fading once the window is hidden.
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

		SwingUtilities.invokeAndWait(() -> window.setVisible(false));
		Thread.sleep(5000); // let start-up work and the last repaint settle

		java.util.List<String> fading = new java.util.ArrayList<>();
		Screens.onEdt(() -> {
			for (java.awt.Component c : Screens.allComponents(window.getRootPane())) {
				for (String type : new String[] { "tau.ui.orbit.OrbitStrip", "tau.ui.orbit.RingMap" }) {
					if (!c.getClass().getName().equals(type)) continue;
					java.lang.reflect.Method f = c.getClass().getDeclaredMethod("fading");
					f.setAccessible(true);
					if ((boolean) f.invoke(c)) fading.add(type);
				}
			}
			return null;
		});
		if (!fading.isEmpty()) throw new IllegalStateException("still fading with the window hidden: " + fading);

		com.sun.management.OperatingSystemMXBean os = (com.sun.management.OperatingSystemMXBean) ManagementFactory
			.getOperatingSystemMXBean();
		long cpu0 = os.getProcessCpuTime(), t0 = System.nanoTime();
		Thread.sleep(seconds * 1000L);
		long cpu = os.getProcessCpuTime() - cpu0, wall = System.nanoTime() - t0;
		System.out.printf(java.util.Locale.ROOT, "IDLE window hidden %d s: %.2f%% of one core (%.0f ms CPU)%n", seconds,
			100.0 * cpu / wall, cpu / 1e6);
		System.out.println("IDLE no orbit drawing fading: true");
	}
}
