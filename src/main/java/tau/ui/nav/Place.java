package tau.ui.nav;

import java.util.List;

/** One place on the map of the window: its address, its name on screen, what it is for (or null), and the places inside it. */
public record Place(String address, String name, String about, List<Place> places) {
}
