package tau.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;
import tau.model.AgentPermissions;

/**
 * A platform connected in an earlier Tau goes on working through Covia's skill
 * for it: that skill sends the credential to the address
 * {@code connections/status} answers, so status, asked by the assistant, has
 * to accept the record and the secret as Tau has always kept them.
 */
class PlatformSkillSitesTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private final EmbeddedVenue venue = shared.venue();

	@Test
	void whatAnEarlierTauKeptIsAConnectedSiteToCoviasSkill() throws Exception {
		AString owner = owner("platform-sites");
		RequestContext assistant = assistant(owner);
		for (Platform p : Catalogue.get().platforms()) {
			if (!p.siteBased()) continue;
			String host = p.siteHost("acme");
			keep(owner, p, record(host).assoc(Strings.create("baseUrl"), Strings.create("https://" + host)));
			ACell status = status(p, assistant);
			assertEquals("https://" + host, String.valueOf(RT.getIn(status, "site", "baseUrl")), p.id() + ": " + status);
			assertEquals(CVMBool.TRUE, RT.getIn(status, "configured"), p.id() + ": " + status);
		}
	}

	/** Tau's record names no site for a platform at one address; Covia's Datadog skill, which can follow a site, then uses that address. */
	@Test
	void aPlatformAtOneAddressStaysThere() throws Exception {
		AString owner = owner("platform-fixed");
		RequestContext assistant = assistant(owner);
		Platform datadog = Catalogue.get().byId("datadog");
		keep(owner, datadog, record(datadog.host()));
		ACell status = status(datadog, assistant);
		assertEquals("https://" + datadog.host(), String.valueOf(RT.getIn(status, "site", "baseUrl")), status.toString());
		assertEquals(CVMBool.TRUE, RT.getIn(status, "configured"), status.toString());
	}

	/** An address that isn't the platform's is answered as none, and the platform as not connected. */
	@Test
	void anAddressThatIsNotThePlatformsIsNoSite() throws Exception {
		AString owner = owner("platform-other");
		RequestContext assistant = assistant(owner);
		Platform jira = Catalogue.get().byId("jira");
		for (String other : List.of("https://example.test", "https://acme.atlassian.net.example.test", "https://acme.atlassian.net/x", "http://acme.atlassian.net")) {
			keep(owner, jira, Maps.of("host", "acme.atlassian.net", "baseUrl", other));
			ACell status = status(jira, assistant);
			assertNull(RT.getIn(status, "site", "baseUrl"), other + ": " + status);
			assertFalse(RT.bool(RT.getIn(status, "configured")), other + ": " + status);
		}
	}

	/** A record as Tau has written it since Connections began, after a Test that passed. */
	private static AMap<AString, ACell> record(String host) {
		return Maps.of("host", host, "ok", true, "tested", 1_766_000_000_000L, "account", "Sam");
	}

	private void keep(AString owner, Platform p, ACell record) throws Exception {
		run("v/ops/covia/write", Maps.of("path", p.recordPath(), "value", record), RequestContext.of(owner));
		for (String name : p.secretNames()) {
			run("v/ops/secret/set", Maps.of("name", name, "value", "not-a-real-key", "overwrite", true), RequestContext.of(owner));
		}
	}

	private ACell status(Platform p, RequestContext ctx) throws Exception {
		ACell out = run("v/ops/connections/status", Maps.of("provider", p.core()), ctx);
		ACell one = RT.getIn(out, "connections", 0);
		assertTrue(one != null, "status of " + p.core() + ": " + out);
		return one;
	}

	private AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did.toString());
		return did;
	}

	/** The standard assistant, with the permissions a new one gets. */
	private RequestContext assistant(AString owner) throws Exception {
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", AgentPermissions.ASSISTANT)),
			RequestContext.of(owner));
		return venue.engine().context(owner, Principals.agentDID(owner, Strings.create("Tau")));
	}

	private ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}
}
