package tau.connections;

import java.util.List;

/**
 * Well-known remote MCP servers that work with a pasted token (or none),
 * which the MCP servers tab offers to fill in the Add form
 * (docs/CONNECTIONS.md, "MCP servers"). Each address and how it signs in was
 * checked against the vendor's own documentation when it was added. Servers
 * that sign in through the browser are {@link tau.connections.signin.Providers}.
 */
public final class McpPresets {

	private McpPresets() {
	}

	/** How a preset signs in. */
	public enum Auth {
		/** No token needed; a token adds more. */
		OPTIONAL_TOKEN,
		/** A token pasted once. */
		TOKEN
	}

	/** One preset: its label, the name it is added under, its address, how it signs in, and where the token comes from. */
	public record Preset(String label, String name, String url, Auth auth, String does, String tokenHint,
			String tokenUrl) {
	}

	/** Every preset. */
	public static final List<Preset> ALL = List.of(
		new Preset("GitHub", "github", "https://api.githubcopilot.com/mcp/", Auth.TOKEN,
			"Repositories, issues and pull requests.",
			"A fine-grained personal access token with read-only access to the repositories you choose.",
			"https://github.com/settings/personal-access-tokens/new"),
		new Preset("Linear", "linear", "https://mcp.linear.app/mcp", Auth.TOKEN,
			"Issues, projects and cycles.",
			"A personal API key, from Settings, then Security and access.",
			"https://linear.app/settings/account/security"),
		new Preset("Hugging Face", "hugging-face", "https://huggingface.co/mcp", Auth.OPTIONAL_TOKEN,
			"Models, datasets, Spaces and papers.",
			"Optional: a read access token adds tools for your own account.",
			"https://huggingface.co/settings/tokens"),
		new Preset("Cloudflare", "cloudflare", "https://mcp.cloudflare.com/mcp", Auth.TOKEN,
			"Your Cloudflare account through its API.",
			"A custom API token with read permissions only.",
			"https://dash.cloudflare.com/profile/api-tokens"),
		new Preset("Supabase", "supabase", "https://mcp.supabase.com/mcp", Auth.TOKEN,
			"Your Supabase projects and databases.",
			"A personal access token, from your account's Access Tokens page.",
			"https://supabase.com/dashboard/account/tokens"));

	/** The preset added under {@code name}, or null. */
	public static Preset byName(String name) {
		for (Preset p : ALL) if (p.name().equals(name)) return p;
		return null;
	}
}
