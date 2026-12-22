package tau.connections;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import tau.Moltbook;
import tau.model.ModelUse;

/**
 * What the owner's assistant may do with each connection: use the
 * connection's own secrets, and reach the internet, only at the address the
 * owner connected it to. Each connection adds two caps bound with
 * {@code nb.url} to its origin ({@code https://api.github.com/}):
 * {@code secret/use} on each of its secrets and {@code outbound/http} on the
 * owner's outbound. The venue checks both against where a request is going,
 * so a connection's token cannot be sent to any other address, nor one
 * connection's token to another's platform.
 *
 * <p>A connected account (the venue's {@code oauth} adapter, at
 * {@code x/oauth/<provider>}) is bound the same way: {@code oauth/use} on that
 * account, bound to each of its provider's API addresses ({@link #accountSites}),
 * with outbound there. A provider Tau has no addresses for gets no grant.</p>
 *
 * <p>A cap that is not bound would undo that: a {@code secret/use} on all of
 * {@code s/}, or an {@code oauth/use} with no address, covers a bound one
 * beside it. So every change here first narrows the set: the blanket uses go,
 * and the one secret the assistant uses without sending it anywhere it
 * chooses (its Moltbook key, which Tau's own adapter sends to Moltbook alone)
 * keeps its own grant, bound to Moltbook's site, which the adapter names as
 * the key's destination. The functions are pure and idempotent: they
 * take an agent's caps and return the new ones, keeping everything else the
 * owner gave it. The grants for the assistant's own model ({@link ModelUse})
 * are no connection's, and none of these functions counts or changes them.</p>
 */
public final class Grants {

	private Grants() {
	}

	private static final AString WITH = Strings.intern("with"), CAN = Strings.intern("can"), NB = Strings.intern("nb"),
		URL = Strings.intern("url");

	/** The ability that uses a stored secret without seeing it. */
	public static final String SECRET_USE = "secret/use";
	/** The ability that sends a request over http, every method. */
	public static final String OUTBOUND = "outbound/http";
	/** The resource outbound abilities are checked on. */
	public static final String OUTBOUND_RESOURCE = "outbound";
	/** The assistant's Moltbook key, which Tau's Moltbook adapter sends to Moltbook alone. */
	public static final String MOLTBOOK_SECRET = "s/" + Moltbook.KEY_SECRET;
	/** Where the Moltbook key may go: the adapter resolves it for its API under this site. */
	public static final String MOLTBOOK_SITE = Moltbook.SITE + "/";

	/** The assistant's use of its Moltbook key, at Moltbook alone. */
	public static AMap<AString, ACell> moltbookUse() {
		return cap(MOLTBOOK_SECRET, SECRET_USE, MOLTBOOK_SITE);
	}

	/**
	 * The origin a connection's caps are bound to, with its trailing slash, so
	 * {@code https://api.github.com/} never covers {@code https://api.github.com.example/}:
	 * from the catalogue's host, or the site the owner typed after it was checked.
	 */
	public static String origin(String host) {
		Objects.requireNonNull(host, "host");
		return "https://" + host + "/";
	}

	/** Using a connected account's token, whose resource is {@code x/oauth/<provider>}. */
	public static final String OAUTH_USE = "oauth/use";
	public static final String OAUTH = "x/oauth/";

	/**
	 * The API addresses of each connected-account provider Tau knows, the
	 * venue's presets: a connected account's token may go to these and nowhere
	 * else. Fixed here, never read from anything an agent can write.
	 */
	private static final Map<String, List<String>> ACCOUNT_SITES = Map.of(
		"github", List.of("https://api.github.com/"),
		"google", List.of("https://www.googleapis.com/", "https://gmail.googleapis.com/"),
		"microsoft", List.of("https://graph.microsoft.com/"));

	/** The addresses a connected account at {@code provider} may be used at; empty for a provider Tau has none for. */
	public static List<String> accountSites(String provider) {
		return ACCOUNT_SITES.getOrDefault(provider, List.of());
	}

	/**
	 * {@code caps} without a blanket secret use or an unbound connected-account
	 * use, and with the Moltbook key's own grant bound to Moltbook, in place of
	 * the unbound one older assistants hold, and without the rights over access
	 * tokens they were made with. Unrestricted stays as it is.
	 */
	public static ACell narrow(ACell caps) {
		AVector<ACell> list = RT.ensureVector(tau.model.AgentPermissions.withoutFormerTokenRights(caps));
		if (list == null) return caps;
		List<ACell> out = new ArrayList<>();
		AMap<AString, ACell> moltbook = moltbookUse();
		for (ACell c : list) {
			if (blanketSecretUse(c) || unboundAccountUse(c) || unboundMoltbookUse(c)) continue;
			if (out.contains(c)) continue;
			out.add(c);
		}
		if (!out.contains(moltbook)) out.add(moltbook);
		return Vectors.create(out);
	}

	/**
	 * {@code caps} narrowed, with {@code secrets} usable at {@code origin} and
	 * outbound to {@code origin}. Any earlier binding of the same secrets is
	 * replaced, so a connection moved to another site leaves nothing at the old one.
	 */
	public static ACell connect(ACell caps, List<String> secrets, String origin) {
		ACell already = narrow(caps);
		if (reaches(already, origin) && secrets.stream().allMatch(s -> origin.equals(boundOrigin(already, s)))) return already;
		ACell narrowed = disconnect(caps, secrets);
		AVector<ACell> list = RT.ensureVector(narrowed);
		if (list == null) return caps;
		List<ACell> out = new ArrayList<>();
		for (ACell c : list) out.add(c);
		for (String s : secrets) out.add(cap(ref(s), SECRET_USE, origin));
		if (!hasOutbound(list, origin)) out.add(cap(OUTBOUND_RESOURCE, OUTBOUND, origin));
		return Vectors.create(out);
	}

	/**
	 * {@code caps} narrowed, without any use of {@code secrets}, and without
	 * outbound to the origins they were bound to when no other connection is
	 * still bound there.
	 */
	public static ACell disconnect(ACell caps, List<String> secrets) {
		List<String> refs = secrets.stream().map(Grants::ref).toList();
		return without(caps, c -> SECRET_USE.equals(can(c)) && refs.contains(with(c)));
	}

	/**
	 * {@code caps} narrowed, with the connected account at {@code provider}
	 * usable at its provider's addresses ({@link #accountSites}) and outbound
	 * there; only narrowed for a provider Tau has no addresses for. Run when
	 * the owner connects the account.
	 */
	public static ACell connectAccount(ACell caps, String provider) {
		return connectAccount(caps, provider, accountSites(provider));
	}

	/**
	 * {@code caps} narrowed, with the connected account at {@code provider}
	 * usable at {@code origins} alone (each an origin with its trailing slash),
	 * replacing any earlier binding of it, and outbound there.
	 */
	public static ACell connectAccount(ACell caps, String provider, List<String> origins) {
		ACell already = narrow(caps);
		if (accountOrigins(already, provider).equals(origins) && origins.stream().allMatch(o -> reaches(already, o))) {
			return already;
		}
		ACell cleared = disconnectAccount(caps, provider);
		AVector<ACell> list = RT.ensureVector(cleared);
		if (list == null) return caps;
		List<ACell> out = new ArrayList<>();
		for (ACell c : list) out.add(c);
		for (String origin : origins) {
			out.add(cap(account(provider), OAUTH_USE, origin));
			if (!hasOutbound(Vectors.create(out), origin)) out.add(cap(OUTBOUND_RESOURCE, OUTBOUND, origin));
		}
		return Vectors.create(out);
	}

	/**
	 * {@code caps} narrowed, without any use of the connected account at
	 * {@code provider}, and without outbound to its addresses when no other
	 * connection is still bound there. Run when the owner disconnects it.
	 */
	public static ACell disconnectAccount(ACell caps, String provider) {
		String resource = account(provider);
		return without(caps, c -> OAUTH_USE.equals(can(c)) && resource.equals(with(c)));
	}

	/**
	 * {@code caps} with exactly the connected accounts in {@code connected}
	 * bound, as {@code oauth:status} lists them: each one with no binding yet
	 * is bound at its provider's addresses, and each binding whose account is
	 * gone is removed. For a launch, to catch a connect or a disconnect made
	 * while Tau was not watching.
	 */
	public static ACell syncAccounts(ACell caps, Collection<String> connected) {
		ACell next = narrow(caps);
		AVector<ACell> list = RT.ensureVector(next);
		if (list == null) return caps;
		List<String> bound = new ArrayList<>();
		for (ACell c : list) {
			String w = with(c);
			if (OAUTH_USE.equals(can(c)) && url(c) != null && w != null && w.startsWith(OAUTH)) {
				String p = w.substring(OAUTH.length());
				if (!bound.contains(p)) bound.add(p);
			}
		}
		for (String p : bound) {
			if (!connected.contains(p)) next = disconnectAccount(next, p);
		}
		for (String p : connected) {
			if (!bound.contains(p)) next = connectAccount(next, p);
		}
		return next;
	}

	/** The addresses the connected account at {@code provider} is bound to in {@code caps}, in order; empty when none. */
	public static List<String> accountOrigins(ACell caps, String provider) {
		AVector<ACell> list = RT.ensureVector(caps);
		List<String> out = new ArrayList<>();
		if (list == null) return out;
		String resource = account(provider);
		for (ACell c : list) {
			if (OAUTH_USE.equals(can(c)) && resource.equals(with(c)) && url(c) != null) out.add(url(c));
		}
		return out;
	}

	/** The origin {@code secret} is bound to in {@code caps}, or null when it has no bound use. */
	public static String boundOrigin(ACell caps, String secret) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return null;
		String r = ref(secret);
		for (ACell c : list) {
			if (SECRET_USE.equals(can(c)) && r.equals(with(c)) && url(c) != null && !ModelUse.grants(c)) return url(c);
		}
		return null;
	}

	/** Whether {@code caps} let the agent send to {@code origin}, bound there. */
	public static boolean reaches(ACell caps, String origin) {
		AVector<ACell> list = RT.ensureVector(caps);
		return list != null && hasOutbound(list, origin);
	}

	/** Whether {@code c} lets an agent use every stored secret, anywhere. */
	static boolean blanketSecretUse(ACell c) {
		return SECRET_USE.equals(can(c)) && url(c) == null && ("s/".equals(with(c)) || "s".equals(with(c)));
	}

	/** Whether {@code c} is an older assistant's use of its Moltbook key with no address. */
	static boolean unboundMoltbookUse(ACell c) {
		return SECRET_USE.equals(can(c)) && MOLTBOOK_SECRET.equals(with(c)) && url(c) == null;
	}

	/** Whether {@code c} lets an agent use a connected account with no address: an {@code oauth/use} not bound with {@code nb.url}. */
	static boolean unboundAccountUse(ACell c) {
		return OAUTH_USE.equals(can(c)) && url(c) == null;
	}

	/**
	 * {@code caps} narrowed, without the bound uses {@code drop} picks, and
	 * without outbound to their addresses when no other bound use is left there.
	 */
	private static ACell without(ACell caps, java.util.function.Predicate<ACell> drop) {
		ACell narrowed = narrow(caps);
		AVector<ACell> list = RT.ensureVector(narrowed);
		if (list == null) return caps;
		List<String> freed = new ArrayList<>();
		List<ACell> kept = new ArrayList<>();
		for (ACell c : list) {
			if (url(c) != null && !ModelUse.grants(c) && drop.test(c)) {
				freed.add(url(c));
				continue;
			}
			kept.add(c);
		}
		List<ACell> out = new ArrayList<>();
		for (ACell c : kept) {
			String u = url(c);
			if (OUTBOUND.equals(can(c)) && u != null && freed.contains(u) && !ModelUse.grants(c) && !stillUsed(kept, u)) continue;
			out.add(c);
		}
		return Vectors.create(out);
	}

	/** Whether a connection's secret or a connected account is still bound at {@code url}. */
	private static boolean stillUsed(List<ACell> caps, String url) {
		for (ACell c : caps) {
			if ((SECRET_USE.equals(can(c)) || OAUTH_USE.equals(can(c))) && url.equals(url(c)) && !ModelUse.grants(c)) return true;
		}
		return false;
	}

	private static boolean hasOutbound(AVector<ACell> caps, String origin) {
		for (ACell c : caps) {
			if (OUTBOUND.equals(can(c)) && OUTBOUND_RESOURCE.equals(with(c)) && origin.equals(url(c)) && !ModelUse.grants(c)) return true;
		}
		return false;
	}

	/** The resource a connected account lives at, relative to its owner. */
	static String account(String provider) {
		return OAUTH + provider;
	}

	private static String ref(String secret) {
		return secret.startsWith("s/") ? secret : "s/" + secret;
	}

	static AMap<AString, ACell> cap(String with, String can, String url) {
		AMap<AString, ACell> c = Maps.of(WITH, Strings.create(with), CAN, Strings.create(can));
		return (url == null) ? c : c.assoc(NB, Maps.of(URL, Strings.create(url)));
	}

	private static String can(ACell c) {
		ACell v = RT.getIn(c, CAN);
		return (v == null) ? null : v.toString();
	}

	private static String with(ACell c) {
		ACell v = RT.getIn(c, WITH);
		return (v == null) ? null : v.toString();
	}

	private static String url(ACell c) {
		ACell v = RT.getIn(c, NB, URL);
		return (v == null) ? null : v.toString();
	}
}
