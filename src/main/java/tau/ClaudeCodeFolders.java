package tau;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.venue.Engine;

/**
 * The folders the owner chose in Settings for Claude Code to work in, by
 * project name, kept in {@value #FILE} in the data folder as
 * {@code {"name": "/the/folder"}}. {@link ClaudeCode} makes each a project
 * with the options of Tau's own, so a folder chosen here never has wider
 * permissions than the owner's choices on the same page; a
 * {@value ClaudeCode#PROJECT} entry moves Tau's own project.
 *
 * <p>Only the owner writes the file, through Settings: it sits outside every
 * file root, and no operation reads or changes it. A folder that would let a
 * job read Tau's settings or data is refused when chosen and
 * again each time the folders are applied ({@link #usable}), since what a
 * path leads to can change after it was saved.</p>
 */
public final class ClaudeCodeFolders {

	private static final Logger log = LoggerFactory.getLogger(ClaudeCodeFolders.class);

	public static final String FILE = "claude-code-folders.json";
	private static final Object LOCK = new Object();
	/** How long a folder has to answer before it counts as not answering, in milliseconds: long enough for a sleeping disk to wake. */
	static final long ANSWER_WITHIN_MILLIS = 10_000;
	/** What {@link #folderProblem} says of a folder that has not answered in time. */
	static final String NOT_ANSWERING = "That folder isn't answering. Check that its drive is connected.";
	/** The checks under way, one to a folder however often it is asked about. */
	private static final Map<Check.Of, Check> CHECKING = new ConcurrentHashMap<>();

	private final Path home;
	/** The venue's store when it is a file, which may sit outside {@link #home}; null otherwise. */
	private final Path store;

	public ClaudeCodeFolders(Path home, Path store) {
		this.home = home;
		this.store = store;
	}

	/** The folders kept under {@code home}, guarding the store {@code engine} runs on as well. */
	public static ClaudeCodeFolders of(Path home, Engine engine) {
		return new ClaudeCodeFolders(home, engine.config().isPersistentFileStore() ? Path.of(engine.config().getStore()) : null);
	}

	/** The saved folders by project name, in name order. */
	public SortedMap<String, Path> saved() throws IOException {
		SortedMap<String, Path> folders = new TreeMap<>();
		for (var entry : read().entrySet()) folders.put(entry.getKey().toString(), Path.of(entry.getValue().toString()));
		return Collections.unmodifiableSortedMap(folders);
	}

	/**
	 * The saved folders a job may still work in. One that is gone, or has come
	 * to hold Tau's settings or data, is left out and logged; so
	 * is every folder when the file cannot be read. Claude Code then runs
	 * without them, never with a folder nobody checked.
	 */
	public SortedMap<String, Path> usable() {
		SortedMap<String, Path> folders = new TreeMap<>();
		try {
			// All at once, so several folders that don't answer cost one wait.
			for (Path folder : saved().values()) check(folder);
			for (var entry : saved().entrySet()) {
				String problem = folderProblem(entry.getValue());
				if (problem == null) folders.put(entry.getKey(), entry.getValue());
				else log.warn("Claude Code: leaving out the folder for {} ({}): {}", entry.getKey(), entry.getValue(), problem);
			}
		} catch (IOException | RuntimeException e) {
			log.warn("Claude Code: could not read {}: {}", home.resolve(FILE), e.getMessage());
			folders.clear();
		}
		return folders;
	}

	/** Whether the owner chose a folder for the project {@code name}, usable or not. A file that cannot be read may have held any. */
	boolean chose(String name) {
		try {
			return saved().containsKey(name);
		} catch (IOException | RuntimeException e) {
			return true;
		}
	}

	/**
	 * Why jobs do not use the folder saved for the project {@code name}, or
	 * null when they do or none is saved. A file that cannot be read may have
	 * held any project, so it is a problem for each.
	 */
	public String savedProblem(String name) {
		try {
			Path folder = saved().get(name);
			return (folder == null) ? null : folderProblem(folder);
		} catch (IOException | RuntimeException e) {
			return FILE + " can't be read. Mend or delete it in " + APP_NAME + "'s data folder.";
		}
	}

	/**
	 * Why the owner can't give the project {@code name} the folder
	 * {@code folder}, or null when they can. {@code declared} are the names
	 * {@code config.json} declares, which stay as written there.
	 */
	public String problem(String name, Path folder, Set<String> declared) {
		String nameProblem = FileRoots.nameProblem(name);
		if (nameProblem != null) return nameProblem;
		if (declared.contains(name)) return "config.json already sets up a project called " + name + ". Change it there.";
		return folderProblem(folder);
	}

	/**
	 * Why a job may not work in {@code folder}, or null when it may. Links are
	 * followed first, so a link to a refused place is refused as well. Inside
	 * the data folder only the checkouts under {@code code} are allowed; outside
	 * it, any folder that does not hold the data folder or the store. One on a
	 * drive that has gone is a problem too, once it has had
	 * {@value #ANSWER_WITHIN_MILLIS} ms to answer.
	 */
	public String folderProblem(Path folder) {
		return check(folder).answer();
	}

	/**
	 * Runs {@code apply} once for each saved folder that is still being checked,
	 * if it turns out usable: a sleeping disk that woke late. One that answers
	 * late with a problem is left as it is.
	 */
	void whenUsableLate(Runnable apply) {
		SortedMap<String, Path> folders;
		try {
			folders = saved();
		} catch (IOException | RuntimeException e) {
			return;
		}
		for (Path folder : folders.values()) {
			Check waiting = CHECKING.get(new Check.Of(home, store, folder));
			if (waiting != null) waiting.whenUsable(apply);
		}
	}

	/**
	 * The check of {@code folder} under way, or a new one on a thread of its
	 * own. A drive that has gone can hold that thread for minutes, and a
	 * virtual thread held so would keep one of the few that run them all.
	 */
	private Check check(Path folder) {
		return check(new Check.Of(home, store, folder), () -> findProblem(folder), ANSWER_WITHIN_MILLIS);
	}

	static Check check(Check.Of of, Supplier<String> find, long withinMillis) {
		Check fresh = new Check(new CompletableFuture<>(), System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(withinMillis),
			new AtomicBoolean());
		Check under = CHECKING.putIfAbsent(of, fresh);
		if (under != null) return under;
		Thread.ofPlatform().daemon().name("tau-claude-code-folder").start(() -> {
			String problem = null;
			RuntimeException failure = null;
			try {
				problem = find.get();
			} catch (RuntimeException e) {
				failure = e;
			}
			// Before it is answered, so whoever asks next has the folder looked at again.
			CHECKING.remove(of);
			if (failure == null) fresh.found().complete(problem);
			else fresh.found().completeExceptionally(failure);
		});
		return fresh;
	}

	/** One look at a folder: what it finds, and when it should have answered, in {@link System#nanoTime()}'s terms. */
	record Check(CompletableFuture<String> found, long due, AtomicBoolean followed) {
		record Of(Path home, Path store, Path folder) {
		}

		/** Runs {@code then} if the folder proves usable. Only the first follow-up asked for counts, however many changes wait on it. */
		void whenUsable(Runnable then) {
			if (!followed.compareAndSet(false, true)) return;
			found.whenCompleteAsync((problem, failure) -> {
				if (problem == null && failure == null) then.run();
			}, covia.adapter.AAdapter.VIRTUAL_EXECUTOR);
		}

		/** Why the folder can't be used, or null when it can; waits only until it is due. */
		String answer() {
			try {
				return found.get(Math.max(0, due - System.nanoTime()), TimeUnit.NANOSECONDS);
			} catch (TimeoutException e) {
				return NOT_ANSWERING;
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				return NOT_ANSWERING;
			} catch (ExecutionException e) {
				throw new IllegalStateException(e.getCause());
			}
		}
	}

	private String findProblem(Path folder) {
		Path real;
		try {
			real = folder.toRealPath();
		} catch (IOException e) {
			return "Choose an existing folder.";
		}
		if (!Files.isDirectory(real)) return "Choose an existing folder.";
		Path data = real(home);
		boolean inData = real.startsWith(data);
		boolean inCheckouts = real.startsWith(real(home.resolve(ClaudeCode.CODE_DIR)));
		if (inData && !inCheckouts) return "That folder is part of " + APP_NAME + "'s own settings and data.";
		boolean holdsData = data.startsWith(real);
		boolean holdsStore = store != null && real(store).startsWith(real);
		if (holdsData || holdsStore || holdsLinkedFile(real)) {
			return "That folder holds " + APP_NAME + "'s own settings and data. Choose a folder inside it.";
		}
		return null;
	}

	/**
	 * Whether {@code real} holds a file the data folder only links to: a
	 * {@code config.json}, or a settings file of another name, kept elsewhere.
	 * A data folder that cannot be listed counts as held, so nothing unchecked
	 * is allowed.
	 */
	private boolean holdsLinkedFile(Path real) {
		if (Files.notExists(home)) return false;
		try (var entries = Files.newDirectoryStream(home)) {
			for (Path entry : entries) {
				if (Files.isRegularFile(entry) && real(entry).startsWith(real)) return true;
			}
			return false;
		} catch (IOException | RuntimeException e) {
			return true;
		}
	}

	/**
	 * Keeps {@code folder}, links followed, as the project {@code name}'s,
	 * replacing any saved before. Returns why it was not kept, or null when it was.
	 */
	public String save(String name, Path folder, Set<String> declared) throws IOException {
		String problem = problem(name, folder, declared);
		if (problem != null) return problem;
		synchronized (LOCK) {
			write(read().assoc(Strings.create(name), Strings.create(folder.toRealPath().toString())));
		}
		return null;
	}

	/** As {@link #save}, for a project not chosen before: a name already in use, {@value ClaudeCode#PROJECT} included, is refused. */
	public String add(String name, Path folder, Set<String> declared) throws IOException {
		synchronized (LOCK) {
			if (name.equals(ClaudeCode.PROJECT) || saved().containsKey(name)) {
				return "That name is already in use. Choose another, or use Change… beside it.";
			}
			return save(name, folder, declared);
		}
	}

	/** Forgets the project's folder; never deletes anything in it. */
	public void remove(String name) throws IOException {
		synchronized (LOCK) {
			write(read().dissoc(Strings.create(name)));
		}
	}

	/** {@code path} with links followed as far as it exists, so a store not yet written still compares true. */
	private static Path real(Path path) {
		Path absolute = path.toAbsolutePath().normalize();
		try {
			return absolute.toRealPath();
		} catch (IOException e) {
			Path parent = absolute.getParent();
			return (parent == null) ? absolute : real(parent).resolve(absolute.getFileName());
		}
	}

	private void write(AMap<AString, ACell> folders) throws IOException {
		Files.createDirectories(home);
		Path temporary = Files.createTempFile(home, "claude-code-folders-", ".tmp");
		try {
			Files.writeString(temporary, JSON.toStringPretty(folders) + "\n");
			Files.move(temporary, home.resolve(FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		} finally {
			Files.deleteIfExists(temporary);
		}
	}

	/** The file as written: a name to a folder each, anything else refused whole. */
	private AMap<AString, ACell> read() throws IOException {
		Path file = home.resolve(FILE);
		if (Files.notExists(file)) return Maps.empty();
		AMap<AString, ACell> folders;
		try {
			folders = RT.ensureMap(JSON.parseJSON5(Files.readString(file)));
		} catch (RuntimeException e) {
			throw new IOException(FILE + " is not valid JSON.", e);
		}
		if (folders == null) throw new IOException(FILE + " must contain an object.");
		for (var entry : folders.entrySet()) {
			boolean named = FileRoots.nameProblem(entry.getKey().toString()) == null;
			if (!named || !(entry.getValue() instanceof AString)) throw new IOException("Invalid folder: " + entry.getKey());
		}
		return folders;
	}
}
