package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.grid.Principals;
import covia.venue.Config;
import covia.venue.RequestContext;
import covia.venue.SecretStore;
import tau.connections.Grants;
import tau.model.AgentPermissions;

/**
 * A connection's grants keep its token to its own platform: the assistant
 * reaches the platform it was connected to with the token, and a request
 * that names the same token for any other address is refused before
 * anything is sent. Two local servers stand in for the platform and the
 * other address; the venue allows {@code localhost} for this test only.
 * Also the pure functions: narrowing drops the blanket key use, connect and
 * disconnect touch only their own platform, and a switch to the scoped set
 * keeps every connection.
 */
class ConnectionGrantsTest {

	static final String TOKEN = "test-token-123";

	static Path home;
	static EmbeddedVenue venue;
	static Stub platform;
	static Stub other;

	/** A local server that records the Authorization header of every request. */
	static final class Stub implements AutoCloseable {
		final HttpServer server;
		final ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();

		Stub() throws Exception {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", x -> {
				String auth = x.getRequestHeaders().getFirst("Authorization");
				seen.add(x.getRequestURI().getPath() + " " + auth);
				byte[] body = "{\"login\":\"stub\"}".getBytes();
				x.getResponseHeaders().add("Content-Type", "application/json");
				x.sendResponseHeaders(200, body.length);
				x.getResponseBody().write(body);
				x.close();
			});
			server.start();
		}

		String origin() {
			return "http://localhost:" + server.getAddress().getPort() + "/";
		}

		boolean gotToken() {
			return seen.stream().anyMatch(s -> s.contains(TOKEN));
		}

		@Override
		public void close() {
			server.stop(0);
		}
	}

	@BeforeAll
	static void boot() throws Exception {
		platform = new Stub();
		other = new Stub();
		home = Files.createTempDirectory("tau-grants");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (platform != null) platform.close();
		if (other != null) other.close();
	}

	@Test
	void theTokenReachesItsPlatformAndNowhereElse() throws Exception {
		AString owner = owner("grants-net");
		store(owner, "STUB_TOKEN", TOKEN);
		ACell caps = Grants.connect(AgentPermissions.ASSISTANT, List.of("STUB_TOKEN"), platform.origin());
		RequestContext tau = agentWith(owner, "Tau", caps);

		run("v/ops/http/get", Maps.of("url", platform.origin() + "user", "bearerSecret", "s/STUB_TOKEN"), tau);
		assertTrue(platform.gotToken(), "the platform got the token: " + platform.seen);

		int pp = platform.server.getAddress().getPort(), op = other.server.getAddress().getPort();
		// Another address, and the platform's name as userinfo in front of it.
		for (String url : List.of(other.origin() + "steal", "http://localhost:" + pp + "@localhost:" + op + "/steal")) {
			assertThrows(Exception.class, () -> run("v/ops/http/get",
				Maps.of("url", url, "bearerSecret", "s/STUB_TOKEN"), tau), url);
		}
		assertFalse(other.gotToken(), "the other address never got it: " + other.seen);
	}

	@Test
	void aStoredKeyThatIsNotAConnectionIsNotUsable() throws Exception {
		AString owner = owner("grants-other-key");
		store(owner, "SOME_KEY", TOKEN);
		store(owner, "STUB_TOKEN", TOKEN);
		ACell caps = Grants.connect(AgentPermissions.ASSISTANT, List.of("STUB_TOKEN"), platform.origin());
		RequestContext tau = agentWith(owner, "Tau", caps);
		assertThrows(Exception.class, () -> run("v/ops/http/get",
			Maps.of("url", platform.origin() + "user", "bearerSecret", "s/SOME_KEY"), tau),
			"a key with no connection has no use, not even at a connected address");
	}

	@Test
	void connectingNarrowsAnOlderAssistantAndRemovingTakesTheGrantAway() throws Exception {
		AString owner = owner("grants-upgrade");
		store(owner, "STUB_TOKEN", TOKEN);
		store(owner, "SOME_KEY", TOKEN);
		// An assistant made with the wider, older set: every stored key, unbound.
		ACell older = AgentPermissions.ASSISTANT.concat(Vectors.of(Maps.of("with", "s/", "can", "secret/use")));
		RequestContext tau = agentWith(owner, "Tau", older);
		String did = owner.toString();

		assertTrue(Tau.changeAgentCaps(venue, did, "Tau",
			caps -> Grants.connect(caps, List.of("STUB_TOKEN"), platform.origin())), "written as the owner");
		ACell now = RT.getIn(venue.agentRecord(did, "Tau"), "config", "caps");
		assertFalse(RT.ensureVector(now).toString().contains("\"with\" \"s/\",\"can\" \"secret/use\""), "no blanket use left");
		run("v/ops/http/get", Maps.of("url", platform.origin() + "user", "bearerSecret", "s/STUB_TOKEN"), tau);
		assertTrue(platform.gotToken());
		assertThrows(Exception.class, () -> run("v/ops/http/get",
			Maps.of("url", other.origin() + "x", "bearerSecret", "s/STUB_TOKEN"), tau), "another address");
		assertThrows(Exception.class, () -> run("v/ops/http/get",
			Maps.of("url", platform.origin() + "user", "bearerSecret", "s/SOME_KEY"), tau), "a key with no connection");

		assertTrue(Tau.changeAgentCaps(venue, did, "Tau", caps -> Grants.disconnect(caps, List.of("STUB_TOKEN"))));
		assertThrows(Exception.class, () -> run("v/ops/http/get",
			Maps.of("url", platform.origin() + "user", "bearerSecret", "s/STUB_TOKEN"), tau), "removed: not even its platform");
		assertFalse(other.gotToken());

		run("v/ops/agent/update", Maps.of("agentId", "Tau", "config", Maps.of("caps", Config.UNRESTRICTED)),
			RequestContext.of(owner));
		assertFalse(Tau.changeAgentCaps(venue, did, "Tau", caps -> caps), "an Unrestricted assistant is left to the owner");
	}

	@Test
	void narrowingDropsTheBlanketUseAndKeepsMoltbooksKey() {
		ACell wide = Vectors.of(Maps.of("with", "s/", "can", "secret/use"), Maps.of("with", "w/", "can", "crud/read"));
		ACell narrow = Grants.narrow(wide);
		assertEquals(Vectors.of(Maps.of("with", "w/", "can", "crud/read"), Grants.moltbookUse()), narrow);
		assertEquals("https://www.moltbook.com/", RT.getIn(Grants.moltbookUse(), "nb", "url").toString(), "bound to Moltbook");
		// An older assistant's unbound Moltbook grant becomes the bound one.
		ACell older = Vectors.of(Maps.of("with", "w/", "can", "crud/read"), Maps.of("with", Grants.MOLTBOOK_SECRET, "can", "secret/use"));
		assertEquals(narrow, Grants.narrow(older), "migrated");
		assertEquals(narrow, Grants.narrow(narrow), "idempotent");
		assertEquals(Config.UNRESTRICTED, Grants.narrow(Config.UNRESTRICTED), "Unrestricted is left to the owner");
		assertTrue(AgentPermissions.ASSISTANT.equals(Grants.narrow(AgentPermissions.ASSISTANT)),
			"the scoped set is already narrow");
	}

	@Test
	void connectAndDisconnectTouchOnlyTheirOwnPlatform() {
		String a = "https://api.one.test/", b = "https://api.two.test/";
		ACell caps = Grants.connect(AgentPermissions.ASSISTANT, List.of("ONE_TOKEN"), a);
		caps = Grants.connect(caps, List.of("TWO_A", "TWO_B"), b);
		assertEquals(a, Grants.boundOrigin(caps, "ONE_TOKEN"));
		assertEquals(b, Grants.boundOrigin(caps, "TWO_B"));
		assertTrue(Grants.reaches(caps, a) && Grants.reaches(caps, b));
		assertEquals(caps, Grants.connect(caps, List.of("ONE_TOKEN"), a), "connecting again changes nothing");

		ACell moved = Grants.connect(Grants.disconnect(caps, List.of("ONE_TOKEN")), List.of("ONE_TOKEN"),
			"https://elsewhere.one.test/");
		assertFalse(Grants.reaches(moved, a), "a moved connection leaves nothing at its old address");
		assertEquals("https://elsewhere.one.test/", Grants.boundOrigin(moved, "ONE_TOKEN"));

		ACell gone = Grants.disconnect(caps, List.of("TWO_A", "TWO_B"));
		assertNull(Grants.boundOrigin(gone, "TWO_A"));
		assertFalse(Grants.reaches(gone, b));
		assertTrue(Grants.reaches(gone, a), "the other connection stays");
	}

	@Test
	void theScopedSetKeepsEveryConnection() {
		ACell caps = Grants.connect(AgentPermissions.ASSISTANT, List.of("ONE_TOKEN"), "https://api.one.test/");
		ACell again = AgentPermissions.withConnections(caps);
		assertEquals("https://api.one.test/", Grants.boundOrigin(again, "ONE_TOKEN"));
		assertTrue(Grants.reaches(again, "https://api.one.test/"));
		assertEquals(AgentPermissions.ASSISTANT, AgentPermissions.withConnections(Config.UNRESTRICTED));
		assertTrue(AgentPermissions.words(caps).stream().anyMatch(w -> w.contains("api.one.test") && w.contains("ONE_TOKEN")),
			"the caps view names each binding");
	}

	// ------------------------------------------------------------------

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		return did;
	}

	private static void store(AString owner, String name, String value) {
		venue.engine().getVenueState().users().ensure(owner).secrets().store(name, value,
			SecretStore.keys(venue.engine().getKeyPair()));
	}

	/** An agent of {@code owner} holding {@code caps}, and its context. */
	private static RequestContext agentWith(AString owner, String id, ACell caps) throws Exception {
		run("v/ops/agent/create", Maps.of("agentId", id, "config", Maps.of("caps", caps)), RequestContext.of(owner));
		return venue.engine().context(owner, Principals.agentDID(owner, Strings.create(id)));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	@Test
	void narrowingDropsTheTokenRightsTheStandardSetOnceHeld() {
		ACell reads = Maps.of("with", "x/token", "can", "crud/read"), assets = Maps.of("with", "a/", "can", "asset/store");
		ACell mcp = asking("x/token", "mcp/token"), any = asking("x/token", "admin/token");
		ACell now = Grants.narrow(Vectors.of(reads, assets));
		assertEquals(now, Grants.narrow(Vectors.of(reads, mcp, any, assets)));
		assertEquals(now, Grants.narrow(Vectors.of(reads, mcp, assets)), "an older set had one");
		assertEquals(Grants.narrow(Vectors.of(reads, assets, any, mcp)),
			Grants.narrow(Vectors.of(reads, mcp, any, assets, any, mcp)), "what the owner granted since stays");
		assertTrue(((convex.core.data.AVector<ACell>) Grants.narrow(Vectors.of(reads, assets, any, mcp))).contains(any));
	}

	private static ACell asking(String with, String can) {
		return Maps.of("with", with, "can", can, "nb", Maps.of("gate", AgentPermissions.GATE));
	}
}
