package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import convex.auth.jwt.JWT;
import convex.core.data.ACell;
import convex.core.data.Strings;
import convex.core.lang.RT;

/**
 * What a newcomer makes of the answers on the port. One that sends its headers
 * and then never finishes, a body that stops or one that goes on, ends in time
 * whatever was asked of it.
 */
class TakeoverTest {

	private static final String SEED = "11".repeat(32);
	private static final Duration QUICK = Duration.ofMillis(300);

	private final CountDownLatch release = new CountDownLatch(1);
	private HttpServer server;
	/** Whether the stub's body goes on past what Tau reads rather than stopping. */
	private volatile boolean longBody;
	/** The whole of the stub's answer, or null for one that never ends. */
	private volatile String answer;
	/** Whether the stub answers at once that it knows nothing of the request. */
	private volatile boolean unknown;
	/** The sign-in each request carried. */
	private final java.util.Queue<String> bearers = new java.util.concurrent.ConcurrentLinkedQueue<>();

	@BeforeEach
	void up() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", x -> {
			x.getRequestBody().readAllBytes();
			String authorization = x.getRequestHeaders().getFirst("Authorization");
			if (authorization != null) bearers.add(authorization.substring("Bearer ".length()));
			if (unknown) {
				x.sendResponseHeaders(404, -1);
				x.close();
				return;
			}
			if (answer != null) {
				byte[] whole = answer.getBytes(StandardCharsets.UTF_8);
				x.sendResponseHeaders(200, whole.length);
				x.getResponseBody().write(whole);
				x.close();
				return;
			}
			x.sendResponseHeaders(200, 0);
			OutputStream o = x.getResponseBody();
			if (longBody) {
				byte[] chunk = new byte[64 * 1024];
				Arrays.fill(chunk, (byte) ' ');
				for (int i = 0; i < 40; i++) o.write(chunk);
			} else {
				o.write("{\"app\":".getBytes(StandardCharsets.UTF_8));
			}
			o.flush();
			try {
				release.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			x.close();
		});
		server.start();
	}

	@AfterEach
	void down() {
		release.countDown();
		server.stop(0);
	}

	private static Throwable failure(Callable<?> call) throws Exception {
		return CompletableFuture.supplyAsync(() -> {
			try {
				call.call();
				return null;
			} catch (Throwable t) {
				return t;
			}
		}, work -> Thread.ofVirtual().start(work)).get(5, TimeUnit.SECONDS);
	}

	@Test
	void onlyAnInstanceThatSaysSoIsOffTheScreen() throws Exception {
		int port = server.getAddress().getPort();
		answer = "{\"accepted\": true, \"offScreen\": true}";
		assertTrue(Takeover.requestShutdown(port, null, SEED));
		for (String unsaid : List.of("{\"accepted\": true}", "{\"accepted\": true, \"offScreen\": false}", "accepted")) {
			answer = unsaid;
			assertFalse(Takeover.requestShutdown(port, null, SEED), unsaid);
		}
	}

	@Test
	void anAnswerThatNeverEndsEndsInTime() throws Exception {
		int port = server.getAddress().getPort();
		for (boolean isLong : List.of(false, true)) {
			longBody = isLong;
			assertInstanceOf(Takeover.Refused.class, failure(() -> Takeover.identify(port, SEED, QUICK)), "long " + isLong);
			assertNotNull(failure(() -> {
				Takeover.requestShutdown(port, null, SEED, QUICK);
				return null;
			}), "long " + isLong);
			assertNull(CompletableFuture.supplyAsync(() -> Takeover.venueDID(port, QUICK), work -> Thread.ofVirtual().start(work)).get(5, TimeUnit.SECONDS));
		}
	}

	@Test
	void eachSignInLastsNoLongerThanItsRequest() throws Exception {
		int port = server.getAddress().getPort();
		unknown = true;
		failure(() -> Takeover.identify(port, SEED));
		failure(() -> {
			Takeover.requestShutdown(port, null, SEED);
			return null;
		});
		assertEquals(2, bearers.size());
		for (String bearer : bearers) {
			ACell claims = JWT.parse(Strings.create(bearer)).getClaims();
			long lasts = RT.ensureLong(RT.getIn(claims, "exp")).longValue() - RT.ensureLong(RT.getIn(claims, "iat")).longValue();
			assertTrue(lasts > 0 && lasts <= Takeover.REQUEST_TIMEOUT.toSeconds(), "lasts " + lasts + " s");
		}
	}
}
