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

	/** Why an agent can't be made Unrestricted now; followed by what is connected. */
	public static final String REFUSAL = "An Unrestricted agent could send your connections' keys and tokens to any "
		+ "address, so no agent can be made Unrestricted while something is connected. Disconnect it first: ";

	/** Why nothing is connected while an agent is Unrestricted; followed by the agents. */
	public static final String CONNECT_REFUSAL = "An Unrestricted agent could send a connected token anywhere. "
		+ "Switch it to its scoped permissions first: ";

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
		for (String a : accounts(engine, did)) out.add("your connected " + a + " account");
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

	/** The ids of {@code did}'s agents whose caps let them do everything the owner can. */
	public static List<String> unrestrictedAgents(EmbeddedVenue v, String did) {
		List<String> out = new ArrayList<>();
		if (v == null || did == null) return out;
		for (String id : v.agents(did)) {
			ACell record = v.agentRecord(did, id);
			if (record == null) continue;
			ACell caps = RT.getIn(record, "config", "caps");
			// Covia keeps Unrestricted as no caps entry.
			if (caps == null || tau.model.AgentPermissions.unrestricted(caps)) out.add(id);
		}
		return out;
	}

	/** Why nothing may be connected for {@code did} now, naming the Unrestricted agents, or null when there are none. */
	public static String connectRefusal(EmbeddedVenue v, String did) {
		List<String> wide = unrestrictedAgents(v, did);
		return wide.isEmpty() ? null : CONNECT_REFUSAL + String.join(", ", wide) + ".";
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
					if (p != null && !out.contains(p.toString())) out.add(p.toString());
				}
			}
		} catch (Exception e) {
			if (e instanceof InterruptedException) Thread.currentThread().interrupt();
			out.add("an account the venue couldn't list");
		}
		return out;
	}
}
