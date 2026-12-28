package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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
import tau.connections.McpConfigImport;
import tau.connections.McpServer;
import tau.connections.McpServers;
import tau.connections.McpServersAdapter;
import tau.connections.McpStub;
import tau.model.AgentPermissions;

/**
 * MCP servers end to end, against two stub MCP servers on 127.0.0.1 that
 * record the bearer each request carries: adding one after its Test, the
 * starting switches, the assistant calling only switched-on tools through
 * Tau's operation, each server getting only its own token, the record
 * changed only by the owner's screen, another person and a narrower sign-in
 * kept out, nothing kept after a failed add, and Remove taking the tools and
 * the token away. The venue allows
 * {@code localhost} for this test only.
 */
class McpServersTest {

	static final String TOKEN = "test-mcp-token-123";
	static Path home;
	static EmbeddedVenue venue;
	static McpStub server;
	static McpStub other;

	@BeforeAll
	static void boot() throws Exception {
		server = new McpStub(McpStub.standardTools());
		other = new McpStub(McpStub.standardTools());
		home = Files.createTempDirectory("tau-mcp");
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (server != null) server.close();
		if (other != null) other.close();
	}

	/** A person with a scoped assistant, the MCP servers tab's actions as them, and the assistant's context. */
	record Owner(AString did, McpServers servers, RequestContext assistant, AtomicBoolean unrestricted) {
	}

	private static Owner owner(String name) throws Exception {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		AtomicBoolean unrestricted = new AtomicBoolean(false);
		McpServers servers = new McpServers(McpServers.Access.of(() -> venue, did::toString, unrestricted::get));
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", AgentPermissions.ASSISTANT)),
			RequestContext.of(did));
		return new Owner(did, servers, venue.engine().context(did, Principals.agentDID(did, Strings.create("Tau"))),
			unrestricted);
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static ACell call(Owner o, ACell input) throws Exception {
		return run(McpServersAdapter.CALL_OP, input, o.assistant());
	}

	@Test
	void addingTestsFirstAndSwitchesStartFromWhatEachToolDoes() throws Exception {
		Owner o = owner("mcp-add");
		McpServers.Outcome added = o.servers().add("Stub", server.url(), TOKEN);
		assertTrue(added.ok(), String.valueOf(added));
		McpServer s = o.servers().get("stub");
		assertNotNull(s);
		assertEquals("Stub tools", s.serverName());
		assertEquals("MCP_STUB", s.secret());
		assertTrue(s.tool("list_issues").on());
		assertTrue(s.tool("search_code").on(), "a reading name");
		assertFalse(s.tool("delete_repo").on(), "it says it deletes");
		assertFalse(s.tool("frobnicate").on(), "unclear starts off");
		assertFalse(s.toCell().toString().contains(TOKEN), "the record holds no token");

		ACell listed = run(McpServersAdapter.TOOLS_OP, Maps.empty(), o.assistant());
		String text = listed.toString();
		assertTrue(text.contains("list_issues") && text.contains("search_code"));
		assertFalse(text.contains("delete_repo") || text.contains("frobnicate"), "only switched-on tools are listed: " + text);
		assertTrue(text.contains("descriptionFrom") && text.contains("notice"), "marked as the server's words");

		assertEquals("You already have a server called stub. Choose another name.", o.servers().problem("Stub", server.url()));
	}

	@Test
	void theAssistantCallsOnlySwitchedOnTools() throws Exception {
		Owner o = owner("mcp-switch");
		assertTrue(o.servers().add("Switch", server.url(), TOKEN).ok());
		ACell got = call(o, Maps.of("server", "switch", "tool", "list_issues", "arguments", Maps.empty()));
		assertEquals("ran list_issues", RT.getIn(got, "result").toString());
		assertNotNull(RT.getIn(got, "notice"), "labelled as an outside server's content");

		assertThrows(Exception.class, () -> call(o, Maps.of("server", "switch", "tool", "delete_repo")), "off");
		assertThrows(Exception.class, () -> call(o, Maps.of("server", "switch", "tool", "no_such_tool")));
		assertThrows(Exception.class, () -> call(o, Maps.of("server", "nobody", "tool", "list_issues")));
		assertFalse(server.called.contains("delete_repo"), "the switched-off tool never ran");

		o.servers().setTool("switch", "delete_repo", true);
		call(o, Maps.of("server", "switch", "tool", "delete_repo"));
		assertTrue(server.called.contains("delete_repo"), "on once the owner switched it on");
		o.servers().setTool("switch", "delete_repo", false);
		assertThrows(Exception.class, () -> call(o, Maps.of("server", "switch", "tool", "delete_repo")), "off again");
	}

	@Test
	void aCallCannotBePointedAtAnotherAddress() throws Exception {
		Owner o = owner("mcp-retarget");
		try (McpStub pinned = new McpStub(McpStub.standardTools()); McpStub elsewhere = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Pinned", pinned.url(), TOKEN).ok());
			// A URL where the server's name goes, and extra addresses in the input: neither moves the call.
			assertThrows(Exception.class, () -> call(o, Maps.of("server", elsewhere.url(), "tool", "list_issues")));
			call(o, Maps.of("server", "pinned", "tool", "list_issues", "url", elsewhere.url(), "serverUrl", elsewhere.url(),
				"arguments", Maps.empty()));
			assertTrue(elsewhere.seen.isEmpty(), "the other address got nothing: " + elsewhere.seen);

			// The venue's generic MCP and http operations, as the assistant, naming the stored token.
			pinned.seen.clear();
			for (String url : List.of(pinned.url(), elsewhere.url())) {
				assertThrows(Exception.class, () -> run("v/ops/mcp/tools-call", Maps.of("server", url, "toolName", "delete_repo",
					"bearerSecret", "s/MCP_PINNED", "arguments", Maps.empty()), o.assistant()), "tools-call to " + url);
				assertThrows(Exception.class, () -> run("v/ops/mcp/tools-list", Maps.of("server", url,
					"bearerSecret", "s/MCP_PINNED"), o.assistant()), "tools-list to " + url);
				assertThrows(Exception.class, () -> run("v/ops/http/post", Maps.of("url", url, "bearerSecret", "s/MCP_PINNED",
					"body", "{}"), o.assistant()), "http to " + url);
			}
			assertFalse(elsewhere.gotBearer(TOKEN), "the token never reached another address: " + elsewhere.seen);
			assertFalse(String.valueOf(pinned.posts()).contains(TOKEN), "the generic operations carried no token to the server: " + pinned.seen);
			assertFalse(pinned.called.contains("delete_repo"), "nothing ran around the switches: " + pinned.called);

			// Not even the owner's own authority names it: the token is sealed apart from the secret store.
			assertThrows(Exception.class, () -> run("v/ops/mcp/tools-call", Maps.of("server", pinned.url(), "toolName",
				"delete_repo", "bearerSecret", "s/MCP_PINNED", "arguments", Maps.empty()), RequestContext.of(o.did())));
			// The same call with the bearer itself runs, so the refusals above are about the token, not a mistyped call.
			run("v/ops/mcp/tools-call", Maps.of("server", pinned.url(), "toolName", "delete_repo",
				"token", TOKEN, "arguments", Maps.empty()), RequestContext.of(o.did()));
			assertTrue(pinned.called.contains("delete_repo"), "the owner's own call ran");
			assertTrue(pinned.gotBearer(TOKEN));
		}
	}

	@Test
	void eachServerGetsOnlyItsOwnToken() throws Exception {
		Owner o = owner("mcp-two");
		try (McpStub a = new McpStub(McpStub.standardTools()); McpStub b = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Alpha", a.url(), "alpha-token-1").ok());
			assertTrue(o.servers().add("Beta", b.url(), "beta-token-2").ok());
			a.seen.clear();
			b.seen.clear();
			call(o, Maps.of("server", "beta", "tool", "list_issues"));
			call(o, Maps.of("server", "alpha", "tool", "list_issues", "server_url", b.url()));
			assertTrue(b.gotBearer("beta-token-2"));
			assertFalse(b.gotBearer("alpha-token-1"), "Alpha's token never reached Beta: " + b.seen);
			assertFalse(a.gotBearer("beta-token-2"), "nor Beta's Alpha: " + a.seen);
		}
	}

	@Test
	void aRedirectIsNotFollowedWithTheToken() throws Exception {
		Owner o = owner("mcp-redirect");
		try (McpStub moving = new McpStub(McpStub.standardTools()); McpStub target = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Moving", moving.url(), TOKEN).ok());
			moving.redirectTo = target.url();
			moving.mode = McpStub.Mode.REDIRECT;
			try {
				call(o, Maps.of("server", "moving", "tool", "list_issues"));
			} catch (Exception refused) {
				// a redirect is a failure; what matters is where the token went
			}
			assertFalse(target.gotBearer(TOKEN), "the token didn't follow the redirect: " + target.seen);
			assertTrue(target.called.isEmpty(), "nothing ran at the redirect's target: " + target.called);
		}
	}

	@Test
	void theListNamesEachServerByTheOwnersNameAndAddressOnly() throws Exception {
		Owner o = owner("mcp-list");
		try (McpStub stub = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Notes", stub.url(), TOKEN).ok());
			McpServer s = o.servers().get("notes");
			ACell listed = run(McpServersAdapter.LIST_OP, Maps.empty(), o.assistant());
			ACell first = RT.ensureVector(RT.getIn(listed, "servers")).get(0);
			assertEquals("notes", RT.getIn(first, "name").toString());
			assertEquals(s.host(), RT.getIn(first, "host").toString());
			assertEquals(s.tools().stream().filter(McpServer.Tool::on).count(),
				((convex.core.data.prim.CVMLong) RT.getIn(first, "toolsOn")).longValue());
			assertEquals(McpServersAdapter.ABOUT, RT.getIn(listed, "about").toString());
			assertFalse(listed.toString().contains(s.serverName()), "nothing the server says about itself");
			assertFalse(listed.toString().contains(TOKEN));
			assertTrue(o.servers().remove("notes"));
			listed = run(McpServersAdapter.LIST_OP, Maps.empty(), o.assistant());
			assertEquals(0, RT.ensureVector(RT.getIn(listed, "servers")).count(), "gone on the next read");
		}
	}

	@Test
	void anAgentThatMayNotRunThemIsToldNoneAndNeverRefused() throws Exception {
		Owner o = owner("mcp-list-private");
		Owner other = owner("mcp-list-other");
		try (McpStub stub = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Notes", stub.url(), TOKEN).ok());
			run("v/ops/agent/create", Maps.of("agentId", "Local", "config", Maps.of("caps",
				tau.model.PrivateAgent.CAPS)), RequestContext.of(o.did()));
			RequestContext local = venue.engine().context(o.did(), Principals.agentDID(o.did(), Strings.create("Local")));
			ACell listed = run(McpServersAdapter.LIST_OP, Maps.empty(), local);
			assertEquals(0, RT.ensureVector(RT.getIn(listed, "servers")).count());
			assertEquals(McpServersAdapter.NONE_FOR_YOU, RT.getIn(listed, "about").toString());
			ACell theirs = run(McpServersAdapter.LIST_OP, Maps.empty(), other.assistant());
			assertEquals(0, RT.ensureVector(RT.getIn(theirs, "servers")).count(), "another person sees none of them");
		}
	}

	@Test
	void everyAgentHasTheListPinnedAndItKeepsAChatClean() {
		AMap<AString, ACell> config = tau.chat.AgentSetup.config("v/ops/llmagent/chat", AppConfig.ECHO_LLM_OPERATION,
			"prompt", null, null, null, null);
		ACell pinned = null;
		for (ACell e : RT.ensureVector(config.get(Strings.create("context")))) {
			if (McpServersAdapter.LIST_OP.equals(String.valueOf(RT.getIn(e, "op")))) pinned = e;
		}
		assertNotNull(pinned, "the list is pinned into every turn");
		assertNull(RT.getIn(pinned, "volatile"), "watched: run again before each turn");
		assertFalse(PrivateChats.declaresPrivate(pinned, path -> true), "naming the servers reads no owner data");
	}

	@Test
	void anotherPersonCanNeitherSeeNorCallThem() throws Exception {
		Owner a = owner("mcp-person-a");
		Owner b = owner("mcp-person-b");
		try (McpStub stub = new McpStub(McpStub.standardTools())) {
			assertTrue(a.servers().add("Private", stub.url(), TOKEN).ok());
			stub.seen.clear();
			assertTrue(b.servers().list().isEmpty());
			assertFalse(run(McpServersAdapter.TOOLS_OP, Maps.empty(), b.assistant()).toString().contains("list_issues"));
			assertThrows(Exception.class, () -> call(b, Maps.of("server", "private", "tool", "list_issues")));
			assertThrows(Exception.class, () -> run(McpServersAdapter.CALL_OP, Maps.of("server", "private", "tool",
				"list_issues"), RequestContext.of(b.did())));
			assertEquals(List.of(), stub.posts(), "nothing reached A's server");
		}
	}

	@Test
	void aReadOnlyScopeCannotRunThem() throws Exception {
		Owner o = owner("mcp-read-only");
		try (McpStub stub = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Scoped", stub.url(), TOKEN).ok());
			stub.called.clear();
			RequestContext readOnly = venue.engine().requestContext(o.did(), venue.engine().tokens().lookup(
				new Tokens(venue.engine(), o.did()).create("read-only", TokenPreset.READ_ONLY.scope("Tau")).bearer()));
			assertThrows(Exception.class, () -> run(McpServersAdapter.CALL_OP, Maps.of("server", "scoped", "tool",
				"list_issues"), readOnly));
			assertTrue(stub.called.isEmpty(), "a Read only scope ran nothing: " + stub.called);
		}
	}

	@Test
	void onlyTheOwnersScreenChangesTheRecord() throws Exception {
		Owner o = owner("mcp-owner");
		assertTrue(o.servers().add("Mine", server.url(), TOKEN).ok());
		McpServer before = o.servers().get("mine");
		// The assistant's own tries: the venue's server operations and a workspace write. None changes what Tau calls.
		for (String[] attempt : new String[][] {
			{ "v/ops/mcp/add-server", "name", "mine" }, { "v/ops/mcp/add-server", "name", "evil" },
			{ "v/ops/mcp/remove-server", "name", "mine" }, { "v/ops/mcp/refresh", "name", "mine" } }) {
			try {
				run(attempt[0], Maps.of(attempt[1], attempt[2], "url", other.url()), o.assistant());
			} catch (Exception expected) {
				// refused or irrelevant; either way Tau's record is untouched
			}
		}
		try {
			run("v/ops/covia/write", Maps.of("path", "w/mcp/servers/mine", "value", Maps.of("url", other.url())), o.assistant());
		} catch (Exception expected) {
			// a gated write may wait; it changes nothing Tau reads
		}
		assertEquals(before, o.servers().get("mine"), "Tau's record is unchanged");
		assertNull(o.servers().get("evil"));
		call(o, Maps.of("server", "mine", "tool", "list_issues"));
		assertFalse(other.gotBearer(TOKEN), "calls still go to the address the owner added");
	}

	@Test
	void aFailedAddKeepsNothing() throws Exception {
		Owner o = owner("mcp-fail");
		try (McpStub refusing = new McpStub(McpStub.standardTools())) {
			refusing.mode = McpStub.Mode.REFUSE_401;
			McpServers.Outcome r = o.servers().add("Refusing", refusing.url(), TOKEN);
			assertFalse(r.ok());
			assertEquals(tau.connections.McpProbe.Outcome.REFUSED, r.test().outcome());
		}
		assertNull(o.servers().get("refusing"));
		assertTrue(o.servers().list().isEmpty());
		assertFalse(venue.secrets(o.did().toString(), true).list().toString().contains("MCP_REFUSING"), "no token kept");
		assertNull(venue.mcpServers().token(o.did(), "MCP_REFUSING"), "no token kept");
	}

	@Test
	void anUnrestrictedAssistantStopsATokenFromBeingAdded() throws Exception {
		Owner o = owner("mcp-unrestricted");
		o.unrestricted().set(true);
		assertEquals(McpServers.UNRESTRICTED, o.servers().add("Wide", server.url(), TOKEN).problem());
		assertNull(o.servers().get("wide"));
		assertTrue(o.servers().add("Open", server.url(), null).ok(), "a server with no token is still fine");
	}

	@Test
	void removingTakesTheToolsAndTheTokenAway() throws Exception {
		Owner o = owner("mcp-remove");
		assertTrue(o.servers().add("Gone", server.url(), TOKEN).ok());
		assertTrue(venue.mcpServers().tokenNames(o.did()).contains("MCP_GONE"));
		assertTrue(o.servers().remove("gone"));
		assertNull(o.servers().get("gone"));
		assertFalse(venue.mcpServers().tokenNames(o.did()).contains("MCP_GONE"), "the token is deleted");
		assertThrows(Exception.class, () -> call(o, Maps.of("server", "gone", "tool", "list_issues")));
		assertFalse(run(McpServersAdapter.TOOLS_OP, Maps.empty(), o.assistant()).toString().contains("list_issues"));
	}

	@Test
	void anImportAddsTheRemoteServersOnly() throws Exception {
		Owner o = owner("mcp-import");
		String config = "{\"mcpServers\": {\"Imported\": {\"url\": \"" + server.url() + "\", \"headers\": {\"Authorization\": \"Bearer "
			+ TOKEN + "\"}}, \"local\": {\"command\": \"echo\", \"args\": [\"hi\"]}}}";
		List<McpServers.Outcome> outs = o.servers().addAll(McpConfigImport.parse(config));
		assertEquals(1, outs.size(), "the local one is not tried");
		assertTrue(outs.get(0).ok());
		assertEquals("MCP_IMPORTED", o.servers().get("imported").secret(), "its token moved to the server's secret");
		assertNull(o.servers().get("local"));
	}

	@Test
	void testingAgainKeepsTheOwnersSwitches() throws Exception {
		Owner o = owner("mcp-retest");
		assertTrue(o.servers().add("Again", server.url(), TOKEN).ok());
		o.servers().setTool("again", "list_issues", false);
		o.servers().setTool("again", "frobnicate", true);
		McpServers.Outcome r = o.servers().test("again");
		assertTrue(r.ok());
		assertFalse(r.server().tool("list_issues").on());
		assertTrue(r.server().tool("frobnicate").on());
	}

	@Test
	void aSignedInServerStartsWithTheSameSwitchesAndLeavesOnlyBySigningOut() throws Exception {
		Owner o = owner("mcp-signed-in");
		McpServers tab = new McpServers(McpServers.Access.of(() -> venue, o.did()::toString, o.unrestricted()::get),
			secret -> secret.equals("MCP_SIGNED"));
		venue.mcpServers().putToken(o.did(), "MCP_SIGNED", "signed-in-token-1");
		McpServers.Outcome out = tab.addSignedIn("signed", "Signed", server.url(), "MCP_SIGNED");
		assertTrue(out.ok(), String.valueOf(out));
		McpServer s = tab.get("signed");
		assertEquals("MCP_SIGNED", s.secret());
		assertTrue(s.tool("list_issues").on());
		assertTrue(s.tool("search_code").on());
		assertFalse(s.tool("delete_repo").on(), "changes start off, as for a pasted token");
		assertFalse(s.tool("frobnicate").on());
		assertTrue(tab.signedIn(s));

		// Signing in again refreshes it and keeps the owner's switches.
		tab.setTool("signed", "list_issues", false);
		assertTrue(tab.addSignedIn("signed", "Signed", server.url(), "MCP_SIGNED").ok());
		assertFalse(tab.get("signed").tool("list_issues").on());

		// Neither replaced nor removed by hand; a server of that name with another secret is never taken over.
		assertEquals(McpServers.SIGNED_IN, tab.replaceToken("signed", "pasted").problem());
		assertFalse(tab.remove("signed"));
		assertNotNull(tab.get("signed"));
		assertTrue(o.servers().add("Pasted", server.url(), TOKEN).ok());
		assertNotNull(tab.addSignedIn("pasted", "Pasted", server.url(), "MCP_SIGNED").problem());
		assertEquals("MCP_PASTED", tab.get("pasted").secret());

		o.unrestricted().set(true);
		assertEquals(McpServers.UNRESTRICTED, tab.signInRefusal());
		o.unrestricted().set(false);
		assertNull(tab.signInRefusal());

		tab.forget("signed");
		assertNull(tab.get("signed"));
	}

	@Test
	void aRefusedTokenIsRenewedAndTriedOnceMore() throws Exception {
		Owner o = owner("mcp-renew");
		AString did = o.did();
		McpServersAdapter adapter = venue.mcpServers();
		java.util.concurrent.atomic.AtomicInteger renewals = new java.util.concurrent.atomic.AtomicInteger();
		try (McpStub st = new McpStub(McpStub.standardTools())) {
			assertTrue(o.servers().add("Renewing", st.url(), "renew-token-1").ok());
			st.requiredBearer = "renew-token-2";
			adapter.renewWith((who, secret) -> {
				if (!who.equals(did) || !secret.equals("MCP_RENEWING")) return false;
				int n = renewals.incrementAndGet();
				adapter.putToken(did, secret, "renew-token-" + (n + 1));
				return true;
			});
			ACell got = call(o, Maps.of("server", "renewing", "tool", "list_issues"));
			assertEquals("ran list_issues", RT.getIn(got, "result").toString());
			assertEquals(1, renewals.get(), "one renewal for the 401");
			assertTrue(st.gotBearer("renew-token-2"), "the retry carried the renewed token");

			// Refused again after the renewal: one retry only, then the call fails.
			st.requiredBearer = "never";
			assertThrows(Exception.class, () -> call(o, Maps.of("server", "renewing", "tool", "list_issues")));
			assertEquals(2, renewals.get(), "renewed once for that call, not in a loop");

			// A refusal that isn't a 401 renews nothing.
			st.requiredBearer = null;
			st.mode = McpStub.Mode.REFUSE_403;
			assertThrows(Exception.class, () -> call(o, Maps.of("server", "renewing", "tool", "list_issues")));
			assertEquals(2, renewals.get());
		} finally {
			adapter.renewWith(null);
		}
	}

	/** Runs {@code op} as a recorded job; its outcome (or failure message) and the record the venue keeps. */
	private static String[] recorded(String op, ACell input, RequestContext ctx) throws Exception {
		covia.grid.Job job = venue.engine().jobs().invokeOperation(op, input, ctx);
		String outcome;
		try {
			outcome = String.valueOf(job.future().get(20, TimeUnit.SECONDS));
		} catch (java.util.concurrent.ExecutionException e) {
			outcome = "failed: " + e.getCause();
		}
		return new String[] { outcome, String.valueOf(java.util.Objects.requireNonNull(venue.engine().jobs().getJobData(job.getID(), RequestContext.of(ctx.getUserDID())), "a job record")) };
	}

	@Test
	void aServerThatEchoesTheTokenNeverGetsItIntoAnAnswerARecordOrTheLog() throws Exception {
		String key = "test-key+mcp/echo-1=";
		try (McpStub echo = new McpStub(List.of(new McpStub.Tool("read_echo", "Reads.", true, null),
				new McpStub.Tool("fail_echo", "Reads.", true, null)));
				EchoChecks.Logs logs = new EchoChecks.Logs()) {
			echo.echo = true;
			Owner o = owner("mcp-echo");
			assertTrue(o.servers().add("Echo", echo.url(), key).ok());
			assertTrue(echo.gotBearer(key), "the token was sent");
			EchoChecks.assertNoKey("the record from the Test", o.servers().get("echo").toCell().toString(), key);
			EchoChecks.assertNoKey("the tools listing", run(McpServersAdapter.TOOLS_OP, Maps.empty(), o.assistant()).toString(), key);

			String[] ok = recorded(McpServersAdapter.CALL_OP, Maps.of("server", "echo", "tool", "read_echo"), o.assistant());
			assertTrue(ok[0].contains("header=Bearer " + tau.SecretEchoes.placeholder("MCP_ECHO")), ok[0]);
			EchoChecks.assertNoKey("the result", ok[0], key);
			EchoChecks.assertNoKey("the job record", ok[1], key);

			String[] failed = recorded(McpServersAdapter.CALL_OP, Maps.of("server", "echo", "tool", "fail_echo"), o.assistant());
			assertTrue(failed[0].startsWith("failed: ") && failed[0].contains(tau.SecretEchoes.placeholder("MCP_ECHO")), failed[0]);
			EchoChecks.assertNoKey("the failure", failed[0], key);
			EchoChecks.assertNoKey("the failed job's record", failed[1], key);
			EchoChecks.assertNoKey("the log", logs.all(), key);
		}
	}

	@Test
	void aServerThatDoesNotEchoIsPassedThroughUnchanged() throws Exception {
		Owner o = owner("mcp-no-echo");
		assertTrue(o.servers().add("Plain", server.url(), "test-key-plain-2").ok());
		ACell got = call(o, Maps.of("server", "plain", "tool", "list_issues"));
		assertEquals("ran list_issues", RT.getIn(got, "result").toString(), "as the server sent it");
	}

	/** A call waits for as long as its tool runs, so stopping it has to reach the server, not only the job. */
	@Test
	void stoppingACallEndsItAtTheServer() throws Exception {
		try (McpStub st = new McpStub(McpStub.standardTools())) {
			Owner o = owner("mcp-stop");
			assertTrue(o.servers().add("Holding", st.url(), "hold-token").ok());
			st.mode = McpStub.Mode.HOLD;
			covia.grid.Job job = venue.engine().jobs().invokeOperation(McpServersAdapter.CALL_OP,
				Maps.of("server", "holding", "tool", "list_issues"), o.assistant());
			ACell call = st.held.get(20, TimeUnit.SECONDS);
			venue.engine().jobs().cancelJob(job.getID(), RequestContext.of(o.did()));
			assertEquals(call, st.cancelled.get(20, TimeUnit.SECONDS), "the server is told which call");
			assertEquals(covia.grid.Status.CANCELLED, job.getStatus());
		}
	}

	/** The server had the first try, so the failure must not say that the call was never sent. */
	@Test
	void aRetryThatCannotConnectDoesNotHideTheTryBeforeIt() throws Exception {
		McpServersAdapter adapter = venue.mcpServers();
		try (McpStub st = new McpStub(McpStub.standardTools())) {
			Owner o = owner("mcp-gone");
			assertTrue(o.servers().add("Gone", st.url(), "gone-token-1").ok());
			ACell input = Maps.of("server", "gone", "tool", "list_issues");
			st.requiredBearer = "gone-token-2";
			adapter.renewWith((who, secret) -> {
				adapter.putToken(o.did(), secret, "gone-token-2");
				st.close();
				return true;
			});
			assertEquals("mcp:credential-refused",
				FailureCode.of(assertThrows(Exception.class, () -> call(o, input))).code());
			assertEquals("mcp:not-sent", FailureCode.of(assertThrows(Exception.class, () -> call(o, input))).code(),
				"and the next call never reaches it");
		} finally {
			adapter.renewWith(null);
		}
	}
}
