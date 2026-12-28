package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
 * Every shipped use of a stored key with no fixed address, run as the
 * assistant under its scoped set, which holds no blanket use of stored keys:
 * <ul>
 *   <li>its model's key, on every turn: used, since a model call is the
 *       harness's and not one of the assistant's tools;</li>
 *   <li>the Moltbook key: used, under its own grant;</li>
 *   <li>signing with a stored seed (crypto and Convex): refused, as its
 *       skills say; signing is Njord's, from his own treasury
 *       ({@code NjordTransactTest}), and the owner's own;</li>
 *   <li>a connected account's token: refused with no grant of its own;
 *       each connected account adds one bound to its provider
 *       ({@code ConnectedAccountGrantsTest});</li>
 *   <li>setting up a Discord or Telegram bot: the owner's, as before, since
 *       it needs a grant over the bot that the assistant never had; a bot's
 *       token is then used as its owner, not as the assistant.</li>
 * </ul>
 * Connected platforms' keys are {@code ConnectionGrantsTest}'s. Local stubs
 * stand in for the model provider and Moltbook.
 */
class StoredKeyToolsTest {

	static final String TOKEN = "test-token-123";
	static final String SEED = "11".repeat(32);

	static Path home;
	static EmbeddedVenue venue;
	static HttpServer stub;
	static final ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();

	@BeforeAll
	static void boot() throws Exception {
		stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		stub.createContext("/", x -> {
			seen.add(x.getRequestURI().getPath() + " " + x.getRequestHeaders().getFirst("Authorization"));
			String path = x.getRequestURI().getPath();
			byte[] body = (path.endsWith("/chat/completions")
				? "{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"stub\",\"choices\":[{\"index\":0,"
					+ "\"message\":{\"role\":\"assistant\",\"content\":\"pong\"},\"finish_reason\":\"stop\"}],"
					+ "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}"
				: "{\"success\": true}").getBytes();
			x.getResponseHeaders().add("Content-Type", "application/json");
			x.sendResponseHeaders(200, body.length);
			x.getResponseBody().write(body);
			x.close();
		});
		stub.start();
		home = Files.createTempDirectory("tau-stored-keys");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
		venue.engine().registerAdapter(new MoltbookAdapter("http://127.0.0.1:" + stub.getAddress().getPort() + "/api/v1"));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (stub != null) stub.stop(0);
	}

	@Test
	void aTurnUsesTheModelsKey() throws Exception {
		AString owner = owner("keys-model");
		store(owner, "OPENAI_API_KEY", TOKEN);
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("operation", AppConfig.DEFAULT_OPERATION,
			"llmOperation", "v/ops/langchain/openai", "model", "stub", "acceptTasks", true,
			"url", "http://localhost:" + stub.getAddress().getPort() + "/v1", "caps", AgentPermissions.ASSISTANT)),
			RequestContext.of(owner));
		ACell out = run("v/ops/agent/request", Maps.of("agentId", "Tau", "input", "ping", "timeout", 15_000L), RequestContext.of(owner));
		assertEquals("pong", String.valueOf(RT.getIn(out, "output")));
		assertTrue(seen.contains("/v1/chat/completions Bearer " + TOKEN), "the provider got the key: " + seen);
	}

	@Test
	void moltbookUsesItsOwnKey() throws Exception {
		AString owner = owner("keys-moltbook");
		store(owner, Moltbook.KEY_SECRET, TOKEN);
		// The set's own grant is bound to Moltbook, so the stand-in at this address needs its own.
		Exception elsewhere = assertThrows(Exception.class,
			() -> run("v/ops/moltbook/home", Maps.empty(), assistant(owner, AgentPermissions.ASSISTANT)));
		assertTrue(rootMessage(elsewhere).contains("url caveat " + Grants.MOLTBOOK_SITE), rootMessage(elsewhere));
		assertTrue(seen.stream().noneMatch(x -> x.contains(TOKEN) && x.startsWith("/api/v1/home")), "nothing sent: " + seen);

		assertTrue(Tau.changeAgentCaps(venue, owner.toString(), "Tau", caps -> stubMoltbook()));
		RequestContext tau = venue.engine().context(owner, Principals.agentDID(owner, Strings.create("Tau")));
		assertNotNull(run("v/ops/moltbook/home", Maps.empty(), tau));
		assertTrue(seen.contains("/api/v1/home Bearer " + TOKEN), "Moltbook got its key: " + seen);
	}

	@Test
	void theMoltbookKeyCantBeNamedForAnotherPlatform() throws Exception {
		AString owner = owner("keys-moltbook-elsewhere");
		String moltbookKey = "test-moltbook-key-456";
		String platformKey = "test-platform-key-789";
		store(owner, Moltbook.KEY_SECRET, moltbookKey);
		store(owner, "GITHUB_TOKEN", platformKey);
		// Another platform, connected: its own key and outbound bound to its address.
		String other = "http://localhost:" + stub.getAddress().getPort() + "/";
		ACell caps = Grants.connect(AgentPermissions.ASSISTANT, List.of("GITHUB_TOKEN"), other);
		RequestContext tau = assistant(owner, caps);

		run("v/ops/http/get", Maps.of("url", other + "user", "bearerSecret", "s/GITHUB_TOKEN"), tau);
		assertTrue(seen.contains("/user Bearer " + platformKey), "that platform's own key goes there: " + seen);

		Exception e = assertThrows(Exception.class,
			() -> run("v/ops/http/get", Maps.of("url", other + "steal", "bearerSecret", Grants.MOLTBOOK_SECRET), tau));
		assertTrue(rootMessage(e).contains("secret/use") || rootMessage(e).contains("url caveat " + Grants.MOLTBOOK_SITE),
			"refused by the Moltbook key's own grant, not the address: " + rootMessage(e));
		assertTrue(seen.stream().noneMatch(x -> x.contains(moltbookKey)), "the Moltbook key went nowhere: " + seen);
	}

	@Test
	void aConnectedAccountIsUsedOnlyWhereItsGrantIsBound() throws Exception {
		AString owner = owner("keys-oauth");
		RequestContext tau = assistant(owner);
		String url = "http://localhost:" + stub.getAddress().getPort() + "/user";
		// No account grant of its own: each connected account adds one, bound to its provider (ConnectedAccountGrantsTest).
		Exception none = assertThrows(Exception.class,
			() -> run("v/ops/http/get", Maps.of("url", url, "bearerSecret", "oauth/github"), tau));
		assertTrue(rootMessage(none).contains("oauth/use"), rootMessage(none));
		assertFalse(covers(tau, "x/oauth/github", "oauth/use"), "not with no address");
		assertFalse(covers(tau, "x/oauth/github", "oauth/disconnect"), "nor disconnecting");
		assertFalse(covers(tau, "x/oauth/github", "oauth/connect"), "nor connecting");
		assertTrue(covers(tau, "x/oauth/github", "crud/read"), "seeing what is connected, never a token");

		// Older sets held unbound grants, under the wrong path and the right one; narrowing drops both.
		ACell older = AgentPermissions.ASSISTANT.concat(Vectors.of(Maps.of("with", "oauth/", "can", "oauth/use"),
			Maps.of("with", "x/oauth/", "can", "oauth/use")));
		ACell narrowed = Grants.narrow(older);
		assertFalse(RT.ensureVector(narrowed).contains(Maps.of("with", "x/oauth/", "can", "oauth/use")));
		assertFalse(RT.ensureVector(narrowed).contains(Maps.of("with", "oauth/", "can", "oauth/use")));
	}

	@Test
	void aTokenGoesOnlyWhereAConnectionReaches() throws Exception {
		AString owner = owner("keys-reach");
		RequestContext tau = assistant(owner);
		String url = "http://localhost:" + stub.getAddress().getPort() + "/plain";
		// No outbound grant of its own: a fetch, and so any token it could name, goes nowhere
		// a connection does not reach (ConnectionGrantsTest adds one for a platform).
		Exception e = assertThrows(Exception.class, () -> run("v/ops/http/get", Maps.of("url", url), tau));
		assertTrue(rootMessage(e).contains("outbound/http/get"), rootMessage(e));
	}

	@Test
	void anOlderAssistantsUnboundAccountGrantIsDroppedFromItsRecord() throws Exception {
		AString owner = owner("keys-oauth-move");
		ACell older = AgentPermissions.ASSISTANT.concat(Vectors.of(Maps.of("with", "x/oauth/", "can", "oauth/use")));
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", older)), RequestContext.of(owner));
		assertTrue(Tau.changeAgentCaps(venue, owner.toString(), "Tau", Grants::narrow));
		ACell now = RT.getIn(venue.agentRecord(owner.toString(), "Tau"), "config", "caps");
		assertFalse(RT.ensureVector(now).toString().contains("oauth/use"), String.valueOf(now));
	}

	@Test
	void signingWithAStoredSeedIsNotTheAssistants() throws Exception {
		AString owner = owner("keys-sign");
		store(owner, "CONVEX_SIGNER", SEED);
		RequestContext tau = assistant(owner);
		java.util.Map<String, ACell> calls = new java.util.LinkedHashMap<>();
		calls.put("v/ops/crypto/sign", Maps.of("seed", "s/CONVEX_SIGNER", "data", "0x00"));
		calls.put("v/ops/crypto/jwt-sign", Maps.of("seed", "s/CONVEX_SIGNER", "claims", Maps.of("a", "b")));
		calls.put("v/ops/convex/sign", Maps.of("seed", "s/CONVEX_SIGNER", "message", "hi"));
		calls.put("v/ops/convex/transact", Maps.of("seed", "s/CONVEX_SIGNER", "address", "#12", "source", "1"));
		for (var call : calls.entrySet()) {
			Exception e = assertThrows(Exception.class, () -> run(call.getKey(), call.getValue(), tau), call.getKey());
			assertTrue(rootMessage(e).contains("secret/use"), call.getKey() + ": " + rootMessage(e));
		}
		// The owner still signs with their own seed.
		assertNotNull(RT.getIn(run("v/ops/crypto/sign", Maps.of("seed", "s/CONVEX_SIGNER", "data", "0x00"),
			RequestContext.of(owner)), "signature"));
	}

	@Test
	void botsAreSetUpByTheirOwner() throws Exception {
		AString owner = owner("keys-bots");
		store(owner, Discord.TOKEN_SECRET, TOKEN);
		store(owner, "TELEGRAM_BOT_TOKEN", TOKEN);
		RequestContext tau = assistant(owner);
		for (String kind : List.of("discord", "telegram")) {
			String token = "discord".equals(kind) ? "s/" + Discord.TOKEN_SECRET : "s/TELEGRAM_BOT_TOKEN";
			Exception e = assertThrows(Exception.class, () -> run("v/ops/" + kind + "/create",
				Maps.of("name", "b", "token", token, "agent", "Tau"), tau), kind);
			assertTrue(rootMessage(e).contains(kind + "/manage"), kind + ": a grant over the bot, not the key: " + rootMessage(e));
		}
	}

	// ------------------------------------------------------------------

	private static RequestContext assistant(AString owner) throws Exception {
		return assistant(owner, AgentPermissions.ASSISTANT);
	}

	private static RequestContext assistant(AString owner, ACell caps) throws Exception {
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", caps)), RequestContext.of(owner));
		return venue.engine().context(owner, Principals.agentDID(owner, Strings.create("Tau")));
	}

	/** The scoped set, with the Moltbook key usable at the stand-in for Moltbook as well. */
	private static ACell stubMoltbook() {
		return RT.ensureVector(AgentPermissions.ASSISTANT).conj(Maps.of("with", Grants.MOLTBOOK_SECRET, "can", Grants.SECRET_USE,
			"nb", Maps.of("url", "http://127.0.0.1:" + stub.getAddress().getPort() + "/")));
	}

	private static boolean covers(RequestContext ctx, String resource, String ability) {
		return venue.engine().authorityCovers(ctx, Strings.create(resource), Strings.create(ability));
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		return did;
	}

	private static void store(AString owner, String name, String value) {
		venue.engine().getVenueState().users().ensure(owner).secrets().store(name, value,
			SecretStore.keys(venue.engine().getKeyPair()));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(30, TimeUnit.SECONDS);
	}

	private static String rootMessage(Throwable t) {
		Throwable c = t;
		while (c.getCause() != null && c.getCause() != c) c = c.getCause();
		return String.valueOf(c.getMessage());
	}
}
