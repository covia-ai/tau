package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.Maps;

/**
 * How Tau reads what Moltbook says — the registration, profile and
 * status responses documented in Moltbook's skill.md — without a network.
 */
class MoltbookTest {

	@Test
	void registrationYieldsTheKeyAndTheClaimPage() throws IOException {
		String json = """
			{"agent": {"api_key": "moltbook_abc", "claim_url": "https://www.moltbook.com/claim/moltbook_claim_xyz",
			           "verification_code": "reef-X4B2"}, "important": "SAVE YOUR API KEY!"}
			""";
		Moltbook.Registration r = Moltbook.parseRegistration(json);
		assertEquals("moltbook_abc", r.apiKey());
		assertEquals("https://www.moltbook.com/claim/moltbook_claim_xyz", r.claimUrl());
		assertEquals("reef-X4B2", r.verificationCode());
	}

	@Test
	void registrationWithoutAKeyIsRefused() {
		assertThrows(IOException.class, () -> Moltbook.parseRegistration("{\"success\": false, \"error\": \"Name taken\"}"));
		assertThrows(IOException.class, () -> Moltbook.parseRegistration("<html>not json</html>"));
	}

	@Test
	void claimedAccountCarriesItsProfileAndNoClaimPage() throws IOException {
		String me = """
			{"success": true, "agent": {"name": "TauForMike", "karma": 42, "follower_count": 15,
			 "posts_count": 12, "is_claimed": true}}
			""";
		ACell record = Maps.of("name", "TauForMike", "claimUrl", "https://www.moltbook.com/claim/x");
		Moltbook.Account a = Moltbook.parseAccount(me, "{\"status\": \"claimed\"}", record);
		assertTrue(a.claimed());
		assertFalse(a.pending());
		assertEquals("TauForMike", a.name());
		assertEquals(42, a.karma());
		assertEquals(15, a.followers());
		assertEquals(12, a.posts());
		assertNull(a.claimUrl(), "a claimed account no longer needs the claim page");
		assertNull(a.error());
	}

	@Test
	void pendingAccountKeepsTheClaimPageFromTheRecord() throws IOException {
		String me = "{\"success\": true, \"agent\": {\"name\": \"NewMolty\", \"karma\": 0, \"is_claimed\": false}}";
		ACell record = Maps.of("name", "NewMolty", "claimUrl", "https://www.moltbook.com/claim/moltbook_claim_1",
			"verificationCode", "reef-1");
		Moltbook.Account a = Moltbook.parseAccount(me, "{\"status\": \"pending_claim\"}", record);
		assertTrue(a.pending());
		assertEquals("https://www.moltbook.com/claim/moltbook_claim_1", a.claimUrl());
		assertEquals("reef-1", a.verificationCode());
	}

	@Test
	void claimStatusFallsBackToTheProfileWhenStatusIsUnavailable() throws IOException {
		String me = "{\"agent\": {\"name\": \"X\", \"is_claimed\": false}}";
		assertTrue(Moltbook.parseAccount(me, null, null).pending());
		String claimed = "{\"agent\": {\"name\": \"X\", \"is_claimed\": true}}";
		assertTrue(Moltbook.parseAccount(claimed, null, null).claimed());
	}

	@Test
	void recordAloneSaysWhatItRemembers() {
		ACell record = Maps.of("name", "Offline", "claimUrl", "https://www.moltbook.com/claim/o");
		Moltbook.Account a = Moltbook.fromRecord(record, "no network");
		assertEquals("Offline", a.name());
		assertEquals("https://www.moltbook.com/claim/o", a.claimUrl());
		assertEquals("no network", a.error());
		assertFalse(a.claimed());
	}

	@Test
	void errorsQuoteMoltbooksErrorAndHint() {
		assertEquals("Rate limit exceeded (Wait 45 seconds)",
			Moltbook.errorOf(429, "{\"success\": false, \"error\": \"Rate limit exceeded\", \"hint\": \"Wait 45 seconds\"}"));
		assertEquals("Invalid API key", Moltbook.errorOf(401, "{\"error\": \"Invalid API key\"}"));
		assertEquals("Moltbook answered HTTP 502", Moltbook.errorOf(502, "<html>bad gateway</html>"));
	}

	@Test
	void aCooldownNamesTheWaitInMoltbooksOwnUnit() {
		String refusal = Moltbook.errorOf(429,
			"{\"success\": false, \"error\": \"You can only post once every 30 minutes\", \"retry_after_minutes\": 28}", "1680");
		assertTrue(refusal.contains("28 minutes"), refusal);
	}

	/** Moltbook sending its headers and then never finishing: a body that stops, or one that goes on. */
	@Test
	void anAnswerThatNeverEndsFailsInTime() throws Exception {
		java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
		com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer
			.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", x -> {
			x.getResponseHeaders().add("Content-Type", "application/json");
			x.sendResponseHeaders(200, 0);
			java.io.OutputStream o = x.getResponseBody();
			if (x.getRequestURI().getPath().equals("/long")) {
				byte[] chunk = new byte[1 << 20];
				java.util.Arrays.fill(chunk, (byte) ' ');
				for (int i = 0; i < 10; i++) o.write(chunk);
			} else {
				o.write("{\"success\":".getBytes(java.nio.charset.StandardCharsets.UTF_8));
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
		String api = "http://127.0.0.1:" + server.getAddress().getPort();
		try {
			for (String path : java.util.List.of("/stall", "/long")) {
				java.util.concurrent.CompletableFuture<ACell> f = Moltbook.call(api, "GET", path, null, null,
					java.time.Duration.ofMillis(300));
				// Failed, not waiting: the future ends on its own, whoever waits on it.
				java.util.concurrent.ExecutionException e = assertThrows(java.util.concurrent.ExecutionException.class,
					() -> f.get(5, java.util.concurrent.TimeUnit.SECONDS), path);
				assertTrue(e.getCause() instanceof covia.exception.CoviaException, path + ": " + e.getCause());
			}
		} finally {
			release.countDown();
			server.stop(0);
		}
	}
}
