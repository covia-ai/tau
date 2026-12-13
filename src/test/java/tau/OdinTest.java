package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import tau.EmbeddedVenue;
import tau.Identity;
import tau.Inbox;
import tau.Odin;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.api.Fields;
import covia.grid.Asset;
import covia.grid.Job;
import covia.grid.Venue;
import covia.grid.hitl.Hitl;
import covia.venue.RequestContext;

/**
 * Odin's plumbing on a real venue: he is the operator's agent, an owner's
 * assistant reaches him under its own identity, he acts through his own bridge and
 * only within its allowlists — as the venue or, by sudo, inside a user's
 * namespace — and what he asks his owner lands in the venue's inbox, which the
 * operator answers. His model is the venue's task-completing test model, so
 * requests complete without an API key.
 */
class OdinTest {

	private static final long TIMEOUT_SECONDS = 30;
	/** Completes any task it is given — the venue's own test model. */
	private static final String TASK_LLM = "v/test/ops/taskllm";

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static EmbeddedVenue venue;
	private static String userDID;
	private static Venue user;

	@BeforeAll
	static void boot() throws Exception {
		venue = shared.venue();
		userDID = Identity.of("odin-owner").userDID(venue.did());
		user = venue.clientAs(userDID);
		Odin.ensure(venue, SharedVenue.GOD_LLM);
	}

	@Test
	void odinBelongsToTheVenueAndEnsureIsIdempotent() throws Exception {
		assertNotNull(venue.agentRecord(venue.did(), Odin.AGENT_ID), "created under the venue principal");
		assertNull(venue.agentRecord(userDID, Odin.AGENT_ID), "not one of the owner's agents");
		assertTrue(venue.agentsForMap(venue.did(), null).stream().anyMatch(a -> a.id().equals(Odin.AGENT_ID)),
			"the Peers map finds him as the admin's moon");

		Odin.ensure(venue, SharedVenue.GOD_LLM); // again, on an existing agent: nothing to change
		ACell record = venue.agentRecord(venue.did(), Odin.AGENT_ID);
		assertTrue(String.valueOf(RT.getIn(record, Fields.CONFIG, "tools")).contains(Odin.OP_RUN),
			"his bridge is among his tools: " + RT.getIn(record, Fields.CONFIG, "tools"));
		assertEquals(Strings.create(TASK_LLM), RT.getIn(record, Fields.CONFIG, "llmOperation"));
	}

	/**
	 * After an update (a merge into what the record held) the record still
	 * matches, so keeping him current costs no job. Odin is one agent per
	 * venue and other classes ensure him on the shared venue, so changing his
	 * model takes a venue of its own.
	 */
	@Test
	void anUpdatedOdinStillMatchesHisConfig(@TempDir Path home) throws Exception {
		try (EmbeddedVenue own = EmbeddedVenue.launch(SharedVenue.config(home))) {
			Odin.ensure(own, SharedVenue.GOD_LLM);
			Odin.ensure(own, "v/test/ops/llm");
			assertTrue(God.configured(own.agentRecord(own.did(), Odin.AGENT_ID), Odin.GOD.config("v/test/ops/llm")),
				"configured after an update");
			Odin.ensure(own, SharedVenue.GOD_LLM);
			assertTrue(God.configured(own.agentRecord(own.did(), Odin.AGENT_ID), Odin.GOD.config(SharedVenue.GOD_LLM)));
		}
	}

	@Test
	void hisMemoryIsPinnedThroughAReadOnlyOperation() {
		ACell record = venue.agentRecord(venue.did(), Odin.AGENT_ID);
		ACell context = RT.getIn(record, Fields.CONFIG, "context");
		assertTrue(context instanceof AVector<?> v && v.count() == 1, String.valueOf(context));
		ACell pin = ((AVector<?>) context).get(0);
		assertEquals(Strings.create(Odin.MEMORY_RECALL_OP), RT.getIn(pin, "op"));
		assertEquals(Strings.create("n/memory"), RT.getIn(pin, "input", "path"));

		// A context entry runs before every inference, and the venue admits only
		// an op declared readOnly there (covia#465).
		Asset asset = venue.engine().resolveAsset(
			Strings.create(Odin.MEMORY_RECALL_OP), venue.engine().venueContext());
		assertNotNull(asset, "the recall op resolves on the venue");
		assertEquals(CVMBool.TRUE, RT.getIn(asset.meta(), Fields.OPERATION, Fields.READ_ONLY));
	}

	@Test
	void anAssistantAsksOdinAsTheOwner() throws Exception {
		// Synchronous: the bridge submits the request as the user and returns Odin's outcome.
		ACell outcome = run(user, Odin.OP_ASK, Maps.of("request", "Please enable the example adapter."));
		assertNotNull(outcome, "Odin answered");

		// Asynchronous: the snapshot names Odin and a job the user can follow themselves.
		ACell snapshot = run(user, Odin.OP_ASK, Maps.of("request", "And the other one.", "timeout", 0L));
		assertEquals(Strings.create(Odin.address(venue.did())), RT.getIn(snapshot, "address"));
		ACell id = RT.getIn(snapshot, "id");
		assertNotNull(id, "the task job id: " + snapshot);
		assertNotNull(run(user, "v/ops/grid/job-result", Maps.of("id", id, "timeout", 20_000L)),
			"the task is the user's own job, so the user's job tools reach its result");
	}

	@Test
	void odinRunIsOdinOnlyAndAllowlisted() throws Exception {
		AMap<AString, ACell> listed = Maps.of("operation", "v/ops/ucan/issue", "input", Maps.empty());
		assertThrows(Exception.class, () -> run(user, Odin.OP_RUN, listed),
			"a user cannot borrow the venue's authority");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/venue/adapters")),
			"what his caps let him do himself, his bridge does not lend");
		assertNotNull(asOdin("v/ops/venue/adapters", Maps.empty()), "he calls it directly");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/venue/restart")),
			"an unlisted venue operation is refused");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of(
			"operation", "v/ops/hitl/respond", "input", Maps.of("id", "0", "outcome", "reject"))),
			"answering the Inbox stays the owner's");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of(
			"operation", "v/ops/grid/run", "input", Maps.of("operation", "v/ops/venue/restart"))),
			"nothing that runs another operation with the venue's authority");
	}

	@Test
	void odinAddsAUserOnlyOnceTheOwnerApprovesIt() throws Exception {
		AString asked = Strings.create(venue.did() + ":u:odin-asked");
		assertThrows(Exception.class, () -> asOdin("v/ops/user/create", Maps.of("did", asked)),
			"his own caps add no user: only his bridge does, once the owner approves");
		Job waiting = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create", "input", Maps.of("did", asked)));
		Inbox.Request card = card("odin-asked");
		assertFalse(waiting.isComplete(), "nothing is created before the owner answers");
		assertNull(venue.engine().getVenueState().users().user(asked), "no user yet");
		Inbox.answer(venue.operator(), card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> waiting.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "declined");
		assertNull(venue.engine().getVenueState().users().user(asked), "and still no user");

		AString approved = Strings.create(venue.did() + ":u:odin-approved");
		Job allowed = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create", "input", Maps.of("did", approved)));
		Inbox.answer(venue.operator(), card("odin-approved").id(),
			new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
		allowed.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertNotNull(venue.engine().getVenueState().users().user(approved), "created once approved");
	}

	@Test
	void odinIssuesAGrantOnlyOnceTheOwnerApprovesIt() throws Exception {
		String aud = "did:key:odin-grant-asked";
		Job waiting = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/ucan/issue", "input", Maps.of("aud", aud)));
		Inbox.Request card = card(aud);
		assertFalse(waiting.isComplete(), "nothing is issued before the owner answers");
		Inbox.answer(venue.operator(), card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		Exception refused = assertThrows(Exception.class, () -> waiting.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS));
		assertTrue(String.valueOf(waiting.getErrorMessage()).contains("did not approve"), String.valueOf(refused));

		String to = venue.did();
		AMap<AString, ACell> grant = Maps.of("aud", to, "att", Vectors.of(Maps.of("with", "w/odin-grant", "can", "crud/read")));
		Job allowed = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/ucan/issue", "input", grant));
		Inbox.Request asked = card(to);
		assertTrue(String.valueOf(asked.description()).contains("crud/read on " + venue.did() + "/w/odin-grant"),
			"the card says what the grant allows: " + asked.description());
		Inbox.answer(venue.operator(), asked.id(), new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
		ACell issued = allowed.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertNotNull(issued, "issued once approved");
		// The card names what Covia signed: the token's own resource, not our rendering of it.
		String jwt = String.valueOf(RT.getIn(issued, "token"));
		String claims = new String(java.util.Base64.getUrlDecoder().decode(jwt.split("\\.")[1]), java.nio.charset.StandardCharsets.UTF_8);
		java.util.regex.Matcher signed = java.util.regex.Pattern.compile("\"with\":\"([^\"]+)\"").matcher(claims);
		assertTrue(signed.find(), "the token names a resource: " + claims);
		assertTrue(String.valueOf(asked.description()).contains("crud/read on " + signed.group(1) + "."),
			"the card shows the resource the token was signed for (" + signed.group(1) + "): " + asked.description());
	}

	@Test
	void odinsRequestWithdrawnAddsNoUser() throws Exception {
		AString user = Strings.create(venue.did() + ":u:odin-withdrawn");
		Job waiting = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create", "input", Maps.of("did", user)));
		asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/job/cancel", "input", Maps.of("id", card("odin-withdrawn").id())));
		assertThrows(Exception.class, () -> waiting.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "withdrawn");
		assertNull(venue.engine().getVenueState().users().user(user), "no user");
	}

	@Test
	void odinsCardShowsAllThatWouldBeAdded() throws Exception {
		// A sign-in key rides along with a new user only from the owner's own screens.
		AString keyed = Strings.create(venue.did() + ":u:odin-keyed");
		Job withKey = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create",
			"input", Maps.of("username", "odin-keyed", "authenticationKeys", Vectors.of("z6MkOdinKeyedTestKey"))));
		refusedAtOnce(withKey, "a user with a sign-in key is refused before any card");
		assertNull(venue.engine().getVenueState().users().user(keyed), "no user");

		// A field Covia ignores could put a harmless name on the card over the real one.
		Job decoy = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create",
			"input", Maps.of("username", "odin-decoy-real", "name", "odin-decoy-shown")));
		refusedAtOnce(decoy, "an input Covia does not read is refused before any card");
		assertNull(venue.engine().getVenueState().users().user(Strings.create(venue.did() + ":u:odin-decoy-real")));

		// A grant passing on proofs it carries is not one the owner can judge from the card.
		Job proved = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/ucan/issue", "input", Maps.of(
			"aud", "did:key:odin-prf", "att", Vectors.of(Maps.of("with", "w/x", "can", "crud/read")),
			"prf", Vectors.of("not.a.jwt"))));
		refusedAtOnce(proved, "a grant with prf is refused before any card");

		// Covia keeps every field of a grant's entry in the token it signs; the card shows with and can.
		Job caveated = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/ucan/issue", "input", Maps.of(
			"aud", "did:key:odin-nb", "att", Vectors.of(Maps.of("with", "w/x", "can", "crud/read", "nb", Maps.of("note", "x"))))));
		refusedAtOnce(caveated, "a grant entry with a field the card does not show is refused before any card");
		Job untyped = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/ucan/issue", "input", Maps.of(
			"aud", "did:key:odin-untyped", "att", Vectors.of(Maps.of("with", Vectors.of("w/x"), "can", "crud/read")))));
		refusedAtOnce(untyped, "a grant whose resource is not text is refused before any card");

		// The card shows the user by name only under this venue; any other DID in full.
		Job named = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create",
			"input", Maps.of("username", "odin-by-name")));
		Inbox.answer(venue.operator(), card("odin-by-name").id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> named.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "declined");
		String foreign = "did:web:elsewhere.example:u:odin-foreign";
		Job abroad = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create", "input", Maps.of("did", foreign)));
		Inbox.answer(venue.operator(), card(foreign).id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> abroad.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "declined");
	}

	@Test
	void odinsGrantCardNamesWhoseResourceItIs() throws Exception {
		// A bare path is the venue's own, as Covia signs it: the card names it in full, never as if the owner's.
		String aud = "did:key:odin-whose";
		Job asked = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/ucan/issue", "input", Maps.of(
			"aud", aud, "att", Vectors.of(Maps.of("with", "w/odin-whose", "can", "crud/read")))));
		Inbox.Request card = card(aud);
		assertTrue(String.valueOf(card.description()).contains("crud/read on " + venue.did() + "/w/odin-whose"),
			"the card names the resource as Covia signs it: " + card.description());
		Inbox.answer(venue.operator(), card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> asked.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "declined");
	}

	@Test
	void odinsSudoRegistersNoOne() throws Exception {
		AString stranger = Strings.create(venue.did() + ":u:odin-sudo-stranger");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/agent/create",
			"input", Maps.of("agentId", "Stray", "config", Maps.of("caps", Vectors.of(Maps.of("with", "w/", "can", "*")))),
			"user", stranger)), "sudo reaches only a registered user");
		assertNull(venue.engine().getVenueState().users().user(stranger), "and registers no one");
		assertNull(venue.agentRecord(stranger.toString(), "Stray"), "nor makes them an assistant");
	}

	@Test
	void odinStoresNoPlatformKeyBesideAnUnrestrictedAgent() throws Exception {
		// Connections and an Unrestricted agent never coexist: the owner's screens refuse it, and so does sudo.
		AString user = Strings.create(venue.did() + ":u:odin-wide-keys");
		venue.engine().getVenueState().users().ensure(user.toString());
		venue.engine().jobs().invokeInternal("v/ops/agent/create",
			Maps.of("agentId", "Wide", "config", Maps.of("caps", covia.venue.Config.UNRESTRICTED)),
			venue.engine().context(user, user)).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertTrue(UnrestrictedGuard.unrestrictedAgents(venue, user.toString()).contains("Wide"), "an Unrestricted agent exists");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/secret/set",
			"input", Maps.of("name", "GITHUB_TOKEN", "value", "ghp_test_only_wide"), "user", user)),
			"a platform's key is refused while an Unrestricted agent exists");
		assertFalse(UnrestrictedGuard.exposed(venue, user.toString()).contains("GitHub"), "and nothing was stored");
		asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/secret/set",
			"input", Maps.of("name", "MY_NOTE_KEY", "value", "x"), "user", user));
	}

	@Test
	void odinCannotAnswerHisOwnApproval() throws Exception {
		AString asked = Strings.create(venue.did() + ":u:odin-self-answer");
		Job waiting = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create", "input", Maps.of("did", asked)));
		Inbox.Request card = card("odin-self-answer");
		assertThrows(Exception.class, () -> asOdin("v/ops/hitl/respond", Maps.of("id", card.id(),
			"response", Maps.of("ok", true))), "the owner answers, never Odin");
		assertFalse(waiting.isComplete(), "still waiting on the owner");
		assertNull(venue.engine().getVenueState().users().user(asked), "no user");
		Inbox.answer(venue.operator(), card.id(), new Inbox.Answer(Map.of("ok", false), Map.of(), List.of(), null));
		assertThrows(Exception.class, () -> waiting.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "declined");
	}

	@Test
	void onlyOdinsBridgeRunsWhatWidensAccess() {
		for (God god : Gods.ALL) {
			if (god == Odin.GOD) continue;
			for (String op : Odin.ASKS_FIRST) {
				assertFalse(god.venueOperations().contains(op) || god.sudoOperations().contains(op)
					|| god.grantedOperations().contains(op), god.id() + " runs " + op + " without asking the owner");
			}
		}
	}

	@Test
	void odinCanUndoAUserHeCreated() throws Exception {
		AString made = Strings.create(venue.did() + ":u:odin-made");
		Job create = odinJob(Odin.OP_RUN, Maps.of("operation", "v/ops/user/create", "input", Maps.of("did", made)));
		Inbox.answer(venue.operator(), card("odin-made").id(),
			new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
		create.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		assertNotNull(venue.engine().getVenueState().users().user(made), "created");

		asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/user/delete", "input", Maps.of("did", made)));
		assertTrue(venue.engine().getVenueState().users().isDeleted(made), "and deleted again");
	}

	@Test
	void odinNeverDeletesTheOwnerOrAKeptUser() throws Exception {
		venue.tau().saveOwner(Identity.of("odin-owner").toCell());
		for (String did : new String[] { userDID, Njord.GOD.kept(venue.did()) }) {
			AString account = Strings.create(did);
			// Registered, so a refusal is the bridge's and not Covia's for a missing user.
			if (venue.engine().getVenueState().users().user(account) == null) {
				run(venue.operator(), "v/ops/user/create", Maps.of("did", account));
			}
			assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of(
				"operation", "v/ops/user/delete", "input", Maps.of("did", account))), did);
			assertNotNull(venue.engine().getVenueState().users().user(account), "still there: " + did);
		}
	}

	@Test
	void odinCreatesAssistantsConfinedToTheOwnersData() throws Exception {
		AMap<AString, ACell> confined = Maps.of("caps", Vectors.of(Maps.of("with", "w/", "can", "crud/write",
			"nb", Maps.of("gate", tau.model.AgentPermissions.GATE))));
		approvedAsOdin(userDID, Maps.of(
			"operation", "v/ops/agent/create",
			"input", Maps.of("agentId", "OdinMade", "config", confined),
			"user", userDID));
		var agent = venue.engine().getVenueState().users().user(userDID).agent("OdinMade");
		assertNotNull(agent, "an assistant in the owner's namespace");
		assertNull(venue.agentRecord(venue.did(), "OdinMade"), "not one of the venue's own");
		assertEquals(Strings.create(userDID), agent.getController());
		RequestContext created = venue.engine().context(Strings.create(userDID), Strings.create(userDID + ":g:OdinMade"));
		assertThrows(covia.exception.AuthException.class,
			() -> venue.engine().requireUserPath(created, Strings.create(venue.did() + "/w/private"),
				convex.auth.ucan.Capability.CRUD_READ, false), "no access to the venue owner's workspace");

		// An omitted scope would hold the owner's whole authority: only the owner makes such an agent.
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of(
			"operation", "v/ops/agent/create",
			"input", Maps.of("agentId", "OdinUnbounded"),
			"user", userDID)));
		assertNull(venue.agentRecord(userDID, "OdinUnbounded"));
	}

	@Test
	void odinMakesNoUnrestrictedAgentWhileTheUserHasAConnection() throws Exception {
		String wide = Identity.of("odin-wide").userDID(venue.did());
		venue.engine().getVenueState().users().ensure(wide);
		venue.secrets(wide, true).store("GITHUB_TOKEN", "ghp_odin_route_1", venue.secretKey());
		AMap<AString, ACell> confined = Maps.of("caps", Vectors.of(Maps.of("with", "w/", "can", "crud/read")));
		// With no caps an agent has the user's whole authority, so it could send the key anywhere.
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/agent/create",
			"input", Maps.of("agentId", "OdinWide"), "user", wide)));
		assertNull(venue.agentRecord(wide, "OdinWide"));
		approvedAsOdin(wide, Maps.of("operation", "v/ops/agent/create",
			"input", Maps.of("agentId", "OdinScoped", "config", confined), "user", wide));
		assertNotNull(venue.agentRecord(wide, "OdinScoped"), "a scoped one is fine, with the user's yes");
		// The refusals below need no card; any that would raise one gives up at once.
		ShortGateWaits.givingUpSoon(Strings.create(wide));
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/agent/update",
			"input", Maps.of("agentId", "OdinScoped", "config", Maps.of("caps", "unrestricted")), "user", wide)));
		assertEquals(confined.get(Strings.create("caps")), RT.getIn(venue.agentRecord(wide, "OdinScoped"), "config", "caps"),
			"still scoped");
		// Nor caps that cover the stored keys without an address, however they are spelt.
		for (ACell caps : new ACell[] { Vectors.of(Maps.of("with", "", "can", "*")),
			Vectors.of(Maps.of("with", "s/", "can", "secret/use")), Vectors.of(Maps.of("with", "s", "can", "secret")),
			Vectors.of(Maps.of("with", "x/oauth/", "can", "oauth/use")) }) {
			assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", "v/ops/agent/update",
				"input", Maps.of("agentId", "OdinScoped", "config", Maps.of("caps", caps)), "user", wide)), caps.toString());
		}
		// Nor by writing or deleting the agent's record directly.
		for (String op : new String[] { "v/ops/covia/delete", "v/ops/covia/write" }) {
			try {
				asOdin(Odin.OP_RUN, Maps.of("operation", op, "input", Maps.of("path", "g/OdinScoped/config/caps",
					"value", "unrestricted"), "user", wide));
			} catch (Exception refused) {
				// refused; what matters is the record
			}
		}
		assertEquals(confined.get(Strings.create("caps")), RT.getIn(venue.agentRecord(wide, "OdinScoped"), "config", "caps"),
			"still scoped after every try");

		// With nothing connected the same update goes through, so the refusals above are the guard's.
		venue.secrets(wide, false).delete("GITHUB_TOKEN");
		ChangeGate.ownerWaitMillis.remove(wide);
		AVector<ACell> everything = Vectors.of(Maps.of("with", "", "can", "*",
			"nb", Maps.of("gate", tau.model.AgentPermissions.GATE)));
		approvedAsOdin(wide, Maps.of("operation", "v/ops/agent/update",
			"input", Maps.of("agentId", "OdinScoped", "config", Maps.of("caps", everything)),
			"user", wide));
		assertEquals(everything, RT.getIn(venue.agentRecord(wide, "OdinScoped"), "config", "caps"));
	}

	@Test
	void odinSudoActsInsideTheUsersNamespace() throws Exception {
		run(user, "v/ops/covia/write", Maps.of("path", "w/odin-probe", "value", "hello"));

		ACell read = asOdin(Odin.OP_RUN, Maps.of(
			"operation", "v/ops/covia/read",
			"input", Maps.of("path", "w/odin-probe"),
			"user", userDID));
		assertEquals(Strings.create("hello"), RT.getIn(read, "value"), "read the user's value on their behalf: " + read);

		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of(
			"operation", "v/ops/venue/adapters", "user", userDID)),
			"a venue operation is not a namespace operation");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of(
			"operation", "v/ops/covia/read", "input", Maps.of("path", "w/odin-probe"),
			"user", "did:key:z6MkSomeoneElse:u:them")),
			"sudo is limited to this venue's own users");
	}

	@Test
	void odinAsksHisOwnerThroughTheVenueInbox() throws Exception {
		Job job = odinJob("v/ops/hitl/request", Hitl.request("Enable the example adapter?")
			.description("Tau asked for it; it widens what the assistant can reach.")
			.ask(Hitl.approval("ok", "Allow?")).build());
		String id = job.getID().toHexString();

		Inbox.Request r = awaitVenueRequest(job);
		assertEquals(venue.did(), r.owner(), "it is the venue's request");
		assertEquals(Odin.AGENT_ID, r.agent(), "asked by Odin");
		assertTrue(Inbox.merge(Inbox.parse(venue.inbox(userDID), userDID),
			Inbox.parse(venue.inbox(venue.did()), venue.did())).stream().anyMatch(x -> id.equals(x.id())),
			"the merged Inbox shows it beside the owner's own");

		Inbox.Answer yes = new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null);
		assertThrows(Exception.class, () -> Inbox.answer(user, id, yes), "the named user cannot answer the venue's request");
		Inbox.answer(venue.operator(), id, yes);
		assertEquals(CVMBool.TRUE, RT.getIn(job.future().get(10, TimeUnit.SECONDS), "answers", "ok"),
			"the operator's answer completes Odin's request");
	}

	@Test
	void aGodWithdrawsOnlyAnInboxRequestItMadeItself() throws Exception {
		Thor.GOD.ensure(venue, SharedVenue.GOD_LLM); // another god, able to reach his own bridge
		Job asked = odinJob("v/ops/hitl/request", Hitl.request("Relaunch into the new build?")
			.ask(Hitl.approval("ok", "Allow?")).build());
		String id = asked.getID().toHexString();
		awaitVenueRequest(asked);
		AMap<AString, ACell> withdraw = Maps.of("operation", TauAdapter.OP_WITHDRAW, "input", Maps.of("id", id),
			"reason", "The relaunch it asked about has happened.");

		assertThrows(Exception.class, () -> run(user, Odin.OP_RUN, withdraw), "a user cannot withdraw it");
		assertThrows(Exception.class, () -> godJob(Thor.AGENT_ID, Thor.GOD.runOp(), withdraw)
			.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), "nor another god");
		Job other = venue.engine().jobs().invokeOperation("v/test/ops/never", Maps.empty(), venue.engine().venueContext());
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, Maps.of("operation", TauAdapter.OP_WITHDRAW,
			"input", Maps.of("id", other.getID().toHexString()))), "and a god withdraws no job but its own request");
		assertFalse(other.isFinished(), "which runs on");
		other.cancel();

		asOdin(Odin.OP_RUN, withdraw);
		assertThrows(Exception.class, () -> asked.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS),
			"withdrawing ends the wait for an answer");
		assertTrue(Inbox.parse(venue.inbox(venue.did()), venue.did()).stream()
			.noneMatch(r -> id.equals(r.id()) && r.open()), "and the request is no longer open in the Inbox");
		assertThrows(Exception.class, () -> asOdin(Odin.OP_RUN, withdraw), "nor can it be withdrawn twice");
	}

	/** The job failed (not still waiting on a card) and raised none. */
	private static void refusedAtOnce(Job job, String why) {
		assertThrows(java.util.concurrent.ExecutionException.class,
			() -> job.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS), why);
		assertTrue(job.isFinished(), why);
	}

	private static ACell run(Venue client, String op, AMap<AString, ACell> input) throws Exception {
		Job job = client.invoke(op, input).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
		return job.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/** The open card in the venue's Inbox whose title names {@code name}, once Odin has raised it. */
	private static Inbox.Request card(String name) throws Exception {
		long until = System.currentTimeMillis() + TIMEOUT_SECONDS * 1000;
		while (System.currentTimeMillis() < until) {
			for (Inbox.Request r : Inbox.parse(venue.inbox(venue.did()), venue.did())) {
				if (r.open() && r.title() != null && r.title().contains(name)) return r;
			}
			Thread.onSpinWait();
		}
		throw new AssertionError("no Inbox card naming " + name);
	}

	/** Runs a change through Odin's sudo for {@code owner}, approving the card it raises in their Inbox. */
	private static ACell approvedAsOdin(String owner, AMap<AString, ACell> input) throws Exception {
		java.util.Set<String> before = new java.util.HashSet<>();
		for (Inbox.Request r : Inbox.parse(venue.inbox(owner), owner)) before.add(r.id());
		Job job = odinJob(Odin.OP_RUN, input);
		long until = System.currentTimeMillis() + TIMEOUT_SECONDS * 1000;
		Inbox.Request open = null;
		while (open == null && System.currentTimeMillis() < until) {
			for (Inbox.Request r : Inbox.parse(venue.inbox(owner), owner)) {
				if (r.open() && !before.contains(r.id())) open = r;
			}
			if (open == null) Thread.sleep(20);
		}
		if (open == null) throw new AssertionError("no card in " + owner + "'s Inbox");
		Inbox.answer(venue.clientAs(owner), open.id(), new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
		return job.future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	/** Invokes as Odin's own sub-principal — exactly the context his run loop gives his tool calls. */
	private static ACell asOdin(String op, AMap<AString, ACell> input) throws Exception {
		return odinJob(op, input).future().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
	}

	private static Job odinJob(String op, AMap<AString, ACell> input) {
		return godJob(Odin.AGENT_ID, op, input);
	}

	private static Job godJob(String god, String op, AMap<AString, ACell> input) {
		RequestContext context = GodContexts.of(venue, god);
		return venue.engine().jobs().invokeOperation(op, input, context);
	}

	/** The request {@code job} opened, as the venue's inbox shows it. */
	private static Inbox.Request awaitVenueRequest(Job job) throws Exception {
		return InboxRequests.await(venue, venue.did(), job, TIMEOUT_SECONDS);
	}
}
