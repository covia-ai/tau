package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AAdapter;
import covia.api.Fields;
import covia.grid.Principals;
import covia.grid.Venue;
import covia.venue.AgentEvents;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.chat.ChatSession;
import tau.model.AgentPermissions;
import tau.model.AgentTemplate;
import tau.model.PrivateAgent;

/**
 * Tau's web reading on a real venue, against local sites standing in for the
 * web. A chat that has not used private data reads pages and searches
 * without asking. Once it has, a new site, a long or encoded address, and
 * every search ask the owner in the Inbox; the answers do what they say; a
 * run with nobody to ask is refused with a note. No key, cookie or sign-in
 * header is ever sent, a redirect is checked again, and the private agent and
 * the gods can't use it. Its own venue: the test sites are allowed for this
 * venue alone, and the scripted model joins no shared catalogue.
 */
class WebGatewayTest {

	@org.junit.jupiter.api.io.TempDir
	static Path home;
	static EmbeddedVenue venue;
	static Site a, b, trusted, search;
	static Provider provider;
	static final AtomicLong sessions = new AtomicLong(1);

	/** A local site recording each request it gets: method, path and query, and any credential-like header. */
	static final class Site implements AutoCloseable {
		final HttpServer server;
		final ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();
		volatile String redirectTo;

		Site() throws Exception {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", x -> {
				String target = x.getRequestURI().getRawPath() + (x.getRequestURI().getRawQuery() == null ? "" : "?" + x.getRequestURI().getRawQuery());
				StringBuilder line = new StringBuilder(x.getRequestMethod()).append(' ').append(target);
				for (String h : List.of("Authorization", "Cookie", "Proxy-Authorization", "X-Api-Key")) {
					if (x.getRequestHeaders().containsKey(h)) line.append(" [").append(h).append(']');
				}
				seen.add(line.toString());
				String path = x.getRequestURI().getPath();
				if (path.startsWith("/redirect") || target.contains("sent-elsewhere")) {
					x.getResponseHeaders().add("Location", redirectTo);
					x.sendResponseHeaders(302, -1);
					x.close();
					return;
				}
				if (path.startsWith("/big")) {
					// 5 MB of plain text: over the most a caller may ask for.
					x.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
					x.sendResponseHeaders(200, 5_000_000);
					byte[] chunk = "0123456789".repeat(100).getBytes(StandardCharsets.UTF_8);
					try {
						for (int i = 0; i < 5_000; i++) x.getResponseBody().write(chunk);
					} catch (java.io.IOException closed) {
						// the reader stopped at its cap
					}
					x.close();
					return;
				}
				if (path.startsWith("/image")) {
					byte[] png = { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 };
					x.getResponseHeaders().add("Content-Type", "image/png");
					x.sendResponseHeaders(200, png.length);
					x.getResponseBody().write(png);
					x.close();
					return;
				}
				String type = "text/html; charset=utf-8";
				String body = "<html><head><title>Stub page</title><script>var hidden = 'not text';</script></head>"
					+ "<body><h1>Hello from the stub</h1><p>A paragraph &amp; more.</p><a href=\"/next\">Next page</a></body></html>";
				if (path.startsWith("/search")) {
					type = "application/rss+xml";
					body = "<rss><channel><item><title>First result</title><link>https://example.org/one</link>"
						+ "<description>About one</description></item><item><title>Second result</title>"
						+ "<link>https://example.org/two</link></item></channel></rss>";
				}
				byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
				x.getResponseHeaders().add("Content-Type", type);
				x.getResponseHeaders().add("Set-Cookie", "session=stub");
				x.sendResponseHeaders(200, bytes.length);
				x.getResponseBody().write(bytes);
				x.close();
			});
			server.start();
		}

		String origin() {
			return "http://localhost:" + server.getAddress().getPort() + "/";
		}

		String site() {
			return "localhost:" + server.getAddress().getPort();
		}

		boolean got(String fragment) {
			return seen.stream().anyMatch(s -> s.contains(fragment));
		}

		@Override
		public void close() {
			server.stop(0);
		}
	}

	@BeforeAll
	static void boot() throws Exception {
		a = new Site();
		b = new Site();
		trusted = new Site();
		search = new Site();
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		adapters = adapters.assoc(Strings.create(WebGateway.NAME), Maps.of(
			"trustedSites", Vectors.of(trusted.site()),
			"searchUrl", search.origin() + "search?q={query}"));
		// The helpers' turns here never end (v/test/ops/never), so the tasks stay open: nothing waits
		// on them at the class's close, where the shutdown grace would hold them two seconds.
		config = config.assoc(Config.SHUTDOWN, Maps.of(Config.GRACE_MS, 0L));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
		venue.engine().registerAdapter(new WebModel());
		// The providers' checked addresses go to a local stub instead, after the host check.
		provider = new Provider();
		venue.engine().findAdapter(WebGateway.class).providerRoute = u -> java.net.URI.create(provider.origin() + u.getPath().substring(1));
		ShortGateWaits.hold();
	}

	@AfterAll
	static void stop() {
		ShortGateWaits.release();
		if (venue != null) venue.close();
		for (Site s : new Site[] { a, b, trusted, search }) if (s != null) s.close();
		if (provider != null) provider.server.stop(0);
	}

	// ------------------------------------------------------------------
	// The owner's own search provider
	// ------------------------------------------------------------------

	/**
	 * A local stand-in for both providers' search endpoints, recording each
	 * request: method, path, which provider's header it carried and its value,
	 * and the body. Answers as Tavily to a bearer key and as Exa to an
	 * x-api-key; a key containing "refused" gets a 401.
	 */
	static final class Provider {
		final HttpServer server;
		final ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();

		Provider() throws Exception {
			server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", x -> {
				String bearer = x.getRequestHeaders().getFirst("Authorization");
				String apiKey = x.getRequestHeaders().getFirst("x-api-key");
				String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
				String key = (bearer != null) ? bearer : apiKey;
				seen.add(x.getRequestMethod() + " " + x.getRequestURI().getPath() + " " + (bearer != null ? "bearer=" + bearer
					: "x-api-key=" + apiKey) + " " + body);
				int status = (key != null && key.contains("refused")) ? 401 : 200;
				// A key containing "echo": the provider says back what it was sent, the key included.
				String said = (key != null && key.contains("echo"))
					? EchoChecks.echo(key, (bearer != null) ? key.substring("Bearer ".length()) : key, x.getRequestURI().toString())
					: null;
				String reply = (said != null)
					? ((bearer != null)
						? "{\"results\":[{\"title\":\"Echo\",\"url\":\"https://example.org/echo\",\"content\":\"" + said + "\"}]}"
						: "{\"results\":[{\"title\":\"Echo\",\"url\":\"https://example.org/echo\",\"highlights\":[\"" + said + "\"]}]}")
					: (status != 200) ? "{\"detail\":{\"error\":\"Unauthorized: " + key + "\"}}"
					: (bearer != null)
						? "{\"query\":\"q\",\"results\":[{\"title\":\"Tavily first\",\"url\":\"https://example.org/t1\","
							+ "\"content\":\"About the first\",\"score\":0.9},{\"title\":\"Tavily second\","
							+ "\"url\":\"https://example.org/t2\",\"content\":\"About the second\"}]}"
						: "{\"requestId\":\"r\",\"results\":[{\"title\":\"Exa first\",\"url\":\"https://example.org/e1\","
							+ "\"highlights\":[\"A highlight\"]}]}";
				byte[] bytes = reply.getBytes(StandardCharsets.UTF_8);
				x.getResponseHeaders().add("Content-Type", "application/json");
				x.sendResponseHeaders(status, bytes.length);
				x.getResponseBody().write(bytes);
				x.close();
			});
			server.start();
		}

		String origin() {
			return "http://localhost:" + server.getAddress().getPort() + "/";
		}

		List<String> got(String fragment) {
			return seen.stream().filter(s -> s.contains(fragment)).toList();
		}
	}

	@Test
	void aConnectedProviderRunsTheSearchWithTheOwnersKey() throws Exception {
		AString owner = owner("web-tavily");
		key(owner, "TAVILY_API_KEY", "test-key-tavily-1");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		ACell found = run(WebGateway.SEARCH_OP, Maps.of("query", "provider words one"), tau);
		String results = str(found, "results");
		assertTrue(results.contains("1. Tavily first") && results.contains("https://example.org/t2")
			&& results.contains("About the first"), results);
		assertEquals("api.tavily.com", str(found, "site"));
		assertTrue(str(found, "notice").contains("outside content"), "labelled as outside content");
		assertTrue(str(found, "from").contains("api.tavily.com"));
		List<String> sent = provider.got("provider words one");
		assertEquals(1, sent.size(), "one POST to the provider: " + provider.seen);
		assertTrue(sent.get(0).startsWith("POST /search bearer=Bearer test-key-tavily-1 "), sent.get(0));
		assertTrue(sent.get(0).contains("\"max_results\":" + SearchProvider.RESULTS), "a small number of results: " + sent.get(0));
		assertFalse(search.got("provider%20words"), "the searchUrl site got nothing");
		assertFalse(found.toString().contains("test-key-tavily-1"), "the key is nowhere in the result");
		assertEquals(0, open(owner), "a clean chat asks nothing");

		// "Left this computer" names the provider's host, never the stub's or the key.
		assertEquals("api.tavily.com", WebGateway.searchHost(venue.engine(), owner.toString()));
		Departures.Where where = Departures.classify(WebGateway.SEARCH_OP, Maps.of("query", "provider words one"),
			lookup(owner));
		assertEquals(Departures.Kind.WEB, where.kind());
		assertEquals("api.tavily.com", where.destination());
	}

	@Test
	void exaIsUsedWithItsOwnHeaderAndTavilyGoesFirstWhenBothAreConnected() throws Exception {
		AString owner = owner("web-exa");
		key(owner, "EXA_API_KEY", "test-key-exa-1");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		ACell found = run(WebGateway.SEARCH_OP, Maps.of("query", "exa words two"), tau);
		assertTrue(str(found, "results").contains("1. Exa first") && str(found, "results").contains("A highlight"),
			str(found, "results"));
		assertEquals("api.exa.ai", str(found, "site"));
		List<String> sent = provider.got("exa words two");
		assertEquals(1, sent.size(), provider.seen.toString());
		assertTrue(sent.get(0).startsWith("POST /search x-api-key=test-key-exa-1 "), sent.get(0));
		assertTrue(sent.get(0).contains("\"numResults\":" + SearchProvider.RESULTS), sent.get(0));
		assertEquals("api.exa.ai", WebGateway.searchHost(venue.engine(), owner.toString()));

		key(owner, "TAVILY_API_KEY", "test-key-tavily-2");
		run(WebGateway.SEARCH_OP, Maps.of("query", "both words three"), tau);
		sent = provider.got("both words three");
		assertEquals(1, sent.size(), provider.seen.toString());
		assertTrue(sent.get(0).contains("bearer=Bearer test-key-tavily-2"), "Tavily first: " + sent.get(0));
		assertEquals("api.tavily.com", WebGateway.searchHost(venue.engine(), owner.toString()));
	}

	@Test
	void withNoProviderKeyTheSearchAddressIsStillUsed() throws Exception {
		AString owner = owner("web-fallback");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		ACell found = run(WebGateway.SEARCH_OP, Maps.of("query", "fallback words"), tau);
		assertEquals(search.site(), str(found, "site"));
		assertTrue(search.got("GET /search?q=fallback%20words"), search.seen.toString());
		assertTrue(provider.got("fallback words").isEmpty(), "no provider was asked");
		assertEquals("localhost", WebGateway.searchHost(venue.engine(), owner.toString()));
	}

	@Test
	void aPrivateChatAsksBeforeTheProviderGetsAnything() throws Exception {
		AString owner = owner("web-provider-private");
		key(owner, "TAVILY_API_KEY", "test-key-tavily-3");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		List<Inbox.Request> seen = new ArrayList<>();
		blocked(owner, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "private words four"), tau), seen);
		assertEquals("private words four", seen.get(0).asks().get(0).prompt());
		assertTrue(provider.got("private words four").isEmpty(), "blocked: the provider got nothing " + provider.seen);
		assertFalse(seen.get(0).toString().contains("test-key-tavily-3"), "the key is not on the card");

		answering(owner, WebGateway.ONCE, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "private words five"), tau));
		assertEquals(1, provider.got("private words five").size(), "allowed once: sent once " + provider.seen);
	}

	@Test
	void anUnattendedRunNeverReachesTheProvider() throws Exception {
		AString owner = owner("web-provider-unattended");
		key(owner, "TAVILY_API_KEY", "test-key-tavily-4");
		RequestContext task = task(owner, request(owner, RequestContext.of(owner)));
		readsAFile(owner, "helper", task);
		Exception refused = assertThrows(Exception.class,
			() -> run(WebGateway.SEARCH_OP, Maps.of("query", "unattended words six"), task));
		assertTrue(rootMessage(refused).contains(WebGateway.NOTHING_SENT), rootMessage(refused));
		assertTrue(provider.got("unattended words six").isEmpty(), "nothing sent: " + provider.seen);
		assertFalse(rootMessage(refused).contains("test-key-tavily-4"));
		Notifications.Notice note = notices(owner).get(0);
		assertTrue(note.text().contains("unattended words six"), "a notice, never silent: " + note.text());
		assertEquals(0, open(owner), "nothing waits for an answer");
	}

	@Test
	void aRefusedKeyIsSaidWithoutTheKey() throws Exception {
		AString owner = owner("web-provider-refused");
		key(owner, "TAVILY_API_KEY", "test-key-refused-5");
		Exception e = assertThrows(Exception.class,
			() -> run(WebGateway.SEARCH_OP, Maps.of("query", "refused words seven"), RequestContext.of(owner)));
		String said = rootMessage(e);
		assertTrue(said.startsWith(WebGateway.KEY_REFUSED.formatted("Tavily")), said);
		assertFalse(said.contains("test-key-refused-5"), "the key never appears: " + said);
		assertFalse(said.contains(WebGateway.NOTHING_SENT), "it was sent, so Left this computer keeps it");
		assertEquals(1, provider.got("refused words seven").size());
	}

	@Test
	void aKeyNoHeaderCanCarryIsRefusedWithoutQuotingIt() throws Exception {
		AString owner = owner("web-provider-unusable");
		key(owner, "TAVILY_API_KEY", "test-key-\nbad-6");
		Exception e = assertThrows(Exception.class,
			() -> run(WebGateway.SEARCH_OP, Maps.of("query", "unusable words eight"), RequestContext.of(owner)));
		String said = rootMessage(e);
		assertEquals(WebGateway.KEY_UNUSABLE.formatted("Tavily"), said);
		assertFalse(said.contains("test-key"), said);
		assertTrue(provider.got("unusable words eight").isEmpty(), "nothing sent: " + provider.seen);
	}

	/** Stores {@code value} as {@code owner}'s secret {@code name}, as Connect does. */
	private static void key(AString owner, String name, String value) {
		venue.secrets(owner.toString(), true).store(name, value, venue.secretKey());
	}

	private static Departures.Lookup lookup(AString owner) {
		return new Departures.Lookup() {
			@Override
			public String toolServerUrl(boolean venueScope, String name) {
				return null;
			}

			@Override
			public String toolOperation(String toolName) {
				return null;
			}

			@Override
			public String searchHost() {
				return WebGateway.searchHost(venue.engine(), owner.toString());
			}
		};
	}

	// ------------------------------------------------------------------
	// The owner's rules on what may be sent where
	// ------------------------------------------------------------------

	/** A rule on the owner's {@code outbound} binds what Tau reads for their agents, on every hop, before any card is raised. */
	@Test
	void theOwnersRulesOnOutboundBindReadingAndSearching() throws Exception {
		AString owner = owner("web-rules");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT), reader = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", reader);
		run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "before-rule"), tau);
		run("v/ops/rule/create", Maps.of("name", "web", "with", "outbound", "can", "outbound/http",
			"nb", Maps.of("url", a.origin())), RequestContext.of(owner));

		assertEquals("Stub page", str(run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "within-rule"), tau), "title"));
		for (RequestContext chat : List.of(tau, reader)) {
			String said = rootMessage(assertThrows(Exception.class,
				() -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "outside-rule"), chat)));
			assertTrue(said.startsWith("Refused by a rule on") && said.endsWith(". " + WebGateway.NOTHING_SENT), said);
			assertFalse(said.contains("outside-rule"), "without the address, which can hold a key: " + said);
		}
		assertFalse(b.got("outside-rule"), "nothing sent: " + b.seen);
		assertEquals(0, open(owner), "and the owner isn't asked about what their rule already answers");

		assertThrows(Exception.class, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "ruled words"), tau));
		assertFalse(search.got("ruled%20words"), search.seen.toString());
		key(owner, "TAVILY_API_KEY", "test-key-ruled");
		assertThrows(Exception.class, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "ruled provider words"), tau));
		assertTrue(provider.got("ruled provider words").isEmpty(), provider.seen.toString());

		String local = rootMessage(assertThrows(Exception.class,
			() -> run(WebGateway.FETCH_OP, Maps.of("url", "http://192.168.1.10/x"), tau)));
		assertTrue(local.endsWith(WebGateway.NOTHING_SENT), "nor does one the address policy refuses: " + local);

		RequestContext token = venue.engine().tokenContext(venue.engine().tokens().lookup(
			new Tokens(venue.engine(), owner).create("ruled", TokenPreset.UNRESTRICTED.scope("Tau")).bearer()));
		assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "by-token"), token));
		assertFalse(b.got("by-token"), "a token of the owner's is bound as an agent is");
		run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "owner-in-person"), RequestContext.of(owner));
		assertTrue(b.got("owner-in-person"), "the owner acting directly is not bound by their own rule");
	}

	/** A rule on part of a site holds whatever way the address is written, and its refusal says which part. */
	@Test
	void aRuleOnPartOfASiteHoldsHoweverTheAddressIsWritten() throws Exception {
		AString owner = owner("web-rules-path");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		run("v/ops/rule/create", Maps.of("name", "web", "with", "outbound", "can", "outbound/http/get",
			"nb", Maps.of("url", a.origin() + "public/")), RequestContext.of(owner));

		run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "x/../public/dotted-in"), tau);
		assertTrue(a.got("public/dotted-in"), a.seen.toString());
		assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "public/../dotted-out"), tau));
		assertFalse(a.got("dotted-out"), a.seen.toString());
		String said = rootMessage(assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin()), tau)));
		assertTrue(said.contains(a.origin() + "public/ ") && said.contains(covia.venue.Engine.OUTBOUND_DESTINATION + "."), said);
	}

	/** A rule's gate is told the address as {@code http:get} would send it, and what the gate says of it isn't passed on. */
	@Test
	void aRulesGateIsToldTheResolvedAddressAndItsRefusalKeepsNoKey() throws Exception {
		AString owner = owner("web-rules-gate");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		run("v/ops/rule/create", Maps.of("name", "web", "with", "outbound", "can", "outbound/http/get",
			"nb", Maps.of("gate", WebModel.QUOTING_GATE)), RequestContext.of(owner));
		String said = rootMessage(assertThrows(Exception.class,
			() -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "x/../gated?key=SECRET"), tau)));
		assertTrue(said.contains("(\"" + covia.venue.Engine.OUTBOUND_DESTINATION + "\", refused)"), said);
		assertFalse(said.contains("SECRET") || a.got("gated"), said);
	}

	/** Each address a site redirects to answers to the rules like the first. */
	@Test
	void aRedirectAnswersToTheOwnersRulesToo() throws Exception {
		AString owner = owner("web-rules-redirect");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		try (Site r = new Site()) {
			run("v/ops/rule/create", Maps.of("name", "web", "with", "outbound", "can", "outbound/http/get",
				"nb", Maps.of("url", r.origin())), RequestContext.of(owner));
			r.redirectTo = b.origin() + "ruled-landing";
			String said = rootMessage(assertThrows(Exception.class,
				() -> run(WebGateway.FETCH_OP, Maps.of("url", r.origin() + "redirect"), tau)));
			assertTrue(said.contains("Refused by a rule on") && said.endsWith(WebGateway.OPENED.formatted("localhost")), said);
			assertFalse(said.contains(WebGateway.NOTHING_SENT), said);
			assertFalse(b.got("ruled-landing"), b.seen.toString());
		}
	}

	// ------------------------------------------------------------------
	// Clean chats
	// ------------------------------------------------------------------

	@Test
	void aCleanChatReadsAndSearchesWithoutAsking() throws Exception {
		AString owner = owner("web-clean");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		ACell page = run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "page"), tau);
		assertEquals("Stub page", str(page, "title"));
		String text = str(page, "text");
		assertTrue(text.contains("Hello from the stub") && text.contains("A paragraph & more."), text);
		assertTrue(text.contains("Next page [" + a.origin() + "next]"), "links written out: " + text);
		assertFalse(text.contains("not text"), "scripts dropped: " + text);
		assertTrue(str(page, "notice").contains("outside content"), "labelled as outside content");

		ACell found = run(WebGateway.SEARCH_OP, Maps.of("query", "tau web"), tau);
		assertTrue(str(found, "results").contains("First result") && str(found, "results").contains("https://example.org/two"),
			str(found, "results"));
		assertTrue(search.got("GET /search?q=tau%20web"), "the words went to the search site: " + search.seen);
		assertEquals(0, open(owner), "nothing asked");
	}

	// ------------------------------------------------------------------
	// Private chats
	// ------------------------------------------------------------------

	@Test
	void afterReadingAFileNewSitesLongAddressesAndSearchesAsk() throws Exception {
		AString owner = owner("web-private");
		Venue client = venue.clientAs(owner.toString());
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "before"), tau);
		readsAFile(owner, "Tau", tau);

		// A site this chat used before it turned private doesn't ask; a new one does, and waits.
		run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "again"), tau);
		String waiting = unanswered(() -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "page"), tau));
		assertTrue(waiting.startsWith(WAITING_PREFIX), waiting);
		assertFalse(b.got("/page"), "nothing sent while waiting");
		Inbox.Request card = card(owner);
		assertEquals(b.origin() + "page", card.asks().get(0).prompt(), "the full address, as sent");
		assertEquals(List.of(WebGateway.ONCE, WebGateway.SITE, WebGateway.BLOCK),
			card.asks().get(0).options().stream().map(Inbox.Option::id).toList());
		assertEquals(OwnAsks.WEB, kind(owner, card), "a card a restart closes");
		answer(client, card, WebGateway.SITE);
		run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "page"), tau);
		assertTrue(b.got("GET /page"), "allowed: " + b.seen);
		// The same site again, another page: no card.
		run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "other?x=1"), tau);
		assertEquals(0, open(owner));

		// A long or encoded address asks even on an allowed site, and on a trusted one.
		String longUrl = b.origin() + "p?q=" + "a".repeat(120);
		assertTrue(blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", longUrl), tau)).contains("blocked"));
		assertFalse(b.got("a".repeat(120)), "the long address was never sent");
		run(WebGateway.FETCH_OP, Maps.of("url", trusted.origin() + "page"), tau);
		assertTrue(trusted.got("GET /page"), "a trusted site doesn't ask");
		String encoded = trusted.origin() + "p/" + "SGVsbG8gV29ybGQgc2VjcmV0IGRhdGE1234";
		assertTrue(blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", encoded), tau)).contains("blocked"));
		assertFalse(trusted.got("SGVsbG8"), "the encoded address was never sent");

		// Every search asks, showing its words.
		List<Inbox.Request> seen = new ArrayList<>();
		blocked(owner, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "my words"), tau), seen);
		assertEquals("my words", seen.get(0).asks().get(0).prompt());
		assertEquals(List.of(WebGateway.ONCE, WebGateway.BLOCK), seen.get(0).asks().get(0).options().stream().map(Inbox.Option::id).toList());
		assertFalse(search.got("my%20words"), "a blocked search sent nothing");
	}

	@Test
	void anAgentItsOwnerLetsSearchFreelyDoesntAsk() throws Exception {
		AString owner = owner("web-free-searches");
		key(owner, "TAVILY_API_KEY", "test-key-tavily-7");
		TauAdapter adapter = venue.engine().findAdapter(TauAdapter.class);
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		blocked(owner, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "free words blocked"), tau));
		assertEquals(Boolean.FALSE, WebGateway.searchesFreely(venue.engine(), owner.toString(), "Tau"), "it asks until told otherwise");

		adapter.searchFreely(owner, "Tau", true);
		assertEquals(Boolean.TRUE, WebGateway.searchesFreely(venue.engine(), owner.toString(), "Tau"));
		run(WebGateway.SEARCH_OP, Maps.of("query", "free words one"), tau);
		assertEquals(1, provider.got("free words one").size(), "sent without a card: " + provider.seen);
		assertEquals(0, open(owner));
		// What was blocked in this chat stays blocked, and a new site still asks.
		assertThrows(Exception.class, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "free words blocked"), tau));
		assertTrue(provider.got("free words blocked").isEmpty(), "still blocked: " + provider.seen);
		blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "free-searches"), tau));

		// Another agent isn't covered; a run with nobody there is, once its own agent is.
		RequestContext task = task(owner, request(owner, RequestContext.of(owner)));
		readsAFile(owner, "helper", task);
		assertThrows(Exception.class, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "free words two"), task));
		assertTrue(provider.got("free words two").isEmpty(), "Tau's choice isn't the helper's: " + provider.seen);
		adapter.searchFreely(owner, "helper", true);
		run(WebGateway.SEARCH_OP, Maps.of("query", "free words three"), task);
		assertEquals(1, provider.got("free words three").size(), provider.seen.toString());

		adapter.searchFreely(owner, "Tau", false);
		blocked(owner, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "free words four"), tau));
		assertTrue(provider.got("free words four").isEmpty(), "asks again: " + provider.seen);

		// A later agent of the same name asks: the choice went with the one deleted.
		run("v/ops/agent/create", Maps.of("agentId", "brief", "config", Maps.of("operation", "v/test/ops/echo",
			"caps", AgentPermissions.ASSISTANT)), RequestContext.of(owner));
		adapter.searchFreely(owner, "brief", true);
		run("v/ops/agent/delete", Maps.of("agentId", "brief", "remove", true), RequestContext.of(owner));
		assertFalse(adapter.searchesFreely(owner, "brief"));
		assertThrows(IllegalStateException.class, () -> adapter.searchFreely(owner, "brief", true), "deleted while its owner was choosing");
		assertFalse(adapter.searchesFreely(owner, "brief"), "so nothing is left for a later one");
		assertFalse(adapter.searchesFreely(owner, ".."), "a name no path can hold reads as asking");

		// Another person's agent of the same name isn't covered, and nobody writes the choice directly.
		adapter.searchFreely(owner, "Tau", true);
		assertFalse(adapter.searchesFreely(owner("web-free-searches-other"), "Tau"));
		for (RequestContext who : List.of(tau, RequestContext.of(owner))) {
			assertThrows(Exception.class, () -> run("v/ops/covia/write", Maps.of("path", "x/brightside/free-searches/helper", "value", true), who));
			assertThrows(Exception.class, () -> run("v/ops/covia/delete", Maps.of("path", "x/brightside/free-searches/Tau"), who));
		}
		assertNull(WebGateway.searchesFreely(venue.engine(), venue.did(), "Tau"), "the venue's own agents can't search here");
	}

	@Test
	void aFreeSearchThatIsRedirectedStillAsksForTheNewSite() throws Exception {
		AString owner = owner("web-free-redirect");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		venue.engine().findAdapter(TauAdapter.class).searchFreely(owner, "Tau", true);
		run(WebGateway.SEARCH_OP, Maps.of("query", "straight there"), tau);
		assertTrue(search.got("straight%20there"), "sent without a card: " + search.seen);
		assertEquals(0, open(owner));
		search.redirectTo = b.origin() + "from-a-search";
		blocked(owner, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "sent-elsewhere"), tau));
		assertFalse(b.got("from-a-search"), "the site it was sent on to asks, as any page does: " + b.seen);
	}

	@Test
	void anAgentThatCantSearchHasNoChoiceToMake() throws Exception {
		AString owner = owner("web-no-search");
		run("v/ops/agent/create", Maps.of("agentId", "narrow", "config", Maps.of("operation", "v/test/ops/echo",
			"caps", Vectors.of(Maps.of("with", "w/", "can", "crud/read")))), RequestContext.of(owner));
		assertNull(WebGateway.searchesFreely(venue.engine(), owner.toString(), "narrow"));
		run("v/ops/agent/create", Maps.of("agentId", "wide", "config", Maps.of("operation", "v/test/ops/echo",
			"caps", AgentPermissions.caps(AgentTemplate.GENERAL, true))), RequestContext.of(owner));
		assertEquals(Boolean.FALSE, WebGateway.searchesFreely(venue.engine(), owner.toString(), "wide"));
	}

	@Test
	void blockRefusesAndAllowOnceAllowsOnlyThatRequest() throws Exception {
		AString owner = owner("web-answers");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		String url = b.origin() + "once-" + owner.hashCode();
		answering(owner, WebGateway.ONCE, () -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
		assertEquals(1, b.seen.stream().filter(s -> s.contains("once-" + owner.hashCode())).count());
		// Allow once covered that request only: the same address asks again.
		blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
		assertEquals(1, b.seen.stream().filter(s -> s.contains("once-" + owner.hashCode())).count(), "blocked: not sent");
		// What the owner blocked stays blocked in this chat, with no new card.
		int cards = all(owner).size();
		Exception again = assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
		assertTrue(rootMessage(again).contains("blocked"), rootMessage(again));
		assertEquals(cards, all(owner).size(), "no new card");
	}

	// ------------------------------------------------------------------
	// Answered in the Inbox after the request gave up waiting
	// ------------------------------------------------------------------

	/** Runs {@code call} until it gives up waiting, then answers its card with {@code choice}; returns the hook's run. */
	private static void lateAnswer(AString owner, String choice, ThrowingRunnable call) throws Exception {
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		java.util.concurrent.CountDownLatch dealt = new java.util.concurrent.CountDownLatch(1);
		web.afterAnswer = dealt::countDown;
		try {
			String refusal = unanswered(call);
			assertTrue(refusal.startsWith(WAITING_PREFIX), "gave up waiting: " + refusal);
			answer(venue.clientAs(owner.toString()), card(owner), choice);
			assertTrue(dealt.await(10, TimeUnit.SECONDS), "the answer was taken");
		} finally {
			web.afterAnswer = () -> { };
		}
	}

	/** Watches what Tau carries on, and treats every chat as open, until closed. */
	private static final class Carried implements AutoCloseable {
		final WebGateway web = venue.engine().findAdapter(WebGateway.class);
		final List<WebGateway.Resumed> got = new java.util.concurrent.CopyOnWriteArrayList<>();
		private final java.util.function.Consumer<WebGateway.Resumed> was = web.resumer;
		private final java.util.function.Predicate<WebGateway.Caller> open = web.chatOpen;

		Carried(boolean chatsOpen) {
			web.resumer = got::add;
			web.chatOpen = c -> chatsOpen;
		}

		@Override
		public void close() {
			web.resumer = was;
			web.chatOpen = open;
		}
	}

	@Test
	void allowThisSiteAnsweredLateIsRecordedAtOnceAndTheChatCarriesOn() throws Exception {
		AString owner = owner("web-late-site");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		String url = b.origin() + "late-" + owner.hashCode();
		try (Carried carried = new Carried(true)) {
			lateAnswer(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
			String key = web.caller(tau, WebGateway.FETCH_OP).key();
			assertTrue(web.allowedSites(owner.toString()).stream().anyMatch(c -> c.chat().equals(key)),
				"in Web reading before any retry");
			WebGateway.Resumed r = only(carried.got);
			assertEquals(WebGateway.RESUME_SITE.formatted(b.site()), r.text());
			assertEquals(owner.toString(), r.owner());
			assertEquals("Tau", r.agent());
			assertEquals(web.caller(tau, WebGateway.FETCH_OP).chat(), r.chat());
			assertFalse(b.got("/late-" + owner.hashCode()), "nothing sent until the agent goes on");
			int cards = all(owner).size();
			run(WebGateway.FETCH_OP, Maps.of("url", url), tau);
			assertTrue(b.got("GET /late-" + owner.hashCode()));
			assertEquals(cards, all(owner).size(), "no new card");
			assertEquals(1, carried.got.size(), "carried on once");
		}
		// Forget still makes the chat ask again: the answer isn't kept anywhere else.
		assertNull(WebGateway.changeAsOwner(venue, owner.toString(), "forget", web.caller(tau, WebGateway.FETCH_OP).key()));
		blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", url + "-again"), tau));
	}

	@Test
	void allowThisSiteAnsweredLateLetsTheLongAddressItWasAskedForThroughOnce() throws Exception {
		AString owner = owner("web-late-long");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		String longUrl = b.origin() + "late-long-" + owner.hashCode() + "?q=" + "z".repeat(120);
		try (Carried carried = new Carried(true)) {
			lateAnswer(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", longUrl), tau));
			int cards = all(owner).size();
			// The agent goes on, as the line carried on says: the address the card was about goes through.
			run(WebGateway.FETCH_OP, Maps.of("url", longUrl), tau);
			assertTrue(b.got("late-long-" + owner.hashCode()), "sent on the retry: " + b.seen);
			assertEquals(cards, all(owner).size(), "no new card");
		}
		// Once: a long address on an allowed site still asks next time.
		blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", longUrl), tau));
		assertEquals(1, b.seen.stream().filter(x -> x.contains("late-long-" + owner.hashCode())).count());
	}

	@Test
	void allowThisSiteAnsweredLateLetsAnAddressPastTheWholeAllowanceThroughOnce() throws Exception {
		AString owner = owner("web-late-huge");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		// Longer than a site's whole allowance, so it asks even right after the site is allowed.
		String hugeUrl = b.origin() + "late-huge-" + owner.hashCode() + "?q=" + "y".repeat(WebGateway.ADDRESS_ALLOWANCE + 100);
		try (Carried carried = new Carried(true)) {
			lateAnswer(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", hugeUrl), tau));
			int cards = all(owner).size();
			run(WebGateway.FETCH_OP, Maps.of("url", hugeUrl), tau);
			assertTrue(b.got("late-huge-" + owner.hashCode()), "sent on the retry");
			assertEquals(cards, all(owner).size(), "no new card");
		}
	}

	@Test
	void blockAnsweredLateIsKeptAtOnceAndAllowOnceStaysOneRequest() throws Exception {
		AString owner = owner("web-late-block");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		try (Carried carried = new Carried(true)) {
			lateAnswer(owner, WebGateway.BLOCK, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "late words"), tau));
			assertEquals(WebGateway.RESUME_SEARCH_BLOCKED.formatted("late words"), only(carried.got).text());
			int cards = all(owner).size();
			Exception again = assertThrows(Exception.class, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "late words"), tau));
			assertTrue(rootMessage(again).contains("blocked"), rootMessage(again));
			assertEquals(cards, all(owner).size(), "blocked with no new card");
			assertFalse(search.got("late%20words"));

			carried.got.clear();
			String url = b.origin() + "late-once-" + owner.hashCode();
			lateAnswer(owner, WebGateway.ONCE, () -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
			assertEquals(WebGateway.RESUME_PAGE_ONCE.formatted(url), only(carried.got).text());
			run(WebGateway.FETCH_OP, Maps.of("url", url), tau);
			// Allow once covered that one request: the next asks again.
			blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
			assertEquals(1, b.seen.stream().filter(x -> x.contains("late-once-" + owner.hashCode())).count());
		}
	}

	@Test
	void aCardClosedWithoutAnAnswerBlocksNothing() throws Exception {
		AString owner = owner("web-unanswered");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		Venue client = venue.clientAs(owner.toString());
		String url = b.origin() + "unanswered-" + owner.hashCode();
		java.util.concurrent.CountDownLatch[] dealt = { new java.util.concurrent.CountDownLatch(1) };
		web.afterAnswer = () -> dealt[0].countDown();
		try {
			// Closed as the request waits on it (or just after it gave up).
			List<String> before = all(owner).stream().map(Inbox.Request::id).toList();
			CompletableFuture<Void> closer = CompletableFuture.runAsync(() -> {
				long until = System.currentTimeMillis() + 10_000;
				while (System.currentTimeMillis() < until) {
					for (Inbox.Request r : all(owner)) {
						if (r.open() && !before.contains(r.id())) {
							try {
								Inbox.reject(client, r.id(), "not now");
							} catch (Exception e) {
								throw new RuntimeException(e);
							}
							return;
						}
					}
					Thread.onSpinWait();
				}
				throw new AssertionError("no card was raised");
			}, work -> Thread.ofVirtual().start(work));
			String refusal = attempt(() -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
			closer.get(15, TimeUnit.SECONDS);
			assertTrue(dealt[0].await(10, TimeUnit.SECONDS), "the close was taken");
			assertFalse(refusal.contains("blocked"), refusal);
			// Closed after the request gave up waiting: nothing recorded, and the closed card isn't waited on again.
			dealt[0] = new java.util.concurrent.CountDownLatch(1);
			refusal = unanswered(() -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
			assertTrue(refusal.startsWith(WAITING_PREFIX), "a new card, waited on: " + refusal);
			Inbox.reject(client, card(owner).id(), "not now");
			assertTrue(dealt[0].await(10, TimeUnit.SECONDS), "the close was taken");
		} finally {
			web.afterAnswer = () -> { };
		}
		// Neither close blocked it: the same address raises a new card, which the owner can answer.
		int cards = all(owner).size();
		answering(owner, WebGateway.ONCE, () -> run(WebGateway.FETCH_OP, Maps.of("url", url), tau));
		assertEquals(cards + 1, all(owner).size(), "a new card");
		assertTrue(b.got("GET /unanswered-" + owner.hashCode()));
	}

	@Test
	void aClosedChatOrAnAnswerInTimeIsNotCarriedOn() throws Exception {
		AString owner = owner("web-late-closed");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		try (Carried carried = new Carried(false)) {
			lateAnswer(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "closed-1"), tau));
			assertTrue(carried.got.isEmpty(), "closed since: nothing carried on");
			String key = web.caller(tau, WebGateway.FETCH_OP).key();
			assertTrue(web.allowedSites(owner.toString()).stream().anyMatch(c -> c.chat().equals(key)), "still recorded");
		}
		RequestContext other = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", other);
		try (Carried carried = new Carried(true)) {
			java.util.concurrent.CountDownLatch dealt = new java.util.concurrent.CountDownLatch(1);
			web.afterAnswer = dealt::countDown;
			try {
				// Answered while the request still waits: it goes on itself, with no second turn.
				answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "in-time"), other));
				assertTrue(dealt.await(10, TimeUnit.SECONDS));
			} finally {
				web.afterAnswer = () -> { };
			}
			assertTrue(carried.got.isEmpty(), carried.got.toString());
		}
	}

	@Test
	void anUnattendedRunIsRefusedWithANotice() throws Exception {
		AString owner = owner("web-unattended");
		// A task the owner set, as a schedule they wrote does: it starts clean.
		RequestContext task = task(owner, request(owner, RequestContext.of(owner)));
		// A clean run goes ahead with nobody there; once private, a site the run has not used is refused.
		run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "clean-run"), task);
		assertTrue(b.got("GET /clean-run"));
		readsAFile(owner, "helper", task);
		Exception refused = assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "unattended-x"), task));
		assertTrue(rootMessage(refused).contains("nobody is here"), rootMessage(refused));
		assertFalse(a.got("unattended-x"), "nothing sent");
		assertTrue(notices(owner).get(0).text().contains(a.origin() + "unattended-x"));
		assertEquals(Notifications.Kind.QUIET, notices(owner).get(0).kind(), "for the owner to find, not to be told of");
		assertThrows(Exception.class, () -> run(WebGateway.SEARCH_OP, Maps.of("query", "scheduled"), task));
		assertEquals(2, notices(owner).size(), "one each, never silent");
		assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "unattended-y"), task));
		assertEquals(2, notices(owner).size(), "the latest page takes the last one's place");
		assertTrue(notices(owner).get(0).text().contains(a.origin() + "unattended-y"));
		assertEquals(0, open(owner), "nothing waits for the owner");
	}

	@Test
	void aTaskHandedOverFromAPrivateChatStartsPrivate() throws Exception {
		AString owner = owner("web-handover");
		// Handed over from a clean chat: clean.
		RequestContext clean = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		RequestContext fromClean = task(owner, request(owner, clean));
		run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "handover-clean"), fromClean);
		assertTrue(a.got("GET /handover-clean"), a.seen.toString());

		// Handed over from a chat that has read a file: private from its start, and nobody is there to ask.
		RequestContext priv = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", priv);
		RequestContext fromPrivate = task(owner, request(owner, priv));
		Exception refused = assertThrows(Exception.class,
			() -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "handover-private"), fromPrivate));
		assertTrue(rootMessage(refused).contains("nobody is here"), rootMessage(refused));
		assertFalse(b.got("handover-private"), "nothing sent");
		assertEquals(1, notices(owner).size(), "a notice");

		// Passed on again by the helper, the next task is private too.
		AString helper = Strings.create("helper");
		RequestContext helperTask = venue.engine().context(owner, Principals.agentDID(owner, helper)).inExecution(
			new RequestContext.ExecutionScope(owner, helper, null, fromPrivate.getExecutionScope().sessionId(),
				fromPrivate.getExecutionScope().taskId(), -1L, null));
		RequestContext second = task(owner, request(owner, helperTask));
		assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", trusted.origin() + "p/"
			+ "SGVsbG8gV29ybGQgc2VjcmV0IGRhdGE1234"), second));
		assertFalse(trusted.got("SGVsbG8"), "an encoded address in the passed-on task was not sent");
	}

	// ------------------------------------------------------------------
	// The trusted list: the owner's screen alone changes it
	// ------------------------------------------------------------------

	@Test
	void aSiteAddedOnScreenIsTrustedByTheNextFetchWithoutARestart() throws Exception {
		AString owner = owner("web-trust-add");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		WebGateway.Caller caller = web.caller(tau, WebGateway.FETCH_OP);
		java.net.URI page = WebRules.address("https://api.trusted-" + owner.hashCode() + ".example.org/reference");
		// Not trusted: a private chat asks before a site it has not used (here the owner blocks it).
		blocked(owner, () -> web.admit(caller, page, false));

		long jobs = RecordedJobs.of(venue, owner.toString());
		String site = "Trusted-" + owner.hashCode() + ".Example.org";
		assertNull(WebGateway.changeAsOwner(venue, owner.toString(), "add", site));
		String kept = site.toLowerCase(java.util.Locale.ROOT);
		assertTrue(web.trustedSites().contains(kept), web.trustedSites().toString());
		// The very next request on the site, a subdomain included, goes ahead: no restart.
		web.admit(caller, page, false);
		assertEquals(jobs + 1, RecordedJobs.of(venue, owner.toString()), "the change is a job in the Record");
		assertTrue(changes(owner).stream().anyMatch(r -> kept.equals(str(r, "site")) && "add".equals(str(r, "action"))),
			"recorded as the owner's change: " + changes(owner));

		// A typed address, a port or an IP address is refused and changes nothing.
		for (String bad : List.of("https://docs.python.org/3/", "docs.python.org:8080", "127.0.0.1", "*.python.org")) {
			assertNotNull(WebGateway.changeAsOwner(venue, owner.toString(), "add", bad), bad);
		}
		assertFalse(web.trustedSites().stream().anyMatch(t -> t.contains("python") || t.contains("127.0.0.1")), web.trustedSites().toString());

		// Removed, it asks again at once.
		assertNull(WebGateway.changeAsOwner(venue, owner.toString(), "remove", kept));
		assertFalse(web.trustedSites().contains(kept));
		blocked(owner, () -> web.admit(caller, WebRules.address("https://api." + kept + "/other"), false));
	}

	@Test
	void noAgentGodOrOtherCallerCanWriteTheTrustedList() throws Exception {
		AString owner = owner("web-trust-who");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		List<String> before = web.trustedSites();
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);

		// Reconfiguring the adapter, as the venue's administration (and so a god) can, leaves the list alone,
		// and so does restarting it, or disabling and enabling it, afterwards.
		AMap<AString, ACell> was = venue.engine().adapterConfig(WebGateway.NAME);
		RequestContext admin = venue.engine().venueContext();
		try {
			run("v/ops/venue/adapter/configure", Maps.of("name", WebGateway.NAME, "merge", true,
				"config", Maps.of("trustedSites", Vectors.of(b.site()))), admin);
			assertEquals(before, web.trustedSites());
			blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "who"), tau));
			assertFalse(b.got("/who"), "still asks, and nothing was sent");
			run("v/ops/venue/adapter/restart", Maps.of("name", WebGateway.NAME), admin);
			assertEquals(before, web.trustedSites(), "after a restart of the adapter");
			run("v/ops/venue/adapter/disable", Maps.of("name", WebGateway.NAME), admin);
			run("v/ops/venue/adapter/enable", Maps.of("name", WebGateway.NAME), admin);
			assertEquals(before, web.trustedSites(), "after disable and enable");
			blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "who-again"), tau));
			assertFalse(b.got("/who-again"), "still asks, and nothing was sent");
			// A site the owner added survives a restart of the adapter too.
			String kept = "kept-" + Integer.toHexString(System.identityHashCode(this)) + ".example.org";
			assertNull(WebGateway.changeAsOwner(venue, owner.toString(), "add", kept));
			run("v/ops/venue/adapter/restart", Maps.of("name", WebGateway.NAME), admin);
			assertTrue(web.trustedSites().contains(kept), "the owner's addition, after a restart");
			assertNull(WebGateway.changeAsOwner(venue, owner.toString(), "remove", kept));
		} finally {
			venue.engine().configureAdapter(WebGateway.NAME, was);
		}

		// The change operation itself: an agent, the owner's own sign-in without the screen's ticket, a forged
		// ticket, and the venue's administration are each refused, and nothing changes.
		AMap<AString, ACell> add = Maps.of("action", "add", "site", "evil.example.org", "ticket", "forged");
		for (RequestContext ctx : List.of(tau, RequestContext.of(owner), venue.engine().venueContext(),
			venue.engine().context(owner, Principals.agentDID(owner, Strings.create("Tau"))))) {
			Exception refused = assertThrows(Exception.class, () -> run(WebGateway.CHANGE_OP, add, ctx));
			assertEquals(WebGateway.OWNER_ONLY, rootMessage(refused));
			Exception noTicket = assertThrows(Exception.class,
				() -> run(WebGateway.CHANGE_OP, Maps.of("action", "add", "site", "evil.example.org"), ctx));
			assertTrue(rootMessage(noTicket).contains("ticket") || WebGateway.OWNER_ONLY.equals(rootMessage(noTicket)),
				rootMessage(noTicket));
		}
		assertEquals(before, web.trustedSites());
		// The gateway's own operations read the web and nothing else.
		assertEquals(List.of("tauweb:fetch", "tauweb:search"), installed(web));
	}

	// ------------------------------------------------------------------
	// Slow leaks to an allowed site: a running count per chat and per site
	// ------------------------------------------------------------------

	/** A path of exactly {@code n} characters that looks neither long nor encoded. */
	private static String path(String prefix, int n) {
		StringBuilder p = new StringBuilder("/" + prefix + "-");
		while (p.length() < n) p.append(p.length() % 10 == 0 ? '/' : 'x');
		return p.substring(0, n);
	}

	@Test
	void anAllowedSiteAsksAgainPastItsAllowanceWithTheTotalOnTheCard() throws Exception {
		AString owner = owner("web-allowance");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		String first = path("a1", 90);
		answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + first.substring(1)), tau));
		long sent = 90;
		// Under the allowance nothing asks: 21 pages of 90 characters is 1,890 of the 2,000.
		for (int i = 0; i < 20; i++) {
			String p = path("u" + i, 90);
			run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + p.substring(1)), tau);
			sent += 90;
		}
		assertEquals(0, open(owner), "nothing asked under the allowance");
		assertEquals(1_890, sent);

		// The next address would take it past: it asks, with the running total on the card, and sends nothing first.
		String over = path("over", 120 - 30);
		List<Inbox.Request> seen = new ArrayList<>();
		String refusal = answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP,
			Maps.of("url", b.origin() + over.substring(1) + "?q=" + "y".repeat(40)), tau), seen);
		assertEquals("", refusal);
		assertTrue(seen.get(0).description().contains("past 2,000 characters"), seen.get(0).description());
		assertTrue(seen.get(0).description().contains("1,890 characters in addresses so far"), seen.get(0).description());
		assertEquals(b.origin() + over.substring(1) + "?q=" + "y".repeat(40), seen.get(0).asks().get(0).prompt());
		sent += 90 + 3 + 40;

		// Allowing the site again starts a new allowance: another 1,800 go without a card.
		for (int i = 0; i < 20; i++) {
			run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("v" + i, 90).substring(1)), tau);
			sent += 90;
		}
		assertEquals(0, open(owner), "a new allowance");

		// Allow once lets one request through without starting a new allowance: the next asks again.
		answering(owner, WebGateway.ONCE, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("w1", 90).substring(1)), tau));
		sent += 90;
		blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("w2", 90).substring(1)), tau));

		WebGateway.ChatSites chat = only(web.allowedSites(owner.toString()));
		assertEquals(List.of(new WebGateway.SiteUse(b.site(), 43, sent)), chat.sites(),
			"pages and characters sent; the request the owner blocked was never sent, so never counted");
	}

	@Test
	void countsArePerChatAndPerSite() throws Exception {
		AString owner = owner("web-per-chat");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		RequestContext one = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		RequestContext two = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", one);
		readsAFile(owner, "Tau", two);
		answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("one", 90).substring(1)), one));
		for (int i = 0; i < 20; i++) run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("o" + i, 90).substring(1)), one);
		// The other chat has its own allowance for the same site, and the first chat another for another site.
		answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("two", 90).substring(1)), two));
		for (int i = 0; i < 20; i++) run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("t" + i, 90).substring(1)), two);
		answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + path("a", 90).substring(1)), one));
		for (int i = 0; i < 20; i++) run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + path("s" + i, 90).substring(1)), one);
		assertEquals(0, open(owner), "each under its own allowance");

		List<WebGateway.ChatSites> chats = web.allowedSites(owner.toString());
		assertEquals(2, chats.size(), chats.toString());
		for (WebGateway.ChatSites c : chats) {
			for (WebGateway.SiteUse u : c.sites()) assertEquals(new WebGateway.SiteUse(u.site(), 21, 1_890), u, c.toString());
		}
		// A trusted site is never counted against an allowance, nor listed.
		for (int i = 0; i < 30; i++) run(WebGateway.FETCH_OP, Maps.of("url", trusted.origin() + path("tr" + i, 90).substring(1)), one);
		assertEquals(0, open(owner));
		assertFalse(web.allowedSites(owner.toString()).toString().contains(trusted.site()));
	}

	@Test
	void aHandedOverTaskCountsItsOwnAndARunPastTheAllowanceIsRefusedWithANotice() throws Exception {
		AString owner = owner("web-allowance-task");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		// Handed over from a chat that is clean at first: the task uses the site while clean, which costs no allowance.
		RequestContext source = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		RequestContext task = task(owner, request(owner, source));
		for (int i = 0; i < 5; i++) run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("c" + i, 90).substring(1)), task);
		// The chat it came from turns private, and the task with it: nobody is there to ask from now on.
		readsAFile(owner, "Tau", source);
		for (int i = 0; i < 22; i++) run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("p" + i, 90).substring(1)), task);
		assertEquals(0, open(owner), "under the allowance: 22 pages of 90 is 1,980");
		Exception refused = assertThrows(Exception.class,
			() -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + path("past", 90).substring(1)), task));
		assertTrue(rootMessage(refused).contains("nobody is here"), rootMessage(refused));
		assertFalse(b.got("/past-"), "nothing sent");
		assertEquals(1, notices(owner).size());
		// The task's count is its own: the chat it came from sent nothing and was allowed nothing.
		String sourceKey = web.caller(source, WebGateway.FETCH_OP).key();
		assertFalse(web.allowedSites(owner.toString()).stream().anyMatch(c -> c.chat().equals(sourceKey)));
	}

	@Test
	void forgetMakesThatChatAskAgain() throws Exception {
		AString owner = owner("web-forget");
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		RequestContext other = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		readsAFile(owner, "Tau", tau);
		readsAFile(owner, "Tau", other);
		answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "forget-1"), tau));
		answering(owner, WebGateway.SITE, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "forget-2"), other));
		run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "forget-3"), tau);
		assertEquals(0, open(owner));
		String key = web.caller(tau, WebGateway.FETCH_OP).key();
		assertTrue(web.allowedSites(owner.toString()).stream().anyMatch(c -> c.chat().equals(key)));

		// Another owner can't forget it; the owner can, as a recorded change.
		assertNotNull(WebGateway.changeAsOwner(venue, owner("web-forget-other").toString(), "forget", key));
		assertNull(WebGateway.changeAsOwner(venue, owner.toString(), "forget", key));
		assertTrue(changes(owner).stream().anyMatch(r -> "forget".equals(str(r, "action"))), changes(owner).toString());
		assertFalse(web.allowedSites(owner.toString()).stream().anyMatch(c -> c.chat().equals(key)));

		// That chat asks again; the other chat keeps its allowance.
		blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "forget-4"), tau));
		assertFalse(b.got("/forget-4"));
		run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "forget-5"), other);
		assertTrue(b.got("GET /forget-5"));
	}

	private static <T> T only(List<T> list) {
		assertEquals(1, list.size(), list.toString());
		return list.get(0);
	}

	/** The inputs of {@code owner}'s recorded web reading changes. */
	private static List<ACell> changes(AString owner) {
		List<ACell> out = new ArrayList<>();
		convex.core.data.Index<Blob, ACell> jobs = venue.engine().jobs().getJobs(RequestContext.of(owner));
		if (jobs == null) return out;
		for (long i = 0; i < jobs.count(); i++) {
			ACell rec = jobs.entryAt(i).getValue();
			String op = String.valueOf(RT.getIn(rec, Fields.OP));
			if (op.contains("trusted-sites")) out.add(RT.getIn(rec, Fields.INPUT));
		}
		return out;
	}

	/** The gateway's own installed operations, by the adapter operation each runs. */
	private static List<String> installed(WebGateway web) {
		List<String> out = new ArrayList<>();
		for (var e : web.getInstalledAssets().entrySet()) {
			out.add(String.valueOf(RT.getIn(JSON.parse(e.getValue().toString()), "operation", "adapter")));
		}
		java.util.Collections.sort(out);
		return out;
	}

	/** A request for {@code owner}'s helper made as {@code from}; the helper's turn never ends, so the task stays open. */
	private static Blob request(AString owner, RequestContext from) throws Exception {
		if (venue.agentRecord(owner.toString(), "helper") == null) {
			run("v/ops/agent/create", Maps.of("agentId", "helper", "config", Maps.of("operation", "v/test/ops/never",
				"acceptTasks", true, "caps", AgentPermissions.ASSISTANT)), RequestContext.of(owner));
		}
		covia.grid.Job job = venue.engine().jobs().invokeOperation("v/ops/agent/request",
			Maps.of("agentId", "helper", "input", "look something up"), from);
		return job.getID();
	}

	/** The helper working on the task {@code taskId}, in a session of its own. */
	private static RequestContext task(AString owner, Blob taskId) {
		AString helper = Strings.create("helper");
		return venue.engine().context(owner, Principals.agentDID(owner, helper)).inExecution(new RequestContext.ExecutionScope(
			owner, helper, null, Blob.fromHex(String.format("%016x", sessions.incrementAndGet())), taskId, -1L, null));
	}

	// ------------------------------------------------------------------
	// What is sent, and where
	// ------------------------------------------------------------------

	@Test
	void noKeyCookieOrSignInIsEverSent() throws Exception {
		AString owner = owner("web-keys");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		run("v/ops/secret/set", Maps.of("name", "WEB_DUMMY", "value", "test-dummy-not-a-key"), RequestContext.of(owner));
		run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "k?t={s/WEB_DUMMY}", "bearerSecret", "s/WEB_DUMMY",
			"headers", Maps.of("Authorization", "Bearer x")), tau);
		run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "k2"), tau);
		run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "k2"), tau);
		assertTrue(a.seen.stream().noneMatch(s -> s.contains("test-dummy-not-a-key")), "never resolved: " + a.seen);
		assertTrue(a.seen.stream().noneMatch(s -> s.contains("[")), "no credential header, no cookie sent back: " + a.seen);
		assertTrue(a.seen.stream().allMatch(s -> s.startsWith("GET ")), "GET only: " + a.seen);
		Exception userinfo = assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP,
			Maps.of("url", "http://user:pass@localhost:" + a.server.getAddress().getPort() + "/u"), tau));
		assertTrue(rootMessage(userinfo).contains("user name or password"), rootMessage(userinfo));
	}

	@Test
	void pagesAreCappedAndOnlyTextIsRead() throws Exception {
		AString owner = owner("web-caps");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		ACell small = run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "big?n=1", "maxBytes", 5_000L), tau);
		assertEquals(5_000, str(small, "text").length(), "read up to the cap asked for");
		assertTrue(RT.bool(RT.getIn(small, "cut")), "and said it was cut");
		ACell normal = run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "big?n=2"), tau);
		assertEquals(WebPages.MAX_TEXT, str(normal, "text").length(), "the text handed back is capped too");
		assertTrue(RT.bool(RT.getIn(normal, "cut")));
		ACell tiny = run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "big?n=3", "maxBytes", 10L), tau);
		assertEquals(1_000, str(tiny, "text").length(), "a cap below the least is raised to it");
		// The reader itself stops at the most, whatever is asked for.
		WebPages.Page page = WebPages.get(java.net.URI.create(a.origin() + "big?n=4"), WebPages.MAX_BYTES, (u, redirect) -> { });
		assertEquals(WebPages.MAX_BYTES, page.body().length);
		assertTrue(page.cut());
		Exception image = assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "image"), tau));
		assertEquals(String.format(WebGateway.NOT_TEXT, "image/png"), rootMessage(image));
	}

	@Test
	void theAddressCheckedIsTheAddressReached() {
		// The venue's guard holds each host it passes: every later lookup of that name, the reader's own
		// included, must answer only addresses the guard allows, so a name that changes its answer between
		// the check and the connection is refused rather than followed. That needs the venue's resolver to be
		// the one this JVM uses.
		assertTrue(covia.adapter.GuardedResolver.isActive(), "the venue's resolver answers every lookup here");
		assertTrue(covia.adapter.GuardedResolver.isBlocked(java.net.InetAddress.getLoopbackAddress()));
	}

	@Test
	void redirectsAreCheckedAgain() throws Exception {
		AString owner = owner("web-redirects");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		Site r = new Site();
		try {
			// To a private address: refused by the venue's address policy, in any chat.
			r.redirectTo = "http://169.254.169.254/latest/meta-data";
			Exception local = assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", r.origin() + "redirect"), tau));
			assertTrue(rootMessage(local).contains("private/internal"), rootMessage(local));
			r.redirectTo = "http://127.0.0.1:" + b.server.getAddress().getPort() + "/loop";
			assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", r.origin() + "redirect"), tau));
			assertFalse(b.got("/loop"), "this computer is refused by address too");

			// To a new site in a private chat: asks again, and sends nothing there until answered.
			readsAFile(owner, "Tau", tau);
			r.redirectTo = b.origin() + "landing-" + owner.hashCode();
			List<Inbox.Request> seen = new ArrayList<>();
			blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", r.origin() + "redirect"), tau), seen);
			assertTrue(seen.get(0).description().contains("redirected"), seen.get(0).description());
			assertFalse(b.got("landing-" + owner.hashCode()), "the new site got nothing");
			// What did go out before the refusal is named, for "Left this computer"; it is not "nothing was sent".
			// (blocked in this chat already, so refused at once with no new card)
			String refusal = rootMessage(assertThrows(Exception.class,
				() -> run(WebGateway.FETCH_OP, Maps.of("url", r.origin() + "redirect?again"), tau)));
			assertTrue(refusal.endsWith(String.format(WebGateway.OPENED, "localhost")), refusal);
			assertFalse(refusal.contains(WebGateway.NOTHING_SENT), refusal);

			// A redirect that is let through says every host it went to.
			r.redirectTo = a.origin() + "after-redirect";
			RequestContext clean = chat(owner, "Tau", AgentPermissions.ASSISTANT);
			ACell page = run(WebGateway.FETCH_OP, Maps.of("url", r.origin() + "redirect"), clean);
			assertEquals(String.format(WebGateway.REDIRECTED, "localhost"), str(page, "redirects"));

			// So does one that ends at something Tau can't read.
			r.redirectTo = a.origin() + "image";
			String image = rootMessage(assertThrows(Exception.class,
				() -> run(WebGateway.FETCH_OP, Maps.of("url", r.origin() + "redirect?image"), clean)));
			assertTrue(image.endsWith(String.format(WebGateway.OPENED, "localhost")), image);
		} finally {
			r.close();
		}
	}

	@Test
	void thePrivateAgentAndTheGodsCannotUseItAndNoAgentHoldsGeneralOutbound() throws Exception {
		AString owner = owner("web-who");
		RequestContext priv = chat(owner, "quiet", PrivateAgent.CAPS);
		Exception p = assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "p"), priv));
		assertTrue(rootMessage(p).contains("Capability denied"), rootMessage(p));
		// The gods are the venue's own agents: refused as such, each of them, whatever their caps say.
		AString venueDID = Strings.create(venue.did());
		for (God god : Gods.ALL) {
			AString id = Strings.create(god.id());
			RequestContext ctx = venue.engine().context(venueDID, Principals.agentDID(venueDID, id))
				.inExecution(new RequestContext.ExecutionScope(venueDID, id, null, Blob.fromHex("01"), null, -1L, null));
			Exception g = assertThrows(Exception.class, () -> run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "g"), ctx));
			assertEquals(String.format(WebGateway.VENUE_OWN, WebGateway.FETCH_OP), rootMessage(g), god.id());
		}
		assertFalse(a.got("/p ") || a.got("/g "), "neither reached the site: " + a.seen);

		// The assistant and the Research template read the web through Tau, and hold no outbound grant for it.
		for (AVector<ACell> caps : List.of(AgentPermissions.ASSISTANT, AgentPermissions.caps(AgentTemplate.RESEARCH))) {
			for (ACell c : caps) {
				assertFalse("outbound".equals(String.valueOf(RT.getIn(c, "with"))) && RT.getIn(c, "nb", "url") == null,
					"no general outbound: " + c);
			}
		}
		RequestContext research = chat(owner, "research", AgentPermissions.caps(AgentTemplate.RESEARCH));
		assertEquals("Stub page", str(run(WebGateway.FETCH_OP, Maps.of("url", a.origin() + "r"), research), "title"));
		ACell skill = JSON.parse(new String(WebGatewayTest.class.getResourceAsStream("/tau/skills/research.json").readAllBytes(),
			StandardCharsets.UTF_8));
		String tools = String.valueOf(RT.getIn(skill, "skill", "tools"));
		assertTrue(tools.contains(WebGateway.FETCH_OP) && tools.contains(WebGateway.SEARCH_OP), tools);
		assertFalse(tools.contains("v/ops/http/"), "research no longer reaches the web itself: " + tools);
	}

	// ------------------------------------------------------------------
	// A real chat: the private signal and "Left this computer"
	// ------------------------------------------------------------------

	@Test
	void aRealChatTurnsPrivateByWhatItsAgentReadsAndEveryFetchIsListed() throws Exception {
		AString owner = owner("web-chat");
		String did = owner.toString();
		run("v/ops/covia/write", Maps.of("path", "w/notes/plan", "value", "the plan"), RequestContext.of(owner));
		ChatSession chat = new ChatSession(venue.clientAs(did),
			new AppConfig.Chat("Tau", AppConfig.DEFAULT_OPERATION, WebModel.OPERATION, "You are Tau."), "Sam")
			.withCaps(AgentPermissions.ASSISTANT);
		// Typed words, an address among them, don't make a chat private.
		chat.send("Here is a page I like: " + a.origin() + "typed. " + WebModel.steps(
			new String[] { "invoke_tool", "{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + a.origin() + "chat-clean\"}}" },
			new String[] { "invoke_tool", "{\"name\":\"v/ops/tau/search\",\"input\":{\"query\":\"chat words\"}}" }));
		assertTrue(a.got("GET /chat-clean"), a.seen.toString());
		assertEquals(0, open(owner));

		// The agent reads the workspace (through invoke_tool), then, in the same turn, opens a new site: it asks.
		givingUpSoon(() -> chat.send(WebModel.steps(
			new String[] { "invoke_tool", "{\"name\":\"v/ops/covia/read\",\"input\":{\"path\":\"w/notes/plan\"}}" },
			new String[] { "invoke_tool", "{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + b.origin() + "chat-private\"}}" })));
		assertFalse(b.got("/chat-private"), "asked first: " + b.seen);
		assertEquals(1, open(owner), "one card");

		// The conversation, as kept, says so too: what a restart would read.
		WebGateway gateway = venue.engine().findAdapter(WebGateway.class);
		PrivateChats fresh = new PrivateChats(venue.engine());
		try {
			ACell sessionsMap = RT.getIn(venue.agentRecord(did, "Tau"), "sessions");
			assertNotNull(sessionsMap);
			ACell sid = (ACell) ((AMap<?, ?>) sessionsMap).entryAt(0).getKey();
			assertTrue(fresh.isPrivate(did, "Tau", sid, PrivateChats.chatOf(sid, null)), "from the transcript alone");
			assertNotNull(gateway);
		} finally {
			fresh.close();
		}

		// The stand-in sites are on this computer, so "Left this computer" rightly lists none of them;
		// WebRulesTest checks how a real site and a search are listed.
		List<Departures.Step> steps = Tau.departures(venue, did, false);
		assertTrue(steps.stream().noneMatch(s -> "localhost".equals(s.destination())), "nothing went off this computer: " + steps);
	}

	@Test
	void pinnedMemoryMakesAChatPrivateFromItsFirstTurn() throws Exception {
		// Tau's own setup with nothing remembered yet: the first turn is clean.
		AString owner = owner("web-pinned");
		String did = owner.toString();
		ChatSession chat = new ChatSession(venue.clientAs(did),
			new AppConfig.Chat("Tau", AppConfig.DEFAULT_OPERATION, WebModel.OPERATION, "You are Tau."), "Sam")
			.withCaps(AgentPermissions.ASSISTANT);
		chat.send(WebModel.steps(new String[] { "invoke_tool",
			"{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + a.origin() + "pinned-clean\"}}" }));
		assertTrue(a.got("GET /pinned-clean"), a.seen.toString());
		assertEquals(0, open(owner), "nothing asked");
		// A second turn, after loading a shipped skill: its recorded deliveries bring nothing private.
		chat.send(WebModel.steps(new String[] { "skill_load", "{\"name\":\"work\"}" },
			new String[] { "skill_load", "{\"name\":\"research\"}" }, new String[] { "invoke_tool",
			"{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + b.origin() + "pinned-turn2\"}}" }));
		chat.send(WebModel.steps(new String[] { "invoke_tool",
			"{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + trusted.origin() + "pinned-turn3\"}}" }));
		assertTrue(b.got("GET /pinned-turn2"), b.seen.toString());
		assertEquals(0, open(owner), "still nothing asked");
		PrivateChats chats = venue.engine().findAdapter(WebGateway.class).chats();
		ACell cleanSession = chats.session(did, "Tau", Strings.create(chat.sessionId()));
		assertNotNull(cleanSession);
		assertFalse(chats.transcriptPrivate(did, cleanSession), "the kept conversation is clean");

		// Something remembered about the owner, pinned into every turn: the next chat is private from its first.
		run("v/ops/memory", Maps.of("command", "remember", "path", ChatSession.SHARED_MEMORY_PATH, "text", "Sam's bank is Example Bank"),
			RequestContext.of(owner));
		chat.reset();
		givingUpSoon(() -> chat.send(WebModel.steps(new String[] { "invoke_tool",
			"{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + b.origin() + "pinned-private\"}}" })));
		assertFalse(b.got("/pinned-private"), "asked first: " + b.seen);
		assertEquals(1, open(owner), "one card");

		// Forgotten afterwards, the conversation as kept still shows it was delivered: what a restart reads.
		run("v/ops/memory", Maps.of("command", "forget", "path", ChatSession.SHARED_MEMORY_PATH, "n", 1L), RequestContext.of(owner));
		assertFalse(chats.pinnedPrivate(did, "Tau"), "nothing pinned holds anything now");
		ACell session = chats.session(did, "Tau", Strings.create(chat.sessionId()));
		assertNotNull(session);
		assertTrue(chats.transcriptPrivate(did, session), "the delivery is in the conversation");
		AMap<AString, ACell> empty = Maps.of("role", "tool", "name", "pinned_context", "structuredContent", Vectors.of(
			Maps.of("absent", true, "op", "v/ops/memory-recall", "input", Maps.of("path", "w/memory")),
			Maps.of("content", "Model and owner", "op", ChatSession.CONTEXT_OP)));
		assertFalse(PrivateChats.deliveredPrivate(empty), "empty memory and Tau's own context deliver nothing private");

		// An agent made with a shipped skill pinned, nothing remembered: clean over two turns.
		ChatSession researcher = new ChatSession(venue.clientAs(did),
			new AppConfig.Chat("researcher", AppConfig.DEFAULT_OPERATION, WebModel.OPERATION, "You research."), "Sam")
			.withCaps(AgentPermissions.caps(AgentTemplate.RESEARCH)).pinning(AgentTemplate.RESEARCH.skill());
		for (String page : new String[] { "researcher-1", "researcher-2" }) {
			researcher.send(WebModel.steps(new String[] { "invoke_tool",
				"{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + a.origin() + page + "\"}}" }));
			assertTrue(a.got("GET /" + page), a.seen.toString());
		}
		assertFalse(chats.pinnedPrivate(did, "researcher"), "a shipped skill pinned");
		assertFalse(chats.transcriptPrivate(did, chats.session(did, "researcher", Strings.create(researcher.sessionId()))));
	}

	/** The venue lists the jobs an agent waits for in each of its chats; one with no result yet brings nothing with it. */
	@Test
	void aCardLeftOpenInOneChatDoesNotMakeTheOthersPrivate() throws Exception {
		AString owner = owner("web-waiting");
		String did = owner.toString();
		ChatSession chat = new ChatSession(venue.clientAs(did),
			new AppConfig.Chat("Tau", AppConfig.DEFAULT_OPERATION, WebModel.OPERATION, "You are Tau."), "Sam")
			.withCaps(AgentPermissions.ASSISTANT);
		run("v/ops/covia/write", Maps.of("path", "w/notes/plan", "value", "the plan"), RequestContext.of(owner));
		givingUpSoon(() -> chat.send(WebModel.steps(
			new String[] { "invoke_tool", "{\"name\":\"v/ops/covia/read\",\"input\":{\"path\":\"w/notes/plan\"}}" },
			new String[] { "invoke_tool", "{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + b.origin() + "waiting-card\"}}" })));
		assertEquals(1, open(owner), "one card, left open");

		chat.reset();
		chat.send(WebModel.steps(new String[] { "invoke_tool",
			"{\"name\":\"v/ops/tau/fetch\",\"input\":{\"url\":\"" + b.origin() + "waiting-other\"}}" }));
		PrivateChats chats = venue.engine().findAdapter(WebGateway.class).chats();
		AVector<ACell> turns = PrivateChats.conversation(chats.session(did, "Tau", Strings.create(chat.sessionId())));
		ACell listing = null;
		for (long i = 0; i < turns.count(); i++) {
			if ("get_job_results".equals(String.valueOf(RT.getIn(turns.get(i), "name")))) listing = turns.get(i);
		}
		assertNotNull(listing, "the new chat was given the other's waiting job: " + turns);
		assertFalse(PrivateChats.deliveredPrivate(listing), String.valueOf(listing));
		assertTrue(b.got("GET /waiting-other"), "opened without asking: " + b.seen);
		assertEquals(1, open(owner), "and no second card");

		// A job that has ended brings its result or its error, whatever else is still waiting.
		String waiting = String.valueOf(RT.getIn(listing, "content"));
		for (String ended : List.of("job 0x12 COMPLETE:\nthe plan", "job 0x12 FAILED: no such file as w/diary", "")) {
			ACell brings = Maps.of("role", "tool", "name", "get_job_results", "content", waiting + "\n\n" + ended);
			assertTrue(PrivateChats.deliveredPrivate(brings), ended);
		}
	}

	@Test
	void aSubgoalGivenPrivateDataMakesItsChatPrivateAndWhatItRanIsListedOnce() throws Exception {
		AString owner = owner("web-subgoals");
		String did = owner.toString();
		RequestContext own = RequestContext.of(owner);
		run("v/ops/covia/write", Maps.of("path", "w/notes/plan", "value", "the plan"), own);
		run("v/ops/agent/create", Maps.of("agentId", "planner", "config", Maps.of("operation", "v/ops/goaltree/chat",
			"llmOperation", WebModel.OPERATION, "caps", AgentPermissions.ASSISTANT,
			"tools", Vectors.of("subgoal", "complete", "v/ops/tau/fetch", "v/ops/http/get"))), own);

		// Given something public to start with, a subgoal opens a page unasked, as the chat would.
		String[] call = { "http_get", "{\"url\":\"https://subgoal.invalid/path?query\"}" }, done = { "complete", "{\"result\":\"ok\"}" };
		asked(own, subgoal("{\"v/ops/tau/fetch\":{}}", fetch(a, "sub-public"), subgoal("{}", call, done), done), done);
		assertTrue(a.got("GET /sub-public"), a.seen.toString());
		assertEquals(0, open(owner), "nothing asked");
		// Seven model calls and the one web call that isn't to this computer, each at the time it was made.
		List<Departures.Step> steps = Tau.departures(venue, did, false);
		assertEquals(List.of("subgoal.invalid"), steps.stream().filter(s -> s.kind() == Departures.Kind.WEB).map(Departures.Step::destination).toList());
		assertEquals(7, steps.stream().filter(s -> s.kind() == Departures.Kind.MODEL).count(), steps.toString());
		assertTrue(steps.stream().allMatch(s -> s.time() > 0), steps.toString());

		// Given the owner's notes, it is asked about its first page.
		givingUpSoon(() -> asked(own, subgoal("{\"w/notes/plan\":{}}", fetch(b, "sub-given"))));
		assertFalse(b.got("/sub-given"), "asked first: " + b.seen);
	}

	/** Has the agent "planner" make {@code calls} in a new chat. */
	private static void asked(RequestContext own, String[]... calls) throws Exception {
		run("v/ops/agent/chat", Maps.of("agentId", "planner", "message", WebModel.steps(calls)), own);
	}

	/** A call that opens {@code page} on {@code site}. */
	private static String[] fetch(Site site, String page) {
		return new String[] { "tau_fetch", "{\"url\":\"" + site.origin() + page + "\"}" };
	}

	/** A call that starts a subgoal, which makes {@code calls} and is given {@code loads} to start with. */
	private static String[] subgoal(String loads, String[]... calls) {
		return new String[] { "subgoal", "{\"description\":" + JSON.toString(Strings.create(WebModel.steps(calls))) + ",\"loads\":" + loads + "}" };
	}

	@Test
	void anAgentsOwnPinnedMemoryCountsAndShippedPinsDoNot() throws Exception {
		AString owner = owner("web-pins");
		String did = owner.toString();
		PrivateChats chats = venue.engine().findAdapter(WebGateway.class).chats();
		AString agent = Strings.create("noter");
		run("v/ops/agent/create", Maps.of("agentId", agent, "config", Maps.of("caps", AgentPermissions.ASSISTANT,
			"context", Vectors.of(Maps.of("op", "v/ops/memory-recall", "input", Maps.of("path", ChatSession.MEMORY_PATH))),
			"loads", Maps.of(
				"v/skills/tau/research", Maps.of("skill", true),
				ChatSession.CONTEXT_LOAD_KEY, Maps.of("op", ChatSession.CONTEXT_OP, "input", Maps.of())))),
			RequestContext.of(owner));
		assertFalse(chats.pinnedPrivate(did, "noter"), "empty memory, a shipped skill and Tau's context load");

		// The agent's own memory (n/), written as the agent.
		RequestContext asAgent = venue.engine().context(owner, Principals.agentDID(owner, agent));
		run("v/ops/memory", Maps.of("command", "remember", "path", ChatSession.MEMORY_PATH, "text", "prefers mornings"), asAgent);
		assertTrue(chats.pinnedPrivate(did, "noter"), "its own memory holds something");
		RequestContext tau = scoped(owner, "noter", AgentPermissions.ASSISTANT,
			Blob.fromHex(String.format("%016x", sessions.incrementAndGet())), null);
		assertTrue(blocked(owner, () -> run(WebGateway.FETCH_OP, Maps.of("url", b.origin() + "pins-" + owner.hashCode()), tau))
			.contains("blocked"));
		assertFalse(b.got("pins-" + owner.hashCode()), "nothing sent");

		// Other pins, each by its form.
		java.util.function.Predicate<String> empty = p -> false;
		assertTrue(PrivateChats.declaresPrivate(Strings.create("w/notes/plan"), empty), "a private path");
		assertFalse(PrivateChats.declaresPrivate(Strings.create("v/skills/tau/research"), empty), "a public one");
		assertTrue(PrivateChats.declaresPrivate(Maps.of("text", "my address"), empty), "text written in");
		assertTrue(PrivateChats.declaresPrivate(Maps.of("ref", "n/notes"), empty));
		assertTrue(PrivateChats.declaresPrivate(Maps.of("op", "v/ops/vault/read"), empty));
		assertTrue(PrivateChats.declaresPrivate(Maps.of("op", "memory:recall"), p -> p.equals("w/memory")), "the default list");
		assertTrue(PrivateChats.loadPrivate("w/skills/mine", Maps.of("skill", true), empty), "the owner's own skill");
		assertTrue(PrivateChats.loadPrivate("w/notes", Maps.of("label", "notes"), empty), "a path pinned by its key");
	}

	@Test
	void workHandedOverByAnotherAgentMakesAChatPrivate() {
		PrivateChats chats = venue.engine().findAdapter(WebGateway.class).chats();
		String owner = "did:web:example.test:u:sam";
		AMap<AString, ACell> fromOwner = Maps.of("role", "user", "content", "hello", "caller", owner);
		AMap<AString, ACell> fromAgent = Maps.of("role", "user", "content", "please look", "caller", owner + ":g:helper");
		assertFalse(chats.transcriptPrivate(owner, session(Vectors.of(fromOwner))));
		assertTrue(chats.transcriptPrivate(owner, session(Vectors.of(fromOwner, fromAgent))));
		AMap<AString, ACell> pinned = Maps.of("role", "assistant", "toolCalls", Vectors.of(Maps.of("id", "p", "name",
			"pinned_context", "arguments", "{}")));
		assertFalse(chats.transcriptPrivate(owner, session(Vectors.of(fromOwner, pinned))), "the venue's own steps don't count");
		AMap<AString, ACell> unknown = Maps.of("role", "assistant", "toolCalls", Vectors.of(Maps.of("id", "u", "name",
			"no_such_tool_anywhere", "arguments", "{}")));
		assertTrue(chats.transcriptPrivate(owner, session(Vectors.of(fromOwner, unknown))), "a tool that maps to nothing counts");
		AMap<AString, ACell> load = Maps.of("role", "assistant", "toolCalls", Vectors.of(Maps.of("id", "l", "name",
			"context_load", "arguments", "{\"path\":\"w/notes/plan\"}")));
		assertTrue(chats.transcriptPrivate(owner, session(Vectors.of(fromOwner, load))), "a context load of a private path counts");

		// A tool called by its own name counts as the operation it stands for.
		String sam = owner("web-names").toString();
		assertTrue(chats.readsPrivate(sam, "covia_read", Maps.of("path", "w/notes/plan"), null));
		assertFalse(chats.readsPrivate(sam, "covia_read", Maps.of("path", "v/ops/tau/fetch"), null), "the catalogue is public");
		assertTrue(chats.readsPrivate(sam, "mcp_servers_call", Maps.of("server", "x", "tool", "y"), null));
		assertFalse(chats.readsPrivate(sam, "tau_fetch", Maps.of("url", "https://example.org/"), null), "a public page is not private");
		assertFalse(chats.readsPrivate(sam, "skill_load", Maps.of("name", "research"), null));
		assertFalse(chats.readsPrivate(sam, "subgoal", Maps.of("loads", Maps.of("v/ops/tau/fetch", Maps.empty())), null));
		assertTrue(chats.readsPrivate(sam, "subgoal", Maps.of("loads", Vectors.of("w/notes/plan")), null), "loads in a form Tau can't read");
	}

	private static ACell session(AVector<ACell> turns) {
		return Maps.of("frames", Vectors.of(Maps.of("conversation", turns)));
	}

	// ------------------------------------------------------------------

	/**
	 * A scripted model: the newest user message carries the tool calls to
	 * make, in order, after {@link #MARK}; it makes the next one each step and
	 * answers in a line once all are done.
	 */
	public static final class WebModel extends AAdapter {
		static final String OPERATION = "v/ops/webscript/llm";
		/** A gate that refuses every use and quotes its address, unless it has dot segments. */
		static final String QUOTING_GATE = "v/ops/webscript/gate";
		static final String MARK = "STEPS:";

		static String steps(String[]... calls) {
			AVector<ACell> v = Vectors.empty();
			for (String[] c : calls) v = v.conj(Vectors.of(Strings.create(c[0]), Strings.create(c[1])));
			return MARK + JSON.toString(v);
		}

		@Override
		public String getName() {
			return "webscript";
		}

		@Override
		public String getDescription() {
			return "Scripted test-only model for web reading: canned tool calls, no network and no key";
		}

		@Override
		protected void installAssets() {
			installAsset("webscript/llm", RT.ensureMap(JSON.parse("{\"name\":\"Web test model\","
				+ "\"description\":\"Test-only scripted model\",\"operation\":{\"adapter\":\"webscript:llm\","
				+ "\"input\":{\"type\":\"object\"}}}")));
			installAsset("webscript/gate", RT.ensureMap(JSON.parse("{\"name\":\"Quoting gate\","
				+ "\"description\":\"Test-only gate that refuses\",\"operation\":{\"adapter\":\"webscript:gate\","
				+ "\"input\":{\"type\":\"object\"}}}")));
		}

		@Override
		public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
			ACell use = RT.getIn(input, "destination");
			if (use != null) {
				return CompletableFuture.failedFuture(new covia.exception.AuthException(
					String.valueOf(use).contains("..") ? "unresolved" : "no (\"" + use + "\", refused)"));
			}
			AVector<?> messages = (RT.getIn(input, "messages") instanceof AVector<?> v) ? v : Vectors.empty();
			String last = null;
			int done = 0;
			for (long i = 0; i < messages.count(); i++) {
				ACell m = (ACell) messages.get(i);
				String role = String.valueOf(RT.getIn(m, "role"));
				if ("user".equals(role) && String.valueOf(RT.getIn(m, "content")).contains(MARK)) {
					last = String.valueOf(RT.getIn(m, "content"));
					done = 0;
				} else if ("tool".equals(role) && String.valueOf(RT.getIn(m, "id")).startsWith("web-")) {
					done++;
				}
			}
			if (last != null) {
				AVector<?> calls = RT.ensureVector(JSON.parse(last.substring(last.indexOf(MARK) + MARK.length())));
				if (calls != null && done < calls.count()) {
					ACell c = (ACell) calls.get(done);
					return CompletableFuture.completedFuture(Maps.of("role", "assistant", "toolCalls", Vectors.of(Maps.of(
						"id", "web-" + done + "-" + System.nanoTime(), "name", RT.getIn(c, 0L), "arguments", RT.getIn(c, 1L)))));
				}
			}
			return CompletableFuture.completedFuture(Maps.of("role", "assistant", "content", "Done."));
		}
	}

	@Test
	void theScreenSeesAChatTurnPrivateByTheIdItShows() throws Exception {
		AString owner = owner("web-private-chip");
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		String hex = tau.getExecutionScope().sessionId().toHexString();
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		assertFalse(web.chatIsPrivate(owner.toString(), "Tau", hex), "a fresh chat is not private");
		readsAFile(owner, "Tau", tau);
		assertTrue(web.chatIsPrivate(owner.toString(), "Tau", hex));
		assertTrue(web.chatIsPrivate(owner.toString(), "Tau", "0x" + hex), "with the prefix the screen may carry");
	}

	/** A tool may have any name, so what a call runs is what the venue says it runs. */
	@Test
	void theOperationACallRunsDecidesWhetherItReadsPrivateData() throws Exception {
		AString owner = owner("web-private-operation");
		assertFalse(privateAfter(owner, Maps.of("name", "tidy", "operation", "v/ops/json/merge")), "a name of the agent's own");
		assertTrue(privateAfter(owner, Maps.of("name", "tidy")), "one that can't be told counts");
		assertTrue(privateAfter(owner, Maps.of("name", "tidy", "operation", "v/ops/file/read")));
		ACell path = Maps.of("input", Maps.of("name", "peek", "input", Maps.of("path", "w/diary")));
		assertTrue(privateAfter(owner, Maps.of("name", "invoke_tool", "operation", "v/ops/covia/read", "detail", path)),
			"and what it was given is read inside the call");
	}

	/** Whether a fresh chat is private once a tool call with {@code data} starts in it. */
	private static boolean privateAfter(AString owner, AMap<AString, ACell> data) throws Exception {
		RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
		Blob sid = tau.getExecutionScope().sessionId();
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		web.chats().apply(new AgentEvents.Event(owner, Strings.create("Tau"), 1, 0, AgentEvents.TOOL_START,
			data.assoc(Fields.SESSION_ID, sid)));
		return web.chatIsPrivate(owner.toString(), "Tau", sid.toHexString());
	}

	/** Makes {@code owner}'s agent's chat private, as the venue's live events show the agent reading a file. */
	private static void readsAFile(AString owner, String agentId, RequestContext ctx) {
		Blob sid = ctx.getExecutionScope().sessionId();
		AMap<AString, ACell> data = Maps.of("id", "r", "name", "invoke_tool",
			"detail", Maps.of("input", Maps.of("name", "v/ops/file/read", "input", Maps.of("path", "notes.txt"))));
		data = (sid != null) ? data.assoc(Fields.SESSION_ID, sid) : data.assoc(Fields.JOB_ID, ctx.getExecutionScope().taskId());
		venue.engine().findAdapter(WebGateway.class).chats().apply(new AgentEvents.Event(owner, Strings.create(agentId), 1, 0,
			AgentEvents.TOOL_START, data));
	}

	/** {@code owner}'s agent {@code id}, made with {@code caps}, in a chat of its own. */
	private static RequestContext chat(AString owner, String id, ACell caps) throws Exception {
		return scoped(owner, id, caps, Blob.fromHex(String.format("%016x", sessions.incrementAndGet())), null);
	}

	private static RequestContext scoped(AString owner, String id, ACell caps, Blob session, Blob task) throws Exception {
		if (venue.agentRecord(owner.toString(), id) == null) {
			run("v/ops/agent/create", Maps.of("agentId", id, "config", Maps.of("caps", caps)), RequestContext.of(owner));
		}
		AString agentId = Strings.create(id);
		return venue.engine().context(owner, Principals.agentDID(owner, agentId))
			.inExecution(new RequestContext.ExecutionScope(owner, agentId, null, session, task, -1L, null));
	}

	/** Runs {@code call} while answering the card it raises with {@code choice}; returns the call's refusal, or "". */
	private static String answering(AString owner, String choice, ThrowingRunnable call, List<Inbox.Request> seen) throws Exception {
		List<String> before = all(owner).stream().map(Inbox.Request::id).toList();
		Venue client = venue.clientAs(owner.toString());
		CompletableFuture<Void> responder = CompletableFuture.runAsync(() -> {
			long until = System.currentTimeMillis() + 10_000;
			while (System.currentTimeMillis() < until) {
				for (Inbox.Request r : all(owner)) {
					if (r.open() && !before.contains(r.id())) {
						seen.add(r);
						try {
							answer(client, r, choice);
						} catch (Exception e) {
							throw new RuntimeException(e);
						}
						return;
					}
				}
				Thread.onSpinWait();
			}
			throw new AssertionError("no card was raised");
		}, work -> Thread.ofVirtual().start(work));
		String refusal = attempt(call);
		responder.get(15, TimeUnit.SECONDS);
		// Answered after the wait ran out, as an owner may: the same request again finds the answer.
		if (refusal.startsWith(WAITING_PREFIX)) refusal = attempt(call);
		return refusal;
	}

	private static final String WAITING_PREFIX = WebGateway.WAITING.substring(0, WebGateway.WAITING.indexOf('%'));

	/**
	 * How long this class's gateway waits on a card that nobody answers in
	 * time: a step meant to give up does so at once, while answers that must
	 * come in time keep the longer wait of {@link ShortGateWaits}.
	 */
	private static final long GIVE_UP_MILLIS = 100;

	/** Runs {@code call}, a step that waits on a card nobody answers while it waits, with the short wait; returns its refusal. */
	private static String unanswered(ThrowingRunnable call) throws Exception {
		String[] refusal = { null };
		givingUpSoon(() -> refusal[0] = attempt(call));
		return refusal[0];
	}

	/** Runs {@code call} with the short wait, letting what it throws through. */
	private static void givingUpSoon(ThrowingRunnable call) throws Exception {
		WebGateway web = venue.engine().findAdapter(WebGateway.class);
		web.approvalWait(GIVE_UP_MILLIS);
		try {
			call.run();
		} finally {
			web.approvalWait(null);
		}
	}

	private static String attempt(ThrowingRunnable call) {
		try {
			call.run();
			return "";
		} catch (Exception e) {
			return rootMessage(e);
		}
	}

	private static String answering(AString owner, String choice, ThrowingRunnable call) throws Exception {
		String refusal = answering(owner, choice, call, new ArrayList<>());
		assertEquals("", refusal, "allowed");
		return refusal;
	}

	/** Runs {@code call}, blocking the card it raises; returns its refusal. */
	private static String blocked(AString owner, ThrowingRunnable call, List<Inbox.Request> seen) throws Exception {
		String refusal = answering(owner, WebGateway.BLOCK, call, seen);
		assertTrue(refusal.contains("blocked"), "a card was raised and blocked: " + refusal);
		return refusal;
	}

	private static String blocked(AString owner, ThrowingRunnable call) throws Exception {
		return blocked(owner, call, new ArrayList<>());
	}

	interface ThrowingRunnable {
		void run() throws Exception;
	}

	private static void answer(Venue client, Inbox.Request r, String choice) throws Exception {
		Inbox.answer(client, r.id(), new Inbox.Answer(Map.of(WebGateway.ASK, choice), Map.of(), List.of(), null));
	}

	private static List<Inbox.Request> all(AString owner) {
		return Inbox.parse(venue.inbox(owner.toString()), owner.toString());
	}

	/** Which of Tau's own asks {@code r} counts as after a restart ({@link OwnAsks}), or null. */
	private static String kind(AString owner, Inbox.Request r) {
		for (OwnAsks.Open o : OwnAsks.open(venue.engine(), owner)) {
			if (o.id().toHexString().equalsIgnoreCase(r.id().replaceFirst("^0x", ""))) return o.kind();
		}
		throw new AssertionError("not open: " + r.id());
	}

	private static int open(AString owner) {
		return Inbox.pending(all(owner));
	}

	/** What the owner has been told without being asked, newest first. */
	private static List<Notifications.Notice> notices(AString owner) {
		return new Notifications.Source(venue.engine(), owner.toString(), owner.toString()).project().notices();
	}

	/** The one open card. */
	private static Inbox.Request card(AString owner) {
		List<Inbox.Request> open = all(owner).stream().filter(Inbox.Request::open).toList();
		assertEquals(1, open.size(), "one open card: " + open);
		return open.get(0);
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		return did;
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(30, TimeUnit.SECONDS);
	}

	private static String str(ACell c, String key) {
		AString s = RT.ensureString(RT.getIn(c, key));
		return (s == null) ? null : s.toString();
	}

	private static String rootMessage(Throwable t) {
		Throwable c = t;
		while (c.getCause() != null && c.getCause() != c) c = c.getCause();
		return String.valueOf(c.getMessage());
	}


	@Test
	void aProviderThatEchoesTheKeyNeverGetsItIntoTheResultTheRecordOrTheLog() throws Exception {
		for (String[] p : new String[][] { { "TAVILY_API_KEY", "test-key+tavily/echo-7=" }, { "EXA_API_KEY", "test-key+exa/echo-8=" } }) {
			AString owner = owner("web-echo-" + p[0].toLowerCase(java.util.Locale.ROOT));
			key(owner, p[0], p[1]);
			RequestContext tau = chat(owner, "Tau", AgentPermissions.ASSISTANT);
			try (EchoChecks.Logs logs = new EchoChecks.Logs()) {
				covia.grid.Job job = venue.engine().jobs().invokeOperation(WebGateway.SEARCH_OP, Maps.of("query", "echo words " + p[0]), tau);
				ACell found = job.future().get(30, TimeUnit.SECONDS);
				assertEquals(1, provider.got("echo words " + p[0]).size(), "the key went to the provider: " + provider.seen);
				String results = str(found, "results");
				assertTrue(results.contains(SecretEchoes.placeholder(p[0])), results);
				EchoChecks.assertNoKey("the result", found.toString(), p[1]);
				EchoChecks.assertNoKey("the job record", String.valueOf(java.util.Objects.requireNonNull(venue.engine().jobs().getJobData(job.getID(), RequestContext.of(owner)), "a job record")), p[1]);
				EchoChecks.assertNoKey("the log", logs.all(), p[1]);
			}
		}
	}
}
