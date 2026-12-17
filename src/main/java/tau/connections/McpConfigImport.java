package tau.connections;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * Reads a pasted MCP configuration: the common shape other apps use, an
 * {@code mcpServers} (or {@code servers}) object with one entry per server
 * (docs/CONNECTIONS.md, "Importing a configuration"). An entry with a
 * {@code url} becomes a remote server to add, its bearer token (from an
 * {@code Authorization} header) to be stored as the server's secret rather
 * than kept anywhere else. An entry that starts a program ({@code command})
 * is a local server, which Tau lists as not supported yet and never runs:
 * its command, arguments and environment are not kept.
 */
public final class McpConfigImport {

	private McpConfigImport() {
	}

	/** What an entry is. */
	public enum Kind {
		/** A remote server Tau can add. */
		REMOTE,
		/** A program on this computer: not supported yet, never run. */
		LOCAL,
		/** Neither, or something wrong with it. */
		INVALID
	}

	/**
	 * One server found: its key in the configuration, the label and name it
	 * would have, its checked address, its bearer token (held only until the
	 * owner adds it), and what is wrong with it, if anything.
	 */
	public record Entry(String key, String label, String name, Kind kind, String url, String token, String problem) {

		/** Whether the owner can tick it to add. */
		public boolean addable() {
			return kind == Kind.REMOTE && problem == null;
		}

		/** This entry for display: never the token. */
		@Override
		public String toString() {
			return key + " (" + kind + (problem == null ? "" : ": " + problem) + ")";
		}
	}

	/** What a local entry says. */
	public static final String LOCAL_WORDS = "Local servers aren't supported yet. Tau won't run it.";

	/**
	 * The servers in {@code text}, by name.
	 *
	 * @throws IllegalArgumentException with words for the screen when it isn't a configuration
	 */
	public static List<Entry> parse(String text) {
		if (text == null || text.isBlank()) throw new IllegalArgumentException("Paste a configuration first.");
		ACell root;
		try {
			root = JSON.parseJSON5(text.strip());
		} catch (RuntimeException e) {
			throw new IllegalArgumentException("That isn't valid JSON.");
		}
		AMap<AString, ACell> servers = RT.ensureMap(RT.getIn(root, "mcpServers"));
		if (servers == null) servers = RT.ensureMap(RT.getIn(root, "servers"));
		if (servers == null) servers = RT.ensureMap(RT.getIn(root, "mcp", "servers"));
		if (servers == null) {
			AMap<AString, ACell> bare = RT.ensureMap(root);
			if (bare != null && !bare.isEmpty() && bare.entrySet().stream().allMatch(e -> RT.ensureMap(e.getValue()) != null
				&& (RT.getIn(e.getValue(), "url") != null || RT.getIn(e.getValue(), "command") != null))) servers = bare;
		}
		if (servers == null) throw new IllegalArgumentException("No servers found. Tau looks for an \"mcpServers\" object.");
		List<Entry> out = new ArrayList<>();
		List<String> names = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		for (var e : servers.entrySet()) keys.add(e.getKey().toString());
		keys.sort(String.CASE_INSENSITIVE_ORDER); // a lattice map keeps no order; show them alphabetically
		for (String key : keys) {
			Entry entry = entry(key, servers.get(convex.core.data.Strings.create(key)));
			if (entry.name() != null && names.contains(entry.name()) && entry.addable()) {
				entry = new Entry(key, entry.label(), entry.name(), Kind.INVALID, entry.url(), null,
					"Another server here has the same name.");
			}
			if (entry.name() != null) names.add(entry.name());
			out.add(entry);
		}
		return out;
	}

	static Entry entry(String key, ACell v) {
		String label = McpServer.clean(key, 40);
		String name = McpServer.slug(key);
		if (!McpServer.validName(name)) name = null;
		if (RT.ensureMap(v) == null) return new Entry(key, label, name, Kind.INVALID, null, null, "This entry isn't a server.");
		String url = text(RT.getIn(v, "url"));
		if (url == null) url = text(RT.getIn(v, "serverUrl"));
		if (url == null) url = text(RT.getIn(v, "httpUrl"));
		if (url == null) {
			if (RT.getIn(v, "command") != null) return new Entry(key, label, name, Kind.LOCAL, null, null, LOCAL_WORDS);
			return new Entry(key, label, name, Kind.INVALID, null, null, "This entry has no address.");
		}
		String checked;
		try {
			checked = McpServer.checkUrl(url);
		} catch (IllegalArgumentException ex) {
			return new Entry(key, label, name, Kind.INVALID, null, null, ex.getMessage());
		}
		if (name == null) return new Entry(key, label, null, Kind.INVALID, checked, null, "Give it a name with letters or digits.");
		String token = null;
		AMap<AString, ACell> headers = RT.ensureMap(RT.getIn(v, "headers"));
		if (headers != null) {
			for (var h : headers.entrySet()) {
				String hv = text(h.getValue());
				if (!"authorization".equals(h.getKey().toString().toLowerCase(Locale.ROOT)) || hv == null) {
					return new Entry(key, label, name, Kind.INVALID, checked, null,
						"It sends a header other than a bearer token, which Tau doesn't support yet.");
				}
				if (!hv.regionMatches(true, 0, "Bearer ", 0, 7)) {
					return new Entry(key, label, name, Kind.INVALID, checked, null,
						"Its Authorization header isn't a bearer token, which Tau doesn't support yet.");
				}
				token = hv.substring(7).strip();
			}
		}
		if (token != null && (token.isEmpty() || token.contains("${") || token.startsWith("$") || token.startsWith("<"))) {
			return new Entry(key, label, name, Kind.INVALID, checked, null,
				"Its token is a placeholder. Add the server, then paste the token itself.");
		}
		return new Entry(key, label, name, Kind.REMOTE, checked, token, null);
	}

	private static String text(ACell c) {
		return (c instanceof AString s && !s.toString().isBlank()) ? s.toString().strip() : null;
	}
}
