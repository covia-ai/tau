package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.token.TokenAdapter;
import covia.exception.AuthException;
import covia.exception.InvalidInputException;
import covia.venue.RequestContext;
import tau.Privilege.Who;
import tau.model.AgentPermissions;

/**
 * Whose answer to an approval request counts, and who may give one for the
 * owner: nobody to begin with, then whoever the owner's setting lets, for a
 * plain yes or no they had no hand in asking for. The agents and the gods here
 * are real ones, each making the call its message names, so who had a hand in
 * what is read from what the venue records of them.
 */
class ApprovalsTest {

	private static final String REASON = "It is only a draft, and the owner said to redo it.";

	@TempDir
	static Path home;
	private static EmbeddedVenue venue;
	private static final SteppingModel model = new SteppingModel();

	@BeforeAll
	static void boot() throws Exception {
		venue = EmbeddedVenue.launch(SharedVenue.config(home));
		venue.engine().registerAdapter(model);
		venue.tau().anyUserAsksTheGods = true; // each test is an owner of its own
		Gods.ensureAll(venue, SteppingModel.OPERATION);
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
	}

	@Test
	void aGodAnswersForTheOwnerOnceTheyLetIt() throws Exception {
		AString owner = owner("approvals-god");
		agent(owner, "worker");
		Inbox.Request card = overwrite(owner, "worker", "redo");
		tellOdin(inTau(owner), "too-soon", owner, card, true);
		assertRefused("too-soon", PrivilegeWords.choice(Privilege.APPROVALS, Who.OWNER));
		assertEquals(1, open(owner).size(), "to begin with the owner answers every one");

		app().saveWho(owner, Privilege.APPROVALS, Who.GODS);
		tellOdin(inTau(owner), "allowed", owner, card, true);
		assertEquals(0, open(owner).size(), model.result("allowed"));
		String said = requests(owner).stream().filter(r -> r.id().equals(card.id())).findFirst().orElseThrow().response().comment();
		assertTrue(said.contains(Odin.AGENT_ID) && said.contains(REASON), said);
		say(owner, "worker", "step:redo");
		assertEquals("redo", draft(owner), "and the agent's call goes ahead");
	}

	@Test
	void anAgentGetsNoAnswerToItsOwnRequestByWhoeverItAsks() throws Exception {
		AString owner = owner("approvals-own");
		app().saveWho(owner, Privilege.APPROVALS, Who.AGENTS);
		for (String id : List.of("worker", "friend", "other")) agent(owner, id);
		Inbox.Request card = overwrite(owner, "worker", "mine");
		AMap<AString, ACell> yes = answer(card, true);

		say(owner, "worker", model.step("itself", tool(Approvals.OP_ANSWER), yes));
		assertRefused("itself", Approvals.OWN_REQUEST.formatted(agentDID(owner, "worker")));

		say(owner, "worker", model.step("by-odin", tool(Odin.OP_ASK), Maps.of("request", odinAnswers("odins", owner, card, true))));
		assertRefused("odins", Approvals.OWN_REQUEST.formatted(agentDID(owner, "worker")));

		say(owner, "worker", model.step("by-friend", "agent_chat", Maps.of("agentId", "friend", "message",
			model.step("friends", tool(Approvals.OP_ANSWER), yes))));
		assertRefused("friends", Approvals.OWN_REQUEST.formatted(agentDID(owner, "worker")));

		// Two steps back is further than the records go, so nobody is taken to be clear of it.
		say(owner, "worker", model.step("by-friends-friend", "agent_chat", Maps.of("agentId", "friend", "message",
			model.step("on-to-other", "agent_chat", Maps.of("agentId", "other", "message",
				model.step("others-friends", tool(Approvals.OP_ANSWER), yes))))));
		assertRefused("others-friends", Approvals.UNTRACED);
		assertEquals(1, open(owner).size(), "it is left for the owner");

		say(owner, "other", model.step("others", tool(Approvals.OP_ANSWER), yes));
		assertEquals(0, open(owner).size(), "one with no hand in it may: " + model.result("others"));
	}

	@Test
	void whatTheOwnerApprovesInTauIsLeftToThem() throws Exception {
		AString owner = owner("approvals-in-tau");
		app().saveWho(owner, Privilege.APPROVALS, Who.GODS);
		agent(owner, "maker", Maps.of("with", "x/tau/token", "can", "tau/token/create"));
		say(owner, "maker", model.step("make", tool(TokenOperations.OP_CREATE), Maps.of("name", "phone", "access", "read-only")));
		Inbox.Request card = open(owner).get(0);
		tellOdin(inTau(owner), "not-his", owner, card, true);
		assertRefused("not-his", Approvals.OWNERS_ALONE);
		assertEquals(1, open(owner).size());
		decline(owner, card);
	}

	@Test
	void onlyAPlainYesOrNoIsAnsweredForTheOwner() throws Exception {
		AString owner = owner("approvals-plain");
		app().saveWho(owner, Privilege.APPROVALS, Who.GODS);
		RequestContext full = fullAccess(owner);
		ACell share = Maps.of("title", "Share a folder?", "asks", Vectors.of(Maps.of("id", "ok", "type", "approval", "prompt", "Share it?",
			"grants", Vectors.of(Maps.of("with", "w/shared", "can", "crud/read")))));
		ACell words = Maps.of("title", "Which day?", "asks", Vectors.of(Maps.of("id", "day", "type", "text", "prompt", "Which day?")));
		for (ACell request : List.of(share, words)) {
			var asked = venue.engine().jobs().invokeOperation("v/ops/hitl/request", request, inTau(owner));
			Inbox.Request card = open(owner).get(0);
			refused(InvalidInputException.class, () -> run(full, Approvals.OP_ANSWER, answer(card, true)));
			assertEquals(1, open(owner).size());
			decline(owner, card);
			asked.future().exceptionally(e -> null).get(20, TimeUnit.SECONDS);
		}
	}

	@Test
	void aGodNobodyCanBeSeenAskingIsRefused() throws Exception {
		AString owner = owner("approvals-untraced");
		app().saveWho(owner, Privilege.APPROVALS, Who.GODS);
		agent(owner, "worker");
		Inbox.Request card = overwrite(owner, "worker", "untraced");
		// The god's own context, with no chat or task behind it to read.
		refused(AuthException.class, () -> run(GodContexts.of(venue, Odin.AGENT_ID), Odin.OP_RUN,
			Maps.of("operation", Approvals.OP_ANSWER, "input", answer(card, true), "user", owner)));
		assertEquals(1, open(owner).size());
		// A no only stops what was asked, so whoever may answer may say it.
		run(GodContexts.of(venue, Odin.AGENT_ID), Odin.OP_RUN, Maps.of("operation", Approvals.OP_ANSWER, "input", answer(card, false), "user", owner));
		assertEquals(0, open(owner).size());
		assertEquals("old", draft(owner));
	}

	@Test
	void aYesFromOutsideTauCountsOnlyWhereTheOwnerLetsOthersAnswer() throws Exception {
		AString owner = owner("approvals-outside");
		agent(owner, "worker");
		RequestContext full = fullAccess(owner);
		Inbox.Request card = overwrite(owner, "worker", "outside");
		respond(full, card);
		say(owner, "worker", "step:outside");
		assertEquals("old", draft(owner), "a yes by the venue's own operation, through a token, is none of the owner's: " + model.result("outside"));

		app().saveWho(owner, Privilege.APPROVALS, Who.GODS);
		say(owner, "worker", "step:outside");
		respond(full, open(owner).get(0));
		say(owner, "worker", "step:outside");
		assertEquals("outside", draft(owner), "until they let others answer: " + model.result("outside"));
	}

	@Test
	void aTokenWithFullAccessAnswersWhereTheOwnerLetsOthers() throws Exception {
		AString owner = owner("approvals-full");
		agent(owner, "worker");
		RequestContext full = fullAccess(owner);
		Inbox.Request card = overwrite(owner, "worker", "for-full");
		refused(AuthException.class, () -> run(full, Approvals.OP_ANSWER, answer(card, true)));
		app().saveWho(owner, Privilege.APPROVALS, Who.GODS);
		run(full, Approvals.OP_ANSWER, answer(card, true));
		say(owner, "worker", "step:for-full");
		assertEquals("for-full", draft(owner));
	}

	// ------------------------------------------------------------------

	/** Has {@code agent} replace the owner's draft, which waits for a yes; the card it raised. */
	private static Inbox.Request overwrite(AString owner, String agent, String step) throws Exception {
		run(inTau(owner), "v/ops/covia/write", Maps.of("path", "w/draft", "value", "old"));
		say(owner, agent, model.step(step, tool("v/ops/covia/write"), Maps.of("path", "w/draft", "value", step)));
		List<Inbox.Request> open = open(owner);
		assertEquals(1, open.size(), model.result(step));
		return open.get(0);
	}

	/** Gives Odin a task, as {@code asker}, that has him answer {@code card}. */
	private static void tellOdin(RequestContext asker, String step, AString owner, Inbox.Request card, boolean yes) throws Exception {
		run(asker, Odin.OP_ASK, Maps.of("request", odinAnswers(step, owner, card, yes)));
	}

	private static String odinAnswers(String step, AString owner, Inbox.Request card, boolean yes) {
		return model.step(step, tool(Odin.OP_RUN), Maps.of("operation", Approvals.OP_ANSWER, "input", answer(card, yes),
			"user", owner, "reason", REASON));
	}

	private static AMap<AString, ACell> answer(Inbox.Request card, boolean yes) {
		return Maps.of("id", card.id(), "approve", CVMBool.create(yes), "reason", REASON);
	}

	/** Answers yes by Covia's own operation. */
	private static void respond(RequestContext ctx, Inbox.Request card) throws Exception {
		run(ctx, Inbox.OP_RESPOND, Maps.of("id", Blob.fromHex(card.id()), "outcome", "answer", "answers", Maps.of("ok", CVMBool.TRUE)));
	}

	private static void decline(AString owner, Inbox.Request card) throws Exception {
		Inbox.reject(venue.clientAs(owner.toString()), card.id(), null);
	}

	private static void say(AString owner, String agent, String message) throws Exception {
		run(inTau(owner), "v/ops/agent/chat", Maps.of("agentId", agent, "message", message));
	}

	/** The owner, as they are in Tau's own window. */
	private static RequestContext inTau(AString owner) {
		return venue.engine().requestContext(owner, null);
	}

	private static String draft(AString owner) throws Exception {
		return String.valueOf(RT.getIn(run(inTau(owner), "v/ops/covia/read", Maps.of("path", "w/draft")), "value"));
	}

	/** One of the owner's agents on the standard set, with {@code more}, answering by the stepping model. */
	private static void agent(AString owner, String id, ACell... more) throws Exception {
		var caps = AgentPermissions.ASSISTANT.conj(Maps.of("with", "x/tau/approval", "can", "tau/approval/answer"));
		for (ACell c : more) caps = caps.conj(c);
		run(inTau(owner), "v/ops/agent/create", Maps.of("agentId", id, "config", Maps.of(
			"llmOperation", SteppingModel.OPERATION, "caps", caps, "tools", Vectors.of("v/ops/covia/write", "v/ops/agent/chat",
				Odin.OP_ASK, Approvals.OP_ANSWER, TokenOperations.OP_CREATE))));
	}

	private static String agentDID(AString owner, String id) {
		return covia.grid.Principals.agentDID(owner, Strings.create(id)).toString();
	}

	/** The name an operation is offered to a model by. */
	private static String tool(String op) {
		return String.valueOf(RT.getIn(venue.engine().resolvePathUnchecked(Strings.create(op), venue.engine().venueContext()),
			"operation", "toolName"));
	}

	/** Checks that the call made for {@code step} came back refused, saying {@code why}. */
	private static void assertRefused(String step, String why) {
		assertNotNull(model.result(step), "no call was made for " + step);
		assertTrue(model.result(step).replace("\\\"", "\"").contains(why), model.result(step));
	}

	private static RequestContext fullAccess(AString owner) throws Exception {
		String key = new Tokens(venue.engine(), owner).create("full", TokenPreset.UNRESTRICTED.scope("")).bearer();
		return venue.engine().requestContext(null, ((TokenAdapter) venue.engine().getAdapter(TokenAdapter.NAME)).tokens().lookup(key));
	}

	private static List<Inbox.Request> requests(AString owner) {
		return Inbox.parse(venue.inbox(owner.toString()), owner.toString());
	}

	private static List<Inbox.Request> open(AString owner) {
		return requests(owner).stream().filter(Inbox.Request::open).toList();
	}

	private static ACell run(RequestContext ctx, String op, ACell input) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static void refused(Class<? extends Throwable> expected, org.junit.jupiter.api.function.Executable call) {
		Throwable root = assertThrows(Exception.class, call);
		while (root.getCause() != null && root.getCause() != root) root = root.getCause();
		assertInstanceOf(expected, root, String.valueOf(root));
	}

	private static TauAdapter app() {
		return venue.engine().findAdapter(TauAdapter.class);
	}

	/** An owner whose cards are answered only after the call has given up waiting. */
	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		return ShortGateWaits.givingUpSoon(did);
	}
}
