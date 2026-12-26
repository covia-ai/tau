package tau.vault;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

/** Stand-in disks for {@link SafeFile}, each failing where its name says. */
final class Disks {

	private Disks() {
	}

	/** Writes half the bytes, then fails, as a full disk or a dying process would. */
	static final SafeFile.Disk FAILS_HALFWAY = new SafeFile.Disk() {
		@Override
		public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
			ByteBuffer half = bytes.duplicate();
			half.limit(bytes.position() + bytes.remaining() / 2);
			while (half.hasRemaining()) channel.write(half);
			throw new IOException("the disk failed partway");
		}

		@Override
		public void move(Path from, Path to, CopyOption... options) throws IOException {
			SafeFile.REAL.move(from, to, options);
		}
	};

	/** Writes everything, then fails to move the new copy into place. */
	static final SafeFile.Disk MOVE_FAILS = new SafeFile.Disk() {
		@Override
		public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
			SafeFile.REAL.write(channel, bytes);
		}

		@Override
		public void move(Path from, Path to, CopyOption... options) throws IOException {
			throw new IOException("the move failed");
		}
	};

	/** A filesystem that cannot rename atomically, so a save takes its slower path. */
	static final SafeFile.Disk NO_ATOMIC_MOVE = noAtomicMove(false);

	/** As {@link #NO_ATOMIC_MOVE}, and moving the new copy into place fails too. */
	static final SafeFile.Disk NO_ATOMIC_MOVE_AND_THE_NEW_COPY_FAILS = noAtomicMove(true);

	/** The computer stops: not an exception a save could tidy up after, so the files stay as they were at that moment. */
	@SuppressWarnings("serial")
	static final class PowerCut extends Error {
	}

	/** A disk on which the power goes at the {@code step}th moment, counted from 0: before, half way through and after a write, and before and after each move. */
	static final class Failing implements SafeFile.Disk {
		private final boolean atomicMoves;
		private int left;

		Failing(int step, boolean atomicMoves) {
			this.left = step;
			this.atomicMoves = atomicMoves;
		}

		private void moment() {
			if (left-- == 0) throw new PowerCut();
		}

		@Override
		public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
			moment();
			ByteBuffer half = bytes.duplicate();
			half.limit(bytes.position() + bytes.remaining() / 2);
			while (half.hasRemaining()) channel.write(half);
			moment();
			bytes.position(half.position());
			SafeFile.REAL.write(channel, bytes);
			moment();
		}

		@Override
		public void move(Path from, Path to, CopyOption... options) throws IOException {
			if (!atomicMoves && Arrays.asList(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
				throw new AtomicMoveNotSupportedException(from.toString(), to.toString(), "not on this filesystem");
			}
			moment();
			SafeFile.REAL.move(from, to, options);
			moment();
		}
	}

	private static SafeFile.Disk noAtomicMove(boolean newCopyFails) {
		return new SafeFile.Disk() {
			@Override
			public void write(FileChannel channel, ByteBuffer bytes) throws IOException {
				SafeFile.REAL.write(channel, bytes);
			}

			@Override
			public void move(Path from, Path to, CopyOption... options) throws IOException {
				if (Arrays.asList(options).contains(StandardCopyOption.ATOMIC_MOVE)) {
					throw new AtomicMoveNotSupportedException(from.toString(), to.toString(), "not on this filesystem");
				}
				if (newCopyFails && from.getFileName().toString().endsWith(SafeFile.TEMP)) throw new IOException("the move failed");
				SafeFile.REAL.move(from, to, options);
			}
		};
	}
}
