package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import tau.JobList.Filter;
import tau.JobList.Group;
import tau.JobList.Range;
import tau.JobList.Starter;
import tau.chat.ChatSession;
import tau.ui.binding.Watcher;
import convex.core.data.ACell;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Venue;
import covia.venue.JobRecord;
import covia.venue.Jobs;

/**
 * The Jobs page's model on a real venue: one user's job index, read from the
 * lattice without a job, viewed newest first through status, starter and time
 * filters, with the time range found by seeking the id-ordered index, and
 * controlled through Covia's Job tools.
 */
class JobListTest {

	private static final long TIMEOUT_SECONDS = 30;

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;
	private static String userDID;
	private static Venue user;
	private static long before;
	private static String completed, failed, agentJob;
	/** Still running for every test, the last job the user started. */
	private static Job running;

	@BeforeAll
	static void boot() throws Exception {
		venue = shared.venue();
		userDID = Identity.of("jobs-owner").userDID(venue.did());
		user = venue.clientAs(userDID);
		new ChatSession(user, new AppConfig.Chat("jobs-agent", AppConfig.DEFAULT_OPERATION,
			AppConfig.ECHO_LLM_OPERATION, "Echo the user.")).withCaps(covia.venue.Config.UNRESTRICTED).ensureAgent(); // its own jobs call the test adapter

		before = System.currentTimeMillis();
		completed = finish(user.invoke("v/test/ops/echo", Maps.of("message", "hello")));
		Job error = user.invoke("v/test/ops/error", Maps.of("message", "it broke")).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertThrows(ExecutionException.class, () -> error.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
		failed = error.getID().toHexString();
		Job byAgent = venue.engine().jobs().invokeOperation("v/test/ops/echo", Maps.of("message", "from the agent"),
			venue.engine().context(Strings.create(userDID), Strings.create(userDID + ":g:jobs-agent")));
		byAgent.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		agentJob = byAgent.getID().toHexString();
		running = user.invoke("v/test/ops/never", Maps.empty()).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/** Ends the job left running, so the shared venue closes with none of this class's work in flight. */
	@AfterAll
	static void endRunning() throws Exception {
		if (running == null) return;
		user.cancelJob(running.getID());
		running.future().handle((result, failure) -> null).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	@Test
	void readingTheJobsLeavesNoJob() {
		long recorded = RecordedJobs.of(venue, userDID);
		Index<Blob, ACell> index = jobs();
		JobList.View all = JobList.view(index, userDID, Filter.ALL, System.currentTimeMillis(), 0);
		for (int row = 0; row < all.size(); row++) assertNotNull(all.job(row));
		assertEquals(recorded, RecordedJobs.of(venue, userDID), "looking leaves no job record");
	}

	@Test
	void allJobsShowNewestFirst() {
		JobList.View all = view(Filter.ALL);
		assertEquals(all.total(), all.size(), "no filter shows every job");
		assertTrue(all.size() >= 4);
		for (int row = 1; row < all.size(); row++) {
			assertTrue(all.job(row - 1).id().compareTo(all.job(row).id()) > 0, "newest first");
		}
		assertEquals(running.getID().toHexString(), all.job(0).id(), "the last one started is on top");
	}

	@Test
	void statusGroupsSelectTheirJobs() {
		JobList.View failures = view(new Filter(EnumSet.of(Group.FAILED), null, Range.ALL));
		int row = failures.rowOf(failed);
		assertTrue(row >= 0, "the failed job is there");
		assertNotNull(failures.job(row).error(), "with the reason");
		assertEquals(-1, failures.rowOf(completed), "a completed one is not");
		for (int r = 0; r < failures.size(); r++) assertEquals(Group.FAILED, failures.job(r).group());

		JobList.View active = view(new Filter(EnumSet.of(Group.ACTIVE), null, Range.ALL));
		assertTrue(active.rowOf(running.getID().toHexString()) >= 0, "the job still running is active");
		assertEquals(-1, active.rowOf(completed), "a finished one is not");

		JobList.View either = view(new Filter(EnumSet.of(Group.FAILED, Group.COMPLETED), null, Range.ALL));
		assertTrue(either.rowOf(failed) >= 0 && either.rowOf(completed) >= 0, "groups combine");
	}

	@Test
	void thePagesOneStatusChoiceIsOneGroupOrAll() {
		JobList.View any = view(Filter.of(null, null, Range.ALL));
		assertEquals(view(Filter.ALL).size(), any.size(), "no status chosen shows every job");
		assertTrue(any.rowOf(failed) >= 0 && any.rowOf(completed) >= 0);

		JobList.View failures = view(Filter.of(Group.FAILED, null, Range.ALL));
		assertTrue(failures.rowOf(failed) >= 0, "the chosen status's job is there");
		assertEquals(-1, failures.rowOf(completed), "another status's is not");
	}

	@Test
	void whoStartedItIsReadFromTheCaller() {
		JobList.View agents = view(new Filter(null, Starter.AGENTS, Range.ALL));
		assertEquals(1, agents.size());
		assertEquals(agentJob, agents.job(0).id());
		assertEquals("jobs-agent", agents.job(0).agent());
		JobList.View mine = view(new Filter(null, Starter.YOU, Range.ALL));
		assertEquals(-1, mine.rowOf(agentJob));
		assertTrue(mine.rowOf(completed) >= 0);
	}

	/**
	 * A run a schedule started is the schedule's alone, not also its maker's,
	 * and is named after the pending event Covia's record points at. A
	 * principal of its own, so its jobs change no other test's.
	 */
	@Test
	void aScheduledRunIsTheSchedulesAndNamedAfterIt() throws Exception {
		String did = Identity.of("jobs-scheduled").userDID(venue.did());
		Venue client = venue.clientAs(did);
		String handle = Schedule.schedule(client, "v/test/ops/echo", Maps.of("message", "on time"), 3_600_000L, 3_600_000L, true);
		Schedule.runNow(client, handle, TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS));

		JobList.View scheduled = view(did, new Filter(null, Starter.SCHEDULE, Range.ALL));
		assertEquals(1, scheduled.size(), "only the run the schedule started");
		JobList.Job run = scheduled.job(0);
		assertEquals("v/test/ops/echo", run.operation());
		assertEquals(Starter.SCHEDULE, run.startedBy());
		assertEquals(Starter.YOU, run.starter(), "it is still its maker's job");
		JobList.View mine = view(did, new Filter(null, Starter.YOU, Range.ALL));
		assertEquals(-1, mine.rowOf(run.id()), "and is not counted as started by them");
		assertTrue(mine.size() >= 2, "scheduling and running it now were");
		for (int row = 0; row < mine.size(); row++) assertNull(mine.job(row).schedule());

		java.util.List<Schedule.Event> pending = Schedule.list(client);
		assertEquals(pending.get(0).title(), Schedule.titleOf(pending, run.schedule()), "the event that started it");
		assertNull(Schedule.titleOf(pending, run.schedule().substring(2)), "only a whole id names an event");
		assertNull(Schedule.titleOf(java.util.List.of(), run.schedule()), "a schedule that has gone");
		assertTrue(Schedule.cancel(client, handle));
	}

	@Test
	void aTimeRangeSeeksTheIdOrderedIndex() {
		long now = System.currentTimeMillis();
		Index<Blob, ACell> index = jobs();
		assertEquals(0, JobList.view(index, userDID, new Filter(null, null, Range.TODAY), now, now + 60_000).size(),
			"nothing was started after a time still to come");
		JobList.View today = JobList.view(index, userDID, new Filter(null, null, Range.TODAY), now, before);
		assertTrue(today.rowOf(completed) >= 0 && today.rowOf(running.getID().toHexString()) >= 0,
			"everything started since then");
		assertTrue(covia.grid.Job.lowestIDAt(before).compareTo(Blob.fromHex(completed)) <= 0, "an id is at or after its time's bound");
	}

	/**
	 * A principal of its own, so neither its job nor the cancel's changes what
	 * the other tests see, whatever order they run in.
	 */
	@Test
	void aRunningJobIsCancelled() throws Exception {
		String did = Identity.of("jobs-cancelled").userDID(venue.did());
		Venue client = venue.clientAs(did);
		Job job = client.invoke("v/test/ops/never", Maps.empty()).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		String id = job.getID().toHexString();
		JobList.Job shown = view(did, Filter.ALL).job(view(did, Filter.ALL).rowOf(id));
		assertTrue(shown.canCancel() && shown.active() && !shown.finished());
		JobList.cancel(client, id);
		assertThrows(Exception.class, () -> job.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
			"the cancelled job ends");
		JobList.Job after = view(did, Filter.ALL).job(view(did, Filter.ALL).rowOf(id));
		assertEquals(Group.CANCELLED, after.group(), String.valueOf(after.status()));
		assertFalse(after.canCancel(), "and can't be cancelled again");
	}

	private static JobList.View view(Filter filter) {
		return view(userDID, filter);
	}

	private static JobList.View view(String did, Filter filter) {
		return JobList.view(venue.jobs(did).getAll(), did, filter, System.currentTimeMillis(), 0);
	}

	private static String finish(java.util.concurrent.CompletableFuture<Job> submitted) throws Exception {
		Job job = submitted.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		job.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		return job.getID().toHexString();
	}

	/**
	 * The Jobs page holds one Jobs handle, and the detail one JobRecord, for as
	 * long as they are open, and reads them as the watcher does: a handle taken
	 * before the principal has any record sees their first job, its record
	 * handle sees the job change, and a job that isn't there reads as null. A
	 * principal of its own, so no other test sees its job.
	 */
	@Test
	void theComponentHandlesTheJobsPageHoldsStayLive() throws Exception {
		String did = Identity.of("jobs-handles").userDID(venue.did());
		Jobs jobs = venue.jobs(did);
		Index<Blob, ACell> none = Watcher.valueOf(jobs);
		assertTrue(none == null || none.count() == 0, "no jobs before the principal has a record");

		Venue client = venue.clientAs(did);
		Job job = client.invoke("v/test/ops/never", Maps.empty()).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		Blob id = job.getID();
		assertTrue(Watcher.valueOf(jobs).containsKey(id), "the handle taken earlier sees the new job");
		JobRecord record = jobs.at(id);
		assertEquals(Group.ACTIVE, JobList.project(id, RT.ensureMap(Watcher.valueOf(record)), did).group());

		JobList.cancel(client, id.toHexString());
		assertThrows(Exception.class, () -> job.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
		JobList.Job seen = JobList.project(id, RT.ensureMap(Watcher.valueOf(record)), did);
		assertEquals(Group.CANCELLED, seen.group(), "the record handle sees the change");
		assertEquals(JobList.find(Watcher.valueOf(jobs), did, id.toHexString()), seen);

		assertNull(Watcher.valueOf(jobs.at(Blob.fromHex("00000000000000000000000000000000"))), "a missing job reads as null");
	}

	/** The principal's job index, from their Jobs lattice component. */
	private static Index<Blob, ACell> jobs() {
		return venue.jobs(userDID).getAll();
	}
}
