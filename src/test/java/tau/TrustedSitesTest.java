package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.venue.Config;

/**
 * The trusted-sites list the Web reading tab changes: a site typed on screen
 * is a site name alone (no scheme, path, credentials, wildcard, IP address or
 * port), and the changes are kept beside config.json, whose own list and
 * comments stay as written. The list in force is config.json's, less what was
 * removed on screen, plus what was added; a hand edit to config.json still
 * shows up, and a file Tau can't read trusts nothing.
 */
class TrustedSitesTest {

	@TempDir
	Path home;

	@Test
	void aSiteNameIsAccepted() {
		for (String ok : List.of("docs.python.org", "en.wikipedia.org", "Docs.Python.ORG", "bücher.example", "a-b.co.uk",
			"docs.python.org.")) {
			assertNull(TrustedSites.problem(ok), ok);
		}
		assertEquals("docs.python.org", TrustedSites.normalise("Docs.Python.ORG"));
		assertEquals("xn--bcher-kva.example", TrustedSites.normalise("bücher.example"));
		assertEquals("docs.python.org", TrustedSites.normalise(" docs.python.org. "));
	}

	@Test
	void pathsSchemesCredentialsWildcardsIpLiteralsAndPortsAreRefused() {
		assertEquals(TrustedSites.EMPTY, TrustedSites.problem("  "));
		assertEquals(TrustedSites.NOT_A_NAME, TrustedSites.problem("https://docs.python.org"));
		assertEquals(TrustedSites.NOT_A_NAME, TrustedSites.problem("docs.python.org/3/"));
		assertEquals(TrustedSites.NOT_A_NAME, TrustedSites.problem("docs.python.org?q=1"));
		assertEquals(TrustedSites.NOT_A_NAME, TrustedSites.problem("docs python.org"));
		assertEquals(TrustedSites.CREDENTIALS, TrustedSites.problem("user:pass@docs.python.org"));
		assertEquals(TrustedSites.CREDENTIALS, TrustedSites.problem("me@example.org"));
		assertEquals(TrustedSites.WILDCARD, TrustedSites.problem("*.python.org"));
		assertEquals(TrustedSites.WILDCARD, TrustedSites.problem("docs.*.org"));
		assertEquals(TrustedSites.PORT, TrustedSites.problem("docs.python.org:443"));
		for (String ip : List.of("127.0.0.1", "10.0.0.8", "2130706433", "0x7f000001", "0x7f.1", "[::1]", "::1",
			"fe80::1", "192.168.1.1.")) {
			assertEquals(TrustedSites.IP, TrustedSites.problem(ip), ip);
		}
		assertEquals(TrustedSites.SHORT, TrustedSites.problem("localhost"));
		assertEquals(TrustedSites.SHORT, TrustedSites.problem("intranet"));
		assertEquals(TrustedSites.INVALID, TrustedSites.problem("-bad.example.org"));
		assertEquals(TrustedSites.INVALID, TrustedSites.problem("docs..python.org"));
		assertEquals(TrustedSites.INVALID, TrustedSites.problem("under_score.example.org"));
	}

	@Test
	void changesAreKeptBesideConfigJsonAndAHandEditStillShows() throws Exception {
		AMap<AString, ACell> configured = venue("en.wikipedia.org", "docs.python.org");
		TrustedSites sites = new TrustedSites(home, configured);
		assertEquals(List.of("en.wikipedia.org", "docs.python.org"), sites.list());

		assertEquals(List.of("en.wikipedia.org", "docs.python.org", "developer.mozilla.org"), sites.add("developer.mozilla.org"));
		assertEquals(List.of("docs.python.org", "developer.mozilla.org"), sites.remove("en.wikipedia.org"));
		String kept = Files.readString(home.resolve(TrustedSites.FILE));
		assertTrue(kept.contains("developer.mozilla.org") && kept.contains("en.wikipedia.org"), kept);

		// What the launch reads: config.json's list with the changes over it.
		AMap<AString, ACell> launched = TrustedSites.apply(configured, home);
		assertEquals("[\"docs.python.org\",\"developer.mozilla.org\"]",
			JSON.toString(RT.getIn(launched, Config.ADAPTERS, WebGateway.NAME, "trustedSites")));

		// A hand edit to config.json shows up at the next launch; what was removed on screen stays removed.
		AMap<AString, ACell> edited = venue("en.wikipedia.org", "docs.python.org", "peps.python.org");
		assertEquals(List.of("docs.python.org", "peps.python.org", "developer.mozilla.org"),
			new TrustedSites(home, edited).list());

		// Adding back a removed config.json site undoes the removal rather than listing it twice.
		assertEquals(List.of("en.wikipedia.org", "docs.python.org", "developer.mozilla.org"), sites.add("en.wikipedia.org"));
		assertEquals(List.of("en.wikipedia.org", "docs.python.org"), sites.remove("developer.mozilla.org"));
	}

	@Test
	void withNoChangesTheLaunchConfigIsAsWritten() {
		AMap<AString, ACell> configured = venue("en.wikipedia.org");
		assertEquals(configured, TrustedSites.apply(configured, home));
	}

	@Test
	void aFileTauCantReadTrustsNothing() throws Exception {
		Files.writeString(home.resolve(TrustedSites.FILE), "[not an object");
		AMap<AString, ACell> launched;
		try (ExpectedLogs.Scope quiet = ExpectedLogs.warn(TrustedSites.class, "Couldn't read")) {
			launched = TrustedSites.apply(venue("en.wikipedia.org"), home);
		}
		assertEquals("[]", JSON.toString(RT.getIn(launched, Config.ADAPTERS, WebGateway.NAME, "trustedSites")));
	}

	@Test
	void namesSharedByManyUnrelatedSitesAreRefusedOnScreen() {
		assertEquals("co.uk is shared by many sites run by different people. Add the exact site instead, for example docs.example.co.uk.",
			TrustedSites.problem("co.uk"));
		assertEquals("github.io is shared by many sites run by different people. Add the exact site instead, for example yourname.github.io.",
			TrustedSites.problem("GitHub.io"));
		for (String broad : List.of("com.au", "org.uk", "ac.jp", "nhs.uk", "vercel.app", "s3.amazonaws.com", "amazonaws.com",
			"pages.dev", "ngrok-free.app", "blogspot.com", "trycloudflare.com")) {
			String why = TrustedSites.problem(broad);
			assertTrue(why != null && why.startsWith(broad + " is shared by many sites"), broad + ": " + why);
			assertFalse(why.contains("\u2014"), "no em dash");
		}
		for (String ok : List.of("bbc.co.uk", "myname.github.io", "docs.myname.github.io", "abc.com.au", "github.com",
			"my-app.vercel.app")) {
			assertNull(TrustedSites.problem(ok), ok);
		}
	}

	@Test
	void aSiteUnderASharedHostCoversOnlyItselfAndItsOwnSubdomains() {
		List<String> list = List.of("myname.github.io");
		assertTrue(WebRules.trusted("myname.github.io", list));
		assertTrue(WebRules.trusted("docs.myname.github.io", list));
		assertFalse(WebRules.trusted("other.github.io", list));
		assertFalse(WebRules.trusted("github.io", list));
		assertTrue(WebRules.trusted("www.bbc.co.uk", List.of("bbc.co.uk")));
		assertFalse(WebRules.trusted("evil.co.uk", List.of("bbc.co.uk")));
	}

	@Test
	void aSharedNameInConfigJsonOrTheFileBesideItIsDroppedWithAWarning() throws Exception {
		AMap<AString, ACell> configured = venue("en.wikipedia.org", "co.uk", "https://github.io/", "*.vercel.app", "bbc.co.uk");
		AMap<AString, ACell> launched;
		try (ExpectedLogs.Scope quiet = ExpectedLogs.warn(TrustedSites.class, "Not trusting")) {
			launched = TrustedSites.apply(configured, home);
		}
		assertEquals("[\"en.wikipedia.org\",\"bbc.co.uk\"]",
			JSON.toString(RT.getIn(launched, Config.ADAPTERS, WebGateway.NAME, "trustedSites")));
		assertEquals(List.of("en.wikipedia.org", "bbc.co.uk"), new TrustedSites(home, configured).list(), "nor shown on screen");

		// A hand edit to the file beside config.json is checked the same way.
		Files.writeString(home.resolve(TrustedSites.FILE), "{\"added\":[\"netlify.app\",\"myname.github.io\"],\"removed\":[]}");
		try (ExpectedLogs.Scope quiet = ExpectedLogs.warn(TrustedSites.class, "Not trusting")) {
			launched = TrustedSites.apply(venue("en.wikipedia.org"), home);
		}
		assertEquals("[\"en.wikipedia.org\",\"myname.github.io\"]",
			JSON.toString(RT.getIn(launched, Config.ADAPTERS, WebGateway.NAME, "trustedSites")));
	}

	private static AMap<AString, ACell> venue(String... sites) {
		StringBuilder b = new StringBuilder("{\"adapters\":{\"tauweb\":{\"trustedSites\":[");
		for (int i = 0; i < sites.length; i++) b.append(i > 0 ? "," : "").append('"').append(sites[i]).append('"');
		b.append("],\"searchUrl\":\"https://search.example/rss?q={query}\"}}}");
		return RT.ensureMap(JSON.parse(b.toString()));
	}
}
