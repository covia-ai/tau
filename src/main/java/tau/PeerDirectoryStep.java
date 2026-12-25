package tau;

import convex.core.data.ACell;
import covia.venue.migration.MigrationStep;

/**
 * Version 4 of TauAdapter adds an optional peers-directory per principal.
 * Absence means no choices. Neither placements nor discoveries imply membership.
 */
final class PeerDirectoryStep implements MigrationStep {
	@Override
	public ACell apply(ACell state) {
		return state;
	}
}
