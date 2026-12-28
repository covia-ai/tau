package tau;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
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
import convex.core.util.JSON;
import covia.grid.Venue;
import covia.venue.Config;
import covia.venue.SecretStore;
import tau.model.LinkedAgent;
import tau.ui.agents.AgentRoster;
import tau.ui.agents.AgentsScreen;

/**
 * Linking an agent runs Covia's own operations in order as the owner, against
 * a real venue and a stand-in A2A agent on this computer. The venue allows
 * {@code localhost} and {@code 127.0.0.1}, two names for one stand-in, for
 * this class only.
 */
class LinkedAgentsTest {

	static Path home;
	static EmbeddedVenue venue;
	static HttpServer agent;
	static String base;
	/** What the stand-in agent was sent: the method and the Authorization header of each call. */
	static final List<String> seen = new CopyOnWriteArrayList<>();
	/** Where the stand-in's card says its messages go; null for its own address. */
	static volatile String cardEndpoint;
	/** Where the card after the next one says they go; null for no change. */
	static volatile String cardThenEndpoint;
	/** What the stand-in answers a card request with. */
	static volatile int cardStatus = 200;

	@BeforeAll
	static void boot() throws Exception {
		agent = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		base = "http://localhost:" + agent.getAddress().getPort();
		agent.createContext("/.well-known/agent-card.json", ex -> {
			seen.add("card " + ex.getRequestHeaders().getFirst("Authorization"));
			String endpoint = (cardEndpoint == null) ? base + "/rpc" : cardEndpoint;
			// Once only: the card after this one leads elsewhere.
			if (cardThenEndpoint != null) {
				cardEndpoint = cardThenEndpoint;
				cardThenEndpoint = null;
			}
			byte[] body = JSON.toString(Maps.of("name", "Mina", "description", "A stand-in", "url", endpoint,
				"preferredTransport", "JSONRPC", "protocolVersion", "1.0", "supportedInterfaces", Vectors.of(
					Maps.of("url", endpoint, "protocolBinding", "JSONRPC", "protocolVersion", "1.0"))))
				.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().set("Content-Type", "application/json");
			ex.sendResponseHeaders(cardStatus, body.length);
			ex.getResponseBody().write(body);
			ex.close();
		});
		agent.createContext("/rpc", ex -> {
			ACell asked = JSON.parse(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			seen.add("send " + ex.getRequestHeaders().getFirst("Authorization"));
			byte[] reply = JSON.toString(Maps.of("jsonrpc", "2.0", "id", RT.getIn(asked, "id"), "result",
				Maps.of("message", Maps.of("messageId", "reply", "contextId", "ctx-1", "role", "ROLE_AGENT",
					"parts", Vectors.of(Maps.of("text", "hello from the stand-in")))))).getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().set("Content-Type", "application/json");
			ex.sendResponseHeaders(200, reply.length);
			ex.getResponseBody().write(reply);
			ex.close();
		});
		agent.start();
		home = Files.createTempDirectory("tau-linked");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost", "127.0.0.1")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (agent != null) agent.stop(0);
	}

	/** An owner of their own, with the secrets linking keeps for them. */
	record Owner(String did, Venue client, LinkedAgents.Secrets secrets, SecretStore store) {

		ACell record(String id) {
			return venue.agentRecord(did, id);
		}

		String link(LinkedAgents.Link link) throws Exception {
			return LinkedAgents.link(client, link, id -> record(id) != null, secrets, (host, typed) -> false);
		}

		List<String> secretNames() {
			List<String> names = new java.util.ArrayList<>();
			var listed = store.list();
			for (long i = 0; i < listed.count(); i++) names.add(listed.get(i).toString());
			return names;
		}

		ACell run(String operation, AMap<AString, ACell> input) throws Exception {
			return client.invoke(operation, input).get(30, TimeUnit.SECONDS).future().get(30, TimeUnit.SECONDS);
		}
	}

	private static Owner owner(String name) {
		String did = Identity.of(name).userDID(venue.did());
		venue.engine().getVenueState().users().ensure(did);
		SecretStore store = venue.secrets(did, true);
		return new Owner(did, venue.clientAs(did), new LinkedAgents.Secrets() {
			@Override public boolean storeIfAbsent(String secret, String value) {
				return store.storeIfAbsent(Strings.create(secret), Strings.create(value), venue.secretKey());
			}
			@Override public void delete(String secret) { store.deleteIfPresent(Strings.create(secret)); }
		}, store);
	}

	@Test
	void aLinkIsAnExternalAgentTheRosterShowsAndTheOwnerCanMessage() throws Exception {
		Owner o = owner("link-one");
		String id;
		synchronized (CARD) {
			seen.clear();
			id = o.link(new LinkedAgents.Link("Mina", base + "/", "key-one", LinkedAgent.Accepts.AGENTS));
			assertEquals(List.of("card Bearer key-one", "card Bearer key-one"), seen,
				"the card is read with the key, once to see where it leads and once to import it, and nothing else is sent");
		}
		assertEquals("mina", id);
		LinkedAgent linked = LinkedAgent.of(o.record(id));
		assertNotNull(linked, "Covia made an external agent it reaches over A2A");
		assertEquals(base + "/rpc", linked.endpoint(), "the endpoint is the card's");
		assertEquals(LinkedAgent.Accepts.AGENTS, linked.accepts());
		AgentsScreen.Row row = AgentRoster.row(id, o.record(id), null, o.did(), "Tau", false);
		assertEquals(AgentsScreen.Kind.LINKED, row.kind());
		assertEquals("Mina", row.name(), "it keeps the name as typed");
		assertEquals(List.of("A2A_MINA_KEY"), o.secretNames());

		synchronized (CARD) {
			seen.clear();
			assertNotNull(o.run("v/ops/agent/chat", Maps.of("agentId", id, "message", "hello")));
			assertEquals(List.of("send Bearer key-one"), seen, "a message goes to the endpoint with the key");
		}
		// Through the chat's own session the reply is the agent's words, and the link is left as it was made.
		ACell before = RT.getIn(o.record(id), "config");
		tau.chat.ChatSession chat = new tau.chat.ChatSession(o.client(),
			new AppConfig.Chat(id, AppConfig.DEFAULT_OPERATION, AppConfig.ECHO_LLM_OPERATION, "A persona it never takes"), "Sam", false);
		assertEquals("hello from the stand-in", chat.send("hello again").text());
		assertEquals(before, RT.getIn(o.record(id), "config"), "chatting configures nothing on a linked agent");
	}

	@Test
	void whoMayMessageItIsSetAsChosenAndASecondOfTheSameNameIsNumbered() throws Exception {
		Owner o = owner("link-two");
		String first;
		String second;
		synchronized (CARD) {
			first = o.link(new LinkedAgents.Link("Mina", base, "", LinkedAgent.Accepts.OWNER));
			second = o.link(new LinkedAgents.Link("Mina", base + "/.well-known/agent-card.json", "key-two",
				LinkedAgent.Accepts.ANYONE));
		}
		assertEquals(LinkedAgent.Accepts.OWNER, LinkedAgent.of(o.record(first)).accepts());
		assertEquals("mina-2", second, "the card's own address works too");
		assertEquals(LinkedAgent.Accepts.ANYONE, LinkedAgent.of(o.record(second)).accepts());
		assertEquals(List.of("A2A_MINA_2_KEY"), o.secretNames());
	}

	@Test
	void aLinkThatFailsLeavesNothingBehind() throws Exception {
		Owner o = owner("link-three");
		// No agent answers here: the card cannot be read.
		String nowhere = "http://localhost:" + ClosedPorts.closed();
		assertThrows(Exception.class,
			() -> o.link(new LinkedAgents.Link("Ghost", nowhere, "key-three", LinkedAgent.Accepts.AGENTS)));
		assertNull(o.record("ghost"));
		assertTrue(o.secretNames().isEmpty(), "the key kept for it is forgotten again");
		assertFalse(LinkedAgents.imported(o.client(), "ghost"));
	}

	@Test
	void aLinkWhoseAgentCannotBeMadeTakesBackItsKeyAndImport() throws Exception {
		Owner o = owner("link-four");
		o.run("v/ops/agent/create", Maps.of("agentId", "mina", "config", Maps.of("name", "Already here")));
		ACell before = o.record("mina");
		// The id looks free to the link, so the agent's creation is what fails.
		assertThrows(Exception.class, () -> LinkedAgents.link(o.client(),
			new LinkedAgents.Link("Mina", base, "key-four", LinkedAgent.Accepts.AGENTS), id -> false, o.secrets(), (h, t) -> false));
		assertEquals(before, o.record("mina"), "the agent that was there is untouched");
		assertTrue(o.secretNames().isEmpty());
		assertFalse(LinkedAgents.imported(o.client(), "mina"));
	}

	/**
	 * The stand-in's card is served for every test of the class, so the two
	 * tests that change it take turns with the rest through this lock.
	 */
	private static final Object CARD = new Object();

	@Test
	void aCardThatSendsMessagesElsewhereIsTheOwnersToAgreeTo() throws Exception {
		Owner o = owner("link-five");
		String elsewhere = "http://127.0.0.1:" + agent.getAddress().getPort() + "/rpc";
		List<String> asked = new CopyOnWriteArrayList<>();
		synchronized (CARD) {
			cardEndpoint = elsewhere;
			try {
				LinkedAgents.Refused refused = assertThrows(LinkedAgents.Refused.class, () -> LinkedAgents.link(o.client(),
					new LinkedAgents.Link("Mina", base, "key-five", LinkedAgent.Accepts.AGENTS), id -> o.record(id) != null,
					o.secrets(), (host, typed) -> {
						asked.add(host + " not " + typed);
						return false;
					}));
				assertTrue(refused.getMessage().contains("127.0.0.1"), refused.getMessage());
				assertEquals(1, asked.size(), "the owner is asked, naming both hosts");
				assertNull(o.record("mina"));
				assertTrue(o.secretNames().isEmpty(), "declined, nothing is kept");
				assertFalse(LinkedAgents.imported(o.client(), "mina"));
				// Agreed to, the link is made and its messages go where the card says.
				String agreed = LinkedAgents.link(o.client(), new LinkedAgents.Link("Mina", base, "key-five", LinkedAgent.Accepts.AGENTS),
					id -> o.record(id) != null, o.secrets(), (host, typed) -> true);
				assertEquals(elsewhere, LinkedAgent.of(o.record(agreed)).endpoint());
				seen.clear();
				assertNotNull(o.run("v/ops/agent/chat", Maps.of("agentId", agreed, "message", "hello")));
				assertEquals(List.of("send Bearer key-five"), seen);
				o.run("v/ops/agent/delete", Maps.of("agentId", agreed, "remove", true));
				o.run("v/ops/covia/delete", Maps.of("path", "w/a2a/agents/" + agreed));
				// With no key there is nothing to send elsewhere, so nothing to ask.
				assertEquals("mina", LinkedAgents.link(o.client(), new LinkedAgents.Link("Mina", base, "", LinkedAgent.Accepts.AGENTS),
					id -> o.record(id) != null, o.secrets(), (host, typed) -> false));
			} finally {
				cardEndpoint = null;
			}
		}
	}

	@Test
	void aCardThatChangesWhileItIsLinkedLinksNothing() throws Exception {
		Owner o = owner("link-eight");
		List<String> asked = new CopyOnWriteArrayList<>();
		synchronized (CARD) {
			// Read first, the card leads to the address given; read again by the import, it leads elsewhere.
			cardThenEndpoint = "http://127.0.0.1:" + agent.getAddress().getPort() + "/rpc";
			try {
				assertThrows(Exception.class, () -> LinkedAgents.link(o.client(),
					new LinkedAgents.Link("Mina", base, "key-eight", LinkedAgent.Accepts.AGENTS), id -> o.record(id) != null,
					o.secrets(), (host, typed) -> asked.add(host)));
			} finally {
				cardEndpoint = null;
				cardThenEndpoint = null;
			}
		}
		assertTrue(asked.isEmpty(), "nothing was asked, since nothing was agreed to");
		assertNull(o.record("mina"));
		assertTrue(o.secretNames().isEmpty());
		assertFalse(LinkedAgents.imported(o.client(), "mina"));
	}

	@Test
	void aKeyIsNotMovedFromHttpsToAnAddressWithout() {
		assertThrows(LinkedAgents.Refused.class, () -> LinkedAgents.agreeDestination("https://agents.example.org/a2a",
			"http://agents.example.org/rpc", (host, typed) -> true), "not even with the owner's yes");
		assertThrows(LinkedAgents.Refused.class,
			() -> LinkedAgents.agreeDestination("https://agents.example.org/a2a", null, (host, typed) -> true));
		assertDoesNotThrow(() -> LinkedAgents.agreeDestination("http://agents.example.org/a2a",
			"https://agents.example.org/rpc", (host, typed) -> false), "the same host over https is no other place");
		assertDoesNotThrow(() -> LinkedAgents.agreeDestination("https://agents.example.org/a2a",
			"https://Agents.example.org:443/rpc", (host, typed) -> false), "the same place, with its port spelt out, is not asked about");
	}

	@Test
	void aRefusedKeyIsSaidInTheVenuesWordsNotAModels() throws Exception {
		Owner o = owner("link-six");
		Exception failure;
		synchronized (CARD) {
			cardStatus = 401;
			try {
				failure = assertThrows(Exception.class,
					() -> o.link(new LinkedAgents.Link("Mina", base, "wrong", LinkedAgent.Accepts.AGENTS)));
			} finally {
				cardStatus = 200;
			}
		}
		String why = LinkedAgents.reason(failure);
		// The venue's refusal of a local address is said for the owner, not as a line to edit.
		assertEquals(LinkedAgents.LOCAL_ADDRESS, LinkedAgents.reason(new IllegalArgumentException(
			"Host resolves to a private/internal address: nas (resolved to 10.0.0.2). Add it to adapters.http.allowedHosts if this is intentional.")));
		assertTrue(LinkedAgents.LOCAL_ADDRESS.startsWith("That address is on this computer or a private network"));
		assertTrue(why.contains("401"), why);
		assertFalse(why.toLowerCase(java.util.Locale.ROOT).contains("model"), why);
		assertFalse(why.contains("wrong"), "the key is not in the reason");
	}

	@Test
	void theEndpointIsChosenFromACardAsTheImportChoosesIt() {
		ACell current = Maps.of("url", "https://old.example/rpc", "supportedInterfaces", Vectors.of(
			Maps.of("url", "https://grpc.example/x", "protocolBinding", "GRPC"),
			Maps.of("url", "https://first.example/rpc", "protocolBinding", "JSONRPC", "protocolVersion", "0.3"),
			Maps.of("url", "https://now.example/rpc", "protocolBinding", "JSONRPC", "protocolVersion", "1.0")));
		assertEquals("https://now.example/rpc", LinkedAgents.endpointOf(current));
		assertEquals("https://old.example/rpc", LinkedAgents.endpointOf(Maps.of("url", "https://old.example/rpc")));
		assertNull(LinkedAgents.endpointOf(Maps.of("name", "Nowhere")));
	}

	@Test
	void whoMayMessageALinkCanBeChangedAndItsPageIsTheLinkedOne() throws Exception {
		Owner o = owner("link-seven");
		String id = o.link(new LinkedAgents.Link("Mina", base, "key-seven", LinkedAgent.Accepts.OWNER));
		AgentInfo.Summary summary = AgentInfo.load(o.client(), o.record(id), id, o.did(), "Sam", false);
		assertTrue(tau.ui.inspect.AgentInspector.isLinked(summary), "the venue's summary is enough to tell a linked agent");
		assertEquals("A2A_MINA_KEY", LinkedAgent.keyName(JSON.parse(summary.rawJson())));

		LinkedAgents.setAccepts(o.client(), id, LinkedAgent.Accepts.ANYONE);
		assertEquals(LinkedAgent.Accepts.ANYONE, LinkedAgent.of(o.record(id)).accepts());
		LinkedAgents.setAccepts(o.client(), id, LinkedAgent.Accepts.AGENTS);
		assertEquals(LinkedAgent.Accepts.AGENTS, LinkedAgent.of(o.record(id)).accepts(), "the default is the setting taken away");
		assertThrows(LinkedAgents.Refused.class, () -> LinkedAgents.setAccepts(o.client(), id, LinkedAgent.Accepts.NAMED));
	}

	@Test
	void aRequestSaysWhatItLacks() {
		assertNotNull(LinkedAgents.problem(new LinkedAgents.Link(" ", base, "", LinkedAgent.Accepts.AGENTS)));
		assertNotNull(LinkedAgents.problem(new LinkedAgents.Link("Mina", "agents.example.org", "", LinkedAgent.Accepts.AGENTS)));
		assertNotNull(LinkedAgents.problem(new LinkedAgents.Link("Mina", "ftp://agents.example.org", "", LinkedAgent.Accepts.AGENTS)));
		assertNotNull(LinkedAgents.problem(new LinkedAgents.Link("Mina", "https://me:pw@agents.example.org", "",
			LinkedAgent.Accepts.AGENTS)), "a key belongs in the key field, not the address");
		assertNull(LinkedAgents.problem(new LinkedAgents.Link("Mina", "https://agents.example.org/a2a", "", LinkedAgent.Accepts.OWNER)));
		assertEquals("https://agents.example.org/a2a", LinkedAgents.base(" https://agents.example.org/a2a/ "));
		assertEquals("mina-the-2nd", LinkedAgents.newId("Mina, the 2nd!", id -> false));
		assertEquals("agent", LinkedAgents.newId("…", id -> false));
		assertEquals("A2A_MINA_KEY_2", LinkedAgents.secretName("mina", 2));
		assertNull(LinkedAgents.base("https://agents.example.org/a2a?token=abc"), "nothing secret rides in the address");
		String longest = LinkedAgents.newId("x".repeat(80), id -> id.length() < 41);
		assertTrue(Tau.validSecretName(LinkedAgents.secretName(longest, 50)), "a long name's numbered key still has a valid name");
		assertFalse(new LinkedAgents.Link("Mina", base, "key-nine", LinkedAgent.Accepts.AGENTS).toString().contains("key-nine"));
	}
}
