package tau;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import convex.core.data.ACell;
import tau.connections.Catalogue;
import tau.connections.Grants;
import tau.connections.Platform;

/**
 * Has the owner accept an Unrestricted agent beside their connections,
 * whichever comes second, and keeps the keys that can be to their own sites
 * before it goes ahead ({@link KeyRules}; docs/CONNECTIONS.md, "An
 * Unrestricted agent"). Only Tau's own screens come here: agents and gods are
 * refused ({@link UnrestrictedGuard}). Every call blocks.
 */
final class KeyConsent {

	/** Puts a question to the owner and waits for them. */
	interface Ask {
		/** @return the index in {@code actions} of what they pressed; any other number when they chose none */
		int choose(String heading, String words, String... actions);
	}

	private final Ask ask;
	private final UnaryOperator<String> names;

	/** @param names gives an agent's name, as the owner sees it, from its id */
	KeyConsent(Ask ask, UnaryOperator<String> names) {
		this.ask = ask;
		this.names = names;
	}

	/**
	 * Asks whether {@code name} is to be Unrestricted beside what {@code did}
	 * has connected, and keeps each key that can be to its own site before they
	 * go on.
	 *
	 * @param verb   what going ahead is called
	 * @param always whether to ask though nothing is connected
	 * @param scoped whether to offer the scoped set in its place
	 * @param caps   the main assistant's caps now ({@link KeyRules#planned})
	 * @return true to go on, false for the scoped set, null to leave things as they are
	 * @throws Exception when a key couldn't be kept to its site: nothing is to go ahead
	 */
	Boolean unrestricted(EmbeddedVenue v, String did, String name, String verb, boolean always, boolean scoped,
			Supplier<ACell> caps) throws Exception {
		KeyRules.Reach asked = null;
		while (true) {
			KeyRules.Reach reach = KeyRules.planned(v, did, caps.get());
			if (reach.isEmpty() && (!always || asked != null)) return true;
			if (reach.equals(asked)) {
				KeyRules.keep(v, did, reach.keys());
				v.durable();
				return true;
			}
			// Asked again should something be connected while the question is open.
			asked = reach;
			String words = tau.ui.inspect.AgentInspector.unrestrictedWarning(name) + (reach.isEmpty() ? "" : "\n\n" + reach.words("It"));
			int got = ask.choose("Make " + name + " Unrestricted?", words,
				scoped ? new String[] { verb, "Create scoped" } : new String[] { verb });
			if (scoped && got == 1) return false;
			if (got != 0) return null;
		}
	}

	/**
	 * Asks whether {@code what}'s key is to be stored beside the owner's
	 * Unrestricted agents, when they have any, and keeps it to {@code site}
	 * before it is there to use. With none, a rule Tau already has on it moves
	 * to {@code site}.
	 *
	 * @param secrets the names it is about to be stored under
	 * @param site    the one address it is used at, null when Tau doesn't know
	 * @return whether to go on
	 * @throws Exception when it couldn't be kept to its site: it is not to be stored
	 */
	boolean store(EmbeddedVenue v, String did, String what, List<String> secrets, String site) throws Exception {
		List<KeyRules.Key> keys = new ArrayList<>();
		for (String s : secrets) keys.add(new KeyRules.Key(what, "s/" + s, site));
		List<String> wide = UnrestrictedGuard.unrestrictedAgents(v, did).stream().map(names).toList();
		if (wide.isEmpty()) {
			KeyRules.follow(v, did, keys);
			return true;
		}
		String it = (wide.size() == 1) ? "it" : "they";
		java.util.LinkedHashSet<String> where = new java.util.LinkedHashSet<>();
		for (KeyRules.Key k : keys) {
			KeyRules.Kept kept = KeyRules.kept(v, did, List.of(k.resource()));
			where.add((kept != null && !kept.ours()) ? "A rule of yours keeps " + ((keys.size() == 1) ? "the key" : k.resource()) + " to " + kept.site() + "."
				: (site != null) ? Tau.APP_NAME + " will keep the key to " + KeyRules.host(site) + "."
				: (kept != null) ? "A rule keeps the key to " + kept.site() + "."
				: Tau.APP_NAME + " can't tell which site this key is for, so " + it + " could send it to any address. Connect " + what
					+ " in Connections instead to keep it to your site.");
		}
		if (ask.choose("Connect " + what + "?", UnrestrictedGuard.listed(wide) + " may use any key of yours, so " + it
				+ " could use this one for anything it allows. " + String.join(" ", where) + "\n\n" + ((wide.size() == 1) ? "It" : "They")
				+ " could also delete the key, or put another in its place.", "Connect it") != 0) return false;
		KeyRules.keep(v, did, keys);
		v.durable();
		return true;
	}

	/** As {@link #store(EmbeddedVenue, String, String, List, String)}, for a secret by its name: one that connects nothing goes on at once. */
	boolean store(EmbeddedVenue v, String did, String name) throws Exception {
		if (!UnrestrictedGuard.connectionKey(name)) return true;
		Platform p = Catalogue.get().bySecret(name);
		return (p == null) ? store(v, did, "Moltbook", List.of(name), Grants.MOLTBOOK_SITE)
			: store(v, did, p.name(), List.of(name), p.siteBased() ? null : Grants.origin(p.host()));
	}
}
