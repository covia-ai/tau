package tau.connections.signin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.sun.net.httpserver.HttpServer;

import covia.exception.InvalidInputException;
import tau.SharedVenue;
import tau.connections.signin.SignInException.Failure;

/**
 * Sign-in sends only to addresses the venue's own guard passes. A server's
 * answers name the next addresses sign-in reads and posts to, so they must
 * not be able to point it at this computer or the owner's network.
 */
class SignInAddressGuardTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	static HttpServer local;
	/** Every request that reached the server on this computer. */
	static final List<String> reached = new CopyOnWriteArrayList<>();

	@BeforeAll
	static void start() throws Exception {
		local = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		local.createContext("/", x -> {
			reached.add(x.getRequestURI().getPath());
			x.sendResponseHeaders(200, -1);
			x.close();
		});
		local.start();
	}

	@AfterAll
	static void stop() {
		if (local != null) local.stop(0);
	}

	@Test
	void theAppsSignInSendsNothingToThisComputerOrAPrivateNetwork() {
		OAuthHttp http = OAuthHttp.strict(shared.venue().engine());
		int port = local.getAddress().getPort();
		for (String url : List.of("https://127.0.0.1:" + port + "/token", "https://localhost:" + port + "/metadata",
			"https://10.20.30.40/token", "https://192.168.1.1/register")) {
			SignInException e = assertThrows(SignInException.class,
				() -> http.postForm(URI.create(url), Map.of("grant_type", "refresh_token"), null), url);
			assertEquals(Failure.NOT_SUPPORTED, e.failure(), url);
		}
		assertTrue(reached.isEmpty(), "sign-in reached this computer: " + reached);
	}

	@Test
	void anAddressNamedByAServersMetadataIsCheckedBeforeAnythingIsSent() throws Exception {
		try (StubProvider stub = new StubProvider()) {
			List<String> checked = new CopyOnWriteArrayList<>();
			// The guard passes the MCP server the owner added and refuses the sign-in server its metadata names.
			OAuthHttp http = new OAuthHttp(stub.http, stub.route(), OAuthHttp.REQUEST_TIMEOUT, url -> {
				checked.add(url);
				if (URI.create(url).getHost().equals("auth.test")) throw new InvalidInputException("refused");
			});
			SignInException e = assertThrows(SignInException.class,
				() -> Discovery.forResource(http, StubProvider.RESOURCE));
			assertEquals(Failure.NOT_SUPPORTED, e.failure());
			assertTrue(checked.stream().anyMatch(u -> u.startsWith(StubProvider.ISSUER)),
				"the sign-in server's address was never checked: " + checked);
			assertTrue(stub.registrations.isEmpty() && stub.tokenRequests.isEmpty(), "something reached the refused server");
		}
	}
}
