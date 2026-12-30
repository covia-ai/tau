package tau.tools;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import tau.ui.components.Times;
import tau.ui.orbit.JobLanes;

/**
 * The Jobs lanes under load: 200 jobs in the two-hour window across six
 * lanes, a fifth of them running so the glow breathes, drawn frame after
 * frame at 1440 by the lanes' height, laid out afresh each frame as the
 * screen does. Prints the mean and the 95th-percentile frame time and fails
 * when the 95th percentile is over a 30-frames-a-second budget (33 ms).
 * Test-only.
 *
 * <p>Run: {@code LanesBench [frames] [sheet dir]}.
 */
public final class LanesBench {

	private LanesBench() {
	}

	/**
	 * Review sheets, dark and light at 2x: three lanes over two hours with
	 * every state once, so each mark can be checked by eye.
	 */
	static void sheets(java.nio.file.Path dir, long now) throws Exception {
		java.nio.file.Files.createDirectories(dir);
		String main = "did:key:sheet/g/tau", scout = "did:key:sheet/g/scout";
		List<JobLanes.Lane> lanes = List.of(new JobLanes.Lane(main, "Tau", JobLanes.Who.MAIN, main),
			new JobLanes.Lane(scout, "Scout", JobLanes.Who.AGENT, scout), new JobLanes.Lane("you", "You", JobLanes.Who.YOU, null));
		long m = Times.MINUTE;
		List<JobLanes.Bar> bars = List.of(
			new JobLanes.Bar("1", main, now - 110 * m, now - 95 * m, JobLanes.Mark.COMPLETED, null, "Plan the week", "Completed"),
			new JobLanes.Bar("2", main, now - 80 * m, now - 62 * m, JobLanes.Mark.CANCELLED, null, "Draft", "Cancelled"),
			new JobLanes.Bar("3", main, now - 40 * m, 0, JobLanes.Mark.WAITING, null, "Thursday's demo", "Waiting on you"),
			new JobLanes.Bar("4", scout, now - 105 * m, now - 88 * m, JobLanes.Mark.REFUSED, "social/room/post", "Post", "Failed"),
			new JobLanes.Bar("5", scout, now - 70 * m, now - 50 * m, JobLanes.Mark.COMPLETED, null, "Fetch", "Completed"),
			new JobLanes.Bar("6", scout, now - 30 * m, 0, JobLanes.Mark.RUNNING, null, "Review", "Running"),
			new JobLanes.Bar("7", "you", now - 100 * m, now - 84 * m, JobLanes.Mark.FAILED, null, "Sync", "Failed"),
			new JobLanes.Bar("8", "you", now - 60 * m, 0, JobLanes.Mark.PAUSED, null, "Export", "Paused"),
			new JobLanes.Bar("9", "you", now - 12 * m, 0, JobLanes.Mark.QUEUED, null, "Backup", "Queued"));
		JobLanes.Model model = new JobLanes.Model(lanes, bars);
		java.time.ZoneId zone = java.time.ZoneId.systemDefault();
		for (boolean dark : new boolean[] { true, false }) {
			tau.ui.orbit.OrbitPainter.Palette p = dark ? tau.ui.orbit.OrbitPainter.Palette.DARK : tau.ui.orbit.OrbitPainter.Palette.LIGHT;
			java.awt.Color ground = dark ? new java.awt.Color(0x0E1322) : java.awt.Color.WHITE;
			BufferedImage img = JobLanes.still(model, p, ground, 1100, 2, now - 2 * Times.HOUR, now, zone);
			javax.imageio.ImageIO.write(img, "png", dir.resolve("synthetic-lanes-" + (dark ? "dark" : "light") + ".png").toFile());
		}
	}

	public static void main(String[] args) throws Exception {
		int frames = args.length > 0 ? Integer.parseInt(args[0]) : 600;
		tau.ui.LAF.init(tau.ui.LAF.TAU_DARK, null, null, false, null);
		long now = System.currentTimeMillis();
		List<JobLanes.Lane> lanes = new ArrayList<>();
		for (int i = 0; i < 6; i++) {
			String key = "did:key:bench/g/agent" + i;
			lanes.add(new JobLanes.Lane(key, "Agent " + i, i == 0 ? JobLanes.Who.MAIN : JobLanes.Who.AGENT, key));
		}
		JobLanes.Mark[] marks = JobLanes.Mark.values();
		List<JobLanes.Bar> bars = new ArrayList<>();
		java.util.Random r = new java.util.Random(7);
		for (int i = 0; i < 200; i++) {
			long start = now - 2 * Times.HOUR + (long) (r.nextDouble() * 2 * Times.HOUR);
			JobLanes.Mark m = (i % 5 == 0) ? JobLanes.Mark.RUNNING : marks[r.nextInt(marks.length)];
			boolean going = m == JobLanes.Mark.RUNNING || m == JobLanes.Mark.WAITING || m == JobLanes.Mark.QUEUED
				|| m == JobLanes.Mark.PAUSED;
			long end = going ? 0 : Math.min(now, start + (long) (r.nextDouble() * 20 * Times.MINUTE));
			bars.add(new JobLanes.Bar(Integer.toHexString(i), lanes.get(i % 6).key(), start, end, m,
				m == JobLanes.Mark.REFUSED ? "social/room/post" : null, "Job " + i, m.name()));
		}
		JobLanes lanesView = new JobLanes();
		JobLanes.Model model = new JobLanes.Model(lanes, bars);
		lanesView.setModel(model);
		int w = 1440, h = lanesView.getPreferredSize().height;
		lanesView.setSize(w, h);
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		double[] ms = new double[frames];
		for (int i = -60; i < frames; i++) {
			long t0 = System.nanoTime();
			Graphics2D g = img.createGraphics();
			lanesView.paint(g);
			g.dispose();
			if (i >= 0) ms[i] = (System.nanoTime() - t0) / 1e6;
		}
		if (args.length > 1) sheets(java.nio.file.Path.of(args[1]), now);
		Arrays.sort(ms);
		double mean = Arrays.stream(ms).average().orElse(0), p95 = ms[(int) Math.floor(frames * 0.95)];
		System.out.printf(java.util.Locale.ROOT, "LANES 200 jobs, 6 lanes, %d frames at %dx%d: mean %.2f ms, p95 %.2f ms, max %.2f ms%n",
			frames, w, h, mean, p95, ms[frames - 1]);
		boolean ok = p95 <= 1000.0 / 30;
		System.out.println("LANES holds 30 frames a second: " + ok);
		System.exit(ok ? 0 : 1);
	}
}
