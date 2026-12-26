package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.adapter.AAdapter;
import covia.api.Fields;
import covia.exception.JobFailedException;
import covia.grid.HexId;
import covia.grid.Job;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * An operation of Tau's that runs another its caller names keeps in its job
 * record nothing the other declares secret, as Covia's own do
 * ({@link TauAdapter#passesOn}), and still answers its caller in full.
 */
class PassedInputTest {

	private static final long TIMEOUT_MILLIS = 30_000;
	private static final String SECRET = "made-up-value";
	private static final AString VALUE = Strings.create("value");
	private static final AString CONFIG = Strings.create("config");
	private static final AString SET = Strings.create("v/ops/secret/set");
	private static final String CONFIGURE = "v/ops/venue/adapter/configure";
	private static final String GRID_RUN = "v/ops/grid/run";

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;
	private static Engine engine;
	private static AString userDID;
	private static RequestContext user;

	/** Takes any configuration, and does nothing. */
	private static final class Configured extends AAdapter {
		static final String NAME = "tau-passed-test";
		@Override public String getName() { return NAME; }
		@Override public String getDescription() { return "Takes any configuration"; }
		@Override public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
			return CompletableFuture.completedFuture(input);
		}
	}

	@BeforeAll
	static void boot() throws Exception {
		venue = shared.venue();
		engine = venue.engine();
		userDID = Strings.create(Identity.of("passed-input-owner").userDID(venue.did()));
		user = RequestContext.of(userDID);
		venue.clientAs(userDID.toString());
		engine.getVenueState().users().ensure(userDID);
		Gods.ensureAll(venue, SharedVenue.GOD_LLM);
		engine.registerAdapter(new Configured());
	}

	private static AMap<AString, ACell> passing(Object operation, ACell input) {
		return Maps.of(Fields.OPERATION, Strings.create(operation.toString()), Fields.INPUT, input);
	}

	private static AMap<AString, ACell> secret(String name) {
		return Maps.of(Fields.NAME, name, VALUE, SECRET);
	}

	private static AMap<AString, ACell> setFor(String name) {
		return passing(SET, secret(name)).assoc(Strings.create("user"), userDID);
	}

	private static RequestContext as(String god) {
		return GodContexts.of(venue, god);
	}

	/** Runs {@code op} to its end, either way. */
	private static Job ended(String op, ACell input, RequestContext ctx) {
		Job job = engine.jobs().invokeOperation(op, input, ctx);
		try {
			job.awaitResult(TIMEOUT_MILLIS);
		} catch (JobFailedException e) {
			// its record is what matters
		}
		assertTrue(job.isFinished());
		return job;
	}

	/** The record {@code job} left in {@code account}, checked to hold the secret nowhere. */
	private static AMap<AString, ACell> record(Job job, AString account) {
		AMap<AString, ACell> record = engine.getVenueState().users().user(account).jobs().getRecord(job.getID());
		assertNotNull(record);
		assertFalse(record.toString().contains(SECRET), record.toString());
		return record;
	}

	private static String stored(String name) {
		return RT.getIn(engine.jobs().runOperation("v/ops/secret/extract", Maps.of(Fields.NAME, name), user).join(), VALUE).toString();
	}

	@Test
	void aRunBridgeHidesWhatTheOperationItRunsDeclares() {
		Job job = ended(Odin.OP_RUN, setFor("PASSED_ONE"), as(Odin.AGENT_ID));
		assertNull(job.getErrorMessage());
		assertEquals(setFor("PASSED_ONE").assoc(Fields.INPUT, secret("PASSED_ONE").assoc(VALUE, Fields.HIDDEN)),
			record(job, engine.getDIDString()).get(Fields.INPUT), "only the secret is hidden");
		assertEquals(SECRET, stored("PASSED_ONE"), "the operation got the real value");
	}

	@Test
	void aBridgeInsideAnotherOperationIsFollowed() {
		Job job = ended(GRID_RUN, passing(GRID_RUN, passing(Odin.OP_RUN, setFor("PASSED_TWO"))), as(Odin.AGENT_ID));
		assertNull(job.getErrorMessage());
		ACell input = record(job, engine.getDIDString()).get(Fields.INPUT);
		assertEquals(Fields.HIDDEN, RT.getIn(input, Fields.INPUT, Fields.INPUT, Fields.INPUT, VALUE));
		assertEquals(Strings.create("PASSED_TWO"), RT.getIn(input, Fields.INPUT, Fields.INPUT, Fields.INPUT, Fields.NAME));
		assertEquals(SECRET, stored("PASSED_TWO"));
	}

	@Test
	void theOutputIsHiddenInTheRecordAndInTheReportButNotFromTheCaller() {
		AMap<AString, ACell> config = Maps.of("key", SECRET);
		AMap<AString, ACell> run = passing(CONFIGURE, Maps.of(Fields.NAME, Configured.NAME, CONFIG, config))
			.assoc(Strings.create("reason"), Strings.create("Testing what is recorded."));
		for (String op : new String[] { Eir.OP_RUN, GRID_RUN }) {
			Job job = ended(op, op.equals(GRID_RUN) ? passing(Eir.OP_RUN, run) : run, as(Eir.AGENT_ID));
			assertNull(job.getErrorMessage());
			ACell answer = job.awaitResult(TIMEOUT_MILLIS);
			assertEquals(config, RT.getIn(answer, CONFIG), "the caller gets the answer");
			AMap<AString, ACell> record = record(job, engine.getDIDString());
			assertEquals(Fields.HIDDEN, RT.getIn(record, Fields.OUTPUT, CONFIG));
			assertEquals(Strings.create(Configured.NAME), RT.getIn(record, Fields.OUTPUT, Fields.NAME), "the rest is kept");

			// Odin's task, which carries the report. It may already have ended, so read it as the venue:
			// without a caller, getJobData finds only live jobs.
			ACell id = RT.getIn(answer, "report", "id");
			AMap<AString, ACell> report = engine.jobs().getJobData(HexId.parse(id), engine.venueContext());
			assertNotNull(report);
			assertTrue(report.toString().contains(Configured.NAME), "it says what was changed: " + report);
			assertTrue(report.toString().contains(Fields.HIDDEN.toString()));
			assertFalse(report.toString().contains(SECRET), report.toString());
		}
	}

	/** Who may not use the bridge learns nothing of what it would run, and leaves nothing of what they sent. */
	@Test
	void whatARefusedRunWasGivenIsHiddenWhole() {
		Job job = ended(Odin.OP_RUN, setFor("PASSED_THREE"), user);
		assertNotNull(job.getErrorMessage());
		assertEquals(setFor("PASSED_THREE").assoc(Fields.INPUT, Fields.HIDDEN), record(job, userDID).get(Fields.INPUT));

		AMap<AString, ACell> elsewhere = setFor("PASSED_THREE").assoc(Strings.create("user"), Strings.create("did:key:zNobody"));
		assertEquals(Fields.HIDDEN, RT.getIn(record(ended(Odin.OP_RUN, elsewhere, as(Odin.AGENT_ID)), engine.getDIDString()),
			Fields.INPUT, Fields.INPUT), "nor in a namespace no god may enter");
		assertEquals(Fields.HIDDEN, RT.getIn(record(ended(Odin.OP_RUN, passing("v/ops/no/such", secret("X")), as(Odin.AGENT_ID)),
			engine.getDIDString()), Fields.INPUT, Fields.INPUT), "nor for an operation that isn't there");
	}

	@Test
	void aSeedGivenInsteadOfAReferenceIsRefusedAndNotKept() {
		AMap<AString, ACell> sign = passing("v/ops/convex/sign", Maps.of("seed", SECRET, VALUE, "x"))
			.assoc(Strings.create("user"), userDID).assoc(Strings.create("reason"), Strings.create("Testing."));
		Job job = ended(Njord.OP_RUN, sign, as(Njord.AGENT_ID));
		assertNotNull(job.getErrorMessage());
		assertEquals(Fields.HIDDEN, RT.getIn(record(job, engine.getDIDString()), Fields.INPUT, Fields.INPUT));
	}

	@Test
	void aGateCalledByHandHidesTheCallItIsToldOf() {
		AMap<AString, ACell> told = passing(SET, secret("PASSED_FOUR")).assoc(Fields.CALLER, userDID);
		for (String gate : new String[] { "v/ops/tau/confirm-change", "v/ops/brightside/confirm-model" }) {
			assertEquals(told.assoc(Fields.INPUT, secret("PASSED_FOUR").assoc(VALUE, Fields.HIDDEN)),
				record(ended(gate, told, user), userDID).get(Fields.INPUT), gate);
		}
	}

	/** A new operation of Tau's that takes another and its input can't be forgotten. */
	@Test
	void everyOperationTakingAnotherAndItsInputSaysSo() {
		List<String> silent = new ArrayList<>();
		int found = 0;
		for (String root : new String[] { "tau", "brightside", "treasury", "moltbook", "room", "mcp-servers" }) {
			AMap<AString, ACell> ops = RT.ensureMap(engine.resolvePath(Strings.create("v/ops/" + root), engine.venueContext()));
			assertNotNull(ops, root);
			for (var e : ops.entrySet()) {
				AMap<AString, ACell> meta = RT.ensureMap(e.getValue());
				AMap<AString, ACell> fields = RT.ensureMap(RT.getIn(meta, Fields.OPERATION, Fields.INPUT, Fields.PROPERTIES));
				if (fields == null || !fields.containsKey(Fields.INPUT) || !fields.containsKey(Fields.OPERATION)) continue;
				found++;
				AAdapter adapter = engine.getAdapter(AAdapter.getAdapterName(meta));
				if (adapter.passesOn(user, meta, passing(SET, secret("X"))) == null) silent.add(root + "/" + e.getKey());
			}
		}
		assertTrue(found >= 2 * (Gods.ALL.size() + 2), "the bridges and gates under both names, found " + found);
		assertEquals(List.of(), silent);
	}
}
