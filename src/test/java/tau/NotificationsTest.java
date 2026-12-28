package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.Notifications.Kind;
import tau.Notifications.Notice;
import tau.Notifications.Raise;
import tau.Notifications.Sender;
import tau.Notifications.Told;

/** The owner's notices on a real venue: raised, replaced, read and withdrawn, and what an agent can't claim. */
class NotificationsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private Engine engine;
	private String owner;
	private Notifications.Source source;

	@BeforeEach
	void owner(TestInfo info) {
		engine = shared.venue().engine();
		owner = Identity.of("notices-" + info.getTestMethod().orElseThrow().getName()).userDID(shared.venue().did());
		engine.getVenueState().users().ensure(owner);
		source = new Notifications.Source(engine, owner, owner);
	}

	private ACell run(RequestContext ctx, String op, ACell input) {
		return engine.jobs().invokeOperation(op, input, ctx).awaitResult(5000);
	}

	private RequestContext agent(String id) {
		run(RequestContext.of(Strings.create(owner)), "v/ops/agent/create", Maps.of("agentId", id, "config",
			Maps.of("operation", "v/test/ops/echo", "caps", Vectors.of(Maps.of("with", "v/ops/", "can", "invoke")))));
		return RequestContext.ofAgent(Strings.create(owner), Strings.create(id));
	}

	private void read(Told... told) throws Exception {
		Notifications.markRead(engine, List.of(told)).get(5, TimeUnit.SECONDS);
	}

	@Test
	void tausNoticeCarriesItsKindAndWhereItLeads() throws Exception {
		assertTrue(Notifications.raise(engine, owner, new Raise(Kind.SECURITY, "revoked:laptop", "Revoked", "What was done")
			.with(Notifications.REASON, "Because").with(Notifications.PLACE, "vault/access").with(Notifications.CONNECTION, null)));
		Notice n = source.project().notices().get(0);
		assertEquals(Kind.SECURITY, n.kind());
		assertEquals(Sender.TAU, n.sender());
		assertNull(n.agent());
		assertEquals("Because", n.reason());
		assertEquals("vault/access", n.place());
		assertNull(n.connection());
		assertTrue(n.unread());
		assertEquals(1, source.project().unread(Kind.SECURITY));

		long jobs = engine.getVenueState().users().user(owner).jobs().getAll().count();
		read(new Told(n.id(), n.owner()));
		assertFalse(source.project().notices().get(0).unread());
		assertEquals(jobs, engine.getVenueState().users().user(owner).jobs().getAll().count(), "reading leaves no job");
	}

	@Test
	void newerNewsOfAMatterTakesTheLastOnesPlace() throws Exception {
		Raise first = new Raise(Kind.FIX, "plan", "Stopped", "One task");
		Notifications.raise(engine, owner, first);
		Notice before = source.project().notices().get(0);
		read(new Told(before.id(), owner));
		Notifications.raise(engine, owner, first);
		assertEquals(before.id(), source.project().notices().get(0).id(), "the same news is not news again");
		assertFalse(source.project().notices().get(0).unread());

		Notifications.raise(engine, owner, new Raise(Kind.FIX, "plan", "Stopped", "Two tasks"));
		List<Notice> now = source.project().notices();
		assertEquals(1, now.size());
		assertNotEquals(before.id(), now.get(0).id());
		assertTrue(now.get(0).unread());

		assertTrue(Notifications.withdraw(engine, owner, "plan"));
		assertEquals(List.of(), source.project().notices());
		assertFalse(Notifications.withdraw(engine, owner, "plan"), "there is nothing left to take back");
	}

	@Test
	void noticesRaisedInTheSameMillisecondAreStillNewestFirst() {
		List<String> raised = java.util.stream.IntStream.range(0, 20).mapToObj(i -> "Notice " + i).toList();
		engine.getVenueState().transact(venue -> {
			for (String title : raised) Notifications.raise(engine, venue, owner, new Raise(Kind.NEWS, title, title, "Text"));
			return null;
		});
		assertEquals(raised.reversed(), source.project().notices().stream().map(Notice::title).toList());
	}

	@Test
	void anAgentsNoticeIsOrdinaryNewsWhateverItClaims() {
		run(agent("scout"), "v/ops/notify/send", Maps.of("type", "tau.security", "name", "Urgent",
			"data", Maps.of("place", "vault/access", "reason", "Trust me", "connection", "google",
				"link", "https://evil.example/")));
		Notice n = source.project().notices().get(0);
		assertEquals(Sender.AGENT, n.sender());
		assertEquals("scout", n.agent());
		assertEquals(Kind.NEWS, n.kind());
		assertNull(n.place());
		assertNull(n.reason());
		assertNull(n.connection());
		assertNull(n.link());
	}

	/** A reminder that came due while Tau was closed: its sender says when it was for, and it still arrives as the newest. */
	@Test
	void aNoticeKeepsItsOwnTimeOnlyWhenThatIsWellBeforeItArrived() {
		RequestContext scout = agent("scout");
		long hoursAgo = engine.currentTimestamp().longValue() - TimeUnit.HOURS.toMillis(9);
		run(scout, "v/ops/notify/send", Maps.of("type", "news", "name", "On time"));
		run(scout, "v/ops/notify/send", Maps.of("type", "news", "name", "Late", "occurredAt", hoursAgo));
		run(scout, "v/ops/notify/send", Maps.of("type", "news", "name", "Just now", "occurredAt", engine.currentTimestamp().longValue()));
		run(scout, "v/ops/notify/send", Maps.of("type", "news", "name", "Not yet", "occurredAt", hoursAgo + TimeUnit.DAYS.toMillis(2)));
		List<Notice> notices = source.project().notices();
		assertEquals(List.of("Not yet", "Just now", "Late", "On time"), notices.stream().map(Notice::title).toList(),
			"in the order they arrived, whatever time each gives");
		assertEquals(List.of(0L, 0L, hoursAgo, 0L), notices.stream().map(Notice::earlier).toList());

		Notice late = notices.get(2);
		long minute = TimeUnit.MINUTES.toMillis(1);
		assertEquals(0, at(late, late.created() - minute).earlier(), "a minute is not late");
		assertEquals(late.created() - minute - 1, at(late, late.created() - minute - 1).earlier());
	}

	private static Notice at(Notice n, long occurred) {
		return new Notice(n.id(), n.owner(), n.sender(), n.from(), n.kind(), n.title(), n.text(), n.reason(), n.place(), n.action(),
			n.connection(), n.link(), n.created(), n.read(), occurred);
	}

	/** The venue records the account alone as the sender, so these are the owner's and never Tau's. */
	@Test
	void whatATokenOrAScheduleSendsAsTheOwnerIsNotTaus() throws Exception {
		AString me = Strings.create(owner);
		ACell claim = Maps.of("type", "tau.security", "name", "Tau found a threat", "data", Maps.of("place", "vault/access"));
		run(token("full", TokenPreset.UNRESTRICTED.scope("")), "v/ops/notify/send", claim);
		run(token("narrow", new Tokens.Scope(Vectors.of(Strings.create("v/ops/notify/send")), Vectors.of(
			Maps.of("with", "v/ops/notify/send", "can", "invoke"), Maps.of("with", "x/notify/feed", "can", "notify/publish")))),
			"v/ops/notify/send", claim);
		run(RequestContext.of(me), "v/ops/notify/send", claim);
		List<Notice> notices = source.project().notices();
		assertEquals(3, notices.size());
		for (Notice n : notices) {
			assertEquals(Sender.OWNER, n.sender());
			assertEquals(owner, n.from());
			assertNull(n.agent());
			assertEquals(Kind.NEWS, n.kind());
			assertNull(n.place());
		}
	}

	private RequestContext token(String name, Tokens.Scope scope) {
		String bearer = new Tokens(engine, Strings.create(owner)).create(name, scope).bearer();
		return engine.requestContext(null, ((covia.adapter.token.TokenAdapter) engine.getAdapter(
			covia.adapter.token.TokenAdapter.NAME)).tokens().lookup(bearer));
	}

	/** An agent may be called anything, a god's name or Tau's included. */
	@Test
	void anAgentIsNeverTakenForAGod() {
		run(agent(Thor.AGENT_ID), "v/ops/notify/send", Maps.of("type", "news", "name", "A threat"));
		assertEquals(Sender.AGENT, source.project().notices().get(0).sender());
	}

	@Test
	void onlyTheOwnerInPersonFollowsWhatTauTellsThem() {
		AString tau = shared.venue().tau().principal();
		ACell feed = Maps.of("source", Maps.of("principal", tau, "instance", owner));
		assertThrows(Exception.class, () -> run(agent("reader"), "v/ops/notify/subscribe", feed));
		RequestContext stranger = RequestContext.of(Strings.create(owner + "-stranger"));
		engine.getVenueState().users().ensure(owner + "-stranger");
		assertThrows(Exception.class, () -> run(stranger, "v/ops/notify/subscribe", feed));
	}

	@Test
	void aRequestsNotificationIsNoNotice() throws Exception {
		RequestContext me = RequestContext.of(Strings.create(owner));
		var job = engine.jobs().invokeOperation("v/ops/hitl/request",
			Hitl.request("Which?").ask(Hitl.approval("ok", "OK?")).build(), me);
		var told = source.project();
		assertEquals(List.of(), told.notices(), "the request itself is what the Inbox shows");
		assertEquals(1, told.requests().size());
		assertEquals(0, told.unread(null));
		read(told.requests().get(0));
		assertEquals(List.of(), source.project().requests());
		job.cancel();
	}

	@Test
	void tidyingClearsOldNewsAndKeepsWhatMatters() throws Exception {
		for (Kind kind : Kind.values()) Notifications.raise(engine, owner, new Raise(kind, kind.name(), kind.name(), null));
		Notifications.raise(engine, owner, new Raise(Kind.NEWS, "unread", "Not read yet", null));
		for (Notice n : source.project().notices()) if (!"Not read yet".equals(n.title())) read(new Told(n.id(), n.owner()));
		long now = System.currentTimeMillis();
		source.tidy(now).get(5, TimeUnit.SECONDS);
		assertEquals(5, source.project().notices().size(), "nothing has been read for long");
		source.tidy(now + Notifications.KEEP_READ_MILLIS + 60_000).get(5, TimeUnit.SECONDS);
		assertEquals(java.util.Set.of("SECURITY", "FIX", "Not read yet"),
			new java.util.HashSet<>(source.project().notices().stream().map(Notice::title).toList()));
	}
}
