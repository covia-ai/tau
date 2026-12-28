package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import convex.auth.ucan.UCAN;
import convex.core.crypto.AKeyPair;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.adapter.LangChainAdapter;
import covia.api.Fields;
import covia.exception.CapabilityDeniedException;
import covia.exception.RuleRefusedException;
import tau.Departures.Kind;
import tau.Departures.Where;
import tau.model.PrivateAgent;

/**
 * Which operations send something off this computer, and where: each kind,
 * a local model versus a provider's, hosts read without paths, query strings
 * or users, an unreadable address shown as unknown, and the export's fields
 * derived, never the record's input.
 */
@org.junit.jupiter.api.parallel.ResourceLock(value = "tau.model.PrivateAgent.ollamaUrl", mode = org.junit.jupiter.api.parallel.ResourceAccessMode.READ)
class DeparturesTest {

	private static final Departures.Lookup SERVERS = new Departures.Lookup() {
		@Override
		public String toolServerUrl(boolean venue, String name) {
			return "docs".equals(name) ? "https://mcp.docs.example.com/sse?key=s/DOCS_KEY" : null;
		}

		@Override
		public String toolOperation(String toolName) {
			return "http_get".equals(toolName) ? "v/ops/http/get" : null;
		}

		@Override
		public String tauServerHost(String name) {
			return "notion".equals(name) ? "mcp.notion.com" : null;
		}
	};

	@Test
	void aPeerRequestRecordsOnlyTheDestinationNode() {
		var did = UCAN.toDIDKey(AKeyPair.generate().getAccountKey());
		var input = Maps.of("did", did, "agentId", "private", "text", "secret");
		assertEquals(new Where(Kind.REMOTE_AGENT, did.toString()), Departures.classify("v/ops/p2p/send", input, SERVERS));
		assertEquals(new Where(Kind.VENUE, did.toString()), Departures.classify("v/ops/p2p/connect", input, SERVERS));
		assertNull(Departures.classify("v/ops/p2p/peers", Maps.empty(), SERVERS));
		assertEquals(Departures.UNKNOWN, Departures.classify("v/ops/p2p/send", Maps.of("did", "bad"), SERVERS).destination());
	}

	@Test
	void eachKindIsClassified() {
		assertEquals(new Where(Kind.WEB, "api.example.com"),
			Departures.classify("v/ops/http/post", Maps.of("url", "https://api.example.com/v1/items?token=abc"), SERVERS));
		assertEquals(new Where(Kind.TOOL_SERVER, "tools.example.org"),
			Departures.classify("v/ops/mcp/tools-call", Maps.of("server", "https://tools.example.org/mcp"), SERVERS));
		assertEquals(new Where(Kind.TOOL_SERVER, "mcp.docs.example.com"),
			Departures.classify("o/mcp/docs/search", Maps.of("q", "x"), SERVERS));
		assertEquals(new Where(Kind.TOOL_SERVER, "mcp.docs.example.com"),
			Departures.classify("v/ops/mcp/docs/search", Maps.empty(), SERVERS));
		assertEquals(new Where(Kind.TOOL_SERVER, "notion · mcp.notion.com"),
			Departures.classify("v/ops/mcp-servers/call", Maps.of("server", "notion", "tool", "notion-search"), SERVERS),
			"one of the owner's servers in Tau: its name and its host");
		assertEquals(new Where(Kind.TOOL_SERVER, "gone"),
			Departures.classify("v/ops/mcp-servers/call", Maps.of("server", "gone"), SERVERS), "removed since: its name");
		assertNull(Departures.classify("v/ops/mcp-servers/list", Maps.empty(), SERVERS), "listing them sends nothing");
		assertEquals(new Where(Kind.CLAUDE_CODE, Departures.CLAUDE_CODE),
			Departures.classify("v/ops/claudecode/run", Maps.of("project", "tau"), SERVERS));
		assertEquals(Kind.REMOTE_AGENT, Departures.classify("v/ops/a2a/send", Maps.of("url", "https://agent.example.net/a2a"),
			SERVERS).kind());
		assertEquals(new Where(Kind.REMOTE_AGENT, "agents.example.org"), Departures.classify("v/ops/a2a/send",
			Maps.of("agent", Maps.of("agent", Maps.of("adapter", "a2a", "endpoint", "https://agents.example.org/a2a/rpc")),
				"message", Maps.of("parts", convex.core.data.Vectors.empty())), SERVERS),
			"a linked agent's turn carries its definition: the endpoint is where it went");
		assertEquals(new Where(Kind.REMOTE_AGENT, "agents.example.org"), Departures.classify("v/ops/a2a/send",
			Maps.of("agent", Maps.of("endpoint", "https://agents.example.org/a2a/rpc")), SERVERS));
		assertEquals(new Where(Kind.VENUE, "venue.example.com"),
			Departures.classify("v/ops/grid/run", Maps.of("venue", "did:web:venue.example.com"), SERVERS));
		assertEquals(new Where(Kind.MESSAGING, "Telegram"), Departures.classify("v/ops/telegram/send", Maps.empty(), SERVERS));
		assertEquals(Kind.MODEL, Departures.classify("v/ops/langchain/openai", Maps.of("model", "gpt-5.4-mini"), SERVERS).kind());
		assertEquals(new Where(Kind.MODEL, Departures.UNKNOWN), Departures.classify("v/ops/speech/transcribe", Maps.empty(), SERVERS),
			"the speech engine may be a provider's, so it is shown");
		assertEquals(new Where(Kind.WEB, "feed.example.com"),
			Departures.classify("v/ops/websocket/connect", Maps.of("name", "feed", "url", "wss://feed.example.com/live?key=abc"), SERVERS));
		assertEquals(new Where(Kind.WEB, Departures.UNKNOWN),
			Departures.classify("v/ops/websocket/send", Maps.of("name", "bank-example-com", "message", "x"), SERVERS),
			"a socket's name is the agent's word, not where the message went");
		for (String op : List.of("receive", "list", "close")) {
			assertNull(Departures.classify("v/ops/websocket/" + op, Maps.of("name", "feed"), SERVERS), op);
		}
	}

	@Test
	void tausLookForANewVersionIsListed() {
		for (String op : List.of(UpdateCheck.OP, "v/ops/brightside/check-update", "brightside:check-update")) {
			assertEquals(new Where(Kind.WEB, "api.github.com"), Departures.classify(op, Maps.empty(), SERVERS), op);
		}
	}

	@Test
	void whatStaysHereIsNotListed() {
		for (String op : List.of("v/ops/covia/read", "v/ops/covia/write", "v/ops/file/write", "v/ops/memory",
			"v/ops/hitl/request", "v/ops/agent/chat", "v/ops/mcp/remove-server", "v/ops/claudecode/projects",
			"v/ops/langchain/models", "v/ops/tau/context")) {
			assertNull(Departures.classify(op, Maps.empty(), SERVERS), op);
		}
		assertNull(Departures.classify("v/ops/http/get", Maps.of("url", "http://127.0.0.1:9/"), SERVERS),
			"the address policy refuses this computer, so nothing left");
		assertNull(Departures.classify("v/ops/mcp/tools-call", Maps.of("server", "http://localhost:3000/mcp"), SERVERS),
			"a tool server on this computer");
		assertNull(Departures.classify(null, Maps.empty(), SERVERS));
	}

	@Test
	void localModelsStayAndProvidersAreNamed() {
		Assumptions.assumeTrue(PrivateAgent.loopback(PrivateAgent.ollamaUrl()), "Ollama is set to another computer here");
		assertNull(Departures.model("v/models/ollama/qwen3:8b", null, null));
		assertNull(Departures.model("v/ops/langchain/ollama", "llama3.2", null));
		assertNull(Departures.model("v/test/ops/llm", null, null), "the offline test model");
		Where away = Departures.model("v/ops/langchain/ollama", "llama3.2", "http://gpu-box.lan:11434");
		assertEquals(Kind.MODEL, away.kind());
		assertTrue(away.destination().contains("gpu-box.lan"));
		Where claude = Departures.model("v/models/anthropic/claude-opus-5-5", null, null);
		assertEquals(Kind.MODEL, claude.kind());
		assertTrue(claude.destination().startsWith("Anthropic"), claude.destination());
		Where routed = Departures.model("v/ops/langchain/openrouter", "openrouter/auto", null);
		assertTrue(routed.destination().startsWith("OpenRouter"), routed.destination());
		assertEquals(new Where(Kind.MODEL, Departures.UNKNOWN), Departures.model("v/ops/somewhere/llm", null, null));
		assertEquals(new Where(Kind.MODEL, Departures.UNKNOWN), Departures.model(null, null, null));
	}

	@Test
	void hostsAreReadWithoutQueryStringsOrUsersAndUnknownIsShown() {
		assertEquals("example.com", Departures.classify("v/ops/http/get",
			Maps.of("url", "https://me:hunter2@example.com:8443/p/a?q=find&key=s/OPENAI_API_KEY#top"), SERVERS).destination());
		assertEquals(Departures.UNKNOWN, Departures.classify("v/ops/http/get", Maps.of("url", "not a url"), SERVERS).destination());
		assertEquals(Departures.UNKNOWN, Departures.classify("v/ops/http/get", Maps.empty(), SERVERS).destination());
		assertEquals(Departures.UNKNOWN, Departures.classify("o/mcp/elsewhere/t", Maps.empty(), SERVERS).destination());
		assertEquals(Departures.UNKNOWN, Departures.classify("v/ops/a2a/send", Maps.empty(), SERVERS).destination());
	}

	@Test
	void theExportCarriesDerivedFieldsOnly() {
		Where where = Departures.classify("v/ops/http/get", Maps.of("url", "https://api.example.com/x?key=s/SECRET",
			"headers", Maps.of("Authorization", "Bearer s/SECRET")), SERVERS);
		Departures.Step step = new Departures.Step(1_796_000_000_000L, "scout", where.kind(), where.destination(),
			"v/ops/http/get", "0x01");
		String json = step.json();
		assertTrue(json.contains("\"destination\":\"api.example.com\""), json);
		for (String leak : List.of("?", "s/SECRET", "Authorization", "Bearer", "headers", "/x")) {
			assertFalse(json.contains(leak), leak + " in " + json);
		}
	}

	@Test
	void aModelCallWithNoKeySentNothing() {
		assertTrue(Departures.hadNoKey(failed(LangChainAdapter.NOT_SENT, Maps.of(Fields.REASON, LangChainAdapter.REASON_NO_KEY), "x")));
		assertFalse(Departures.hadNoKey(failed(LangChainAdapter.NOT_SENT, Maps.of(Fields.PROVIDER, "openai"), "x")),
			"a provider out of reach was tried, so it is listed");
		assertFalse(Departures.hadNoKey(failed(LangChainAdapter.PROVIDER_ERROR, Maps.of(Fields.REASON, LangChainAdapter.REASON_KEY_REFUSED),
			"API key not found for provider 'x'")), "the code decides, whatever the words quote");
		// Records from before Covia gave the reason
		assertTrue(Departures.hadNoKey(failed(null, null, "API key not found for provider 'anthropic' at s/ANTHROPIC_API_KEY")));
		assertTrue(Departures.hadNoKey(failed(null, null,
			"Transition failed: API key not found for provider 'openai' at s/OPENAI_API_KEY")));
		assertFalse(Departures.hadNoKey(failed(null, null,
			"Model provider openai refused the key (HTTP 401: API key not found for provider 'x')")));
		assertFalse(Departures.hadNoKey(Maps.empty()));
	}

	@Test
	void aRefusedJobIsToldByItsCodeAndAnOlderOneByItsWords() {
		assertTrue(Departures.refused(failed(CapabilityDeniedException.CODE, null, "x")));
		assertTrue(Departures.refused(failed(RuleRefusedException.CODE, null, "x")));
		assertFalse(Departures.refused(failed("http:other", null, "the server said: " + Departures.DENIED)));
		assertTrue(Departures.refused(failed(null, null, Departures.DENIED + ": requires outbound/http/get")));
		assertFalse(Departures.refused(failed(null, null, "HTTP 404")));
	}

	/** A failed job's record, with the code and facts when it has them. */
	private static ACell failed(String code, AMap<AString, ACell> info, String error) {
		AMap<AString, ACell> record = Maps.of(Fields.STATUS, "FAILED", Fields.ERROR, error);
		if (code != null) record = record.assoc(Fields.ERROR_CODE, Strings.create(code));
		return (info == null) ? record : record.assoc(Fields.INFO, info);
	}
}
