package tau.plan;

/**
 * The paid plan's settings from config.json's {@code plan} section. With
 * {@code enabled} false (the default) Tau shows nothing of the plan and never
 * contacts the plan service.
 *
 * @param enabled  whether the plan's screens and calls exist at all
 * @param url      the plan service, for the plan's calls and the model route
 * @param siteUrl  the site; every page Tau opens itself is a {@code /app/...} link on it
 * @param name     the plan's name as shown before the service is reached
 */
public record PlanSettings(boolean enabled, String url, String siteUrl, String name) {

	public static final String DEFAULT_URL = "https://plan.covia.ai";
	public static final String DEFAULT_SITE = "https://tau.covia.ai";
	public static final String DEFAULT_NAME = "Tau Plus";

	public static final PlanSettings OFF = new PlanSettings(false, DEFAULT_URL, DEFAULT_SITE, DEFAULT_NAME);

	/** A page on the site under {@code /app/}: the one kind of link the app opens on its own. */
	public String appLink(String route) {
		String base = siteUrl.endsWith("/") ? siteUrl.substring(0, siteUrl.length() - 1) : siteUrl;
		return base + "/app/" + route;
	}

	/** The model route's base, which the service keeps for Tau, in OpenRouter's wire format: {@code <url>/v1/tau}. */
	public String modelBase() {
		return trimmed(url) + "/v1/tau";
	}

	/**
	 * Whether {@code url} may carry Tau's identity tokens: https,
	 * or plain http only to this computer ({@code localhost}, {@code 127.0.0.1},
	 * {@code [::1]}).
	 */
	public static boolean reachableSafely(String url) {
		if (url == null) return false;
		java.net.URI u;
		try {
			u = new java.net.URI(url.trim());
		} catch (java.net.URISyntaxException e) {
			return false;
		}
		String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
		String host = u.getHost() == null ? "" : u.getHost().toLowerCase(java.util.Locale.ROOT);
		if (host.isEmpty()) return false;
		if (scheme.equals("https")) return true;
		return scheme.equals("http") && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
	}

	static String trimmed(String u) {
		return u.endsWith("/") ? u.substring(0, u.length() - 1) : u;
	}
}
