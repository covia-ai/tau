package tau;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.lang.RT;
import covia.grid.Venue;
import tau.connections.Catalogue;
import tau.connections.Grants;
import tau.connections.Platform;

/**
 * Keeps the owner's connected keys to their own sites beside an Unrestricted
 * agent (docs/CONNECTIONS.md, "An Unrestricted agent"). Grants bind nothing
 * for such an agent, but a Covia rule on a key binds every agent, whatever it
 * was granted, and only the owner acting directly makes, changes or deletes
 * one. So before an agent is made Unrestricted beside a connection, or a
 * platform is connected beside such an agent, Tau puts a rule on each key that
 * has one site: used there or nowhere. A rule stops no agent deleting the key
 * or storing another in its place, and a connected account with more than one
 * site can't be kept this way. {@link Reach#words} tells the owner both before
 * they choose.
 */
final class KeyRules {

	private KeyRules() {
	}

	private static final String LIST = "v/ops/rule/list", CREATE = "v/ops/rule/create", UPDATE = "v/ops/rule/update",
		DELETE = "v/ops/rule/delete";

	/**
	 * One key or account that is connected.
	 *
	 * @param what     what it connects, as the owner sees it: "GitHub"
	 * @param resource what a rule on it names: {@code s/GITHUB_TOKEN}, {@code x/oauth/github}
	 * @param site     the one site it is used at, null when it has none, or several
	 */
	record Key(String what, String resource, String site) {

		/** The ability that uses it. */
		String ability() {
			return resource.startsWith(Grants.OAUTH) ? Grants.OAUTH_USE : Grants.SECRET_USE;
		}

		/** The name of Tau's rule on it. */
		String rule() {
			String r = resource.substring(resource.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
			String name = (resource.startsWith(Grants.OAUTH) ? "tau-account-" : "tau-key-") + r;
			return (name.length() > 64) ? name.substring(0, 64) : name;
		}
	}

	/** What an Unrestricted agent of someone's could use, and where. */
	record Reach(List<Key> keys) {

		boolean isEmpty() {
			return keys.isEmpty();
		}

		/** What is kept to its own site, and what isn't, by name. */
		List<String> names(boolean kept) {
			LinkedHashSet<String> out = new LinkedHashSet<>();
			for (Key k : keys) if ((k.site() != null) == kept) out.add(k.what());
			return List.copyOf(out);
		}

		/** What {@code agent}, Unrestricted, could and couldn't do with all this, for the owner; null when there is nothing. */
		String words(String agent) {
			if (keys.isEmpty()) return null;
			List<String> kept = names(true), loose = names(false);
			StringBuilder out = new StringBuilder();
			if (!kept.isEmpty()) {
				boolean one = kept.size() == 1;
				out.append(UnrestrictedGuard.listed(kept)).append(one ? " is" : " are").append(" connected. ").append(agent)
					.append(" can use ").append(one ? "its key" : "their keys").append(" for anything ")
					.append(one ? "it allows" : "they allow").append(", but only at ").append(one ? "its own site" : "their own sites")
					.append(". It could still delete ").append(one ? "the key" : "a key").append(" or put another in its place.");
			}
			if (!loose.isEmpty()) {
				if (out.length() > 0) out.append("\n\n");
				out.append("Nothing keeps ").append(UnrestrictedGuard.listed(loose)).append(" to ")
					.append(loose.size() == 1 ? "its own site" : "their own sites").append(": ").append(agent)
					.append(" could send ").append(loose.size() == 1 ? "its key" : "their keys").append(" to any address.");
			}
			return out.toString();
		}
	}

	/**
	 * What {@code did} has connected, each with the site a rule would keep it
	 * to. {@code caps}: the main assistant's, which name the site of a platform
	 * that has one per customer (Jira), as the owner's Connect bound it. Blocks.
	 */
	static Reach planned(EmbeddedVenue v, String did, ACell caps) {
		AVector<ACell> rules = rules(v, did);
		return reach(v, did, resource -> siteIn(rules, resource), caps);
	}

	/** What {@code did} has connected, each with the site a rule keeps it to now. Blocks. */
	static Reach held(EmbeddedVenue v, String did) {
		AVector<ACell> rules = rules(v, did);
		List<Key> out = new ArrayList<>();
		for (Key k : reach(v, did, r -> null, null).keys()) out.add(new Key(k.what(), k.resource(), siteIn(rules, k.resource())));
		return new Reach(List.copyOf(out));
	}

	/** Everything {@link UnrestrictedGuard#exposed} names, key by key. */
	private static Reach reach(EmbeddedVenue v, String did, Function<String, String> ruled, ACell caps) {
		List<Key> out = new ArrayList<>();
		if (v == null || did == null) return new Reach(out);
		List<String> stored = UnrestrictedGuard.storedNames(v.engine(), did);
		for (Platform p : Catalogue.get().platforms()) {
			for (String name : p.secretNames()) {
				if (stored.contains(name)) out.add(key(p.name(), "s/" + name, ruled, siteOf(p, name, caps)));
			}
		}
		if (stored.contains(Moltbook.KEY_SECRET)) out.add(key("Moltbook", Grants.MOLTBOOK_SECRET, ruled, Grants.MOLTBOOK_SITE));
		List<String> providers = Tau.connectedAccounts(v, did);
		if (providers == null) out.add(new Key(UnrestrictedGuard.UNLISTED_ACCOUNTS, Grants.OAUTH, null));
		else for (String provider : providers) {
			List<String> sites = Grants.accountSites(provider);
			out.add(key(UnrestrictedGuard.account(provider), Grants.OAUTH + provider, ruled, (sites.size() == 1) ? sites.get(0) : null));
		}
		return new Reach(List.copyOf(out));
	}

	private static Key key(String what, String resource, Function<String, String> ruled, String site) {
		String held = ruled.apply(resource);
		return new Key(what, resource, (held != null) ? held : site);
	}

	/** Where {@code p}'s key {@code secret} is used: its one address, or the one bound in {@code caps} for a platform with a site of the owner's. */
	private static String siteOf(Platform p, String secret, ACell caps) {
		if (!p.siteBased()) return Grants.origin(p.host());
		return (caps == null) ? null : Grants.boundOrigin(caps, secret);
	}

	/**
	 * Puts a rule on each of {@code keys} that has a site, unless one already
	 * keeps it there. A rule of the owner's own on the same key stands: a second
	 * for another site would leave the key usable nowhere. Blocks.
	 *
	 * @throws Exception when a rule couldn't be made, so that nothing goes on as if it had been
	 */
	static void keep(EmbeddedVenue v, String did, List<Key> keys) throws Exception {
		AVector<ACell> rules = rules(v, did);
		Venue owner = v.clientAs(did);
		for (Key k : keys) {
			if (k.site() == null) continue;
			String ours = null;
			boolean theirs = false;
			for (ACell r : rules) {
				if (!covers(r, k.resource())) continue;
				if (k.rule().equals(text(r, "name"))) ours = url(r);
				else theirs = true;
			}
			if (theirs || k.site().equals(ours)) continue;
			AMap<AString, ACell> rule = Maps.of("name", k.rule(), "with", k.resource(), "can", k.ability(), "nb", Maps.of("url", k.site()),
				"description", "Tau keeps " + k.what() + "'s key to its own site, for every agent");
			Tau.runOp(owner, (ours == null) ? CREATE : UPDATE, rule);
		}
	}

	/** Takes Tau's rule off {@code resource}, if there is one: it was disconnected, or its owner chose to. Blocks. */
	static void release(EmbeddedVenue v, String did, String resource) throws Exception {
		String name = new Key(null, resource, null).rule();
		for (ACell r : rules(v, did)) {
			if (name.equals(text(r, "name"))) Tau.runOp(v.clientAs(did), DELETE, Maps.of("name", name));
		}
	}

	/** The site a rule keeps {@code resource} to, Tau's or the owner's own; null when none does. Blocks. */
	static String site(EmbeddedVenue v, String did, String resource) {
		return siteIn(rules(v, did), resource);
	}

	private static String siteIn(AVector<ACell> rules, String resource) {
		for (ACell r : rules) if (covers(r, resource)) return url(r);
		return null;
	}

	/** Whether rule {@code r} keeps the use of {@code resource}, and nothing wider, to a site. */
	private static boolean covers(ACell r, String resource) {
		String with = text(r, "with");
		return with != null && (with.equals(resource) || with.endsWith("/" + resource)) && url(r) != null
			&& uses(text(r, "can"), new Key(null, resource, null).ability());
	}

	private static boolean uses(String can, String ability) {
		return can != null && (can.equals("*") || can.equals(ability) || ability.startsWith(can + "/"));
	}

	/** {@code did}'s rules, as the venue lists them to them; empty when it can't say. */
	private static AVector<ACell> rules(EmbeddedVenue v, String did) {
		if (v == null || did == null) return convex.core.data.Vectors.empty();
		try {
			AVector<ACell> list = RT.ensureVector(RT.getIn(Tau.runOp(v.clientAs(did), LIST, Maps.empty()), "rules"));
			return (list == null) ? convex.core.data.Vectors.empty() : list;
		} catch (Exception e) {
			return convex.core.data.Vectors.empty();
		}
	}

	private static String url(ACell rule) {
		ACell u = RT.getIn(rule, "nb", "url");
		return (u == null) ? null : u.toString();
	}

	private static String text(ACell rule, String key) {
		ACell c = RT.getIn(rule, key);
		return (c == null) ? null : c.toString();
	}
}
