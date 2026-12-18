package tau.vault;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Saves a vault file so that a crash, a power cut, or a failed write while
 * saving leaves either the old copy or the new one, whole. Several vault files
 * are the only copy of what they hold ({@code identity.enc} above all), so none
 * is ever written in place.
 *
 * <p>A save writes the new bytes to a temporary file beside the target
 * ({@code <name>.tau-saving}, owner-only from the moment it exists), asks the
 * operating system to flush it to the disk, then renames it over the target in
 * one atomic step and flushes the directory where the platform allows. Until
 * that rename the old copy is untouched. Where the filesystem cannot rename
 * atomically, the old copy is first set aside as {@code <name>.tau-previous} and only
 * removed once the new one is in place and flushed.
 *
 * <p>{@link #settle} runs before the vault is read: it removes a temporary
 * file a crash left behind, which is never promoted, since a torn copy cannot
 * be told from a whole one without the key, and it restores a copy set aside,
 * the last one known whole. A temporary file that cannot be removed is only
 * reported: the copy beside it is still the good one, and the next save
 * fails rather than write over it. One lock covers saving and settling, so tidying
 * never removes a file another thread is still writing.
 */
final class SafeFile {

	/** Suffix of the new copy while it is written. */
	static final String TEMP = ".tau-saving";
	/** Suffix of the old copy while a save without atomic renames replaces it. */
	static final String ASIDE = ".tau-previous";

	private static final Logger log = LoggerFactory.getLogger(SafeFile.class);
	private static final Object LOCK = new Object();
	private static final Set<OpenOption> CREATE = Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);

	/** The disk steps a save takes: the real ones, or a test's stand-in that fails partway. */
	interface Disk {
		/** Writes all of {@code bytes} into {@code channel}. */
		void write(FileChannel channel, ByteBuffer bytes) throws IOException;

		/** {@link Files#move}. */
		void move(Path from, Path to, CopyOption... options) throws IOException;
	}

	static final Disk REAL = new Disk() {
		@Override
		public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
			while (bytes.hasRemaining()) channel.write(bytes);
		}

		@Override
		public void move(Path from, Path to, CopyOption... options) throws IOException {
			Files.move(from, to, options);
		}
	};

	private SafeFile() {
	}

	/** Replaces {@code file} with {@code bytes}, owner-only, as the class describes. */
	static void write(Path file, byte[] bytes, Disk disk) throws IOException {
		Path dir = file.toAbsolutePath().getParent();
		Files.createDirectories(dir);
		Path temp = sibling(file, TEMP);
		synchronized (LOCK) {
			settleLocked(file);
			try {
				try (FileChannel channel = create(temp)) {
					disk.write(channel, ByteBuffer.wrap(bytes));
					channel.force(true);
				}
				replace(temp, file, dir, disk);
			} catch (IOException | RuntimeException e) {
				try {
					Files.deleteIfExists(temp);
				} catch (IOException cleanup) {
					e.addSuppressed(cleanup); // the next settle removes it
				}
				throw e;
			}
		}
	}

	/** Puts {@code file} back the way its last finished save left it; see the class. */
	static void settle(Path file) throws IOException {
		synchronized (LOCK) {
			settleLocked(file);
		}
	}

	private static void settleLocked(Path file) throws IOException {
		Path aside = sibling(file, ASIDE);
		if (Files.exists(aside, LinkOption.NOFOLLOW_LINKS)) {
			// A save without atomic renames stopped partway: the copy set aside is the last one known whole.
			log.warn("Restoring {} from the copy kept while it was being saved", file.getFileName());
			Files.move(aside, file, StandardCopyOption.REPLACE_EXISTING);
			syncDirectory(file.toAbsolutePath().getParent());
		}
		Path temp = sibling(file, TEMP);
		try {
			if (Files.deleteIfExists(temp)) log.info("Removed the unfinished copy of {} that an interrupted save left", file.getFileName());
		} catch (IOException e) {
			log.warn("Could not remove {}, which an interrupted save left: {}", temp.getFileName(), e.toString());
		}
	}

	private static void replace(Path temp, Path file, Path dir, Disk disk) throws IOException {
		try {
			disk.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			syncDirectory(dir);
			return;
		} catch (AtomicMoveNotSupportedException e) {
			log.debug("{} cannot be renamed atomically here; keeping the old copy aside while saving", file.getFileName());
		}
		Path aside = sibling(file, ASIDE);
		boolean hadOld = Files.exists(file, LinkOption.NOFOLLOW_LINKS);
		if (hadOld) {
			disk.move(file, aside);
			syncDirectory(dir);
		}
		try {
			disk.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
			try (FileChannel moved = FileChannel.open(file, StandardOpenOption.WRITE)) {
				moved.force(true); // a move that copied has not flushed what it wrote
			}
			syncDirectory(dir);
		} catch (IOException | RuntimeException e) {
			if (hadOld) {
				try {
					disk.move(aside, file, StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException | RuntimeException restore) {
					e.addSuppressed(restore); // the old copy stays aside, and the next settle puts it back
				}
			}
			throw e;
		}
		if (hadOld) Files.deleteIfExists(aside);
	}

	/** The temporary file, created owner-only where the filesystem has POSIX permissions. */
	private static FileChannel create(Path temp) throws IOException {
		if (temp.getFileSystem().supportedFileAttributeViews().contains("posix")) {
			return FileChannel.open(temp, CREATE, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
		}
		return FileChannel.open(temp, CREATE); // Windows: the file inherits the user's ACL
	}

	/** Flushes a rename in {@code dir} to the disk where the platform allows opening a directory. */
	private static void syncDirectory(Path dir) {
		try (FileChannel channel = FileChannel.open(dir, StandardOpenOption.READ)) {
			channel.force(true);
		} catch (IOException | UnsupportedOperationException e) {
			// Windows cannot open a directory as a file; the rename itself has still happened.
		}
	}

	static Path sibling(Path file, String suffix) {
		return file.resolveSibling(file.getFileName() + suffix);
	}
}
