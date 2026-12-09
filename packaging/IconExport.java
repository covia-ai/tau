import java.awt.Shape;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import javax.imageio.ImageIO;

import tau.ui.Icons;

/**
 * Writes Tau's icon files from {@code tau.ui.Icons}: {@code tau-<size>.png} at
 * 16 to 1024 px and {@code tau.svg}, into {@code src/main/resources/icons/tau/}.
 * Run after {@code mvn compile}, from the repository root:
 * {@code java -cp target/classes packaging/IconExport.java}.
 */
public final class IconExport {

	private static final int[] SIZES = { 16, 32, 48, 64, 128, 256, 512, 1024 };
	private static final Path DIR = Path.of("src/main/resources/icons/tau");

	public static void main(String[] args) throws IOException {
		for (int s : SIZES) {
			ImageIO.write((BufferedImage) Icons.icon(s), "png", DIR.resolve("tau-" + s + ".png").toFile());
		}
		Files.writeString(DIR.resolve("tau.svg"), svg());
	}

	/** The icon on the 1024 grid, as the PNGs from 128 px up draw it: the navy tile and the τ in its gradient. */
	private static String svg() {
		double inset = 100, side = 824;
		Shape tau = Icons.glyph(side * 0.56, inset, inset, side);
		var b = tau.getBounds2D();
		StringBuilder d = new StringBuilder();
		double[] c = new double[6];
		for (PathIterator it = tau.getPathIterator(null); !it.isDone(); it.next()) {
			switch (it.currentSegment(c)) {
				case PathIterator.SEG_MOVETO -> d.append(f("M%.1f %.1f", c[0], c[1]));
				case PathIterator.SEG_LINETO -> d.append(f("L%.1f %.1f", c[0], c[1]));
				case PathIterator.SEG_QUADTO -> d.append(f("Q%.1f %.1f %.1f %.1f", c[0], c[1], c[2], c[3]));
				case PathIterator.SEG_CUBICTO -> d.append(f("C%.1f %.1f %.1f %.1f %.1f %.1f", c[0], c[1], c[2], c[3], c[4], c[5]));
				case PathIterator.SEG_CLOSE -> d.append('Z');
				default -> { }
			}
		}
		StringBuilder stops = new StringBuilder();
		String[] hex = { "72C0FD", "7FB3FD", "8D99FC", "9D84FC", "A975FA", "B070FC" };
		for (int i = 0; i < hex.length; i++) {
			stops.append(f("    <stop offset=\"%.2f\" stop-color=\"#%s\"/>%n", i / (double) (hex.length - 1), hex[i]));
		}
		return """
			<?xml version="1.0" encoding="UTF-8"?>
			<!--
			  Tau's app icon, as tau.ui.Icons paints it: the τ (Inter Bold, its ink
			  centred, 0.56 of the tile tall) in the τ gradient on a navy tile with
			  corners 0.225 of its side, on the 1024 macOS grid (tile inset 100).
			  Written by packaging/IconExport.java; regenerate rather than edit.
			-->
			<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024" width="1024" height="1024">
			  <defs>
			    <linearGradient id="tau" gradientUnits="userSpaceOnUse" x1="%.1f" y1="%.1f" x2="%.1f" y2="%.1f">
			%s    </linearGradient>
			  </defs>
			  <rect x="100" y="100" width="824" height="824" rx="185.4" fill="#1E2642"/>
			  <path fill="url(#tau)" d="%s"/>
			</svg>
			""".formatted(b.getMinX(), b.getMinY(), b.getMaxX(), b.getMaxY(), stops, d);
	}

	private static String f(String format, Object... args) {
		return String.format(Locale.ROOT, format, args);
	}
}
