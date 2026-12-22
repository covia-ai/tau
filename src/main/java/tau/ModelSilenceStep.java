package tau;

import convex.core.data.ACell;
import covia.venue.migration.MigrationStep;

/**
 * Version 3 of {@link TauAdapter}'s state: how long the owner's agents wait
 * for a model that sends nothing, at {@link TauAdapter#MODEL_SILENCE}. A store
 * from before holds none, which reads as the venue's own limit, so the state
 * is as it was.
 */
final class ModelSilenceStep implements MigrationStep {

	@Override
	public ACell apply(ACell state) {
		return state;
	}
}
