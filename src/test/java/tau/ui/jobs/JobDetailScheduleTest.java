package tau.ui.jobs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.api.Fields;
import tau.Identity;
import tau.JobList;
import tau.SharedVenue;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/**
 * A scheduled run's detail names its schedule once the host has found it,
 * though the job's record has not changed, and asks once for each schedule.
 */
@ReadsLook
@OnEventThread
class JobDetailScheduleTest {

	private static final String EVENT = "419bb9d0c311ec31";

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void theScheduleIsNamedWhenTheHostFindsIt() {
		String owner = Identity.of("job-detail-schedule").userDID(shared.venue().did());
		Blob id = Blob.fromHex("01a3");
		var record = shared.venue().engine().getVenueState().users().ensure(Strings.create(owner)).jobs().at(id);
		List<Consumer<String>> asked = new ArrayList<>();
		ACell scheduled = Maps.of(Fields.SCHEDULE, Blob.fromHex(EVENT), Fields.STATUS, "COMPLETE");
		JobDetail detail = new JobDetail(record, id, owner, new JobsScreen.Host() {
			@Override public void control(JobList.Job job, JobsScreen.Control control, String message, JobsScreen.Result done) { }
			@Override public void openConversation(String agentId, String sessionId) { }
			@Override public void scheduleTitle(String scheduleId, Consumer<String> found) {
				assertEquals(EVENT, scheduleId);
				asked.add(found);
			}
		}, new JobDetail.Actions() {
			@Override public void control(JobList.Job job, JobsScreen.Control control) { }
			@Override public void openJob(String job) { }
			@Override public void shown(JobList.Job job) { }
		});
		try {
			detail.render(Maps.of(Fields.STATUS, "COMPLETE"));
			assertTrue(asked.isEmpty(), "a run no schedule started asks nothing");

			detail.render(scheduled);
			assertEquals(1, asked.size());
			assertTrue(shows(detail, EVENT), "the id until the title is found");

			asked.get(0).accept("Daily check-in");
			assertTrue(shows(detail, "Daily check-in"), "named with no change to the record");
			assertFalse(shows(detail, EVENT));
			detail.render(scheduled);
			assertEquals(1, asked.size(), "asked once for a schedule");
			assertTrue(shows(detail, "Daily check-in"));

			asked.get(0).accept(null);
			assertFalse(shows(detail, "Daily check-in"), "a schedule that is not pending keeps no name");
		} finally {
			detail.close();
		}
		asked.get(0).accept("Late answer");
		assertFalse(shows(detail, "Late answer"), "an answer after the page closed draws nothing");
	}

	private static boolean shows(Container in, String text) {
		for (Component c : in.getComponents()) {
			if (c instanceof JTextComponent t && text.equals(t.getText())) return true;
			if (c instanceof Container inner && shows(inner, text)) return true;
		}
		return false;
	}
}
