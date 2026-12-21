package tau.ui.components;

import java.awt.Color;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.formdev.flatlaf.extras.FlatSVGIcon;

/**
 * The sidebar and bottom bar's place icons, with one swap point for Tau's own set. A place
 * draws {@code icons/tau/<place>.svg} when that file is bundled, and its
 * Lucide icon otherwise, so the set drawn on the τ geometry arrives by adding
 * files to {@code src/main/resources/icons/tau/} with no change to code. Each
 * file is tinted like a Lucide icon: draw it with {@code currentColor} on a
 * 24 point grid (see the README in that folder).
 */
public final class PlaceIcons {

	/** Where Tau's own place icons live, as resources. */
	public static final String FOLDER = "icons/tau/";

	private PlaceIcons() {
	}

	/** The place's icon at {@code size} pixels in a colour read on every paint. */
	public static FlatSVGIcon of(String place, String lucide, int size, Supplier<Color> color) {
		FlatSVGIcon svg = new FlatSVGIcon(path(place, lucide, PlaceIcons::bundled), size, size);
		svg.setColorFilter(new FlatSVGIcon.ColorFilter(c -> color.get()));
		return svg;
	}

	/** The resource a place draws: Tau's own file when {@code exists} finds it, else the Lucide icon's. */
	static String path(String place, String lucide, Predicate<String> exists) {
		String own = FOLDER + place + ".svg";
		return exists.test(own) ? own : "icons/lucide/" + lucide + ".svg";
	}

	private static boolean bundled(String resource) {
		return PlaceIcons.class.getClassLoader().getResource(resource) != null;
	}
}
