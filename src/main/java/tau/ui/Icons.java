package tau.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.LinearGradientPaint;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;

/**
 * Tau's icon, painted at whatever size is asked for: the τ as the app draws it
 * (Inter Bold, in the τ gradient, as {@code TauMark.brand} paints it) on a navy
 * tile. Painted rather than shipped as a binary, so it is headless-safe and crisp
 * at every tray, title-bar and Dock size.
 *
 * <p>Two forms. The {@linkplain #icon app icon} is the tile, for the Dock, the
 * taskbar, window title bars and the installers. The {@linkplain #template
 * template} is the bare τ in black, for the macOS menu bar, where the system
 * tints a black-and-alpha image to suit a light or dark bar; a template says
 * "something waits" by shape alone, with a dot cut free of the τ.
 *
 * <p>For use outside the app the same icon is checked in under
 * {@code src/main/resources/icons/tau/}: {@code tau-<size>.png} at 16 to 1024 px,
 * from which {@code packaging/package.sh} builds the {@code .icns} and {@code .ico},
 * and {@code tau.svg}. Change the drawing here and regenerate them together with
 * {@code packaging/IconExport.java}.
 */
public final class Icons {

	/** The tile's navy, as the logo pack's app icon has it. */
	public static final Color NAVY = new Color(0x1E, 0x26, 0x42);
	/** The dot that says something is waiting. */
	public static final Color WAITING = new Color(0xE5, 0x48, 0x4D);
	/** The τ gradient, left to right, as {@code TauMark} paints it. */
	static final Color[] GRADIENT = { new Color(0x72C0FD), new Color(0x7FB3FD), new Color(0x8D99FC),
		new Color(0x9D84FC), new Color(0xA975FA), new Color(0xB070FC) };

	private static final int[] APP_SIZES = { 16, 20, 24, 32, 48, 64, 128, 256 };
	/** From this size up the tile sits on the macOS icon grid, with room around it; below, it fills the square. */
	private static final int GRID_FROM = 128;
	/** The tile's inset on the grid: 100 of 1024 a side, as the logo pack's macOS icon. */
	private static final double GRID_INSET = 100 / 1024.0;
	/** The tile's corner radius as a fraction of its side. */
	private static final double CORNER = 0.225;
	/** The τ's height as a fraction of the tile's side, and of the template's square. */
	private static final double GLYPH_ON_TILE = 0.56, GLYPH_ALONE = 0.86;

	private static final Font FONT = loadFont();

	private Icons() {
	}

	/** The app icon at {@code size} pixels square: the gradient τ on the navy tile. */
	public static Image icon(int size) {
		BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			hints(g);
			double inset = size >= GRID_FROM ? size * GRID_INSET : Math.max(0.5, size * 0.03);
			double side = size - 2 * inset;
			g.setColor(NAVY);
			g.fill(new RoundRectangle2D.Double(inset, inset, side, side, side * CORNER * 2, side * CORNER * 2));
			Shape tau = glyph(side * GLYPH_ON_TILE, inset, inset, side);
			Rectangle2D b = tau.getBounds2D();
			float[] stops = new float[GRADIENT.length];
			for (int i = 0; i < stops.length; i++) stops[i] = i / (float) (stops.length - 1);
			g.setPaint(new LinearGradientPaint((float) b.getMinX(), (float) b.getMinY(), (float) b.getMaxX(),
				(float) b.getMaxY(), stops, GRADIENT));
			g.fill(tau);
		} finally {
			g.dispose();
		}
		return img;
	}

	/**
	 * The app icon with a dot at its upper right, as a tray icon shows that
	 * something waits for the owner: red, ringed in white so it reads on the
	 * tile and on a light or dark taskbar alike.
	 */
	public static Image marked(int size) {
		BufferedImage img = (BufferedImage) icon(size);
		Graphics2D g = img.createGraphics();
		try {
			hints(g);
			Ellipse2D[] dot = dot(size);
			g.setColor(Color.WHITE);
			g.fill(dot[0]);
			g.setColor(WAITING);
			g.fill(dot[1]);
		} finally {
			g.dispose();
		}
		return img;
	}

	/**
	 * The macOS menu-bar form at {@code size} pixels square: the τ in black on
	 * transparent, which the system tints. With {@code waiting} a dot sits at the
	 * upper right, cut free of the τ so it reads by shape, since a template has
	 * no colour of its own.
	 */
	public static Image template(int size, boolean waiting) {
		BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		try {
			hints(g);
			Area tau = new Area(glyph(size * GLYPH_ALONE, 0, 0, size));
			if (waiting) {
				Ellipse2D[] dot = dot(size);
				tau.subtract(new Area(dot[0]));
				tau.add(new Area(dot[1]));
			}
			g.setColor(Color.BLACK);
			g.fill(tau);
		} finally {
			g.dispose();
		}
		return img;
	}

	/** The app icon at every size a window manager might ask for, drawn once. */
	public static List<Image> appIcons() {
		return App.ICONS;
	}

	private static final class App {
		static final List<Image> ICONS = Arrays.stream(APP_SIZES).mapToObj(Icons::icon).toList();
	}

	/**
	 * The τ's outline, {@code height} tall on its own ink, centred in the square
	 * at ({@code x}, {@code y}) with side {@code side}.
	 */
	public static Shape glyph(double height, double x, double y, double side) {
		FontRenderContext frc = new FontRenderContext(null, true, true);
		GlyphVector gv = FONT.deriveFont(100f).createGlyphVector(frc, "τ");
		Shape outline = gv.getOutline();
		Rectangle2D b = outline.getBounds2D();
		double scale = height / b.getHeight();
		AffineTransform at = new AffineTransform();
		at.translate(x + (side - b.getWidth() * scale) / 2, y + (side - b.getHeight() * scale) / 2);
		at.scale(scale, scale);
		at.translate(-b.getX(), -b.getY());
		return at.createTransformedShape(outline);
	}

	/** The waiting dot at the upper right: its ring, then its fill inside the ring. */
	private static Ellipse2D[] dot(int size) {
		double d = Math.max(5, size * 0.44), ring = Math.max(1, size * 0.07);
		double x = size - d;
		return new Ellipse2D[] { new Ellipse2D.Double(x, 0, d, d),
			new Ellipse2D.Double(x + ring, ring, d - 2 * ring, d - 2 * ring) };
	}

	private static void hints(Graphics2D g) {
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
	}

	/** The bundled Inter Bold, so the τ is the same on every computer; a bold sans if it can't be read. */
	private static Font loadFont() {
		try (InputStream in = Icons.class.getResourceAsStream("/fonts/inter/Inter-Bold.ttf")) {
			if (in != null) return Font.createFont(Font.TRUETYPE_FONT, in);
		} catch (Exception e) {
			// fall through to the logical font
		}
		return new Font(Font.SANS_SERIF, Font.BOLD, 100);
	}
}
