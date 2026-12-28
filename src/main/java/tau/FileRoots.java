package tau;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.venue.Engine;

/**
 * Settings-owned overrides for the venue's file roots; config.json remains
 * hand-editable. Saved changes reach a running venue through {@link #applyTo}.
 */
public final class FileRoots {

	public static final String FILE = "file-roots.json";
	private static final String ADAPTER = "file", ADAPTERS = "adapters", ROOTS = "roots";
	/** Begins the description of every folder the owner adds, and of no configured root. */
	private static final String CHOSEN = "Folder chosen by the owner: ";
	private static final Object LOCK = new Object();
	private final Path home;
	private final AMap<AString, ACell> venueConfig;

	public record Root(String name, String location, boolean readOnly) {}

	public FileRoots(Path home, AMap<AString, ACell> venueConfig) {
		this.home = home;
		this.venueConfig = venueConfig;
	}

	/**
	 * {@code venueConfig} with the saved roots, set where Covia looks for them.
	 * Overlay by root, not by field: a null suppresses even an app-supplied
	 * default.
	 */
	public static AMap<AString, ACell> apply(AMap<AString, ACell> venueConfig, Path home) {
		try {
			AMap<AString, ACell> roots = effective(venueConfig, home);
			return adapterRoots(venueConfig) != null ? within(venueConfig, roots, ADAPTERS, ADAPTER, ROOTS)
				: within(venueConfig, roots, ADAPTER, ROOTS);
		} catch (IOException e) {
			throw new IllegalArgumentException("Could not read " + home.resolve(FILE), e);
		}
	}

	public List<Root> list() throws IOException {
		List<Root> result = new ArrayList<>();
		for (var entry : effective().entrySet()) {
			ACell value = entry.getValue();
			String location = value instanceof AString ? value.toString() : text(RT.getIn(value, "path"));
			if (location == null) {
				String drive = text(RT.getIn(value, "dlfs"));
				location = drive != null ? "Personal drive: " + drive : "Temporary folder";
			}
			result.add(new Root(entry.getKey().toString(), location, RT.bool(RT.getIn(value, "readOnly"))));
		}
		result.sort(Comparator.comparing(Root::name));
		return List.copyOf(result);
	}

	/** Why {@code name} can't name a folder root, or null when it can. */
	public static String nameProblem(String name) {
		return (name != null && name.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) ? null
			: "Use 1–64 letters, digits, dots, dashes or underscores, starting with a letter or digit.";
	}

	/** A name for a root at {@code directory}, from its own name, as {@link #nameProblem} allows. */
	public static String suggestName(Path directory) {
		String base = (directory.getFileName() == null) ? "" : directory.getFileName().toString();
		String name = base.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9._-]+", "-").replaceAll("^[^a-z0-9]+", "");
		return name.isEmpty() ? "folder" : name.substring(0, Math.min(name.length(), 64));
	}

	public void add(String name, Path directory, boolean readOnly) throws IOException {
		String problem = nameProblem(name);
		if (problem != null) throw new IllegalArgumentException(problem);
		Path real = directory.toRealPath();
		if (!Files.isDirectory(real)) throw new IllegalArgumentException("Choose an existing folder.");
		synchronized (LOCK) {
			if (effective().containsKey(Strings.create(name))) throw new IllegalArgumentException("That name is already in use.");
			put(name, Maps.of("path", real.toString(), "readOnly", readOnly,
				"description", CHOSEN + name));
		}
	}

	public void setReadOnly(String name, boolean readOnly) throws IOException {
		synchronized (LOCK) {
			ACell value = effective().get(Strings.create(name));
			if (value == null) throw new IllegalArgumentException("That folder is no longer configured.");
			AMap<AString, ACell> spec = value instanceof AString
				? Maps.of("path", value) : RT.ensureMap(value);
			put(name, spec.assoc(Strings.create("readOnly"), convex.core.data.prim.CVMBool.of(readOnly)));
		}
	}

	/** Removes the folder from the saved roots; never deletes files from the host filesystem. */
	public void remove(String name) throws IOException {
		synchronized (LOCK) {
			if (!effective().containsKey(Strings.create(name))) throw new IllegalArgumentException("That folder is no longer configured.");
			put(name, null);
		}
	}

	/**
	 * Gives a running venue's file adapter the roots as saved, keeping its
	 * other settings, so a change applies without a restart. Under the lock,
	 * so the venue never ends up with an older save than the file holds.
	 */
	public void applyTo(Engine engine) throws IOException {
		synchronized (LOCK) {
			AMap<AString, ACell> current = engine.adapterConfig(ADAPTER);
			engine.configureAdapter(ADAPTER, current.assoc(Strings.create(ROOTS), effective()));
		}
	}

	private AMap<AString, ACell> effective() throws IOException {
		return effective(venueConfig, home);
	}

	/**
	 * The roots {@code venueConfig} names, with the saved ones over them. When
	 * it names them on the adapter, a saved copy of a root of
	 * {@code file.roots} is left out, unless the owner chose the folder: an
	 * earlier Tau listed those roots, though Covia used none of them, and so
	 * saved them whole when their access was changed.
	 */
	private static AMap<AString, ACell> effective(AMap<AString, ACell> venueConfig, Path home) throws IOException {
		AMap<AString, ACell> roots = rootsOf(venueConfig), saved = read(home);
		if (adapterRoots(venueConfig) != null) {
			for (var entry : saved.entrySet()) {
				String place = place(entry.getValue());
				if (place != null && !String.valueOf(text(RT.getIn(entry.getValue(), "description"))).startsWith(CHOSEN)
						&& place.equals(place(RT.getIn(venueConfig, ADAPTER, ROOTS, entry.getKey())))
						&& !place.equals(place(roots.get(entry.getKey())))) saved = saved.dissoc(entry.getKey());
			}
		}
		return overlay(roots, saved);
	}

	/** Where a root keeps its files, to compare with another's: a folder's path, else its drive, if any. Null for no root. */
	private static String place(ACell root) {
		if (root == null || root instanceof AString) return text(root);
		String path = text(RT.getIn(root, "path"));
		return path != null ? path : "dlfs " + text(RT.getIn(root, "dlfs"));
	}

	private void put(String name, ACell value) throws IOException {
		AMap<AString, ACell> next = read(home).assoc(Strings.create(name), value);
		Files.createDirectories(home);
		Path temporary = Files.createTempFile(home, "file-roots-", ".tmp");
		try {
			Files.writeString(temporary, JSON.toStringPretty(next) + "\n");
			Files.move(temporary, home.resolve(FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	private static AMap<AString, ACell> read(Path home) throws IOException {
		Path file = home.resolve(FILE);
		if (Files.notExists(file)) return Maps.empty();
		AMap<AString, ACell> result = RT.ensureMap(JSON.parseJSON5(Files.readString(file)));
		if (result == null) throw new IOException(FILE + " must contain an object.");
		for (var entry : result.entrySet()) {
			if (entry.getValue() != null && !(entry.getValue() instanceof AString)
					&& RT.ensureMap(entry.getValue()) == null) throw new IOException("Invalid folder: " + entry.getKey());
		}
		return result;
	}

	/** The roots Covia uses: the adapter's own setting when there is one, which replaces {@code file.roots} whole. */
	private static AMap<AString, ACell> rootsOf(AMap<AString, ACell> venueConfig) {
		AMap<AString, ACell> roots = adapterRoots(venueConfig);
		if (roots == null) roots = RT.ensureMap(RT.getIn(venueConfig, ADAPTER, ROOTS));
		return roots == null ? Maps.empty() : roots;
	}

	private static AMap<AString, ACell> adapterRoots(AMap<AString, ACell> venueConfig) {
		return RT.ensureMap(RT.getIn(venueConfig, ADAPTERS, ADAPTER, ROOTS));
	}

	/** {@code config} with {@code value} at {@code path}, and the maps on the way to it. */
	private static AMap<AString, ACell> within(AMap<AString, ACell> config, ACell value, String... path) {
		AString key = Strings.create(path[0]);
		if (path.length == 1) return config.assoc(key, value);
		AMap<AString, ACell> inner = RT.ensureMap(config.get(key));
		return config.assoc(key, within(inner == null ? Maps.empty() : inner, value, java.util.Arrays.copyOfRange(path, 1, path.length)));
	}

	private static AMap<AString, ACell> overlay(AMap<AString, ACell> roots, AMap<AString, ACell> overrides) {
		for (var entry : overrides.entrySet()) {
			roots = entry.getValue() == null ? roots.dissoc(entry.getKey()) : roots.assoc(entry.getKey(), entry.getValue());
		}
		return roots;
	}

	private static String text(ACell value) {
		return value == null ? null : value.toString();
	}
}
