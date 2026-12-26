package tau;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.venue.Config;
import tau.vault.Vault;

/**
 * Brings the data folder of an install from before the rename,
 * {@code ~/.brightside}, over to {@code ~/.tau}, once the owner says so
 * ({@code docs/CONFIGURATION.md}, "Moving an older install to {@code ~/.tau}").
 *
 * <p>It copies, and changes nothing in the original but its name, last of all:
 * the copy is made under a name of its own, checked, and only then renamed
 * into place. Stopped at any moment, the original is whole, and either the
 * offer stands or the move is done. What is in the way in {@code ~/.tau}, such
 * as a setup never finished, is set aside and never merged or deleted.</p>
 *
 * <p>Two copies of Tau can be open at once, as after a second click on a slow
 * start. {@link #hold} lets one at a time move the folder or finish setting up
 * a new identity in its place.</p>
 */
public final class OlderFolder {

	private static final Logger log = LoggerFactory.getLogger(OlderFolder.class);

	/** Where a copy is made until it is whole. One a stopped move left is replaced. */
	static final String COPYING = ".tau-copying";
	/** Locked, beside the folders, for a whole move. Never deleted: a new file in its place could admit two. */
	static final String LOCK = ".tau-moving.lock";
	/** What the original is called once its data is in place, with a number when taken. */
	static final String ORIGINAL = ".brightside-before-tau";
	/** What was in the new folder's place, with a number when taken. */
	static final String ASIDE = ".tau-before-move";

	/** The files that may name the old folder by its path. */
	private static final Set<String> NAMES_PATHS = Set.of("config.json", FileRoots.FILE, "prefs.properties");

	private static final String STORE = "venue.etch";

	private static final Set<PosixFilePermission> OWNER_ONLY = PosixFilePermissions.fromString("rwx------");

	private final Path old;
	private final Path now;

	/** @param old the older install's folder; @param now this build's, beside it */
	OlderFolder(Path old, Path now) {
		this.old = old.toAbsolutePath().normalize();
		this.now = now.toAbsolutePath().normalize();
	}

	/** This account's. */
	public static OlderFolder ofThisAccount() {
		return new OlderFolder(AppConfig.HOME.resolveSibling(".brightside"), AppConfig.HOME);
	}

	/** What a move did: where the original is now, and what was set aside from the new folder's place, or null. */
	public record Moved(Path original, Path aside) {
	}

	/** Why a move can't go ahead, said for the owner. Nothing has changed. */
	@SuppressWarnings("serial")
	public static final class NotNow extends IOException {
		NotNow(String message) {
			super(message);
		}
	}

	/**
	 * The originals kept beside {@code home} by a move. Each is the older
	 * install whole: its vault opens with the passphrase it had, which may be
	 * stored there in plaintext too.
	 */
	static List<Path> kept(Path home) {
		List<Path> out = new ArrayList<>();
		Path beside = home.toAbsolutePath().normalize().getParent();
		if (beside == null) return out;
		try (DirectoryStream<Path> found = Files.newDirectoryStream(beside, ORIGINAL + "*")) {
			for (Path p : found) if (Files.isRegularFile(p.resolve(Vault.IDENTITY_FILE))) out.add(p);
		} catch (IOException | DirectoryIteratorException e) {
			log.warn("Could not look for an older install's folder: {}", e.toString());
		}
		return out;
	}

	public Path old() {
		return old;
	}

	public Path now() {
		return now;
	}

	/** Whether there is an older install to bring over, and none of this build's that it would replace. */
	public boolean waiting() {
		return Files.isRegularFile(old.resolve(Vault.IDENTITY_FILE)) && !Vault.exists(now) && !Files.exists(now.resolve(STORE));
	}

	/** The right to put an identity in the new folder, until closed. */
	public interface Hold extends AutoCloseable {
		@Override
		void close() throws IOException;
	}

	/**
	 * Holds off any other Tau that would bring the folder over, or set up a new
	 * identity in its place. Without an older folder there is nothing to hold.
	 *
	 * @throws NotNow when another Tau holds it
	 */
	public Hold hold() throws IOException {
		if (!Files.isDirectory(old)) return () -> {
		};
		FileChannel channel = FileChannel.open(now.resolveSibling(LOCK), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
		try {
			if (channel.tryLock() != null) return channel::close; // which releases the lock
		} catch (OverlappingFileLockException e) {
			// held in this very process
		} catch (IOException | RuntimeException e) {
			channel.close();
			throw e;
		}
		channel.close();
		throw new NotNow("Another " + Tau.APP_NAME + " is already bringing this data over, or is being set up. Let it finish, then try again.");
	}

	/** What the folder holds, in bytes. */
	public long bytes() throws IOException {
		return contents(old).values().stream().mapToLong(Entry::bytes).sum();
	}

	/**
	 * Brings the folder over. Blocks for as long as the copy takes.
	 *
	 * @throws NotNow      when the owner can put right what is in the way
	 * @throws IOException when it failed; the original is as it was
	 */
	public Moved move() throws IOException {
		try (Hold hold = hold()) {
			if (!waiting()) throw new NotNow("Another " + Tau.APP_NAME + " has just set up " + now + ".");
			return moveHeld();
		}
	}

	private Moved moveHeld() throws IOException {
		Path store = store();
		closed(store);
		Map<Path, Entry> before = contents(old);
		long bytes = before.values().stream().mapToLong(Entry::bytes).sum();
		Path parent = now.getParent();
		Path copy = parent.resolve(COPYING);
		try {
			delete(copy);
		} catch (IOException e) {
			copy = free(parent, COPYING); // something holds a file in the one left behind
		}
		long room = Files.getFileStore(parent).getUsableSpace();
		if (room < bytes + bytes / 20) {
			throw new NotNow("There isn't enough free disk space: the copy needs " + Sizes.of(bytes)
				+ " and " + Sizes.of(room) + " is free.");
		}
		Path aside = null;
		try {
			copy(copy);
			closed(store);
			if (!contents(old).equals(before)) {
				throw new NotNow("Something changed the old folder while it was being copied. Make sure the old build has quit.");
			}
			if (!sizes(contents(copy)).equals(sizes(before))) throw new IOException("the copy is not complete");
			for (String name : NAMES_PATHS) renamePaths(copy.resolve(name));
			if (Files.exists(now, LinkOption.NOFOLLOW_LINKS)) aside = Files.move(now, free(parent, ASIDE));
			try {
				Files.move(copy, now);
			} catch (IOException e) {
				if (aside != null) Files.move(aside, now);
				throw e;
			}
		} catch (IOException | RuntimeException e) {
			try {
				delete(copy);
			} catch (IOException left) {
				e.addSuppressed(left); // replaced by the next try
			}
			throw e;
		}
		Path original = old;
		try {
			original = Files.move(old, free(old.getParent(), ORIGINAL));
		} catch (IOException e) {
			// The data is in place; the original only keeps its old name.
		}
		return new Moved(original, aside);
	}

	/** The store the old configuration names, which must be in the folder: one elsewhere would be shared, not copied. */
	private Path store() throws IOException {
		Path config = old.resolve("config.json");
		String named = null;
		if (Files.isRegularFile(config)) {
			ACell parsed;
			try {
				parsed = JSON.parseJSON5(Files.readString(config));
			} catch (RuntimeException e) {
				throw new NotNow("The old config.json can't be read, so Tau can't tell where its data is.");
			}
			ACell store = RT.getIn(parsed, "venue", Config.STORE);
			if (store != null) named = store.toString();
		}
		if (named == null) return old.resolve(STORE);
		if (named.startsWith("~/") || named.startsWith("~\\")) named = System.getProperty("user.home") + named.substring(1);
		Path store = Path.of(named).toAbsolutePath().normalize();
		if (!store.startsWith(old)) {
			throw new NotNow("The old config.json keeps its data store outside the folder, at " + named + ". It has to be moved by hand.");
		}
		return store;
	}

	private static void closed(Path store) throws NotNow {
		if (!Takeover.waitUntilReleased(store, 0)) {
			throw new NotNow("The old build is still running. Quit it completely, from its tray icon, and try again.");
		}
	}

	/** One file, link or folder, as far as a copy of it can go stale or be short: a folder and a link have no size. */
	private record Entry(long bytes, long modified) {
	}

	private static Map<Path, Long> sizes(Map<Path, Entry> contents) {
		Map<Path, Long> out = new TreeMap<>();
		contents.forEach((path, entry) -> out.put(path, entry.bytes()));
		return out;
	}

	private static Map<Path, Entry> contents(Path folder) throws IOException {
		Path root = folder.toRealPath();
		Map<Path, Entry> out = new TreeMap<>();
		Files.walkFileTree(root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
				out.put(root.relativize(dir), new Entry(0, 0));
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes a) {
				out.put(root.relativize(file), new Entry(a.isRegularFile() ? a.size() : 0, a.lastModifiedTime().toMillis()));
				return FileVisitResult.CONTINUE;
			}
		});
		return out;
	}

	/** Copies the folder to {@code to}, with permissions and times, and a link as a link. */
	private void copy(Path to) throws IOException {
		Path root = old.toRealPath();
		Files.walkFileTree(root, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
				Path made = Files.createDirectory(to.resolve(root.relativize(dir)));
				if (posix(made)) Files.setPosixFilePermissions(made, OWNER_ONLY); // while the copy is made
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
				if (a.isOther()) throw new IOException("Can't copy " + file + ": it is not a file, a folder, or a link");
				Files.copy(file, to.resolve(root.relativize(file)), StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
				if (e != null) throw e;
				Path made = to.resolve(root.relativize(dir));
				permissions(dir, made); // last, since a read-only folder takes no files
				Files.setLastModifiedTime(made, Files.getLastModifiedTime(dir));
				return FileVisitResult.CONTINUE;
			}
		});
	}

	/** Where there are POSIX permissions; elsewhere the account's own folder rules apply. */
	private static void permissions(Path from, Path to) throws IOException {
		if (posix(to)) Files.setPosixFilePermissions(to, Files.getPosixFilePermissions(from));
	}

	private static boolean posix(Path p) {
		return Files.getFileAttributeView(p, PosixFileAttributeView.class) != null;
	}

	/**
	 * Lets a file or folder of the copy be changed or deleted. It has the
	 * original's attributes, and Git, for one, makes its files read-only, which
	 * on Windows stops a delete, as a read-only folder does elsewhere.
	 */
	private static void writable(Path p) throws IOException {
		DosFileAttributeView dos = Files.getFileAttributeView(p, DosFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
		if (posix(p)) {
			if (Files.isSymbolicLink(p)) return;
			Set<PosixFilePermission> with = new HashSet<>(Files.getPosixFilePermissions(p));
			boolean changed = with.addAll(Files.isDirectory(p) ? OWNER_ONLY : Set.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
			if (changed) Files.setPosixFilePermissions(p, with);
		} else if (dos != null) {
			dos.setReadOnly(false);
		}
	}

	/** Points the paths into the old folder that {@code file}, a copy, names at the new one. */
	private void renamePaths(Path file) throws IOException {
		if (!Files.isRegularFile(file)) return;
		String text = Files.readString(file);
		String renamed = renamePaths(text, old, now);
		if (renamed.equals(text)) return;
		writable(file);
		Files.writeString(file, renamed);
	}

	static String renamePaths(String text, Path old, Path now) {
		String parent = old.getParent().toString();
		String escaped = parent.replace("\\", "\\\\"); // as JSON writes it, and a properties file, which escapes the colon too
		Set<String> parents = new LinkedHashSet<>(java.util.List.of("~", parent, parent.replace('\\', '/'), escaped, escaped.replace(":", "\\:")));
		String any = parents.stream().map(Pattern::quote).collect(Collectors.joining("|"));
		return Pattern.compile("((?:" + any + ")[/\\\\]{1,2})" + Pattern.quote(old.getFileName().toString()) + "(?![\\w.-])")
			.matcher(text).replaceAll("$1" + java.util.regex.Matcher.quoteReplacement(now.getFileName().toString()));
	}

	private static Path free(Path parent, String name) {
		Path p = parent.resolve(name);
		for (int i = 2; Files.exists(p, LinkOption.NOFOLLOW_LINKS); i++) p = parent.resolve(name + "-" + i);
		return p;
	}

	/** Deletes a copy this class made, following no link out of it. */
	private static void delete(Path copy) throws IOException {
		if (!Files.exists(copy, LinkOption.NOFOLLOW_LINKS)) return;
		Files.walkFileTree(copy, new SimpleFileVisitor<>() {
			@Override
			public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) throws IOException {
				writable(dir);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
				writable(file);
				Files.delete(file);
				return FileVisitResult.CONTINUE;
			}

			@Override
			public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
				if (e != null) throw e;
				Files.delete(dir);
				return FileVisitResult.CONTINUE;
			}
		});
	}
}
