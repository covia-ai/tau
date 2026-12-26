package tau.connections.signin;

import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tau.connections.signin.SignInException.Failure;

/**
 * The one-use address a browser sign-in comes back to (RFC 8252, section
 * 7.3): {@code http://127.0.0.1:<port>/callback}, bound to the loopback
 * address only, on a port the system picks (or the one a registration was
 * made with, when it is free).
 *
 * <p>It takes exactly one callback: the first request to {@code /callback}
 * that names this address in its Host header and carries the right state.
 * A code completes the sign-in, an error fails it, and the listener closes
 * either way, so a second callback finds nothing listening. A request with
 * no state or another one is refused and the wait goes on. A Host other than {@code 127.0.0.1:<port>} is
 * refused without ending it (a page elsewhere reaching the port through a
 * rebound name). Nothing arrives within the timeout: it closes and the
 * sign-in fails as timed out.</p>
 */
final class Loopback implements AutoCloseable {

	/** The path the browser comes back to. */
	static final String PATH = "/callback";

	private final HttpServer server;
	private final ExecutorService executor;
	private final String state;
	private final CompletableFuture<String> code = new CompletableFuture<>();
	private final AtomicBoolean used = new AtomicBoolean();
	private final CompletableFuture<Void> closed = new CompletableFuture<>();
	private final int port;

	private Loopback(HttpServer server, ExecutorService executor, String state) {
		this.server = server;
		this.executor = executor;
		this.state = state;
		this.port = server.getAddress().getPort();
	}

	/**
	 * Listens for one callback carrying {@code state}, on {@code preferredPort}
	 * when it is free (0 or taken: a port the system picks), for {@code timeout}.
	 */
	static Loopback open(String state, int preferredPort, Duration timeout) throws IOException {
		HttpServer server = null;
		InetAddress loopback = InetAddress.getByName("127.0.0.1");
		if (preferredPort > 0) {
			try {
				server = HttpServer.create(new InetSocketAddress(loopback, preferredPort), 1);
			} catch (BindException e) {
				server = null;
			}
		}
		if (server == null) server = HttpServer.create(new InetSocketAddress(loopback, 0), 1);
		ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "tau-signin-callback");
			t.setDaemon(true);
			return t;
		});
		server.setExecutor(executor);
		Loopback l = new Loopback(server, executor, state);
		server.createContext("/", l::handle);
		server.start();
		CompletableFuture.delayedExecutor(timeout.toMillis(), TimeUnit.MILLISECONDS, work -> Thread.ofVirtual().start(work))
			.execute(() -> l.fail(Failure.TIMED_OUT));
		return l;
	}

	/** The port it listens on. */
	int port() {
		return port;
	}

	/** The redirect URI to register and send: {@code http://127.0.0.1:<port>/callback}. */
	String redirectUri() {
		return "http://127.0.0.1:" + port + PATH;
	}

	/** The code, once the callback has come back with the right state; fails with the reason otherwise. */
	CompletableFuture<String> code() {
		return code;
	}

	/** Completes once nothing listens on the port any more. */
	CompletableFuture<Void> closed() {
		return closed;
	}

	/** Stops waiting: the sign-in fails as {@code f}, and the listener closes. */
	void fail(Failure f) {
		if (used.compareAndSet(false, true)) {
			code.completeExceptionally(new SignInException(f));
			stop();
		}
	}

	@Override
	public void close() {
		fail(Failure.CANCELLED);
	}

	private void handle(HttpExchange x) throws IOException {
		boolean finished = false;
		try {
			String host = x.getRequestHeaders().getFirst("Host");
			boolean ours = ("127.0.0.1:" + port).equals(host);
			if (!ours || !"GET".equals(x.getRequestMethod()) || !PATH.equals(x.getRequestURI().getRawPath())) {
				reply(x, 404, "Not found.");
				return;
			}
			Map<String, String> q = OAuthHttp.query(x.getRequestURI().getRawQuery());
			String got = q.get("state");
			if (got == null || !same(got, state)) {
				reply(x, 400, "This isn't the answer Tau is waiting for, so Tau ignored it. You can close this tab.");
				return;
			}
			if (!used.compareAndSet(false, true)) {
				reply(x, 410, "This sign-in has already finished. You can close this tab.");
				return;
			}
			finished = true;
			String error = q.get("error");
			if (error != null) {
				reply(x, 200, "Sign-in stopped. You can close this tab and go back to Tau.");
				code.completeExceptionally(new SignInException("access_denied".equals(error) ? Failure.ACCESS_DENIED
					: ("unauthorized_client".equals(error) || "invalid_client".equals(error)) ? Failure.CLIENT_REJECTED
					: Failure.PROVIDER_ERROR, code(error)));
			} else if (q.get("code") == null || q.get("code").isEmpty()) {
				reply(x, 400, "The sign-in came back without what Tau needs. You can close this tab and try again.");
				code.completeExceptionally(new SignInException(Failure.BAD_REDIRECT, "no code"));
			} else {
				reply(x, 200, "Signed in. You can close this tab and go back to Tau.");
				code.complete(q.get("code"));
			}
		} finally {
			x.close(); // sends the reply, which stopping first could cut off
			if (finished) stop();
		}
	}

	/** A provider's error code, kept only when it is a plain word. */
	private static String code(String error) {
		return error.matches("[a-z_]{1,40}") ? error : "error";
	}

	private static boolean same(String a, String b) {
		return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
	}

	private static void reply(HttpExchange x, int status, String words) throws IOException {
		String page = "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>Tau</title>"
			+ "<style>body{font:16px system-ui,sans-serif;margin:15vh auto;max-width:28em;padding:0 1em;color:#222}"
			+ "@media(prefers-color-scheme:dark){body{background:#151515;color:#eee}}</style></head><body><p>"
			+ words + "</p></body></html>";
		byte[] b = page.getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
		x.getResponseHeaders().add("Cache-Control", "no-store");
		x.getResponseHeaders().add("Referrer-Policy", "no-referrer");
		x.sendResponseHeaders(status, b.length);
		x.getResponseBody().write(b);
	}

	private void stop() {
		// From another thread, since the server waits for the one that handles a request.
		Thread.ofVirtual().start(() -> {
			try {
				server.stop(0);
				executor.shutdown();
			} finally {
				closed.complete(null);
			}
		});
	}
}
