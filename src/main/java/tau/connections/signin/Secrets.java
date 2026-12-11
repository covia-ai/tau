package tau.connections.signin;

import java.util.function.Supplier;

import convex.core.data.AString;
import convex.core.data.Strings;
import tau.EmbeddedVenue;

/**
 * Where sign-in keeps its secrets: sealed in Tau's MCP servers adapter
 * ({@link tau.connections.McpServersAdapter#putToken}), beside the servers
 * whose tokens they keep fresh, and never in the owner's secret store, where
 * an Unrestricted agent could use them at any address (docs/SECURITY.md,
 * "MCP servers"). Written and read directly, never through an operation,
 * whose input would be a job record holding the value.
 */
public interface Secrets {

	/** The value stored as {@code name}, opened in memory; null when there is none. */
	String get(String name);

	/** Stores {@code value} as {@code name}, replacing what was there; false when it couldn't. */
	boolean put(String name, String value);

	/** Deletes {@code name}; false when there was nothing to delete. */
	boolean delete(String name);

	/** Every name kept. */
	java.util.List<String> names();

	/** The owner's sealed tokens on {@code venue}, for the principal {@code did} names at each call. */
	public static Secrets of(EmbeddedVenue venue, Supplier<String> did) {
		return new Secrets() {
			private tau.connections.McpServersAdapter adapter() {
				return venue.mcpServers();
			}

			private AString owner() {
				String d = did.get();
				return (d == null) ? null : Strings.create(d);
			}

			@Override
			public java.util.List<String> names() {
				AString o = owner();
				tau.connections.McpServersAdapter a = adapter();
				return (o == null || a == null) ? new java.util.ArrayList<>() : a.tokenNames(o);
			}

			@Override
			public String get(String name) {
				AString o = owner();
				tau.connections.McpServersAdapter a = adapter();
				return (o == null || a == null) ? null : a.token(o, name);
			}

			@Override
			public boolean put(String name, String value) {
				AString o = owner();
				tau.connections.McpServersAdapter a = adapter();
				if (o == null || a == null || value == null) return false;
				a.putToken(o, name, value);
				venue.durable();
				return true;
			}

			@Override
			public boolean delete(String name) {
				AString o = owner();
				tau.connections.McpServersAdapter a = adapter();
				if (o == null || a == null || !a.deleteToken(o, name)) return false;
				venue.durable();
				return true;
			}
		};
	}

	/**
	 * Moves what an older install kept in {@code did}'s secret store into the
	 * sealed tokens: each recorded MCP server's token, and each browser
	 * sign-in's sealed record ({@code OAUTH_<ID>} holding its own id) with the
	 * access tokens it names. Each is kept sealed first, then deleted from the
	 * secret store; the owner's other keys stay. Run whenever the owner's
	 * store opens; how many it moved.
	 */
	public static int moveFromVault(EmbeddedVenue venue, String did) {
		tau.connections.McpServersAdapter a = (venue == null || did == null) ? null : venue.mcpServers();
		covia.venue.SecretStore vault = (a == null) ? null : venue.secrets(did, false);
		if (vault == null) return 0;
		AString owner = Strings.create(did);
		java.util.Set<String> names = new java.util.LinkedHashSet<>();
		for (tau.connections.McpServer s : a.servers(owner)) if (s.secret() != null) names.add(s.secret());
		var listed = vault.list();
		for (long i = 0; i < listed.count(); i++) {
			String n = listed.get(i).toString();
			if (!n.startsWith(Sealed.PREFIX)) continue;
			java.util.List<String> bearers = signInBearers(n, open(vault, venue, n));
			if (bearers == null) continue;
			names.add(n);
			names.addAll(bearers);
		}
		int moved = 0;
		for (String n : names) {
			String value = open(vault, venue, n);
			if (value == null) continue;
			try {
				a.putToken(owner, n, value);
			} catch (IllegalArgumentException badName) {
				continue;
			}
			if (vault.deleteIfPresent(Strings.create(n))) moved++;
		}
		if (moved > 0) venue.durable();
		return moved;
	}

	private static String open(covia.venue.SecretStore vault, EmbeddedVenue venue, String name) {
		try {
			AString v = vault.decrypt(name, venue.secretKey());
			return (v == null) ? null : v.toString();
		} catch (RuntimeException e) {
			return null;
		}
	}

	/** The access-token secrets a sign-in's sealed record kept as {@code name} names, or null when it isn't one. */
	private static java.util.List<String> signInBearers(String name, String json) {
		if (json == null) return null;
		try {
			convex.core.data.ACell c = convex.core.util.JSON.parse(json);
			convex.core.data.ACell id = convex.core.lang.RT.getIn(c, "id");
			if (!(id instanceof AString) || !Sealed.secretName(id.toString()).equals(name)) return null;
			java.util.List<String> out = new java.util.ArrayList<>();
			convex.core.data.AVector<convex.core.data.ACell> bs = convex.core.lang.RT.ensureVector(
				convex.core.lang.RT.getIn(c, "bearerSecrets"));
			if (bs != null) for (convex.core.data.ACell b : bs) if (b instanceof AString) out.add(b.toString());
			return out;
		} catch (RuntimeException e) {
			return null;
		}
	}
}
