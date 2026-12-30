package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.HITLAdapter;
import covia.adapter.token.AccessToken;
import covia.adapter.token.TokenAdapter;
import covia.exception.AuthException;
import covia.exception.ConflictException;
import covia.exception.InvalidInputException;
import covia.grid.Principals;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.Privilege.Who;
import tau.model.AgentPermissions;

/**
 * What agents may do through Tau's own privileged operations: only with the
 * grant and the owner's setting both allowing it, asking when either says to,
 * for the exact call approved. Shown on access tokens, which Odin makes and
 * Thor revokes ({@link TokenOperations}); envoys are {@link EnvoysTest}'s.
 */
class PrivilegesTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@BeforeAll
	static void gods() {
		Gods.ensureAll(shared.venue(), SharedVenue.GOD_LLM);
	}

	// ------------------------------------------------------------------
	// Who holds what to begin with
	// ------------------------------------------------------------------

	@Test
	void odinMakesTokensThorRevokesThemAndTheAssistantMakesEnvoys() throws Exception {
		AString owner = owner("privileges-start");
		RequestContext assistant = agent(owner, "Tau", AgentPermissions.ASSISTANT);
		ACell listed = run(assistant, "v/ops/tau/permissions", Maps.empty());
		assertEquals(Map.of(Privilege.CREATE_TOKENS, List.of("Odin"), Privilege.REVOKE_TOKENS, List.of("Thor", "Hermod"),
			Privilege.ENVOYS, List.of("Hermod", "Tau"), Privilege.APPROVALS, List.of("Odin", "Thor"),
			Privilege.PERMISSIONS, List.of("Odin")), heldBy(listed));
		assertEquals(List.of("no", "no", "asks", "no", "no"), column(listed, "you"));
		assertEquals(List.of(Who.OWNER_APPROVES.id, Who.GODS.id, Who.OWNER_APPROVES.id, Who.OWNER.id, Who.OWNER.id), column(listed, "setting"));
		assertEquals(List.of("yes", "yes", "yes", "yes", "yes"),
			column(run(RequestContext.of(owner), "v/ops/tau/permissions", Maps.empty()), "you"));

		new Tokens(engine(), owner).create("phone", TokenPreset.READ_ONLY.scope(""));
		refused(AuthException.class, () -> run(assistant, TokenOperations.OP_CREATE, reader("mine")));
		refused(AuthException.class, () -> run(assistant, TokenOperations.OP_REVOKE, revoke("phone", "threat")));
		refused(InvalidInputException.class, () -> through(Thor.GOD, owner, TokenOperations.OP_CREATE, reader("thors")));
		refused(InvalidInputException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_REVOKE, revoke("phone", "threat")));
		assertEquals(List.of("phone"), names(owner));
		assertEquals(0, open(owner).size(), "none of them is even asked");
	}

	@Test
	void theVenueInItsOwnNameHasNoOwnerToAsk() {
		refused(AuthException.class, () -> run(GodContexts.of(shared.venue(), Odin.AGENT_ID), TokenOperations.OP_CREATE, reader("venues")));
	}

	// ------------------------------------------------------------------
	// Creating and renewing
	// ------------------------------------------------------------------

	@Test
	void collaborateNeedsOneExistingRoomOfTheOwnersBeforeApproval() throws Exception {
		AString owner = asking("privileges-rooms");
		AString other = asking("privileges-other-rooms");
		String theirs = new tau.rooms.Rooms(engine(), other.toString()).create("someone-elses", "", true, true).id();
		AMap<AString, ACell> input = reader("guest").assoc(Strings.create("access"), Strings.create("collaborate"));
		refused(InvalidInputException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, input));
		for (String room : List.of("0".repeat(32), theirs)) {
			refused(InvalidInputException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE,
				input.assoc(Strings.create("room"), Strings.create(room))));
		}
		assertEquals(0, open(owner).size());
	}

	@Test
	void approvalForOneRoomDoesNotCoverAnother() throws Exception {
		AString owner = asking("privileges-choose-room");
		var rooms = new tau.rooms.Rooms(engine(), owner.toString());
		String firstRoom = rooms.create("first-choice", "", false, false).id();
		String secondRoom = rooms.create("second-choice", "", false, false).id();
		AMap<AString, ACell> first = Maps.of("name", "visitor", "access", "collaborate", "room", firstRoom);
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, first));
		answer(owner, true);
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE,
			first.assoc(Strings.create("room"), Strings.create(secondRoom))));
		answer(owner, false);
		assertTrue(names(owner).isEmpty());
		through(Odin.GOD, owner, TokenOperations.OP_CREATE, first);
		assertEquals(TokenPreset.COLLABORATE.scope(firstRoom), Tokens.scope(token(owner, "visitor")));
	}

	@Test
	void odinMakesATokenOnceTheOwnerApprovesThatVeryOne() throws Exception {
		AString owner = asking("privileges-create");
		String invitation = new tau.rooms.Rooms(engine(), owner.toString()).create("invitation", "", false, false).id();
		AMap<AString, ACell> laptop = reader("laptop").assoc(Strings.create("days"), RT.cvm(7L));
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, laptop));
		assertEquals(List.of(), names(owner), "nothing is made while it waits");
		answer(owner, true); // and that is the one card: the bridge raises no second

		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE,
			laptop.assoc(Strings.create("access"), Strings.create("collaborate")).assoc(Strings.create("room"), Strings.create(invitation))));
		answer(owner, false);
		assertEquals(List.of(), names(owner), "a yes to one token is no yes to a wider one");

		ACell made = through(Odin.GOD, owner, TokenOperations.OP_CREATE, laptop);
		AccessToken token = token(owner, "laptop");
		assertEquals(owner, token.issuer(), "the owner's, as one made in Settings is");
		assertEquals(TokenPreset.READ_ONLY.scope(""), Tokens.scope(token));
		long days = (token.expires() - System.currentTimeMillis()) / 86_400_000L;
		assertTrue(days >= 6 && days <= 7, "for the days given: " + days);
		assertFalse(JSON.toString(made).contains(new Tokens(engine(), owner).key("laptop")), "the key is never answered: " + made);
		assertFalse(JSON.toString(made).contains("cvtok_"));
	}

	@Test
	void aGodsCallWaitsAndGoesAheadWhenTheOwnerApproves() throws Exception {
		AString owner = owner("privileges-waits");
		AMap<AString, ACell> call = Maps.of("operation", TokenOperations.OP_CREATE, "input", reader("later"), "user", owner);
		CompletableFuture<ACell> made = engine().jobs().invokeInternal(Odin.OP_RUN, call, GodContexts.of(shared.venue(), Odin.AGENT_ID));
		long until = System.currentTimeMillis() + 10_000;
		while (open(owner).isEmpty() && System.currentTimeMillis() < until) Thread.onSpinWait();
		CompletableFuture<ACell> twin = engine().jobs().invokeInternal(Odin.OP_RUN, call, GodContexts.of(shared.venue(), Odin.AGENT_ID));
		// One that came to the card only after the answer would rightly ask again.
		String card = open(owner).get(0).id();
		ChangeGate gate = engine().findAdapter(TauAdapter.class).changeGate();
		while (gate.sharing(card) < 2 && System.currentTimeMillis() < until) Thread.onSpinWait();
		assertEquals(2, gate.sharing(card), "both wait on the one card");
		assertFalse(made.isDone());
		assertEquals(List.of(), names(owner));
		answer(owner, true);
		CompletableFuture.allOf(made, twin).exceptionally(e -> null).get(20, TimeUnit.SECONDS);
		assertEquals(List.of("later"), names(owner), "with no second call");
		assertTrue(made.isCompletedExceptionally() != twin.isCompletedExceptionally(), "one yes, one call");
	}

	@Test
	void theOwnersSettingRulesEveryAgent() throws Exception {
		AString owner = asking("privileges-setting");
		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.AGENTS);
		through(Odin.GOD, owner, TokenOperations.OP_CREATE, reader("unasked"));
		assertEquals(List.of("unasked"), names(owner));
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE,
			Maps.of("name", "everything", "access", "unrestricted")));
		answer(owner, false); // the whole of the owner's authority always asks

		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.OWNER);
		RequestContext wide = agent(owner, "wide", null);
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, reader("kept")));
		refused(AuthException.class, () -> run(wide, TokenOperations.OP_CREATE, reader("kept")));
		Tokens tokens = new Tokens(engine(), owner);
		String scoped = tokens.create("scoped", new Tokens.Scope(Vectors.of(Strings.create(TokenOperations.OP_CREATE)),
			Vectors.of(CREATE, cap("w/", "crud/read")))).bearer();
		refused(AuthException.class, () -> run(withToken(scoped), TokenOperations.OP_CREATE, reader("kept")));
		assertEquals(0, open(owner).size(), "kept to the owner, nobody is asked");
		run(RequestContext.of(owner), TokenOperations.OP_CREATE, reader("mine"));
		assertNotNull(token(owner, "mine"), "the owner's own needs neither");
	}

	@Test
	void aGodGoesAheadWhereAnotherAgentStillAsks() throws Exception {
		AString owner = asking("privileges-gods");
		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.GODS);
		through(Odin.GOD, owner, TokenOperations.OP_CREATE, reader("odins"));
		assertEquals(List.of("odins"), names(owner));
		RequestContext maker = agent(owner, "maker", Vectors.of(CREATE, cap("w/", "crud/read")));
		refused(AuthException.class, () -> run(maker, TokenOperations.OP_CREATE, custom("makers", "w/")));
		answer(owner, true);
		run(maker, TokenOperations.OP_CREATE, custom("makers", "w/"));
		assertEquals(List.of("makers", "odins"), names(owner));
	}

	@Test
	void aTokenWithFullAccessDoesAllTheOwnerHasNotKeptToTauItself() throws Exception {
		AString owner = asking("privileges-full");
		RequestContext full = withToken(new Tokens(engine(), owner).create("full", TokenPreset.UNRESTRICTED.scope("")).bearer());
		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.OWNER);
		refused(AuthException.class, () -> run(full, TokenOperations.OP_CREATE, reader("tools")));
		refused(AuthException.class, () -> run(full, "v/ops/grid/run",
			Maps.of("operation", TokenOperations.OP_CREATE, "input", reader("tools"))));
		assertEquals(0, open(owner).size(), "kept to the owner, it isn't even asked");

		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.OWNER_APPROVES);
		refused(AuthException.class, () -> run(full, TokenOperations.OP_CREATE, reader("tools")));
		respond(full, open(owner).get(0), Maps.of("ok", CVMBool.TRUE));
		refused(AuthException.class, () -> run(full, TokenOperations.OP_CREATE, reader("tools")));
		assertEquals(List.of("full"), names(owner), "its own yes, given from outside Tau, doesn't count");
		refused(AuthException.class, () -> run(full, TokenOperations.OP_CREATE, reader("tools"))); // which asks afresh
		answer(owner, true);
		run(full, TokenOperations.OP_CREATE, reader("tools"));
		assertEquals(List.of("full", "tools"), names(owner));

		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.GODS);
		run(full, TokenOperations.OP_CREATE, Maps.of("name", "everything", "access", "unrestricted"));
		assertNotNull(token(owner, "everything"), "past those two it does all the owner can, handing it on included");
		assertEquals(List.of("yes", "yes", "asks", "no", "no"), column(run(full, "v/ops/tau/permissions", Maps.empty()), "you"));
	}

	@Test
	void theCallSaysHowLongTheOwnerHasToAnswer() throws Exception {
		AString owner = asking("privileges-timeout");
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, reader("usual")));
		assertEquals(7 * 86_400L, lasts(open(owner).get(0)));
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, within(reader("usual"), 3600)));
		assertEquals(7 * 86_400L, lasts(open(owner).get(0)), "the same call shares the card already there");
		answer(owner, false);

		for (long bad : new long[] { 0, 59, 31 * 86_400L }) {
			refused(InvalidInputException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, within(reader("brief"), bad)));
		}
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, within(reader("brief"), 3600)));
		Inbox.Request brief = open(owner).get(0);
		assertEquals(3600L, lasts(brief));
		run(engine().venueContext(), "v/ops/hitl/expire", HITLAdapter.expiryInput(owner, Blob.fromHex(brief.id())));
		assertEquals(0, open(owner).size());
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, reader("brief")));
		answer(owner, true); // unanswered is no answer: asked again, there is a card again
		through(Odin.GOD, owner, TokenOperations.OP_CREATE, reader("brief"));
		assertEquals(List.of("brief"), names(owner));
	}

	@Test
	void anAgentGivesUnaskedOnlyWhatItMayDoItself() throws Exception {
		AString owner = asking("privileges-beyond");
		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.AGENTS);
		RequestContext maker = agent(owner, "maker", Vectors.of(CREATE, cap("w/notes", "crud/read")));
		run(maker, TokenOperations.OP_CREATE, custom("notes", "w/notes"));
		assertNotNull(token(owner, "notes"));
		refused(AuthException.class, () -> run(maker, TokenOperations.OP_CREATE, custom("all", "w/")));
		assertNull(token(owner, "all"));
		answer(owner, true);
		run(maker, TokenOperations.OP_CREATE, custom("all", "w/"));
		assertNotNull(token(owner, "all"), "more than it has is the owner's to say");

		// A grant marked to ask does, whatever the setting.
		RequestContext gated = agent(owner, "gated", Vectors.of(CREATE.assoc(Strings.create("nb"), Maps.of("gate", AgentPermissions.GATE)),
			cap("w/notes", "crud/read")));
		refused(AuthException.class, () -> run(gated, TokenOperations.OP_CREATE, custom("asked", "w/notes")));
		answer(owner, false);
	}

	@Test
	void aGodGivesUnaskedOnlyReadingTheWorkspace() throws Exception {
		AString owner = asking("privileges-beyond-god");
		String posterRoom = new tau.rooms.Rooms(engine(), owner.toString()).create("poster", "", false, false).id();
		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.GODS);
		through(Odin.GOD, owner, TokenOperations.OP_CREATE, custom("notes", "w/notes"));
		assertNotNull(token(owner, "notes"));

		// In the owner's account he has all their authority, lent for the call: none of it is his to give.
		for (AMap<AString, ACell> more : List.of(cap("", "crud/delete"), cap("w/", "crud"), cap("w/", "crud/write"), cap("", "crud/read"),
				cap("g/", "agent"), cap("h/", "hitl"), cap("x/tau", "tau"), cap("s/", "secret/decrypt"), cap("dlfs/", "crud/read"))) {
			AMap<AString, ACell> input = custom("more", "w/").assoc(Strings.create("caps"), Vectors.of(cap("w/", "crud/read"), more));
			refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, input));
			answer(owner, false);
		}
		for (String access : List.of("collaborate", "unrestricted")) {
			refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE, Maps.of("name", "more", "access", access, "room", access.equals("collaborate") ? posterRoom : null)));
			answer(owner, false);
		}
		assertEquals(List.of("notes"), names(owner));

		// Renewing one hands it on again.
		new Tokens(engine(), owner).create("poster", TokenPreset.COLLABORATE.scope(posterRoom));
		through(Odin.GOD, owner, TokenOperations.OP_UPDATE, Maps.of("name", "notes", "days", 3));
		refused(AuthException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_UPDATE, Maps.of("name", "poster", "days", 3)));
		answer(owner, false);
	}

	@Test
	void malformedCapsAreRefusedBeforeTheOwnerIsAsked() {
		AString owner = asking("privileges-malformed");
		for (ACell caps : List.<ACell>of(Vectors.of(Strings.create("w/")), Vectors.of(Maps.of("with", "w/")), Strings.create("w/"))) {
			refused(InvalidInputException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE,
				custom("odd", "w/").assoc(Strings.create("caps"), caps)));
		}
		assertEquals(0, open(owner).size());
	}

	@Test
	void aKeyCanBeKeptAsANewSecretAndNeverReplacesOne() throws Exception {
		AString owner = asking("privileges-secret");
		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.AGENTS);
		AMap<AString, ACell> input = reader("bot").assoc(Strings.create("secret"), Strings.create("BOT_KEY"));
		ACell made = through(Odin.GOD, owner, TokenOperations.OP_CREATE, input);
		String key = new Tokens(engine(), owner).key("bot");
		assertEquals(Strings.create("s/BOT_KEY"), RT.getIn(made, "secret"));
		assertFalse(JSON.toString(made).contains(key));
		assertEquals(key, shared.venue().secrets(owner.toString(), false).decrypt("BOT_KEY", shared.venue().secretKey()).toString());

		refused(ConflictException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_CREATE,
			input.assoc(Strings.create("name"), Strings.create("second"))));
		assertEquals(List.of("bot"), names(owner), "a refusal leaves no token behind");
	}

	@Test
	void aTokenIsRenewedOnItsKeyOrANewOneAndAnEnvoysIsNot() throws Exception {
		AString owner = asking("privileges-renew");
		app().saveWho(owner, Privilege.CREATE_TOKENS, Who.AGENTS);
		Tokens tokens = new Tokens(engine(), owner);
		String first = tokens.create("tool", TokenPreset.READ_ONLY.scope(""), 86_400L).bearer();
		long until = token(owner, "tool").expires();

		refused(InvalidInputException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_UPDATE, Maps.of("name", "tool")));
		through(Odin.GOD, owner, TokenOperations.OP_UPDATE, Maps.of("name", "tool", "days", 60L));
		assertTrue(token(owner, "tool").expires() > until + 50 * 86_400_000L);
		assertEquals(first, tokens.key("tool"), "on the same key");
		ACell renewed = through(Odin.GOD, owner, TokenOperations.OP_UPDATE, Maps.of("name", "tool", "newKey", true));
		assertNotEquals(first, tokens.key("tool"));
		assertFalse(JSON.toString(renewed).contains(tokens.key("tool")));

		app().saveEnvoy(owner, "grok", Envoys.record("Grok", null, owner, 1L));
		tokens.create("grok", TokenPreset.READ_ONLY.scope(""));
		refused(InvalidInputException.class, () -> through(Odin.GOD, owner, TokenOperations.OP_UPDATE, Maps.of("name", "grok", "days", 60L)));
	}

	// ------------------------------------------------------------------
	// Revoking, and what the owner hears of it
	// ------------------------------------------------------------------

	@Test
	void thorRevokesWithoutAskingAndTheOwnerHasANotice() throws Exception {
		AString owner = owner("privileges-revoke");
		Tokens tokens = new Tokens(engine(), owner);
		String key = tokens.create("leaked", TokenPreset.READ_ONLY.scope("")).bearer();
		tokens.create("old", TokenPreset.READ_ONLY.scope(""));

		assertFalse(JSON.toString(through(Thor.GOD, owner, "v/ops/token/list", Maps.empty())).contains(key), "he sees them, never a key");
		refused(InvalidInputException.class, () -> through(Thor.GOD, owner, TokenOperations.OP_REVOKE, Maps.of("name", "leaked")));
		assertNotNull(store().lookup(key), "not without saying why");
		ACell done = through(Thor.GOD, owner, TokenOperations.OP_REVOKE, revoke("leaked", TokenOperations.THREAT));
		assertNull(store().lookup(key), "its key stops working");
		assertEquals(CVMBool.TRUE, RT.getIn(done, "notice"));
		assertNotNull(RT.getIn(done, "report"), "and Odin hears of it, as of every change of Thor's");
		Notifications.Notice threat = notice(owner);
		assertTrue(threat.text().contains("leaked"), threat.text());
		assertEquals(REASON, threat.reason(), "quoted apart from what Tau says was done");
		assertEquals(Notifications.Kind.SECURITY, threat.kind());
		assertEquals(0, open(owner).size(), "nothing waits on it");

		through(Thor.GOD, owner, TokenOperations.OP_REVOKE, revoke("old", TokenOperations.OWNER_ASKED));
		assertEquals(Notifications.Kind.NEWS, notice(owner).kind(), "one the owner asked for is no alarm");
		assertEquals(List.of(), names(owner));
	}

	@Test
	void whatTheOwnerDidOrApprovedNeedsNoNotice() throws Exception {
		AString owner = asking("privileges-revoke-asked");
		app().saveWho(owner, Privilege.REVOKE_TOKENS, Who.OWNER_APPROVES);
		Tokens tokens = new Tokens(engine(), owner);
		for (String name : List.of("one", "two")) tokens.create(name, TokenPreset.READ_ONLY.scope(""));
		AMap<AString, ACell> one = revoke("one", TokenOperations.THREAT);
		refused(AuthException.class, () -> through(Thor.GOD, owner, TokenOperations.OP_REVOKE, one));
		assertEquals(List.of("one", "two"), names(owner));
		answer(owner, true);
		assertNull(RT.getIn(through(Thor.GOD, owner, TokenOperations.OP_REVOKE, one), "notice"));
		run(RequestContext.of(owner), TokenOperations.OP_REVOKE, Maps.of("name", "two"));
		assertEquals(List.of(), names(owner));
		assertEquals(List.of(), unread(owner));
	}

	@Test
	void aToolsTokenGivenTheGrantIsNamedInTheNotice() throws Exception {
		AString owner = owner("privileges-revoke-token");
		app().saveWho(owner, Privilege.REVOKE_TOKENS, Who.AGENTS);
		Tokens tokens = new Tokens(engine(), owner);
		tokens.create("spare", TokenPreset.READ_ONLY.scope(""));
		String key = tokens.create("cleaner", new Tokens.Scope(Vectors.of(Strings.create(TokenOperations.OP_REVOKE)),
			Vectors.of(cap("x/tau/token", "tau/token/revoke")))).bearer();
		run(withToken(key), TokenOperations.OP_REVOKE, revoke("spare", TokenOperations.OWNER_ASKED));
		assertEquals(List.of("cleaner"), names(owner));
		assertTrue(notice(owner).text().contains("cleaner"));
	}

	// ------------------------------------------------------------------
	// The settings themselves
	// ------------------------------------------------------------------

	@Test
	void onlyTheOwnerSetsWhoMayUnlessTheyLetAnAgentAsk() throws Exception {
		AString owner = asking("privileges-set");
		AMap<AString, ACell> open = Maps.of("permission", Privilege.CREATE_TOKENS.ability, "setting", Who.AGENTS.id);
		RequestContext wide = agent(owner, "wide", null);
		refused(AuthException.class, () -> run(wide, Privileges.OP_SET, open));
		RequestContext me = RequestContext.of(owner);
		refused(InvalidInputException.class, () -> run(me, Privileges.OP_SET,
			Maps.of("permission", Privilege.APPROVALS.ability, "setting", Who.OWNER_APPROVES.id)));
		refused(InvalidInputException.class, () -> run(me, Privileges.OP_SET, Maps.of("permission", "tau/nothing", "setting", Who.OWNER_APPROVES.id)));
		run(me, Privileges.OP_SET, Maps.of("permission", Privilege.PERMISSIONS.ability, "setting", Who.OWNER_APPROVES.id));
		refused(AuthException.class, () -> run(wide, Privileges.OP_SET, open));
		assertEquals(Who.OWNER_APPROVES, app().who(owner, Privilege.CREATE_TOKENS), "it waits for the owner");
		answer(owner, true);
		run(wide, Privileges.OP_SET, open);
		assertEquals(Who.AGENTS, app().who(owner, Privilege.CREATE_TOKENS));
		assertEquals(Who.OWNER_APPROVES, app().who(owner("privileges-set-other"), Privilege.CREATE_TOKENS), "another person's stay theirs");
		assertEquals(List.of(), unread(owner), "nor is there a notice of what they approved");

		app().saveWho(owner, Privilege.PERMISSIONS, Who.GODS);
		through(Odin.GOD, owner, Privileges.OP_SET, Privileges.setting(Privilege.APPROVALS, Who.GODS));
		assertEquals(Who.GODS, app().who(owner, Privilege.APPROVALS));
		String told = notice(owner).text();
		assertTrue(told.contains("Odin") && told.contains(PrivilegeWords.choice(Privilege.APPROVALS, Who.GODS)), told);

		RequestContext full = withToken(new Tokens(engine(), owner).create("full", TokenPreset.UNRESTRICTED.scope("")).bearer());
		run(full, Privileges.OP_SET, Privileges.setting(Privilege.APPROVALS, Who.AGENTS));
		assertTrue(notice(owner).text().contains("full"), "and of what their own token changed");
	}

	@Test
	void anAssistantOnTheStandardSetFromBeforeIsGivenEnvoysAndNoOtherIs() {
		AMap<AString, ACell> envoys = cap("x/tau/envoy", "tau/envoy/manage");
		AVector<ACell> before = Vectors.empty();
		for (ACell c : AgentPermissions.ASSISTANT) if (!c.equals(envoys)) before = before.conj(c);
		assertEquals(before.count() + 1, AgentPermissions.ASSISTANT.count());
		ACell connected = before.conj(cap("https://api.example.com", "http/request"));
		assertTrue(RT.ensureVector(AgentPermissions.withEnvoys(connected)).contains(envoys));
		assertEquals(AgentPermissions.ASSISTANT, AgentPermissions.withEnvoys(AgentPermissions.ASSISTANT));
		ACell shaped = before.slice(1);
		assertEquals(shaped, AgentPermissions.withEnvoys(shaped), "one the owner has shaped stays theirs");
	}

	// ------------------------------------------------------------------

	private static final String REASON = "Its key was posted on a public page.";
	private static final AMap<AString, ACell> CREATE = cap("x/tau/token", "tau/token/create");

	private static AMap<AString, ACell> cap(String with, String can) {
		return Maps.of("with", with, "can", can);
	}

	private static AMap<AString, ACell> reader(String name) {
		return Maps.of("name", name, "access", "read-only");
	}

	/** {@code input} giving the owner {@code seconds} to answer. */
	private static AMap<AString, ACell> within(AMap<AString, ACell> input, long seconds) {
		return input.assoc(Privileges.K_APPROVAL_TIMEOUT, CVMLong.create(seconds));
	}

	/** How many seconds a card stands for. */
	private static long lasts(Inbox.Request card) {
		return Math.round((card.expires() - card.created()) / 1000.0);
	}

	private static AMap<AString, ACell> custom(String name, String path) {
		return Maps.of("name", name, "access", "custom", "tools", Vectors.of("v/ops/covia/read"),
			"caps", Vectors.of(cap(path, "crud/read")));
	}

	private static AMap<AString, ACell> revoke(String name, String cause) {
		return Maps.of("name", name, "cause", cause, "reason", REASON);
	}

	/** {@code god} running {@code op} in {@code owner}'s namespace, through its own bridge. */
	private static ACell through(God god, AString owner, String op, ACell input) throws Exception {
		return run(GodContexts.of(shared.venue(), god.id()), god.runOp(),
			Maps.of("operation", op, "input", input, "user", owner, "reason", REASON));
	}

	private static ACell run(RequestContext ctx, String op, ACell input) throws Exception {
		return engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	/** One of the owner's agents with {@code caps}, or with none, which is everything the owner may do; its context. */
	private static RequestContext agent(AString owner, String id, AVector<ACell> caps) throws Exception {
		AMap<AString, ACell> config = Maps.of("llmOperation", SharedVenue.GOD_LLM);
		run(RequestContext.of(owner), "v/ops/agent/create", Maps.of("agentId", id, "config",
			config.assoc(Strings.create("caps"), (caps == null) ? covia.venue.Config.UNRESTRICTED : caps)));
		return engine().context(owner, Principals.agentDID(owner, Strings.create(id)));
	}

	/** A request presenting a token's key, as the venue's doors make it. */
	private static RequestContext withToken(String key) {
		return engine().requestContext(null, store().lookup(key));
	}

	private static List<Inbox.Request> open(AString owner) {
		return Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString()).stream().filter(Inbox.Request::open).toList();
	}

	/** Answers {@code card} by Covia's own operation, as whoever {@code ctx} is. */
	private static ACell respond(RequestContext ctx, Inbox.Request card, ACell answers) throws Exception {
		return run(ctx, Inbox.OP_RESPOND, Maps.of("id", Blob.fromHex(card.id()), "outcome", "answer", "answers", answers));
	}

	/** Answers the one open card. */
	private static void answer(AString owner, boolean yes) throws Exception {
		List<Inbox.Request> open = open(owner);
		assertEquals(1, open.size());
		Inbox.answer(shared.venue().clientAs(owner.toString()), open.get(0).id(),
			new Inbox.Answer(Map.of("ok", yes), Map.of(), List.of(), null));
		assertEquals(0, open(owner).size());
	}

	/** The one unread notice, which it then marks as read. */
	private static Notifications.Notice notice(AString owner) throws Exception {
		List<Notifications.Notice> unread = unread(owner);
		assertEquals(1, unread.size());
		Notifications.markRead(engine(), List.of(new Notifications.Told(unread.get(0).id(), owner.toString())))
			.get(10, TimeUnit.SECONDS);
		assertEquals(List.of(), unread(owner));
		return unread.get(0);
	}

	private static List<Notifications.Notice> unread(AString owner) {
		return new Notifications.Source(engine(), owner.toString(), owner.toString()).project().notices().stream()
			.filter(Notifications.Notice::unread).toList();
	}

	private static List<String> names(AString owner) {
		return new Tokens(engine(), owner).list().stream().map(t -> t.name().toString()).sorted().toList();
	}

	private static AccessToken token(AString owner, String name) {
		return new Tokens(engine(), owner).find(name);
	}

	private static covia.adapter.token.AccessTokens store() {
		return ((TokenAdapter) engine().getAdapter(TokenAdapter.NAME)).tokens();
	}

	private static List<String> column(ACell listed, String field) {
		return RT.ensureVector(RT.getIn(listed, "permissions")).stream().map(p -> String.valueOf(RT.getIn(p, field))).toList();
	}

	private static Map<Privilege, List<String>> heldBy(ACell listed) {
		Map<Privilege, List<String>> out = new java.util.EnumMap<>(Privilege.class);
		for (ACell p : RT.ensureVector(RT.getIn(listed, "permissions"))) {
			out.put(Privilege.of(String.valueOf(RT.getIn(p, "permission"))),
				RT.ensureVector(RT.getIn(p, "heldBy")).stream().map(String::valueOf).toList());
		}
		return out;
	}

	private static void refused(Class<? extends Throwable> expected, org.junit.jupiter.api.function.Executable call) {
		Throwable root = assertThrows(Exception.class, call);
		while (root.getCause() != null && root.getCause() != root) root = root.getCause();
		assertInstanceOf(expected, root, String.valueOf(root));
	}

	private static Engine engine() {
		return shared.venue().engine();
	}

	private static TauAdapter app() {
		return engine().findAdapter(TauAdapter.class);
	}

	/** An owner whose cards are answered only after the call has given up waiting. */
	private static AString asking(String name) {
		return ShortGateWaits.givingUpSoon(owner(name));
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		engine().getVenueState().users().ensure(did.toString());
		return did;
	}
}
