package tau.connections.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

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
import tau.Notifications;
import tau.OwnAsks;
import tau.SharedVenue;
import tau.StoreTestDirectory;

/**
 * "Sign in again" notices across a restart, on a persistent store: one whose
 * connection still needs signing in stands with no second beside it, signing
 * in takes it back, and one no longer needed goes. A request from before Tau
 * had notices gives way to one.
 */
@Execution(ExecutionMode.CONCURRENT)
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
				for (String id : new String[] { "lapsed", "fixed", "removed" }) before.changed(needing(id, "Stub " + id));
				assertEquals(3, told(venue, owner).size());
			}

			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				String did = owner;
				Notices after = new Notices(venue.engine(), () -> did);
				Notices.Lookup lookup = lookup(needing("lapsed", "Stub lapsed"), connected("fixed", "Stub fixed"));
				assertEquals(1, after.adopt(lookup), "only the connection still needing a sign-in");
				assertEquals(1, after.adopt(lookup), "taking up twice changes nothing");
				List<Notifications.Notice> told = told(venue, owner);
				assertEquals(List.of("lapsed"), told.stream().map(Notifications.Notice::connection).toList());

				// Still needing it, as the resume may say, in other words: no second notice.
				after.changed(new SignIn.Status("lapsed", "Other", SignIn.State.NEEDS_SIGN_IN, null, null, List.of(), null, 1));
				assertEquals(told, told(venue, owner));
				after.changed(connected("lapsed", "Stub lapsed"));
				assertEquals(List.of(), told(venue, owner), "signing in takes it back");
				after.changed(needing("lapsed", "Stub lapsed"));
				assertTrue(told(venue, owner).get(0).unread(), "and the next lapse is news again");
			}
		}
	}

	@Test
	void signingInWhileLockedTakesTheNoticeBack() throws Exception {
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(java.nio.file.Files.createTempDirectory("tau-notice-locked")))) {
			String did = Identity.of("notice-locked").userDID(venue.did());
			venue.engine().getVenueState().users().ensure(did);
			AtomicReference<String> owner = new AtomicReference<>(did);
			Notices notices = new Notices(venue.engine(), owner::get);
			notices.changed(needing("lapsed", "Stub"));
			assertEquals(1, told(venue, did).size());
			owner.set(null);
			notices.changed(connected("lapsed", "Stub"));
			assertEquals(List.of(), told(venue, did));
		}
	}

	/** What Tau asked before it had notices, with its connection recorded and without, as earlier versions left them. */
	@Test
	void aRequestFromAnEarlierVersionGivesWayToANotice() throws Exception {
		try (EmbeddedVenue venue = EmbeddedVenue.launch(SharedVenue.config(java.nio.file.Files.createTempDirectory("tau-notice-old")))) {
			Engine engine = venue.engine();
			String did = Identity.of("notice-old").userDID(venue.did());
			engine.getVenueState().users().ensure(did);
			for (String provider : List.of("Recorded", "Unrecorded", "Fixed")) {
				ACell request = Hitl.request(Notices.title(provider)).ask(Hitl.approval("signin", "Sign in now?")).build();
				if (!"Unrecorded".equals(provider)) {
					request = OwnAsks.mark(request, OwnAsks.SIGNIN, Notices.CONNECTION, provider.toLowerCase(java.util.Locale.ROOT));
				}
				Job job = engine.jobs().invokeOperation("v/ops/hitl/request", request, RequestContext.of(Strings.create(did)));
				assertEquals(Status.INPUT_REQUIRED, job.getStatus());
			}
			Notices notices = new Notices(engine, () -> did);
			notices.adopt(lookup(needing("recorded", "Recorded"), needing("unrecorded", "Unrecorded"), connected("fixed", "Fixed")));
			assertEquals(List.of(), OwnAsks.open(engine, Strings.create(did)), "no question is left open");
			assertEquals(3, engine.getVenueState().users().user(did).inbox().getAll().count(), "their records are kept");
			assertEquals(java.util.Set.of("recorded", "unrecorded"),
				java.util.Set.copyOf(told(venue, did).stream().map(Notifications.Notice::connection).toList()));
		}
	}

	/**
	 * As the app wires it, over a real sign-in: a lapse raises the notice, an
	 * unlock's resume leaves it standing, and so does the next run's.
	 */
	@Test
	void aKeeperTakesUpItsNoticeAfterARestart() throws Exception {
		try (StubProvider stub = new StubProvider(); StoreTestDirectory directory = new StoreTestDirectory()) {
			var config = SharedVenue.config(directory.path())
				.assoc(covia.venue.Config.STORE, Strings.create(directory.path().resolve("venue.etch").toString()));
			AMap<AString, ACell> adapters = RT.ensureMap(config.get(covia.venue.Config.ADAPTERS));
			config = config.assoc(covia.venue.Config.ADAPTERS,
				adapters.assoc(Strings.create("http"), convex.core.data.Maps.of("allowedHosts", convex.core.data.Vectors.of("localhost"))));
			String owner;
			List<Notifications.Notice> raised;
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				owner = Identity.of("keeper-owner").userDID(venue.did());
				venue.engine().getVenueState().users().ensure(owner);
				String did = owner;
				SignIn signIn = new SignIn(Secrets.of(venue, () -> did), stub.browser(), stub.oauthHttp(),
					System::currentTimeMillis, System::currentTimeMillis, new SignInFlowTest.ManualScheduler());
				try (SignInKeeper keeper = new SignInKeeper(signIn, venue.engine(), venue.mcpServers(), () -> did)) {
					signIn.start(SignIn.Request.mcp("kept", "Stub", StubProvider.RESOURCE, "MCP_KEPT"), null).result()
						.get(10, TimeUnit.SECONDS);
					stub.refreshRevoked = true;
					signIn.refreshAsync("kept").get(10, TimeUnit.SECONDS);
					raised = told(venue, owner);
					assertEquals(List.of("kept"), raised.stream().map(Notifications.Notice::connection).toList());
					keeper.resume(); // an unlock
					assertEquals(raised, told(venue, owner));
				}
			}
			try (EmbeddedVenue venue = EmbeddedVenue.launch(config)) {
				String did = owner;
				SignIn signIn = new SignIn(Secrets.of(venue, () -> did), stub.browser(), stub.oauthHttp(),
					System::currentTimeMillis, System::currentTimeMillis, new SignInFlowTest.ManualScheduler());
				try (SignInKeeper keeper = new SignInKeeper(signIn, venue.engine(), venue.mcpServers(), () -> did)) {
					keeper.resume();
					assertEquals(raised, told(venue, owner), "taken up, not raised again");
				}
			}
		}
	}

	private static SignIn.Status needing(String id, String provider) {
		return new SignIn.Status(id, provider, SignIn.State.NEEDS_SIGN_IN, null, null, List.of(), null, 1);
	}

	private static SignIn.Status connected(String id, String provider) {
		return new SignIn.Status(id, provider, SignIn.State.CONNECTED, null, null, List.of(), null, 1);
	}

	private static Notices.Lookup lookup(SignIn.Status... connections) {
		return new Notices.Lookup() {
			@Override
			public SignIn.Status apply(String id) {
				return all().stream().filter(s -> s.id().equals(id)).findFirst().orElse(SignIn.Status.none(id));
			}

			@Override
			public List<SignIn.Status> all() {
				return List.of(connections);
			}
		};
	}

	private static List<Notifications.Notice> told(EmbeddedVenue venue, String owner) {
		return new Notifications.Source(venue.engine(), owner, owner).project().notices();
	}
}
