package tau.connections.signin;

import java.util.List;
import java.util.Locale;

/**
 * Remote MCP servers that sign in with one click: each publishes its own
 * sign-in metadata and registers clients itself, so Tau needs nothing from
 * the owner but the click and their sign-in at the provider. The list is
 * kept to servers whose address comes from the vendor's own documentation
 * and whose published metadata was checked against the standard flow
 * (protected resource metadata, authorisation server metadata with S256, and
 * a registration endpoint). Others are listed as not yet, with why.
 */
public final class Providers {

	private Providers() {
	}

	/** How a provider connects. */
	public enum Route {
		/** One click: discovery and registration. */
		ONE_CLICK,
		/** The owner brings a client of their own (Google). */
		OWN_CLIENT,
		/** Not through the standard flow yet. */
		NOT_YET
	}

	/**
	 * One provider's MCP server: its id (also its server name), its name, its
	 * address, how it connects, and for one not yet, why.
	 */
	public record Provider(String id, String name, String url, Route route, String note) {

		/** The bearer secret its server reads: {@code MCP_<ID>}, as the MCP servers tab names them. */
		public String bearerSecret() {
			return "MCP_" + id.toUpperCase(Locale.ROOT).replace('-', '_');
		}

		/** The sign-in for it, through the seam. */
		public SignIn.Request request() {
			if (route != Route.ONE_CLICK) throw new IllegalStateException(name + " doesn't sign in with one click");
			return SignIn.Request.mcp(id, name, url, bearerSecret());
		}
	}

	/** The providers, one-click first. */
	public static final List<Provider> ALL = List.of(
		new Provider("notion", "Notion", "https://mcp.notion.com/mcp", Route.ONE_CLICK, null),
		new Provider("linear", "Linear", "https://mcp.linear.app/mcp", Route.ONE_CLICK, null),
		new Provider("sentry", "Sentry", "https://mcp.sentry.dev/mcp", Route.ONE_CLICK, null),
		new Provider("atlassian", "Atlassian", "https://mcp.atlassian.com/v1/mcp/authv2", Route.ONE_CLICK,
			"Your Atlassian site admin may need to allow new apps first."),
		new Provider("cloudflare", "Cloudflare", "https://mcp.cloudflare.com/mcp", Route.ONE_CLICK, null),
		new Provider("gmail", "Gmail", Google.Service.GMAIL.url, Route.OWN_CLIENT, "Uses your own Google client."),
		new Provider("google-calendar", "Google Calendar", Google.Service.CALENDAR.url, Route.OWN_CLIENT,
			"Uses your own Google client."),
		new Provider("google-drive", "Google Drive", Google.Service.DRIVE.url, Route.OWN_CLIENT, "Uses your own Google client."),
		new Provider("vercel", "Vercel", "https://mcp.vercel.com", Route.NOT_YET,
			"Vercel only lets in clients it has reviewed, so Tau can't sign in to it yet. Use a Vercel token on the Platforms tab."));

	/** The provider with {@code id}, or null. */
	public static Provider byId(String id) {
		return ALL.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null);
	}

	/** The provider whose server is at {@code url}, or null: for a server added by address that turns out to need a sign-in. */
	public static Provider byUrl(String url) {
		if (url == null) return null;
		String u = Discovery.trim(url);
		return ALL.stream().filter(p -> Discovery.trim(p.url()).equals(u)).findFirst().orElse(null);
	}
}
