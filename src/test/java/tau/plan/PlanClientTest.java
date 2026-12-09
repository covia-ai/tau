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
}
