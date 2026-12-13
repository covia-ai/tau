package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import convex.auth.jwt.JWT;
import convex.auth.ucan.UCAN;
import convex.core.crypto.AKeyPair;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMLong;
import convex.core.util.JSON;
import covia.venue.Config;

/**
 * Who the venue admits as a user. Tau's venue registers its owner and the
 * users the owner adds, and nobody else: a key that signs its own login is
 * refused, from this computer as from anywhere, and the app's own clients
 * register only this venue's own local users.
 */
class UserAdmissionTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	@TempDir
	Path home;

	@Test
	void usersAreNotCreatedOnFirstSignInByDefault() {
		assertFalse(new Config(AppConfig.parse("{}", home).venueConfig()).isUserAutoCreate());
	}

	@Test
	void usersAreNeverCreatedOnFirstSignInWhileTheVenueListensBeyondThisComputer() {
		AppConfig wide = AppConfig.parse("{ venue: { bindAddress: \"0.0.0.0\", users: { autoCreate: true } } }", home);
		assertFalse(new Config(wide.venueConfig()).isUserAutoCreate(), "bound beyond loopback, auto-create stays off");
		AppConfig local = AppConfig.parse("{ venue: { users: { autoCreate: true } } }", home);
		assertTrue(new Config(local.venueConfig()).isUserAutoCreate(), "on loopback the owner's explicit choice stands");
	}

	@Test
	void aKeyThatSignsItsOwnLoginIsRefused() throws Exception {
		EmbeddedVenue venue = shared.venue();
		AKeyPair key = AKeyPair.generate();
		AString did = UCAN.toDIDKey(key.getAccountKey());
		long now = System.currentTimeMillis() / 1000;
		String bearer = JWT.signPublic(Maps.of("sub", did, "aud", Strings.create(venue.did()),
			"iat", CVMLong.create(now), "exp", CVMLong.create(now + 300)), key).toString();
		AMap<AString, ACell> body = Maps.of("operation", "v/ops/covia/read", "input", Maps.of("path", "w"));
		HttpResponse<String> r;
		try (HttpClient http = HttpClient.newHttpClient()) {
			r = http.send(HttpRequest.newBuilder(URI.create(venue.url() + "api/v1/run"))
				.header("Content-Type", "application/json").header("Authorization", "Bearer " + bearer)
				.timeout(Duration.ofSeconds(20))
				.POST(HttpRequest.BodyPublishers.ofString(JSON.toString(body))).build(), HttpResponse.BodyHandlers.ofString());
		}
		assertEquals(403, r.statusCode(), "an unregistered key is refused: " + r.body());
		assertNull(venue.engine().getVenueState().users().user(did), "and is not registered by trying");
	}

	@Test
	void theAppsOwnClientsRegisterOnlyThisVenuesLocalUsers() throws Exception {
		EmbeddedVenue venue = shared.venue();
		String owner = Identity.of("admission-owner").userDID(venue.did());
		assertNotNull(venue.clientAs(owner).run("v/ops/covia/read", Maps.of("path", "w"))
			.get(20, TimeUnit.SECONDS), "a local user of this venue acts in person");
		assertNotNull(venue.engine().getVenueState().users().user(Strings.create(owner)));

		String outsider = UCAN.toDIDKey(AKeyPair.generate().getAccountKey()).toString();
		assertThrows(Exception.class, () -> venue.clientAs(outsider).run("v/ops/covia/read", Maps.of("path", "w"))
			.get(20, TimeUnit.SECONDS), "an outside key is not registered by being named");
		assertNull(venue.engine().getVenueState().users().user(Strings.create(outsider)));
	}
}
