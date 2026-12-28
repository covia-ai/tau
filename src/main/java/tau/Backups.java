package tau;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Snapshots of the data store (docs/SECURITY.md, "Backups"): taken before a
 * new build first opens the store, which is when a schema upgrade runs, and
 * when the owner asks (Back up now). Each is
 * a folder under {@code backups/} holding the encrypted store and what opening
 * it needs, and the last {@value #KEEP} are kept. The plaintext passphrase and
 * the token files are never copied.
 */
public final class Backups {

	private static final Logger log = LoggerFactory.getLogger(Backups.class);

	/**
	 * How many snapshots are kept; older ones go when a new one is made. The
	 * latest from before the stored format changed is kept beside them, however
	 * many builds come after it: it is the only way back to an older build.
	 */
	public static final int KEEP = 5;

	/** What a snapshot copies from the data folder, besides the store, when present. */
	static final List<String> FILES = List.of("identity.enc", "vault.salt", "config.json", "prefs.properties",
		"file-roots.json", "trusted-sites.json", ClaudeCodeFolders.FILE, Identity.FILE_NAME);

	/** What a snapshot never copies: plaintext secrets and transient key staging. */
	public static final Set<String> NEVER = Set.of("unlock.passphrase", "tool-token.json", "operator-token.json",
		"keys.enc");

	/**
	 * The file naming the build that last opened the store; on its second line
	 * the format it left; and on a third, while an upgrade has yet to succeed,
	 * the snapshot made for it.
	 */
	static final String LAST_BUILD = "last-build";

	/** In a snapshot, says that the build it was made for changed the stored format. */
	static final String FORMAT_CHANGE = "before-format-change";

	/**
	 * Starts the third line of {@link #LAST_BUILD} once the owner has gone on
	 * without a backup: a launch may have changed the store since, so a copy
	 * made after that is no way back.
	 */
	private static final String WENT_ON = "?";

	/** How much of a file {@link #copyMapped} maps at a time. */
	static final long CHUNK = 64L << 20;

	/** Marks a snapshot that a delete could not finish, in the folder itself for whoever would restore it. */
	static final String PARTLY_DELETED = "PARTLY-DELETED.txt";

	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

	private Backups() {
	}

	/** Where snapshots go: {@code backups/} in the data folder. */
	public static Path dir(Path home) {
		return home.resolve("backups");
	}

	/**
	 * Snapshots {@code store} and the files beside it in {@code home} into a
	 * new folder named for now and {@code reason}, then keeps the last
	 * {@value #KEEP}. A store open meanwhile should be flushed first; one
	 * restored from a running copy is repaired at the next start, as after an
	 * unclean close. One that can't be finished is removed, and none is pruned
	 * for it.
	 *
	 * @return the snapshot's folder
	 */
	public static Path snapshot(Path home, Path store, String reason) throws IOException {
		Path made = copyAll(home, store, reason);
		prune(home);
		return made;
	}

	/**
	 * The snapshot before a new build opens the store.
	 * One is made for the whole upgrade: a launch that fails may already have
	 * changed the store, so the next try keeps the first copy and makes no other.
	 * None is pruned until the build has {@link #opened opened} the store.
	 *
	 * @return the snapshot made now, or null when an earlier try made it
	 */
	static Path snapshotForUpgrade(Path home, Path store, String reason) throws IOException {
		String line = lastBuild(home, 2);
		String wentOn = line.startsWith(WENT_ON) ? WENT_ON : "";
		if (named(home, line.substring(wentOn.length())) != null) return null;
		Path made = copyAll(home, store, reason);
		try {
			record(home, lastBuild(home, 0), lastBuild(home, 1), wentOn + made.getFileName());
		} catch (IOException e) {
			remove(made); // the next try would take it for one of an unchanged store
			throw e;
		}
		return made;
	}

	/** Removes the snapshot {@code made} for an upgrade that is none: the store was from a newer build, and refused unchanged. */
	static void notAnUpgrade(Path home, Path made) {
		remove(made);
		try {
			record(home, lastBuild(home, 0), lastBuild(home, 1), lastBuild(home, 2).startsWith(WENT_ON) ? WENT_ON : "");
		} catch (IOException e) {
			log.warn("Could not record that the store was refused: {}", e.toString());
		}
	}

	/** Records that the owner chose an upgrade with no backup. */
	static void wentOnWithout(Path home) {
		try {
			record(home, lastBuild(home, 0), lastBuild(home, 1), WENT_ON);
		} catch (IOException e) {
			log.warn("Could not record the upgrade without a backup: {}", e.toString());
		}
	}

	private static Path copyAll(Path home, Path store, String reason) throws IOException {
		String name = LocalDateTime.now().format(STAMP) + "-" + reason.replaceAll("[^A-Za-z0-9.-]+", "-");
		Path to = dir(home).resolve(name);
		for (int i = 2; Files.exists(to); i++) to = dir(home).resolve(name + "-" + i);
		try {
			Files.createDirectories(to);
			ownerOnly(dir(home), "rwx------");
			ownerOnly(to, "rwx------");
			if (store != null && Files.isRegularFile(store)) copy(store, to.resolve(store.getFileName()));
			for (String f : FILES) {
				Path from = home.resolve(f);
				if (Files.isRegularFile(from)) copy(from, to.resolve(f));
			}
		} catch (IOException | RuntimeException e) {
			if (Files.exists(to)) remove(to); // a part of a copy would pass for a backup
			throw e;
		}
		log.info("Backed up the data store to {}", to);
		return to;
	}

	/** Copies {@code from} to {@code to}, readable by the owner alone whatever the original's mode. */
	private static void copy(Path from, Path to) throws IOException {
		if (WindowsProcess.isWindows()) copyMapped(from, to);
		else Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
		ownerOnly(to, "rw-------");
		sync(to);
	}

	/**
	 * Copies through mapped memory. An open store is locked whole, and Windows
	 * refuses any other read of a locked file; its locks don't cover mappings.
	 */
	static void copyMapped(Path from, Path to) throws IOException {
		try (FileChannel in = FileChannel.open(from, StandardOpenOption.READ);
				FileChannel out = FileChannel.open(to, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
					StandardOpenOption.WRITE)) {
			long size = in.size();
			for (long at = 0; at < size; at += CHUNK) {
				try (Arena arena = Arena.ofConfined()) { // unmapped at once: a mapped file can't be replaced
					ByteBuffer part = in.map(FileChannel.MapMode.READ_ONLY, at, Math.min(CHUNK, size - at), arena).asByteBuffer();
					while (part.hasRemaining()) out.write(part);
				}
			}
		}
	}

	/** The old copy may be all there is once the store is upgraded, so it is on disk before that. */
	private static void sync(Path file) throws IOException {
		try (FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
			channel.force(true);
		}
	}

	/** Sets owner-only permissions where the filesystem has POSIX ones; elsewhere the user's own ACL applies. */
	private static void ownerOnly(Path p, String perms) throws IOException {
		try {
			Files.setPosixFilePermissions(p, java.nio.file.attribute.PosixFilePermissions.fromString(perms));
		} catch (UnsupportedOperationException notPosix) {
			// Windows/NTFS: no POSIX permissions; the folder inherits the user's ACL.
		}
	}

	/** The snapshots there are, newest first. */
	public static List<Path> list(Path home) {
		List<Path> out = new ArrayList<>();
		Path d = dir(home);
		if (!Files.isDirectory(d)) return out;
		try (DirectoryStream<Path> s = Files.newDirectoryStream(d, Files::isDirectory)) {
			for (Path p : s) out.add(p);
		} catch (IOException e) {
			log.warn("Could not list backups: {}", e.toString());
		}
		out.sort(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed());
		return out;
	}

	/** How many snapshots could be restored: {@link #list} without those a delete left in part. */
	public static int whole(Path home) {
		return (int) list(home).stream().filter(p -> !partlyDeleted(p)).count();
	}

	private static boolean partlyDeleted(Path snapshot) {
		return Files.exists(snapshot.resolve(PARTLY_DELETED));
	}

	/** The whole snapshot called {@code name}, or null; looked up, since what a file holds may be no path at all. */
	private static Path named(Path home, String name) {
		for (Path p : list(home)) if (p.getFileName().toString().equals(name) && !partlyDeleted(p)) return p;
		return null;
	}

	/**
	 * Deletes every snapshot, as the owner may want after recovery sets a new
	 * passphrase: each snapshot's identity.enc still opens with the
	 * passphrase it was taken with. One that could not be deleted whole is
	 * still in {@link #list}, for the caller to say so.
	 *
	 * @return how many were deleted
	 */
	public static int deleteAll(Path home) {
		return deleteAll(home, Files::deleteIfExists);
	}

	/** Deletes one file or empty folder: {@link Files#deleteIfExists}, or a test's stand-in that fails. */
	@FunctionalInterface
	interface Delete {
		void delete(Path p) throws IOException;
	}

	static int deleteAll(Path home, Delete delete) {
		int n = 0;
		for (Path p : list(home)) if (remove(p, delete)) n++;
		log.info("Deleted {} backup(s)", n);
		return n;
	}

	/** Keeps the newest {@value #KEEP} snapshots, and the newest from before a format change. */
	static void prune(Path home) {
		List<Path> all = new ArrayList<>(list(home));
		// What an earlier delete could not finish is tried again, and never keeps a whole one out.
		List<Path> partly = all.stream().filter(Backups::partlyDeleted).toList();
		for (Path p : partly) remove(p);
		all.removeAll(partly);
		all.stream().filter(p -> Files.exists(p.resolve(FORMAT_CHANGE))).findFirst().ifPresent(all::remove);
		for (Path old : all.subList(Math.min(KEEP, all.size()), all.size())) remove(old);
	}

	private static boolean remove(Path snapshot) {
		return remove(snapshot, Files::deleteIfExists);
	}

	/** Removes one snapshot folder, as much of it as can be; false when anything is left. */
	private static boolean remove(Path snapshot, Delete delete) {
		boolean gone = true;
		try (var walk = Files.walk(snapshot)) {
			for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
				try {
					delete.delete(p);
				} catch (IOException e) {
					if (gone) log.warn("Could not remove the backup {}: {}", snapshot.getFileName(), e.toString());
					gone = false; // the rest of it still goes
				}
			}
		} catch (IOException | UncheckedIOException e) {
			log.warn("Could not remove the backup {}: {}", snapshot.getFileName(), e.toString());
			return false;
		}
		if (!gone) {
			try {
				Files.writeString(snapshot.resolve(PARTLY_DELETED), "Part of this backup has been deleted. It can't be restored.\n");
			} catch (IOException e) {
				log.warn("Could not mark the backup {} as partly deleted: {}", snapshot.getFileName(), e.toString());
			}
		}
		return gone;
	}

	/** What the owner says to an upgrade that can't be backed up. */
	enum Answer { TRY_AGAIN, GO_ON, QUIT }

	/** One try at the backup. */
	interface Attempt {
		void run() throws IOException;
	}

	/**
	 * Makes the backup an upgrade needs, asking the owner each time it fails: an
	 * upgraded store can't go back to an older build, so going on without a copy
	 * is theirs to choose.
	 *
	 * @param ask given why it failed
	 * @return whether to go on with the upgrade
	 */
	static boolean beforeUpgrade(Attempt backup, Function<Exception, Answer> ask) {
		while (true) {
			try {
				backup.run();
				return true;
			} catch (IOException | RuntimeException e) {
				log.warn("Could not back up the store before upgrading: {}", e.toString());
				switch (ask.apply(e)) {
					case TRY_AGAIN -> { }
					case GO_ON -> {
						log.warn("Upgrading without a backup, as the owner chose");
						return true;
					}
					case QUIT -> {
						return false;
					}
				}
			}
		}
	}

	/**
	 * Whether build {@code version} has not opened the store in {@code home}
	 * before: the moment for a snapshot, before any schema upgrade it brings.
	 * A first run, with no store yet, needs none.
	 */
	public static boolean upgradeDue(Path home, Path store, String version) {
		if (store == null || !Files.isRegularFile(store)) return false;
		try {
			return !version.equals(lastBuild(home, 0));
		} catch (IOException e) {
			return true;
		}
	}

	/** A line of {@link #LAST_BUILD}, empty where it has none, as in the one line an older build writes. */
	private static String lastBuild(Path home, int line) throws IOException {
		Path f = home.resolve(LAST_BUILD);
		if (!Files.isRegularFile(f)) return "";
		List<String> lines = Files.readAllLines(f, StandardCharsets.ISO_8859_1); // which takes a damaged file too
		return (line < lines.size()) ? lines.get(line).strip() : "";
	}

	/** Written whole or not at all, since a full disk is when it matters. */
	private static void record(Path home, String version, String format, String snapshot) throws IOException {
		Path next = home.resolve(LAST_BUILD + ".tmp");
		Files.writeString(next, version + "\n" + format + "\n" + snapshot + "\n");
		sync(next);
		Files.move(next, home.resolve(LAST_BUILD), StandardCopyOption.ATOMIC_MOVE);
	}

	/**
	 * Records that build {@code version} has opened the store, leaving it in
	 * {@code format}. The upgrade is over: its snapshot is marked if the format
	 * changed, which no earlier step can know, and older snapshots can go.
	 */
	public static void opened(Path home, String version, String format) {
		try {
			Path made = named(home, lastBuild(home, 2)); // none by a name that starts with WENT_ON
			if (made != null && !format.equals(lastBuild(home, 1)) && Files.notExists(made.resolve(FORMAT_CHANGE))) {
				Files.createFile(made.resolve(FORMAT_CHANGE));
			}
			record(home, version, format, "");
			prune(home);
		} catch (IOException e) {
			log.warn("Could not record the build that opened the store: {}", e.toString());
		}
	}
}
