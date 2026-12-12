package tau.connections;

import java.util.ArrayList;
import java.util.List;

import convex.core.data.AString;

/**
 * What the MCP servers tab does, as the owner (docs/CONNECTIONS.md, "MCP
 * servers"): add a server after a good Test, test it again, switch its
 * tools, replace its token and remove it. Every call blocks; the screen makes
 * them off the event thread. The record is kept by {@link McpServersAdapter},
 * which only this class writes, and each server's bearer token by the same
 * adapter, sealed under {@link McpServer#secretName}, out of the owner's
 * secret store and so out of every agent's reach, Unrestricted ones
 * included.
 *
 * <p>Nothing half-added stays: a server is recorded, and its token stored,
 * only after its Test passes. Adding one with a token is refused while the
 * owner's assistant is Unrestricted, as connecting a platform is: an
 * Unrestricted agent and the owner's connections are never there together
 * (docs/CONNECTIONS.md, "An Unrestricted agent"). Removing deletes the record
 * and the token.</p>
 */
public final class McpServers {

	/** What this needs from the app: the owner, the record, and the owner's secret store. */
	public interface Access {
		/** The owner's DID, or null before the venue is up. */
		AString owner();

		/** The adapter keeping the record, or null before the venue is up. */
		McpServersAdapter adapter();

		/** Keeps token {@code name}, replacing any; false when it couldn't. */
		boolean storeSecret(String name, String value);

		/** Deletes token {@code name}; false when there was none. */
		boolean deleteSecret(String name);

		/** Token {@code name}, opened in memory, or null. */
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

				@Override
				public boolean storeSecret(String name, String value) {
					AString o = owner();
					McpServersAdapter a = adapter();
					if (o == null || a == null || value == null || value.isBlank()) return false;
					a.putToken(o, name, value.strip());
					venue.get().durable();
					return true;
				}

				@Override
				public boolean deleteSecret(String name) {
					AString o = owner();
					McpServersAdapter a = adapter();
					if (o == null || a == null || !a.deleteToken(o, name)) return false;
					venue.get().durable();
					return true;
				}

				@Override
				public String readSecret(String name) {
					AString o = owner();
					McpServersAdapter a = adapter();
					return (o == null || a == null) ? null : a.token(o, name);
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

	/** Why a signed-in server's token isn't replaced or removed by hand. */
	public static final String SIGNED_IN = "This server is signed in, so Tau keeps its token fresh. Sign in again to "
		+ "renew it, or sign out to remove it.";

	private final Access access;
	private final McpProbe probe;
	private final java.util.function.Predicate<String> signedIn;

	public McpServers(Access access) {
		this(access, McpProbe.STRICT, s -> false);
	}

	/**
	 * The tab's actions, where {@code signedIn} says whether a secret's token
	 * is one a browser sign-in keeps fresh (such a server is renewed by
	 * signing in again and removed by signing out, never by hand).
	 */
	public McpServers(Access access, java.util.function.Predicate<String> signedIn) {
		this(access, McpProbe.STRICT, signedIn);
	}

	McpServers(Access access, McpProbe probe) {
		this(access, probe, s -> false);
	}

	McpServers(Access access, McpProbe probe, java.util.function.Predicate<String> signedIn) {
		this.access = access;
		this.probe = probe;
		this.signedIn = (signedIn == null) ? s -> false : signedIn;
	}

	/** Whether {@code s}'s token is kept fresh by a browser sign-in. */
	public boolean signedIn(McpServer s) {
		return s != null && s.secret() != null && signedIn.test(s.secret());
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
		synchronized (a) {
			if (get(name) != null) return new Outcome(null, r, "You already have a server called " + name + ". Choose another name.");
			if (withToken && !access.storeSecret(secret, token.strip())) {
				return new Outcome(null, r, "Couldn't save the token. Nothing was added.");
			}
			McpServer s = new McpServer(name, McpServer.clean(label, 40), checked, secret, r.serverName(), r.serverVersion(),
				McpServer.merge(List.of(), r.tools()), true, System.currentTimeMillis());
			a.save(owner, s);
			return new Outcome(s, r, null);
		}
	}

	/** Why an action that probed is not saved: the server went, or changed, while the probe was out. */
	static final String GONE = "That server was removed or changed while it was being tested. Nothing was saved.";

	/**
	 * The record as it is now, when it is still the server {@code was} (same
	 * address and secret), or null when it was removed or replaced while a
	 * probe was out. Call holding the adapter's lock, so nothing changes
	 * between this read and the save that follows.
	 */
	private McpServer still(McpServer was) {
		McpServer now = get(was.name());
		if (now == null || !now.url().equals(was.url()) || !java.util.Objects.equals(now.secret(), was.secret())) return null;
		return now;
	}

	/** Tests server {@code name} again with its stored token, and refreshes its tools, keeping the owner's switches. */
	public Outcome test(String name) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		McpServer s = get(name);
		if (owner == null || a == null || s == null) return new Outcome(null, null, "That server isn't added.");
		String token = (s.secret() == null) ? null : access.readSecret(s.secret());
		if (s.secret() != null && token == null) {
			synchronized (a) {
				McpServer now = still(s);
				if (now == null) return new Outcome(null, null, GONE);
				McpServer marked = new McpServer(now.name(), now.label(), now.url(), now.secret(), now.serverName(),
					now.serverVersion(), now.tools(), false, System.currentTimeMillis());
				a.save(owner, marked);
				return new Outcome(marked, null, "Its token is missing. Replace the token to use it again.");
			}
		}
		McpProbe.Result r = probe.run(s.url(), token);
		synchronized (a) {
			// Save on top of the record as it is now: a Remove or a switch made while the probe was out stands.
			McpServer now = still(s);
			if (now == null) return new Outcome(null, r, GONE);
			McpServer next = r.ok()
				? new McpServer(now.name(), now.label(), now.url(), now.secret(), r.serverName(), r.serverVersion(),
					McpServer.merge(now.tools(), r.tools()), true, System.currentTimeMillis())
				: new McpServer(now.name(), now.label(), now.url(), now.secret(), now.serverName(), now.serverVersion(),
					now.tools(), false, System.currentTimeMillis());
			a.save(owner, next);
			return new Outcome(next, r, null);
		}
	}

	/** Switches tool {@code tool} of server {@code name} on or off; the server as recorded, or null. */
	public McpServer setTool(String name, String tool, boolean on) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		if (owner == null || a == null) return null;
		synchronized (a) {
			McpServer s = get(name);
			if (s == null || s.tool(tool) == null) return s;
			McpServer next = s.switched(tool, on);
			a.save(owner, next);
			return next;
		}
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
		if (signedIn(s)) return new Outcome(s, null, SIGNED_IN);
		if (token == null || token.isBlank()) return new Outcome(s, null, "Paste the new token.");
		if (access.assistantUnrestricted()) return new Outcome(s, null, UNRESTRICTED);
		McpProbe.Result r = probe.run(s.url(), token.strip());
		if (!r.ok()) return new Outcome(s, r, null);
		String secret = McpServer.secretName(s.name());
		synchronized (a) {
			// A Remove while the new token was tested stands: no record and no token come back.
			McpServer now = still(s);
			if (now == null) return new Outcome(null, r, GONE);
			if (!access.storeSecret(secret, token.strip())) return new Outcome(now, r, "Couldn't save the token. The old one is kept.");
			McpServer next = new McpServer(now.name(), now.label(), now.url(), secret, r.serverName(), r.serverVersion(),
				McpServer.merge(now.tools(), r.tools()), true, System.currentTimeMillis());
			a.save(owner, next);
			return new Outcome(next, r, null);
		}
	}

	/**
	 * Removes server {@code name}: its record, so no agent can use its tools,
	 * and its token. True when it was there. A signed-in server is not removed
	 * here: signing out removes it, so its sign-in can't write the token again.
	 */
	public boolean remove(String name) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		if (owner == null || a == null) return false;
		synchronized (a) {
			McpServer s = get(name);
			if (s == null || signedIn(s)) return false;
			a.delete(owner, name);
			access.deleteSecret(McpServer.secretName(name));
			if (s.secret() != null && !s.secret().equals(McpServer.secretName(name))) access.deleteSecret(s.secret());
			return true;
		}
	}

	/** Why no browser sign-in may start now, or null: as for adding a server with a token. */
	public String signInRefusal() {
		if (access.owner() == null || access.adapter() == null) return NOT_READY;
		return access.assistantUnrestricted() ? UNRESTRICTED : null;
	}

	/**
	 * Records the signed-in server {@code name} at {@code url}, whose token a
	 * browser sign-in has just put in {@code bearerSecret}, once a Test with
	 * that token passes. Signing in again refreshes the server already there,
	 * keeping the owner's switches; a server of that name with another secret
	 * is never replaced. Tools start as they do for a server added with a
	 * pasted token. Nothing is recorded when the Test fails.
	 */
	public Outcome addSignedIn(String name, String label, String url, String bearerSecret) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		if (owner == null || a == null) return new Outcome(null, null, NOT_READY);
		if (!McpServer.validName(name)) return new Outcome(null, null, "Give the server a name with letters or digits.");
		String checked;
		try {
			checked = McpServer.checkUrl(url);
		} catch (IllegalArgumentException e) {
			return new Outcome(null, null, e.getMessage());
		}
		McpServer before = get(name);
		if (before != null && !bearerSecret.equals(before.secret())) {
			return new Outcome(null, null, "You already have a server called " + name + ". Remove it first to sign in instead.");
		}
		if (access.assistantUnrestricted()) return new Outcome(null, null, UNRESTRICTED);
		String token = access.readSecret(bearerSecret);
		if (token == null) return new Outcome(null, null, "The sign-in left no token for it. Sign in again.");
		McpProbe.Result r = probe.run(checked, token);
		if (!r.ok()) return new Outcome(null, r, null);
		synchronized (a) {
			McpServer now = get(name);
			// Signed out (or replaced) while the probe was out: that stands.
			if (before != null && (now == null || !bearerSecret.equals(now.secret()))) return new Outcome(null, r, GONE);
			if (before == null && now != null && !bearerSecret.equals(now.secret())) {
				return new Outcome(null, r, "You already have a server called " + name + ". Remove it first to sign in instead.");
			}
			McpServer s = new McpServer(name, McpServer.clean(label, 40), checked, bearerSecret, r.serverName(), r.serverVersion(),
				McpServer.merge((now == null) ? List.of() : now.tools(), r.tools()), true, System.currentTimeMillis());
			a.save(owner, s);
			return new Outcome(s, r, null);
		}
	}

	/**
	 * Forgets server {@code name}'s record and switches, whether or not it is
	 * signed in: for signing out and for a service dropped on signing in
	 * again. Its token is sign-in's, which deletes it.
	 */
	public void forget(String name) {
		AString owner = access.owner();
		McpServersAdapter a = access.adapter();
		if (owner == null || a == null || !McpServer.validName(name)) return;
		synchronized (a) {
			a.delete(owner, name);
		}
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
