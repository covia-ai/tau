package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/** The bridge's readiness check, against something on the port that never finishes its answer. */
class McpStdioTest {

	@Test
	void anAnswerThatNeverEndsIsNoAnswer() throws Exception {
		CountDownLatch release = new CountDownLatch(1);
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", x -> {
			x.sendResponseHeaders(200, 0);
			OutputStream o = x.getResponseBody();
			o.write("{\"status\":".getBytes(StandardCharsets.UTF_8));
			o.flush();
			try {
				release.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			x.close();
		});
		server.start();
		try (HttpClient client = HttpClient.newHttpClient()) {
			int port = server.getAddress().getPort();
			int status = CompletableFuture
				.supplyAsync(() -> McpStdio.status(client, port, "Bearer any", Duration.ofMillis(300)), work -> Thread.ofVirtual().start(work))
				.get(5, TimeUnit.SECONDS);
			assertEquals(-1, status, "late, so not ready");
		} finally {
			release.countDown();
			server.stop(0);
		}
	}
}
