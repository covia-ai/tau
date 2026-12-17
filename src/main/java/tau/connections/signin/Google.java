package tau.connections.signin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Google Workspace through the owner's own Google client: Google's MCP
 * servers for Gmail, Google Calendar and Google Drive, signed in once with a
 * Desktop OAuth client the owner makes in their own Google Cloud project
 * (Google's personal mode, which needs no app verification). Google offers no
 * automatic registration, so the client ID and secret come from the owner.
 *
 * <p>Read-only by default: each service asks for its read scopes, and only
 * {@code allowChanges} adds the scopes that send, create or change. One
 * sign-in covers every chosen service; each gets its own bearer secret and
 * its own MCP server registration.</p>
 */
public final class Google {

	private Google() {
	}

	/** The connection id the Google sign-in is sealed under. */
	public static final String ID = "google";
	/** The provider's name on screen. */
	public static final String PROVIDER = "Google";
	/** Google's authorisation server (its metadata is at the RFC 8414 address). */
	public static final String ISSUER = "https://accounts.google.com";
	/** Google's personal mode, set up for a Desktop app client: it enables the Workspace APIs and their MCP servers. */
	public static final String QUICK_SETUP = "https://console.cloud.google.com/auth/overview/personal?apis=ws,wsmcp,tasksmcp&clientType=desktop&isAgent=true";
	/** Where the owner finds their clients afterwards. */
	public static final String CLIENTS = "https://console.cloud.google.com/auth/clients";
	/** Google's own guide to its Workspace MCP servers. */
	public static final String GUIDE = "https://developers.google.com/workspace/guides/configure-mcp-servers";

	private static final String AUTH = "https://www.googleapis.com/auth/";

	/** One Google service with an MCP server. */
	public enum Service {
		GMAIL("Gmail", "gmail", "https://gmailmcp.googleapis.com/mcp/v1", "Read and search your email",
			List.of("gmail.readonly"), List.of("gmail.compose", "gmail.modify"), "draft and send email, and change labels",
			List.of("gmail.googleapis.com", "gmailmcp.googleapis.com")),
		CALENDAR("Google Calendar", "google-calendar", "https://calendarmcp.googleapis.com/mcp/v1",
			"See your calendars, events and when you are free",
			List.of("calendar.calendarlist.readonly", "calendar.events.freebusy", "calendar.events.readonly"),
			List.of("calendar.events"), "create, change and delete events",
			List.of("calendar-json.googleapis.com", "calendarmcp.googleapis.com")),
		DRIVE("Google Drive", "google-drive", "https://drivemcp.googleapis.com/mcp/v1", "Find and read your files",
			List.of("drive.readonly"), List.of("drive.file"), "create files and change the ones it made",
			List.of("drive.googleapis.com", "drivemcp.googleapis.com"));

		public final String title, server, url, does, writeWords;
		public final List<String> readScopes, writeScopes, apis;

		Service(String title, String server, String url, String does, List<String> read, List<String> write, String writeWords,
			List<String> apis) {
			this.title = title;
			this.server = server;
			this.url = url;
			this.does = does;
			this.readScopes = read.stream().map(s -> AUTH + s).toList();
			this.writeScopes = write.stream().map(s -> AUTH + s).toList();
			this.writeWords = writeWords;
			this.apis = apis;
		}

		/** The bearer secret this service's server reads: {@code MCP_<SERVER>}, as the MCP servers tab names them. */
		public String bearerSecret() {
			return "MCP_" + server.toUpperCase(Locale.ROOT).replace('-', '_');
		}
	}

	/** One step of the guided setup: a short heading, what to do in Google's own words, and where. */
	public record Step(String heading, String words, String link, String linkText) {
	}

	/** The guided setup, in Google's own terms. */
	public static List<Step> steps() {
		return List.of(
			new Step("Open Google's personal setup",
				"Sign in to Google Cloud with the Google Account you want your agent to use. Google's personal mode makes a "
					+ "client that only works for your own account, so it needs no app verification.",
				QUICK_SETUP, "Open Google Cloud"),
			new Step("Choose a project",
				"Under Select Project, pick one of your projects or choose Create a new project. Google turns on the Gmail, "
					+ "Calendar and Drive APIs and their MCP servers for you.",
				null, null),
			new Step("Create a Desktop app client",
				"Check the Application type is Desktop app, give it a Name such as Tau, and leave Use this client for an "
					+ "AI-powered agent selected. Accept the Google API Services User Data Policy, then choose Continue.",
				null, null),
			new Step("Copy the Client ID and Client Secret",
				"Google shows both once the client is made. Paste them below. Tau keeps the secret encrypted, apart from your secret "
					+ "store, and never shows it again. You can find the client later under Google Auth Platform, then Clients.",
				CLIENTS, "Open Clients"));
	}

	private static final Pattern CLIENT_ID = Pattern.compile("[0-9]{6,20}-[a-z0-9]{20,40}\\.apps\\.googleusercontent\\.com");
	private static final Pattern SECRET = Pattern.compile("GOCSPX-[A-Za-z0-9_-]{20,40}|[A-Za-z0-9_-]{24}");

	/** Why {@code clientId} and {@code secret} won't do, in words for the form; null when they look right. */
	public static String problem(String clientId, String secret) {
		String id = (clientId == null) ? "" : clientId.strip();
		String s = (secret == null) ? "" : secret.strip();
		if (id.isEmpty()) return "Paste the Client ID from Google.";
		if (!CLIENT_ID.matcher(id).matches()) {
			if (id.startsWith("GOCSPX-")) return "That is the Client Secret. The Client ID ends in .apps.googleusercontent.com.";
			return "That doesn't look like a Google Client ID. It ends in .apps.googleusercontent.com.";
		}
		if (s.isEmpty()) return "Paste the Client Secret from Google too. Desktop app clients have one.";
		if (!SECRET.matcher(s).matches()) return "That doesn't look like a Google Client Secret. It usually starts with GOCSPX-.";
		return null;
	}

	/** The MCP servers for {@code services}, in order, each with its own bearer secret. */
	public static List<SignedInServers.Server> servers(Set<Service> services) {
		List<SignedInServers.Server> out = new ArrayList<>();
		for (Service s : Service.values()) {
			if (services.contains(s)) out.add(new SignedInServers.Server(s.server, s.title, s.url, s.bearerSecret()));
		}
		return out;
	}

	/** The services whose bearer secrets are among {@code bearerSecrets}: what an earlier sign-in chose. */
	public static Set<Service> services(List<String> bearerSecrets) {
		Set<Service> out = java.util.EnumSet.noneOf(Service.class);
		for (Service s : Service.values()) if (bearerSecrets.contains(s.bearerSecret())) out.add(s);
		return out;
	}

	/** Whether {@code scopes} include any that send, create or change: what an earlier sign-in allowed. */
	public static boolean allowsChanges(List<String> scopes) {
		for (Service s : Service.values()) for (String w : s.writeScopes) if (scopes.contains(w)) return true;
		return false;
	}

	/** The scopes for {@code services}: read-only unless {@code allowChanges}. */
	public static List<String> scopes(Set<Service> services, boolean allowChanges) {
		List<String> out = new ArrayList<>();
		for (Service s : Service.values()) {
			if (!services.contains(s)) continue;
			out.addAll(s.readScopes);
			if (allowChanges) out.addAll(s.writeScopes);
		}
		return out;
	}

	/**
	 * The sign-in for {@code services} with the owner's client: Google's
	 * authorisation server named directly, offline access for a refresh token,
	 * consent asked each time so a sign-in again always brings a new one, and
	 * no resource parameter (one sign-in serves several servers).
	 */
	public static SignIn.Request request(String clientId, String secret, Set<Service> services, boolean allowChanges) {
		if (problem(clientId, secret) != null) throw new IllegalArgumentException(problem(clientId, secret));
		if (services.isEmpty()) throw new IllegalArgumentException("Choose at least one Google service.");
		List<Service> chosen = new ArrayList<>();
		for (Service s : Service.values()) if (services.contains(s)) chosen.add(s);
		Map<String, String> extra = new LinkedHashMap<>();
		extra.put("access_type", "offline");
		extra.put("prompt", "consent");
		extra.put("include_granted_scopes", "false");
		return new SignIn.Request(ID, PROVIDER, chosen.get(0).url, chosen.stream().map(Service::bearerSecret).toList(),
			scopes(services, allowChanges), new SignIn.ClientConfig(clientId.strip(), secret.strip()), ISSUER, false, extra);
	}
}
