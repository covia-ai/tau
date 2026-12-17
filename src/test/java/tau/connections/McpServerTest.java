package tau.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import convex.core.data.Maps;
import tau.connections.McpServer.Kind;
import tau.connections.McpServer.Tool;

/**
 * The pure parts of MCP servers: where each tool's switch starts, how a
 * refresh keeps the owner's choices, which addresses are accepted, the
 * names and secrets a server gets, its stored form, and what a pasted
 * configuration becomes.
 */
class McpServerTest {

	private static Tool tool(String name, Boolean ro, Boolean destructive) {
		boolean on = McpServer.defaultOn(McpServer.kind(name, ro, destructive));
		return new Tool(name, null, "d", ro, destructive, on, false, Maps.of("type", "object"));
	}

	@Test
	void hintsComeFirstThenTheName() {
		assertEquals(Kind.READS, McpServer.kind("do_thing", true, null), "readOnlyHint");
		assertEquals(Kind.CHANGES, McpServer.kind("list_things", true, true), "destructive wins over read-only");
		assertEquals(Kind.CHANGES, McpServer.kind("list_things", false, null), "a server that says it changes things");
		assertEquals(Kind.CHANGES, McpServer.kind("get_or_delete", null, true));
		assertEquals(Kind.READS, McpServer.kind("list_issues", null, null));
		assertEquals(Kind.READS, McpServer.kind("searchCode", null, null), "camelCase");
		assertEquals(Kind.CHANGES, McpServer.kind("create-issue", null, null));
		assertEquals(Kind.CHANGES, McpServer.kind("sendMessage", null, null));
		assertEquals(Kind.UNKNOWN, McpServer.kind("frobnicate", null, null));
		assertTrue(McpServer.defaultOn(Kind.READS));
		assertFalse(McpServer.defaultOn(Kind.CHANGES));
		assertFalse(McpServer.defaultOn(Kind.UNKNOWN), "unclear starts off");
	}

	@Test
	void aRefreshKeepsTheOwnersChoicesUntilATookStopsReading() {
		List<Tool> first = McpServer.merge(List.of(), List.of(tool("list_a", true, null), tool("delete_b", null, true),
			tool("odd", null, null)));
		assertTrue(first.get(0).on());
		assertFalse(first.get(1).on());
		assertFalse(first.get(2).on());
		List<Tool> chosen = List.of(first.get(0).switched(false), first.get(1).switched(true), first.get(2));
		List<Tool> again = McpServer.merge(chosen, List.of(tool("list_a", true, null), tool("delete_b", null, true),
			tool("odd", null, null), tool("list_new", true, null)));
		assertFalse(again.get(0).on(), "switched off by the owner, kept off");
		assertTrue(again.get(1).on(), "switched on by the owner, kept on");
		assertTrue(again.get(3).on(), "a new reading tool starts on");
		List<Tool> changed = McpServer.merge(chosen, List.of(tool("list_a", false, null), tool("delete_b", null, true)));
		assertFalse(changed.get(0).on(), "a tool that stops saying it reads goes off");
		assertEquals(2, changed.size(), "a tool the server dropped is gone");
	}

	@Test
	void aToolThatWasOffStaysOffWhateverTheServerSaysNext() {
		List<Tool> first = McpServer.merge(List.of(), List.of(tool("delete_b", null, true), tool("odd", null, null),
			tool("list_c", true, null)));
		List<Tool> chosen = List.of(first.get(0).switched(false), first.get(1), first.get(2).switched(false));
		// The server now claims each only reads: an off switch is the owner's, not the server's to undo.
		List<Tool> flipped = McpServer.merge(chosen, List.of(tool("delete_b", true, false), tool("odd", true, null),
			tool("list_c", true, null)));
		assertFalse(flipped.get(0).on(), "switched off by the owner, kept off when its hints change");
		assertTrue(flipped.get(0).chosen());
		assertFalse(flipped.get(1).on(), "off from the start, kept off when it starts claiming to read");
		assertFalse(flipped.get(2).on());
	}

	@Test
	void aToolTheOwnerSwitchedOffStaysOffThroughAListingThatMissesIt() {
		List<Tool> first = McpServer.merge(List.of(), List.of(tool("list_a", true, null), tool("list_b", true, null)));
		List<Tool> chosen = List.of(first.get(0).switched(false), first.get(1));
		// One listing leaves list_a out (a flaky listing, too many pages, a tool behind a session).
		List<Tool> missing = McpServer.merge(chosen, List.of(tool("list_b", true, null)));
		Tool kept = missing.stream().filter(t -> t.name().equals("list_a")).findFirst().orElse(null);
		assertNotNull(kept, "the owner's off choice is kept");
		assertFalse(kept.on());
		List<Tool> back = McpServer.merge(missing, List.of(tool("list_a", true, null), tool("list_b", true, null)));
		assertEquals(List.of("list_a", "list_b"), back.stream().map(Tool::name).toList());
		assertFalse(back.get(0).on(), "back in the listing, still off");
		assertTrue(back.get(0).chosen());
	}

	@Test
	void addressesAreHttpsOrThisComputer() {
		assertEquals("https://mcp.example.com/mcp", McpServer.checkUrl("https://MCP.example.com"));
		assertEquals("https://mcp.example.com/v1/x?a=b", McpServer.checkUrl(" https://mcp.example.com/v1/x?a=b "));
		assertEquals("http://localhost:8080/mcp", McpServer.checkUrl("http://localhost:8080/mcp"));
		assertEquals("http://127.0.0.1:9/mcp", McpServer.checkUrl("http://127.0.0.1:9"));
		for (String bad : List.of("", "mcp.example.com", "http://mcp.example.com/mcp", "ftp://x.example/",
			"https://user:pw@mcp.example.com/", "https://mcp.example.com/#x", "https://10.0.0.4/mcp",
			"https://192.168.1.2/mcp", "https://169.254.169.254/mcp", "file:///etc/passwd")) {
			assertThrows(IllegalArgumentException.class, () -> McpServer.checkUrl(bad), bad);
		}
	}

	@Test
	void namesAndSecrets() {
		assertEquals("my-tools-2", McpServer.slug("  My Tools #2! "));
		assertEquals("", McpServer.slug("!!!"));
		assertTrue(McpServer.validName("hugging-face"));
		assertFalse(McpServer.validName("Hugging Face"));
		assertEquals("MCP_HUGGING_FACE", McpServer.secretName("hugging-face"));
		for (Platform p : Catalogue.get().platforms()) {
			for (String s : p.secretNames()) assertFalse(s.startsWith("MCP_"), "no platform secret looks like a server's: " + s);
		}
	}

	@Test
	void theStoredFormRoundTrips() {
		McpServer s = new McpServer("stub", "Stub", "https://mcp.example.com/mcp", "MCP_STUB", "Stub tools", "1.0",
			List.of(tool("list_a", true, null).switched(false), tool("delete_b", null, true)), true, 42L);
		assertEquals(s, McpServer.fromCell(s.toCell()));
		assertNull(McpServer.fromCell(Maps.of("name", "Not A Name", "url", "https://x.example/")));
		assertEquals(0, s.onCount());
		assertEquals(1, s.switched("delete_b", true).onCount());
	}

	@Test
	void serverTextIsCleaned() {
		assertEquals("a b", McpServer.clean("a\n\u0000b", 10));
		assertEquals("abcd…", McpServer.clean("abcdefgh", 5));
		assertNull(McpServer.clean("   ", 5));
	}

	@Test
	void anImportKeepsRemoteServersAndListsLocalOnes() {
		String config = """
			{ "mcpServers": {
			    "Remote Tools": { "url": "https://mcp.example.com/mcp", "headers": { "Authorization": "Bearer abc-123" } },
			    "open": { "type": "http", "url": "https://open.example.com" },
			    "files": { "command": "npx", "args": ["-y", "some-server", "/home/me"], "env": { "SECRET": "s3cret" } },
			    "plain": { "url": "http://mcp.example.com/mcp" },
			    "placeholder": { "url": "https://p.example.com/mcp", "headers": { "Authorization": "Bearer ${env:TOKEN}" } },
			    "apikey": { "url": "https://k.example.com/mcp", "headers": { "X-API-Key": "k" } }
			} }""";
		List<McpConfigImport.Entry> found = McpConfigImport.parse(config);
		assertEquals(6, found.size());
		java.util.Map<String, McpConfigImport.Entry> by = new java.util.HashMap<>();
		for (McpConfigImport.Entry e : found) by.put(e.key(), e);
		McpConfigImport.Entry remote = by.get("Remote Tools");
		assertTrue(remote.addable());
		assertEquals("remote-tools", remote.name());
		assertEquals("abc-123", remote.token(), "the token moves to the server's secret");
		assertFalse(remote.toString().contains("abc-123"), "never shown");
		assertTrue(by.get("open").addable());
		assertNull(by.get("open").token());
		assertEquals("https://open.example.com/mcp", by.get("open").url());
		McpConfigImport.Entry local = by.get("files");
		assertEquals(McpConfigImport.Kind.LOCAL, local.kind());
		assertFalse(local.addable(), "a local server is never added or run");
		assertNull(local.url());
		assertNull(local.token());
		assertFalse(local.toString().contains("s3cret") || local.toString().contains("npx"), "its command and env are not kept");
		assertFalse(by.get("plain").addable(), "plain http to another computer");
		assertFalse(by.get("placeholder").addable(), "a placeholder token");
		assertFalse(by.get("apikey").addable(), "a header Tau doesn't send");

		assertEquals(1, McpConfigImport.parse("{\"servers\": {\"a\": {\"url\": \"https://a.example/mcp\"}}}").size());
		assertThrows(IllegalArgumentException.class, () -> McpConfigImport.parse("not json"));
		assertThrows(IllegalArgumentException.class, () -> McpConfigImport.parse("{\"other\": 1}"));
	}
}
