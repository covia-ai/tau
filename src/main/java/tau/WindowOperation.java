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

/**
 * The window operation ({@code v/ops/tau/window}): where the owner is in
 * Tau's window, so an agent can help with what they are looking at
 * ({@code docs/NAVIGATION.md}). It says which place is on view, by address and
 * name, down to the job, room or folder open, and on request every place there
 * is; never what a page shows. Only for whoever the window is acting as: to
 * anyone else it is another person's screen. It reads and cannot move the
 * window.
 */
final class WindowOperation {

	/**
	 * The window as it stands.
	 *
	 * @param principal whom the window acts as, or null while it is locked or no one has signed in
	 * @param shown     whether it is on screen, rather than minimised or in the tray
	 * @param trail     the place on view, outermost first; empty while there is none, as during first-run setup
	 * @param places    every place there is
	 */
	record View(String principal, boolean shown, List<Crumb> trail, List<Place> places) {

		/** The window while locked, or before anyone has signed in. */
		static final View LOCKED = new View(null, false, List.of(), List.of());
	}

	private static final long TIMEOUT_SECONDS = 5;
	static final AString K_WINDOW = Strings.intern("window");
	static final AString K_ADDRESS = Strings.intern("address");
	static final AString K_TRAIL = Strings.intern("trail");
	static final AString K_MAP = Strings.intern("map");
	static final AString K_PLACES = Strings.intern("places");
	private static final AString K_NAME = Strings.intern("name");
	private static final AString K_ABOUT = Strings.intern("about");

	private final TauAdapter.App app;

	WindowOperation(TauAdapter.App app) {
		this.app = app;
	}

	CompletableFuture<ACell> invoke(RequestContext ctx, ACell input) {
		AString user = (ctx == null) ? null : ctx.getUserDID();
		if (user == null) throw new AuthException("Seeing the window needs a user to act for");
		ACell map = RT.getIn(input, K_MAP);
		if (map != null && !(map instanceof CVMBool)) throw new InvalidInputException("map must be true or false");
		if (app == null) throw new ConflictException("This Tau has no window");
		return app.window().orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).handle((view, failure) -> {
			if (failure instanceof TimeoutException) throw new ConflictException("The window isn't answering; it may be busy");
			if (failure != null) throw new IllegalStateException("Couldn't read the window", failure);
			return describe(view, user.toString(), CVMBool.TRUE.equals(map));
		});
	}

	private static ACell describe(View view, String user, boolean map) {
		if (view.principal() == null) return Maps.of(K_WINDOW, Strings.create("locked"));
		if (!view.principal().equals(user)) throw new AuthException("The window is open for someone else");
		AMap<AString, ACell> out = Maps.of(K_WINDOW, Strings.create(view.shown() ? "open" : "hidden"));
		if (!view.trail().isEmpty()) {
			AVector<ACell> names = Vectors.empty();
			for (Crumb c : view.trail()) names = names.conj(Strings.create(c.name()));
			out = out.assoc(K_ADDRESS, Strings.create(view.trail().getLast().point().address())).assoc(K_TRAIL, names);
		}
		return map ? out.assoc(K_PLACES, places(view.places())) : out;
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
