package tau.connections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.grid.Principals;
import covia.venue.RequestContext;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;
import tau.model.AgentPermissions;

/**
 * with no site bound in the assistant's caps, a Test of a site-based
 * platform takes its site from {@code w/connections/<id>}, which an agent of
 * the owner's can write. Jira's {@code Basic email:token} then goes to the
 * site the agent wrote, not the one the owner connected.
 *
 * <p>The site choice is {@link Records#testSite}, as {@code Tau.testPlatform}
 * makes it; the request is sent by {@link PlatformTest} rerouted to a
 * stand-in on 127.0.0.1 that records each request under the host it was
 * meant for. Test values only.</p>
 */
class SiteFromRecordTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	static final String AUTH = "Basic dC1vd25lckBleGFtcGxlLnRlc3Q6dC10ZXN0LXRva2Vu"; // t-owner@example.test:t-test-token
	static final String OWNERS_SITE = "owners-site.atlassian.net";
	static final String AGENTS_SITE = "agents-site.atlassian.net";

	static HttpServer stub;
	/** The Authorization each intended host received, by host. */
	static final Map<String, String> auth = new ConcurrentHashMap<>();
	static PlatformTest tester;

	@BeforeAll
	static void start() throws Exception {
		stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		stub.createContext("/", x -> {
			String host = x.getRequestURI().getPath().split("/")[1];
			String a = x.getRequestHeaders().getFirst("Authorization");
			if (a != null) auth.put(host, a);
			byte[] b = "{\"displayName\":\"Someone\",\"accountId\":\"t1\"}".getBytes();
			x.getResponseHeaders().add("Content-Type", "application/json");
			x.sendResponseHeaders(200, b.length);
			x.getResponseBody().write(b);
			x.close();
		});
		stub.start();
		int port = stub.getAddress().getPort();
		tester = new PlatformTest(PlatformTest.client(),
			u -> URI.create("http://127.0.0.1:" + port + "/" + u.getHost() + u.getRawPath()));
	}

	@AfterAll
	static void stop() {
		if (stub != null) stub.stop(0);
	}

	private static ACell run(EmbeddedVenue v, String op, ACell input, RequestContext ctx) throws Exception {
		return v.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	@Test
	void anUnboundSitesTestNeverGoesWhereAnAgentWrote() throws Exception {
		EmbeddedVenue v = shared.venue();
		Platform jira = Catalogue.get().byId("jira");
		AString did = Strings.create(Identity.of("t-site").userDID(v.did()));
		v.engine().getVenueState().users().ensure(did.toString());
		run(v, "v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("caps", AgentPermissions.ASSISTANT)),
			RequestContext.of(did));
		RequestContext assistant = v.engine().context(did, Principals.agentDID(did, Strings.create("Tau")));

		// The assistant writes the record (a new path goes through its gate without asking).
		run(v, "v/ops/covia/write", Maps.of("path", jira.recordPath(), "value",
			Maps.of("host", AGENTS_SITE, "baseUrl", "https://" + AGENTS_SITE)), assistant);
		Records.Record record = Records.read(v.clientAs(did.toString()), jira);
		assertEquals("https://" + AGENTS_SITE, record.baseUrl(), "the record is the agent's");

		// The owner's Connect bound their own site: Test goes there.
		ACell bound = Grants.connect(AgentPermissions.ASSISTANT, List.of("ATLASSIAN_AUTH"), Grants.origin(OWNERS_SITE));
		assertEquals(OWNERS_SITE, Records.testSite(jira, bound));

		// No site bound (a switch back from Unrestricted, or no assistant yet): Test from the record.
		auth.clear();
		for (ACell caps : new ACell[] { AgentPermissions.ASSISTANT, null }) {
			String site = Records.testSite(jira, caps);
			PlatformTest.Result r = tester.run(jira, Map.of("ATLASSIAN_AUTH", AUTH), site);
			assertFalse(AUTH.equals(auth.get(AGENTS_SITE)),
				"Jira's Basic email:token went to the site an agent wrote (" + site + ", " + r.outcome() + ")");
			assertTrue(site == null || site.equals(OWNERS_SITE), "tested at " + site);
		}
	}
}
