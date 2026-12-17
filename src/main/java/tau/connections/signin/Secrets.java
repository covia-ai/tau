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
	 * sealed tokens, once per owner: each recorded MCP server's token, and each
	 * browser sign-in's sealed record ({@code OAUTH_<ID>}, a whole record
	 * holding its own id) one of whose access tokens a recorded server names.
	 * Only names the server record (which only Tau writes) gives are taken,
	 * so a record an agent planted in the store moves none of the owner's
	 * other keys. A sign-in record moves needing sign-in again, with no
	 * refresh token, revocation address or client secret
	 * ({@link Sealed#movedFromVault}): an agent could have written it, so
	 * nothing it names is sent to. Each is kept sealed first, then deleted
	 * from the secret store. Run whenever the owner's store opens; how many
	 * it moved.
	 */
	public static int moveFromVault(EmbeddedVenue venue, String did) {
		tau.connections.McpServersAdapter a = (venue == null || did == null) ? null : venue.mcpServers();
		covia.venue.SecretStore vault = (a == null) ? null : venue.secrets(did, false);
		if (vault == null) return 0;
		AString owner = Strings.create(did);
		if (a.moved(owner)) return 0;
		java.util.Set<String> recorded = new java.util.LinkedHashSet<>();
		for (tau.connections.McpServer s : a.servers(owner)) if (s.secret() != null) recorded.add(s.secret());
		java.util.Set<String> names = new java.util.LinkedHashSet<>(recorded);
		var listed = vault.list();
		for (long i = 0; i < listed.count(); i++) {
			String n = listed.get(i).toString();
			if (!n.startsWith(Sealed.PREFIX)) continue;
			Sealed sealed = Sealed.fromJson(open(vault, venue, n));
			if (sealed == null || !Sealed.secretName(sealed.id()).equals(n)) continue;
			if (sealed.bearerSecrets().stream().anyMatch(recorded::contains)) names.add(n);
		}
		int moved = 0;
		for (String n : names) {
			String value = open(vault, venue, n);
			if (value == null) continue;
			if (n.startsWith(Sealed.PREFIX)) value = Sealed.fromJson(value).movedFromVault().toJson();
			try {
				a.putToken(owner, n, value);
			} catch (IllegalArgumentException badName) {
				continue;
			}
			if (vault.deleteIfPresent(Strings.create(n))) moved++;
		}
		a.markMoved(owner);
		venue.durable();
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
}
