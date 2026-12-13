package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import convex.auth.did.DID;
import convex.auth.jwt.JWT;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;

/** The plan client's wire: signed calls bound to method, path, and body; plan-key calls; failures. */
class PlanClientTest {

	@Test
	void aSignedCallCarriesTheClaimsTheServiceChecks() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 200,
				"{\"code\":\"K7QM3D\",\"checkoutUrl\":\"https://x/link/K7QM3D\",\"expiresAt\":\"2027-01-14T09:15:00Z\",\"fingerprint\":\"8F2A-41C9\"}");
			PlanClient.Signer signer = PlanStub.signer();
			PlanClient client = new PlanClient(new PlanSettings(true, stub.url(), PlanSettings.DEFAULT_SITE, "Plan"), signer);
			PlanClient.Started s = client.start();
			assertEquals("K7QM3D", s.code());
			assertEquals("8F2A-41C9", s.fingerprint());

			PlanStub.Request r = stub.requests.get(0);
			assertTrue(r.authorization().startsWith(PlanClient.SCHEME));
			String jwt = r.authorization().substring(PlanClient.SCHEME.length());
			String iss = DID.forKey(signer.keyPair().getAccountKey()).toString();
			AMap<AString, ACell> claims = JWT.verifyPublic(Strings.create(jwt), DID.keyFromDID(Strings.create(iss)));
			assertNotNull(claims, "verifies against the key in iss");
			assertEquals(iss, RT.getIn(claims, "iss").toString());
			assertEquals(signer.userDid(), RT.getIn(claims, "sub").toString());
			assertEquals("tau-plan", RT.getIn(claims, "aud").toString());
			assertEquals("POST", RT.getIn(claims, "htm").toString());
			assertEquals("/v1/link/start", RT.getIn(claims, "htu").toString());
			assertEquals(PlanClient.sha256(r.body().getBytes(StandardCharsets.UTF_8)), RT.getIn(claims, "bh").toString());
			long iat = ((convex.core.data.prim.CVMLong) RT.getIn(claims, "iat")).longValue();
			long exp = ((convex.core.data.prim.CVMLong) RT.getIn(claims, "exp")).longValue();
			assertTrue(exp - iat <= 300);
			assertNotNull(RT.getIn(claims, "jti"));
		}
	}

	@Test
	void eachSignedCallHasAFreshNonce() {
		PlanClient.Signer signer = PlanStub.signer();
		String a = PlanClient.sign(signer, "POST", "/v1/unlink", new byte[0], 1000);
		String b = PlanClient.sign(signer, "POST", "/v1/unlink", new byte[0], 1000);
		assertNotEquals(a, b);
	}

	@Test
	void statusUsesThePlanKeyAndNoSignature() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 200, PlanStub.status("active", 62));
			PlanClient client = new PlanClient(new PlanSettings(true, stub.url(), PlanSettings.DEFAULT_SITE, "Plan"),
				PlanStub.signer());
			PlanStatus s = client.status("tpk_abc");
			assertEquals(PlanStatus.State.ACTIVE, s.state());
			assertEquals(62, s.monthPercent());
			assertEquals(1, s.models().size());
			assertEquals("Bearer tpk_abc", stub.requests.get(0).authorization());
		}
	}

	@Test
	void rotationSendsBothTheSignatureAndTheKey() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/key/rotate", 200, "{\"planKey\":\"tpk_new\"}");
			PlanClient client = new PlanClient(new PlanSettings(true, stub.url(), PlanSettings.DEFAULT_SITE, "Plan"),
				PlanStub.signer());
			assertEquals("tpk_new", client.rotate("tpk_old"));
			PlanStub.Request r = stub.requests.get(0);
			assertTrue(r.authorization().startsWith(PlanClient.SCHEME));
			assertEquals("tpk_old", r.planKey());
		}
	}

	@Test
	void aRefusalCarriesItsStatusAndCode() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 401, "{\"error\":{\"code\":\"plan_key_invalid\",\"message\":\"plan_key_invalid: x\"}}");
			PlanClient client = new PlanClient(new PlanSettings(true, stub.url(), PlanSettings.DEFAULT_SITE, "Plan"),
				PlanStub.signer());
			PlanClient.Failure f = assertThrows(PlanClient.Failure.class, () -> client.status("tpk_x"));
			assertEquals(401, f.status);
			assertEquals("plan_key_invalid", f.code);
			assertFalse(f.unreachable());
		}
	}

	@Test
	void anUnreachableServiceIsSaidSo() {
		PlanClient client = new PlanClient(new PlanSettings(true, "http://127.0.0.1:1", PlanSettings.DEFAULT_SITE, "Plan"),
			PlanStub.signer());
		PlanClient.Failure f = assertThrows(PlanClient.Failure.class, () -> client.status("tpk_x"));
		assertTrue(f.unreachable());
	}

	@Test
	void theFingerprintMatchesTheServicesRule() {
		String did = "did:key:z6MkExample:u:sam";
		String h = PlanClient.sha256(did.getBytes(StandardCharsets.UTF_8)).substring(0, 8).toUpperCase(java.util.Locale.ROOT);
		assertEquals(h.substring(0, 4) + "-" + h.substring(4), PlanClient.fingerprint(did));
	}

	/** A plan service that sends its headers and then never finishes: a body that stops, or one that goes on. */
	@Test
	void anAnswerThatNeverEndsFailsInTime() throws Exception {
		java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
		com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer
			.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", x -> {
			x.getRequestBody().readAllBytes();
			x.sendResponseHeaders(200, 0);
			java.io.OutputStream o = x.getResponseBody();
			if (x.getRequestURI().getPath().equals("/long/v1/plan")) {
				byte[] chunk = new byte[64 * 1024];
				java.util.Arrays.fill(chunk, (byte) ' ');
				for (int i = 0; i < 40; i++) o.write(chunk);
			} else {
				o.write("{\"state\":".getBytes(StandardCharsets.UTF_8));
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
		try {
			for (String root : java.util.List.of("/stall", "/long")) {
				String url = "http://127.0.0.1:" + server.getAddress().getPort() + root;
				// The stall is judged by its deadline. Too long is judged by the cap, so it gets a deadline no
				// load can eat: a mebibyte over a loaded loopback can take longer than 300 ms (Windows CI did).
				// It still returns as soon as the cap is reached; without the cap it would end late, and fail.
				java.time.Duration within = java.time.Duration.ofMillis(root.equals("/stall") ? 300 : 10_000);
				PlanClient client = new PlanClient(new PlanSettings(true, url, PlanSettings.DEFAULT_SITE, "Plan"),
					PlanStub.signer(), within);
				Throwable t = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
					try {
						client.status("pk_test");
						return null;
					} catch (Throwable e) {
						return e;
					}
				}).get(20, java.util.concurrent.TimeUnit.SECONDS);
				PlanClient.Failure f = assertInstanceOf(PlanClient.Failure.class, t, root);
				// Late is unreachable, to be tried again; too long is an answer Tau can't read.
				assertEquals(root.equals("/stall"), f.unreachable(), root);
			}
		} finally {
			release.countDown();
			server.stop(0);
		}
	}

	/** An answer over the cap that arrives slowly, in pieces, is too long: the cap decides, not how long it took. */
	@Test
	void anAnswerOverTheCapThatArrivesSlowlyIsTooLong() throws Exception {
		java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
		com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer
			.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
		server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
		server.createContext("/", x -> {
			x.getRequestBody().readAllBytes();
			x.sendResponseHeaders(200, 0);
			java.io.OutputStream o = x.getResponseBody();
			byte[] chunk = new byte[64 * 1024];
			java.util.Arrays.fill(chunk, (byte) ' ');
			try {
				// One piece more than the cap holds, each sent on its own after a pause, then held open.
				for (int i = 0; i <= PlanClient.MAX_ANSWER / chunk.length; i++) {
					o.write(chunk);
					o.flush();
					Thread.sleep(10);
				}
				release.await();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			x.close();
		});
		server.start();
		try {
			PlanClient client = new PlanClient(new PlanSettings(true, "http://127.0.0.1:" + server.getAddress().getPort(),
				PlanSettings.DEFAULT_SITE, "Plan"), PlanStub.signer(), java.time.Duration.ofSeconds(10));
			PlanClient.Failure f = assertThrows(PlanClient.Failure.class, () -> client.status("pk_test"));
			assertEquals(false, f.unreachable(), "an answer Tau can't read, not one to try again");
		} finally {
			release.countDown();
			server.stop(0);
		}
	}
}
