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
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The seam between sign-in and the MCP servers tab, with a stub provider and
 * the tab in memory: each server that couldn't be added keeps its own reason,
 * signing in to Google again with fewer services removes the dropped servers
 * and their secrets, a server the owner added with a token of the same name
 * is never overwritten, nothing starts while the assistant may do
 * everything, signing out forgets every server, and what Google's sign in
 * again reuses (the owner's client, the services, read only or changes).
 */
class SignedInServersTest {

	static final String CLIENT = GoogleAndProvidersTest.CLIENT;
	static final String SECRET = GoogleAndProvidersTest.SECRET;

	StubProvider stub;
	SignInFlowTest.MapSecrets secrets;
	SignIn signIn;
	FakeServers servers;

	@BeforeEach
	void up() throws Exception {
		stub = new StubProvider();
		stub.dcr = false;
		stub.configuredClient = CLIENT;
		stub.configuredSecret = SECRET;
		secrets = new SignInFlowTest.MapSecrets();
		servers = new FakeServers();
		AtomicLong clock = new AtomicLong(System.currentTimeMillis());
		signIn = new SignIn(secrets, stub.browser(), stub.oauthHttp(), clock::get, clock::get, new SignInFlowTest.ManualScheduler());
	}

	@AfterEach
	void down() {
		signIn.close();
		stub.close();
	}

	private static SignIn.Request google(EnumSet<Google.Service> services, boolean changes) {
		SignIn.Request g = Google.request(CLIENT, SECRET, services, changes);
		return new SignIn.Request(g.id(), g.provider(), StubProvider.RESOURCE, g.bearerSecrets(), g.scopes(), g.client(),
			StubProvider.ISSUER, g.sendResource(), g.extra());
	}

	private SignedInServers.Added signInGoogle(EnumSet<Google.Service> services, boolean changes) throws Exception {
		return SignedInServers.signInAndAdd(signIn, servers, google(services, changes), Google.servers(services), null).added()
			.get(10, TimeUnit.SECONDS);
	}

	@Test
	void eachServerThatCouldNotBeAddedKeepsItsOwnReason() throws Exception {
		servers.answer = name -> switch (name) {
			case "gmail" -> "The token was refused.";
			case "google-drive" -> "It took too long to answer.";
			default -> null;
		};
		SignedInServers.Added a = signInGoogle(EnumSet.allOf(Google.Service.class), false);
		assertEquals(List.of("google-calendar"), a.added());
		assertEquals("The token was refused.", a.failed().get("Gmail"), "by the name the owner knows");
		assertEquals("It took too long to answer.", a.failed().get("Google Drive"));

		// None added on a first sign-in: every reason, and signed out again.
		signIn.disconnect(Google.ID);
		servers.secrets.clear();
		servers.answer = name -> "No good: " + name;
		ExecutionException e = assertThrows(ExecutionException.class,
			() -> SignedInServers.signInAndAdd(signIn, servers, google(EnumSet.of(Google.Service.GMAIL, Google.Service.DRIVE), false),
				Google.servers(EnumSet.of(Google.Service.GMAIL, Google.Service.DRIVE)), null).added().get(10, TimeUnit.SECONDS));
		SignedInServers.NotAdded n = assertInstanceOf(SignedInServers.NotAdded.class, e.getCause());
		assertEquals("No good: gmail", n.failed().get("Gmail"));
		assertEquals("No good: google-drive", n.failed().get("Google Drive"));
		assertEquals(SignIn.State.NOT_CONNECTED, signIn.status(Google.ID).state());
	}

	@Test
	void signingInToGoogleAgainWithFewerServicesRemovesTheDroppedOnes() throws Exception {
		signInGoogle(EnumSet.allOf(Google.Service.class), false);
		assertNotNull(secrets.get("MCP_GOOGLE_DRIVE"));
		assertEquals("MCP_GOOGLE_CALENDAR", servers.secretOf("google-calendar"));

		SignedInServers.Added again = signInGoogle(EnumSet.of(Google.Service.GMAIL), false);
		assertEquals(List.of("gmail"), again.added(), "signing in again refreshes the server still chosen");
		assertEquals(List.of("google-calendar", "google-drive"), again.removed().stream().sorted().toList());
		assertFalse(servers.exists("google-calendar"), "record and switches forgotten");
		assertFalse(servers.exists("google-drive"));
		assertTrue(servers.exists("gmail"));
		assertNull(secrets.get("MCP_GOOGLE_CALENDAR"), "the dropped service's secret is deleted");
		assertNull(secrets.get("MCP_GOOGLE_DRIVE"));
		assertNotNull(secrets.get("MCP_GMAIL"));
		assertEquals(List.of("MCP_GMAIL"), signIn.status(Google.ID).bearerSecrets());
	}

	@Test
	void aServerAddedWithATokenOfTheSameNameIsNeverOverwritten() throws Exception {
		secrets.put("MCP_GMAIL", "pasted-token");
		servers.secrets.put("gmail", "MCP_GMAIL");
		SignedInServers.Connecting c = SignedInServers.signInAndAdd(signIn, servers, google(EnumSet.of(Google.Service.GMAIL), false),
			Google.servers(EnumSet.of(Google.Service.GMAIL)), null);
		assertNull(c.attempt(), "no sign-in started");
		ExecutionException e = assertThrows(ExecutionException.class, () -> c.added().get(10, TimeUnit.SECONDS));
		assertTrue(e.getCause().getMessage().contains("already have a server called gmail"), e.getCause().getMessage());
		assertEquals("pasted-token", secrets.get("MCP_GMAIL"));
		assertTrue(stub.authorizeRequests.isEmpty(), "the browser never opened");
	}

	@Test
	void nothingStartsWhileTheAssistantMayDoEverything() throws Exception {
		servers.refusal = "Your assistant is Unrestricted.";
		SignedInServers.Connecting c = SignedInServers.signInAndAdd(signIn, servers, google(EnumSet.of(Google.Service.GMAIL), false),
			Google.servers(EnumSet.of(Google.Service.GMAIL)), null);
		ExecutionException e = assertThrows(ExecutionException.class, () -> c.added().get(10, TimeUnit.SECONDS));
		assertEquals("Your assistant is Unrestricted.", e.getCause().getMessage());
		assertTrue(stub.authorizeRequests.isEmpty());
		assertTrue(secrets.map.isEmpty());
	}

	@Test
	void signingOutForgetsEveryServerItKept() throws Exception {
		signInGoogle(EnumSet.of(Google.Service.GMAIL, Google.Service.CALENDAR), false);
		servers.secrets.put("hand-added", "MCP_HAND_ADDED");
		assertTrue(SignedInServers.signOut(signIn, servers, Google.ID));
		assertEquals(List.of("gmail", "google-calendar"), servers.forgotten.stream().sorted().toList());
		assertTrue(servers.exists("hand-added"), "a server it didn't keep stays");
		assertNull(secrets.get("MCP_GMAIL"));
		assertNull(secrets.get("OAUTH_GOOGLE"));
		assertFalse(SignedInServers.signOut(signIn, servers, Google.ID));
	}

	@Test
	void googleSignInAgainReusesTheOwnersClientServicesAndChoice() throws Exception {
		assertNull(SignedInServers.again(signIn, servers, Google.ID, null), "no sign-in yet: the owner sets it up");
		signInGoogle(EnumSet.of(Google.Service.CALENDAR, Google.Service.DRIVE), true);
		SignIn.ClientConfig client = signIn.ownClient(Google.ID);
		assertEquals(CLIENT, client.id());
		assertEquals(SECRET, client.secret());
		assertEquals(EnumSet.of(Google.Service.CALENDAR, Google.Service.DRIVE), Google.services(signIn.status(Google.ID).bearerSecrets()));
		assertTrue(Google.allowsChanges(signIn.scopes(Google.ID)));
		assertEquals("google", signIn.connectionFor("MCP_GOOGLE_DRIVE"));
		assertNull(signIn.connectionFor("MCP_SOMETHING_ELSE"));
	}

	@Test
	void aRegisteredClientIsNotTheOwnersOwn() throws Exception {
		stub.dcr = true;
		Providers.Provider p = new Providers.Provider("stub", "Stub", StubProvider.RESOURCE, Providers.Route.ONE_CLICK, null);
		SignedInServers.connect(signIn, servers, p, null).added().get(10, TimeUnit.SECONDS);
		assertNull(signIn.ownClient("stub"), "Tau registered itself: nothing of the owner's to reuse");
	}
}
