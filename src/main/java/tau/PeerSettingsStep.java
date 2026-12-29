package tau;

import convex.core.data.ACell;
import convex.core.data.AHashMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.venue.migration.MigrationStep;

/**
 * Version 5 separates map settings from v4 bookmarks. Only the startup pass
 * can move data across adapters, so retain a pending import until it commits.
 * What isn't a directory or a peer's record holds no peer, and is dropped
 * rather than keep Tau from starting.
 */
final class PeerSettingsStep implements MigrationStep {
	static final AString SETTINGS = Strings.create("peer-settings");
	static final AString PENDING = Strings.create("peers-import");
	private static final AString USERS = Strings.create("users");
	private static final AString LEGACY = Strings.create("peers-directory");
	private static final AString SAVED = Strings.create("saved");
	private static final AString NAME = Strings.create("name");

	@Override
	public ACell apply(ACell state) {
		AHashMap<AString, ACell> users = RT.ensureHashMap(RT.getIn(state, USERS));
		if (users == null) return state;
		ACell next = state;
		for (var user : users.entrySet()) {
			AHashMap<AString, ACell> person = RT.ensureHashMap(user.getValue());
			if (person == null || !person.containsKey(LEGACY)) continue;
			AHashMap<AString, ACell> directory = RT.ensureHashMap(person.get(LEGACY));
			if (directory == null) directory = Maps.empty();
			AHashMap<AString, ACell> settings = Maps.empty();
			AHashMap<AString, ACell> pending = Maps.empty();
			for (var peer : directory.entrySet()) {
				AHashMap<AString, ACell> fields = RT.ensureHashMap(peer.getValue());
				if (fields == null) continue;
				if (CVMBool.TRUE.equals(fields.get(SAVED))) {
					pending = pending.assoc(peer.getKey(), fields.get(NAME) instanceof AString name ? name : Strings.EMPTY);
				}
				var rest = fields.dissoc(SAVED).dissoc(NAME);
				if (!rest.isEmpty()) settings = settings.assoc(peer.getKey(), rest);
			}
			person = person.dissoc(LEGACY);
			if (!settings.isEmpty()) person = person.assoc(SETTINGS, settings);
			if (!pending.isEmpty()) person = person.assoc(PENDING, pending);
			next = RT.assocIn(next, person, USERS, user.getKey());
		}
		return next;
	}
}
