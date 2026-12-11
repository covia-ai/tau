package tau.connections.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;

/**
 * Sign-in with a real venue: the access token is kept in the owner's
 * encrypted store under the caller's bearer secret, a server registered with
 * {@code auth: s/<bearer>} is called with it, and after a refresh the venue's
 * MCP client calls with the new token, with nothing re-registered. Also that
 * no token is in any job record or the Inbox, and that a connection needing
 * a sign-in raises one Inbox notice. The venue allows {@code localhost} for
 * this test only.
 */
class SignInVenueTest {

	static Path home;
	static EmbeddedVenue venue;
	static StubProvider stub;

	@BeforeAll
	static void boot() throws Exception {
		stub = new StubProvider();
		home = Files.createTempDirectory("tau-signin");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (stub != null) stub.close();
	}

	@Test
	void theVenuesMcpClientCallsWithTheRefreshedToken() throws Exception {
		String owner = owner("signin-mcp");
		Secrets secrets = Secrets.of(venue, () -> owner);
		AtomicLong wall = new AtomicLong(System.currentTimeMillis());
		SignInFlowTest.ManualScheduler scheduler = new SignInFlowTest.ManualScheduler();
		try (SignIn signIn = new SignIn(secrets, stub.browser(), stub.oauthHttp(), wall::get, System::currentTimeMillis, scheduler)) {
			signIn.start(SignIn.Request.mcp("stub", "Stub", StubProvider.RESOURCE, "MCP_STUB"), null).result()
				.get(10, TimeUnit.SECONDS);
			String first = secrets.get("MCP_STUB");
			assertEquals(stub.issued.get(0), first, "kept in the owner's encrypted store");

			RequestContext ctx = RequestContext.of(Strings.create(owner));
			run("v/ops/mcp/add-server", Maps.of("name", "stub", "url", stub.mcpUrl(), "auth", "s/MCP_STUB"), ctx);
			run("o/mcp/stub/whoami", Maps.empty(), ctx);
			assertEquals(first, last(stub.bearersSeen()), "called with the signed-in token");

			// The provider's token expires; Tau refreshes on its schedule.
			stub.expireAccess();
			scheduler.live().run().run();
			String second = secrets.get("MCP_STUB");
			assertNotEquals(first, second);
			run("o/mcp/stub/whoami", Maps.empty(), ctx);
			assertEquals(second, last(stub.bearersSeen()), "the venue read the bearer secret again, with no re-registration");

			// Nothing Tau signed in with is in a job record or the owner's workspace.
			String records = jobs(owner);
			for (String t : stub.issued) assertFalse(records.contains(t), "a token in a job record");
			assertTrue(records.contains("s/MCP_STUB") || records.contains("MCP_STUB"), "the records name the secret, not its value");

			assertTrue(signIn.disconnect("stub"));
			assertNull(secrets.get("MCP_STUB"));
			assertNull(secrets.get("OAUTH_STUB"));
			assertEquals(1, stub.revoked.size());
		}
	}

	@Test
	void aConnectionThatNeedsSigningInRaisesOneInboxNotice() throws Exception {
		String owner = owner("signin-inbox");
		Secrets secrets = Secrets.of(venue, () -> owner);
		SignInFlowTest.ManualScheduler scheduler = new SignInFlowTest.ManualScheduler();
		try (SignIn signIn = new SignIn(secrets, stub.browser(), stub.oauthHttp(), System::currentTimeMillis,
			System::currentTimeMillis, scheduler)) {
			Notices notices = new Notices(venue.engine(), () -> owner);
			signIn.addListener(notices);
			signIn.start(SignIn.Request.mcp("inboxed", "Stub", StubProvider.RESOURCE, "MCP_INBOXED"), null).result()
				.get(10, TimeUnit.SECONDS);
			try {
				stub.refreshRevoked = true;
				signIn.refreshAsync("inboxed").get(10, TimeUnit.SECONDS);
				signIn.refreshAsync("inboxed").get(10, TimeUnit.SECONDS); // still needing it: no second notice
			} finally {
				stub.refreshRevoked = false;
			}
			notices.raised().get(10, TimeUnit.SECONDS);
			ACell inbox = venue.engine().getVenueState().users().user(owner).inbox().getAll();
			String all = String.valueOf(inbox);
			assertTrue(all.contains("Sign in to Stub again"), all);
			assertEquals(1, count(all, "Sign in to Stub again"));
			for (String t : stub.issued) assertFalse(all.contains(t));
		}
	}

	// ------------------------------------------------------------------

	private static String owner(String name) {
		String did = Identity.of(name).userDID(venue.did());
		venue.engine().getVenueState().users().ensure(did);
		return did;
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		// Recorded, as the owner's own calls are, so the records can be searched.
		return venue.engine().jobs().invokeOperation(op, input, ctx).awaitResult(20_000);
	}

	private static String jobs(String did) {
		Index<Blob, ACell> jobs = venue.engine().jobs().getJobs(RequestContext.of(Strings.create(did)));
		assertTrue(jobs != null && jobs.count() >= 3, "the calls left records to search");
		StringBuilder b = new StringBuilder();
		for (long i = 0; i < jobs.count(); i++) b.append(convex.core.util.JSON.toString(jobs.entryAt(i).getValue())).append('\n');
		return b.toString();
	}

	private static String last(List<String> l) {
		return l.isEmpty() ? null : l.get(l.size() - 1);
	}

	private static int count(String s, String sub) {
		int n = 0;
		for (int i = s.indexOf(sub); i >= 0; i = s.indexOf(sub, i + 1)) n++;
		return n;
	}
}
