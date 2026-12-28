package tau;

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
import java.util.Collection;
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
 * {@code localhost} for this class only.
 */
class LinkedAgentsTest {

	static Path home;
	static EmbeddedVenue venue;
	static HttpServer agent;
	static String base;
	/** What the stand-in agent was sent: the method and the Authorization header of each call. */
	static final List<String> seen = new CopyOnWriteArrayList<>();

	@BeforeAll
	static void boot() throws Exception {
		agent = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
		base = "http://localhost:" + agent.getAddress().getPort();
		agent.createContext("/.well-known/agent-card.json", ex -> {
			seen.add("card " + ex.getRequestHeaders().getFirst("Authorization"));
			byte[] body = ("{\"name\":\"Mina\",\"description\":\"A stand-in\",\"url\":\"" + base + "/rpc\"}")
				.getBytes(StandardCharsets.UTF_8);
			ex.getResponseHeaders().set("Content-Type", "application/json");
			ex.sendResponseHeaders(200, body.length);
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
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (agent != null) agent.stop(0);
	}

	/** An owner of their own, with the secrets linking keeps for them. */
	record Owner(String did, Venue client, LinkedAgents.Secrets secrets) {

		ACell record(String id) {
			return venue.agentRecord(did, id);
		}

		String link(LinkedAgents.Link link) throws Exception {
			return LinkedAgents.link(client, link, id -> record(id) != null, secrets);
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
			@Override public Collection<String> names() {
				List<String> names = new java.util.ArrayList<>();
				var listed = store.list();
				for (long i = 0; i < listed.count(); i++) names.add(listed.get(i).toString());
				return names;
			}
			@Override public boolean store(String secret, String value) {
				store.store(secret, value, venue.secretKey());
				return true;
			}
			@Override public void delete(String secret) { store.deleteIfPresent(Strings.create(secret)); }
		});
	}

	@Test
	void aLinkIsAnExternalAgentTheRosterShowsAndTheOwnerCanMessage() throws Exception {
		Owner o = owner("link-one");
		seen.clear();
		String id = o.link(new LinkedAgents.Link("Mina", base + "/", "key-one", LinkedAgent.Accepts.AGENTS));
		assertEquals("mina", id);
		LinkedAgent linked = LinkedAgent.of(o.record(id));
		assertNotNull(linked, "Covia made an external agent it reaches over A2A");
		assertEquals(base + "/rpc", linked.endpoint(), "the endpoint is the card's");
		assertEquals(LinkedAgent.Accepts.AGENTS, linked.accepts());
		AgentsScreen.Row row = AgentRoster.row(id, o.record(id), null, o.did(), "Tau", false);
		assertEquals(AgentsScreen.Kind.LINKED, row.kind());
		assertEquals("Mina", row.name(), "it keeps the name as typed");
		assertEquals(List.of("A2A_MINA_KEY"), List.copyOf(o.secrets().names()));
		assertEquals(List.of("card Bearer key-one"), seen, "the card is read with the key, and nothing else is sent");

		seen.clear();
		assertNotNull(o.run("v/ops/agent/chat", Maps.of("agentId", id, "message", "hello")));
		assertEquals(List.of("send Bearer key-one"), seen, "a message goes to the endpoint with the key");
	}

	@Test
	void whoMayMessageItIsSetAsChosenAndASecondOfTheSameNameIsNumbered() throws Exception {
		Owner o = owner("link-two");
		String first = o.link(new LinkedAgents.Link("Mina", base, "", LinkedAgent.Accepts.OWNER));
		assertEquals(LinkedAgent.Accepts.OWNER, LinkedAgent.of(o.record(first)).accepts());
		assertTrue(o.secrets().names().isEmpty(), "no key was given, so none is kept");
		String second = o.link(new LinkedAgents.Link("Mina", base + "/.well-known/agent-card.json", "key-two",
			LinkedAgent.Accepts.ANYONE));
		assertEquals("mina-2", second, "the card's own address works too");
		assertEquals(LinkedAgent.Accepts.ANYONE, LinkedAgent.of(o.record(second)).accepts());
		assertEquals(List.of("A2A_MINA_2_KEY"), List.copyOf(o.secrets().names()));
	}

	@Test
	void aLinkThatFailsLeavesNothingBehind() throws Exception {
		Owner o = owner("link-three");
		// No agent answers here: the card cannot be read.
		String nowhere = "http://localhost:" + ClosedPorts.closed();
		assertThrows(Exception.class,
			() -> o.link(new LinkedAgents.Link("Ghost", nowhere, "key-three", LinkedAgent.Accepts.AGENTS)));
		assertNull(o.record("ghost"));
		assertTrue(o.secrets().names().isEmpty(), "the key kept for it is forgotten again");
		assertFalse(LinkedAgents.imported(o.client(), "ghost"));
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
		assertEquals("A2A_MINA_KEY_2", LinkedAgents.secretName("mina", Set.of("A2A_MINA_KEY")));
	}
}
