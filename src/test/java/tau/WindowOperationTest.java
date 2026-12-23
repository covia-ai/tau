package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.exception.ConflictException;
import covia.venue.RequestContext;
import tau.ui.nav.Crumb;
import tau.ui.nav.NavPoint;
import tau.ui.nav.Place;
import tau.ui.nav.Seen;

/** Where the owner is in the window, for their own agents: the place on view, the map on request, and nothing for anyone else. */
class WindowOperationTest {

	private static final String OWNER = "did:key:zOwner", OTHER = "did:key:zOther";
	private static final NavPoint THEME = NavPoint.of("settings", "theme");

	private WindowOperation.View view = new WindowOperation.View(OWNER, true,
		new Seen(List.of(new Crumb("Settings", THEME.parent()), new Crumb("Theme", THEME)), List.of()), null,
		List.of(new Place("home", "Home", "Your conversation", List.of()),
			new Place("settings", "Settings", null, List.of(new Place("settings/theme", "Theme", null, List.of())))));

	private ACell ask(String user, ACell input) {
		return new WindowOperation(new TauAdapter.App() {
			@Override public void shutdown() { }
			@Override public CompletableFuture<WindowOperation.View> window() { return CompletableFuture.completedFuture(view); }
		}).invoke(RequestContext.of(Strings.create(user)), input).join();
	}

	@Test
	void itSaysWhichPlaceIsOnViewAndTheMapWhenAsked() {
		ACell seen = ask(OWNER, Maps.empty());
		assertEquals("open", text(seen, "window"));
		assertEquals("settings/theme", text(seen, "address"));
		assertEquals("Theme", String.valueOf(RT.getIn(seen, "trail", 1L)));
		assertNull(RT.getIn(seen, "places"));
		ACell map = ask(OWNER, Maps.of("map", CVMBool.TRUE));
		assertEquals("Your conversation", text(map, "places", 0L, "about"));
		assertEquals("settings/theme", text(map, "places", 1L, "places", 0L, "address"));
	}

	@Test
	void itSaysWhereTheyWereBeforeAndTheFactsAPlaceOffersWithKeysMasked() {
		String key = "ghp_" + "a1B2".repeat(9);
		List<String> facts = new java.util.ArrayList<>(List.of("GitHub answered " + key));
		for (int i = 0; i < 2 * WindowOperation.MAX_FACTS; i++) facts.add("x".repeat(2 * WindowOperation.MAX_FACT));
		view = new WindowOperation.View(OWNER, true, new Seen(List.of(new Crumb("Home", NavPoint.of("home"))), List.of()),
			new Seen(view.now().trail(), facts), view.places());
		ACell seen = ask(OWNER, Maps.empty());
		assertNull(RT.getIn(seen, "facts"));
		assertEquals("settings/theme", text(seen, "before", "address"));
		String first = text(seen, "before", "facts", 0L);
		assertFalse(first.contains(key), first);
		assertEquals(WindowOperation.MAX_FACTS, (int) RT.ensureVector(RT.getIn(seen, "before", "facts")).count());
		assertTrue(text(seen, "before", "facts", 1L).length() <= WindowOperation.MAX_FACT + 1);
	}

	@Test
	void someoneElsesWindowIsNotShown() {
		assertThrows(Exception.class, () -> ask(OTHER, Maps.empty()));
	}

	@Test
	void aHiddenWindowKeepsItsPlaceAndALockedOneSaysNothingOfIt() {
		view = new WindowOperation.View(OWNER, false, view.now(), null, view.places());
		assertEquals("hidden", text(ask(OWNER, Maps.empty()), "window"));
		assertEquals("settings/theme", text(ask(OWNER, Maps.empty()), "address"));
		view = WindowOperation.View.LOCKED;
		assertEquals(Maps.of("window", "locked"), ask(OWNER, Maps.of("map", CVMBool.TRUE)));
	}

	@Test
	void aTauWithoutAWindowSaysSo() {
		RequestContext owner = RequestContext.of(Strings.create(OWNER));
		assertThrows(ConflictException.class, () -> new WindowOperation(null).invoke(owner, Maps.empty()));
	}

	private static String text(ACell cell, Object... path) {
		return String.valueOf((ACell) RT.getIn(cell, path));
	}
}
