package tau.plan;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.venue.Config;
import covia.venue.RequestContext;
import tau.AppConfig;
import tau.EmbeddedVenue;
import tau.Identity;
import tau.SharedVenue;

/**
 * Included-model calls as a real venue makes them, against the stand-in plan
 * service: the sign-in each carries, and which card each failure gets. The
 * card is read from the failure's words, which are Covia's, so a change in
 * them fails here rather than leaving the chat with "Something went wrong".
 */
class IncludedModelCallTest {

	private static final String CHAT = "/v1/tau/chat/completions";
	private static final String REPLY = """
		{"id":"gen-1","object":"chat.completion","created":1,"model":"m","choices":[{"index":0,
		 "message":{"role":"assistant","content":"pong"},"finish_reason":"stop"}],
		 "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}""";

	private static Path home;
	private static EmbeddedVenue venue;
	private static PlanStub stub;
	private static String user;
	private static PlanState state;
	private static int agents;

	@BeforeAll
	static void boot() throws Exception {
		home = Files.createTempDirectory("tau-included-models");
		stub = new PlanStub();
		// The venue refuses this computer's own addresses unless its owner names them (CONFIGURATION.md, plan).
		AMap<AString, ACell> config = SharedVenue.config(home);
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS,
			adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("127.0.0.1")))));
		user = Identity.of("plan-owner").userDID(venue.did());

		PlanStub.Memory cache = PlanStub.Memory.linked(PlanStub.status("active", 1));
		state = new PlanState(settings(), new PlanClient(settings(), PlanStub.signer()), new PlanState.TokenStore() {
			public String read() {
				return venue.engine().resolveSecret(IncludedModels.TOKEN_REF, RequestContext.of(Strings.create(user)));
			}

			public boolean store(String token) {
				venue.secrets(user, true).store(PlanState.TOKEN_SECRET, token, venue.secretKey());
				return true;
			}

			public void delete() {
				throw new UnsupportedOperationException();
			}
		}, cache);
		state.setTokenHours(1);
	}

	@AfterAll
	static void stop() throws Exception {
		if (venue != null) venue.close();
		if (stub != null) stub.close();
		try (var paths = Files.walk(home)) {
			for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
		}
	}

	@BeforeEach
	void working() {
		stub.cut = false;
		stub.requests.clear();
	}

	private static PlanSettings settings() {
		return new PlanSettings(true, stub.url(), PlanSettings.DEFAULT_SITE, "Plan");
	}

	/** Sends a message to a new agent on an included model: a failed turn stops the agent it failed in. */
	private static String chat() throws Exception {
		String id = "included-" + ++agents;
		String model = IncludedModels.modelOp("anthropic/claude-haiku-5.5");
		run("v/ops/agent/create", Maps.of("agentId", id, "config", IncludedModels.apply(
			Maps.of("operation", AppConfig.DEFAULT_OPERATION, "systemPrompt", "Answer."), model, settings())));
		return String.valueOf(RT.getIn(run("v/ops/agent/chat", Maps.of("agentId", id, "message", "ping")), "response"));
	}

	private static ACell run(String op, AMap<AString, ACell> input) throws Exception {
		return venue.clientAs(user).invoke(op, input).get(30, TimeUnit.SECONDS).future().get(30, TimeUnit.SECONDS);
	}

	/** The code of the card a chat's failure gets. */
	private static String card() {
		ExecutionException e = assertThrows(ExecutionException.class, IncludedModelCallTest::chat);
		StringBuilder text = new StringBuilder();
		for (Throwable t = e; t != null; t = t.getCause()) text.append(t.getMessage()).append('\n');
		String code = PlanRefusal.classify(text.toString(), true);
		assertNotNull(PlanRefusal.of(code, null, null, null, java.time.ZoneOffset.UTC), "no card for: " + text);
		return code;
	}

	@Test
	void aChatSignsInWithTheTokenForModelCallsAlone() throws Exception {
		stub.answer(CHAT, 200, REPLY);
		assertEquals("pong", chat());
		PlanStub.Request r = stub.requests.get(0);
		assertEquals(CHAT, r.path());
		assertEquals("model/use", RT.getIn(r.claims(), "scope").toString());
	}

	/**
	 * OpenRouter files calls that name an app under it, for anyone to see. The
	 * plan service alone may name one, so a call on the owner's own key never does.
	 */
	@Test
	void aCallOnTheOwnersOwnOpenRouterKeyNamesNoApp() throws Exception {
		stub.answer(CHAT, 200, REPLY);
		venue.secrets(user, true).store("OWN_ROUTER_KEY", "made-up", venue.secretKey());
		try {
			run(IncludedModels.OPERATION, Maps.of("model", "vendor/model", "url", settings().modelBase(), "apiKey", "s/OWN_ROUTER_KEY",
				"messages", Vectors.of(Maps.of("role", "user", "content", "ping"))));
		} catch (ExecutionException e) {
			// The stand-in refuses the key: only what was sent counts here
		}
		assertEquals("Bearer made-up", stub.headers.getFirst("Authorization"));
		for (String name : stub.headers.keySet()) {
			String n = name.toLowerCase(java.util.Locale.ROOT);
			assertFalse(n.contains("referer") || n.contains("title") || n.startsWith("x-openrouter"), name);
		}
	}

	@Test
	void eachRefusalReachesTheChatAsItsOwnCard() {
		Map<String, Integer> refusals = new LinkedHashMap<>();
		refusals.put(PlanRefusal.LIMIT, 402);
		refusals.put(PlanRefusal.DAILY_LIMIT, 402);
		refusals.put(PlanRefusal.INACTIVE, 402);
		refusals.put(PlanRefusal.PAUSED, 402);
		refusals.put(PlanRefusal.MODEL_NOT_INCLUDED, 403);
		refusals.put(PlanRefusal.NOT_FOUND, 404);
		refusals.put(PlanRefusal.RATE_LIMITED, 429);
		refusals.put(PlanRefusal.UNAVAILABLE, 500);
		refusals.put(PlanRefusal.UPSTREAM_UNAVAILABLE, 503);
		refusals.put(PlanRefusal.BAD_REQUEST, 400);
		refusals.put(PlanRefusal.CALL_RUNNING, 409);
		refusals.put(PlanRefusal.CALL_ALREADY_CHARGED, 409);
		refusals.forEach((code, status) -> {
			stub.answer(CHAT, status, "{\"error\":{\"code\":\"" + code + "\",\"message\":\"" + code + ": x\",\"metadata\":{}}}");
			assertEquals(code, card());
		});
	}

	@Test
	void aRefusedTokenIsReadAsOne() {
		stub.refuseAll(true);
		try {
			assertTrue(PlanRefusal.isToken(card()));
		} finally {
			stub.refuseAll(false);
		}
	}

	@Test
	void aConnectionThatDropsHasItsOwnCard() {
		stub.cut = true;
		assertEquals(PlanRefusal.CONNECTION_DROPPED, card());
	}
}
