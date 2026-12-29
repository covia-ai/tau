package tau;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import convex.core.data.MapEntry;
import convex.core.data.Strings;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Principals;
import covia.grid.Venue;
import covia.venue.User;
import covia.venue.Users;

/**
 * A principal's jobs, as the Jobs page shows them: their {@code j/} index, the
 * Covia {@code Jobs} lattice component, read straight from the in-process
 * lattice, and viewed newest first through a {@link Filter}.
 *
 * <p>The index is keyed by job id, and ids rise with creation time, a
 * contract of Covia's ({@link covia.grid.Job#lowestIDAt}). So a time range is
 * a {@link Index#seek} for its lower bound, and a row is a
 * position counted back from the end: a {@link View} finds its rows without
 * reading the records, unless a status or starter filter needs to look at each
 * one, and then only at those two fields. A row's {@link Job} summary is
 * projected only when something asks for it, so a long history costs what is
 * on screen.
 *
 * <p>{@link #from} reads the index the same way for the jobs operation
 * ({@link JobsOperation}).
 *
 * <p>Looking is a read and leaves no job record. {@link #cancel},
 * {@link #pause}, {@link #resume} and {@link #message} are actions through
 * Covia's Job tools, as the principal, and leave one each. {@link #stop}
 * cancels with a reason, through the engine's authorised cancel, since the
 * Job tools take none; it leaves no record of its own.
 */
public final class JobList {

	static final String OP_CANCEL = "v/ops/job/cancel";
	static final String OP_PAUSE = "v/ops/job/pause";
	static final String OP_RESUME = "v/ops/job/resume";
	static final String OP_MESSAGE = "v/ops/job/message";
	/** Covia's operation that adds a message to an agent's task. */
	static final String OP_AGENT_MESSAGE = "v/ops/agent/message";
	/** Covia's own operations that send a message to an agent elsewhere over A2A. */
	public static final java.util.Set<String> A2A_SENDS = java.util.Set.of("v/ops/a2a/send", "v/ops/a2a/raw/send");
	private static final AString K_PROGRESS = Strings.intern("progress");
	private static final long TIMEOUT_SECONDS = 30;
	private static final AString K_OWNER = Strings.intern("owner");
	private static final AString K_PARENT = Strings.intern("parent");
	private static final AString K_TOKENS = Strings.intern("tokens");
	private static final AString K_TOTAL = Strings.intern("total");

	private JobList() {
	}

	/** How a job stands, grouped as the owner thinks of it. */
	public enum Group {
		/** Queued, running or paused. */
		ACTIVE("Active", "PENDING", "STARTED", "PAUSED"),
		/** Asked the owner something. */
		WAITING("Waiting on you", "INPUT_REQUIRED", "AUTH_REQUIRED"),
		FAILED("Failed", "FAILED", "REJECTED"),
		COMPLETED("Completed", "COMPLETE"),
		CANCELLED("Cancelled", "CANCELLED");

		public final String label;
		private final Set<String> statuses;

		Group(String label, String... statuses) {
			this.label = label;
			this.statuses = Set.of(statuses);
		}

		/** The group of {@code status}, or null for one Covia adds later. */
		public static Group of(String status) {
			if (status == null) return null;
			for (Group g : values()) if (g.statuses.contains(status)) return g;
			return null;
		}
	}

	/**
	 * What started a job. A job's {@link Job#starter} is whose it is, read from
	 * its {@code caller}, and never {@link #SCHEDULE}; {@link Job#startedBy}
	 * and a {@link Filter} put a run a scheduled event started under
	 * {@link #SCHEDULE} alone, whoever made the schedule.
	 */
	public enum Starter {
		YOU("You"),
		/** One of the principal's agents ({@code <owner>:g:<agent>}). */
		AGENTS("Your agents"),
		/** A scheduled event, which Covia names in the record's {@code schedule}. */
		SCHEDULE("A schedule"),
		/** Anyone else acting for the principal: a god, a delegate, another user with a grant. */
		OTHERS("Others");

		public final String label;

		Starter(String label) {
			this.label = label;
		}

		static Starter of(String caller, String owner) {
			if (caller == null || caller.equals(owner)) return YOU;
			return Ids.agentOf(owner, caller) != null ? AGENTS : OTHERS;
		}

		/** What started the job of {@code record}: a schedule if it names one, else its caller. */
		static Starter of(AMap<AString, ACell> record, String owner) {
			return (record.get(Fields.SCHEDULE) != null) ? SCHEDULE : of(str(record.get(Fields.CALLER)), owner);
		}
	}

	/** How far back to look. */
	public enum Range {
		TODAY("Today"), WEEK("This week"), ALL("All time");

		public final String label;

		Range(String label) {
			this.label = label;
		}

		/** The earliest creation time this range admits, 0 for no bound; {@code midnight} starts today. */
		long since(long now, long midnight) {
			return switch (this) {
				case TODAY -> midnight;
				case WEEK -> now - TimeUnit.DAYS.toMillis(7);
				case ALL -> 0;
			};
		}
	}

	/** What to show: the groups (empty for all), who started them (null for anyone), and the time range. */
	public record Filter(Set<Group> groups, Starter starter, Range range) {
		public static final Filter ALL = new Filter(EnumSet.noneOf(Group.class), null, Range.ALL);

		public Filter {
			groups = (groups == null || groups.isEmpty()) ? EnumSet.noneOf(Group.class) : EnumSet.copyOf(groups);
		}

		/** The jobs in {@code group}, or in every group when it is null — one status at a time, as the Jobs page offers. */
		public static Filter of(Group group, Starter starter, Range range) {
			return new Filter((group == null) ? null : EnumSet.of(group), starter, range);
		}

		boolean readsRecords() {
			return !groups.isEmpty() || starter != null;
		}

		boolean admits(AMap<AString, ACell> record, String owner) {
			if (!groups.isEmpty() && !groups.contains(Group.of(str(record.get(Fields.STATUS))))) return false;
			return starter == null || starter == Starter.of(record, owner);
		}
	}

	/**
	 * One job, summarised for a row: the record and what is read from it.
	 *
	 * @param id        the job id, in hex
	 * @param created   when it was submitted, epoch millis
	 * @param updated   when its record last changed, epoch millis (0 if never)
	 * @param name      the operation's display name, else its reference
	 * @param operation the operation it invoked, as invoked
	 * @param status    its Covia status
	 * @param purpose   what it is for in words, the task or message it handed an agent, or null
	 * @param starter   whose it is, by its caller
	 * @param caller    the principal that started it
	 * @param agent     the agent that ran it or asked for it, or null
	 * @param session   the agent conversation it worked in, or null
	 * @param error     why it failed, or null
	 * @param parent    the job it ran inside, in hex, or null for a top-level job
	 * @param tokens    the model tokens it used, 0 when none were measured
	 * @param record    the whole record, for the detail view
	 */
	/** The operation name a person answering a request sees: Covia's own name stays everywhere else. */
	static final String HITL_REQUEST = "HITL Request";
	/** The name of the operation that sends an answer from the Inbox. */
	static final String HITL_RESPOND = "HITL Respond";

	/**
	 * An operation's name as a screen shows it: a request for your answer
	 * reads "Question for you (HITL request)", and your answer to one "Your
	 * answer (HITL response)". Only what is drawn changes;
	 * the operation, the record, and every API value keep Covia's name.
	 */
	public static String onScreen(String name) {
		if (HITL_RESPOND.equals(name)) return "Your answer (HITL response)";
		return HITL_REQUEST.equals(name) ? "Question for you (HITL request)" : name;
	}

	public record Job(String id, long created, long updated, String name, String operation, String status,
			String purpose, Starter starter, String caller, String agent, String session, String error,
			String parent, long tokens, AMap<AString, ACell> record) {

		public Group group() {
			return Group.of(status);
		}

		/**
		 * The id of the scheduled event that started it, in hex, or null when
		 * none did. A job it started in turn names its {@link #parent} instead.
		 */
		public String schedule() {
			return (record == null) ? null : Ids.text(record.get(Fields.SCHEDULE));
		}

		/** What started it: a schedule if one did, else {@link #starter}. */
		public Starter startedBy() {
			return (schedule() != null) ? Starter.SCHEDULE : starter;
		}

		/**
		 * Its title on screen: the first line of what it is for when it says,
		 * else its operation's name as the screen words it ({@link #onScreen}). Key-like text is masked and a long line cut
		 * ({@link KeyShapes#titleLine}).
		 */
		public String title() {
			if (purpose == null) return onScreen(name);
			return KeyShapes.titleLine(purpose, TITLE_LIMIT);
		}

		/** The most characters of a job's title, so a long first line fits a row, a breadcrumb or a dialog. */
		static final int TITLE_LIMIT = 80;

		/** Whether it is still going: queued, running or paused. */
		public boolean active() {
			return group() == Group.ACTIVE;
		}

		/** Whether it has finished one way or another, so nothing more will happen to it. */
		public boolean finished() {
			Group g = group();
			return g == Group.FAILED || g == Group.COMPLETED || g == Group.CANCELLED;
		}

		public boolean canPause() {
			return "STARTED".equals(status) || "PENDING".equals(status);
		}

		public boolean canResume() {
			return "PAUSED".equals(status);
		}

		/** Cancellable while not finished as Covia counts it. */
		public boolean canCancel() {
			return !finished();
		}

		/** Whether it waits for the owner: for an answer, or to sign in somewhere. */
		public boolean waiting() {
			return group() == Group.WAITING;
		}

		/** Whether what it waits for is leave to go on somewhere (signing in, giving permission), not an answer in words. */
		public boolean needsLeave() {
			return "AUTH_REQUIRED".equals(status);
		}

		/** The adapter that runs it, as its record names it, without the operation's own part; null when it names none. */
		private String adapter() {
			String named = str(record.get(Fields.ADAPTER));
			if (named == null) return null;
			int colon = named.indexOf(':');
			return (colon < 0) ? named : named.substring(0, colon);
		}

		/** Whether it is a question put to the owner's Inbox, which is answered there and takes no message. */
		public boolean inboxQuestion() {
			return "hitl".equals(adapter()) || (operation != null && operation.endsWith("/hitl/request"));
		}

		/**
		 * Whether this venue itself sent a message to an agent elsewhere over
		 * A2A in this job: a chat or task with one of the owner's agents, or
		 * Covia's own A2A send. Only then is the failure code this venue's own
		 * account of how far the message got; a job followed on another venue
		 * carries that venue's.
		 */
		public boolean sentToAgentHere() {
			if (RT.getIn(record, "delegation", "remoteId") != null) return false;
			return askedAnAgent() || (operation != null && A2A_SENDS.contains(operation));
		}

		/** Whether Covia's agent adapter runs it: an agent was asked, in a chat or by a task. */
		private boolean askedAnAgent() {
			return "agent".equals(adapter()) || (adapter() == null && operation != null
				&& (operation.endsWith("/agent/request") || operation.endsWith("/agent/chat")));
		}

		/** The full address of the agent that was asked, which reaches it under whoever's account it is; null when no agent was. */
		public String agentAddress() {
			return askedAnAgent() ? str(record.get(Fields.ADDRESS)) : null;
		}

		/** Whether it is a task handed to an agent, not a chat with one: the agent's task then takes its messages. */
		public boolean agentTask() {
			if (agentAddress() == null) return false;
			String named = str(record.get(Fields.ADAPTER));
			boolean chat = (named != null && named.endsWith(":chat")) || (operation != null && operation.endsWith("/chat"));
			return !chat;
		}

		/**
		 * What a waiting job says it waits for, as whoever runs it put it (its
		 * record's progress message, read as Covia reads it), with anything
		 * shaped like a key masked; null when it is not waiting or says nothing.
		 * Covia marks a job waiting a moment before it writes the words, so an
		 * earlier progress line can show until the record is next read.
		 */
		public String question() {
			if (!waiting()) return null;
			String asked = covia.grid.Job.progressMessage(record.get(K_PROGRESS));
			return (asked == null || asked.isBlank()) ? null : KeyShapes.maskKeys(asked);
		}

		/** Whether it can be sent a message: it is still going or waiting, and something would receive it. */
		public boolean canMessage() {
			// An agent's job with no address has nowhere a message would be kept.
			return !finished() && !inboxQuestion() && !(askedAnAgent() && agentAddress() == null);
		}

		/** How long it ran, or has run so far at {@code now}. */
		public long elapsed(long now) {
			long end = finished() && updated > 0 ? updated : now;
			return Math.max(0, end - created);
		}
	}

	/**
	 * The rows a {@link Filter} selects from one snapshot of the index, newest
	 * first. Rows are positions in the index: the whole time range counted back
	 * from the end when no record needs reading, else the matching positions,
	 * found by reading only each record's status and caller. Immutable.
	 */
	public static final class View {
		private final Index<Blob, ACell> index;
		private final String owner;
		private final long newest;
		private final long count;
		private final long[] positions;

		private View(Index<Blob, ACell> index, String owner, long newest, long count, long[] positions) {
			this.index = index;
			this.owner = owner;
			this.newest = newest;
			this.count = count;
			this.positions = positions;
		}

		/** How many jobs it shows. */
		public int size() {
			return (int) Math.min(Integer.MAX_VALUE, count);
		}

		/** How many jobs the principal has in all, whatever the filter. */
		public long total() {
			return index.count();
		}

		/** The job on row {@code row}, newest first, projected now. */
		public Job job(int row) {
			if (row < 0 || row >= count) throw new IndexOutOfBoundsException(row);
			long position = (positions != null) ? positions[row] : newest - row;
			MapEntry<Blob, ACell> entry = index.entryAt(position);
			return project(entry.getKey(), RT.ensureMap(entry.getValue()), owner);
		}

		/** The row of job {@code id} (hex), or -1 when this view does not show it. */
		public int rowOf(String id) {
			Blob key = Blob.fromHex(id.startsWith("0x") ? id.substring(2) : id);
			if (key == null) return -1;
			long position = index.seek(key);
			if (position >= index.count() || !key.equals(index.entryAt(position).getKey())) return -1;
			if (positions == null) {
				long row = newest - position;
				return (row >= 0 && row < count) ? (int) row : -1;
			}
			// Positions run newest first, so search them in reverse order.
			int lo = 0, hi = positions.length - 1;
			while (lo <= hi) {
				int mid = (lo + hi) >>> 1;
				if (positions[mid] == position) return mid;
				if (positions[mid] > position) lo = mid + 1;
				else hi = mid - 1;
			}
			return -1;
		}
	}

	/**
	 * The rows {@code filter} selects from {@code index}, a snapshot of
	 * {@code owner}'s jobs. {@code now} and {@code midnight} (the start of today)
	 * fix the time range.
	 */
	public static View view(Index<Blob, ACell> index, String owner, Filter filter, long now, long midnight) {
		long end = index.count();
		long since = filter.range().since(now, midnight);
		long start = (since > 0) ? index.seek(covia.grid.Job.lowestIDAt(since)) : 0;
		if (!filter.readsRecords()) return new View(index, owner, end - 1, end - start, null);
		long[] matched = new long[(int) Math.min(Integer.MAX_VALUE, end - start)];
		int n = 0;
		for (long p = end - 1; p >= start; p--) {
			if (filter.admits(RT.ensureMap(index.entryAt(p).getValue()), owner)) matched[n++] = p;
		}
		return new View(index, owner, end - 1, n, Arrays.copyOf(matched, n));
	}

	/**
	 * Up to {@code limit} of {@code owner}'s jobs, oldest first: the first
	 * created at or after {@code start}, or the latest when {@code start} is 0,
	 * counting only those whose status is one of {@code statuses} (empty for
	 * any) and whose caller is {@code caller} or a principal under it, such as
	 * its agents (null for anyone). The start is a seek, as for a
	 * {@link View}; records are read only to filter and to summarise the jobs
	 * returned.
	 */
	public static List<Job> from(Index<Blob, ACell> index, String owner, long start, Set<String> statuses,
			String caller, int limit) {
		List<Job> jobs = new ArrayList<>();
		long end = index.count();
		if (start > 0) {
			for (long p = index.seek(covia.grid.Job.lowestIDAt(start)); p < end && jobs.size() < limit; p++) {
				collect(index.entryAt(p), owner, statuses, caller, jobs);
			}
			return List.copyOf(jobs);
		}
		for (long p = end - 1; p >= 0 && jobs.size() < limit; p--) {
			collect(index.entryAt(p), owner, statuses, caller, jobs);
		}
		return List.copyOf(jobs.reversed());
	}

	private static void collect(MapEntry<Blob, ACell> entry, String owner, Set<String> statuses, String caller,
			List<Job> jobs) {
		AMap<AString, ACell> record = RT.ensureMap(entry.getValue());
		if (matches(record, owner, statuses, caller)) jobs.add(project(entry.getKey(), record, owner));
	}

	/** Whether a record passes the filters; a job with no caller is the owner's own, as {@link Starter} counts it. */
	private static boolean matches(AMap<AString, ACell> record, String owner, Set<String> statuses, String caller) {
		if (record == null) return statuses.isEmpty() && caller == null;
		if (!statuses.isEmpty() && !statuses.contains(str(record.get(Fields.STATUS)))) return false;
		if (caller == null) return true;
		String c = Objects.requireNonNullElse(str(record.get(Fields.CALLER)), owner);
		return c.equals(caller) || c.startsWith(caller + ":");
	}

	/** Job {@code id} (hex) in {@code index}, {@code owner}'s jobs, summarised; null when it is not there. */
	public static Job find(Index<Blob, ACell> index, String owner, String id) {
		if (index == null || id == null) return null;
		Blob key = Blob.fromHex(id.startsWith("0x") ? id.substring(2) : id);
		MapEntry<Blob, ACell> entry = (key != null) ? index.getEntry(key) : null;
		return (entry == null) ? null : project(entry.getKey(), RT.ensureMap(entry.getValue()), owner);
	}

	/** A row's summary of one record, job {@code id} of {@code owner}'s. */
	public static Job project(Blob id, AMap<AString, ACell> record, String owner) {
		if (record == null) record = Maps.empty();
		String caller = str(record.get(Fields.CALLER));
		String operation = str(record.get(Fields.OP));
		String name = str(record.get(Fields.NAME));
		if (name == null || name.isBlank()) name = (operation != null) ? lastSegment(operation) : "Job";
		String agent = str(record.get(Fields.AGENT_ID));
		Starter starter = Starter.of(caller, str(record.get(K_OWNER)) != null ? str(record.get(K_OWNER)) : owner);
		if (agent == null && starter == Starter.AGENTS) agent = str(Principals.agentIdOf(Strings.create(caller)));
		String session = Ids.text(record.get(Fields.SESSION_ID));
		ACell parent = record.get(K_PARENT);
		return new Job(id.toHexString(), num(record.get(Fields.CREATED)), num(record.get(Fields.UPDATED)), name,
			operation, str(record.get(Fields.STATUS)), purpose(record), starter, caller, agent, session,
			str(record.get(Fields.ERROR)), Ids.text(parent),
			num(RT.getIn(record, K_TOKENS, K_TOTAL)), record);
	}

	/** What a job is for: the task or message it handed an agent, if it handed one. */
	private static String purpose(AMap<AString, ACell> record) {
		return Schedule.purpose(Maps.of(Fields.INPUT, record.get(Fields.INPUT)));
	}

	/** Cancels job {@code id} as {@code client}'s principal; an existing outcome stands. */
	public static void cancel(Venue client, String id) throws Exception {
		control(client, OP_CANCEL, Maps.of(Fields.ID, id));
	}

	/** Pauses job {@code id}, where the work supports pausing. */
	public static void pause(Venue client, String id) throws Exception {
		control(client, OP_PAUSE, Maps.of(Fields.ID, id));
	}

	/** Resumes a paused job {@code id}. */
	public static void resume(Venue client, String id) throws Exception {
		control(client, OP_RESUME, Maps.of(Fields.ID, id));
	}

	/**
	 * Delivers {@code message} to {@code job}: the answer it waits for, or more
	 * for whoever runs it. A job in which an agent was asked takes it through
	 * Covia's {@code agent:message} to that agent's address: naming the task
	 * for a task handed over, else the chat it belongs to, as the chat's own
	 * box does while a reply is on its way. Covia queues it for one of the
	 * venue's own agents and passes it on for a linked one. Any other job
	 * takes it through {@code job:message}, as the {@code content} of a
	 * message; Covia refuses it for a job that takes none.
	 */
	public static void message(Venue client, Job job, String message) throws Exception {
		Call call = messageCall(job, message);
		control(client, call.operation(), call.input());
	}

	/** An operation and its input. */
	record Call(String operation, AMap<AString, ACell> input) { }

	/** The call that delivers {@code message} to {@code job} ({@link #message}). */
	static Call messageCall(Job job, String message) {
		String address = job.agentAddress();
		if (address == null) {
			return new Call(OP_MESSAGE, Maps.of(Fields.ID, job.id(), Fields.MESSAGE, Maps.of("content", message)));
		}
		AMap<AString, ACell> input = Maps.of(Fields.AGENT_ID, address, Fields.MESSAGE, message);
		if (job.agentTask()) input = input.assoc(Fields.TASK_ID, Strings.create(job.id()));
		else if (job.session() != null) input = input.assoc(Fields.SESSION_ID, Strings.create(job.session()));
		return new Call(OP_AGENT_MESSAGE, input);
	}

	private static void control(Venue client, String op, AMap<AString, ACell> input) throws Exception {
		client.invoke(op, input).get(TIMEOUT_SECONDS, TimeUnit.SECONDS).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	private static String lastSegment(String op) {
		int slash = op.lastIndexOf('/');
		return (slash >= 0 && slash < op.length() - 1) ? op.substring(slash + 1) : op;
	}

	private static String str(ACell c) {
		return (c instanceof AString s) ? s.toString() : null;
	}

	private static long num(ACell c) {
		return (c instanceof CVMLong l) ? l.longValue() : 0;
	}
}
