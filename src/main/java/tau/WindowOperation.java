package tau;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.exception.AuthException;
import covia.exception.ConflictException;
import covia.exception.InvalidInputException;
import covia.venue.RequestContext;
import tau.ui.nav.Crumb;
import tau.ui.nav.Place;
import tau.ui.nav.Seen;

/**
 * The window operation ({@code v/ops/tau/window}): where the owner is in
 * Tau's window, so an agent can help with what they are looking at
 * ({@code docs/NAVIGATION.md}). It says which place is on view, by address and
 * name, down to the job, room or folder open, and on request every place there
 * is. It also says which place they came from, since the chat is on Home, and
 * the facts either place offers of itself ({@link tau.ui.nav.NavPage#facts}),
 * never anything else it shows. Only for whoever the window is acting as: to
 * anyone else it is another person's screen. It reads and cannot move the
 * window.
 */
final class WindowOperation {

	/**
	 * The window as it stands.
	 *
	 * @param principal whom the window acts as, or null while it is locked or no one has signed in
	 * @param shown     whether it is on screen, rather than minimised or in the tray
	 * @param now       the place on view, with no trail while there is none, as during first-run setup
	 * @param before    the place they were at before it, or null
	 * @param places    every place there is
	 */
	record View(String principal, boolean shown, Seen now, Seen before, List<Place> places) {

		/** The window while locked, or before anyone has signed in. */
		static final View LOCKED = new View(null, false, Seen.NOWHERE, null, List.of());
	}


	private static final long TIMEOUT_SECONDS = 5;
	static final AString K_WINDOW = Strings.intern("window");
	static final AString K_ADDRESS = Strings.intern("address");
	static final AString K_TRAIL = Strings.intern("trail");
	private static final AString K_FACTS = Strings.intern("facts");
	private static final AString K_BEFORE = Strings.intern("before");
	/** How much of a place's facts an agent is told. */
	static final int MAX_FACTS = 30, MAX_FACT = 300;
	static final AString K_MAP = Strings.intern("map");
	static final AString K_PLACES = Strings.intern("places");
	private static final AString K_NAME = Strings.intern("name");
	private static final AString K_ABOUT = Strings.intern("about");

	private final TauAdapter.App app;

	WindowOperation(TauAdapter.App app) {
		this.app = app;
	}

	CompletableFuture<ACell> invoke(RequestContext ctx, ACell input) {
		ACell map = RT.getIn(input, K_MAP);
		if (map != null && !(map instanceof CVMBool)) throw new InvalidInputException("map must be true or false");
		return read(app, ctx).thenApply(view -> describe(view, CVMBool.TRUE.equals(map)));
	}

	/** The window, for the person it is open for alone; {@link View#LOCKED} while it is locked. */
	static CompletableFuture<View> read(TauAdapter.App app, RequestContext ctx) {
		AString user = (ctx == null) ? null : ctx.getUserDID();
		if (user == null) throw new AuthException("Seeing the window needs a user to act for");
		if (app == null) throw new ConflictException("This Tau has no window");
		return app.window().orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).handle((view, failure) -> {
			if (failure instanceof TimeoutException) throw new ConflictException("The window isn't answering; it may be busy");
			if (failure != null) throw new IllegalStateException("Couldn't read the window", failure);
			if (view.principal() != null && !view.principal().equals(user.toString())) {
				throw new AuthException("The window is open for someone else");
			}
			return view;
		});
	}

	private static ACell describe(View view, boolean map) {
		if (view.principal() == null) return Maps.of(K_WINDOW, Strings.create("locked"));
		AMap<AString, ACell> out = Maps.of(K_WINDOW, Strings.create(view.shown() ? "open" : "hidden"));
		out = out.merge(place(view.now()));
		if (view.before() != null) out = out.assoc(K_BEFORE, place(view.before()));
		return map ? out.assoc(K_PLACES, places(view.places())) : out;
	}

	private static AMap<AString, ACell> place(Seen seen) {
		if (seen.trail().isEmpty()) return Maps.empty();
		AVector<ACell> names = Vectors.empty(), facts = Vectors.empty();
		for (Crumb c : seen.trail()) names = names.conj(Strings.create(c.name()));
		// A page's own words, but some repeat what a service answered: a key among them is masked.
		for (String f : seen.facts().stream().limit(MAX_FACTS).toList()) facts = facts.conj(Strings.create(KeyShapes.titleLine(f, MAX_FACT)));
		AMap<AString, ACell> out = Maps.of(K_ADDRESS, Strings.create(seen.trail().getLast().point().address()), K_TRAIL, names);
		return facts.isEmpty() ? out : out.assoc(K_FACTS, facts);
	}

	private static AVector<ACell> places(List<Place> places) {
		AVector<ACell> out = Vectors.empty();
		for (Place p : places) {
			AMap<AString, ACell> cell = Maps.of(K_ADDRESS, Strings.create(p.address()), K_NAME, Strings.create(p.name()));
			if (p.about() != null) cell = cell.assoc(K_ABOUT, Strings.create(p.about()));
			if (!p.places().isEmpty()) cell = cell.assoc(K_PLACES, places(p.places()));
			out = out.conj(cell);
		}
		return out;
	}
}
