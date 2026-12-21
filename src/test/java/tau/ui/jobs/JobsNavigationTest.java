package tau.ui.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import javax.swing.JMenuItem;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import covia.api.Fields;
import tau.JobList;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;
import tau.ui.nav.NavPoint;
import tau.ui.nav.TestWindow;

/** Each job is a place of its own, which Back returns to and the breadcrumbs name by its title. */
@ReadsLook
@OnEventThread
class JobsNavigationTest {

	private static final String OWNER = "did:key:z6Mko:u:sam", FIRST = "01a2", SECOND = "01a3";

	private final JobsScreen jobs = new JobsScreen(new JobsScreen.Host() {
		@Override public void control(JobList.Job job, JobsScreen.Control control, String message, JobsScreen.Result done) { }
		@Override public void openConversation(String agentId, String sessionId) { }
	});
	private final TestWindow window = new TestWindow("jobs", jobs);

	JobsNavigationTest() {
		Index<Blob, ACell> index = Index.none();
		index = index.assoc(Blob.fromHex(FIRST), Maps.of(Fields.NAME, "Tidy up", Fields.STATUS, "COMPLETE"));
		index = index.assoc(Blob.fromHex(SECOND), Maps.of(Fields.NAME, "Write it down", Fields.STATUS, "COMPLETE"));
		jobs.showIndex(index, OWNER);
	}

	@Test
	void aJobOpenedFromTheListOrAnotherJobIsAStep() {
		window.nav.go(window.place);
		jobs.open(FIRST);
		jobs.open(SECOND);
		assertEquals(NavPoint.of("jobs", SECOND), window.nav.current());
		assertEquals(List.of("jobs", "Write it down"), window.names());
		window.nav.back();
		assertEquals(FIRST, jobs.at());
		window.nav.back();
		assertEquals(window.place, window.nav.current(), "the list");
	}

	@Test
	void aMenuKeepsTheJobItWasOpenedForAfterSelectionChanges() {
		window.nav.go(window.place);
		JobList.Job target = JobList.project(Blob.fromHex(FIRST), Maps.of(Fields.NAME, "Same title"), OWNER);
		var menu = jobs.menu(target);
		jobs.jobList().clearSelection();
		((JMenuItem) menu.getComponent(0)).doClick(0);
		assertEquals(NavPoint.of("jobs", FIRST), window.nav.current());
	}

	@Test
	void aLinkFromAnotherScreenIsOneStepAndOneAddress() {
		window.nav.go(window.place.to("0x" + FIRST));
		assertEquals(NavPoint.of("jobs", FIRST), window.nav.current());
		window.nav.back();
		assertEquals(TestWindow.HOME, window.nav.current());
	}

	@Test
	void anotherOwnersJobsLeaveNoJobToReturnTo() {
		window.nav.go(window.place);
		jobs.open(FIRST);
		jobs.clear();
		assertEquals(window.place, window.nav.current());
		window.nav.back();
		assertEquals(TestWindow.HOME, window.nav.current());
	}
}
