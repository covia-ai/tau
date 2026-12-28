package tau;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.auth.did.DID;
import convex.auth.jwt.JWT;
import convex.core.crypto.AKeyPair;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.Blob;
import convex.core.data.Maps;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * Detects an already-running Tau instance and takes over from it cleanly.
 *
 * <p>Two Tau processes can't share the venue's Etch store — the second
 * fails on the store lock. Rather than fail, a new instance asks the running one
 * to shut down over the venue's own HTTP surface (the {@code v/ops/brightside/shutdown}
 * operation), waits for it to release the store, and then starts its own venue.
 *
 * <p><b>Detection.</b> Whether anything is running is asked of the loopback
 * port itself: a connection accepted means <em>something</em> holds it; only a
 * refused or timed-out connection means nothing does. Waiting for an HTTP answer
 * would miss instances: Tau's venue is private, so {@code /api/v1/status}
 * answers {@code 401} to a stranger, and the first HTTP request a process makes
 * can take it seconds on a busy computer before anything is sent. What is
 * running — a Tau, which store it holds, which process — is learnt with
 * {@link #identify} once the key is in hand, from {@code v/ops/brightside/info}.
 *
 * <p><b>Auth.</b> Shutdown is venue-operator only. The newcomer unlocks the same
 * encrypted identity seed, then mints a short-lived <em>venue-signed</em> token
 * (issuer and subject = the running venue's DID) — the venue trusts JWTs it
 * signed itself, and authenticates the bearer as its own DID, i.e. the operator.
 * The DID is the one the venue reports when it talks to strangers, otherwise the
 * {@code did:key} of the seed's public key — the same derivation the venue uses
 * for its own identity on loopback. The seed is never read from a plaintext key
 * file, and a seed that does not match the running venue is refused by it.
 *
 * <p><b>Release.</b> The venue closes its HTTP listener <em>before</em> it
 * flushes and closes the store, so the port going quiet does not mean the store
 * is free. The newcomer therefore also waits for the instance's process to exit
 * ({@link #waitUntilExited}) and for the store file's lock to be released
 * ({@link #waitUntilReleased}) before launching its own venue.
 */
public final class Takeover {

	private static final Logger log = LoggerFactory.getLogger(Takeover.class);
	private static final InetAddress LOOPBACK = InetAddress.ofLiteral("127.0.0.1");
	private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(2);
	/** The longest an operator call may take, and what its sign-in ({@link #token}) is made to last. */
	static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
	/** The most of an answer read from the port: a venue's own answers are a few hundred bytes. */
	private static final int MAX_ANSWER = 1 << 20;
	private static final String DID_KEY = "did:key:";
	// Use the retained addresses so a new build can take over from an existing process.
	private static final String OP_INFO = "v/ops/brightside/info";
	private static final String OP_SHUTDOWN = "v/ops/brightside/shutdown";

	/**
	 * One client for every request: a client per request is a thread per request.
	 * Made when something is running to be asked, since making it takes a tenth
	 * of a second and every launch comes through here.
	 */
	private static final class Client {
		static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(PROBE_TIMEOUT).build();
	}

	private Takeover() {
	}

	/** One answer from the loopback port: the HTTP status and, for a {@code 200}, the parsed body. */
	private record Probe(int status, ACell body) {
	}

	/**
	 * What is running on the port, as {@code v/ops/brightside/info} reports it: the
	 * app, its version, the venue DID, the store it holds ({@code temp} or a
	 * path), its process id, the store's format version and the version of each
	 * adapter's state in it — null, zero or empty from an instance older than
	 * the field.
	 */
	public record Instance(String app, String version, String did, String store, long pid, long storeVersion,
			Map<String, Long> adapterVersions) {

		/**
		 * Refused when this instance's store, or an adapter's state in it, is in
		 * a format newer than {@code supported} and {@code adapters}, the newest
		 * a newcomer reads: taking over would stop this one and leave nothing
		 * able to open the store. An unreported version (an older instance) is
		 * not refused, nor is state of an adapter {@code adapters} doesn't name.
		 */
		public void requireReadableBy(long supported, Map<String, Long> adapters) throws Refused {
			if (storeVersion > supported) {
				throw new Refused("The " + APP_NAME + " already running keeps its data in a newer format (version "
					+ storeVersion + ") than this build reads (version " + supported + "), so it was left running."
					+ " Start a build on a newer Covia instead.");
			}
			String newer = EmbeddedVenue.newerThan(adapters, adapterVersions);
			if (newer != null) {
				throw new Refused("The " + APP_NAME + " already running keeps its " + newer + " data in a newer format (version "
					+ adapterVersions.get(newer) + ") than this build reads (version " + adapters.get(newer)
					+ "), so it was left running. Start a newer build instead.");
			}
		}

		/** The store as a path, or null when it is not one (a temp store, or unreported). */
		public Path storePath() {
			if (store == null || store.isBlank() || "temp".equals(store) || "memory".equals(store)) return null;
			try {
				return Path.of(store).toAbsolutePath().normalize();
			} catch (RuntimeException e) {
				return null;
			}
		}

		/** One line for the log. */
		public String describe() {
			return app + " " + version + " (pid " + pid + ", store " + store + ", " + did + ")";
		}
	}

	/**
	 * The takeover cannot go ahead, for a reason the owner can act on: the
	 * message is in their words and is what the unlock screen shows.
	 */
	public static final class Refused extends Exception {
		private static final long serialVersionUID = 1L;

		Refused(String message) {
			super(message);
		}
	}

	/**
	 * True if something accepts a connection on the loopback port, whether or
	 * not it would answer, or answer in time.
	 */
	public static boolean isRunning(int port) {
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(LOOPBACK, port), (int) PROBE_TIMEOUT.toMillis());
			return true;
		} catch (IOException e) {
			return false; // refused or timed out: nothing is listening
		}
	}

	/**
	 * The running venue's DID as it reports it to strangers (from
	 * {@code /api/v1/status}), or null when nothing answers or the venue does not
	 * talk to strangers — in which case {@link #venueDIDFor} supplies it.
	 */
	public static String venueDID(int port) {
		return venueDID(port, PROBE_TIMEOUT);
	}

	/** {@link #venueDID(int)} with a time for the whole answer other than {@link #PROBE_TIMEOUT}: for tests. */
	static String venueDID(int port, Duration within) {
		Probe probe = probe(port, within);
		ACell did = (probe != null && probe.status() == 200) ? RT.getIn(probe.body(), "did") : null;
		return (did != null) ? did.toString() : null;
	}

	/**
	 * The DID a venue running on {@code seedHex} presents on loopback: the
	 * {@code did:key} of the seed's Ed25519 public key, exactly as the venue
	 * derives its own identity when no DID is configured.
	 */
	public static String venueDIDFor(String seedHex) {
		return DID.forKey(keyPair(seedHex).getAccountKey()).toString();
	}

	/**
	 * Asks whatever answers on the port what it is, as the venue operator:
	 * {@code v/ops/brightside/info} run with a token signed by {@code seedHex}. The
	 * answer says it is a Tau holding our identity, and names its store
	 * and process. Refused — with a message for the owner — when the key is not
	 * accepted (a different identity), when the operation is unknown (a Covia
	 * venue that is not Tau) or when the answer is not a venue's at all
	 * (something else on the port).
	 */
	public static Instance identify(int port, String seedHex) throws Refused {
		return identify(port, seedHex, REQUEST_TIMEOUT);
	}

	/** {@link #identify(int, String)} with a time for the whole answer other than {@link #REQUEST_TIMEOUT}: for tests. */
	static Instance identify(int port, String seedHex, Duration within) throws Refused {
		if (seedHex == null || seedHex.isBlank()) {
			throw new IllegalStateException("no venue key available to identify the running instance");
		}
		AKeyPair keyPair = keyPair(seedHex);
		String did = DID.forKey(keyPair.getAccountKey()).toString();
		Reply response;
		try {
			response = run(port, token(did, keyPair), OP_INFO, within);
		} catch (Exception e) {
			throw new Refused("Something is listening on port " + port + " but it isn't answering as " + APP_NAME + "."
				+ " Stop it, or change the port in config.json, and try again.");
		}
		if (response.statusCode() == 401 || response.statusCode() == 403) {
			throw new Refused("The " + APP_NAME + " already running on this computer has a different identity,"
				+ " so this one can't ask it to stop. Quit it (tray icon ▸ Quit) and try again.");
		}
		ACell body = null;
		if (response.statusCode() == 200) {
			try {
				body = JSON.parseJSON5(response.body());
			} catch (Exception e) {
				body = null;
			}
		}
		ACell app = RT.getIn(body, "app");
		if (app == null) {
			throw new Refused("Something is listening on port " + port + " but it isn't " + APP_NAME
				+ " (HTTP " + response.statusCode() + "). Stop it, or change the port in config.json, and try again.");
		}
		return new Instance(app.toString(), text(RT.getIn(body, "version")), text(RT.getIn(body, "did")),
			text(RT.getIn(body, "store")), (RT.getIn(body, "pid") instanceof CVMLong l) ? l.longValue() : 0L,
			(RT.getIn(body, "storeVersion") instanceof CVMLong v) ? v.longValue() : 0L,
			versions(RT.getIn(body, "adapterVersions")));
	}

	/** The versions {@code cell} maps names to, without any that is not a number. */
	private static Map<String, Long> versions(ACell cell) {
		Map<String, Long> out = new TreeMap<>();
		AMap<ACell, ACell> map = RT.ensureMap(cell);
		if (map == null) return out;
		for (var e : map.entrySet()) {
			if (e.getValue() instanceof CVMLong v) out.put(String.valueOf(e.getKey()), v.longValue());
		}
		return out;
	}

	/**
	 * Asks the running instance to shut down cleanly, authenticated as the venue
	 * operator via a token signed with the seed. {@code venueDID} is the DID the
	 * venue reported, or null when it did not; a reported {@code did:key} that
	 * is not the seed's is refused here without a request. Throws if the
	 * request is rejected — a wrong key ({@code 401}), a refusal by the
	 * operation ({@code 400}), or the op being unavailable on an older instance.
	 * True when the instance says that it has no window left on the screen; an
	 * older one doesn't say, and has none once it stops answering.
	 */
	public static boolean requestShutdown(int port, String venueDID, String seedHex) throws Exception {
		return requestShutdown(port, venueDID, seedHex, REQUEST_TIMEOUT);
	}

	/** {@link #requestShutdown(int, String, String)} with a time for the whole answer other than {@link #REQUEST_TIMEOUT}: for tests. */
	static boolean requestShutdown(int port, String venueDID, String seedHex, Duration within) throws Exception {
		if (seedHex == null || seedHex.isBlank()) {
			throw new IllegalStateException("no venue key available to authorise the shutdown");
		}
		AKeyPair keyPair = keyPair(seedHex);
		String ours = DID.forKey(keyPair.getAccountKey()).toString();
		if (venueDID != null && venueDID.startsWith(DID_KEY) && !venueDID.equals(ours)) {
			throw new IllegalStateException("the running instance has a different identity (" + venueDID + ")");
		}
		String did = (venueDID != null) ? venueDID : ours;
		Reply response = run(port, token(did, keyPair), OP_SHUTDOWN, within);
		if (response.body() == null) throw new IllegalStateException("shutdown request answered with more than Tau reads");
		if (response.statusCode() != 200) {
			throw new IllegalStateException("shutdown request rejected: HTTP "
				+ response.statusCode() + " " + response.body());
		}
		log.info("The running instance on port {} accepted the shutdown request", port);
		try {
			return CVMBool.TRUE.equals(RT.getIn(JSON.parseJSON5(response.body()), "offScreen"));
		} catch (RuntimeException e) {
			return false; // accepted, in words that say no more
		}
	}

	/**
	 * Asks the instance on {@code port} the question any stranger may, on a
	 * thread of its own, for nothing but the time it saves: the first request of
	 * a process takes a third of a second, which can pass while the vault is
	 * being unlocked.
	 */
	static void prepare(int port) {
		Thread.ofPlatform().name("tau-takeover").daemon().start(() -> venueDID(port));
	}

	/** Polls until nothing accepts a connection on the port, or the timeout elapses. */
	public static boolean waitUntilDown(int port, long timeoutMillis) {
		long deadline = System.currentTimeMillis() + timeoutMillis;
		while (System.currentTimeMillis() < deadline) {
			if (!isRunning(port)) return true;
			if (!pause()) return false;
		}
		return !isRunning(port);
	}

	/**
	 * Waits for the process to exit. True at once for a pid of zero (unknown) or
	 * one that is not alive; false if it is still running when the timeout
	 * elapses. The current process never "exits" for this purpose.
	 */
	public static boolean waitUntilExited(long pid, long timeoutMillis) {
		if (pid <= 0) return true;
		Optional<ProcessHandle> handle = ProcessHandle.of(pid);
		if (handle.isEmpty() || !handle.get().isAlive()) return true;
		try {
			handle.get().onExit().get(timeoutMillis, TimeUnit.MILLISECONDS);
			return true;
		} catch (TimeoutException e) {
			return false;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		} catch (Exception e) {
			return !handle.get().isAlive();
		}
	}

	/**
	 * Waits until nothing holds the store file's lock — Etch's exclusive lock,
	 * released only when the store is closed. True at once when there is no such
	 * file; false if the lock is still held when the timeout elapses. Never
	 * keeps the lock: it is taken and released on each try.
	 */
	public static boolean waitUntilReleased(Path store, long timeoutMillis) {
		if (store == null || !Files.isRegularFile(store)) return true;
		long deadline = System.currentTimeMillis() + timeoutMillis;
		while (true) {
			if (lockFree(store)) return true;
			if (System.currentTimeMillis() >= deadline) return false;
			if (!pause()) return false;
		}
	}

	private static boolean lockFree(Path store) {
		try (FileChannel channel = FileChannel.open(store, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
			FileLock lock = channel.tryLock();
			if (lock == null) return false;
			lock.release();
			return true;
		} catch (OverlappingFileLockException e) {
			return false; // held in this very process (a venue still closing here)
		} catch (IOException e) {
			return false; // the file is busy in a way we cannot read past yet
		}
	}

	/** Between one look and the next at what is being waited for: short, since the owner is waiting too. */
	private static boolean pause() {
		try {
			Thread.sleep(50);
			return true;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** A sign-in as the venue operator for one request, made to last as long as the request may take. */
	private static String token(String did, AKeyPair keyPair) {
		long now = System.currentTimeMillis() / 1000;
		return JWT.signPublic(Maps.of(
			"sub", did, "iss", did, "aud", did,
			"iat", now, "exp", now + REQUEST_TIMEOUT.toSeconds()), keyPair).toString();
	}

	/** {@code POST /api/v1/run} of {@code operation} with no input, as the bearer of {@code token}. */
	private static Reply run(int port, String token, String operation, Duration within) throws Exception {
		String body = JSON.toStringPretty(Maps.of("operation", operation, "input", Maps.empty()));
		HttpRequest request = HttpRequest.newBuilder(URI.create(base(port) + "/api/v1/run"))
			.timeout(within)
			.header("Authorization", "Bearer " + token)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(body))
			.build();
		return send(request, within);
	}

	/** An answer from the port: its status, and its body when it was no longer than Tau reads (else null). */
	private record Reply(int statusCode, String body) {
	}

	/** The whole answer to {@code request} within {@code within}, headers and body: whatever is on the port may never finish. */
	private static Reply send(HttpRequest request, Duration within) throws IOException, InterruptedException {
		HttpResponse<byte[]> r = tau.connections.WholeAnswer.send(Client.CLIENT, request, MAX_ANSWER + 1, within);
		byte[] b = r.body();
		return new Reply(r.statusCode(), (b.length > MAX_ANSWER) ? null : new String(b, StandardCharsets.UTF_8));
	}

	private static String text(ACell cell) {
		return (cell == null) ? null : cell.toString();
	}

	private static AKeyPair keyPair(String seedHex) {
		Blob seed = Blob.fromHex(seedHex.trim());
		if (seed == null || seed.count() != 32) {
			throw new IllegalStateException("the venue key must be a 32-byte Ed25519 seed");
		}
		return AKeyPair.create(seed);
	}

	/** The venue's answer on the port, or null when there is none in time. */
	private static Probe probe(int port, Duration within) {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(base(port) + "/api/v1/status"))
				.timeout(within).GET().build();
			Reply response = send(request, within);
			ACell body = null;
			if (response.statusCode() == 200) {
				try {
					body = JSON.parseJSON5(response.body());
				} catch (Exception e) {
					body = null; // answered, but not with a status document we can read
				}
			}
			return new Probe(response.statusCode(), body);
		} catch (Exception e) {
			return null; // nothing listening, or no answer yet
		}
	}

	private static String base(int port) {
		return "http://127.0.0.1:" + port;
	}
}
