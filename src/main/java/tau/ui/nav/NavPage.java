package tau.ui.nav;

import java.util.List;

/**
 * A screen with places of its own inside it: the window with its screens,
 * Settings with its sections, Connections with its tabs. It names each by a
 * step of the address ({@link NavPoint}), opens one when asked, and says which
 * is on view. A page that moves by itself, as when a tab is chosen on it, says
 * so through {@link Navigator#moved}. Event thread.
 */
public interface NavPage {

	/** The step on view, or null for the page itself. */
	String at();

	/** Shows {@code step}, or the page as it first opens for null. One that isn't there changes nothing. */
	void open(String step);

	/** {@code step}'s name on screen. */
	String name(String step);

	/** The steps always on offer here, in their order on screen. */
	default List<String> steps() {
		return List.of();
	}

	/** What {@code step} is for, in a few words that also find it, or null when its name says it. */
	default String about(String step) {
		return null;
	}

	/**
	 * What {@code step} says of itself to an agent helping the owner with it:
	 * set facts in plain words, such as a connection whose last test failed, as
	 * the page shows them now. Never a secret, or anything typed and not saved.
	 * None unless a page offers some, and a page that offers none stays private.
	 */
	default List<String> facts(String step) {
		return List.of();
	}

	/** The step {@code open(null)} shows, or null when that is the page itself. */
	default String front() {
		return null;
	}

	/**
	 * Whether the owner may leave {@code step}, asked before they go. A step
	 * holding something typed and not saved asks them here what to do with it,
	 * and answers false when they would rather stay.
	 */
	default boolean mayLeave(String step) {
		return true;
	}

	/** The page inside {@code step}, or null when nothing is further in. */
	default NavPage inside(String step) {
		return null;
	}
}
