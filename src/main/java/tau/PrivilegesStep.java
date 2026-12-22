package tau;

import convex.core.data.ACell;
import covia.venue.migration.MigrationStep;

/**
 * Version 2 of {@link TauAdapter}'s state: each person's settings for what
 * their agents may do ({@link Privilege}), kept in their part at
 * {@code privileges}. A store from before holds none, which reads as each
 * one's starting setting, so the state is as it was. The version keeps an
 * older build, which would let an agent do what its owner has since kept to
 * themselves, off a store that holds such a setting.
 */
final class PrivilegesStep implements MigrationStep {

	@Override
	public ACell apply(ACell state) {
		return state;
	}
}
