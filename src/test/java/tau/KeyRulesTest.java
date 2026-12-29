package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.grid.Principals;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.connections.Catalogue;
import tau.connections.Grants;
import tau.model.AgentPermissions;

/** Keys kept to their own sites, whichever agent uses them, by rules only their owner changes. */
class KeyRulesTest {

	private static final String GITHUB = "https://api.github.com/", OTHER = "https://elsewhere.example/";

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static String owner(String slug) {
		EmbeddedVenue v = shared.venue();
		String did = Identity.of(slug).userDID(v.did());
		v.engine().getVenueState().users().ensure(did);
		return did;
	}

	/** An Unrestricted agent of {@code did}'s, as it works. */
	private static RequestContext unrestricted(String did) throws Exception {
		Tau.runOp(shared.venue().clientAs(did), "v/ops/agent/create", Maps.of("agentId", "Free", "config",
			Maps.of("operation", "v/test/ops/echo", "caps", Config.UNRESTRICTED)));
		return shared.venue().engine().context(Strings.create(did), Principals.agentDID(Strings.create(did), Strings.create("Free")));
	}

	private static void store(String did, String name) {
		shared.venue().secrets(did, true).store(name, "value-of-" + name, shared.venue().secretKey());
	}

	private static String use(RequestContext who, String name, String url) {
		AString v = Strings.create(shared.venue().engine().resolveSecret("s/" + name, who, url));
		return String.valueOf(v);
	}

	@Test
	void aKeptKeyWorksOnlyAtItsSiteForAnUnrestrictedAgentWhoCantChangeThat() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("key-rules-kept");
		store(did, "GITHUB_TOKEN");
		RequestContext free = unrestricted(did);
		assertEquals("value-of-GITHUB_TOKEN", use(free, "GITHUB_TOKEN", OTHER), "nothing keeps it yet");
		assertEquals(List.of("GitHub"), KeyRules.held(v, did).loose());

		KeyRules.Reach reach = KeyRules.planned(v, did, null);
		assertEquals(List.of("GitHub"), reach.kept());
		KeyRules.keep(v, did, reach.keys());
		KeyRules.keep(v, did, reach.keys()); // again: nothing to do
		assertEquals("value-of-GITHUB_TOKEN", use(free, "GITHUB_TOKEN", GITHUB + "user"));
		assertThrows(Exception.class, () -> use(free, "GITHUB_TOKEN", OTHER));
		assertEquals("value-of-GITHUB_TOKEN", use(RequestContext.of(Strings.create(did)), "GITHUB_TOKEN", OTHER), "the owner isn't bound");
		assertEquals(List.of("GitHub"), KeyRules.held(v, did).kept());
		assertEquals(new KeyRules.Kept(GITHUB, true), KeyRules.kept(v, did, List.of("s/GITHUB_TOKEN")));
		assertNull(KeyRules.kept(v, did, List.of("s/GITHUB_TOKEN", "s/SLACK_BOT_TOKEN")), "not all of them are");
		String rule = reach.keys().get(0).rule();
		assertThrows(Exception.class, () -> v.engine().jobs().invokeOperation("v/ops/rule/delete", Maps.of("name", rule), free).awaitResult(5000));
		assertEquals(GITHUB, KeyRules.site(v, did, "s/GITHUB_TOKEN"));

		KeyRules.release(v, did, "s/GITHUB_TOKEN");
		assertNull(KeyRules.site(v, did, "s/GITHUB_TOKEN"));
	}

	@Test
	void aRuleOfTheOwnersOwnStandsAndTausFollowsAMovedSite() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("key-rules-own");
		store(did, "GITHUB_TOKEN");
		Tau.runOp(v.clientAs(did), "v/ops/rule/create", Maps.of("name", "mine", "with", "s/GITHUB_TOKEN", "can", "secret/use",
			"nb", Maps.of("url", OTHER)));
		KeyRules.Reach reach = KeyRules.planned(v, did, null);
		assertEquals(OTHER, reach.keys().get(0).site());
		assertTrue(reach.kept().isEmpty() && reach.keys().get(0).elsewhere(), "not called its own site");
		assertTrue(reach.words("It").contains(OTHER), "the owner is told where their rule keeps it");
		assertFalse(KeyRules.kept(v, did, List.of("s/GITHUB_TOKEN")).ours());
		KeyRules.keep(v, did, reach.keys());
		assertEquals("value-of-GITHUB_TOKEN", use(unrestricted(did), "GITHUB_TOKEN", OTHER), "no second rule to shut it out of both");
		KeyRules.release(v, did, "s/GITHUB_TOKEN");
		assertEquals(OTHER, KeyRules.site(v, did, "s/GITHUB_TOKEN"), "only Tau's own rule is Tau's to take away");

		KeyRules.keep(v, did, List.of(new KeyRules.Key("Jira", "s/ATLASSIAN_AUTH", "https://one.example/")));
		KeyRules.keep(v, did, List.of(new KeyRules.Key("Jira", "s/ATLASSIAN_AUTH", "https://two.example/")));
		assertEquals("https://two.example/", KeyRules.site(v, did, "s/ATLASSIAN_AUTH"));
	}

	@Test
	void aSiteOfTheOwnersIsKeptFromTheirConnectAndBindsAScopedAssistantAgain() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("key-rules-site"), site = "https://acme.atlassian.net/";
		store(did, "ATLASSIAN_AUTH");
		assertFalse(KeyRules.planned(v, did, null).loose().isEmpty(), "no site known: said so, not guessed");
		ACell caps = Grants.connect(AgentPermissions.ASSISTANT, List.of("ATLASSIAN_AUTH"), site);
		KeyRules.Reach reach = KeyRules.planned(v, did, caps);
		assertTrue(reach.loose().isEmpty(), reach.toString());
		KeyRules.keep(v, did, reach.keys());
		// Unrestricted held no binding; back on the scoped set, the rule says where.
		ACell again = Tau.boundCaps(AgentPermissions.ASSISTANT, List.of("ATLASSIAN_AUTH"), null, n -> KeyRules.site(v, did, "s/" + n));
		assertEquals(site, Grants.boundOrigin(again, "ATLASSIAN_AUTH"));
		assertNull(Grants.boundOrigin(Tau.boundCaps(AgentPermissions.ASSISTANT, List.of("ATLASSIAN_AUTH"), null), "ATLASSIAN_AUTH"));
		assertNull(Grants.boundOrigin(Tau.boundCaps(AgentPermissions.ASSISTANT, List.of("ATLASSIAN_AUTH"), null, n -> OTHER), "ATLASSIAN_AUTH"),
			"a rule for somewhere else holds a key back: it grants nothing there");
	}

	@Test
	void rulesThatCantBeReadAreNeverTakenForNone() {
		// The venue lists no rules to one it doesn't know.
		String nobody = "not-a-did";
		assertThrows(Exception.class, () -> KeyRules.kept(shared.venue(), nobody, List.of("s/GITHUB_TOKEN")));
		assertThrows(Exception.class, () -> KeyRules.release(shared.venue(), nobody, "s/GITHUB_TOKEN"));
		assertThrows(Exception.class, () -> KeyRules.keep(shared.venue(), nobody, List.of(new KeyRules.Key("GitHub", "s/GITHUB_TOKEN", GITHUB))));
	}

	@Test
	void everyKeyAPlatformCanHoldGetsARuleNameOfItsOwn() {
		List<String> names = Catalogue.get().platforms().stream().flatMap(p -> p.secretNames().stream()).distinct().toList();
		List<String> rules = names.stream().map(n -> new KeyRules.Key("x", "s/" + n, null).rule()).distinct().toList();
		assertEquals(names.size(), rules.size());
		assertTrue(rules.stream().allMatch(r -> r.matches("[a-z0-9-]{1,64}")), rules.toString());
	}
}
