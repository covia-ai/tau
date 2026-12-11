package tau.connections;

import java.util.ArrayList;
import java.util.List;

import convex.core.data.AString;

/**
 * What the MCP servers tab does, as the owner (docs/CONNECTIONS.md, "MCP
 * servers"): add a server after a good Test, test it again, switch its
 * tools, replace its token and remove it. Every call blocks; the screen makes
 * them off the event thread. The record is kept by {@link McpServersAdapter},
 * which only this class writes, and each server's bearer token by the
 * owner's secret store under {@link McpServer#secretName}.
 *
 * <p>Nothing half-added stays: a server is recorded, and its token stored,
 * only after its Test passes. Adding is refused while the owner's assistant
 * is Unrestricted, as connecting a platform is, since such an agent can use
 * every stored token. Removing deletes the record and the token.</p>
 */
public final class McpServers {

	/** What this needs from the app: the owner, the record, and the owner's secret store. */
	public interface Access {
		/** The owner's DID, or null before the venue is up. */
		AString owner();

		/** The adapter keeping the record, or null before the venue is up. */
		McpServersAdapter adapter();

		/** Stores secret {@code name}, replacing any; false when it couldn't. */
		boolean storeSecret(String name, String value);

		/** Deletes secret {@code name}; false when there was none. */
		boolean deleteSecret(String name);

		/** Secret {@code name}, decrypted in memory, or null. */
		String readSecret(String name);

		/** Whether the owner's assistant is Unrestricted. */
		boolean assistantUnrestricted();

		/**
		 * Access through the venue {@code venue} gives, as the person {@code did}
		 * names (null before either is there), with {@code unrestricted} saying
		 * whether their assistant is Unrestricted.
		 */
		static Access of(java.util.function.Supplier<tau.EmbeddedVenue> venue, java.util.function.Supplier<String> did,
				java.util.function.BooleanSupplier unrestricted) {
			return new Access() {
				@Override
				public AString owner() {
					String d = (venue.get() == null) ? null : did.get();
					return (d == null) ? null : convex.core.data.Strings.create(d);
				}

				@Override
				public McpServersAdapter adapter() {
					tau.EmbeddedVenue v = venue.get();
					return (v == null) ? null : v.mcpServers();
				}

				private covia.venue.SecretStore store(boolean ensure) {
					tau.EmbeddedVenue v = venue.get();
					String d = did.get();
					return (v == null || d == null) ? null : v.secrets(d, ensure);
				}

				@Override
				public boolean storeSecret(String name, String value) {
					covia.venue.SecretStore s = store(true);
					if (s == null || value == null || value.isBlank()) return false;
					s.store(name, value.strip(), venue.get().secretKey());
					venue.get().durable();
					return true;
				}

				@Override
				public boolean deleteSecret(String name) {
					covia.venue.SecretStore s = store(false);
					if (s == null || !s.deleteIfPresent(convex.core.data.Strings.create(name))) return false;
					venue.get().durable();
					return true;
				}

				@Override
				public String readSecret(String name) {
					covia.venue.SecretStore s = store(false);
					if (s == null) return null;
					try {
						AString value = s.decrypt(name, venue.get().secretKey());
						return (value == null) ? null : value.toString();
					} catch (RuntimeException e) {
						return null;
					}
				}

				@Override
				public boolean assistantUnrestricted() {
					return unrestricted.getAsBoolean();
				}
			};
		}
	}

	/** The outcome of an add, a test or a token change: the server as recorded (or null), the Test, and a problem in words. */
	public record Outcome(McpServer server, McpProbe.Result test, String problem) {
		public boolean ok() {
			return problem == null && (test == null || test.ok());
		}
	}

	/** Why nothing can be added while the assistant may do everything. */
	public static final String UNRESTRICTED = "Your assistant is Unrestricted, so it could use any stored token. "
		+ "Switch it to the safer permissions before adding a server with a token.";
	static final String NOT_READY = "Your Home isn't running yet. Nothing was saved; try again in a moment.";

	private final Access access;
	private final McpProbe probe;

	public McpServers(Access access) {
		this(access, McpProbe.STRICT);
	}

	McpServers(Access access, McpProbe probe) {
		this.access = access;
		this.probe = probe;
	}

	/** The owner's servers, in name order; empty before the venue is up. */
	public List<McpServer> list() {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		return (owner == null || a == null) ? List.of() : a.servers(owner);
	}

	/** Server {@code name}, or null. */
	public McpServer get(String name) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		return (owner == null || a == null) ? null : a.server(owner, name);
	}

	/** Why {@code label} and {@code url} won't do for a new server, or null when they will. */
	public String problem(String label, String url) {
		String name = McpServer.slug(label);
		if (!McpServer.validName(name)) return "Give the server a name with letters or digits.";
		try {
			McpServer.checkUrl(url);
		} catch (IllegalArgumentException e) {
			return e.getMessage();
		}
		if (get(name) != null) return "You already have a server called " + name + ". Choose another name.";
		return null;
	}

	/**
	 * Tests the server at {@code url} with {@code token} (or none), then, when
	 * the Test passes, stores the token and records the server with its tools
	 * switched to their defaults. Nothing is kept when it fails.
	 */
	public Outcome add(String label, String url, String token) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		if (owner == null || a == null) return new Outcome(null, null, NOT_READY);
		String problem = problem(label, url);
		if (problem != null) return new Outcome(null, null, problem);
		boolean withToken = token != null && !token.isBlank();
		if (withToken && access.assistantUnrestricted()) return new Outcome(null, null, UNRESTRICTED);
		String name = McpServer.slug(label);
		String checked = McpServer.checkUrl(url);
		McpProbe.Result r = probe.run(checked, withToken ? token.strip() : null);
		if (!r.ok()) return new Outcome(null, r, null);
		String secret = withToken ? McpServer.secretName(name) : null;
		if (withToken && !access.storeSecret(secret, token.strip())) {
			return new Outcome(null, r, "Couldn't save the token. Nothing was added.");
		}
		McpServer s = new McpServer(name, McpServer.clean(label, 40), checked, secret, r.serverName(), r.serverVersion(),
			McpServer.merge(List.of(), r.tools()), true, System.currentTimeMillis());
		a.save(owner, s);
		return new Outcome(s, r, null);
	}

	/** Tests server {@code name} again with its stored token, and refreshes its tools, keeping the owner's switches. */
	public Outcome test(String name) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		McpServer s = get(name);
		if (owner == null || a == null || s == null) return new Outcome(null, null, "That server isn't added.");
		String token = (s.secret() == null) ? null : access.readSecret(s.secret());
		if (s.secret() != null && token == null) {
			McpServer marked = new McpServer(s.name(), s.label(), s.url(), s.secret(), s.serverName(), s.serverVersion(),
				s.tools(), false, System.currentTimeMillis());
			a.save(owner, marked);
			return new Outcome(marked, null, "Its token is missing. Replace the token to use it again.");
		}
		McpProbe.Result r = probe.run(s.url(), token);
		McpServer next = r.ok()
			? new McpServer(s.name(), s.label(), s.url(), s.secret(), r.serverName(), r.serverVersion(),
				McpServer.merge(s.tools(), r.tools()), true, System.currentTimeMillis())
			: new McpServer(s.name(), s.label(), s.url(), s.secret(), s.serverName(), s.serverVersion(), s.tools(), false,
				System.currentTimeMillis());
		a.save(owner, next);
		return new Outcome(next, r, null);
	}

	/** Switches tool {@code tool} of server {@code name} on or off; the server as recorded, or null. */
	public McpServer setTool(String name, String tool, boolean on) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		McpServer s = get(name);
		if (owner == null || a == null || s == null || s.tool(tool) == null) return s;
		McpServer next = s.switched(tool, on);
		a.save(owner, next);
		return next;
	}

	/**
	 * Replaces server {@code name}'s token with {@code token} after it passes
	 * a Test, keeping the old one when it doesn't.
	 */
	public Outcome replaceToken(String name, String token) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		McpServer s = get(name);
		if (owner == null || a == null || s == null) return new Outcome(null, null, "That server isn't added.");
		if (token == null || token.isBlank()) return new Outcome(s, null, "Paste the new token.");
		if (access.assistantUnrestricted()) return new Outcome(s, null, UNRESTRICTED);
		McpProbe.Result r = probe.run(s.url(), token.strip());
		if (!r.ok()) return new Outcome(s, r, null);
		String secret = McpServer.secretName(s.name());
		if (!access.storeSecret(secret, token.strip())) return new Outcome(s, r, "Couldn't save the token. The old one is kept.");
		McpServer next = new McpServer(s.name(), s.label(), s.url(), secret, r.serverName(), r.serverVersion(),
			McpServer.merge(s.tools(), r.tools()), true, System.currentTimeMillis());
		a.save(owner, next);
		return new Outcome(next, r, null);
	}

	/** Removes server {@code name}: its record, so no agent can use its tools, and its token. True when it was there. */
	public boolean remove(String name) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		McpServer s = get(name);
		if (owner == null || a == null || s == null) return false;
		a.delete(owner, name);
		access.deleteSecret(McpServer.secretName(name));
		if (s.secret() != null && !s.secret().equals(McpServer.secretName(name))) access.deleteSecret(s.secret());
		return true;
	}

	/** Adds each addable entry of an import, in order; one outcome per entry tried. */
	public List<Outcome> addAll(List<McpConfigImport.Entry> entries) {
		List<Outcome> out = new ArrayList<>();
		for (McpConfigImport.Entry e : entries) {
			if (!e.addable()) continue;
			out.add(add(e.label(), e.url(), e.token()));
		}
		return out;
	}
}
