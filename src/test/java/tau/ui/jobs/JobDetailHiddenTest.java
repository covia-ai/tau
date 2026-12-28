package tau.ui.jobs;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;

import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.api.Fields;
import tau.Identity;
import tau.JobList;
import tau.SharedVenue;
import tau.ui.OnEventThread;
import tau.ui.ReadsLook;

/** A job's detail says why a value is hidden, whether part of its input is or all of it. */
@ReadsLook
@OnEventThread
class JobDetailHiddenTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@Test
	void aHiddenValueIsExplained() {
		String owner = Identity.of("job-detail-hidden").userDID(shared.venue().did());
		Blob id = Blob.fromHex("01a2");
		var record = shared.venue().engine().getVenueState().users().ensure(Strings.create(owner)).jobs().at(id);
		try (JobDetail detail = new JobDetail(record, id, owner, new JobsScreen.Host() {
			@Override public void control(JobList.Job job, JobsScreen.Control control, String message, JobsScreen.Result done) { }
			@Override public void openConversation(String agentId, String sessionId) { }
		}, new JobDetail.Actions() {
			@Override public void control(JobList.Job job, JobsScreen.Control control) { }
			@Override public void openJob(String job) { }
			@Override public void shown(JobList.Job job) { }
		})) {
			detail.render(Maps.of(Fields.INPUT, Maps.of("value", Fields.HIDDEN)));
			assertTrue(shows(detail, JobDetail.SOME_HIDDEN));
			assertFalse(shows(detail, JobDetail.ALL_HIDDEN));
			detail.render(Maps.of(Fields.INPUT, Fields.HIDDEN));
			assertFalse(shows(detail, JobDetail.SOME_HIDDEN));
			assertTrue(shows(detail, JobDetail.ALL_HIDDEN));
			detail.render(Maps.of(Fields.INPUT, Maps.of("value", "plain")));
			assertFalse(shows(detail, JobDetail.SOME_HIDDEN) || shows(detail, JobDetail.ALL_HIDDEN));

			// A job that waits on the owner says what it asks and how to answer; one that is going says neither.
			detail.render(Maps.of(Fields.STATUS, "INPUT_REQUIRED", "progress", Maps.of("message", "Which account do you mean?")));
			assertTrue(shows(detail, "Which account do you mean?") && shows(detail, JobDetail.ANSWER));
			// One that waits for leave says so, and a question for the Inbox is answered there, not by a message.
			detail.render(Maps.of(Fields.STATUS, "AUTH_REQUIRED", "progress", "Sign in at the bank"));
			assertTrue(shows(detail, "Sign in at the bank") && shows(detail, JobDetail.LEAVE) && !shows(detail, JobDetail.ANSWER));
			var inbox = JobList.project(id, Maps.of(Fields.STATUS, "INPUT_REQUIRED", Fields.OP, "v/ops/hitl/request"), owner);
			assertFalse(inbox.canMessage());
			assertTrue(JobDetail.IN_INBOX.equals(JobDetail.whatNext(inbox)));
			assertTrue(JobDetail.WAITS.equals(JobDetail.whatNext(JobList.project(id, Maps.of(Fields.STATUS, "INPUT_REQUIRED"), owner))));
			detail.render(Maps.of(Fields.STATUS, "STARTED", "progress", Maps.of("message", "Working on it")));
			assertFalse(shows(detail, "Working on it") || shows(detail, JobDetail.ANSWER));

			// A message to an agent elsewhere that failed says whether sending it again is safe.
			detail.render(Maps.of(Fields.OP, "v/ops/agent/chat", Fields.ADAPTER, "agent", Fields.STATUS, "FAILED",
				Fields.ERROR, "no answer", Fields.ERROR_CODE, "a2a:no-response"));
			assertTrue(shows(detail, tau.ui.Problems.CHECK_FIRST));
			detail.render(Maps.of(Fields.OP, "v/ops/a2a/send", Fields.ADAPTER, "a2a", Fields.STATUS, "FAILED",
				Fields.ERROR, "not sent", Fields.ERROR_CODE, "a2a:not-sent"));
			assertTrue(shows(detail, tau.ui.Problems.SEND_AGAIN) && !shows(detail, tau.ui.Problems.CHECK_FIRST));
			// A job followed on another venue carries that venue's code, which says nothing of this one's sending.
			detail.render(Maps.of(Fields.OP, "v/ops/remoteagent/request", Fields.ADAPTER, "remoteagent", Fields.STATUS, "FAILED",
				Fields.ERROR, "not sent", Fields.ERROR_CODE, "a2a:not-sent"));
			assertFalse(shows(detail, tau.ui.Problems.SEND_AGAIN));

			// The raw record is folded, and a fold the owner opened stays open when the record is read again.
			tau.ui.components.Disclosure fold = fold(detail);
			assertFalse(fold.isExpanded());
			fold.setExpanded(true);
			detail.render(Maps.of(Fields.INPUT, Maps.of("value", "other")));
			assertTrue(fold(detail) != fold, "the page was made again");
			assertTrue(fold(detail).isExpanded());
		}
	}

	private static tau.ui.components.Disclosure fold(Container in) {
		for (Component c : in.getComponents()) {
			if (c instanceof tau.ui.components.Disclosure d && "job-record".equals(d.getName())) return d;
			if (c instanceof Container inner) {
				tau.ui.components.Disclosure found = fold(inner);
				if (found != null) return found;
			}
		}
		return null;
	}

	private static boolean shows(Container in, String text) {
		for (Component c : in.getComponents()) {
			if (c instanceof JTextComponent t && text.equals(t.getText())) return true;
			if (c instanceof Container inner && shows(inner, text)) return true;
		}
		return false;
	}
}
