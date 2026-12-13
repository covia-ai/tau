package tau.plan;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import convex.core.crypto.AKeyPair;

/**
 * A plan service on loopback that answers as the wire contract says, counts
 * every request, and records what arrived, so a test can check both what Tau
 * sends and that it sends nothing at all.
 */
public final class PlanStub implements AutoCloseable {

	record Request(String method, String path, String authorization, String planKey, String body) {
	}

	final HttpServer server;
	public final AtomicInteger count = new AtomicInteger();
	final List<Request> requests = new CopyOnWriteArrayList<>();
	/** Path → (status, body); a missing path answers 404. */
	final Map<String, Object[]> answers = new ConcurrentHashMap<>();

	public PlanStub() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", this::handle);
		server.start();
	}

	public String url() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	public void answer(String path, int status, String body) {
		answers.put(path, new Object[] { status, body });
	}

	private void handle(HttpExchange x) throws IOException {
		count.incrementAndGet();
		String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
		requests.add(new Request(x.getRequestMethod(), x.getRequestURI().getPath(),
			x.getRequestHeaders().getFirst("Authorization"), x.getRequestHeaders().getFirst("X-Plan-Key"), body));
		Object[] a = answers.get(x.getRequestURI().getPath());
		int status = a == null ? 404 : (Integer) a[0];
		byte[] out = (a == null ? "{\"state\":\"unknown\"}" : (String) a[1]).getBytes(StandardCharsets.UTF_8);
		x.getResponseHeaders().set("Content-Type", "application/json");
		x.sendResponseHeaders(status, out.length);
		x.getResponseBody().write(out);
		x.close();
	}

	@Override
	public void close() {
		server.stop(0);
	}

	public static String status(String state, int month) {
		return """
			{"planName":"Plan","status":"%s","cancelAtPeriodEnd":false,"periodEnd":"2027-02-01T00:00:00Z",
			 "graceUntil":null,"pausedReason":null,
			 "usage":{"monthPercent":%d,"dayPercent":10,"resetsAt":"2027-02-01T00:00:00Z",
			          "dayResetsAt":"2027-01-15T00:00:00Z","dailyLimitPercent":100},
			 "backgroundAllowed":true,
			 "models":[{"id":"anthropic/claude-sonnet-5.5","label":"Claude Sonnet 5.5","maker":"Anthropic","default":true}],
			 "lastRefusal":null,"fetchedAt":"2027-01-14T09:00:00Z"}""".formatted(state, month);
	}

	/** A Home to sign as. */
	public static PlanClient.Signer signer() {
		AKeyPair kp = AKeyPair.generate();
		String venue = convex.auth.did.DID.forKey(kp.getAccountKey()).toString();
		return new PlanClient.Signer() {
			public String userDid() {
				return venue + ":u:sam";
			}

			public AKeyPair keyPair() {
				return kp;
			}
		};
	}

	/** Keys and cache in memory. */
	public static final class Memory implements PlanState.Keys, PlanState.Cache {
		public volatile String key;
		/** Whether storing a key fails, as a locked vault would. */
		public volatile boolean refuseStore;
		public final Map<String, String> cache = new ConcurrentHashMap<>();

		public String read() {
			return key;
		}

		public boolean store(String planKey) {
			if (refuseStore) return false;
			key = planKey;
			return true;
		}

		public void delete() {
			key = null;
		}

		public String get(String k) {
			return cache.get(k);
		}

		public void set(String k, String v) {
			cache.put(k, v);
		}
	}
}
