package tau.peers;

import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import convex.core.data.ACell;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import covia.adapter.AAdapter;
import covia.adapter.P2PAdapter;
import covia.grid.Job;
import tau.EmbeddedVenue;

/** An explicit desktop request to the local operator, pinned to one Home and one peer key. */
public record PeerConnection(EmbeddedVenue home, String did) {
	public static final String OP_CONNECT = "v/ops/p2p/connect";
	static final int TIMEOUT_SECONDS = 15;

	public PeerConnection {
		if (home == null || !PeerDirectory.validKey(did)) throw new IllegalArgumentException("Invalid peer");
	}

	/** Display and dial the same unambiguous TCP target. No credentials, paths or DNS lookup here. */
	public static String tcp(String text) {
		String target = endpoint(text);
		String plain = target == null ? null : target.substring("tcp://".length());
		return target != null && target.length() <= 320 && !text.contains("%") && (text.equals(plain) || text.equals(target))
			? target : null;
	}

	/** The host and port Covia dials for {@code text}, by its own rules for a starting point, which ignore the rest. */
	static String endpoint(String text) {
		if (text == null) return null;
		try {
			URI uri = URI.create(text.contains("://") ? text : "tcp://" + text);
			if (!"tcp".equals(uri.getScheme()) || uri.getHost() == null || uri.getPort() < 1 || uri.getPort() > 65535) return null;
			return "tcp://" + uri.getHost() + ":" + uri.getPort();
		} catch (IllegalArgumentException invalid) {
			return null;
		}
	}

	/** The adapter does the challenge. The map still takes connection state from its live reads. */
	public CompletableFuture<Void> connect(String address) {
		String target = endpoint(address);
		if (target == null) return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid TCP address"));
		return CompletableFuture.completedFuture(home)
			.thenComposeAsync(venue -> venue.operator().invoke(OP_CONNECT, Maps.of("did", did, "address", target)), AAdapter.VIRTUAL_EXECUTOR)
			.thenCompose(this::result)
			.thenAccept(result -> {
				if (!Strings.create(did).equals(RT.getIn(result, "did")) || !CVMBool.TRUE.equals(RT.getIn(result, "connected"))) {
					throw new IllegalStateException("No confirmed connection to the selected node");
				}
			});
	}

	/**
	 * The job's result. One that takes too long is cancelled, and Covia then stops
	 * dialling this address for it. Covia may still dial it as a starting point,
	 * for another connect that finished or is waiting, or from the peer's own record.
	 * A peer Home has reached by then has proved its key and is only slow to share
	 * its records, so its job goes on: Covia keeps the address if that succeeds,
	 * and otherwise treats it as cancelled. One that has only connected to this Home says
	 * nothing of the address, so its job is cancelled too.
	 */
	private CompletableFuture<ACell> result(Job job) {
		return settled(job.future(), TIMEOUT_SECONDS * 1000L, this::reached, job::cancel)
			.thenApply(result -> result != null ? result : Maps.of("did", did, "connected", true));
	}

	/** {@code job}'s result, or null for one left to run because {@code reached} says so once {@code millis} pass. */
	static CompletableFuture<ACell> settled(CompletableFuture<ACell> job, long millis, Supplier<CompletableFuture<Boolean>> reached, Runnable cancel) {
		return job.copy().orTimeout(millis, TimeUnit.MILLISECONDS).exceptionallyComposeAsync(error -> {
			Throwable cause = error instanceof CompletionException ? error.getCause() : error;
			if (!(cause instanceof TimeoutException)) return CompletableFuture.failedFuture(cause);
			return reached.get().exceptionally(unread -> false).thenCompose(open -> {
				if (open) return CompletableFuture.completedFuture(null);
				cancel.run();
				return CompletableFuture.failedFuture(cause);
			});
		}, AAdapter.VIRTUAL_EXECUTOR);
	}

	/** Whether a connection Home opened to this peer is up now. */
	private CompletableFuture<Boolean> reached() {
		var engine = home.engine();
		var read = P2PSource.operation(P2PSource.Scope.MINE, path -> engine.resolvePathUnchecked(path, engine.venueContext()) != null);
		return engine.jobs().invokeInternal(read, Maps.empty(), engine.venueContext()).orTimeout(5, TimeUnit.SECONDS).thenApply(result -> {
			return outbound(result, did);
		});
	}

	static boolean outbound(ACell read, String did) {
		AVector<ACell> peers = RT.ensureVector(RT.getIn(read, "peers"));
		if (peers != null) for (ACell peer : peers) {
			if (Strings.create(did).equals(RT.getIn(peer, "did"))) {
				return CVMBool.TRUE.equals(RT.getIn(peer, "connected")) && P2PAdapter.OUTBOUND.equals(RT.getIn(peer, "reach"));
			}
		}
		return false;
	}
}
