package tau.connections;

import java.util.ArrayList;
import java.util.List;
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
 * <p>A cap that is not bound would undo that: a {@code secret/use} on all of
 * {@code s/} covers a bound one beside it. So every change here first narrows
 * the set: the blanket {@code s/} use goes, and the one secret the assistant
 * uses without sending it anywhere it chooses (its Moltbook key, which Tau's
 * own adapter sends to Moltbook alone) keeps its own unbound grant. The
 * functions are pure and idempotent: they take an agent's caps and return the
 * new ones, keeping everything else the owner gave it.</p>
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
	/** The one secret the assistant uses unbound: Tau's Moltbook adapter resolves it with no destination. */
	public static final String MOLTBOOK_SECRET = "s/" + Moltbook.KEY_SECRET;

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
	/** Where an older assistant set named connected accounts, which covered none of them. */
	private static final String OLD_OAUTH = "oauth/";

	/**
	 * {@code caps} without a blanket secret use, with the Moltbook key's own
	 * grant, and with connected accounts at their own path. Unrestricted stays
	 * as it is.
	 */
	public static ACell narrow(ACell caps) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return caps;
		List<ACell> out = new ArrayList<>();
		boolean moltbook = false;
		for (ACell c : list) {
			if (blanketSecretUse(c)) continue;
			if (OAUTH_USE.equals(can(c)) && OLD_OAUTH.equals(with(c)) && url(c) == null) c = cap(OAUTH, OAUTH_USE, null);
			if (out.contains(c)) continue;
			if (SECRET_USE.equals(can(c)) && MOLTBOOK_SECRET.equals(with(c)) && url(c) == null) moltbook = true;
			out.add(c);
		}
		if (!moltbook) out.add(cap(MOLTBOOK_SECRET, SECRET_USE, null));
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
	 * outbound to the origins they were bound to when no other connection's
	 * secret is still bound there.
	 */
	public static ACell disconnect(ACell caps, List<String> secrets) {
		ACell narrowed = narrow(caps);
		AVector<ACell> list = RT.ensureVector(narrowed);
		if (list == null) return caps;
		List<String> refs = secrets.stream().map(Grants::ref).toList();
		List<String> freed = new ArrayList<>();
		List<ACell> kept = new ArrayList<>();
		for (ACell c : list) {
			if (SECRET_USE.equals(can(c)) && refs.contains(with(c)) && url(c) != null) {
				freed.add(url(c));
				continue;
			}
			kept.add(c);
		}
		List<ACell> out = new ArrayList<>();
		for (ACell c : kept) {
			String u = url(c);
			if (OUTBOUND.equals(can(c)) && u != null && freed.contains(u) && !stillUsed(kept, u)) continue;
			out.add(c);
		}
		return Vectors.create(out);
	}

	/** The origin {@code secret} is bound to in {@code caps}, or null when it has no bound use. */
	public static String boundOrigin(ACell caps, String secret) {
		AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return null;
		String r = ref(secret);
		for (ACell c : list) {
			if (SECRET_USE.equals(can(c)) && r.equals(with(c)) && url(c) != null) return url(c);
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

	private static boolean stillUsed(List<ACell> caps, String url) {
		for (ACell c : caps) {
			if (SECRET_USE.equals(can(c)) && url.equals(url(c))) return true;
		}
		return false;
	}

	private static boolean hasOutbound(AVector<ACell> caps, String origin) {
		for (ACell c : caps) {
			if (OUTBOUND.equals(can(c)) && OUTBOUND_RESOURCE.equals(with(c)) && origin.equals(url(c))) return true;
		}
		return false;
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
