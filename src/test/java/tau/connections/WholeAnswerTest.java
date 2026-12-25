package tau.connections;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/** One deadline for the whole answer, and no more of the body than asked for, even from a server that never stops. */
class WholeAnswerTest {

	HttpServer server;
	final CountDownLatch release = new CountDownLatch(1);
	/** Lets {@code /held} begin its answer. */
	final CountDownLatch held = new CountDownLatch(1);
	HttpClient client;

	@BeforeEach
	void up() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", x -> {
			byte[] chunk = new byte[1000];
			Arrays.fill(chunk, (byte) 'x');
			if (x.getRequestURI().getPath().equals("/held")) {
				try {
					held.await();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			x.sendResponseHeaders(200, 0);
			if (x.getRequestURI().getPath().equals("/stall")) {
				x.getResponseBody().write(chunk, 0, 10);
				x.getResponseBody().flush();
			} else {
				// More than any caller keeps, then held open.
				for (int i = 0; i < 100; i++) x.getResponseBody().write(chunk);
				x.getResponseBody().flush();
			}
			try {
				release.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			x.close();
		});
		server.start();
		client = HttpClient.newHttpClient();
	}

	@AfterEach
	void down() {
		release.countDown();
		held.countDown();
		server.stop(0);
		client.shutdownNow();
	}

	private HttpRequest get(String path) {
		return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path)).build();
	}

	@Test
	void aBodyLongerThanTheLimitIsCutThereWithoutWaitingForItsEnd() throws Exception {
		CompletableFuture<HttpResponse<byte[]>> f = CompletableFuture.supplyAsync(() -> {
			try {
				return WholeAnswer.send(client, get("/long"), 5000, Duration.ofSeconds(30));
			} catch (Exception e) {
				throw new RuntimeException(e);
			}
		}, work -> Thread.ofVirtual().start(work));
		HttpResponse<byte[]> r = f.get(5, TimeUnit.SECONDS);
		assertEquals(200, r.statusCode());
		byte[] want = new byte[5000];
		Arrays.fill(want, (byte) 'x');
		assertArrayEquals(want, r.body());
	}

	@Test
	void aBodyThatStopsShortOfItsEndTimesOut() throws Exception {
		CompletableFuture<Throwable> f = CompletableFuture.supplyAsync(() -> {
			try {
				WholeAnswer.send(client, get("/stall"), 5000, Duration.ofMillis(300));
				return null;
			} catch (Exception e) {
				return e;
			}
		}, work -> Thread.ofVirtual().start(work));
		assertTrue(f.get(5, TimeUnit.SECONDS) instanceof HttpTimeoutException);
	}

	@Test
	void anUnreachableServerFailsAsAnIOException() {
		server.stop(0);
		ExecutionException e = assertThrows(ExecutionException.class, () -> CompletableFuture.supplyAsync(() -> {
			try {
				return WholeAnswer.send(client, get("/gone"), 10, Duration.ofSeconds(5));
			} catch (Exception x) {
				throw new RuntimeException(x);
			}
		}, work -> Thread.ofVirtual().start(work)).get(10, TimeUnit.SECONDS));
		assertTrue(e.getCause().getCause() instanceof java.io.IOException, String.valueOf(e.getCause()));
	}

	@Test
	void sentWithoutWaitingABodyThatStopsShortFailsInTimeAndALongOneIsCut() throws Exception {
		ExecutionException e = assertThrows(ExecutionException.class,
			() -> WholeAnswer.sendAsync(client, get("/stall"), 5000, Duration.ofMillis(300)).get(5, TimeUnit.SECONDS));
		assertTrue(e.getCause() instanceof HttpTimeoutException, String.valueOf(e.getCause()));
		HttpResponse<byte[]> r = WholeAnswer.sendAsync(client, get("/long"), 5000, Duration.ofSeconds(30)).get(5, TimeUnit.SECONDS);
		assertEquals(5000, r.body().length);
	}

	/**
	 * With the common pool full an answer still arrives and a deadline still
	 * falls: neither is handed to it. Told by the thread that ends each, so
	 * that the pool, which other tests share, need not be filled.
	 */
	@Test
	void neitherTheAnswerNorTheDeadlineNeedsTheCommonPool() throws Exception {
		CompletableFuture<Thread> late = endedBy(WholeAnswer.sendAsync(client, get("/stall"), 5000, Duration.ofMillis(300)));
		assertTrue(late.get(5, TimeUnit.SECONDS).isVirtual(), "the deadline");
		CompletableFuture<Thread> answered = endedBy(WholeAnswer.sendAsync(client, get("/held"), 5000, Duration.ofSeconds(30)));
		held.countDown();
		assertTrue(answered.get(5, TimeUnit.SECONDS).isVirtual(), "the answer");
	}

	private static CompletableFuture<Thread> endedBy(CompletableFuture<?> f) {
		return f.handle((r, t) -> Thread.currentThread());
	}
}
