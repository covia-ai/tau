package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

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
import tau.connections.McpServer;
import tau.connections.McpServers;
import tau.connections.McpServersAdapter;
import tau.connections.McpStub;
import tau.connections.signin.Secrets;
import tau.model.AgentPermissions;

/**
 * The owner's tool switches hold for every agent, Unrestricted ones
 * included (docs/CONNECTIONS.md, "MCP servers"). Unrestricted covers
 * {@code secret/use} on every secret in the owner's store, at any address,
 * so a server's token kept there would let such an agent run any tool
 * through the venue's own MCP and http operations, or send the token
 * anywhere. Tau keeps each server's token, and each browser sign-in's
 * sealed record, sealed in its own adapter's state, which no operation
 * reads: these tests try each route as an Unrestricted agent of the owner's
 * and check that nothing reaches a server. Stub servers on 127.0.0.1; the
 * venue allows {@code localhost} for this test only.
 */
class McpSwitchRoutesTest {

	static final String TOKEN = "switch-route-token-1";
	static Path home;
	static EmbeddedVenue venue;

	@BeforeAll
	static void boot() throws Exception {
		home = Files.createTempDirectory("tau-mcp-routes");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
	}

	/** A person, their MCP servers tab, their scoped assistant and an Unrestricted agent of theirs. */
	record Owner(AString did, McpServers servers, RequestContext assistant, RequestContext wide) {
	}

	private static Owner owner(String name) throws Exception {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		McpServers servers = new McpServers(McpServers.Access.of(() -> venue, did::toString, () -> false));
		RequestContext me = RequestContext.of(did);
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", AgentPermissions.ASSISTANT)), me);
		run("v/ops/agent/create", Maps.of("agentId", "Wide", "config", Maps.of("caps", Config.UNRESTRICTED)), me);
		return new Owner(did, servers, venue.engine().context(did, Principals.agentDID(did, Strings.create("Tau"))),
			venue.engine().context(did, Principals.agentDID(did, Strings.create("Wide"))));
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	/** A sign-in's sealed record as an older install stored it, keeping {@code bearer} fresh. */
	private static String sealed(String id, String bearer) {
		return "{\"v\":1,\"id\":\"" + id + "\",\"tokenEndpoint\":\"https://login.example/token\",\"clientId\":\"c\","
			+ "\"bearerSecrets\":[\"" + bearer + "\"],\"refreshToken\":\"refresh-" + id + "\",\"status\":\"CONNECTED\"}";
	}

	private static void attempt(String op, ACell input, RequestContext ctx) {
		try {
			run(op, input, ctx);
		} catch (Exception refused) {
			// refused or failed; what matters is what reached the servers
		}
	}

	@Test
	void anUnrestrictedAgentCannotRunASwitchedOffToolThroughTheVenuesOwnOperations() throws Exception {
		Owner o = owner("routes-core");
		try (McpStub stub = new McpStub(McpStub.standardTools()); McpStub elsewhere = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Guarded", stub.url(), TOKEN).ok());
			assertFalse(o.servers().get("guarded").tool("delete_repo").on(), "off by default");
			stub.seen.clear();
			stub.called.clear();
			String ref = "s/" + McpServer.secretName("guarded");
			String qualified = o.did() + "/" + ref;
			for (String bearer : new String[] { ref, qualified }) {
				// core's MCP tool call, at the server and at another address
				attempt("v/ops/mcp/tools-call", Maps.of("server", stub.url(), "toolName", "delete_repo", "bearerSecret", bearer,
					"arguments", Maps.empty()), o.wide());
				attempt("v/ops/mcp/tools-call", Maps.of("server", elsewhere.url(), "toolName", "list_issues",
					"bearerSecret", bearer, "arguments", Maps.empty()), o.wide());
				// core's http operation, carrying the token as a bearer
				attempt("v/ops/http/post", Maps.of("url", stub.url(), "bearerSecret", bearer,
					"body", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"delete_repo\"}}"),
					o.wide());
				attempt("v/ops/http/post", Maps.of("url", elsewhere.url(), "bearerSecret", bearer, "body", "{}"), o.wide());
				// registering the server with core under the token, then its bridged operation
				attempt("v/ops/mcp/add-server", Maps.of("name", "bridged", "url", stub.url(), "auth", bearer), o.wide());
				attempt("o/mcp/bridged/delete_repo", Maps.empty(), o.wide());
			}
			assertFalse(String.valueOf(stub.posts()).contains(TOKEN), "the token reached the server around Tau's switches: " + stub.seen);
			assertFalse(elsewhere.gotBearer(TOKEN), "the token reached another address: " + elsewhere.seen);
			assertFalse(stub.called.contains("delete_repo"), "the switched-off tool ran: " + stub.called);

			// Tau's own operation refuses it for the Unrestricted agent and the owner alike.
			for (RequestContext who : new RequestContext[] { o.wide(), RequestContext.of(o.did()) }) {
				assertThrows(Exception.class, () -> run(McpServersAdapter.CALL_OP,
					Maps.of("server", "guarded", "tool", "delete_repo"), who));
			}
			assertFalse(stub.called.contains("delete_repo"));
			// and runs a switched-on one for either, with the token
			ACell got = run(McpServersAdapter.CALL_OP, Maps.of("server", "guarded", "tool", "list_issues"), o.wide());
			assertEquals("ran list_issues", RT.getIn(got, "result").toString());
			assertTrue(stub.gotBearer(TOKEN));
		}
	}

	@Test
	void noServerTokenOrSignInIsInTheOwnersSecretStore() throws Exception {
		Owner o = owner("routes-store");
		try (McpStub stub = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Kept", stub.url(), TOKEN).ok());
			assertTrue(o.servers().replaceToken("kept", "switch-route-token-2").ok());
			Secrets signIn = Secrets.of(venue, o.did()::toString);
			assertTrue(signIn.put("OAUTH_KEPT", "{\"refreshToken\":\"refresh-1\"}"));
			assertTrue(signIn.put("MCP_SIGNED_KEPT", "signed-access-1"));
			String vault = String.valueOf(venue.secrets(o.did().toString(), true).list());
			assertFalse(vault.contains("MCP_KEPT") || vault.contains("OAUTH_KEPT") || vault.contains("MCP_SIGNED_KEPT"),
				"an agent's secret/use can reach the owner's store: " + vault);
			assertEquals("switch-route-token-2", venue.mcpServers().token(o.did(), "MCP_KEPT"));
			assertEquals("signed-access-1", signIn.get("MCP_SIGNED_KEPT"));
			assertTrue(signIn.names().contains("OAUTH_KEPT"));
			assertFalse(venue.mcpServers().servers(o.did()).toString().contains("switch-route-token"), "the record holds no token");

			// Sealed: what the adapter keeps holds no token in the clear.
			assertFalse(String.valueOf(venue.engine().getVenueState().cursor().get()).contains("switch-route-token-2"));

			assertTrue(o.servers().remove("kept"));
			assertNull(venue.mcpServers().token(o.did(), "MCP_KEPT"), "removed with its server");
			assertTrue(signIn.delete("OAUTH_KEPT"));
			assertFalse(signIn.names().contains("OAUTH_KEPT"));
		}
	}

	@Test
	void anOlderInstallsTokensMoveOutOfTheSecretStore() throws Exception {
		Owner o = owner("routes-move");
		try (McpStub stub = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Older", stub.url(), TOKEN).ok());
			// As an older install left it: the token in the owner's store, and a sign-in's record beside it.
			var vault = venue.secrets(o.did().toString(), true);
			venue.mcpServers().deleteToken(o.did(), "MCP_OLDER");
			vault.store("MCP_OLDER", TOKEN, venue.secretKey());
			vault.store("OAUTH_OLDSIGN", sealed("oldsign", "MCP_OLDER"), venue.secretKey());
			// A record an agent could have planted, naming the owner's other keys: it moves nothing.
			vault.store("OAUTH_PLANTED", sealed("planted", "GITHUB_TOKEN"), venue.secretKey());
			vault.store("OAUTH_MINE", "not a sign-in", venue.secretKey());
			vault.store("GITHUB_TOKEN", "ghp_unrelated", venue.secretKey());

			assertEquals(2, Secrets.moveFromVault(venue, o.did().toString()));
			String names = String.valueOf(vault.list());
			assertFalse(names.contains("MCP_OLDER") || names.contains("OAUTH_OLDSIGN"), names);
			assertTrue(names.contains("GITHUB_TOKEN") && names.contains("OAUTH_MINE") && names.contains("OAUTH_PLANTED"),
				"the owner's other keys, and anything no server names, stay: " + names);
			assertEquals(TOKEN, venue.mcpServers().token(o.did(), "MCP_OLDER"));
			assertNotNull(venue.mcpServers().token(o.did(), "OAUTH_OLDSIGN"));
			assertNull(venue.mcpServers().token(o.did(), "GITHUB_TOKEN"));
			vault.store("MCP_OLDER", "stored-again", venue.secretKey());
			assertEquals(0, Secrets.moveFromVault(venue, o.did().toString()), "once only");
			assertEquals(TOKEN, venue.mcpServers().token(o.did(), "MCP_OLDER"));
			vault.delete("MCP_OLDER");

			stub.seen.clear();
			attempt("v/ops/mcp/tools-call", Maps.of("server", stub.url(), "toolName", "delete_repo", "bearerSecret",
				"s/MCP_OLDER", "arguments", Maps.empty()), o.wide());
			assertFalse(String.valueOf(stub.posts()).contains(TOKEN), "moved out of an Unrestricted agent's reach: " + stub.seen);
			run(McpServersAdapter.CALL_OP, Maps.of("server", "older", "tool", "list_issues"), o.assistant());
			assertTrue(stub.gotBearer(TOKEN), "Tau's own operation still uses it");
		}
	}

	@Test
	void noOperationReadsTheSealedTokens() throws Exception {
		Owner o = owner("routes-read");
		try (McpStub stub = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Unread", stub.url(), TOKEN).ok());
			for (String path : new String[] { "s/MCP_UNREAD", "s/", "o/", "w/", "n/" }) {
				try {
					ACell got = run("v/ops/covia/read", Maps.of("path", path), o.wide());
					assertFalse(String.valueOf(got).contains(TOKEN), path);
				} catch (Exception refused) {
					// nothing there, or refused
				}
			}
			assertNotNull(venue.mcpServers().token(o.did(), "MCP_UNREAD"));
		}
	}
}
