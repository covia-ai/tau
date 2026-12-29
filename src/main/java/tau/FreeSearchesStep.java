package tau;

import convex.core.data.ACell;
import covia.venue.migration.MigrationStep;

/**
 * Version 6 of {@link TauAdapter}'s state: the agents each person lets search
 * the web from private chats without asking, kept in their part at
 * {@code free-searches}. A store from before holds none, which reads as every
 * agent asking, so the state is as it was. The version keeps an older build
 * off a store that holds such a choice: it would leave it behind when the
 * agent is deleted, for the next one of that name to find.
 */
final class FreeSearchesStep implements MigrationStep {

	@Override
	public ACell apply(ACell state) {
		return state;
	}
}
