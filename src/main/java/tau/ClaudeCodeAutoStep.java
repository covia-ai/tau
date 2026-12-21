package tau;

import convex.core.data.ACell;
import covia.venue.migration.MigrationStep;

/**
 * Version 1 of {@link TauAdapter}'s state: the owner may choose Claude Code's
 * {@code auto} mode for Tau's own project, kept at {@code claudeCode/auto}
 * ({@link ClaudeCode.Choices}). A store from before holds no such choice, which
 * reads as off, so the state is as it was. The version keeps an older build,
 * which would run that project in {@code auto} whatever the owner chose, off
 * a store that holds the choice.
 */
final class ClaudeCodeAutoStep implements MigrationStep {

	@Override
	public ACell apply(ACell state) {
		return state;
	}
}
