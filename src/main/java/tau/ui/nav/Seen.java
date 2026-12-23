package tau.ui.nav;

import java.util.List;

/**
 * One place in the window as an agent is told of it: its levels, outermost
 * first, each by its name on screen, and what it says of itself
 * ({@link NavPage#facts}).
 */
public record Seen(List<Crumb> trail, List<String> facts) {

	/** Nowhere, as while first-run setup is in the way. */
	public static final Seen NOWHERE = new Seen(List.of(), List.of());
}
