package tau.plan;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * A plan service on loopback that keeps keys as the rotation contract says
 * (the service's docs/API.md, {@code POST /v1/key/rotate}): a rotation, signed
 * by the Home and carrying the key it holds, issues a new key, and the key
 * presented keeps working for an overlap afterwards. Only one older key
 * overlaps: rotating again with it issues another new key and drops the one
 * from before at once. Restore issues a fresh key and stops every older one.
 * Only the Home it was made for can sign; any other signer is another identity.
 */
final class KeyService implements AutoCloseable {

	/** What a test does to the next answer of a route. */
	enum Fault {
		NONE,
		/** The service does the work and the answer never arrives (the connection drops). */
		LOSE_ANSWER
	}

	private final HttpServer server;
	private final String home;
	private final Clock clock;
	private final Duration overlap;
	private final AtomicInteger issued = new AtomicInteger();
	volatile String current;
	private String previous;
	private Instant previousUntil;
	/** The plan's state as its status gives it. */
	volatile String planState = "active";
	/**
	 * An HTTP status for the next restore to fail with (0: none), taken before
	 * the answer goes out, so a restore asked for once that answer has arrived
	 * never meets it.
	 */
	final AtomicInteger restoreFault = new AtomicInteger();
	/** How many rotation answers to lose from now on. */
	final AtomicInteger loseRotations = new AtomicInteger();
	/** Run before a status answer is given, with the key that asked: for interleaving a rotation. */
	volatile java.util.function.Consumer<String> beforeStatus;
	/** Run once before the next rotation is made: for holding it while something else happens. */
	volatile Runnable beforeRotate;
	final AtomicInteger rotations = new AtomicInteger();
	final AtomicInteger restores = new AtomicInteger();
	final AtomicInteger requests = new AtomicInteger();

	/**
	 * A service whose plan belongs to {@code homeDid} (the venue DID the Home
	 * signs as), linked with a first key, telling time by {@code clock}, and
	 * keeping a rotated key working for {@code overlap}.
	 */
	KeyService(String homeDid, Clock clock, Duration overlap) throws IOException {
		this.home = homeDid;
		this.clock = clock;
		this.overlap = overlap;
		this.current = fresh();
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		// Several at once, so a status answer can wait on a rotation running beside it.
		server.setExecutor(Executors.newCachedThreadPool(r -> {
			Thread t = new Thread(r, "key-service");
			t.setDaemon(true);
			return t;
		}));
		server.createContext("/", this::handle);
		server.start();
	}

	String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	private String fresh() {
		return "tpk_" + "%032d".formatted(issued.incrementAndGet());
	}

	/** Whether {@code key} is accepted now. */
	synchronized boolean accepts(String key) {
		if (key == null) return false;
		if (key.equals(current)) return true;
		return key.equals(previous) && clock.instant().isBefore(previousUntil);
	}

	/** A new key for {@code presented}, or null when it is not accepted. */
	private synchronized String rotate(String presented) {
		if (!accepts(presented)) return null;
		// The key presented is the one that overlaps; any other older key stops now.
		previous = presented;
		previousUntil = clock.instant().plus(overlap);
		current = fresh();
		rotations.incrementAndGet();
		return current;
	}

	private synchronized String restore() {
		previous = null;
		current = fresh();
		restores.incrementAndGet();
		return current;
	}

	private void handle(HttpExchange x) throws IOException {
		requests.incrementAndGet();
		String path = x.getRequestURI().getPath();
		String auth = x.getRequestHeaders().getFirst("Authorization");
		String planKey = x.getRequestHeaders().getFirst("X-Plan-Key");
		x.getRequestBody().readAllBytes();
		switch (path) {
			case "/v1/key/rotate" -> {
				if (!signedByHome(auth)) {
					send(x, 403, error("plan_key_shared"));
					return;
				}
				Runnable held = beforeRotate;
				if (held != null) {
					beforeRotate = null;
					held.run();
				}
				String key = rotate(planKey);
				if (key == null) {
					send(x, 401, error("plan_key_invalid"));
					return;
				}
				if (loseRotations.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
					drop(x);
					return;
				}
				send(x, 200, "{\"planKey\":\"" + key + "\",\"previousKeyExpiresAt\":\"" + clock.instant().plus(overlap) + "\"}");
			}
			case "/v1/link/restore" -> {
				if (!signedByHome(auth) || planState.equals("ended")) {
					send(x, 404, error("plan_not_found"));
					return;
				}
				int fault = restoreFault.getAndSet(0);
				if (fault != 0) {
					send(x, fault, error("plan_unavailable"));
					return;
				}
				send(x, 200, "{\"state\":\"active\",\"planKey\":\"" + restore() + "\",\"plan\":" + PlanStub.status("active", 5) + "}");
			}
			case "/v1/plan" -> {
				String bearer = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null;
				java.util.function.Consumer<String> hook = beforeStatus;
				if (hook != null) {
					beforeStatus = null;
					hook.accept(bearer);
				}
				if (!accepts(bearer)) {
					send(x, 401, error("plan_key_invalid"));
					return;
				}
				send(x, 200, PlanStub.status(planState, 5));
			}
			default -> send(x, 404, error("plan_not_found"));
		}
	}

	/** Whether the call carries a signature by this service's Home (its issuer is the Home's venue DID). */
	private boolean signedByHome(String auth) {
		if (auth == null || !auth.startsWith(PlanClient.SCHEME)) return false;
		String[] parts = auth.substring(PlanClient.SCHEME.length()).split("\\.");
		if (parts.length != 3) return false;
		String claims = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
		return claims.contains("\"iss\":\"" + home + "\"");
	}

	private static String error(String code) {
		return "{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + code + "\"}}";
	}

	private static void send(HttpExchange x, int status, String body) throws IOException {
		byte[] out = body.getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().set("Content-Type", "application/json");
		x.sendResponseHeaders(status, out.length);
		x.getResponseBody().write(out);
		x.close();
	}

	/** Ends the exchange with no answer: the client sees a dropped connection. */
	private static void drop(HttpExchange x) throws IOException {
		x.sendResponseHeaders(200, 100);
		x.close();
	}

	@Override
	public void close() {
		server.stop(0);
	}
}
