package tau.ui.character;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * The character's art, read at run time from a pack outside the app: the
 * character is never in this repository or in a public build
 * (docs/CHARACTER.md). The pack's directory is named by the system property
 * {@value #PROPERTY} or, failing that, the environment variable {@value #ENV}.
 * With neither, the pack in the data folder's {@value #FOLDER} directory is
 * used when there is one. With none, or with a pack that is missing or
 * unreadable, {@link #get()} is {@link #NONE} and every slot shows the τ glyph
 * instead.
 *
 * <p>A pack is a directory holding {@code character.json} and its images:
 * per pose a transparent square base and, for poses whose eyes move, a
 * screen-blend sprite per eye with its box as fractions of the frame. Every
 * file the index names is a plain name inside the pack, or the pack is
 * refused. Images are decoded the first time a pose is shown, never on the
 * start-up path, and one larger than {@value #MAX_SIDE} px a side is refused
 * before it is decoded.
 */
public final class CharacterArt {

	public static final String PROPERTY = "tau.character.dir";
	public static final String ENV = "TAU_CHARACTER_DIR";
	/** The pack's directory inside the data folder, used when nothing names one. */
	public static final String FOLDER = "character";
	/** The pack's index file. */
	public static final String INDEX = "character.json";
	/** The largest image a pack may hold, in px a side: room for the largest slot on a dense screen, and no more. */
	static final int MAX_SIDE = 2048;

	private static final Logger log = LoggerFactory.getLogger(CharacterArt.class);

	/** No art: every slot falls back to the τ glyph. */
	public static final CharacterArt NONE = new CharacterArt(null, Map.of());

	/** One eye: its box as fractions {x0, y0, x1, y1} of the frame, and its sprite's file. */
	public record Eye(double[] box, String sprite) {
	}

	/** One pose as the pack names it. */
	public record PoseSpec(String name, String base, List<Eye> eyes) {
	}

	/** A pose's decoded images: the base and each eye's sprite, at the pack's size. */
	public record Pose(PoseSpec spec, BufferedImage base, List<BufferedImage> sprites) {
	}

	private static volatile CharacterArt current;
	private static volatile Path dataFolder;

	private final Path dir;
	private final Map<String, PoseSpec> specs;
	private final Map<String, Pose> decoded = new HashMap<>();
	private final Map<String, BufferedImage> images = new HashMap<>();

	private CharacterArt(Path dir, Map<String, PoseSpec> specs) {
		this.dir = dir;
		this.specs = specs;
	}

	/** The art the app runs with, found once. */
	public static CharacterArt get() {
		CharacterArt a = current;
		if (a == null) {
			synchronized (CharacterArt.class) {
				if (current == null) current = find();
				a = current;
			}
		}
		return a;
	}

	/** Uses {@code art} from now on: for tests, and for a pack named after start-up. */
	public static void use(CharacterArt art) {
		current = (art == null) ? NONE : art;
	}

	/**
	 * The data folder whose {@value #FOLDER} pack is used when neither the
	 * property nor the environment names one. Set before the first {@link #get()}.
	 */
	public static void useDataFolder(Path home) {
		dataFolder = home;
	}

	/** Where the data folder's pack goes: {@code <home>/}{@value #FOLDER}. */
	public static Path folderIn(Path home) {
		return home.resolve(FOLDER);
	}

	/** Whether the property or the environment names a pack, so the data folder's is not used. */
	public static boolean namedElsewhere() {
		return named(System.getProperty(PROPERTY), System.getenv(ENV)) != null;
	}

	/** Finds the pack named by the property or the environment, else the data folder's, or {@link #NONE}. */
	static CharacterArt find() {
		return find(System.getProperty(PROPERTY), System.getenv(ENV), dataFolder);
	}

	/**
	 * The pack named by {@code property}, else by {@code env}; with neither, the
	 * one in {@code home}'s {@value #FOLDER} directory when it has an index. A
	 * named pack wins even when it can't be read, so naming one is never
	 * silently overridden; a value that is not a usable path names nothing.
	 */
	static CharacterArt find(String property, String env, Path home) {
		Path named = named(property, env);
		if (named != null) return load(named);
		if (home == null) return NONE;
		Path dir = folderIn(home);
		// No pack in the data folder is the usual case: no log line for it.
		if (!Files.isRegularFile(dir.resolve(INDEX))) return NONE;
		return load(dir);
	}

	/** The directory {@code property} names, else the one {@code env} names, or null. */
	private static Path named(String property, String env) {
		Path p = usablePath(property, PROPERTY);
		return (p != null) ? p : usablePath(env, ENV);
	}

	/** Whether an unusable name has been logged: {@link #namedElsewhere()} asks again on every pack added. */
	private static final AtomicBoolean unusableLogged = new AtomicBoolean();

	/** {@code value} as a path, or null when it is blank or no path this computer can use (logged once). */
	private static Path usablePath(String value, String source) {
		if (value == null || value.isBlank()) return null;
		try {
			return Path.of(value);
		} catch (InvalidPathException e) {
			if (unusableLogged.compareAndSet(false, true)) {
				log.warn("{} is not a usable path, so it names no character pack ({})", source, e.getMessage());
			}
			return null;
		}
	}

	/** The pack in {@code dir}, or {@link #NONE} (logged once) when it is missing or unreadable. */
	public static CharacterArt load(Path dir) {
		if (!Files.isRegularFile(dir.resolve(INDEX))) {
			log.info("No character pack at the named directory: the τ glyph stands in");
			return NONE;
		}
		try {
			return read(dir);
		} catch (CharacterPacks.NotAPack e) {
			log.warn("Could not read the character pack: the τ glyph stands in ({})", e.getMessage());
			return NONE;
		}
	}

	/**
	 * The pack in {@code dir}, its index read and every file it names checked to
	 * be a plain name inside the pack; no image is decoded yet.
	 *
	 * @throws CharacterPacks.NotAPack with what is wrong, in words for the owner
	 */
	static CharacterArt read(Path dir) throws CharacterPacks.NotAPack {
		Path index = dir.resolve(INDEX);
		if (!Files.isRegularFile(index)) throw new CharacterPacks.NotAPack("The pack has no character.json");
		String text;
		try {
			text = Files.readString(index);
		} catch (IOException e) {
			throw new CharacterPacks.NotAPack("The pack's character.json can't be read");
		}
		Map<String, PoseSpec> specs = new HashMap<>();
		try {
			ACell json = JSON.parse(text);
			ACell poses = RT.getIn(json, "poses");
			for (String name : Presence.POSES) {
				ACell p = RT.getIn(poses, name);
				if (p == null) continue;
				List<Eye> eyes = new ArrayList<>();
				ACell es = RT.getIn(p, "eyes");
				long n = (es == null) ? 0 : RT.count(es);
				for (long i = 0; i < n; i++) {
					ACell e = RT.nth(es, i);
					ACell b = RT.getIn(e, "box");
					double[] box = new double[4];
					for (int k = 0; k < 4; k++) box[k] = RT.ensureNumber(RT.nth(b, k)).doubleValue();
					eyes.add(new Eye(box, ownFile(dir, RT.getIn(e, "sprite"))));
				}
				specs.put(name, new PoseSpec(name, ownFile(dir, RT.getIn(p, "base")), List.copyOf(eyes)));
			}
		} catch (RuntimeException e) {
			throw new CharacterPacks.NotAPack("The pack's character.json can't be read (" + e + ")");
		}
		if (!specs.containsKey("rest")) throw new CharacterPacks.NotAPack("The pack has no rest pose");
		return new CharacterArt(dir, Map.copyOf(specs));
	}

	/** {@code name} from the index when it is a plain name of a file in {@code dir}: no folder, drive, or root. */
	private static String ownFile(Path dir, ACell name) throws CharacterPacks.NotAPack {
		String s = (name instanceof AString a) ? a.toString() : null;
		if (fileIn(dir, s) == null) {
			throw new CharacterPacks.NotAPack("The pack's character.json names a file that is not one of the pack's own");
		}
		return s;
	}

	/**
	 * The file {@code name} in {@code dir}, or null unless it is a plain file
	 * name that stays inside {@code dir}. Decided from the name alone, before
	 * anything is opened: a path, a drive, a network name, or {@code ..} is
	 * never one of the pack's files.
	 */
	static Path fileIn(Path dir, String name) {
		if (name == null || name.isBlank() || name.equals(".") || name.equals("..")) return null;
		if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0) return null;
		Path home = dir.toAbsolutePath().normalize();
		Path file;
		try {
			file = home.resolve(name).normalize();
		} catch (InvalidPathException e) {
			return null;
		}
		return home.equals(file.getParent()) ? file : null;
	}

	/** Whether there is art at all. */
	public boolean present() {
		return dir != null;
	}

	/** Whether the pack has {@code pose}. */
	public boolean has(String pose) {
		return specs.containsKey(pose);
	}

	/** The pose, decoded on first use, or null when the pack lacks it or it can't be read. */
	public synchronized Pose pose(String name) {
		if (!present() || name == null || !specs.containsKey(name)) return null;
		try {
			return decode(name);
		} catch (IOException | RuntimeException e) {
			log.warn("Could not read the {} pose: the τ glyph stands in ({})", name, e.toString());
			return null;
		}
	}

	/** The pose the pack has as {@code name}, decoded on first use. */
	synchronized Pose decode(String name) throws IOException {
		Pose p = decoded.get(name);
		if (p != null) return p;
		PoseSpec s = specs.get(name);
		if (s == null) throw new IOException("the pack has no " + name + " pose");
		BufferedImage base = image(s.base());
		List<BufferedImage> sprites = new ArrayList<>();
		for (Eye e : s.eyes()) sprites.add(image(e.sprite()));
		p = new Pose(s, base, List.copyOf(sprites));
		decoded.put(name, p);
		return p;
	}

	/** The pack's image {@code name}, decoded once however many eyes share it. */
	private BufferedImage image(String name) throws IOException {
		BufferedImage img = images.get(name);
		if (img != null) return img;
		Path file = fileIn(dir, name);
		if (file == null) throw new IOException(name + " is not one of the pack's own files");
		img = argb(decodeImage(file));
		images.put(name, img);
		return img;
	}

	/**
	 * The image in {@code file}, its size read from its header first: an image
	 * larger than {@value #MAX_SIDE} px a side is refused without decoding it.
	 */
	static BufferedImage decodeImage(Path file) throws IOException {
		try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
			if (in == null) throw new IOException("can't open " + file.getFileName());
			Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
			if (!readers.hasNext()) throw new IOException(file.getFileName() + " is not an image");
			ImageReader reader = readers.next();
			try {
				reader.setInput(in, true, true);
				int w = reader.getWidth(0), h = reader.getHeight(0);
				if (w > MAX_SIDE || h > MAX_SIDE) {
					throw new IOException(file.getFileName() + " is " + w + " × " + h + " px, larger than " + MAX_SIDE + " a side");
				}
				return reader.read(0);
			} finally {
				reader.dispose();
			}
		}
	}

	private static BufferedImage argb(BufferedImage src) {
		if (src == null) throw new IllegalStateException("not an image");
		if (src.getType() == BufferedImage.TYPE_INT_ARGB) return src;
		BufferedImage b = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = b.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.drawImage(src, 0, 0, null);
		g.dispose();
		return b;
	}
}
