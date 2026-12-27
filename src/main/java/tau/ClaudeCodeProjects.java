package tau;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;

/**
 * The projects Claude Code may work in, as {@code config.json} names them. A
 * project is one of two kinds:
 * <ul>
 *   <li><b>Standard</b>, under {@code claudeCode.projects}: a name and a
 *       directory, worked on within the limits the owner sets in Settings →
 *       Connections → Claude Code ({@link ClaudeCode#options}). Tau's own
 *       source is one without being named; {@code null} takes it away.</li>
 *   <li><b>Declared</b>, under {@code venue.adapters.claudecode.projects}: the
 *       adapter's own form, with whatever options the owner wrote there. It
 *       wins over a standard project of the same name.</li>
 * </ul>
 *
 * <p>Only the owner changes them, by hand or on that page: no operation calls
 * the methods here that write the file. A change edits the file's text in
 * place ({@link Json5Edit}), so its comments and a project's options stay.</p>
 *
 * @param declared the adapter's own entries, exactly as written
 * @param standard each standard project's directory, by name
 * @param checkout where Tau's own source goes unless the owner says otherwise,
 *                 the one directory Tau makes itself
 */
public record ClaudeCodeProjects(AMap<AString, ACell> declared, Map<String, Path> standard, Path checkout) {

	private static final Logger log = LoggerFactory.getLogger(ClaudeCodeProjects.class);

	private static final List<String> DECLARED = List.of("venue", "adapters", ClaudeCode.ADAPTER, "projects");
	private static final List<String> STANDARD = List.of("claudeCode", "projects");
	private static final String PATH = "path";
	private static final Object LOCK = new Object();

	/** A project as the owner's page lists it. */
	public record Project(String name, String directory, boolean standard) {
	}

	/**
	 * What came of a change the owner made.
	 *
	 * @param saved whether {@code config.json} now holds it
	 * @param note  what to tell the owner: why it was refused, or why a saved
	 *              change is not in use yet; null when it is saved and in use
	 */
	public record Change(boolean saved, String note) {
	}

	/** The projects in {@code config}, the parsed file of the data directory {@code home}. */
	static ClaudeCodeProjects of(AMap<AString, ACell> config, Path home) {
		AMap<AString, ACell> declared = objectAt(config, DECLARED);
		Path checkout = ClaudeCode.checkoutDir(home);
		Map<String, Path> standard = new TreeMap<>();
		standard.put(ClaudeCode.PROJECT, checkout);
		for (var entry : objectAt(config, STANDARD).entrySet()) {
			String name = entry.getKey().toString();
			if (entry.getValue() == null) {
				standard.remove(name);
				continue;
			}
			// A mistake here costs that project alone: the adapter would refuse every one.
			Path directory = (nameProblem(name) == null) ? directory(entry.getValue()) : null;
			if (directory == null) log.warn("Claude Code: claudeCode.projects.{} in config.json isn't a project name and a full path", name);
			else standard.put(name, directory);
		}
		for (var entry : declared.entrySet()) standard.remove(entry.getKey().toString());
		return new ClaudeCodeProjects(declared, Collections.unmodifiableMap(standard), checkout);
	}

	/** Every project, by name. */
	public List<Project> list() {
		List<Project> projects = new ArrayList<>();
		standard.forEach((name, directory) -> projects.add(new Project(name, directory.toString(), true)));
		for (var entry : declared.entrySet()) {
			ACell spec = entry.getValue();
			ACell directory = (spec instanceof AString) ? spec : RT.getIn(spec, PATH);
			projects.add(new Project(entry.getKey().toString(), directory == null ? "" : directory.toString(), false));
		}
		projects.sort(Comparator.comparing(Project::name));
		return List.copyOf(projects);
	}

	// ------------------------------------------------------------------
	// The owner's changes. Each returns the projects the file then names,
	// and throws IllegalArgumentException, with words for the owner, when it
	// refuses what was asked.
	// ------------------------------------------------------------------

	/** Points project {@code name} at {@code typed}, keeping its permissions. */
	static ClaudeCodeProjects setDirectory(Path configFile, String name, String typed) throws IOException {
		return change(configFile, (text, projects) -> {
			AString directory = existingDirectory(typed, configFile.getParent());
			if (projects.standard.containsKey(name)) return Json5Edit.set(text, within(STANDARD, name), directory);
			ACell spec = projects.declared.get(Strings.create(name));
			if (spec == null) throw new IllegalArgumentException("config.json no longer names a project called " + name + ".");
			List<String> entry = within(DECLARED, name);
			return Json5Edit.set(text, spec instanceof AString ? entry : within(entry, PATH), directory);
		});
	}

	/** Adds a standard project. */
	static ClaudeCodeProjects add(Path configFile, String name, String typed) throws IOException {
		return change(configFile, (text, projects) -> {
			String problem = nameProblem(name);
			if (problem != null) throw new IllegalArgumentException(problem);
			if (projects.list().stream().anyMatch(p -> p.name().equalsIgnoreCase(name))) {
				throw new IllegalArgumentException("There is already a project called " + name + ".");
			}
			return Json5Edit.set(text, within(STANDARD, name), existingDirectory(typed, configFile.getParent()));
		});
	}

	/** Takes project {@code name} off the list, with any options it declares; its directory stays. */
	static ClaudeCodeProjects remove(Path configFile, String name) throws IOException {
		return change(configFile, (text, projects) -> {
			String edited = Json5Edit.remove(text, within(DECLARED, name));
			// Tau's own source is a project unless the file says otherwise.
			return name.equals(ClaudeCode.PROJECT) ? Json5Edit.set(edited, within(STANDARD, name), null)
				: Json5Edit.remove(edited, within(STANDARD, name));
		});
	}

	/** Why {@code name} can't name a project, or null when it can: the adapter's own rule. */
	public static String nameProblem(String name) {
		return name.matches("[A-Za-z0-9_-]+") ? null : "Name it with letters, digits, dashes or underscores only.";
	}

	/** A name for a project at {@code directory}, from its own name, as {@link #nameProblem} allows. */
	public static String suggestName(Path directory) {
		return FileRoots.suggestName(directory).replace('.', '-');
	}

	/**
	 * The folder {@code typed} names, by its real path. Refused when it holds
	 * Tau's data directory: a job there could rewrite {@code config.json}, and
	 * so choose its own projects.
	 */
	private static AString existingDirectory(String typed, Path home) throws IOException {
		Path directory = directory(Strings.create(typed.strip()));
		if (directory == null) throw new IllegalArgumentException("Choose a folder, or type its full path.");
		if (!Files.isDirectory(directory)) throw new IllegalArgumentException("There is no folder at " + directory + ".");
		Path real = directory.toRealPath();
		if (home.toRealPath().startsWith(real)) {
			throw new IllegalArgumentException(APP_NAME + "'s own settings and data are in that folder. Choose another.");
		}
		return Strings.create(real.toString());
	}

	/** The full path {@code cell} holds, {@code ~} read as the owner's home directory; null when it is anything else. */
	private static Path directory(ACell cell) {
		if (!(cell instanceof AString written)) return null;
		String path = written.toString();
		boolean fromHome = path.equals("~") || path.startsWith("~/");
		try {
			Path directory = Path.of(fromHome ? System.getProperty("user.home") + path.substring(1) : path);
			return directory.isAbsolute() ? directory.normalize() : null;
		} catch (InvalidPathException e) {
			return null;
		}
	}

	/** A change to the text of config.json, given the projects it names. */
	private interface Edit {
		String apply(String text, ClaudeCodeProjects projects) throws IOException;
	}

	/** Reads the file afresh, so what the owner wrote in it since launch is kept, and replaces it in one step. */
	private static ClaudeCodeProjects change(Path configFile, Edit edit) throws IOException {
		Path home = configFile.getParent();
		synchronized (LOCK) {
			Path file = configFile.toRealPath(); // a config.json that is a link stays one
			String text = Files.readString(file);
			String edited = edit.apply(text, of(Json5Edit.read(text), home));
			Path temporary = Files.createTempFile(file.getParent(), "config-", ".tmp");
			try {
				Files.writeString(temporary, edited);
				Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} finally {
				Files.deleteIfExists(temporary);
			}
			return of(Json5Edit.read(edited), home);
		}
	}

	private static List<String> within(List<String> path, String key) {
		List<String> longer = new ArrayList<>(path);
		longer.add(key);
		return List.copyOf(longer);
	}

	private static AMap<AString, ACell> objectAt(AMap<AString, ACell> config, List<String> path) {
		AMap<AString, ACell> object = RT.ensureMap(RT.getIn(config, path.toArray()));
		return (object == null) ? Maps.empty() : object;
	}
}
