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
 * Always allow on a change's card: the owner's one answer is kept, and the
 * gate lets that agent make that kind of change in that place from then on,
 * and nowhere and nothing else, until the owner takes it back.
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
		RequestContext tau = agent(owner, "Tau");
		for (String p : List.of("w/notes/a", "w/notes/b", "w/notes/deep/c", "w/plans/d", "w/notesmore/e")) write(p, "1", tau);

		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, true, true);
		assertEquals(List.of("w/notes"), places(owner));
		for (String p : List.of("w/notes/a", "w/notes/b", "w/notes/deep/c")) write(p, "3", tau);
		run("v/ops/covia/copy", Maps.of("from", "w/plans/d", "to", "w/notes/b"), tau);
		assertEquals(0, open(owner), "no card for anything in that folder");
		assertEquals(AgentPermissions.ASSISTANT, RT.getIn(shared.venue().agentRecord(owner.toString(), "Tau"), "config", "caps"),
			"its rights stay gated: the gate decides");

		asks(owner, () -> write("w/plans/d", "2", tau));
		answer(owner, false, false);
		asks(owner, () -> write("w/notesmore/e", "2", tau));
		answer(owner, false, false);
		asks(owner, () -> run("v/ops/covia/delete", Maps.of("path", "w/notes/b"), tau));
		answer(owner, false, false);
	}

	@Test
	void theCardNamesExactlyWhatItAllows() throws Exception {
		AString owner = owner("always-said");
		RequestContext tau = agent(owner, "Tau");
		write("w/notes/a", "1", tau);
		asks(owner, () -> run("v/ops/covia/delete", Maps.of("path", "w/notes/a"), tau));
		String offered = card(owner).asks().get(1).prompt();
		answer(owner, true, true);
		AllowedChange given = given(owner).get(0);
		assertTrue(given.delete());
		assertEquals("w/notes", given.place());
		assertTrue(offered.contains(given.words()), offered);
	}

	/** A person's name may be the very letter that marks an agent in its principal. */
	@Test
	void theOwnerIsAskedAndTheirAnswerKeptWhateverTheyAreCalled() throws Exception {
		AString owner = owner("g");
		RequestContext tau = agent(owner, "Tau");
		write("w/notes/a", "1", tau);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, true, true);
		assertEquals(List.of("w/notes"), places(owner));
		write("w/notes/a", "3", tau);
		run("v/ops/agent/delete", Maps.of("agentId", "Tau", "remove", true), RequestContext.of(owner));
		assertEquals(List.of(), places(owner), "and it goes with the agent");
	}

	@Test
	void anItemInNoFolderIsAllowedOnItsOwn() throws Exception {
		AString owner = owner("always-item");
		RequestContext tau = agent(owner, "Tau");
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
		RequestContext tau = agent(owner, "Tau");
		run("v/ops/dlfs/create-drive", Maps.of("drive", "papers"), RequestContext.of(owner));
		String folder = "old reports " + System.nanoTime();
		record Place(String ops, AMap<AString, ACell> where, String name) { }
		for (Place p : List.of(
				new Place("v/ops/file/", Maps.of("root", "files"), "file://files"),
				new Place("v/ops/dlfs/", Maps.of("drive", "papers"), "dlfs/papers"),
				new Place("v/ops/vault/", Maps.empty(), "dlfs/vault"))) {
			AMap<AString, ACell> top = in(p.where(), "top-" + folder), a = in(p.where(), folder + "/a"), b = in(p.where(), folder + "/b");
			run(p.ops() + "mkdir", in(p.where(), folder), tau);
			for (AMap<AString, ACell> f : List.of(top, a, b)) run(p.ops() + "write", holding(f, "1"), tau);
			asks(owner, () -> run(p.ops() + "write", holding(a, "2"), tau));
			answer(owner, true, true);
			for (AMap<AString, ACell> f : List.of(top, a, b)) run(p.ops() + "write", holding(f, "3"), tau);
			asks(owner, () -> run(p.ops() + "delete", a, tau));
			answer(owner, true, true);
			for (AMap<AString, ACell> f : List.of(top, a, b)) run(p.ops() + "delete", f, tau);
			assertEquals(2, places(owner).stream().filter(p.name()::equals).count(), p.name() + " in " + places(owner));
		}
		// Dropping a drive is not deleting something in it, whatever is allowed there.
		for (String drive : List.of("papers", "vault")) {
			asks(owner, () -> run("v/ops/dlfs/delete-drive", Maps.of("drive", drive), tau));
			assertEquals(1, card(owner).asks().size(), "nor is it ever offered");
			answer(owner, false, false);
		}
	}

	@Test
	void aDrivesRenameAsksEachTimeAndWhatWasAllowedStaysWithNoName() throws Exception {
		AString owner = owner("always-rename");
		RequestContext tau = agent(owner, "Tau");
		run("v/ops/dlfs/create-drive", Maps.of("drive", "papers"), RequestContext.of(owner));
		run("v/ops/dlfs/write", Maps.of("drive", "papers", "path", "a.txt", "content", "kept"), tau);
		for (String place : List.of("dlfs/papers", "dlfs/letters", "dlfs/other")) app().allow(owner, new AllowedChange("Tau", true, place, 1));

		Body rename = () -> run("v/ops/dlfs/rename-drive", Maps.of("drive", "papers", "to", "letters", "overwrite", true), tau);
		asks(owner, rename);
		Inbox.Request card = card(owner);
		assertEquals(1, card.asks().size(), "always allowing it is never offered");
		assertEquals("Rename the drive “papers” to “letters”?", card.title());
		assertEquals(3, given(owner).size(), "nothing is taken back until the owner approves");
		answer(owner, true, false);
		rename.run();
		assertEquals(List.of("dlfs/other"), places(owner));
		assertEquals("kept", str(RT.getIn(run("v/ops/dlfs/read", Maps.of("drive", "letters", "path", "a.txt"), tau), "content")));

		asks(owner, () -> run("v/ops/dlfs/rename-drive", Maps.of("drive", "letters", "to", "papers"), tau));
		answer(owner, true, false);
		asks(owner, () -> run("v/ops/dlfs/rename-drive", Maps.of("drive", "letters", "to", "notes"), tau));
		answer(owner, false, false);
		assertThrows(Exception.class, () -> run("v/ops/dlfs/rename-drive", Maps.of("drive", "letters"), tau));
		assertThrows(Exception.class, () -> run("v/ops/dlfs/rename-drive", Maps.of("drive", "letters", "to", "a/b"), tau));
		assertEquals(0, open(owner), "a call without a usable new name asks nothing");
	}

	@Test
	void whatWasAllowedInADriveGoesWhenAnAgentDeletesOrMakesOne() throws Exception {
		AString owner = owner("always-drive-gone");
		RequestContext tau = agent(owner, "Tau");
		run("v/ops/dlfs/create-drive", Maps.of("drive", "papers"), RequestContext.of(owner));
		app().allow(owner, new AllowedChange("Tau", true, "dlfs/papers", 1));
		// A path the operation ignores never stands in for the drive it deletes.
		Body delete = () -> run("v/ops/dlfs/delete-drive", Maps.of("drive", "papers", "path", "old.txt"), tau);
		asks(owner, delete);
		assertEquals("Delete the drive “papers” and everything in it?", card(owner).title());
		answer(owner, true, false);
		delete.run();
		assertEquals(List.of(), places(owner));

		app().allow(owner, new AllowedChange("Tau", true, "dlfs/papers", 1));
		run("v/ops/dlfs/create-drive", Maps.of("drive", "papers"), tau);
		assertEquals(List.of(), places(owner));
	}

	@Test
	void aDrivesCardNamesTheDriveTheCallReachesHoweverItIsNamed() throws Exception {
		AString owner = owner("always-drive-named");
		RequestContext tau = agent(owner, "Tau");
		for (String d : List.of("a", "b", "c", "d")) {
			run("v/ops/dlfs/create-drive", Maps.of("drive", d), RequestContext.of(owner));
			app().allow(owner, new AllowedChange("Tau", true, "dlfs/" + d, 1));
		}
		record Call(String drive, AMap<AString, ACell> input) { }
		for (Call c : List.of(new Call("a", Maps.of("name", "a")), new Call("b", Maps.of("name", "b")),
				new Call("c", Maps.of("drive", 5, "name", "c")), new Call("d", Maps.of("drive", owner + "/d#x")))) {
			Body delete = () -> run("v/ops/dlfs/delete-drive", c.input(), tau);
			asks(owner, delete);
			assertEquals("Delete the drive “" + c.drive() + "” and everything in it?", card(owner).title());
			answer(owner, true, false);
			delete.run();
			assertFalse(places(owner).contains("dlfs/" + c.drive()));
		}
		assertThrows(Exception.class, () -> run("v/ops/dlfs/delete-drive", Maps.empty(), tau));
		assertEquals(0, open(owner));
	}

	@Test
	void makingADriveNeverAsksAndKeepsWhatWasAllowedInOneThatIsThere() throws Exception {
		AString owner = owner("always-drive-made");
		RequestContext tau = agent(owner, "Tau");
		app().allow(owner, new AllowedChange("Tau", true, "dlfs/new", 1));
		run("v/ops/dlfs/create-drive", Maps.of("drive", "new", "overwrite", true), tau);
		assertEquals(List.of(), places(owner));
		app().allow(owner, new AllowedChange("Tau", true, "dlfs/new", 1));
		run("v/ops/dlfs/create-drive", Maps.of("drive", "new"), tau);
		assertEquals(List.of("dlfs/new"), places(owner));
	}

	private static String str(ACell c) {
		return String.valueOf(c);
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
		RequestContext tau = agent(owner, "Tau");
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
		RequestContext tau = agent(owner, "Tau");
		List<String> folders = List.of("a", "b", "c", "d", "e", "f");
		for (String f : folders) {
			write("w/" + f + "/x", "1", tau);
			assertThrows(Exception.class, () -> write("w/" + f + "/x", "2", tau));
		}
		List<CompletableFuture<Boolean>> acted = new java.util.ArrayList<>();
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
		for (CompletableFuture<Boolean> f : acted) f.get(10, TimeUnit.SECONDS);
		assertEquals(folders.stream().map(f -> "w/" + f).toList(), places(owner).stream().sorted().toList());
	}

	@Test
	void takenBackItAsksThereAgain() throws Exception {
		AString owner = owner("always-undo");
		RequestContext tau = agent(owner, "Tau");
		write("w/notes/a", "1", tau);
		write("w/notes/b", "1", tau);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, true, true);
		write("w/notes/b", "2", tau);
		app().askAgain(owner, given(owner).get(0));
		assertEquals(List.of(), given(owner));
		asks(owner, () -> write("w/notes/b", "3", tau));
		answer(owner, false, false);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, false, false);
	}

	@Test
	void answeredWhileTheCallWaitsItGoesAheadAndTakenBackLeavesNothingApproved() throws Exception {
		AString owner = owner("always-in-time");
		ChangeGate.ownerWaitMillis.put(owner.toString(), 10_000L);
		RequestContext tau = agent(owner, "Tau");
		write("w/notes/a", "1", tau);
		// The gate rules on the calling thread, so the call waits on one of its own.
		CompletableFuture<Void> waiting = CompletableFuture.runAsync(() -> {
			try {
				write("w/notes/a", "2", tau);
			} catch (Exception e) {
				throw new java.util.concurrent.CompletionException(e);
			}
		}, t -> Thread.ofVirtual().start(t));
		long until = System.currentTimeMillis() + 10_000;
		while ((open(owner) == 0 || gate().settled(card(owner).id()) == null) && System.currentTimeMillis() < until) Thread.onSpinWait();
		answer(owner, true, true);
		waiting.get(10, TimeUnit.SECONDS);
		app().askAgain(owner, given(owner).get(0));
		ShortGateWaits.givingUpSoon(owner);
		asks(owner, () -> write("w/notes/a", "2", tau));
		answer(owner, false, false);
	}

	@Test
	void itIsForThatAgentAloneAndGoesWithIt() throws Exception {
		AString owner = owner("always-whose");
		RequestContext tau = agent(owner, "Tau"), scout = agent(owner, "Scout");
		write("w/notes/a", "1", tau);
		for (RequestContext each : List.of(tau, scout)) {
			asks(owner, () -> write("w/notes/a", "2", each));
			answer(owner, true, true);
			write("w/notes/a", "3", each);
		}
		assertEquals(List.of("Tau", "Scout"), given(owner).stream().map(AllowedChange::agent).toList());
		run("v/ops/agent/delete", Maps.of("agentId", "Scout", "remove", true), RequestContext.of(owner));
		assertEquals(List.of("Tau"), given(owner).stream().map(AllowedChange::agent).toList());
		RequestContext another = agent(owner, "Scout");
		asks(owner, () -> write("w/notes/a", "4", another));
		answer(owner, false, false);
	}

	@Test
	void theListReadsBackButNobodyWritesToItDirectly() throws Exception {
		AString owner = owner("always-read-only");
		RequestContext tau = agent(owner, "Tau");
		AllowedChange given = new AllowedChange("Tau", false, "w/notes", 1), wished = new AllowedChange("Tau", true, "w/notes", 1);
		app().allow(owner, given);
		String list = "x/brightside/allowed-changes/Tau/";
		assertEquals(given.toCell(), RT.getIn(run("v/ops/covia/read", Maps.of("path", list + given.key()), RequestContext.of(owner)), "value"));
		for (RequestContext who : List.of(tau, RequestContext.of(owner))) {
			assertThrows(Exception.class, () -> run("v/ops/covia/write", Maps.of("path", list + wished.key(), "value", wished.toCell()), who));
			assertThrows(Exception.class, () -> run("v/ops/covia/delete", Maps.of("path", list + given.key()), who));
		}
		assertEquals(List.of(given), given(owner));
	}

	@Test
	void onlyAChangeInAPlaceThatCanBeNamedIsOffered() throws Exception {
		AString owner = owner("always-offer");
		RequestContext tau = agent(owner, "Tau");
		run("v/ops/secret/set", Maps.of("name", "SPARE", "value", "one"), RequestContext.of(owner));
		asks(owner, () -> run("v/ops/secret/set", Maps.of("name", "SPARE", "value", "two"), tau));
		assertEquals(1, card(owner).asks().size(), "a stored key is asked about every time");
		answer(owner, false, false);
		asks(owner, () -> run("v/ops/agent/create", Maps.of("agentId", "helper", "config",
			Maps.of("caps", Vectors.of(Maps.of("with", "w/", "can", "crud/read")))), tau));
		assertEquals(1, card(owner).asks().size(), "so is giving another agent permissions");
		answer(owner, false, false);
		write("w/plans/../a", "1", tau);
		asks(owner, () -> write("w/plans/../a", "2", tau));
		assertEquals(1, card(owner).asks().size(), "and a path with a step that could be read two ways");
		answer(owner, false, false);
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

	/** One of the owner's agents, {@code id}, with the assistant's rights. */
	private static RequestContext agent(AString owner, String id) throws Exception {
		run("v/ops/agent/create", Maps.of("agentId", id, "config", Maps.of("caps", AgentPermissions.ASSISTANT)),
			RequestContext.of(owner));
		return shared.venue().engine().context(owner, Principals.agentDID(owner, Strings.create(id)));
	}

	private static TauAdapter app() {
		return shared.venue().engine().findAdapter(TauAdapter.class);
	}

	private static List<AllowedChange> given(AString owner) {
		return app().allowedChanges(owner);
	}

	private static List<String> places(AString owner) {
		return given(owner).stream().map(AllowedChange::place).toList();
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
		return app().changeGate();
	}

	/** Answers the open card, and returns once the gate has acted on the answer. */
	private static void answer(AString owner, boolean ok, boolean always) throws Exception {
		Inbox.Request r = card(owner);
		CompletableFuture<Boolean> acted = gate().settled(r.id());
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
