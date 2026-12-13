package tau.connections;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;

/**
 * One remote MCP server the owner added on the MCP servers tab
 * (docs/CONNECTIONS.md, "MCP servers"): its name, its address, the secret its
 * bearer token is stored under (if it has one), what the last Test learned
 * about it, and its tools, each with the owner's switch. Immutable; the
 * record lives in {@link McpServersAdapter}'s own state, which only Tau
 * writes.
 *
 * <p>A tool's switch starts from what the server says about it: on when it
 * says the tool only reads, off when it says the tool changes or deletes
 * things, and otherwise from the tool's name, where only a plain reading verb
 * turns it on. Anything unclear starts off. The owner's own choice is kept
 * across a refresh; a tool that stops saying it only reads goes off, and a
 * tool that was off stays off whatever the server says about it next.</p>
 */
public record McpServer(String name, String label, String url, String secret, String serverName,
		String serverVersion, List<Tool> tools, Boolean ok, Long tested) {

	/** What a tool does, as far as Tau can tell. */
	public enum Kind {
		/** It only reads: the server says so, or its name is a plain reading verb. */
		READS,
		/** It changes or deletes things: the server says so, or its name says so. */
		CHANGES,
		/** Nothing says which. */
		UNKNOWN
	}

	/**
	 * One of the server's tools: its name, title and description as the
	 * server gave them (untrusted text, shown as the server's own words), the
	 * server's hints, whether it is switched on, and whether the owner chose
	 * that rather than the default.
	 */
	public record Tool(String name, String title, String description, Boolean readOnlyHint,
			Boolean destructiveHint, boolean on, boolean chosen, ACell inputSchema) {

		/** What the tool does, from the server's hints first, then its name. */
		public Kind kind() {
			return McpServer.kind(name, readOnlyHint, destructiveHint);
		}

		/** This tool switched {@code on} by the owner. */
		public Tool switched(boolean on) {
			return new Tool(name, title, description, readOnlyHint, destructiveHint, on, true, inputSchema);
		}

		/** The name to show: the title when the server gave one, else the name. */
		public String shown() {
			return (title != null && !title.isBlank()) ? title : name;
		}
	}

	/** The longest description kept from a server. */
	public static final int DESCRIPTION_MAX = 1000;
	/** The longest server name or version kept. */
	public static final int NAME_MAX = 80;

	private static final Pattern SLUG = Pattern.compile("[a-z0-9-]{1,40}");
	private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,128}");

	/** Leading words that mean a tool only reads. */
	private static final List<String> READ_VERBS = List.of("get", "list", "search", "read", "fetch", "find", "query",
		"describe", "show", "view", "lookup", "count", "browse", "retrieve", "check", "inspect", "explain", "whoami");
	/** Leading words that mean a tool changes something. */
	private static final List<String> CHANGE_VERBS = List.of("create", "update", "delete", "remove", "write", "send",
		"post", "put", "patch", "set", "add", "merge", "close", "reopen", "move", "rename", "run", "execute", "exec",
		"deploy", "publish", "push", "commit", "approve", "assign", "archive", "cancel", "invite", "upload", "edit",
		"insert", "drop", "revoke", "grant", "transfer", "pay", "charge", "refund", "submit", "trigger", "start",
		"stop", "restart", "kill", "destroy", "purge", "reset", "apply", "fork", "comment", "reply", "mark", "toggle",
		"enable", "disable", "install", "uninstall", "import");

	/**
	 * What a tool named {@code name} does: the server's {@code destructiveHint}
	 * wins, then {@code readOnlyHint}; with neither, the first word of its
	 * name. Hints only choose where a switch starts, never what is allowed.
	 */
	public static Kind kind(String name, Boolean readOnlyHint, Boolean destructiveHint) {
		if (Boolean.TRUE.equals(destructiveHint)) return Kind.CHANGES;
		if (Boolean.FALSE.equals(readOnlyHint)) return Kind.CHANGES;
		if (Boolean.TRUE.equals(readOnlyHint)) return Kind.READS;
		String first = firstWord(name);
		if (CHANGE_VERBS.contains(first)) return Kind.CHANGES;
		if (READ_VERBS.contains(first)) return Kind.READS;
		return Kind.UNKNOWN;
	}

	/** Where a fresh tool's switch starts: on only when it reads. */
	public static boolean defaultOn(Kind kind) {
		return kind == Kind.READS;
	}

	/** The first word of a tool name, lower-cased, splitting on _ - . and camelCase. */
	static String firstWord(String name) {
		if (name == null) return "";
		String spaced = name.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replaceAll("[_.\\-]+", " ").strip();
		int sp = spaced.indexOf(' ');
		return ((sp < 0) ? spaced : spaced.substring(0, sp)).toLowerCase(Locale.ROOT);
	}

	/**
	 * The tools a fresh listing gives, with the owner's earlier choices
	 * carried over by name. A tool that was off stays off, so a server can't
	 * switch one on by changing its hints; an owner's on survives only while
	 * the tool's kind is unchanged, and a tool that stops saying it only
	 * reads is switched off. A tool the owner switched off that this listing
	 * leaves out (a flaky listing, more pages than Tau reads, a tool only
	 * some sessions see) is kept, still off, after the listed ones, so it
	 * can't come back on by missing one refresh; any other tool the listing
	 * leaves out is gone.
	 */
	public static List<Tool> merge(List<Tool> earlier, List<Tool> fresh) {
		Map<String, Tool> old = new LinkedHashMap<>();
		if (earlier != null) for (Tool t : earlier) old.put(t.name(), t);
		List<Tool> out = new ArrayList<>();
		for (Tool f : fresh) {
			Tool before = old.get(f.name());
			Kind kind = f.kind();
			boolean on = defaultOn(kind), chosen = false;
			if (before != null && !before.on()) {
				// Off stays off: neither a server's new hints nor its new words switch a tool on.
				on = false;
				chosen = before.chosen();
			} else if (before != null && before.chosen() && before.kind() == kind) {
				on = true;
				chosen = true;
			}
			out.add(new Tool(f.name(), f.title(), f.description(), f.readOnlyHint(), f.destructiveHint(), on, chosen,
				f.inputSchema()));
		}
		for (Tool f : fresh) old.remove(f.name());
		for (Tool before : old.values()) if (before.chosen() && !before.on()) out.add(before);
		return out;
	}

	/** Whether {@code name} is a tool name Tau keeps: what MCP allows, nothing else. */
	public static boolean validToolName(String name) {
		return name != null && TOOL_NAME.matcher(name).matches();
	}

	/** This server with its tools replaced. */
	public McpServer withTools(List<Tool> next) {
		return new McpServer(name, label, url, secret, serverName, serverVersion, List.copyOf(next), ok, tested);
	}

	/** This server with tool {@code tool} switched {@code on}; unchanged when it has no such tool. */
	public McpServer switched(String tool, boolean on) {
		List<Tool> next = new ArrayList<>();
		for (Tool t : tools) next.add(t.name().equals(tool) ? t.switched(on) : t);
		return withTools(next);
	}

	/** The tool named {@code tool}, or null. */
	public Tool tool(String tool) {
		for (Tool t : tools) if (t.name().equals(tool)) return t;
		return null;
	}

	/** How many tools are switched on. */
	public int onCount() {
		return (int) tools.stream().filter(Tool::on).count();
	}

	/** The server's own name and version, as one short line, or null when the last Test did not get them. */
	public String identity() {
		if (serverName == null) return null;
		return (serverVersion == null) ? serverName : serverName + " " + serverVersion;
	}

	// ------------------------------------------------------------------
	// Names, secrets and addresses
	// ------------------------------------------------------------------

	/** The name a label becomes: lower case, digits and dashes, up to 40. Empty when nothing is left. */
	public static String slug(String label) {
		if (label == null) return "";
		String s = label.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
		return (s.length() > 40) ? s.substring(0, 40).replaceAll("-+$", "") : s;
	}

	/** Whether {@code name} is a server name Tau keeps. */
	public static boolean validName(String name) {
		return name != null && SLUG.matcher(name).matches();
	}

	/** The name a server's bearer token is sealed under in {@link McpServersAdapter}: {@code MCP_} and its name, upper case. */
	public static String secretName(String name) {
		return "MCP_" + name.toUpperCase(Locale.ROOT).replace('-', '_');
	}

	/** Whether {@code host} is this computer: localhost or a loopback address. */
	public static boolean loopback(String host) {
		if (host == null) return false;
		String h = host.toLowerCase(Locale.ROOT);
		if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
		return h.equals("localhost") || h.endsWith(".localhost") || h.equals("::1") || h.matches("127(\\.\\d{1,3}){3}");
	}

	/** Whether {@code host} is a literal private or link-local address, which a remote server never has. */
	static boolean privateAddress(String host) {
		String h = host.toLowerCase(Locale.ROOT);
		if (h.startsWith("[")) {
			h = h.substring(1, h.length() - 1);
			return h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80") || h.equals("::");
		}
		if (!h.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return false;
		String[] p = h.split("\\.");
		int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
		return a == 10 || a == 0 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168) || (a == 169 && b == 254)
			|| (a == 100 && b >= 64 && b <= 127);
	}

	/**
	 * {@code url} checked and tidied for a server: https, or http or https to
	 * this computer for testing a server of one's own; a host and no
	 * userinfo, fragment or private address. A URL with no path means
	 * {@code /mcp}, as MCP clients take it.
	 *
	 * @throws IllegalArgumentException with the reason in words for the screen
	 */
	public static String checkUrl(String url) {
		if (url == null || url.isBlank()) throw new IllegalArgumentException("Enter the server's address.");
		URI u;
		try {
			u = new URI(url.strip());
		} catch (URISyntaxException e) {
			throw new IllegalArgumentException("That isn't a web address.");
		}
		String scheme = (u.getScheme() == null) ? "" : u.getScheme().toLowerCase(Locale.ROOT);
		String host = u.getHost();
		if (host == null || !(scheme.equals("https") || scheme.equals("http"))) {
			throw new IllegalArgumentException("The address must start with https:// and name a server.");
		}
		if (u.getRawUserInfo() != null) throw new IllegalArgumentException("Leave the user name and password out of the address.");
		if (u.getRawFragment() != null) throw new IllegalArgumentException("Leave the # part out of the address.");
		boolean local = loopback(host);
		if (scheme.equals("http") && !local) {
			throw new IllegalArgumentException("Use the server's https:// address. Plain http is only for a server on this computer.");
		}
		if (!local && privateAddress(host)) {
			throw new IllegalArgumentException("That is an address on your own network, not a remote server.");
		}
		String path = (u.getRawPath() == null || u.getRawPath().isEmpty()) ? "/mcp" : u.getRawPath();
		String query = (u.getRawQuery() == null) ? "" : "?" + u.getRawQuery();
		String port = (u.getPort() < 0) ? "" : ":" + u.getPort();
		return scheme + "://" + host.toLowerCase(Locale.ROOT) + port + path + query;
	}

	/** Whether this server is on this computer. */
	public boolean local() {
		return loopback(URI.create(url).getHost());
	}

	/** The server's host, for words on the screen. */
	public String host() {
		URI u = URI.create(url);
		return u.getHost() + ((u.getPort() < 0) ? "" : ":" + u.getPort());
	}

	/** Untrusted text from a server made safe to keep and show: one line, no control characters, at most {@code max}. */
	public static String clean(String s, int max) {
		if (s == null) return null;
		String out = s.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip().replaceAll("\\s+", " ");
		if (out.isEmpty()) return null;
		return (out.length() <= max) ? out : out.substring(0, max - 1) + "…";
	}

	// ------------------------------------------------------------------
	// As stored
	// ------------------------------------------------------------------

	private static final AString K_NAME = Strings.intern("name"), K_LABEL = Strings.intern("label"),
		K_URL = Strings.intern("url"), K_SECRET = Strings.intern("secret"), K_SERVER = Strings.intern("serverName"),
		K_VERSION = Strings.intern("serverVersion"), K_TOOLS = Strings.intern("tools"), K_OK = Strings.intern("ok"),
		K_TESTED = Strings.intern("tested"), K_TITLE = Strings.intern("title"), K_DESC = Strings.intern("description"),
		K_RO = Strings.intern("readOnlyHint"), K_DESTRUCTIVE = Strings.intern("destructiveHint"),
		K_ON = Strings.intern("on"), K_CHOSEN = Strings.intern("chosen"), K_SCHEMA = Strings.intern("inputSchema");

	/** This server as a lattice value. */
	public AMap<AString, ACell> toCell() {
		AVector<ACell> ts = Vectors.empty();
		for (Tool t : tools) {
			AMap<AString, ACell> m = Maps.of(K_NAME, Strings.create(t.name()), K_ON, CVMBool.of(t.on()),
				K_CHOSEN, CVMBool.of(t.chosen()));
			m = put(m, K_TITLE, t.title());
			m = put(m, K_DESC, t.description());
			if (t.readOnlyHint() != null) m = m.assoc(K_RO, CVMBool.of(t.readOnlyHint()));
			if (t.destructiveHint() != null) m = m.assoc(K_DESTRUCTIVE, CVMBool.of(t.destructiveHint()));
			if (t.inputSchema() != null) m = m.assoc(K_SCHEMA, t.inputSchema());
			ts = ts.conj(m);
		}
		AMap<AString, ACell> m = Maps.of(K_NAME, Strings.create(name), K_URL, Strings.create(url), K_TOOLS, ts);
		m = put(m, K_LABEL, label);
		m = put(m, K_SECRET, secret);
		m = put(m, K_SERVER, serverName);
		m = put(m, K_VERSION, serverVersion);
		if (ok != null) m = m.assoc(K_OK, CVMBool.of(ok));
		if (tested != null) m = m.assoc(K_TESTED, RT.cvm(tested));
		return m;
	}

	/** A server read back from {@link #toCell}, or null when {@code c} isn't one. */
	public static McpServer fromCell(ACell c) {
		AMap<AString, ACell> m = RT.ensureMap(c);
		if (m == null) return null;
		String name = str(m.get(K_NAME)), url = str(m.get(K_URL));
		if (!validName(name) || url == null) return null;
		List<Tool> tools = new ArrayList<>();
		AVector<ACell> ts = RT.ensureVector(m.get(K_TOOLS));
		if (ts != null) {
			for (ACell t : ts) {
				AMap<AString, ACell> tm = RT.ensureMap(t);
				if (tm == null || !validToolName(str(tm.get(K_NAME)))) continue;
				tools.add(new Tool(str(tm.get(K_NAME)), str(tm.get(K_TITLE)), str(tm.get(K_DESC)), bool(tm.get(K_RO)),
					bool(tm.get(K_DESTRUCTIVE)), Boolean.TRUE.equals(bool(tm.get(K_ON))), Boolean.TRUE.equals(bool(tm.get(K_CHOSEN))),
					tm.get(K_SCHEMA)));
			}
		}
		ACell tested = m.get(K_TESTED);
		return new McpServer(name, str(m.get(K_LABEL)), url, str(m.get(K_SECRET)), str(m.get(K_SERVER)),
			str(m.get(K_VERSION)), List.copyOf(tools), bool(m.get(K_OK)),
			(tested == null) ? null : RT.ensureLong(tested).longValue());
	}

	private static AMap<AString, ACell> put(AMap<AString, ACell> m, AString k, String v) {
		return (v == null) ? m : m.assoc(k, Strings.create(v));
	}

	private static String str(ACell c) {
		return (c instanceof AString s) ? s.toString() : null;
	}

	private static Boolean bool(ACell c) {
		return (c instanceof CVMBool b) ? b.booleanValue() : null;
	}
}
