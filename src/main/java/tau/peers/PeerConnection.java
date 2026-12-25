package tau.peers;

import java.net.URI;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import tau.EmbeddedVenue;

/** An explicit desktop request to the local operator, pinned to one Home and one peer key. */
public record PeerConnection(EmbeddedVenue home, String did) {
	public PeerConnection {
		if (home == null || !PeerDirectory.validKey(did)) throw new IllegalArgumentException("Invalid peer");
	}

	/** Display and dial the same unambiguous TCP target. No credentials, paths or DNS lookup here. */
	public static String tcp(String text) {
		if (text == null || text.length() > 320 || text.contains("%")) return null;
		try {
			URI uri = URI.create(text.contains("://") ? text : "tcp://" + text);
			if (!"tcp".equals(uri.getScheme()) || uri.getHost() == null || uri.getPort() < 1 || uri.getPort() > 65535
					|| uri.getUserInfo() != null || !uri.getPath().isEmpty() || uri.getQuery() != null
					|| uri.getFragment() != null) return null;
			return "tcp://" + uri.getHost() + ":" + uri.getPort();
		} catch (IllegalArgumentException invalid) {
			return null;
		}
	}

	/** The adapter does the challenge. The map still takes connection state from its live reads. */
	public CompletableFuture<Void> connect(String address) {
		String target = tcp(address);
		if (target == null) throw new IllegalArgumentException("Invalid TCP address");
		return CompletableFuture.completedFuture(home)
			.thenComposeAsync(venue -> venue.operator().run("v/ops/p2p/connect", Maps.of("did", did, "address", target)))
			.orTimeout(15, TimeUnit.SECONDS)
			.thenAccept(result -> {
				if (!Strings.create(did).equals(RT.getIn(result, "did")) || !CVMBool.TRUE.equals(RT.getIn(result, "connected"))) {
					throw new IllegalStateException("No confirmed connection to the selected node");
				}
			});
	}
}
