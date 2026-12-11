package tau.connections.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;
import covia.grid.Job;
import covia.grid.Status;
import covia.grid.hitl.Hitl;
import covia.venue.Engine;
import covia.venue.RequestContext;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.OwnAsks;
import tau.SharedVenue;
import tau.StoreTestDirectory;

/**
 * "Sign in again" notices across a restart, on a persistent store: the next
 * run takes up a notice whose connection still needs signing in, so a yes
 * opens that sign-in and signing in withdraws it, raises no second notice for
 * it, and closes a notice whose connection no longer needs one.
 */
class NoticesRestartTest {

	@Test
	void theNextRunTakesUpTheNoticesTheLastRunRaised() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			var config = SharedVenue.config(directory.path())
				.assoc(covia.venue.Config.STORE, Strings.create(directory.path().resolve("venue.etch").toString()));
			String owner;
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				owner = Identity.of("notice-owner").userDID(venue.did());
				venue.engine().getVenueState().users().ensure(owner);
				String did = owner;
				Notices before = new Notices(venue.engine(), () -> did);
				for (String id : new String[] { "lapsed", "fixed", "removed" }) {
					before.changed(needing(id, "Stub " + id));
					before.raised().get(10, TimeUnit.SECONDS);
				}
				assertEquals(3, open(venue.engine(), owner).size());
			}

			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				Engine engine = venue.engine();
				String did = owner;
				CompletableFuture<String> yes = new CompletableFuture<>();
				Notices after = new Notices(engine, () -> did, yes::complete);
				Map<String, SignIn.Status> now = Map.of("lapsed", needing("lapsed", "Stub lapsed"),
					"fixed", new SignIn.Status("fixed", "Stub fixed", SignIn.State.CONNECTED, null, null, List.of(), null, 1));
				Notices.Lookup lookup = new Notices.Lookup() {
					@Override
					public SignIn.Status apply(String id) {
						return now.getOrDefault(id, SignIn.Status.none(id));
					}

					@Override
					public List<SignIn.Status> all() {
						return List.copyOf(now.values());
					}
				};
				assertEquals(1, after.adopt(lookup), "only the connection still needing a sign-in");
				assertEquals(0, after.adopt(lookup), "taking up twice changes nothing");
				List<OwnAsks.Open> open = open(engine, owner);
				assertEquals(1, open.size(), "the other two are closed");
				assertEquals(3, engine.getVenueState().users().user(owner).inbox().getAll().count(), "their records kept");

				// Still needing it, as the resume may say: no second notice.
				after.changed(needing("lapsed", "Stub lapsed"));
				assertEquals(1, open(engine, owner).size());

				// Answered yes: the sign-in opens for that connection.
				AString id = Strings.create(open.get(0).id().toHexString());
				engine.jobs().invokeOperation("v/ops/hitl/respond", Hitl.answer(id.toString()).answer("signin", true).build(),
					RequestContext.of(Strings.create(owner))).awaitResult(10_000);
				assertEquals("lapsed", yes.get(10, TimeUnit.SECONDS));
			}
		}
	}

	@Test
	void signingInAfterARestartWithdrawsTheNotice() throws Exception {
		try (StoreTestDirectory directory = new StoreTestDirectory()) {
			var config = SharedVenue.config(directory.path())
				.assoc(covia.venue.Config.STORE, Strings.create(directory.path().resolve("venue.etch").toString()));
			String owner;
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				owner = Identity.of("notice-signer").userDID(venue.did());
				venue.engine().getVenueState().users().ensure(owner);
				String did = owner;
				Notices before = new Notices(venue.engine(), () -> did);
				before.changed(needing("lapsed", "Stub"));
				before.raised().get(10, TimeUnit.SECONDS);
			}
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				Engine engine = venue.engine();
				String did = owner;
				Notices after = new Notices(engine, () -> did);
				assertEquals(1, after.adopt(id -> needing(id, "Stub")));
				OwnAsks.Open notice = open(engine, owner).get(0);
				Job job = engine.jobs().getJob(notice.id());
				after.changed(new SignIn.Status("lapsed", "Stub", SignIn.State.CONNECTED, null, null, List.of(), null, 1));
				CompletableFuture<Void> ended = new CompletableFuture<>();
				job.subscribe(j -> {
					if (j.isFinished()) ended.complete(null);
				});
				if (job.isFinished()) ended.complete(null);
				ended.get(10, TimeUnit.SECONDS);
				assertEquals(Status.CANCELLED, job.getStatus());
				AMap<AString, ACell> record = engine.getVenueState().users().user(owner).inbox().request(notice.id()).getRecord();
				assertEquals(Hitl.CANCELLED, record.get(Hitl.STATUS));
				assertTrue(RT.getIn(record, Hitl.RESPONSE, Hitl.COMMENT) != null, "closed with its reason");
			}
		}
	}

	private static SignIn.Status needing(String id, String provider) {
		return new SignIn.Status(id, provider, SignIn.State.NEEDS_SIGN_IN, null, null, List.of(), null, 1);
	}

	private static List<OwnAsks.Open> open(Engine engine, String owner) {
		return OwnAsks.open(engine, Strings.create(owner));
	}
}
