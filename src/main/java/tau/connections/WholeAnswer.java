package tau.connections;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/**
 * Sends a request and reads its whole answer, headers and body, within one
 * deadline, keeping at most a set number of bytes of the body. A request's
 * own timeout covers only the headers on the Java Tau ships with, so a
 * server that sends its headers and then holds the body open (an event
 * stream that never ends, a token endpoint that stalls) would otherwise keep
 * the caller waiting for ever.
 *
 * <p>Neither the exchange nor its deadline uses Java's common pool. The
 * client's own {@code sendAsync} hands every answer over there, and a delayed
 * task runs there by default, so while other work held its few workers an
 * answer that had come was never seen and a deadline never fell.</p>
 */
public final class WholeAnswer {

	private WholeAnswer() {
	}

	/**
	 * Sends {@code req} through {@code client} and returns its answer with at
	 * most {@code max} bytes of the body, the rest left unread. Throws
	 * {@link HttpTimeoutException} when the whole answer hasn't come within
	 * {@code within}, and gives the exchange up.
	 */
	public static HttpResponse<byte[]> send(HttpClient client, HttpRequest req, int max, Duration within)
		throws IOException, InterruptedException {
		CompletableFuture<HttpResponse<byte[]>> f = sendAsync(client, req, max, within);
		try {
			return f.get();
		} catch (InterruptedException e) {
			f.cancel(true);
			throw e;
		} catch (ExecutionException e) {
			Throwable c = e.getCause();
			if (c instanceof IOException io) throw io;
			if (c instanceof RuntimeException r) throw r;
			throw new IOException(c);
		}
	}

	/**
	 * {@link #send} without blocking: the future fails with
	 * {@link HttpTimeoutException} when the whole answer hasn't come within
	 * {@code within}, and the exchange is given up then, or when the future is
	 * cancelled.
	 */
	public static CompletableFuture<HttpResponse<byte[]>> sendAsync(HttpClient client, HttpRequest req, int max,
		Duration within) {
		CompletableFuture<HttpResponse<byte[]>> answer = new CompletableFuture<>();
		Thread exchange = Thread.ofVirtual().name("tau-http").start(() -> {
			try {
				answer.complete(client.send(req, info -> limited(max)));
			} catch (Throwable t) {
				answer.completeExceptionally(t);
			}
		});
		CompletableFuture.delayedExecutor(within.toNanos(), TimeUnit.NANOSECONDS, work -> Thread.ofVirtual().start(work))
			.execute(() -> answer.completeExceptionally(new HttpTimeoutException("no whole answer in time")));
		// However the answer ends early (late, or cancelled by the caller), the exchange is given up with it.
		answer.whenComplete((r, t) -> {
			if (t != null) exchange.interrupt();
		});
		return answer;
	}

	/** A body of at most {@code max} bytes: once it has them it stops reading. */
	static HttpResponse.BodySubscriber<byte[]> limited(int max) {
		return new HttpResponse.BodySubscriber<>() {
			private final CompletableFuture<byte[]> body = new CompletableFuture<>();
			private final ByteArrayOutputStream out = new ByteArrayOutputStream();
			private Flow.Subscription subscription;

			@Override
			public CompletionStage<byte[]> getBody() {
				return body;
			}

			@Override
			public void onSubscribe(Flow.Subscription s) {
				subscription = s;
				s.request(Long.MAX_VALUE);
			}

			@Override
			public void onNext(List<ByteBuffer> items) {
				if (body.isDone()) return;
				for (ByteBuffer b : items) {
					int n = Math.min(b.remaining(), max - out.size());
					byte[] a = new byte[n];
					b.get(a);
					out.write(a, 0, n);
				}
				if (out.size() >= max) {
					body.complete(out.toByteArray());
					subscription.cancel();
				}
			}

			@Override
			public void onError(Throwable t) {
				body.completeExceptionally(t);
			}

			@Override
			public void onComplete() {
				body.complete(out.toByteArray());
			}
		};
	}
}
