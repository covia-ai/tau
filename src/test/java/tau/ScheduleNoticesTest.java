package tau;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.adapter.AAdapter;
import covia.api.Fields;
import covia.grid.Job;
import covia.grid.Status;
import covia.venue.RequestContext;
import tau.chat.ChatSession;

/**
 * A scheduled run of the owner's that fails leaves one notice in their Inbox,
 * which names the schedule and opens the job; a schedule that keeps failing
 * tells again only once that notice has been read.
 */
class ScheduleNoticesTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	/** A user of the shared venue with notices of their own, and every answer the notices gave for their scheduled runs. */
	private record Setup(EmbeddedVenue venue, AString did, ScheduleNotices notices,
			BlockingQueue<CompletableFuture<Boolean>> answers, Consumer<Job> listener) implements AutoCloseable {

		static Setup of(String name) {
			EmbeddedVenue venue = shared.venue();
			String did = Identity.of(name).userDID(venue.did());
			venue.clientAs(did); // registers this local user, as the app does for its owner
			ScheduleNotices notices = new ScheduleNotices(venue.engine(), () -> did, () -> {
				try {
					return Schedule.list(venue.clientAs(did));
				} catch (Exception e) {
					throw new IllegalStateException(e);
				}
			}, job -> String.valueOf(job.getErrorMessage()).contains("plan_limit_reached"));
			BlockingQueue<CompletableFuture<Boolean>> answers = new LinkedBlockingQueue<>();
			// The app's own listener, kept to this user's scheduled runs once they end: the venue is shared with other tests.
			Consumer<Job> listener = job -> {
				if (job.getData().get(Fields.SCHEDULE) == null || !job.isFinished() && !Status.TIMEOUT.equals(job.getStatus())) return;
				if (job.getCaller() != null && job.getCaller().toString().startsWith(did)) answers.add(notices.updated(job));
			};
			venue.engine().jobs().addJobUpdateListener(listener);
			return new Setup(venue, Strings.create(did), notices, answers, listener);
		}

		/** Schedules {@code operation} for an hour from now and returns its handle. */
		ACell schedule(String operation, ACell input, String description, boolean track) {
			AMap<AString, ACell> request = Maps.of("operation", operation, "after", 3_600_000L, "track", track, "input", input);
			if (description != null) request = request.assoc(Strings.create("description"), Strings.create(description));
			return RT.getIn(run("v/ops/scheduler/schedule", request), "handle");
		}

		/** Fires {@code handle} now and returns whether its run raised a notice. */
		boolean fire(ACell handle) throws Exception {
			trigger(handle);
			CompletableFuture<Boolean> answer = answers.poll(30, TimeUnit.SECONDS);
			assertNotNull(answer, "the scheduled run ended");
			return answer.get(30, TimeUnit.SECONDS);
		}

		/** Runs {@code handle}'s event now. Running it by hand waits for the run, and fails as the run does. */
		void trigger(ACell handle) {
			assertThrows(RuntimeException.class, () -> run("v/ops/scheduler/trigger", Maps.of("handle", handle)));
		}

		ACell run(String operation, ACell input) {
			return venue.engine().jobs().invokeOperation(operation, input, RequestContext.of(did)).awaitResult(30_000);
		}

		/** A run of a new schedule that never ends by itself, in flight. */
		Job running() throws Exception {
			return running(schedule("v/test/ops/never", Maps.empty(), "Weekly report", true));
		}

		/** The run of {@code handle}'s event, in flight. */
		Job running(ACell handle) throws Exception {
			CompletableFuture<Job> run = new CompletableFuture<>();
			Consumer<Job> first = job -> {
				if (job.getData().get(Fields.SCHEDULE) != null && job.getCaller() != null
					&& job.getCaller().toString().startsWith(did.toString())) run.complete(job);
			};
			venue.engine().jobs().addJobUpdateListener(first);
			try {
				// Running it by hand waits for the run, which the test ends.
				venue.engine().jobs().invokeOperation("v/ops/scheduler/trigger", Maps.of("handle", handle), RequestContext.of(did));
				return run.get(30, TimeUnit.SECONDS);
			} finally {
				venue.engine().jobs().removeJobUpdateListener(first);
			}
		}

		/** The notices as a venue opened at {@code opened} begins with: nothing told yet, and one look back. */
		int lookBack(long opened) throws Exception {
			ScheduleNotices fresh = new ScheduleNotices(venue.engine(), did::toString, List::of, job -> false);
			return fresh.lookBack(opened).get(30, TimeUnit.SECONDS);
		}

		/** A moment after every job so far, as the next opening of the venue is. */
		static long afterNow() {
			long now = System.currentTimeMillis();
			while (System.currentTimeMillis() == now) Thread.onSpinWait();
			return System.currentTimeMillis();
		}

		List<Notifications.Notice> told() {
			return new Notifications.Source(venue.engine(), did.toString(), did.toString()).project().notices();
		}

		@Override
		public void close() {
			venue.engine().jobs().removeJobUpdateListener(listener);
		}
	}

	@Test
	void aScheduledRunThatFailsLeavesANoticeThatOpensItsJob() throws Exception {
		try (Setup s = Setup.of("schedule-notices-failed")) {
			ACell handle = s.schedule("v/test/ops/error", Maps.of("message", "the disk is full"), "Nightly tidy", true);
			assertTrue(s.fire(handle));

			Notifications.Notice notice = s.told().get(0);
			assertEquals(1, s.told().size());
			assertEquals(ScheduleNotices.FAILED, notice.title());
			assertEquals(Notifications.Kind.NEWS, notice.kind());
			assertTrue(notice.unread());
			assertTrue(notice.text().contains("the disk is full"), "it says why: " + notice.text());
			assertEquals(0, OwnAsks.open(s.venue().engine(), s.did()).size(), "nothing waits for the owner");

			// Its place is the failed run in the owner's job history.
			assertTrue(notice.place().startsWith("jobs/"), notice.place());
			JobList.Job job = JobList.find(tau.ui.binding.Watcher.valueOf(s.venue().jobs(s.did().toString())), s.did().toString(),
				notice.place().substring("jobs/".length()));
			assertNotNull(job, "the notice opens a job of the owner's");
			assertEquals(JobList.Group.FAILED, job.group());
			assertEquals(JobList.Starter.SCHEDULE, job.startedBy());
		}
	}

	@Test
	void aScheduleThatKeepsFailingTellsAgainOnlyOnceTheNoticeIsRead() throws Exception {
		try (Setup s = Setup.of("schedule-notices-repeat")) {
			AMap<AString, ACell> every = Maps.of("operation", "v/test/ops/error", "after", 3_600_000L, "track", true,
				"input", Maps.of("message", "no"), "repeat", Maps.of("every", 3_600_000L), "description", "Nightly tidy");
			ACell handle = RT.getIn(s.run("v/ops/scheduler/schedule", every), "handle");
			assertTrue(s.fire(handle));
			Notifications.Notice first = s.told().get(0);
			assertTrue(first.text().contains("Nightly tidy"), "a schedule still pending is named as the owner named it: " + first.text());

			// A repeating event takes a new handle each time it fires.
			assertFalse(s.fire(next(s)), "the owner has not read the first yet");
			assertEquals(List.of(first), s.told(), "the notice still opens the first run that failed");

			Notifications.markRead(s.venue().engine(), List.of(new Notifications.Told(first.id(), first.owner())))
				.get(30, TimeUnit.SECONDS);
			assertTrue(s.fire(next(s)), "read, so the next failure is news again");
			List<Notifications.Notice> now = s.told();
			assertEquals(1, now.size(), "one notice a schedule");
			assertTrue(now.get(0).unread());
			assertNotEquals(first.place(), now.get(0).place(), "and it opens the newer run");
		}
	}

	private static ACell next(Setup s) {
		return RT.getIn(s.run("v/ops/scheduler/list", Maps.empty()), "events", 0, "handle");
	}

	@Test
	void anotherSchedulesFailureIsANoticeOfItsOwn() throws Exception {
		try (Setup s = Setup.of("schedule-notices-two")) {
			assertTrue(s.fire(s.schedule("v/test/ops/error", Maps.of("message", "one"), "First", true)));
			assertTrue(s.fire(s.schedule("v/test/ops/error", Maps.of("message", "two"), "Second", true)));
			assertEquals(2, s.told().size());
		}
	}

	@Test
	void aScheduledRequestToAnAgentThatFailsIsToldToo() throws Exception {
		try (Setup s = Setup.of("schedule-notices-agent")) {
			String agentId = "schedule-notices-agent";
			ChatSession chat = new ChatSession(s.venue().clientAs(s.did().toString()), new AppConfig.Chat(agentId,
				AppConfig.DEFAULT_OPERATION, "v/test/ops/error", "Do as asked."), "Owner");
			assertThrows(Exception.class, () -> chat.send("hello"), "this agent's model always fails");
			s.answers().clear();

			ACell handle = s.schedule("v/ops/agent/request", Maps.of("agentId", agentId, "input", "Check the post"),
				"Morning check", true);
			assertTrue(s.fire(handle), "the run is the agent's request, which fails when its turn does");
			// A one-off is gone once it fires, so the notice says what the run was for.
			assertTrue(s.told().get(0).text().contains("Check the post"), s.told().get(0).text());
		}
	}

	@Test
	void whatIsNotAFailedRunOfTheOwnersSchedulesIsLeftAlone() throws Exception {
		try (Setup s = Setup.of("schedule-notices-other")) {
			Blob schedule = Blob.fromHex("0102030405060708");
			AMap<AString, ACell> record = Maps.of(Fields.ID, Blob.fromHex("01a2b40000000000aaaaaaaaaaaaaaaa"),
				Fields.STATUS, Status.FAILED, Fields.ERROR, "it broke", Fields.CALLER, s.did(), Fields.SCHEDULE, schedule);

			assertFalse(s.notices().updated(Job.create(record.dissoc(Fields.SCHEDULE))).get(10, TimeUnit.SECONDS),
				"a run the owner started themselves");
			assertFalse(s.notices().updated(Job.create(record.assoc(Fields.CALLER, Strings.create("did:key:z6MkSomeoneElse"))))
				.get(10, TimeUnit.SECONDS), "someone else's schedule");
			assertFalse(s.notices().updated(Job.create(record.assoc(Fields.STATUS, Status.COMPLETE))).get(10, TimeUnit.SECONDS),
				"a run that finished");
			assertFalse(s.notices().updated(Job.create(record.assoc(Fields.STATUS, Status.CANCELLED))).get(10, TimeUnit.SECONDS),
				"a run the owner cancelled");
			assertFalse(s.notices().updated(Job.create(record.assoc(Fields.ERROR,
				Strings.create("LLM call failed: (HTTP 402, plan_limit_reached: Monthly limit)")))).get(10, TimeUnit.SECONDS),
				"what another notice tells of, as the plan's does");
			assertEquals(List.of(), s.told());

			// An untracked run keeps no record, so there is no job for a notice to open.
			s.trigger(s.schedule("v/test/ops/error", Maps.of("message", "unseen"), "Untracked", false));
			// Running an event by hand waits for its run, so anything the run told the listener is here by now: nothing,
			// since the venue tells its listeners only of jobs it keeps.
			assertNull(s.answers().poll(), "an untracked run names no schedule to the listener");
			assertEquals(List.of(), s.told());

			assertTrue(s.notices().updated(Job.create(record.assoc(Fields.CALLER, Strings.create(s.did() + ":g:helper"))
				.assoc(Fields.STATUS, Status.TIMEOUT))).get(10, TimeUnit.SECONDS), "a schedule one of the owner's agents made");
			assertEquals(ScheduleNotices.TIMED_OUT, s.told().get(0).title());
		}
	}

	@Test
	void aRunCutOffWhenTauClosedIsToldOnceWhenItOpensAgain() throws Exception {
		try (Setup s = Setup.of("schedule-notices-cut-off")) {
			Job run = s.running();
			run.cancel(AAdapter.VENUE_SHUT_DOWN); // as closing the venue ends the work in flight
			long opened = Setup.afterNow();

			assertEquals(1, s.lookBack(opened));
			Notifications.Notice notice = s.told().get(0);
			assertEquals(ScheduleNotices.CUT_OFF, notice.title());
			assertEquals("jobs/" + run.getID().toHexString(), notice.place(), "it opens the run that was stopped");

			assertEquals(0, s.lookBack(opened), "its notice is in the Inbox already");
			Notifications.markRead(s.venue().engine(), List.of(new Notifications.Told(notice.id(), notice.owner())))
				.get(30, TimeUnit.SECONDS);
			assertEquals(0, s.lookBack(opened), "and stays told once it is read");
			assertEquals(1, s.told().size());
		}
	}

	@Test
	void twoRunsOfOneScheduleCutOffTogetherAreToldOnce() throws Exception {
		try (Setup s = Setup.of("schedule-notices-cut-off-twice")) {
			AMap<AString, ACell> every = Maps.of("operation", "v/test/ops/never", "after", 3_600_000L, "track", true,
				"input", Maps.empty(), "repeat", Maps.of("every", 3_600_000L), "description", "Hourly sweep");
			Job first = s.running(RT.getIn(s.run("v/ops/scheduler/schedule", every), "handle"));
			Job second = s.running(next(s));
			assertNotEquals(first.getID(), second.getID());
			s.run("v/ops/scheduler/cancel", Maps.of("handle", next(s)));
			// Closing ends both, and no job of the owner's begins after it.
			first.cancel(AAdapter.VENUE_SHUT_DOWN);
			second.cancel(AAdapter.VENUE_SHUT_DOWN);
			long opened = Setup.afterNow();

			assertEquals(1, s.lookBack(opened));
			Notifications.Notice notice = s.told().get(0);
			assertEquals("jobs/" + second.getID().toHexString(), notice.place(), "the later run");
			assertEquals(0, s.lookBack(opened), "another start finds the notice and leaves the earlier run alone");
			Notifications.markRead(s.venue().engine(), List.of(new Notifications.Told(notice.id(), notice.owner())))
				.get(30, TimeUnit.SECONDS);
			assertEquals(0, s.lookBack(opened), "read or not");
			assertEquals(notice.place(), s.told().get(0).place());
		}
	}

	@Test
	void aRunFoundUnfinishedAfterACrashIsToldAsCutOff() throws Exception {
		try (Setup s = Setup.of("schedule-notices-crash")) {
			Job run = s.running();
			long opened = Setup.afterNow();
			s.close(); // nothing listens while a venue recovers its jobs
			run.fail(AAdapter.RESTARTED_DURING_EXECUTION);

			assertEquals(1, s.lookBack(opened));
			assertEquals(ScheduleNotices.CUT_OFF, s.told().get(0).title());
		}
	}

	@Test
	void aRunCutOffByAnEarlierCloseIsNotToldAgain() throws Exception {
		try (Setup s = Setup.of("schedule-notices-older")) {
			Job run = s.running();
			run.cancel(AAdapter.VENUE_SHUT_DOWN);
			// Tau was opened since, and the owner's jobs went on: this one began after the run was stopped.
			Setup.afterNow();
			s.run("v/ops/scheduler/trigger", Maps.of("handle", s.schedule("v/test/ops/echo", Maps.of("message", "later"), "Later", true)));

			assertEquals(0, s.lookBack(Setup.afterNow()));
			assertEquals(List.of(), s.told());
		}
	}

	@Test
	void aRunThatFailedBeforeAnythingListenedIsToldAsFailed() throws Exception {
		try (Setup s = Setup.of("schedule-notices-early")) {
			s.close(); // a run that came due while Tau was closed may end before the listener is attached
			long opened = System.currentTimeMillis();
			s.trigger(s.schedule("v/test/ops/error", Maps.of("message", "too soon"), "Early", true));
			// A run that worked, and one the owner cancelled themselves, are no news.
			s.run("v/ops/scheduler/trigger", Maps.of("handle", s.schedule("v/test/ops/echo", Maps.of("message", "fine"), "Fine", true)));
			s.running().cancel("Cancelled by the owner");

			assertEquals(1, s.lookBack(opened), "only the failure");
			Notifications.Notice notice = s.told().get(0);
			assertEquals(1, s.told().size());
			assertEquals(ScheduleNotices.FAILED, notice.title());
			assertTrue(notice.text().contains("too soon"), notice.text());
		}
	}
}
