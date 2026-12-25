package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Job;
import covia.grid.Status;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;

/**
 * Tau's own Inbox asks across a restart, on a persistent store: a bridge
 * approval and a web card whose waiting call ended with the last run are
 * closed by the next launch, keeping their records with the reason, while a
 * web note and an agent's own ask stay open and can still be answered.
 */
class OwnAsksRestartTest {

	@Test
	void aLaunchClosesTheAsksWhoseWaiterEndedWithTheLastRun() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			var config = SharedVenue.config(directory.path())
				.assoc(covia.venue.Config.STORE, Strings.create(directory.path().resolve("venue.etch").toString()));
			String owner;
			Blob approval, marked, raised, earlier, card, note, agents, agentsMarked, agentsWeb;
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				Engine engine = venue.engine();
				owner = Identity.of("restart-owner").userDID(venue.did());
				engine.getVenueState().users().ensure(owner);
				RequestContext me = RequestContext.of(Strings.create(owner));
				CompletableFuture<Void> waiting = OwnerApproval.ask(engine, me, "Odin", "v/ops/user/create",
					Maps.of("did", "did:key:someone"));
				approval = latest(engine, owner);
				assertEquals(OwnAsks.APPROVAL, OwnAsks.open(engine, Strings.create(owner)).get(0).marked("kind"),
					"marked, not only known by its shape");
				assertTrue(!waiting.isDone(), "the bridge waits for the answer");
				// Known by its mark alone, which the launch reads before any job is restored.
				marked = raise(engine, me, OwnAsks.mark(Hitl.request("Overwrite notes.md?").description("Marked only")
					.ask(Hitl.approval("ok", "Allow it?")).build(), OwnAsks.CHANGE));
				// As the change gate raises one now: as the agent, its route saying it is Tau's.
				AString did = Strings.create(owner);
				engine.jobs().invokeInternal("v/ops/agent/create", Maps.of("agentId", "asker", "config",
					Maps.of("caps", tau.model.AgentPermissions.ASSISTANT)), engine.requestContext(did, null))
					.get(10, java.util.concurrent.TimeUnit.SECONDS);
				RequestContext agent = engine.context(did, covia.grid.Principals.agentDID(did, Strings.create("asker")));
				ACell own = OwnAsks.mark(Hitl.request("Shall I?").description("Marked by whoever asks")
					.ask(Hitl.approval("ok", "Allow it?")).build(), OwnAsks.CHANGE);
				raised = raise(engine, OwnAsks.raising(agent), own);
				earlier = raise(engine, agent, own);
				// What an agent asks in a turn of its own comes by a route, which the venue writes.
				RequestContext turn = agent.via(Strings.create("agent"), Maps.empty());
				agentsMarked = raise(engine, turn, own);
				agentsWeb = raise(engine, turn, Hitl.request("Open a page?").description("An agent's own")
					.ask(Hitl.choice(WebGateway.ASK, "https://example.org/").option(WebGateway.ONCE, "Allow once")).build());
				card = raise(engine, me, Hitl.request("Open a page on example.org?").description("A web card")
					.ask(Hitl.choice(WebGateway.ASK, "https://example.org/").required()
						.option(WebGateway.ONCE, "Allow once").option(WebGateway.BLOCK, "Block")).build());
				note = raise(engine, me, Hitl.request("A page on example.org was not opened").description("A note")
					.ask(Hitl.choice(WebGateway.ASK, "https://example.org/").option("seen", "Got it")).build());
				agents = raise(engine, me, Hitl.request("Shall I?").description("An ask of the agent's own")
					.ask(Hitl.approval("ok", "Allow it?")).build());
			}

			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				Engine engine = venue.engine();
				for (Blob closed : new Blob[] { approval, marked, raised, earlier, card }) {
					AMap<AString, ACell> record = record(engine, owner, closed);
					assertEquals(Hitl.CANCELLED, record.get(Hitl.STATUS), "closed, the record kept");
					assertEquals(OwnAsks.RESTARTED, RT.getIn(record, Hitl.RESPONSE, Hitl.COMMENT).toString());
					assertNotNull(record.get(Hitl.TITLE), "what was asked is kept");
					assertEquals(Status.CANCELLED, engine.jobs().getJobData(closed, RequestContext.of(Strings.create(owner))).get(Fields.STATUS));
				}
				assertEquals(Hitl.OPEN, record(engine, owner, note).get(Hitl.STATUS), "a note, as Tau left before it had notices, needs no waiter");
				assertEquals(Hitl.OPEN, record(engine, owner, agents).get(Hitl.STATUS), "an agent's own ask is left alone");
				for (Blob open : new Blob[] { agentsMarked, agentsWeb }) {
					assertEquals(Hitl.OPEN, record(engine, owner, open).get(Hitl.STATUS), "whatever it says of itself");
				}

				// The ask that stayed open still answers after the restart.
				Job job = engine.jobs().getJob(agents);
				engine.jobs().invokeOperation("v/ops/hitl/respond", Hitl.answer(agents.toHexString()).answer("ok", true).build(),
					RequestContext.of(Strings.create(owner))).awaitResult(10_000);
				ACell out = job.awaitResult(10_000);
				assertEquals(convex.core.data.prim.CVMBool.TRUE, RT.getIn(out, "answers", "ok"));
			}
		}
	}

	private static Blob raise(Engine engine, RequestContext as, ACell request) throws Exception {
		Job job = engine.jobs().invokeOperation("v/ops/hitl/request", request, as);
		await(job);
		return job.getID();
	}

	/** The newest open request in {@code owner}'s inbox, once its job is waiting. */
	private static Blob latest(Engine engine, String owner) throws Exception {
		long deadline = System.nanoTime() + 10_000_000_000L;
		while (System.nanoTime() < deadline) {
			var open = OwnAsks.open(engine, Strings.create(owner));
			if (!open.isEmpty()) {
				Blob id = open.get(open.size() - 1).id();
				await(engine.jobs().getJob(id));
				return id;
			}
			Thread.onSpinWait();
		}
		throw new AssertionError("the approval never reached the Inbox");
	}

	/** Until {@code job} waits for the owner's answer. */
	private static void await(Job job) throws Exception {
		CompletableFuture<Void> parked = new CompletableFuture<>();
		job.subscribe(j -> {
			if (Status.INPUT_REQUIRED.equals(j.getStatus()) || j.isFinished()) parked.complete(null);
		});
		if (Status.INPUT_REQUIRED.equals(job.getStatus()) || job.isFinished()) parked.complete(null);
		parked.get(10, java.util.concurrent.TimeUnit.SECONDS);
		assertEquals(Status.INPUT_REQUIRED, job.getStatus());
	}

	private static AMap<AString, ACell> record(Engine engine, String owner, Blob id) {
		return engine.getVenueState().users().user(owner).inbox().request(id).getRecord();
	}
}
