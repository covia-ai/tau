package tau.connections.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tau.KeyShapes;

/**
 * Google through the owner's own client, and the one-click providers: the
 * setup's checks on what is pasted, read-only scopes unless changes are
 * allowed, one sign-in feeding a server per chosen service through the seam,
 * nothing left behind when no server could be added, and the provider list
 * holding only https addresses with distinct bearer names.
 */
class GoogleAndProvidersTest {

	static final String CLIENT = "123456789012-abcdefghijklmnopqrstuvwxyz012345" + ".apps." + "googleusercontent.com" /* built so scanners see no client id */;
	static final String SECRET = "GOCSPX" + "-abcdefghijklmnopqrstuvwxyz01"; // built so scanners see no secret

	StubProvider stub;
	SignInFlowTest.MapSecrets secrets;
	SignIn signIn;

	@BeforeEach
	void up() throws Exception {
		stub = new StubProvider();
		stub.dcr = false;
		stub.configuredClient = CLIENT;
		stub.configuredSecret = SECRET;
		secrets = new SignInFlowTest.MapSecrets();
		AtomicLong clock = new AtomicLong(System.currentTimeMillis());
		signIn = new SignIn(secrets, stub.browser(), stub.oauthHttp(), clock::get, clock::get, new SignInFlowTest.ManualScheduler());
	}

	@AfterEach
	void down() {
		signIn.close();
		stub.close();
	}

	/** Google's request, pointed at the stub's authorisation server instead of Google's. */
	private static SignIn.Request atStub(SignIn.Request g) {
		return new SignIn.Request(g.id(), g.provider(), StubProvider.RESOURCE, g.bearerSecrets(), g.scopes(), g.client(),
			StubProvider.ISSUER, g.sendResource(), g.extra());
	}

	@Test
	void whatIsPastedIsCheckedForShape() {
		assertNull(Google.problem(CLIENT, SECRET));
		assertNull(Google.problem("  " + CLIENT + "\n", " " + SECRET + " "), "spaces around a paste are fine");
		assertNotNull(Google.problem("", SECRET));
		assertNotNull(Google.problem("123-abc", SECRET));
		assertNotNull(Google.problem(SECRET, CLIENT), "swapped");
		assertNotNull(Google.problem(CLIENT, ""), "a Desktop app client has a secret");
		assertNotNull(Google.problem(CLIENT, "not a secret!"));
		assertThrows(IllegalArgumentException.class, () -> Google.request("x", SECRET, EnumSet.allOf(Google.Service.class), false));
		assertThrows(IllegalArgumentException.class, () -> Google.request(CLIENT, SECRET, Set.of(), false));
	}

	@Test
	void readOnlyUnlessChangesAreAllowed() {
		List<String> read = Google.scopes(EnumSet.allOf(Google.Service.class), false);
		assertTrue(read.stream().allMatch(s -> s.contains("readonly") || s.endsWith("freebusy")), read.toString());
		List<String> write = Google.scopes(EnumSet.of(Google.Service.GMAIL), true);
		assertTrue(write.contains("https://www.googleapis.com/auth/gmail.compose"));
		assertFalse(write.stream().anyMatch(s -> s.contains("calendar")), "only the chosen service");
		SignIn.Request r = Google.request(CLIENT, SECRET, EnumSet.of(Google.Service.CALENDAR, Google.Service.DRIVE), false);
		assertEquals(List.of("MCP_GOOGLE_CALENDAR", "MCP_GOOGLE_DRIVE"), r.bearerSecrets());
		assertEquals(Google.ISSUER, r.issuer());
		assertFalse(r.sendResource(), "one sign-in serves several servers");
		assertEquals("offline", r.extra().get("access_type"));
	}

	@Test
	void oneGoogleSignInAddsAServerPerServiceThroughTheSeam() throws Exception {
		FakeServers servers = new FakeServers();
		SignIn.Request g = atStub(Google.request(CLIENT, SECRET, EnumSet.allOf(Google.Service.class), false));
		SignedInServers.Connecting c = SignedInServers.signInAndAdd(signIn, servers, g, Google.servers(EnumSet.allOf(Google.Service.class)),
			null);
		assertEquals(List.of("gmail", "google-calendar", "google-drive"), c.added().get(10, TimeUnit.SECONDS).added());

		assertEquals(SECRET, stub.tokenRequests.get(0).get("client_secret"));
		assertEquals("consent", stub.authorizeRequests.get(0).get("prompt"));
		assertTrue(stub.authorizeRequests.get(0).get("scope").contains("gmail.readonly"));
		assertFalse(stub.authorizeRequests.get(0).get("scope").contains("gmail.compose"));
		String token = secrets.get("MCP_GMAIL");
		assertNotNull(token);
		assertEquals(token, secrets.get("MCP_GOOGLE_CALENDAR"));
		assertEquals(token, secrets.get("MCP_GOOGLE_DRIVE"));
		assertEquals(List.of("gmail", "google-calendar", "google-drive"), servers.added.stream().map(x -> x[0]).toList());
		assertEquals("https://gmailmcp.googleapis.com/mcp/v1", servers.added.get(0)[1]);
		assertEquals("MCP_GOOGLE_DRIVE", servers.added.get(2)[2]);
		assertEquals("Gmail", servers.added.get(0)[3]);
	}

	@Test
	void aProviderWhoseServerCannotBeAddedLeavesNothingBehind() throws Exception {
		stub.dcr = true;
		Providers.Provider p = new Providers.Provider("stub", "Stub", StubProvider.RESOURCE, Providers.Route.ONE_CLICK, null);
		FakeServers servers = new FakeServers();
		servers.answer = name -> "The server didn't list any tools.";
		SignedInServers.Connecting c = SignedInServers.connect(signIn, servers, p, null);
		ExecutionException e = assertThrows(ExecutionException.class, () -> c.added().get(10, TimeUnit.SECONDS));
		SignedInServers.NotAdded n = assertInstanceOf(SignedInServers.NotAdded.class, e.getCause());
		assertEquals("The server didn't list any tools.", n.failed().get("Stub"), "by its label");
		assertTrue(secrets.map.isEmpty(), "signed out again: " + secrets.map.keySet());
		assertEquals(1, stub.revoked.size());

		servers.answer = name -> null;
		assertEquals(List.of("stub"), SignedInServers.connect(signIn, servers, p, null).added().get(10, TimeUnit.SECONDS).added());
		assertEquals("MCP_STUB", servers.added.get(0)[2]);
		assertNotNull(secrets.get("MCP_STUB"));
	}

	@Test
	void theProviderListIsHttpsWithItsOwnBearerNames() {
		List<String> bearers = Providers.ALL.stream().map(Providers.Provider::bearerSecret).toList();
		assertEquals(bearers.size(), bearers.stream().distinct().count());
		for (Providers.Provider p : Providers.ALL) {
			assertTrue(p.url().startsWith("https://"), p.id());
			if (p.route() == Providers.Route.ONE_CLICK) assertEquals(p.id(), p.request().id());
			else assertThrows(IllegalStateException.class, p::request);
			if (p.route() == Providers.Route.NOT_YET) assertNotNull(p.note(), "says why not");
		}
		for (Google.Service s : Google.Service.values()) {
			assertEquals(s.bearerSecret(), Providers.byId(s.server).bearerSecret(), "the same name either way");
		}
		assertEquals("notion", Providers.byUrl("https://mcp.notion.com/mcp/").id());
	}

	@Test
	void googleSignInShapesAreMasked() {
		String text = "secret " + SECRET + " access ya29.a0AfH6SMBabcdefghijklmnopqrstu refresh "
			+ "1//0gabcdefghijklmnopqrstuvwxyz";
		String masked = KeyShapes.maskKeys(text);
		assertFalse(masked.contains("GOCSPX-abc"));
		assertFalse(masked.contains("ya29.a0A"));
		assertFalse(masked.contains("1//0gabc"));
		assertEquals("GOOGLE_CLIENT_SECRET", KeyShapes.find(SECRET).secretName());
	}
}
