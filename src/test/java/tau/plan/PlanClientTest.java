package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;

import org.junit.jupiter.api.Test;

import convex.auth.jwt.JWT;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.lang.RT;

/** The plan client's wire: each call's identity token, what Tau learns from a refusal, and failures. */
class PlanClientTest {

	/** A clock that is wrong by {@code by}. */
	static Clock off(Duration by) {
		return Clock.offset(Clock.systemUTC(), by);
	}

	private static PlanClient client(PlanStub stub, PlanClient.Signer signer, Clock clock) {
		return new PlanClient(new PlanSettings(true, stub.url(), PlanSettings.DEFAULT_SITE, "Plan"), signer,
			PlanClient.ANSWER_TIMEOUT, clock);
	}

	private static PlanClient client(PlanStub stub) {
		return client(stub, PlanStub.signer(), Clock.systemUTC());
	}

	@Test
	void aCallCarriesATokenTheUsersKeySignedForThatOneUse() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/link/start", 200,
				"{\"code\":\"K7QM3D\",\"checkoutUrl\":\"https://x/link/K7QM3D\",\"expiresAt\":\"2027-01-14T09:15:00Z\",\"fingerprint\":\"8F2A-41C9\"}");
			PlanClient.Signer signer = PlanStub.signer();
			PlanClient.Started s = client(stub, signer, Clock.systemUTC()).start();
			assertEquals("K7QM3D", s.code());
			assertEquals("8F2A-41C9", s.fingerprint());

			PlanStub.Request r = stub.requests.get(0);
			// The claims exactly as the service's SIGN_IN.md lists them, and no other.
			AMap<AString, ACell> claims = JWT.verifyPublic(Strings.create(r.token()), signer.keyPair().getAccountKey());
			assertNotNull(claims, "signed with the Home's key");
			assertEquals(java.util.Set.of("sub", "iss", "aud", "scope", "iat", "exp"),
				claims.keySet().stream().map(Object::toString).collect(java.util.stream.Collectors.toSet()));
			assertEquals(signer.userDid(), RT.getIn(claims, "sub").toString());
			assertEquals(signer.userDid(), RT.getIn(claims, "iss").toString());
			assertEquals(PlanTokens.audience(stub.url()), RT.getIn(claims, "aud").toString());
			assertEquals("plan/manage", RT.getIn(claims, "scope").toString());
			assertEquals(300, PlanStub.seconds(claims, "exp") - PlanStub.seconds(claims, "iat"));
			String header = new String(java.util.Base64.getUrlDecoder().decode(r.token().split("\\.")[0]), StandardCharsets.UTF_8);
			assertTrue(header.contains("\"" + signer.userDid() + "#z6Mk"), "the key is named: " + header);
		}
	}

	@Test
	void theAudienceIsTheServicesOwnName() {
		assertEquals("did:web:plan.covia.ai", PlanTokens.audience("https://plan.covia.ai"));
		assertEquals("did:web:plan.covia.ai", PlanTokens.audience("https://Plan.Covia.ai:443/"));
		assertEquals("did:web:localhost%3A8090", PlanTokens.audience("http://localhost:8090"));
	}

	@Test
	void eachCallHasATokenForItsOwnUse() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 200, PlanStub.status("active", 62));
			stub.answer("/v1/models", 200, "{\"models\":[]}");
			PlanClient client = client(stub);
			PlanStatus s = client.status();
			assertEquals(PlanStatus.State.ACTIVE, s.state());
			assertEquals(62, s.monthPercent());
			assertEquals(1, s.models().size());
			String token = client.acceptedModelToken(Duration.ofHours(3));
			assertEquals("model/use", RT.getIn(stub.requests.get(1).claims(), "scope").toString());
			assertEquals(token, stub.requests.get(1).token(), "the token handed back is the one the service accepted");
			assertEquals(Duration.ofHours(3), client.tokens().span(token, PlanTokens.MODEL_USE).lifetime());
			assertNull(client.tokens().span(token, PlanTokens.PLAN_MANAGE));
		}
	}

	@Test
	void aWrongClockIsPutRightFromTheServicesAnswer() throws Exception {
		for (Duration by : new Duration[] { Duration.ofHours(1), Duration.ofHours(-1), Duration.ofDays(400), Duration.ofDays(-400) }) {
			try (PlanStub stub = new PlanStub()) {
				stub.answer("/v1/plan", 200, PlanStub.status("active", 1));
				stub.answer("/v1/models", 200, "{\"models\":[]}");
				PlanClient client = client(stub, PlanStub.signer(), off(by));
				client.acceptedModelToken(Duration.ofDays(1));
				client.status();
				assertTrue(stub.count.get() <= 3, "put right once, then remembered: " + by);
				assertTrue(client.tokens().ahead().plus(by).abs().compareTo(Duration.ofSeconds(5)) < 0);
			}
		}
	}

	@Test
	void aShorterLimitAtTheServiceIsFollowed() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/models", 200, "{\"models\":[]}");
			stub.maxSeconds = 3600;
			PlanClient client = client(stub);
			String token = client.acceptedModelToken(Duration.ofDays(1));
			assertEquals(Duration.ofHours(1), client.tokens().span(token, PlanTokens.MODEL_USE).lifetime());
		}
	}

	@Test
	void aRefusalAskingForAnotherAudienceOrScopeIsNotFollowed() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.wantsAudience = "did:web:another.example";
			PlanClient.Failure f = assertThrows(PlanClient.Failure.class, client(stub)::status);
			assertTrue(f.tokenRefused());
			assertEquals(1, stub.count.get(), "no token was written for the other service");
		}
		PlanTokens tokens = new PlanTokens(new PlanSettings(true, "https://plan.example", PlanSettings.DEFAULT_SITE, "Plan"),
			PlanStub.signer(), Clock.systemUTC());
		java.util.Map<String, Object> refusal = java.util.Map.of("newTokenHelps", true, "audience", "did:web:plan.example",
			"scope", "plan/manage", "maxSeconds", 60L);
		assertFalse(tokens.learn(refusal, "model/use"), "a model call never gets a token that manages the plan");
		assertTrue(tokens.learn(refusal, "plan/manage"));
	}

	@Test
	void aTokenRefusedTwiceIsNotTriedForEver() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.refuseAll = true;
			PlanClient.Failure f = assertThrows(PlanClient.Failure.class, client(stub)::status);
			assertTrue(f.tokenRefused());
			assertEquals(2, stub.count.get());
			for (PlanStub.Request r : stub.requests) assertFalse(f.getMessage().contains(r.token()), "no token in a message");
		}
	}

	@Test
	void aRefusalCarriesItsStatusAndCode() throws Exception {
		try (PlanStub stub = new PlanStub()) {
			stub.answer("/v1/plan", 404, "{\"error\":{\"code\":\"plan_not_found\",\"message\":\"plan_not_found: x\"}}");
			PlanClient.Failure f = assertThrows(PlanClient.Failure.class, client(stub)::status);
			assertEquals(404, f.status);
			assertEquals("plan_not_found", f.code);
			assertFalse(f.unreachable());
			assertFalse(f.tokenRefused());
			assertEquals(1, stub.count.get());
		}
	}

	@Test
	void anUnreachableServiceIsSaidSo() {
		PlanClient client = new PlanClient(new PlanSettings(true, "http://127.0.0.1:1", PlanSettings.DEFAULT_SITE, "Plan"),
			PlanStub.signer());
		PlanClient.Failure f = assertThrows(PlanClient.Failure.class, () -> client.status());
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
				// The long answer ends at the size cap, so no deadline may decide it: the megabyte
				// usually takes 20 ms, but now and then arrives 300 ms or more late.
				java.time.Duration within = root.equals("/stall") ? java.time.Duration.ofMillis(300) : java.time.Duration.ofMinutes(1);
				PlanClient client = new PlanClient(new PlanSettings(true, url, PlanSettings.DEFAULT_SITE, "Plan"),
					PlanStub.signer(), within, Clock.systemUTC());
				Throwable t = java.util.concurrent.CompletableFuture.supplyAsync(() -> {
					try {
						client.status();
						return null;
					} catch (Throwable e) {
						return e;
					}
				}, work -> Thread.ofVirtual().start(work)).get(2, java.util.concurrent.TimeUnit.MINUTES);
				PlanClient.Failure f = assertInstanceOf(PlanClient.Failure.class, t, root);
				// Late is unreachable, to be tried again; too long is an answer Tau can't read.
				assertEquals(root.equals("/stall"), f.unreachable(), root);
			}
		} finally {
			release.countDown();
			server.stop(0);
		}
	}
}
