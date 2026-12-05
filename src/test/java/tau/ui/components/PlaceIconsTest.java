package tau.ui.components;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Set;

import org.junit.jupiter.api.Test;

import tau.ui.shell.Destination;

/** Tau's own place icons swap in by file alone, and every place draws something until they do. */
class PlaceIconsTest {

	@Test
	void aBundledTauIconWinsAndItsLucideIconStandsInUntilThen() {
		assertEquals("icons/tau/home.svg", PlaceIcons.path("home", "house", Set.of("icons/tau/home.svg")::contains));
		assertEquals("icons/lucide/house.svg", PlaceIcons.path("home", "house", r -> false));
	}

	@Test
	void everyPlaceHasAnIconToDrawToday() {
		for (Destination d : Destination.values()) {
			String place = d.name().toLowerCase(java.util.Locale.ROOT);
			String path = PlaceIcons.path(place, d.icon, r -> getClass().getClassLoader().getResource(r) != null);
			assertNotNull(getClass().getClassLoader().getResource(path), d + " draws " + path);
		}
	}
}
