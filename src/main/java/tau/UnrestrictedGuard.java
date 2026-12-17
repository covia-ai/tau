package tau;

import java.util.ArrayList;
import java.util.List;

import convex.core.data.ACell;
import convex.core.lang.RT;
import covia.venue.Config;

/**
 * An Unrestricted agent and the owner's connections are never there together
 * (docs/CONNECTIONS.md, "An Unrestricted agent"). Covia's Unrestricted covers
 * {@code secret/use} and {@code oauth/use} on everything the owner holds, at
 * any address, so such an agent could send a connected platform's key or a
 * connected account's token anywhere, through any operation that resolves
 * one. Grants can't carve that out, so Tau keeps the two apart from both
 * sides: no agent of the owner's is made Unrestricted while something is
 * connected ({@link #refusal}), and nothing is connected while one is
 * ({@link #unrestrictedAgents}). The MCP servers' tokens need neither: they
 * are sealed apart from the owner's store ({@link tau.connections.McpServersAdapter}).
 */
public final class UnrestrictedGuard {

	private UnrestrictedGuard() {
	}

	/** Why an agent can't be made Unrestricted, or given caps as wide, now; followed by what is connected. */
	public static final String REFUSAL = "An Unrestricted agent could send your connections' keys and tokens to any "
		+ "address, so no agent can be made Unrestricted while something is connected. Disconnect it first: ";

	/** The heading of every pop-up that says Unrestricted can't be had now. */
	public static final String UNAVAILABLE = "Unrestricted isn't available";

	/**
	 * Why Unrestricted can't be had while {@code what} is connected, in a line
	 * for Agent info, New agent and their pop-ups: what is connected, named
	 * from the same list the guard checks, and what an Unrestricted agent
	 * could do with it.
	 */
	public static String unavailable(List<String> what) {
		return "Not available while " + listed(what) + (what.size() == 1 ? " is" : " are") + " connected, because an "
			+ "Unrestricted agent could send their keys anywhere. To use it, disconnect "
			+ (what.size() == 1 ? "it" : "them") + " in Connections first.";
	}

	/** {@code items} in a sentence: "A", "A and B", "A, B, and C". */
	public static String listed(List<String> items) {
		int n = items.size();
		if (n == 0) return "";
		if (n == 1) return items.get(0);
		if (n == 2) return items.get(0) + " and " + items.get(1);
		return String.join(", ", items.subList(0, n - 1)) + ", and " + items.get(n - 1);
	}

	/** Why nothing is connected while an agent is Unrestricted; followed by the agents. */
	public static final String CONNECT_REFUSAL = "An Unrestricted agent (or one free to use your keys anywhere) could send a connected token anywhere. Give it "
		+ "scoped permissions first (the assistant's page offers them; Odin can for another agent), or delete it: ";

	/**
	 * What {@code did} has connected that an Unrestricted agent could use at
	 * any address, by name: each catalogue platform with a key stored, the
	 * Moltbook key, and each connected account. Empty when nothing is.
	 */
	public static List<String> exposed(EmbeddedVenue v, String did) {
		return (v == null) ? new ArrayList<>() : exposed(v.engine(), did);
	}

	/** As {@link #exposed(EmbeddedVenue, String)}, on {@code engine}: for Tau's own adapters. */
	public static List<String> exposed(covia.venue.Engine engine, String did) {
		List<String> out = new ArrayList<>();
		if (engine == null || did == null) return out;
		List<String> stored = storedNames(engine, did);
		for (tau.connections.Platform p : tau.connections.Catalogue.get().platforms()) {
			if (p.secretNames().stream().anyMatch(stored::contains) && !out.contains(p.name())) out.add(p.name());
		}
		if (stored.contains(Moltbook.KEY_SECRET)) out.add("Moltbook");
		for (String a : accounts(engine, did)) out.add(a);
		return out;
	}

	/** Why no agent of {@code did}'s may be made Unrestricted now, naming what is connected, or null when nothing is. */
	public static String refusal(EmbeddedVenue v, String did) {
		return (v == null) ? null : refusal(v.engine(), did);
	}

	/** As {@link #refusal(EmbeddedVenue, String)}, on {@code engine}. */
	public static String refusal(covia.venue.Engine engine, String did) {
		List<String> what = exposed(engine, did);
		return what.isEmpty() ? null : REFUSAL + String.join(", ", what) + ".";
	}

	/**
	 * The ids of {@code did}'s agents whose caps let them use the owner's keys
	 * or connected accounts at any address: Unrestricted, or caps as wide in
	 * effect ({@link #wide}), as a god's bridge refuses to give while anything
	 * is connected.
	 */
	public static List<String> unrestrictedAgents(EmbeddedVenue v, String did) {
		return (v == null) ? new ArrayList<>() : unrestrictedAgents(v.engine(), did);
	}

	/** As {@link #unrestrictedAgents(EmbeddedVenue, String)}, on {@code engine}: for Tau's own adapters. */
	public static List<String> unrestrictedAgents(covia.venue.Engine engine, String did) {
		List<String> out = new ArrayList<>();
		if (engine == null || did == null) return out;
		for (String id : EmbeddedVenue.agents(engine, did)) {
			ACell record = EmbeddedVenue.agentRecord(engine, did, id);
			if (record == null) continue;
			ACell caps = RT.getIn(record, "config", "caps");
			// Covia keeps Unrestricted as no caps entry; wide() counts that too.
			if (wide(caps)) out.add(id);
		}
		return out;
	}

	/** Why nothing may be connected for {@code did} now, naming the Unrestricted agents, or null when there are none. */
	public static String connectRefusal(EmbeddedVenue v, String did) {
		return (v == null) ? null : connectRefusal(v.engine(), did);
	}

	/** As {@link #connectRefusal(EmbeddedVenue, String)}, on {@code engine}: for Tau's own adapters. */
	public static String connectRefusal(covia.venue.Engine engine, String did) {
		List<String> wide = unrestrictedAgents(engine, did);
		return wide.isEmpty() ? null : CONNECT_REFUSAL + String.join(", ", wide) + ".";
	}

	/**
	 * Whether a secret of this name connects something an Unrestricted agent
	 * could use anywhere: a catalogue platform's key, or Moltbook's. Storing
	 * one, by any route, is refused while such an agent exists.
	 */
	public static boolean connectionKey(String name) {
		if (name == null) return false;
		return Moltbook.KEY_SECRET.equals(name) || tau.connections.Catalogue.get().bySecret(name) != null;
	}

	/**
	 * Whether {@code caps} let an agent use the owner's stored keys or
	 * connected accounts with no address bound: Unrestricted, or any cap with
	 * no {@code nb.url} whose resource covers {@code s/} or {@code x/oauth/}
	 * and whose ability covers {@code secret/use} or {@code oauth/use},
	 * however spelt ({@code *}, {@code secret}, an empty resource).
	 */
	public static boolean wide(ACell caps) {
		if (caps == null || unrestricted(caps) || "unrestricted".equals(String.valueOf(caps))) return true;
		convex.core.data.AVector<ACell> list = RT.ensureVector(caps);
		if (list == null) return false;
		for (ACell c : list) {
			if (RT.getIn(c, "nb", "url") != null) continue;
			ACell w = RT.getIn(c, "with"), a = RT.getIn(c, "can");
			String with = (w == null) ? "" : w.toString(), can = (a == null) ? "" : a.toString();
			if (coversKeys(with) && (covers(can, "secret/use") || covers(can, "oauth/use"))) return true;
		}
		return false;
	}

	/** Whether resource {@code with} takes in the owner's secrets or connected accounts. */
	private static boolean coversKeys(String with) {
		String r = with;
		if (r.startsWith("did:")) {
			int slash = r.indexOf('/');
			if (slash < 0) return true; // a whole DID
			r = r.substring(slash + 1);
		}
		while (r.startsWith("/")) r = r.substring(1);
		for (String root : new String[] { "s", "x/oauth" }) {
			if (r.isEmpty() || r.equals(root) || r.startsWith(root + "/") || (root + "/").startsWith(r + "/") || r.equals("x/")) {
				return true;
			}
		}
		return false;
	}

	/** Whether ability {@code can} covers {@code ability}: equal, {@code *}, empty, or a segment prefix of it. */
	private static boolean covers(String can, String ability) {
		return can.isEmpty() || can.equals("*") || can.equals(ability) || ability.startsWith(can + "/")
			|| (can.endsWith("/*") && ability.startsWith(can.substring(0, can.length() - 1)));
	}

	/** Whether {@code caps} are Unrestricted. */
	public static boolean unrestricted(ACell caps) {
		return caps != null && (Config.UNRESTRICTED.equals(caps) || tau.model.AgentPermissions.unrestricted(caps));
	}

	private static List<String> storedNames(covia.venue.Engine engine, String did) {
		List<String> names = new ArrayList<>();
		try {
			var user = engine.getVenueState().users().user(convex.core.data.Strings.create(did));
			if (user == null) return names;
			var listed = user.secrets().list();
			for (long i = 0; i < listed.count(); i++) names.add(listed.get(i).toString());
		} catch (RuntimeException e) {
			// no store: nothing stored
		}
		return names;
	}

	/**
	 * The providers of {@code did}'s connected accounts, as {@code oauth:status}
	 * lists them to the owner. When the venue can't say, a placeholder, so a
	 * failure is never taken for "none connected".
	 */
	private static List<String> accounts(covia.venue.Engine engine, String did) {
		List<String> out = new ArrayList<>();
		if (engine.getAdapter("oauth") == null) return out;
		try {
			ACell status = engine.jobs().invokeInternal("v/ops/oauth/status", convex.core.data.Maps.empty(),
				covia.venue.RequestContext.of(convex.core.data.Strings.create(did))).get(20, java.util.concurrent.TimeUnit.SECONDS);
			convex.core.data.AVector<ACell> list = RT.ensureVector(RT.getIn(status, "connections"));
			if (list != null) {
				for (ACell c : list) {
					ACell p = RT.getIn(c, "provider");
					String named = "your connected " + p + " account";
					if (p != null && !out.contains(named)) out.add(named);
				}
			}
		} catch (Exception e) {
			if (e instanceof InterruptedException) Thread.currentThread().interrupt();
			out.add("connected accounts the venue couldn't list");
		}
		return out;
	}
}
