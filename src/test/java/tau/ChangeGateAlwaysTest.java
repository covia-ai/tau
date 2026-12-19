package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.model.AgentPermissions;

/**
 * Always allow on a change's card: the owner's one answer lets that agent make
 * that kind of change in that place from then on, and nowhere and nothing
 * else, until the owner takes it back.
 */
class ChangeGateAlwaysTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@BeforeAll
	static void shortWaits() {
		ShortGateWaits.hold();
	}

	@AfterAll
	static void restoreWaits() {
		ShortGateWaits.release();
	}

	@Test
	void overwritesInThatWorkspaceFolderStopAskingAndNothingElseDoes() throws Exception {
		AString owner = owner("always-notes");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		for (String p : List.of("w/notes/a", "w/notes/b", "w/notes/deep/c", "w/plans/d", "w/notesmore/e")) write(p, "1", tau);

		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, true, true);
		assertEquals(List.of("w/notes"), places(owner));
		for (String p : List.of("w/notes/a", "w/notes/b", "w/notes/deep/c")) write(p, "3", tau);
		run("v/ops/covia/copy", Maps.of("from", "w/plans/d", "to", "w/notes/b"), tau);
		assertEquals(0, open(owner), "no card for anything in that folder");

		asks(owner, () -> write("w/plans/d", "2", tau));
		answer(owner, false, false);
		asks(owner, () -> write("w/notesmore/e", "2", tau));
		answer(owner, false, false);
		asks(owner, () -> run("v/ops/covia/delete", Maps.of("path", "w/notes/b"), tau));
		answer(owner, false, false);
	}

	@Test
	void theCardNamesExactlyTheRightItGives() throws Exception {
		AString owner = owner("always-said");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		write("w/notes/a", "1", tau);
		asks(owner, () -> run("v/ops/covia/delete", Maps.of("path", "w/notes/a"), tau));
		String offered = card(owner).asks().get(1).prompt();
		answer(owner, true, true);
		List<ACell> given = given(owner);
		assertEquals(List.of(AgentPermissions.cap("w/notes", "crud/delete")), given);
		assertTrue(offered.contains(AgentPermissions.alwaysWords(given.get(0))), offered);
	}

	@Test
	void anItemInNoFolderIsAllowedOnItsOwn() throws Exception {
		AString owner = owner("always-item");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		write("w/plan", "1", tau);
		write("w/other", "1", tau);
		asks(owner, () -> write("w/plan", "2", tau));
		answer(owner, true, true);
		assertEquals(List.of("w/plan"), places(owner));
		write("w/plan", "3", tau);
		asks(owner, () -> write("w/other", "2", tau));
		answer(owner, false, false);
	}

	@Test
	void aFileFolderADriveAndTheVaultEachStopAsking() throws Exception {
		AString owner = owner("always-files");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		run("v/ops/dlfs/create-drive", Maps.of("drive", "papers"), RequestContext.of(owner));
		String folder = "old reports " + System.nanoTime();
		record Place(String ops, AMap<AString, ACell> where, String right) { }
		for (Place p : List.of(
				new Place("v/ops/file/", Maps.of("root", "files"), "file://files/"),
				new Place("v/ops/dlfs/", Maps.of("drive", "papers"), "dlfs/papers/"),
				new Place("v/ops/vault/", Maps.empty(), "dlfs/vault/"))) {
			AMap<AString, ACell> top = in(p.where(), "top-" + folder), a = in(p.where(), folder + "/a"), b = in(p.where(), folder + "/b");
			run(p.ops() + "mkdir", in(p.where(), folder), tau);
			for (AMap<AString, ACell> f : List.of(top, a, b)) run(p.ops() + "write", holding(f, "1"), tau);

			// Overwriting: anywhere in the file folder or drive.
			asks(owner, () -> run(p.ops() + "write", holding(a, "2"), tau));
			answer(owner, true, true);
			assertTrue(given(owner).contains(AgentPermissions.cap(p.right(), "crud/write")), p.right() + " in " + given(owner));
			for (AMap<AString, ACell> f : List.of(top, a, b)) run(p.ops() + "write", holding(f, "3"), tau);

			// Deleting: in that folder only.
			asks(owner, () -> run(p.ops() + "delete", a, tau));
			answer(owner, true, true);
			assertTrue(given(owner).contains(AgentPermissions.cap(p.right() + folder, "crud/delete")), p.right() + " in " + given(owner));
			run(p.ops() + "delete", a, tau);
			run(p.ops() + "delete", b, tau);
			asks(owner, () -> run(p.ops() + "delete", top, tau));
			answer(owner, false, false);
		}
	}

	private static AMap<AString, ACell> in(AMap<AString, ACell> where, String path) {
		return where.assoc(Strings.create("path"), Strings.create(path));
	}

	private static AMap<AString, ACell> holding(AMap<AString, ACell> file, String content) {
		return file.assoc(Strings.create("content"), Strings.create(content));
	}

	@Test
	void aPlainApprovalOrADeclineGivesNothingLasting() throws Exception {
		AString owner = owner("always-not");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		write("w/notes/a", "1", tau);
		write("w/notes/b", "1", tau);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, true, false);
		write("w/notes/a", "2", tau);
		asks(owner, () -> write("w/notes/b", "2", tau));
		// Declined with the offer ticked: no is no.
		answer(owner, false, true);
		assertThrows(Exception.class, () -> write("w/notes/b", "2", tau));
		assertEquals(List.of(), given(owner));
	}

	@Test
	void twoAnswersGivenTogetherBothHold() throws Exception {
		AString owner = owner("always-both");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		List<String> folders = List.of("a", "b", "c", "d", "e", "f");
		for (String f : folders) {
			write("w/" + f + "/x", "1", tau);
			assertThrows(Exception.class, () -> write("w/" + f + "/x", "2", tau));
		}
		List<CompletableFuture<Void>> acted = new java.util.ArrayList<>();
		for (Inbox.Request r : requests(owner)) acted.add(gate().settled(r.id()));
		List<CompletableFuture<Void>> answers = requests(owner).stream().map(r -> CompletableFuture.runAsync(() -> {
			try {
				Inbox.answer(shared.venue().clientAs(owner.toString()), r.id(),
					new Inbox.Answer(Map.of("ok", true, OwnAsks.ALWAYS, true), Map.of(), List.of(), null));
			} catch (Exception e) {
				throw new java.util.concurrent.CompletionException(e);
			}
		}, t -> Thread.ofVirtual().start(t))).toList();
		for (CompletableFuture<Void> f : answers) f.get(10, TimeUnit.SECONDS);
		for (CompletableFuture<Void> f : acted) f.get(10, TimeUnit.SECONDS);
		assertEquals(folders.stream().map(f -> "w/" + f).toList(), places(owner).stream().sorted().toList());
	}

	@Test
	void takenBackItAsksThereAgain() throws Exception {
		AString owner = owner("always-undo");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		write("w/notes/a", "1", tau);
		write("w/notes/b", "1", tau);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, true, true);
		write("w/notes/b", "2", tau);
		ACell right = given(owner).get(0);
		assertTrue(Tau.changeAgentCaps(shared.venue(), owner.toString(), "Tau", caps -> AgentPermissions.askFirst(caps, right)));
		assertEquals(AgentPermissions.ASSISTANT, caps(owner), "back to what it was made with");
		asks(owner, () -> write("w/notes/b", "3", tau));
		answer(owner, false, false);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, false, false);
	}

	@Test
	void deletingInAPlaceNeverStretchesToTheWholeOfIt() throws Exception {
		AString owner = owner("always-whole");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		run("v/ops/dlfs/create-drive", Maps.of("drive", "papers"), RequestContext.of(owner));
		for (String ops : List.of("v/ops/dlfs/", "v/ops/vault/")) {
			AMap<AString, ACell> at = ops.contains("dlfs") ? Maps.of("drive", "papers", "path", "a.txt") : Maps.of("path", "a.txt");
			run(ops + "write", at.assoc(Strings.create("content"), Strings.create("1")), tau);
			asks(owner, () -> run(ops + "delete", at, tau));
			answer(owner, true, true);
		}
		for (String drive : List.of("papers", "vault")) {
			asks(owner, () -> run("v/ops/dlfs/delete-drive", Maps.of("drive", drive), tau));
			assertEquals(1, card(owner).asks().size(), "nor is that ever offered");
			answer(owner, false, false);
		}
	}

	@Test
	void aYesAfterTheRightWasTakenAwayGivesNothingBack() throws Exception {
		AString owner = owner("always-revoked");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		write("w/notes/a", "1", tau);
		asks(owner, () -> write("w/notes/a", "2", tau));
		ACell reads = Vectors.of(AgentPermissions.cap("v/ops/", "invoke"), AgentPermissions.cap("w/", "crud/read"));
		assertTrue(Tau.changeAgentCaps(shared.venue(), owner.toString(), "Tau", caps -> reads));
		answer(owner, true, true);
		assertEquals(reads, caps(owner));
	}

	@Test
	void onlyAChangeInAPlaceThatCanBeNamedIsOffered() throws Exception {
		AString owner = owner("always-offer");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		run("v/ops/secret/set", Maps.of("name", "SPARE", "value", "one"), RequestContext.of(owner));
		asks(owner, () -> run("v/ops/secret/set", Maps.of("name", "SPARE", "value", "two"), tau));
		assertEquals(1, card(owner).asks().size(), "a stored key is asked about every time");
		answer(owner, false, false);
		asks(owner, () -> run("v/ops/agent/create", Maps.of("agentId", "helper", "config",
			Maps.of("caps", Vectors.of(AgentPermissions.cap("w/", "crud/read")))), tau));
		assertEquals(1, card(owner).asks().size(), "so is giving another agent permissions");
		answer(owner, false, false);
		write("w/plans/../a", "1", tau);
		asks(owner, () -> write("w/plans/../a", "2", tau));
		assertEquals(1, card(owner).asks().size(), "and a path with a step that could be read two ways");
		answer(owner, false, false);
	}

	@Test
	void anAgentMayNotHandOnWhatItNeedNotAskFor() throws Exception {
		AString owner = owner("always-hand-on");
		RequestContext tau = agent(owner, AgentPermissions.ASSISTANT);
		write("w/notes/a", "1", tau);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, true, true);
		Exception refused = assertThrows(Exception.class, () -> run("v/ops/agent/create", Maps.of("agentId", "helper",
			"config", Maps.of("caps", Vectors.of(given(owner).get(0)))), tau));
		assertFalse(rootMessage(refused).contains("Waiting"), rootMessage(refused));
		assertEquals(0, open(owner));
	}

	interface Body {
		void run() throws Exception;
	}

	/** {@code call} raises one card and is refused as waiting for it. */
	private static void asks(AString owner, Body call) {
		Exception waiting = assertThrows(Exception.class, call::run);
		assertTrue(rootMessage(waiting).contains("Waiting for the owner's approval"), rootMessage(waiting));
		assertEquals(1, open(owner));
	}

	private static void write(String path, String value, RequestContext ctx) throws Exception {
		run("v/ops/covia/write", Maps.of("path", path, "value", value), ctx);
	}

	/** The owner's assistant, with {@code caps}. */
	private static RequestContext agent(AString owner, ACell caps) throws Exception {
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", caps)), RequestContext.of(owner));
		return shared.venue().engine().context(owner, Principals.agentDID(owner, Strings.create("Tau")));
	}

	private static ACell caps(AString owner) {
		return RT.getIn(shared.venue().agentRecord(owner.toString(), "Tau"), "config", "caps");
	}

	private static List<ACell> given(AString owner) {
		return AgentPermissions.always(caps(owner));
	}

	private static List<String> places(AString owner) {
		return given(owner).stream().map(g -> RT.getIn(g, "with").toString()).toList();
	}

	private static List<Inbox.Request> requests(AString owner) {
		return Inbox.parse(shared.venue().inbox(owner.toString()), owner.toString());
	}

	private static int open(AString owner) {
		return (int) requests(owner).stream().filter(Inbox.Request::open).count();
	}

	private static Inbox.Request card(AString owner) {
		return requests(owner).stream().filter(Inbox.Request::open).findFirst().orElseThrow();
	}

	private static ChangeGate gate() {
		return shared.venue().engine().findAdapter(TauAdapter.class).changeGate();
	}

	/** Answers the open card, and returns once the gate has acted on the answer. */
	private static void answer(AString owner, boolean ok, boolean always) throws Exception {
		Inbox.Request r = card(owner);
		CompletableFuture<Void> acted = gate().settled(r.id());
		Inbox.answer(shared.venue().clientAs(owner.toString()), r.id(), new Inbox.Answer(
			always ? Map.of("ok", ok, OwnAsks.ALWAYS, true) : Map.of("ok", ok), Map.of(), List.of(), null));
		acted.get(10, TimeUnit.SECONDS);
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(shared.venue().did()));
		shared.venue().engine().getVenueState().users().ensure(did.toString());
		// Every card here is answered after the call gave up, never while it waits.
		return ShortGateWaits.givingUpSoon(did);
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return shared.venue().engine().jobs().invokeInternal(op, input, ctx).get(30, TimeUnit.SECONDS);
	}

	private static String rootMessage(Throwable t) {
		Throwable c = t;
		while (c.getCause() != null && c.getCause() != c) c = c.getCause();
		return String.valueOf(c.getMessage());
	}
}
