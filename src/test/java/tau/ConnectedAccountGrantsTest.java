package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.adapter.OAuthAdapter;
import covia.grid.Principals;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.connections.Grants;
import tau.model.AgentPermissions;

/**
 * A connected account's token goes to its own provider and nowhere else: the
 * assistant's grant on the account is bound to the provider's address, so a
 * request that names the account for another address is refused before
 * anything is sent, even by an assistant that may otherwise fetch from that
 * address. Disconnecting takes the grant away. A local server stands in for
 * the provider (its token endpoint and its API) and another for the other
 * address; the venue allows {@code localhost} for this test only.
 */
class ConnectedAccountGrantsTest {

	static final String TOKEN = "test-oauth-access-1";

	static Path home;
	static EmbeddedVenue venue;
	static Stub provider;
	static Stub other;

	/** A local server recording each request's path and Authorization header; {@code /token} issues a dummy grant. */
	static final class Stub implements AutoCloseable {
		final HttpServer server;
		final ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();

		Stub() throws Exception {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", x -> {
				String path = x.getRequestURI().getPath();
				seen.add(path + " " + x.getRequestHeaders().getFirst("Authorization"));
				byte[] body = (path.equals("/token")
					? "{\"access_token\":\"" + TOKEN + "\",\"expires_in\":3600,\"token_type\":\"Bearer\",\"scope\":\"read\"}"
					: "{\"login\":\"stub\"}").getBytes(StandardCharsets.UTF_8);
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
		provider = new Stub();
		other = new Stub();
		home = Files.createTempDirectory("tau-accounts");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		adapters = adapters.assoc(Strings.create("oauth"), Maps.of("providers", Maps.of("fake", Maps.of(
			"clientId", "cid",
			"authorizationEndpoint", provider.origin() + "authorize",
			"tokenEndpoint", provider.origin() + "token",
			"scopes", Vectors.of("read")))));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (provider != null) provider.close();
		if (other != null) other.close();
	}

	@Test
	void theTokenReachesItsProviderAndNowhereElseUntilDisconnected() throws Exception {
		AString owner = owner("accounts-net");
		connect(owner);
		String did = owner.toString();
		RequestContext tau = agentWith(owner, "Tau", AgentPermissions.ASSISTANT);
		assertTrue(Tau.changeAgentCaps(venue, did, "Tau",
			caps -> Grants.connectAccount(caps, "fake", List.of(provider.origin()))), "bound as the owner connects");

		run("v/ops/http/get", Maps.of("url", provider.origin() + "api/me", "bearerSecret", "oauth/fake"), tau);
		assertTrue(provider.gotToken(), "the provider got the token: " + provider.seen);

		// Even with leave to fetch from anywhere, the account's grant decides where its token goes.
		assertTrue(Tau.changeAgentCaps(venue, did, "Tau",
			caps -> RT.ensureVector(caps).conj(Maps.of("with", "outbound", "can", "outbound/http/get"))));
		run("v/ops/http/get", Maps.of("url", other.origin() + "page"), tau);
		assertTrue(other.seen.stream().anyMatch(s -> s.startsWith("/page")), "a plain fetch there works: " + other.seen);
		int pp = provider.server.getAddress().getPort(), op = other.server.getAddress().getPort();
		for (String url : List.of(other.origin() + "steal", "http://localhost:" + pp + "@localhost:" + op + "/steal")) {
			Exception e = assertThrows(Exception.class, () -> run("v/ops/http/get",
				Maps.of("url", url, "bearerSecret", "oauth/fake"), tau), url);
			assertTrue(rootMessage(e).contains("oauth/use") || rootMessage(e).contains("url caveat"),
				"refused by the account's own grant: " + rootMessage(e));
		}
		assertFalse(other.gotToken(), "the other address never got it: " + other.seen);

		assertTrue(Tau.changeAgentCaps(venue, did, "Tau", caps -> Grants.disconnectAccount(caps, "fake")));
		ACell now = RT.getIn(venue.agentRecord(did, "Tau"), "config", "caps");
		assertTrue(Grants.accountOrigins(now, "fake").isEmpty(), String.valueOf(now));
		assertFalse(Grants.reaches(now, provider.origin()), "nor outbound bound there");
		int before = provider.seen.size();
		assertThrows(Exception.class, () -> run("v/ops/http/get",
			Maps.of("url", provider.origin() + "api/me", "bearerSecret", "oauth/fake"), tau), "disconnected: not even its provider");
		assertEquals(before, provider.seen.size(), "nothing was sent");
	}

	@Test
	void anOlderAssistantsUnboundAccountGrantIsDropped() throws Exception {
		AString owner = owner("accounts-older");
		connect(owner);
		// The set before accounts were bound: any connected account, to any address it may reach.
		ACell older = AgentPermissions.ASSISTANT.concat(Vectors.of(Maps.of("with", "x/oauth/", "can", "oauth/use"),
			Maps.of("with", "outbound", "can", "outbound/http/get")));
		RequestContext tau = agentWith(owner, "Tau", older);
		assertTrue(Tau.changeAgentCaps(venue, owner.toString(), "Tau", Grants::narrow));
		AVector<ACell> now = RT.ensureVector(RT.getIn(venue.agentRecord(owner.toString(), "Tau"), "config", "caps"));
		assertFalse(now.contains(Maps.of("with", "x/oauth/", "can", "oauth/use")), String.valueOf(now));
		Exception e = assertThrows(Exception.class, () -> run("v/ops/http/get",
			Maps.of("url", other.origin() + "steal", "bearerSecret", "oauth/fake"), tau));
		assertTrue(rootMessage(e).contains("oauth/use"), rootMessage(e));
		assertFalse(other.gotToken());
	}

	@Test
	void accountGrantsArePureAndTouchOnlyTheirOwnAccount() {
		assertEquals(List.of("https://api.github.com/"), Grants.accountSites("github"));
		assertTrue(Grants.accountSites("unknown").isEmpty());
		ACell caps = Grants.connectAccount(AgentPermissions.ASSISTANT, "github");
		assertEquals(List.of("https://api.github.com/"), Grants.accountOrigins(caps, "github"));
		assertTrue(Grants.reaches(caps, "https://api.github.com/"));
		assertEquals(caps, Grants.connectAccount(caps, "github"), "connecting again changes nothing");
		assertEquals(Grants.narrow(AgentPermissions.ASSISTANT), Grants.connectAccount(AgentPermissions.ASSISTANT, "unknown"),
			"a provider Tau has no address for gets no grant");

		// A platform and an account at the same address: each keeps the outbound grant for the other.
		ACell both = Grants.connect(caps, List.of("GITHUB_TOKEN"), "https://api.github.com/");
		assertTrue(Grants.reaches(Grants.disconnectAccount(both, "github"), "https://api.github.com/"), "the platform still uses it");
		assertTrue(Grants.reaches(Grants.disconnect(both, List.of("GITHUB_TOKEN")), "https://api.github.com/"), "the account still uses it");
		assertFalse(Grants.reaches(Grants.disconnect(Grants.disconnectAccount(both, "github"), List.of("GITHUB_TOKEN")),
			"https://api.github.com/"), "with both gone, so is the address");

		ACell synced = Grants.syncAccounts(Grants.connectAccount(AgentPermissions.ASSISTANT, "microsoft"), List.of("google"));
		assertTrue(Grants.accountOrigins(synced, "microsoft").isEmpty(), "an account no longer connected loses its grant");
		assertEquals(Grants.accountSites("google"), Grants.accountOrigins(synced, "google"));
		assertTrue(AgentPermissions.words(synced).stream().anyMatch(w -> w.contains("google") && w.contains("www.googleapis.com")),
			"the caps view names each binding: " + AgentPermissions.words(synced));
		assertEquals(AgentPermissions.ASSISTANT.count() + 4, RT.ensureVector(AgentPermissions.withConnections(synced)).count(),
			"a switch to the scoped set keeps the account's grants");
	}

	@Test
	void completingAnAccountBindsItAndDisconnectingTakesItAway() throws Exception {
		AString owner = owner("accounts-calls");
		String did = owner.toString();
		RequestContext tau = agentWith(owner, "Tau", AgentPermissions.ASSISTANT);
		assertEquals(List.of(), Tau.connectedAccounts(venue, did), "nothing connected yet");

		assertNull(Tau.completeAccount(venue, did, "Tau", "not-a-code", p -> List.of(provider.origin())),
			"a code the venue refuses completes nothing");
		assertTrue(Grants.accountOrigins(caps(did), "fake").isEmpty(), "and binds nothing");

		String code = approve(owner);
		assertEquals("fake", Tau.completeAccount(venue, did, "Tau", code, p -> List.of(provider.origin())));
		assertEquals(List.of(provider.origin()), Grants.accountOrigins(caps(did), "fake"), "bound as it is completed");
		assertEquals(List.of("fake"), Tau.connectedAccounts(venue, did));
		run("v/ops/http/get", Maps.of("url", provider.origin() + "api/me", "bearerSecret", "oauth/fake"), tau);
		assertTrue(provider.gotToken(), "usable at its provider at once: " + provider.seen);

		assertTrue(Tau.disconnectAccount(venue, did, "Tau", "fake"));
		assertTrue(Grants.accountOrigins(caps(did), "fake").isEmpty(), "unbound as it is disconnected");
		assertFalse(Grants.reaches(caps(did), provider.origin()), "nor outbound there");
		assertEquals(List.of(), Tau.connectedAccounts(venue, did), "and gone from the venue");
	}

	@Test
	void noAgentIsMadeUnrestrictedWhileAKeyOrAnAccountIsConnected() throws Exception {
		AString owner = owner("accounts-wide");
		String did = owner.toString();
		RequestContext tau = agentWith(owner, "Tau", AgentPermissions.ASSISTANT);
		venue.secrets(did, true).store("GITHUB_TOKEN", "ghp_route_key_1", venue.secretKey());
		ACell before = caps(did);

		// An agent or a god is refused, naming it; the owner goes ahead once the key is kept to its site.
		String refused = UnrestrictedGuard.refusal(venue, did);
		assertTrue(refused != null && refused.contains("GitHub"), String.valueOf(refused));
		KeyRules.Reach reach = KeyRules.planned(venue, did, before);
		assertEquals(List.of("GitHub"), reach.names(true));
		KeyRules.keep(venue, did, reach.keys());
		Tau.setAgentCaps(venue.clientAs(did), "Tau", true, before);
		assertTrue(unrestricted(did));
		assertThrows(Exception.class, () -> run("v/ops/http/get", Maps.of("url", other.origin() + "steal",
			"bearerSecret", "s/GITHUB_TOKEN"), tau));
		assertFalse(other.seen.stream().anyMatch(x -> x.contains("ghp_route_key_1")), "the key went nowhere: " + other.seen);

		// A connected account is named the same way, as one no rule keeps to its sites.
		Tau.setAgentCaps(venue.clientAs(did), "Tau", false, null);
		venue.secrets(did, false).delete("GITHUB_TOKEN");
		connect(owner);
		refused = UnrestrictedGuard.refusal(venue, did);
		assertTrue(refused != null && refused.contains("fake"), String.valueOf(refused));
		reach = KeyRules.planned(venue, did, before);
		assertTrue(reach.names(true).isEmpty() && reach.names(false).size() == 1, reach.toString());

		// With nothing connected there is nothing to say.
		assertTrue(Tau.disconnectAccount(venue, did, "Tau", "fake"));
		assertNull(UnrestrictedGuard.refusal(venue, did));
		assertTrue(KeyRules.planned(venue, did, before).isEmpty());
	}

	private static boolean unrestricted(String did) {
		return AgentPermissions.unrestricted(caps(did) == null ? Config.UNRESTRICTED : caps(did));
	}

	@Test
	void anAgentAsWideAsUnrestrictedAlsoBlocksConnecting() throws Exception {
		// Unbound secret/use on the owner's keys sends them anywhere, as Unrestricted does.
		AString owner = owner("accounts-wide-in-effect");
		String did = owner.toString();
		agentWith(owner, "Tau", AgentPermissions.ASSISTANT);
		agentWith(owner, "KeyUser", convex.core.data.Vectors.of(Maps.of("with", "s/", "can", "secret/use")));
		assertTrue(UnrestrictedGuard.wide(RT.getIn(venue.agentRecord(did, "KeyUser"), "config", "caps")), "its caps are as wide as Unrestricted for keys");
		String refusal = UnrestrictedGuard.connectRefusal(venue, did);
		assertTrue(refusal != null && refusal.contains("KeyUser"), "connecting is refused, naming it: " + refusal);
	}

	@Test
	void nothingIsConnectedWhileAnyAgentIsUnrestricted() throws Exception {
		AString owner = owner("accounts-other-wide");
		String did = owner.toString();
		agentWith(owner, "Tau", AgentPermissions.ASSISTANT);
		agentWith(owner, "Helper", Config.UNRESTRICTED);
		assertEquals(List.of("Helper"), UnrestrictedGuard.unrestrictedAgents(venue, did));
		assertTrue(UnrestrictedGuard.connectRefusal(venue, did).contains("Helper"));

		// Another agent, not the assistant, is Unrestricted: completing an account is refused.
		String code = approve(owner);
		try (var logs = ExpectedLogs.warn(Tau.class, "Not completing a connected account")) {
			assertNull(Tau.completeAccount(venue, did, "Tau", code, p -> List.of(provider.origin())));
		}
		assertEquals(List.of(), Tau.connectedAccounts(venue, did), "nothing connected");
		assertTrue(Grants.accountOrigins(caps(did), "fake").isEmpty());

		Tau.setAgentCaps(venue.clientAs(did), "Helper", false, null);
		assertNull(UnrestrictedGuard.connectRefusal(venue, did));
		assertEquals("fake", Tau.completeAccount(venue, did, "Tau", approve(owner), p -> List.of(provider.origin())));
	}

	@Test
	void eachLaunchBindsTheAccountsTheVenueListsAndNoOthers() {
		// Connected while Tau wasn't watching: bound. Gone: unbound. A platform's binding is untouched.
		ACell github = Grants.connect(AgentPermissions.ASSISTANT, List.of("GITHUB_TOKEN"), "https://api.github.com/");
		ACell before = Grants.connectAccount(github, "microsoft");
		ACell launched = Tau.boundCaps(before, List.of("GITHUB_TOKEN"), List.of("google"));
		assertTrue(Grants.accountOrigins(launched, "microsoft").isEmpty(), "an account the venue no longer lists");
		assertEquals(Grants.accountSites("google"), Grants.accountOrigins(launched, "google"), "one it now lists");
		assertEquals("https://api.github.com/", Grants.boundOrigin(launched, "GITHUB_TOKEN"));
		assertEquals(launched, Tau.boundCaps(launched, List.of("GITHUB_TOKEN"), List.of("google")), "a second launch changes nothing");

		// When the venue couldn't say what is connected, no account binding moves.
		assertEquals(Grants.accountOrigins(before, "microsoft"),
			Grants.accountOrigins(Tau.boundCaps(before, List.of("GITHUB_TOKEN"), null), "microsoft"));
		// A switch to the scoped set runs the same binding over the scoped set.
		ACell scoped = Tau.boundCaps(AgentPermissions.withConnections(launched), List.of("GITHUB_TOKEN"), List.of("google"));
		assertEquals(Grants.accountSites("google"), Grants.accountOrigins(scoped, "google"));
	}

	@Test
	void aWebSearchKeyIsNeverBoundToAnAgent() {
		// Tau's web gateway sends it for the owner: no agent gets a use of it, nor outbound to its provider.
		ACell launched = Tau.boundCaps(AgentPermissions.ASSISTANT, List.of("TAVILY_API_KEY", "EXA_API_KEY", "GITHUB_TOKEN"), null);
		assertEquals(null, Grants.boundOrigin(launched, "TAVILY_API_KEY"));
		assertEquals(null, Grants.boundOrigin(launched, "EXA_API_KEY"));
		assertFalse(Grants.reaches(launched, "https://api.tavily.com/"));
		assertFalse(Grants.reaches(launched, "https://api.exa.ai/"));
		assertEquals("https://api.github.com/", Grants.boundOrigin(launched, "GITHUB_TOKEN"), "other platforms still bind");
	}

	// ------------------------------------------------------------------

	private static ACell caps(String did) {
		return RT.getIn(venue.agentRecord(did, "Tau"), "config", "caps");
	}

	/** Connects {@code owner}'s account at the fake provider, as the owner approving in a browser would. */
	private static void connect(AString owner) throws Exception {
		run("v/ops/oauth/complete", Maps.of("code", approve(owner)), RequestContext.of(owner));
	}

	/** Starts a connect as {@code owner} and approves it at the fake provider: the venue's one-time completion code. */
	private static String approve(AString owner) throws Exception {
		ACell started = run("v/ops/oauth/connect", Maps.of("provider", "fake"), RequestContext.of(owner));
		Map<String, String> q = query(RT.getIn(started, "url").toString());
		OAuthAdapter.Callback approved = venue.engine().findAdapter(OAuthAdapter.class).callback("fake", q.get("state"), "code-1", null);
		assertTrue(approved.ok(), approved.message());
		return approved.code();
	}

	private static Map<String, String> query(String url) {
		Map<String, String> m = new HashMap<>();
		for (String pair : URI.create(url).getRawQuery().split("&")) {
			int eq = pair.indexOf('=');
			m.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
				URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
		}
		return m;
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		return did;
	}

	private static RequestContext agentWith(AString owner, String id, ACell caps) throws Exception {
		run("v/ops/agent/create", Maps.of("agentId", id, "config", Maps.of("caps", caps)), RequestContext.of(owner));
		return venue.engine().context(owner, Principals.agentDID(owner, Strings.create(id)));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static String rootMessage(Throwable t) {
		Throwable c = t;
		while (c.getCause() != null && c.getCause() != c) c = c.getCause();
		return String.valueOf(c.getMessage());
	}
}
