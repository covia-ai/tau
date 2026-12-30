package tau.ui.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import tau.JobList;
import tau.ui.ChangesLook;
import tau.ui.LAF;
import tau.ui.components.Times;
import tau.ui.orbit.JobLanes;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import covia.api.Fields;
import covia.exception.CapabilityDeniedException;

/**
 * The lanes over the Jobs list: one lane per agent in the sidebar's order,
 * then yours, then everyone else's; a refusal marked as one; and the bar and
 * the row kept in step both ways. Headless.
 */
@ChangesLook
class JobLanesSyncTest {

	private static final String OWNER = "did:key:z6Mkowner";
	private static final long NOW = System.currentTimeMillis();

	private static Index<Blob, ACell> jobs() {
		Index<Blob, ACell> index = Index.none();
		index = put(index, NOW - 50 * Times.MINUTE, "COMPLETE", OWNER + ":g:writer", null, "writer");
		index = put(index, NOW - 40 * Times.MINUTE, "INPUT_REQUIRED", OWNER + ":g:scout", null, "scout");
		index = put(index, NOW - 30 * Times.MINUTE, "FAILED", OWNER + ":g:scout",
			"Capability denied: requires social/room/post on launch-week.", "scout");
		index = put(index, NOW - 20 * Times.MINUTE, "STARTED", OWNER, null, null);
		index = put(index, NOW - 10 * Times.MINUTE, "COMPLETE", "did:key:z6Mkother", null, null);
		index = put(index, NOW - 5 * Times.HOUR, "COMPLETE", OWNER, null, null);
		return index;
	}

	private static Index<Blob, ACell> put(Index<Blob, ACell> index, long at, String status, String caller, String error,
			String agent) {
		Blob id = covia.grid.Job.lowestIDAt(at);
		var record = Maps.of("status", status, "created", at, "updated", at + 60_000, "op", "v/ops/test/echo", "caller", caller);
		if (error != null) record = record.assoc(convex.core.data.Strings.create("error"), convex.core.data.Strings.create(error));
		if (agent != null) record = record.assoc(convex.core.data.Strings.create("agentId"), convex.core.data.Strings.create(agent));
		return index.assoc(id, record);
	}

	@Test
	void lanesFollowTheSidebarThenYouThenEveryoneElse() {
		long midnight = NOW - 23 * Times.HOUR;
		JobLanes.Model m = JobsScreen.laneModel(jobs(), OWNER, JobList.Filter.ALL, JobLanes.Span.TWO_HOURS, NOW, midnight,
			List.of(OWNER + "/g/scout", OWNER + "/g/writer"), OWNER + "/g/scout");
		List<String> keys = m.lanes().stream().map(JobLanes.Lane::key).toList();
		assertEquals(List.of(OWNER + "/g/scout", OWNER + "/g/writer", "you", "others"), keys);
		assertEquals(JobLanes.Who.MAIN, m.lanes().get(0).who(), "Tau's own lane is drawn with the core");
		assertEquals(5, m.bars().size(), "the job five hours ago is outside the window");
		JobLanes.Bar refused = m.bars().stream().filter(b -> b.mark() == JobLanes.Mark.REFUSED).findFirst().orElseThrow();
		assertEquals("refused: social/room/post", refused.pill(), "a failure that was a refusal says what was missing");
		assertEquals("Failed", refused.status(), "while its status stays the list's word");
		assertTrue(m.bars().stream().anyMatch(b -> b.mark() == JobLanes.Mark.WAITING && b.end() == 0), "waiting reaches now");
	}

	@Test
	void aRefusalIsToldByTheRecordsCodeWhateverItsWords() {
		Blob id = covia.grid.Job.lowestIDAt(NOW);
		AMap<AString, ACell> failed = Maps.of("status", "FAILED", "created", NOW, "updated", NOW, "op", "v/ops/test/echo", "caller", OWNER, "error", "x");
		AMap<AString, ACell> refused = failed.assoc(Fields.ERROR_CODE, convex.core.data.Strings.create(CapabilityDeniedException.CODE))
			.assoc(Fields.INFO, Maps.of(Fields.ABILITY, "social/room/post"));
		assertEquals(JobLanes.Mark.FAILED, JobsScreen.mark(JobList.project(id, failed, OWNER)));
		assertEquals(JobLanes.Mark.REFUSED, JobsScreen.mark(JobList.project(id, refused, OWNER)));
		assertEquals("social/room/post", JobsScreen.refusedAbility(JobList.project(id, refused, OWNER)));
	}

	@Test
	void theListsFiltersApplyToTheLanes() {
		JobLanes.Model m = JobsScreen.laneModel(jobs(), OWNER, JobList.Filter.of(JobList.Group.WAITING, null, JobList.Range.WEEK),
			JobLanes.Span.TWO_HOURS, NOW, NOW - 23 * Times.HOUR, List.of(), null);
		assertEquals(1, m.bars().size());
		assertEquals(JobLanes.Mark.WAITING, m.bars().get(0).mark());
	}

	@Test
	void theBarAndTheRowStayInStep() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		JobsScreen[] s = new JobsScreen[1];
		SwingUtilities.invokeAndWait(() -> {
			s[0] = new JobsScreen(new JobsScreen.Host() {
				@Override
				public void control(JobList.Job job, JobsScreen.Control control, String message, JobsScreen.Result done) {
				}

				@Override
				public void openConversation(String agentId, String sessionId) {
				}
			});
			assertFalse(s[0].lanesShown(), "the timeline starts closed");
			s[0].timeline().setOpen(true);
			s[0].showIndex(jobs(), OWNER);
		});
		JobsScreen screen = s[0];
		long until = System.currentTimeMillis() + 10_000;
		while (System.currentTimeMillis() < until) {
			boolean[] ready = new boolean[1];
			SwingUtilities.invokeAndWait(() -> ready[0] = screen.jobList().getModel().getSize() == 6
				&& screen.lanes().model().bars().size() == 6);
			if (ready[0]) break;
			Thread.sleep(50);
		}
		SwingUtilities.invokeAndWait(() -> {
			assertEquals(6, screen.lanes().model().bars().size(), "Fit, the default, takes every job the list shows");
			JobLanes.Bar waiting = screen.lanes().model().bars().stream().filter(b -> b.mark() == JobLanes.Mark.WAITING)
				.findFirst().orElseThrow();
			screen.selectFromLanes(waiting);
			JobList.Job row = screen.jobList().getSelectedValue();
			assertEquals(waiting.id(), row.id(), "a bar chosen selects its row");

			screen.jobList().setSelectedIndex(0);
			assertEquals(screen.jobList().getSelectedValue().id(), screen.lanes().marked(), "a row chosen marks its bar");

			screen.selectFromLanes(new JobLanes.Bar("ffff", "you", NOW - 1000, 0, JobLanes.Mark.RUNNING, null, "Gone", "Running"));
			assertNull(screen.jobList().getSelectedValue(), "a bar the list leaves out selects no row");
			assertTrue(screen.noteText().contains("isn't in the list"), screen.noteText());
		});
	}

	@Test
	void aClosedTimelineReadsNothingAndItsSpansWaitForIt() throws Exception {
		LAF.init(LAF.TAU_DARK, null, null, false, null);
		JobsScreen[] s = new JobsScreen[1];
		SwingUtilities.invokeAndWait(() -> {
			s[0] = new JobsScreen(new JobsScreen.Host() {
				@Override
				public void control(JobList.Job job, JobsScreen.Control control, String message, JobsScreen.Result done) {
				}

				@Override
				public void openConversation(String agentId, String sessionId) {
				}
			});
			s[0].showIndex(jobs(), OWNER);
		});
		JobsScreen screen = s[0];
		long until = System.currentTimeMillis() + 10_000;
		while (System.currentTimeMillis() < until) {
			boolean[] ready = new boolean[1];
			SwingUtilities.invokeAndWait(() -> ready[0] = screen.jobList().getModel().getSize() == 6);
			if (ready[0]) break;
			Thread.sleep(50);
		}
		SwingUtilities.invokeAndWait(() -> {
			assertEquals(6, screen.jobList().getModel().getSize(), "the list is the default view, whole");
			assertEquals("Show timeline", screen.timeline().getText());
			assertFalse(screen.timeline().body().isVisible(), "closed lanes are not on screen, so their clock never runs");
			assertTrue(screen.lanes().model().bars().isEmpty(), "and nothing is read for them");
			assertFalse(screen.spansShown(), "the Fit range control shows only with the timeline");
			screen.timeline().setOpen(true);
			assertTrue(screen.spansShown());
		});
	}
}
