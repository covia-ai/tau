package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.Maps;
import covia.venue.Config;

/** An Unrestricted agent beside a connection is the owner's to accept, and their keys are kept to their sites first. */
class KeyConsentTest {

	private static final String GITHUB = "https://api.github.com/", OTHER = "https://elsewhere.example/";

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	/** What the owner was asked, and what they press next. */
	private final List<String> asked = new ArrayList<>();
	private IntSupplier press = () -> 0;
	private final KeyConsent consent = new KeyConsent((heading, words, actions) -> {
		asked.add(words);
		return press.getAsInt();
	}, id -> id);

	private static String owner(String slug) {
		EmbeddedVenue v = shared.venue();
		String did = Identity.of(slug).userDID(v.did());
		v.engine().getVenueState().users().ensure(did);
		return did;
	}

	private static void free(String did, String agent) throws Exception {
		Tau.runOp(shared.venue().clientAs(did), "v/ops/agent/create", Maps.of("agentId", agent, "config",
			Maps.of("operation", "v/test/ops/echo", "caps", Config.UNRESTRICTED)));
	}

	private static void put(String did, String name) {
		shared.venue().secrets(did, true).store(name, "value", shared.venue().secretKey());
	}

	private Boolean ask(String did, boolean always, boolean scoped) throws Exception {
		return consent.unrestricted(shared.venue(), did, "Helper", "Go on", always, scoped, () -> null);
	}

	@Test
	void anAgentIsMadeUnrestrictedBesideAConnectionOnlyOnTheOwnersWord() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("consent-agent");
		assertEquals(Boolean.TRUE, ask(did, false, true));
		assertTrue(asked.isEmpty(), "nothing connected, nothing to ask");
		put(did, "GITHUB_TOKEN");
		press = () -> -1;
		assertNull(ask(did, false, true));
		press = () -> 1;
		assertEquals(Boolean.FALSE, ask(did, false, true), "the scoped set instead");
		assertNull(ask(did, false, false), "which isn't always offered");
		assertNull(KeyRules.site(v, did, "s/GITHUB_TOKEN"), "declined, so nothing changed");
		press = () -> 0;
		assertEquals(Boolean.TRUE, ask(did, false, true));
		assertEquals(GITHUB, KeyRules.site(v, did, "s/GITHUB_TOKEN"), "kept before it goes on");
	}

	@Test
	void whatIsConnectedWhileTheQuestionIsOpenIsAskedAboutToo() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("consent-meanwhile");
		press = () -> {
			put(did, "GITHUB_TOKEN");
			return 0;
		};
		assertEquals(Boolean.TRUE, ask(did, true, false));
		assertEquals(2, asked.size());
		assertEquals(GITHUB, KeyRules.site(v, did, "s/GITHUB_TOKEN"));
	}

	@Test
	void aKeyIsStoredBesideAnUnrestrictedAgentOnlyOnTheOwnersWord() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("consent-key");
		assertTrue(consent.store(v, did, "GITHUB_TOKEN"));
		assertTrue(asked.isEmpty(), "no Unrestricted agent, nothing to ask");
		assertNull(KeyRules.site(v, did, "s/GITHUB_TOKEN"), "nor a rule to make");
		free(did, "Free");
		assertTrue(consent.store(v, did, "smtp"));
		assertTrue(asked.isEmpty(), "it connects nothing");

		press = () -> -1;
		assertFalse(consent.store(v, did, "GITHUB_TOKEN"));
		assertNull(KeyRules.site(v, did, "s/GITHUB_TOKEN"));
		press = () -> 0;
		for (String name : List.of("GITHUB_TOKEN", Discord.TOKEN_SECRET, Moltbook.KEY_SECRET)) {
			assertTrue(consent.store(v, did, name));
			assertTrue(KeyRules.site(v, did, "s/" + name) != null, name);
		}
		assertTrue(asked.stream().allMatch(w -> w.contains("Free")), "it says which agent");
	}

	@Test
	void aSiteOnlyTheOwnerKnowsIsKeptWhenTheyGiveIt() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("consent-site"), site = "https://acme.atlassian.net/", moved = "https://moved.atlassian.net/";
		free(did, "Free");
		assertTrue(consent.store(v, did, "ATLASSIAN_AUTH"));
		assertNull(KeyRules.site(v, did, "s/ATLASSIAN_AUTH"), "by name alone there is no site to keep it to");
		assertTrue(consent.store(v, did, "Jira", List.of("ATLASSIAN_AUTH"), site));
		assertEquals(site, KeyRules.site(v, did, "s/ATLASSIAN_AUTH"));
		// With no Unrestricted agent left nothing is asked, and the rule there follows the owner's site.
		Tau.runOp(v.clientAs(did), "v/ops/agent/delete", Maps.of("agentId", "Free", "remove", convex.core.data.prim.CVMBool.TRUE));
		int before = asked.size();
		assertTrue(consent.store(v, did, "Jira", List.of("ATLASSIAN_AUTH"), moved));
		assertEquals(before, asked.size());
		assertEquals(moved, KeyRules.site(v, did, "s/ATLASSIAN_AUTH"));
	}

	@Test
	void theQuestionNamesTheAddressOfARuleOfTheOwners() throws Exception {
		EmbeddedVenue v = shared.venue();
		String did = owner("consent-own-rule");
		Tau.runOp(v.clientAs(did), "v/ops/rule/create", Maps.of("name", "mine", "with", "s/GITHUB_TOKEN", "can", "secret/use",
			"nb", Maps.of("url", OTHER)));
		free(did, "Free");
		assertTrue(consent.store(v, did, "GITHUB_TOKEN"));
		assertTrue(asked.get(0).contains(OTHER), asked.get(0));
		assertEquals(new KeyRules.Kept(OTHER, false), KeyRules.kept(v, did, List.of("s/GITHUB_TOKEN")), "Tau adds none beside it");
	}
}
