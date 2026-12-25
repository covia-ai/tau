package tau.peers;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import convex.core.data.ACell;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.node.NodeConfig;
import covia.grid.Job;
import tau.EmbeddedVenue;

/** An explicit desktop request to the local operator, pinned to one Home and one peer key. */
public record PeerConnection(EmbeddedVenue home, String did) {
	static final int TIMEOUT_SECONDS = 15;
	/** Endings that name a computer on the local network, by standard or by habit. */
	private static final Pattern LOCAL_NAME = Pattern.compile("(?i).*\\.(local|localdomain|localhost|internal|intranet|home\\.arpa|home|lan|corp|private)");
	/** Shared (carrier and overlay networks), benchmarking, multicast and reserved, beyond the private ranges Convex knows. */
	private static final Pattern SPECIAL_NUMBER = Pattern.compile("100\\.(6[4-9]|[7-9]\\d|1[01]\\d|12[0-7])\\..*|198\\.1[89]\\..*|(22[4-9]|2[3-9]\\d|[3-9]\\d\\d)\\..*|(?i:\\[ff.*)");
	/** Covia redials the peer until its node stops, whatever becomes of the request, and at the address its newest record gives. */
	public static final String KEEPS_TRYING = "Your Home keeps reconnecting to this peer until Tau closes, and may switch to an address the peer advertises.";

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

	/**
	 * Whether an address somebody else gave could be a public one: a dotted name
	 * or a plain IP address, and none that Convex knows to be local. Java reads a
	 * bare number as an address too, and a name may end in a dot. Never looks a
	 * name up, so a public name for a local address passes.
	 */
	static boolean couldBePublic(String address) {
		String host = URI.create(address).getHost();
		if (host.startsWith("[")) {
			try {
				// A literal, so nothing is looked up. An IPv4 address written as IPv6 is judged as the IPv4 one it is.
				if (InetAddress.getByName(host) instanceof Inet4Address mapped) host = mapped.getHostAddress();
			} catch (UnknownHostException invalid) {
				return false;
			}
		}
		if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
		boolean name = host.matches(".*\\.[a-zA-Z][^.]*") && !LOCAL_NAME.matcher(host).matches();
		boolean number = host.startsWith("[") || host.matches("(0|[1-9]\\d{0,2})(\\.(0|[1-9]\\d{0,2})){3}");
		return (name || (number && !SPECIAL_NUMBER.matcher(host).matches())) && NodeConfig.validatePublicURL("tcp://" + host + ":1", false) == null;
	}

	/** The adapter does the challenge. The map still takes connection state from its live reads. */
	public CompletableFuture<Void> connect(String address) {
		String target = endpoint(address);
		if (target == null) return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid TCP address"));
		return CompletableFuture.completedFuture(home)
			.thenComposeAsync(venue -> venue.operator().invoke("v/ops/p2p/connect", Maps.of("did", did, "address", target)))
			.thenCompose(PeerConnection::result)
			.thenAccept(result -> {
				if (!Strings.create(did).equals(RT.getIn(result, "did")) || !CVMBool.TRUE.equals(RT.getIn(result, "connected"))) {
					throw new IllegalStateException("No confirmed connection to the selected node");
				}
			});
	}

	/** The job's result, or its cancellation when that takes too long, so that no unanswered job is left behind. */
	private static CompletableFuture<ACell> result(Job job) {
		return job.future().copy().orTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS).whenComplete((result, error) -> {
			if (error instanceof TimeoutException) job.cancel();
		});
	}
}
