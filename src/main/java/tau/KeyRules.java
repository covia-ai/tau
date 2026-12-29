package tau;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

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
 * site can't be kept this way. {@link KeyConsent} tells the owner both before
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
	 * @param home     the one site it is used at, null when it has none, several, or one Tau doesn't know
	 * @param ruled    the site a rule keeps it to now, null when none does
	 */
	record Key(String what, String resource, String home, String ruled) {

		Key(String what, String resource, String home) {
			this(what, resource, home, null);
		}

		/** Where it is kept to, or would be by {@link KeyRules#keep}: null when nowhere. */
		String site() {
			return (ruled != null) ? ruled : home;
		}

		/** Whether a rule keeps it somewhere other than its own site: one the owner wrote. */
		boolean elsewhere() {
			return ruled != null && !ruled.equals(home);
		}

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

		/** What nothing keeps to a site, by name. */
		List<String> loose() {
			LinkedHashSet<String> out = new LinkedHashSet<>();
			for (Key k : keys) if (k.site() == null) out.add(k.what());
			return List.copyOf(out);
		}

		/** What is kept to its own site, by name; one with a second key that isn't is {@link #loose}. */
		List<String> kept() {
			LinkedHashSet<String> out = new LinkedHashSet<>();
			for (Key k : keys) if (k.site() != null && !k.elsewhere()) out.add(k.what());
			out.removeAll(loose());
			return List.copyOf(out);
		}

		/** What {@code agent}, Unrestricted, could and couldn't do with all this, for the owner; null when there is nothing. */
		String words(String agent) {
			if (keys.isEmpty()) return null;
			List<String> out = new ArrayList<>(), kept = kept(), loose = loose();
			if (!kept.isEmpty()) {
				boolean one = kept.size() == 1;
				out.add(UnrestrictedGuard.listed(kept) + (one ? " is" : " are") + " connected. " + agent + " can use "
					+ (one ? "its key" : "their keys") + " for anything " + (one ? "it allows" : "they allow") + ", but only at "
					+ (one ? "its own site" : "their own sites") + ".");
			}
			for (Key k : keys) {
				if (k.elsewhere()) out.add("A rule of yours keeps a key for " + k.what() + " to " + k.ruled() + ", so it works only there.");
			}
			if (!loose.isEmpty()) {
				out.add("Nothing keeps " + UnrestrictedGuard.listed(loose) + " to " + (loose.size() == 1 ? "its own site" : "their own sites")
					+ ": " + agent + " could send " + (loose.size() == 1 ? "its key" : "their keys") + " to any address.");
			}
			out.add(agent + " could also delete a key, or put another in its place.");
			return String.join("\n\n", out);
		}
	}

	/**
	 * What {@code did} has connected, each with the site {@link #keep} would
	 * keep it to. {@code caps}: the main assistant's, which name the site of a
	 * platform that has one per customer (Jira), as the owner's Connect bound it.
	 * Blocks.
	 */
	static Reach planned(EmbeddedVenue v, String did, ACell caps) throws Exception {
		return reach(v, did, rules(v, did), caps);
	}

	/** What {@code did} has connected, each with the site a rule keeps it to now, and none where no rule does. Blocks. */
	static Reach held(EmbeddedVenue v, String did) throws Exception {
		List<Key> out = new ArrayList<>();
		for (Key k : planned(v, did, null).keys()) out.add((k.ruled() != null) ? k : new Key(k.what(), k.resource(), null));
		return new Reach(List.copyOf(out));
	}

	/** Everything {@link UnrestrictedGuard#exposed} names, key by key. */
	private static Reach reach(EmbeddedVenue v, String did, AVector<ACell> rules, ACell caps) {
		List<Key> out = new ArrayList<>();
		List<String> stored = UnrestrictedGuard.storedNames(v.engine(), did);
		for (Platform p : Catalogue.get().platforms()) {
			for (String name : p.secretNames()) {
				if (!stored.contains(name)) continue;
				String ruled = siteIn(rules, "s/" + name), home = p.siteBased() ? null : Grants.origin(p.host());
				if (p.siteBased()) home = (ruled != null && p.allowsHost(host(ruled))) ? ruled
					: (caps == null) ? null : Grants.boundOrigin(caps, name);
				out.add(new Key(p.name(), "s/" + name, home, ruled));
			}
		}
		if (stored.contains(Moltbook.KEY_SECRET)) {
			out.add(new Key("Moltbook", Grants.MOLTBOOK_SECRET, Grants.MOLTBOOK_SITE, siteIn(rules, Grants.MOLTBOOK_SECRET)));
		}
		List<String> providers = Tau.connectedAccounts(v, did);
		if (providers == null) out.add(new Key(UnrestrictedGuard.UNLISTED_ACCOUNTS, Grants.OAUTH, null));
		else for (String provider : providers) {
			List<String> sites = Grants.accountSites(provider);
			out.add(new Key(UnrestrictedGuard.account(provider), Grants.OAUTH + provider, (sites.size() == 1) ? sites.get(0) : null,
				siteIn(rules, Grants.OAUTH + provider)));
		}
		return new Reach(List.copyOf(out));
	}

	/**
	 * Puts a rule on each of {@code keys} that has a site, unless one already
	 * keeps it there. A rule of the owner's own on the same key stands: a second
	 * for another site would leave the key usable nowhere. Blocks.
	 *
	 * @throws Exception when a rule couldn't be read or made, so that nothing goes on as if it had been
	 */
	static void keep(EmbeddedVenue v, String did, List<Key> keys) throws Exception {
		keep(v, did, keys, true);
	}

	/** Moves the rules Tau already has on {@code keys} to the sites they name now, and makes none. Blocks. */
	static void follow(EmbeddedVenue v, String did, List<Key> keys) throws Exception {
		keep(v, did, keys, false);
	}

	private static void keep(EmbeddedVenue v, String did, List<Key> keys, boolean make) throws Exception {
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
			if ((theirs && ours == null) || k.site().equals(ours) || (ours == null && !make)) continue;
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

	/** A site keys are kept to, and whether only rules of Tau's keep them there, so that it can stop. */
	record Kept(String site, boolean ours) {
	}

	/** The one site rules keep every one of {@code resources} to; null when any is kept nowhere, or they differ. Blocks. */
	static Kept kept(EmbeddedVenue v, String did, List<String> resources) throws Exception {
		AVector<ACell> rules = rules(v, did);
		String site = null;
		boolean ours = true;
		for (String resource : resources) {
			String at = siteIn(rules, resource), name = new Key(null, resource, null).rule();
			if (at == null || (site != null && !site.equals(at))) return null;
			site = at;
			for (ACell r : rules) ours &= !covers(r, resource) || name.equals(text(r, "name"));
		}
		return (site == null) ? null : new Kept(site, ours);
	}

	/** The site a rule keeps {@code resource} to, Tau's or the owner's own; null when none does, or the venue can't say. Blocks. */
	static String site(EmbeddedVenue v, String did, String resource) {
		try {
			Kept k = kept(v, did, List.of(resource));
			return (k == null) ? null : k.site();
		} catch (Exception e) {
			return null;
		}
	}

	/** The host of address {@code url}, or null when it has none. */
	static String host(String url) {
		try {
			return (url == null) ? null : java.net.URI.create(url).getHost();
		} catch (IllegalArgumentException e) {
			return null;
		}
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

	/** {@code did}'s rules, as the venue lists them to them. Fails rather than say there are none. */
	private static AVector<ACell> rules(EmbeddedVenue v, String did) throws Exception {
		AVector<ACell> list = RT.ensureVector(RT.getIn(Tau.runOp(v.clientAs(did), LIST, Maps.empty()), "rules"));
		if (list == null) throw new IllegalStateException("the venue didn't list your rules");
		return list;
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
