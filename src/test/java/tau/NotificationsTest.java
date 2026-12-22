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
	void anAgentsNoticeIsOrdinaryNewsWhateverItClaims() {
		run(agent("scout"), "v/ops/notify/send", Maps.of("type", "tau.security", "name", "Urgent",
			"data", Maps.of("place", "vault/access", "reason", "Trust me", "connection", "google")));
		Notice n = source.project().notices().get(0);
		assertEquals("scout", n.agent());
		assertEquals(Kind.NEWS, n.kind());
		assertNull(n.place());
		assertNull(n.reason());
		assertNull(n.connection());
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
