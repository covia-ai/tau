package tau.peers;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import tau.TrustedSites;
import tau.connections.McpServer;
import tau.peers.Node.Fact;
import tau.peers.Node.Reference;

/** The owner's configured services as map nodes. No probes, credentials, tool schemas or endpoint URLs. */
public final class ServicePeers {

	private ServicePeers() {
	}

	public static List<Node> of(String owner, List<McpServer> servers, List<String> trustedSites) {
		List<Node> nodes = new ArrayList<>();
		for (McpServer server : servers) {
			Reference ref = Reference.local(Node.MCP, owner, "server name", server.name());
			String label = McpServer.clean(server.label(), McpServer.NAME_MAX);
			if (label == null || label.regionMatches(true, 0, "<html>", 0, 6)) label = server.name();
			String test = server.ok() == null ? "Not tested" : server.ok() ? "Passed" : "Failed";
			nodes.add(new Node(ref, label, Node.MCP, Node.USES, Node.CONFIGURED, null,
				List.of(Fact.of("Server name", server.name()), Fact.of("Last test", test),
					Fact.of("Tools on", server.onCount() + " of " + server.tools().size()))));
		}
		// Only plain domains have an unambiguous website identity. Never display an arbitrary config entry.
		var domains = new TreeSet<String>();
		for (String site : trustedSites) {
			if (TrustedSites.problem(site) == null) domains.add(TrustedSites.normalise(site));
		}
		for (String domain : domains) {
			Reference ref = Reference.local(Node.WEBSITE, owner, "domain", domain);
			nodes.add(new Node(ref, domain, Node.WEBSITE, Node.USES, Node.CONFIGURED, null,
				List.of(Fact.of("Domain", domain), Fact.of("Web reading", "Trusted site"))));
		}
		return List.copyOf(nodes);
	}
}
