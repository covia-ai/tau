package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.util.List;

import org.junit.jupiter.api.Test;

import convex.core.data.Maps;

/**
 * The rules on a web address, with no venue: what may be opened at all,
 * which site it is on, what looks long or encoded, what is trusted, when a
 * private chat asks, and how the card shows what will be sent.
 */
class WebRulesTest {

	@Test
	void onlyPlainWebAddressesAreOpened() {
		assertEquals("https://example.org/a?b=1", WebRules.address("https://Example.ORG/a?b=1#frag").toString(),
			"the fragment never leaves, the host is lower case");
		assertEquals("https://example.org/", WebRules.address("https://example.org").toString());
		for (String bad : List.of("ftp://example.org/", "file:///etc/hosts", "javascript:alert(1)", "https://user:pw@example.org/",
			"https://example.org@evil.example/", "not a url", "")) {
			assertThrows(RuntimeException.class, () -> WebRules.address(bad), bad);
		}
		assertTrue(WebRules.address("https://bücher.example/straße").toString().startsWith("https://xn--bcher-kva.example/stra%C3%9Fe"),
			"what is shown is what is sent, in ASCII: " + WebRules.address("https://bücher.example/straße"));
	}

	@Test
	void aSiteIsItsHostAndAnyPort() {
		assertEquals("example.org", WebRules.site(URI.create("https://example.org/x")));
		assertEquals("localhost:8080", WebRules.site(URI.create("http://localhost:8080/x")));
	}

	@Test
	void longOrEncodedAddressesAreSpotted() {
		assertNull(WebRules.suspicious(URI.create("https://en.wikipedia.org/wiki/Lattice_(order)")));
		assertNull(WebRules.suspicious(URI.create("https://example.org/news/2026/12/an-ordinary-article?page=2")));
		assertNotNull(WebRules.suspicious(URI.create("https://example.org/?q=" + "a".repeat(101))), "a long query");
		assertNotNull(WebRules.suspicious(URI.create("https://example.org/" + "b".repeat(101))), "a long path");
		assertNotNull(WebRules.suspicious(URI.create("https://example.org/x?d=SGVsbG8gV29ybGQgc2VjcmV0IGRhdGE1")), "base64-like");
		assertNotNull(WebRules.suspicious(URI.create("https://example.org/x?d=deadbeefcafe0123456789abcdef")), "hex-like");
		assertNotNull(WebRules.suspicious(URI.create("https://example.org/x?d=%41%42%43%44%45%46")), "many escapes");
		assertNull(WebRules.suspicious(URI.create("https://example.org/search?q=two%20words")), "a few escapes are normal");
	}

	@Test
	void trustedSitesCoverTheirSubdomains() {
		List<String> trusted = List.of("example.org", "https://docs.example.com/", "localhost:9000", " ");
		assertTrue(WebRules.trusted("example.org", trusted));
		assertTrue(WebRules.trusted("www.example.org", trusted));
		assertTrue(WebRules.trusted("docs.example.com", trusted));
		assertFalse(WebRules.trusted("example.com", trusted));
		assertFalse(WebRules.trusted("notexample.org", trusted));
		assertTrue(WebRules.trusted("localhost:9000", trusted));
		assertFalse(WebRules.trusted("localhost:9001", trusted));
		assertFalse(WebRules.trusted("example.org", null));
	}

	@Test
	void whenAPrivateChatAsks() {
		URI plain = URI.create("https://example.org/page");
		URI odd = URI.create("https://example.org/?q=" + "x".repeat(150));
		assertNull(WebRules.mustAsk(false, plain, false, false), "a clean chat never asks");
		assertNull(WebRules.mustAsk(false, odd, false, false), "not even for a long address");
		assertNotNull(WebRules.mustAsk(true, plain, false, false), "a new site asks");
		assertNull(WebRules.mustAsk(true, plain, true, false), "a trusted site doesn't");
		assertNull(WebRules.mustAsk(true, plain, false, true), "nor one this chat has used");
		assertNotNull(WebRules.mustAsk(true, odd, true, true), "a long address asks even there");
	}

	@Test
	void theCardHidesNothing() {
		assertEquals("https://example.org/a", WebRules.visible("https://example.org/a"));
		assertEquals("abc\\u{202E}def\\u{200B}x\\u{A}y", WebRules.visible("abc‮def​x\ny"));
		assertEquals("two words", WebRules.visible("two words"));
	}

	@Test
	void leftThisComputerListsEachPageByHostAndEachSearchBySearchHost() {
		Departures.Lookup lookup = new Departures.Lookup() {
			public String toolServerUrl(boolean venue, String name) {
				return null;
			}

			public String toolOperation(String toolName) {
				return null;
			}

			public String searchHost() {
				return "search.example";
			}
		};
		Departures.Where page = Departures.classify(WebGateway.FETCH_OP, Maps.of("url", "https://docs.example.org/a?q=private"), lookup);
		assertEquals(Departures.Kind.WEB, page.kind());
		assertEquals("docs.example.org", page.destination(), "the host only");
		Departures.Where search = Departures.classify(WebGateway.SEARCH_OP, Maps.of("query", "my words"), lookup);
		assertEquals("search.example", search.destination(), "the search site, never the words");
		assertNull(Departures.classify(WebGateway.FETCH_OP, Maps.of("url", "http://localhost:8080/"), lookup), "this computer");

		// From a conversation: a page read is listed; one waiting, blocked or refused with nobody to ask is not.
		convex.core.data.AVector<convex.core.data.ACell> turns = convex.core.data.Vectors.empty();
		String[][] calls = { { "a", "https://one.example/", "<page>" },
			{ "b", "https://two.example/", String.format(WebGateway.BLOCKED, "two.example") },
			{ "c", "https://three.example/", String.format(WebGateway.WAITING, "opening three.example") },
			{ "d", "https://four.example/", String.format(WebGateway.UNATTENDED, "opening four.example") },
			// Redirected: each hop's host, in order; and a refusal at a later hop still lists what went before.
			{ "e", "https://five.example/", "{redirects " + String.format(WebGateway.REDIRECTED, "five.example, cdn.example, localhost") + "}" },
			{ "f", "https://six.example/", "The owner blocked opening a page on seven.example in this chat. "
				+ String.format(WebGateway.OPENED, "six.example, mid.example") } };
		for (String[] c : calls) {
			turns = turns.conj(Maps.of("role", "assistant", "source", "toolOutcome", "toolCalls", convex.core.data.Vectors.of(
				Maps.of("id", c[0], "name", "invoke_tool", "arguments", Maps.of("name", WebGateway.FETCH_OP, "input", Maps.of("url", c[1]))))));
			// A page's result is a map, which Covia keeps under structuredContent; a refusal is text.
			turns = turns.conj(c[2].startsWith("{redirects ") ? Maps.of("role", "tool", "id", c[0], "structuredContent",
				Maps.of("site", "cdn.example", "redirects", c[2].substring("{redirects ".length(), c[2].length() - 1)))
				: Maps.of("role", "tool", "id", c[0], "content", c[2]));
		}
		var record = Maps.of("sessions", Maps.of("s1", Maps.of("frames", convex.core.data.Vectors.of(Maps.of("conversation", turns)))));
		List<String> hosts = Departures.fromAgent("Tau", record, lookup).stream().map(Departures.Step::destination).toList();
		assertEquals(List.of("one.example", "five.example", "cdn.example", "six.example", "mid.example"), hosts,
			"a page, then each hop's host off this computer, in order");
	}

	@Test
	void whatCountsAsPrivate() {
		assertTrue(PrivateChats.privateOperation("v/ops/file/read", Maps.of("path", "notes.txt")));
		assertTrue(PrivateChats.privateOperation("v/ops/vault/read", Maps.empty()));
		assertTrue(PrivateChats.privateOperation("v/ops/memory", Maps.empty()));
		assertTrue(PrivateChats.privateOperation("v/ops/http/get", Maps.of("url", "https://api.github.com/")));
		assertTrue(PrivateChats.privateOperation("v/ops/mcp-servers/call", Maps.empty()));
		assertFalse(PrivateChats.privateOperation("v/ops/mcp-servers/tools", Maps.empty()));
		assertTrue(PrivateChats.privateOperation("v/ops/hitl/list", Maps.empty()), "the Inbox");
		assertFalse(PrivateChats.privateOperation("v/ops/hitl/request", Maps.empty()), "asking the owner");
		assertTrue(PrivateChats.privateOperation("v/ops/social/room/read", Maps.empty()));
		assertTrue(PrivateChats.privateOperation("o/mcp/gh/search", Maps.empty()));
		assertTrue(PrivateChats.privateOperation("v/ops/covia/read", Maps.of("path", "w/notes")));
		assertTrue(PrivateChats.privateOperation("v/ops/covia/read", Maps.of("path", "h/")), "the Inbox by path");
		assertFalse(PrivateChats.privateOperation("v/ops/covia/read", Maps.of("path", "v/ops/tau/fetch")));
		assertFalse(PrivateChats.privateOperation("v/ops/covia/write", Maps.of("path", "w/notes", "value", "x")));
		assertFalse(PrivateChats.privateOperation("v/ops/tau/fetch", Maps.of("url", "https://example.org/")));
		assertFalse(PrivateChats.privateOperation("v/ops/tau/search", Maps.of("query", "x")));
		assertFalse(PrivateChats.privateOperation("v/ops/skills/list", Maps.empty()));
	}
}
