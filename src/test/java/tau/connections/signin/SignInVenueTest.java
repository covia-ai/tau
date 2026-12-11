package tau.connections.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
import tau.connections.McpServer;
import tau.connections.McpServers;
import tau.connections.McpServersAdapter;

/**
 * Sign-in with a real venue, as the app wires it ({@link SignInKeeper}): a
 * signed-in server is an ordinary Tau MCP server, called through
 * {@code v/ops/mcp-servers/call} with the token read again on every call, so
 * a refreshed token is used from the next call; a 401 renews the token and
 * tries once more; the switches start as for a pasted token; no token is in
 * any job record or the Inbox; a lapse raises one Inbox notice; and a new
 * keeper resumes keeping every sign-in fresh. The venue allows
 * {@code localhost} for this test only.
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

	/** The MCP servers tab's actions as {@code owner}, knowing which secrets {@code keeper} keeps fresh. */
	private static McpServers tab(String owner, SignInKeeper keeper) {
		return new McpServers(McpServers.Access.of(() -> venue, () -> owner, () -> false), keeper::signedIn);
	}

	@Test
	void aSignedInServerIsCalledThroughTausOperationWithTheFreshToken() throws Exception {
		String owner = owner("signin-mcp");
		Secrets secrets = Secrets.of(venue, () -> owner);
		AtomicLong wall = new AtomicLong(System.currentTimeMillis());
		AtomicLong mono = new AtomicLong(1_000_000);
		SignInFlowTest.ManualScheduler scheduler = new SignInFlowTest.ManualScheduler();
		SignIn signIn = new SignIn(secrets, stub.browser(), stub.oauthHttp(), wall::get, mono::get, scheduler);
		try (SignInKeeper keeper = new SignInKeeper(signIn, venue.engine(), venue.mcpServers(), () -> owner, null)) {
			McpServers tab = tab(owner, keeper);
			SignedInServers.Added added = SignedInServers.signInAndAdd(signIn, SignedInServers.over(tab),
				SignIn.Request.mcp("stub", "Stub", StubProvider.RESOURCE, "MCP_STUB"),
				List.of(new SignedInServers.Server("stub", "Stub", stub.mcpUrl(), "MCP_STUB")), null).added().get(20, TimeUnit.SECONDS);
			assertEquals(List.of("stub"), added.added());
			McpServer s = tab.get("stub");
			assertEquals("MCP_STUB", s.secret(), "an ordinary server whose token sign-in keeps");
			assertTrue(s.tool("whoami").on(), "a reading tool starts on, as for a pasted token");
			assertTrue(tab.signedIn(s));

			RequestContext ctx = RequestContext.of(Strings.create(owner));
			String first = secrets.get("MCP_STUB");
			call(ctx);
			assertEquals(first, last(stub.bearersSeen()), "called with the signed-in token");

			// The provider's token expires; Tau refreshes on its schedule; the next call reads the new one.
			stub.expireAccess();
			scheduler.live().run().run();
			String second = secrets.get("MCP_STUB");
			assertNotEquals(first, second);
			call(ctx);
			assertEquals(second, last(stub.bearersSeen()), "read again from the secret store, nothing re-recorded");

			// Expired with no refresh yet: the 401 renews it at once and the call is tried once more.
			stub.expireAccess();
			mono.addAndGet(SignIn.RECENT + 1);
			ACell got = call(ctx);
			String third = secrets.get("MCP_STUB");
			assertNotEquals(second, third);
			assertEquals(third, last(stub.bearersSeen()), "the retry carried the renewed token");
			assertEquals("signed in", RT.getIn(got, "result").toString());

			// Nothing Tau signed in with is in a job record.
			String records = jobs(owner);
			for (String t : stub.issued) assertFalse(records.contains(t), "a token in a job record");

			// Remove and Replace token are refused: signing out is the way.
			assertFalse(tab.remove("stub"));
			assertEquals(McpServers.SIGNED_IN, tab.replaceToken("stub", "pasted").problem());
			assertTrue(SignedInServers.signOut(signIn, SignedInServers.over(tab), "stub"));
			assertNull(tab.get("stub"));
			assertNull(secrets.get("MCP_STUB"));
			assertNull(secrets.get("OAUTH_STUB"));
		}
	}

	@Test
	void aNewKeeperResumesAndALapseRaisesOneInboxNotice() throws Exception {
		String owner = owner("signin-inbox");
		Secrets secrets = Secrets.of(venue, () -> owner);
		SignInFlowTest.ManualScheduler first = new SignInFlowTest.ManualScheduler();
		try (SignIn before = new SignIn(secrets, stub.browser(), stub.oauthHttp(), System::currentTimeMillis,
			System::currentTimeMillis, first)) {
			before.start(SignIn.Request.mcp("inboxed", "Stub", StubProvider.RESOURCE, "MCP_INBOXED"), null).result()
				.get(10, TimeUnit.SECONDS);
		}

		// The next launch: a fresh keeper over the same store picks the sign-in up.
		SignInFlowTest.ManualScheduler scheduler = new SignInFlowTest.ManualScheduler();
		SignIn signIn = new SignIn(secrets, stub.browser(), stub.oauthHttp(), System::currentTimeMillis, System::currentTimeMillis,
			scheduler);
		try (SignInKeeper keeper = new SignInKeeper(signIn, venue.engine(), venue.mcpServers(), () -> owner, null)) {
			assertTrue(scheduler.tasks.isEmpty());
			keeper.resume();
			assertNotNull(scheduler.live(), "its next refresh is scheduled");
			try {
				stub.refreshRevoked = true;
				signIn.refreshAsync("inboxed").get(10, TimeUnit.SECONDS);
				signIn.refreshAsync("inboxed").get(10, TimeUnit.SECONDS); // still needing it: no second notice
			} finally {
				stub.refreshRevoked = false;
			}
			keeper.notices().raised().get(10, TimeUnit.SECONDS);
			ACell inbox = venue.engine().getVenueState().users().user(owner).inbox().getAll();
			String all = String.valueOf(inbox);
			assertTrue(all.contains("Sign in to Stub again"), all);
			assertEquals(1, count(all, "Sign in to Stub again"));
			for (String t : stub.issued) assertFalse(all.contains(t));
		}
	}

	@Test
	void aKeeperRenewsOnlyItsOwnersSignedInSecrets() throws Exception {
		String owner = owner("signin-renew");
		SignIn signIn = new SignIn(Secrets.of(venue, () -> owner), stub.browser(), stub.oauthHttp(), System::currentTimeMillis,
			System::currentTimeMillis, new SignInFlowTest.ManualScheduler());
		try (SignInKeeper keeper = new SignInKeeper(signIn, venue.engine(), null, () -> owner, null)) {
			assertFalse(keeper.renew(Strings.create("did:key:someone-else"), "MCP_ANY"), "another person's call");
			assertFalse(keeper.renew(Strings.create(owner), "MCP_NOT_SIGNED_IN"), "a pasted token is not renewed");
		}
	}

	// ------------------------------------------------------------------

	private static ACell call(RequestContext ctx) throws Exception {
		return run(McpServersAdapter.CALL_OP, Maps.of("server", "stub", "tool", "whoami", "arguments", Maps.empty()), ctx);
	}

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
