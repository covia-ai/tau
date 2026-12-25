package tau.ui.orbit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import tau.ui.components.Times;
import tau.ui.orbit.JobLanes.Bar;
import tau.ui.orbit.JobLanes.Frame;
import tau.ui.orbit.JobLanes.Lane;
import tau.ui.orbit.JobLanes.Mark;
import tau.ui.orbit.JobLanes.Model;
import tau.ui.orbit.JobLanes.Placed;
import tau.ui.orbit.JobLanes.Who;
import tau.ui.ReadsLook;
import tau.ui.orbit.OrbitPainter.Palette;
import tau.ui.orbit.OrbitPainter.Style;

/**
 * The Jobs lanes: bars that run from submission to the end (or now), at
 * least six points wide, a mark for every state that is more than a
 * colour, the waiting pill always shown, and the keys and the list kept in
 * step. Headless.
 */
@ReadsLook
class JobLanesTest {

	private static final long NOW = 1_790_000_000_000L;
	private static final long FROM = NOW - 2 * Times.HOUR, TO = NOW + 7 * Times.MINUTE;
	private static final Lane SCOUT = new Lane("o/g/scout", "Scout", Who.AGENT, "o/g/scout");

	private static Frame lay(Model m, double width) {
		return JobLanes.layOut(m, width, FROM, TO, NOW, s -> s.length() * 7.0 + 16);
	}

	private static Bar bar(String id, long start, long end, Mark mark) {
		return new Bar(id, SCOUT.key(), start, end, mark, null, "Job " + id, mark.name());
	}

	@Test
	void aBarRunsFromSubmissionToItsEndOrToNow() {
		long start = NOW - 90 * Times.MINUTE, end = NOW - 30 * Times.MINUTE;
		Model m = new Model(List.of(SCOUT), List.of(bar("01", start, end, Mark.COMPLETED),
			bar("02", NOW - 20 * Times.MINUTE, 0, Mark.RUNNING)));
		Frame f = lay(m, 1000);
		Rectangle2D done = f.find("01").box(), going = f.find("02").box();
		assertEquals(f.x(start), done.getX(), 1e-6, "it starts where it was submitted");
		assertEquals(f.x(end), done.getMaxX(), 1e-6, "and ends where it ended");
		assertEquals(f.x(end) - f.x(start), (end - start) * (f.right() - f.left()) / (TO - FROM), 1e-6,
			"its length is its elapsed time on the window's scale");
		assertEquals(f.x(NOW), going.getMaxX(), 1e-6, "a job still going reaches now");
	}

	@Test
	void aShortJobIsStillSixPointsWideAndOneBeforeTheWindowIsCutAtItsEdge() {
		Model m = new Model(List.of(SCOUT), List.of(bar("01", NOW - 60 * Times.MINUTE, NOW - 60 * Times.MINUTE + 500, Mark.COMPLETED),
			bar("02", FROM - Times.HOUR, FROM + 10 * Times.MINUTE, Mark.COMPLETED), bar("03", FROM - Times.HOUR, FROM - 1,
				Mark.COMPLETED)));
		Frame f = lay(m, 1000);
		assertEquals(JobLanes.MIN_BAR, f.find("01").box().getWidth(), 1e-6);
		assertEquals(f.left(), f.find("02").box().getX(), 1e-6, "a job begun before the window starts at its edge");
		assertNull(f.find("03"), "a job over before the window is not drawn");
	}

	@Test
	void jobsThatOverlapSitInTheirOwnTracks() {
		Model m = new Model(List.of(SCOUT), List.of(bar("01", NOW - 60 * Times.MINUTE, NOW - 10 * Times.MINUTE, Mark.COMPLETED),
			bar("02", NOW - 50 * Times.MINUTE, NOW - 20 * Times.MINUTE, Mark.COMPLETED)));
		Frame f = lay(m, 1000);
		assertFalse(f.find("01").box().intersects(f.find("02").box()), "two jobs at once never cover each other");
	}

	@Test
	void theWaitingPillAlwaysShowsAndOtherPillsDropWhenTheyClash() {
		List<Bar> bars = new ArrayList<>();
		// Ten failures and a wait, all within a minute of each other: no room for every pill.
		for (int i = 0; i < 10; i++) bars.add(bar("f" + i, NOW - 30 * Times.MINUTE + i * 5000, NOW - 29 * Times.MINUTE, Mark.FAILED));
		bars.add(bar("w", NOW - 30 * Times.MINUTE + 2000, 0, Mark.WAITING));
		Frame f = lay(new Model(List.of(SCOUT), bars), 900);
		JobLanes.Pill waiting = f.pill("w");
		assertNotNull(waiting, "the waiting pill shows");
		assertTrue(waiting.amber());
		assertEquals("waiting on you", waiting.text());
		assertTrue(f.pills().size() < 11, "the other pills that would clash drop");
		for (JobLanes.Pill a : f.pills()) {
			for (JobLanes.Pill b : f.pills()) {
				if (a != b) assertFalse(a.box().intersects(b.box()), a.id() + " and " + b.id() + " never overlap");
			}
		}
	}

	@Test
	void aRefusalNamesThePermissionOnItsPill() {
		Bar b = new Bar("r", SCOUT.key(), NOW - Times.HOUR, NOW - 50 * Times.MINUTE, Mark.REFUSED, "room/post", "Post", "Failed");
		assertEquals("refused: room/post", b.pill());
		assertEquals("refused", new Bar("r", "x", 1, 2, Mark.REFUSED, null, "t", "s").pill());
		assertNull(new Bar("c", "x", 1, 2, Mark.COMPLETED, null, "t", "s").pill(), "a completed job has no pill");
		assertNull(new Bar("c", "x", 1, 0, Mark.RUNNING, null, "t", "s").pill(), "nor a running one");
	}

	/** Every state's drawing, in one colour on a plain ground, by where it covers: so no two differ by colour alone. */
	@Test
	void eachStateDrawsItsOwnMarkBeyondColour() {
		Palette p = Palette.DARK;
		Style s = Style.strip(p, false);
		Color c = new Color(0x5EC8F2);
		List<Mark> marks = List.of(Mark.COMPLETED, Mark.RUNNING, Mark.QUEUED, Mark.WAITING, Mark.REFUSED, Mark.FAILED,
			Mark.TIMED_OUT, Mark.CANCELLED, Mark.PAUSED);
		List<boolean[]> shapes = new ArrayList<>();
		for (Mark m : marks) {
			BufferedImage img = new BufferedImage(140, 30, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = img.createGraphics();
			OrbitPainter.hints(g);
			Bar b = new Bar("x", "l", 0, 1, m, null, "t", "s");
			JobLanes.bar(g, new Placed(b, new Rectangle2D.Double(10, 10, 100, 10), 0), c, s, 0);
			g.dispose();
			boolean[] covered = new boolean[140 * 30];
			for (int y = 0; y < 30; y++) for (int x = 0; x < 140; x++) covered[y * 140 + x] = (img.getRGB(x, y) >>> 24) > 0x30;
			shapes.add(covered);
		}
		for (int i = 0; i < marks.size(); i++) {
			for (int j = i + 1; j < marks.size(); j++) {
				assertFalse(Arrays.equals(shapes.get(i), shapes.get(j)), marks.get(i) + " and " + marks.get(j) + " differ in shape");
			}
		}
	}

	/** A merged group led by a failed job carries its lane's fill inside the outline, so it never reads as an empty ring. */
	@Test
	void aMergedGroupLedByAFailureIsFilledWithItsLane() {
		Style s = Style.strip(Palette.DARK, false);
		Color c = new Color(0x5EC8F2);
		Bar lead = new Bar("f", "l", 0, 1, Mark.FAILED, null, "t", "s");
		Bar other = new Bar("d", "l", 0, 1, Mark.COMPLETED, null, "t", "s");
		int[] centre = new int[2];
		for (int i = 0; i < 2; i++) {
			BufferedImage img = new BufferedImage(140, 30, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = img.createGraphics();
			OrbitPainter.hints(g);
			List<Bar> group = (i == 0) ? List.of(lead) : List.of(lead, other);
			JobLanes.bar(g, new Placed(lead, new Rectangle2D.Double(10, 10, 100, 10), 0, group), c, s, 0);
			g.dispose();
			centre[i] = img.getRGB(60, 15) >>> 24;
		}
		assertTrue(centre[0] < 0x30, "a single failed job keeps its outline mark");
		assertTrue(centre[1] > 0x30, "a merged group is filled with its lane");
	}

	@Test
	void theTicksAreQuarterHoursHalfHoursOrHours() {
		assertEquals(15 * Times.MINUTE, JobLanes.tick(Times.HOUR + 4 * Times.MINUTE));
		assertEquals(30 * Times.MINUTE, JobLanes.tick(2 * Times.HOUR + 7 * Times.MINUTE));
		assertEquals(Times.HOUR, JobLanes.tick(10 * Times.HOUR));
	}

	@Test
	void theWindowIsTheLastHourTheLastTwoOrToday() {
		long midnight = NOW - 9 * Times.HOUR;
		assertEquals(NOW - Times.HOUR, JobLanes.Span.HOUR.from(NOW, midnight));
		assertEquals(NOW - 2 * Times.HOUR, JobLanes.Span.TWO_HOURS.from(NOW, midnight));
		assertEquals(midnight, JobLanes.Span.TODAY.from(NOW, midnight));
		assertEquals(NOW - Times.HOUR, JobLanes.Span.TODAY.from(NOW, NOW - 10 * Times.MINUTE), "just after midnight it shows an hour");
	}

	@Test
	void theKeysMoveAlongALaneAndBetweenLanesAndTellTheList() throws Exception {
		Lane writer = new Lane("o/g/writer", "Writer", Who.AGENT, "o/g/writer");
		Model m = new Model(List.of(SCOUT, writer), List.of(bar("a1", NOW - 90 * Times.MINUTE, NOW - 80 * Times.MINUTE, Mark.COMPLETED),
			bar("a2", NOW - 40 * Times.MINUTE, NOW - 30 * Times.MINUTE, Mark.COMPLETED),
			new Bar("b1", writer.key(), NOW - 45 * Times.MINUTE, 0, Mark.WAITING, null, "Draft", "Waiting on you")));
		List<String> told = new ArrayList<>();
		JobLanes[] lanes = new JobLanes[1];
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			JobLanes l = new JobLanes();
			l.millis = () -> NOW;
			l.zone = ZoneOffset.UTC;
			l.setSize(900, 200);
			l.setModel(m);
			l.onSelect(b -> told.add(b.id()));
			lanes[0] = l;
		});
		JobLanes l = lanes[0];
		javax.swing.SwingUtilities.invokeAndWait(() -> {
			l.setMarked("a1");
			assertTrue(told.isEmpty(), "a row chosen in the list marks its bar and tells no one");
			press(l, java.awt.event.KeyEvent.VK_RIGHT);
			assertEquals("a2", l.marked(), "right moves along the lane");
			press(l, java.awt.event.KeyEvent.VK_DOWN);
			assertEquals("b1", l.marked(), "down moves to the nearest bar in the lane below");
			press(l, java.awt.event.KeyEvent.VK_DOWN);
			assertEquals("b1", l.marked(), "past the last lane it stays");
			press(l, java.awt.event.KeyEvent.VK_UP);
			assertEquals("a2", l.marked());
		});
		assertEquals(List.of("a2", "b1", "a2"), told, "each move selects the bar's row");
		String spoken = l.spoken(m.bar("b1"));
		assertTrue(spoken.startsWith("Draft, Waiting on you, started "), spoken);
		assertTrue(spoken.endsWith(", Writer"), spoken);
	}

	@Test
	void onlyARunningBarAsksForFramesAndOnlyUnderFullMotion() {
		JobLanes l = new JobLanes();
		l.motion = () -> tau.ui.character.Motion.FULL;
		l.setModel(new Model(List.of(SCOUT), List.of(bar("01", NOW - Times.HOUR, NOW - 50 * Times.MINUTE, Mark.WAITING))));
		assertEquals(0, l.framesPerSecond(), "nothing breathes while nothing runs");
		l.setModel(new Model(List.of(SCOUT), List.of(bar("02", NOW - Times.HOUR, 0, Mark.RUNNING))));
		assertEquals(30, l.framesPerSecond());
		l.motion = () -> tau.ui.character.Motion.REDUCED;
		assertEquals(0, l.framesPerSecond(), "reduced motion draws the bar still");
	}

	private static void press(JobLanes l, int key) {
		Object name = l.getInputMap(javax.swing.JComponent.WHEN_FOCUSED).get(javax.swing.KeyStroke.getKeyStroke(key, 0));
		l.getActionMap().get(name).actionPerformed(new java.awt.event.ActionEvent(l, 0, null));
	}

	@Test
	void fitSpansTheJobsWithRoomAndAtLeastFiveMinutes() {
		JobLanes.Model seconds = new JobLanes.Model(List.of(new JobLanes.Lane("you", "You", JobLanes.Who.YOU, null)),
			List.of(new JobLanes.Bar("a", "you", NOW - 3000, NOW - 2000, JobLanes.Mark.COMPLETED, null, "A", "Completed")));
		assertEquals(NOW - Times.MINUTE, JobLanes.fit(seconds, NOW), "jobs seconds apart still get a minute");
		JobLanes.Model hours = new JobLanes.Model(seconds.lanes(),
			List.of(new JobLanes.Bar("a", "you", NOW - 3 * Times.HOUR, NOW - 2 * Times.HOUR, JobLanes.Mark.COMPLETED, null, "A", "Completed")));
		assertEquals(NOW - 3 * Times.HOUR - Math.round(0.3 * Times.HOUR), JobLanes.fit(hours, NOW), "a tenth of the spread before the first");
		assertEquals(NOW - Times.HOUR, JobLanes.fit(JobLanes.Model.EMPTY, NOW), "no jobs: an hour");
		assertEquals(JobLanes.Span.FIT, JobLanes.Span.values()[0], "Fit comes first");
		assertEquals(Times.MINUTE, JobLanes.tick(5 * Times.MINUTE));
		assertEquals(15_000, JobLanes.tick(Times.MINUTE + 6_000), "a minute's window ticks every 15 seconds");
	}

	@Test
	void marksCloserThanTwelvePointsMergeWithACount() {
		JobLanes.Lane scout = new JobLanes.Lane("s", "Scout", JobLanes.Who.AGENT, "s");
		List<JobLanes.Bar> bars = List.of(
			new JobLanes.Bar("w1", "s", NOW - 3000, 0, JobLanes.Mark.WAITING, null, "First", "Waiting on you"),
			new JobLanes.Bar("w2", "s", NOW - 2000, 0, JobLanes.Mark.WAITING, null, "Second", "Waiting on you"),
			new JobLanes.Bar("c1", "s", NOW - 2500, NOW - 1000, JobLanes.Mark.COMPLETED, null, "Done", "Completed"),
			new JobLanes.Bar("old", "s", NOW - 90 * Times.MINUTE, NOW - 80 * Times.MINUTE, JobLanes.Mark.COMPLETED, null, "Old",
				"Completed"));
		JobLanes.Model m = new JobLanes.Model(List.of(scout), bars);
		JobLanes.Frame f = JobLanes.layOut(m, 1000, NOW - 2 * Times.HOUR, NOW + 6 * Times.MINUTE, NOW, s -> s.length() * 7.0 + 16);
		assertEquals(2, f.bars().size(), "the three at now are one mark; the old one stays apart");
		JobLanes.Placed now = f.find("w1");
		assertEquals(3, now.group().size());
		assertEquals("w2", now.bar().id(), "waiting leads, newest first");
		assertEquals("w2", now.group().get(0).id(), "the lead is the first row listed, and the one a click selects");
		assertEquals("2 waiting on you · 1 more", now.pill());
		assertEquals(1, f.pills().size(), "one pill for the group");
		assertEquals(now, f.find("c1"), "a merged job finds its group");

		JobLanes.Model done = new JobLanes.Model(List.of(scout), List.of(
			new JobLanes.Bar("a", "s", NOW - 3000, NOW - 2000, JobLanes.Mark.COMPLETED, null, "A", "Completed"),
			new JobLanes.Bar("b", "s", NOW - 2900, NOW - 1900, JobLanes.Mark.COMPLETED, null, "B", "Completed"),
			new JobLanes.Bar("c", "s", NOW - 2800, NOW - 1800, JobLanes.Mark.COMPLETED, null, "C", "Completed")));
		JobLanes.Frame g = JobLanes.layOut(done, 1000, NOW - 2 * Times.HOUR, NOW + 6 * Times.MINUTE, NOW, s -> s.length() * 7.0 + 16);
		assertEquals("3 completed", g.bars().get(0).pill());
	}
}
