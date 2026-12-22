package tau.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.lang.RT;
import convex.core.util.JSON;
import tau.Discord;
import tau.Tau;
import tau.TauSkillsAdapter;

/**
 * The shipped catalogue is whole and safe: every card's group exists, every
 * host is a bare HTTPS host, every Test call stays on its platform's host,
 * every secret is one the platform's skill (Covia's or Tau's) reads, every
 * skill named is shipped, and the secret values come out in the form each
 * skill expects. That every provider Covia lists has a card is
 * {@code tau.ConnectionsCoverageTest}, on a venue.
 */
class CatalogueTest {

	private final Catalogue cat = Catalogue.get();

	@Test
	void everyCardHasAKnownGroupAndAUniqueId() {
		Set<String> ids = new HashSet<>();
		for (Platform p : cat.platforms()) {
			assertTrue(ids.add(p.id()), "unique id " + p.id());
			assertNotNull(cat.group(p.group()), p.id() + " group " + p.group());
			assertNotNull(p.name(), p.id());
			assertNotNull(p.does(), p.id());
		}
		assertEquals(6, cat.popular().size());
		cat.popular().forEach(p -> assertNotNull(p, "a popular id names a platform"));
		for (Catalogue.Group g : cat.groups()) {
			assertTrue(cat.platforms().stream().anyMatch(p -> p.group().equals(g.id())), g.id() + " has a card");
		}
	}

	@Test
	void everyTokenPlatformIsCompleteAndItsTestStaysOnItsHost() throws Exception {
		for (Platform p : cat.platforms()) {
			if (!p.pastes()) continue;
			assertFalse(p.fields().isEmpty(), p.id());
			assertFalse(p.secrets().isEmpty(), p.id());
			assertNotNull(p.test(), p.id() + " has a Test");
			assertNotNull(p.scopes(), p.id());
			assertTrue(p.prompts().size() >= 2 && p.prompts().size() <= 3, p.id() + " has 2 or 3 prompts");
			assertTrue(URI.create(p.tokenUrl()).getScheme().equals("https"), p.id() + " token page is HTTPS");
			assertTrue(p.fields().stream().anyMatch(Platform.Field::secret), p.id() + " has a field typed as secret");
			for (Platform.Secret s : p.secrets()) assertTrue(Tau.validSecretName(s.name()), s.name());
			String host;
			if (p.siteBased()) {
				assertNull(p.host(), p.id() + " has a site, not a fixed host");
				assertTrue(p.site().suffix().startsWith("."), p.id());
				assertTrue(p.fields().stream().anyMatch(Platform.Field::site), p.id() + " asks for its site");
				host = p.siteHost("example");
			} else {
				host = p.host();
				assertTrue(host.matches("[a-z0-9.-]+\\.[a-z]+"), p.id() + " host is a bare name: " + host);
			}
			Map<String, String> stored = new HashMap<>();
			for (String n : p.secretNames()) stored.put(n, "test-token-123");
			String path = p.withSecrets(p.test().path(), stored);
			assertTrue(path.startsWith("/") && !path.startsWith("//") && !path.contains("@"), p.id() + " path " + path);
			URI uri = new URI("https://" + host + path);
			assertEquals(host, uri.getHost(), p.id() + " test stays on its host");
			assertEquals("https", uri.getScheme());
			assertTrue(p.test().method().equals("GET") || p.test().method().equals("POST"), p.id());
		}
	}

	@Test
	void everySecretIsOneItsSkillReadsAndEverySkillIsShipped() throws Exception {
		for (Platform p : cat.platforms()) {
			if (p.route() == Platform.Route.SIGN_IN) {
				assertTrue(p.secrets().isEmpty() && p.test() == null, p.id() + ": a sign-in card has no secret or Test yet");
				continue;
			}
			if (p.route() == Platform.Route.TAB) {
				assertEquals(List.of(Discord.TOKEN_SECRET), p.secretNames(), "the Discord card follows the Discord tab's secret");
				continue;
			}
			// One consumer each: a skill, or Tau's web gateway for a web search provider.
			assertTrue(p.usedBy() == null || p.webSearch(), p.id() + " has a known consumer: " + p.usedBy());
			if (p.webSearch()) {
				assertNull(p.skill(), p.id() + ": a web search key is used by Tau's gateway, not a skill");
				assertNull(p.core(), p.id());
				assertFalse(p.siteBased(), p.id() + " has one fixed host");
				assertEquals(1, p.secretNames().size(), p.id() + " stores one key");
				continue;
			}
			assertNotNull(p.skill(), p.id() + " names its skill");
			List<String> alternatives = new ArrayList<>();
			ACell skill;
			if (p.skill().startsWith(TauSkillsAdapter.SKILLSET + "/")) {
				assertTrue(TauSkillsAdapter.SHIPPED.contains(p.skill()), p.id() + " skill is shipped: " + p.skill());
				skill = resource("/tau/skills/" + p.skill().substring(p.skill().lastIndexOf('/') + 1) + ".json");
			} else {
				assertEquals("v/skills/connections/" + p.core(), p.skill(), p.id());
				skill = resource("/skills/" + p.core() + ".json");
			}
			for (ACell a : (AVector<?>) RT.getIn(skill, "connection", "auth", "alternatives")) alternatives.add(a.toString());
			for (String n : p.secretNames()) {
				assertTrue(alternatives.contains("s/" + n), p.id() + ": " + n + " is one of " + alternatives);
			}
			if (p.core() != null && !p.skill().endsWith("/" + p.core())) {
				// Tau's own skill for a platform Covia also has (Jira): the same secret, so either works.
				ACell core = resource("/skills/" + p.core() + ".json");
				String coreAlt = ((AVector<?>) RT.getIn(core, "connection", "auth", "alternatives")).get(0).toString();
				assertEquals("s/" + p.secretNames().get(0), coreAlt, p.id() + " shares Covia's secret");
			}
			if (!p.siteBased()) {
				String base = RT.getIn(skill, "connection", "baseUrl").toString();
				assertEquals(p.host(), URI.create(base).getHost(), p.id() + " skill's base is the card's host");
			}
			if (p.skill().startsWith(TauSkillsAdapter.SKILLSET + "/")) {
				// The site record's baseUrl is the bare site, and the skill's paths (like the card's test) start at its root.
				String base = RT.getIn(skill, "connection", "baseUrl").toString();
				String path = URI.create(base.replace("<", "").replace(">", "")).getRawPath();
				assertTrue(path == null || path.isEmpty() || path.equals("/"), p.id() + " skill's base has no path: " + base);
			}
		}
	}

	@Test
	void aLinkIsForCreatingATokenUnlessTheCardNamesIt() {
		assertTrue(cat.byId("github").createsTokens());
		assertTrue(cat.byId("github").tokenLinkText().contains("GitHub"));
		assertFalse(cat.byId("zendesk").createsTokens(), "Zendesk issues no new API tokens");
		assertEquals(cat.byId("zendesk").tokenLink(), cat.byId("zendesk").tokenLinkText());
	}

	@Test
	void secretValuesComeOutInEachSkillsForm() {
		String token = "test-token-123";
		Platform jira = cat.byId("jira");
		assertEquals("Basic " + b64("me@example.com:" + token),
			jira.secretValues(Map.of("site", "acme", "email", "me@example.com", "token", token)).get("ATLASSIAN_AUTH"));
		Platform twilio = cat.byId("twilio");
		assertEquals("Basic " + b64("AC123:" + token), twilio.secretValues(Map.of("sid", "AC123", "token", token)).get("TWILIO_AUTH"));
		Platform zendesk = cat.byId("zendesk");
		assertEquals("Basic " + b64("me@example.com/token:" + token),
			zendesk.secretValues(Map.of("site", "acme", "email", "me@example.com", "token", token)).get("ZENDESK_AUTH"));
		assertEquals("Token token=" + token, cat.byId("pagerduty").secretValues(Map.of("token", token)).get("PAGERDUTY_TOKEN"));
		assertEquals(Map.of("GITHUB_TOKEN", token), cat.byId("github").secretValues(Map.of("token", " " + token + "\n")));
		Platform slack = cat.byId("slack");
		assertEquals(Map.of("SLACK_BOT_TOKEN", "xoxb-1"), slack.secretValues(Map.of("token", "xoxb-1")));
		assertEquals(Map.of("SLACK_USER_TOKEN", "xoxp-1"), slack.secretValues(Map.of("token", "xoxp-1")));
		assertEquals(Set.of("DATADOG_API_KEY", "DATADOG_APP_KEY"),
			cat.byId("datadog").secretValues(Map.of("apiKey", "a", "appKey", "b")).keySet());
		assertThrows(IllegalArgumentException.class, () -> jira.secretValues(Map.of("site", "acme", "token", token)),
			"the email is needed");
	}

	@Test
	void aSiteIsOneNameUnderThePlatformsOwnSuffix() {
		Platform jira = cat.byId("jira");
		assertEquals("acme.atlassian.net", jira.siteHost("acme"));
		assertEquals("acme.atlassian.net", jira.siteHost("acme.atlassian.net"));
		assertEquals("acme.atlassian.net", jira.siteHost(" https://ACME.atlassian.net/jira/software/projects "));
		for (String bad : List.of("", "evil.com", "acme.atlassian.net.evil.com", "a.b.atlassian.net", "user@acme",
			"acme:8443", "-acme", "acme atlassian")) {
			assertThrows(IllegalArgumentException.class, () -> jira.siteHost(bad), bad);
		}
		assertTrue(jira.allowsHost("acme.atlassian.net"));
		assertFalse(jira.allowsHost("atlassian.net.evil.com"));
		assertTrue(cat.byId("github").allowsHost("api.github.com"));
		assertFalse(cat.byId("github").allowsHost("github.com"));
	}

	@Test
	void theWebSearchProvidersAreBoundToTheirOwnHosts() {
		Platform tavily = cat.byId("tavily"), exa = cat.byId("exa");
		assertTrue(tavily.webSearch() && exa.webSearch());
		assertEquals("search", tavily.group());
		assertEquals(List.of("TAVILY_API_KEY"), tavily.secretNames());
		assertEquals(List.of("EXA_API_KEY"), exa.secretNames());
		assertTrue(tavily.allowsHost("api.tavily.com"));
		assertTrue(exa.allowsHost("api.exa.ai"));
		for (String bad : List.of("tavily.com", "api.tavily.com.evil.com", "api.exa.ai", "localhost")) {
			assertFalse(tavily.allowsHost(bad), bad);
		}
		assertFalse(exa.allowsHost("api.tavily.com"));
		assertEquals(Map.of("TAVILY_API_KEY", "test-key"), tavily.secretValues(Map.of("token", " test-key ")));
		assertEquals("tavily", cat.bySecret("TAVILY_API_KEY").id());
		assertFalse(cat.byId("linear").webSearch());
	}

	@Test
	void aPastedKeyFindsItsCard() {
		assertEquals("github", cat.bySecret("GITHUB_TOKEN").id());
		assertEquals("gitlab", cat.bySecret("GITLAB_TOKEN").id());
		assertEquals("slack", cat.bySecret("SLACK_USER_TOKEN").id());
		assertNull(cat.bySecret("ANTHROPIC_API_KEY"));
	}

	private static String b64(String s) {
		return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
	}

	private static ACell resource(String path) throws Exception {
		try (InputStream in = CatalogueTest.class.getResourceAsStream(path)) {
			assertNotNull(in, path);
			return JSON.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}
}
