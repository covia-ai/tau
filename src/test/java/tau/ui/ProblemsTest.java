package tau.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.ConnectException;
import java.util.concurrent.CompletionException;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import covia.adapter.LangChainAdapter;
import covia.adapter.agent.AbstractLLMAdapter;
import covia.adapter.agent.CannotContinueException;
import covia.api.Fields;
import covia.exception.AuthException;
import covia.exception.CapabilityDeniedException;
import covia.exception.ConfigurationException;
import covia.exception.InvalidInputException;
import covia.exception.JobFailedException;
import covia.exception.ModelDeclinedException;
import covia.exception.ResponseException;
import covia.exception.RuleRefusedException;
import covia.exception.UnavailableException;
import covia.venue.Engine;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.ContentFilteredException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import tau.ExpectedLogs;
import tau.FailureCode;

/**
 * Failures mapped to what happened, what to try, and where the log line is:
 * the common ones each get their own kind, a refusal shows only the refused
 * ability and resource and never the caller's other rights (not in the
 * message, not in Details), and a key in the raw text is masked.
 */
class ProblemsTest {

	@Test
	void aLinkedAgentsFailureIsItsOwnNotTheModels() {
		// What the far agent says of its own model or time limit is not this computer's to fix.
		Problems.Problem gaveUp = Problems.classify("Remote task FAILED: LLM call timed out after 50s");
		assertEquals(Problems.Kind.LINKED_AGENT, gaveUp.kind());
		assertFalse(gaveUp.tryThis().contains("Settings"), gaveUp.tryThis());
		Problems.Problem key = Problems.classify("Remote SendMessage failed: HTTP 401");
		assertEquals(Problems.Kind.LINKED_AGENT, key.kind());
		assertTrue(key.tryThis().contains("Replace the key"), key.tryThis());
		Problems.Problem busy = Problems.classify("Remote agent rejected the message: {\"message\":\"Task not found\",\"code\":-32001}");
		assertEquals(Problems.Kind.LINKED_AGENT, busy.kind());
		assertTrue(busy.tryThis().contains("once it has answered"), busy.tryThis());
		assertEquals(busy.what(), Problems.classify("Job has no agent interaction accepting messages").what());
		assertTrue(Problems.classify("Remote agent did not acknowledge the message (HTTP 504)").what().contains("may or may not"));
		assertEquals(Problems.Kind.LINKED_AGENT,
			Problems.classify("Remote task FAILED: Capability denied: requires crud/write on w/x").kind(), "its refusal, not this computer's");
		// Covia's codes say how far a message got: whether sending again is safe.
		Problems.Problem unsent = Problems.classify("Could not connect to the A2A agent at https://agents.example.org, so it did "
			+ "not receive the message; check that it is running and retry", new tau.FailureCode("a2a:not-sent", null));
		assertEquals(Problems.Kind.LINKED_AGENT, unsent.kind());
		assertEquals(Problems.SEND_AGAIN, unsent.tryThis());
		assertEquals(Problems.CHECK_FIRST, Problems.classify("The agent at https://agents.example.org did not confirm this message, "
			+ "so it may have received it; it will not be sent again, so check with the agent before you repeat it",
			new tau.FailureCode("a2a:no-response", null)).tryThis());
		// A model's and a tool server's codes end the same way and are not an agent's.
		assertEquals(Problems.Kind.MODEL_TOO_SLOW,
			Problems.classify("LLM call timed out after 50s", new tau.FailureCode("model:no-response", null)).kind());
		assertNotEquals(Problems.Kind.LINKED_AGENT, Problems.classify("x", new tau.FailureCode("mcp:no-response", null)).kind());
		Problems.Problem unknown = Problems.classify("Remote SendMessage error: {\"message\":\"no such conversation\"}");
		assertEquals(Problems.Kind.LINKED_AGENT, unknown.kind());
		assertTrue(unknown.tryThis().contains("start a new chat"), unknown.tryThis());
		assertEquals(Problems.Kind.MODEL_TOO_SLOW, Problems.classify("LLM call timed out after 50s").kind(), "the owner's own model keeps its advice");
	}

	@Test
	void theCommonFailuresEachGetTheirOwnKind() {
		assertEquals(Problems.Kind.MODEL_AUTH, Problems.classify("HTTP 401: {\"error\":{\"type\":\"authentication_error\","
			+ "\"message\":\"invalid x-api-key\"}}").kind());
		assertEquals(Problems.Kind.QUOTA, Problems.classify("429 You exceeded your current quota, please check your plan "
			+ "and billing details").kind(), "out of quota, not just busy");
		assertEquals(Problems.Kind.QUOTA, Problems.classify("Your credit balance is too low to access the API").kind());
		assertEquals(Problems.Kind.RATE_LIMITED, Problems.classify("429 Too Many Requests").kind());
		assertEquals(Problems.Kind.MODEL_NOT_FOUND, Problems.classify("404 not_found_error: model: claude-9").kind());
		assertEquals(Problems.Kind.MODEL_NOT_FOUND,
			Problems.classify("Cannot resolve operation: v/models/anthropic/claude-9").kind());
		assertEquals(Problems.Kind.NO_KEY, Problems.classify("API key for anthropic is missing").kind());
		assertEquals(Problems.Kind.VENUE_NOT_READY, Problems.classify("The venue is not ready yet").kind());
		assertEquals(Problems.Kind.TOOL_FAILED, Problems.classify("Tool call failed: file_read").kind());
		assertEquals(Problems.Kind.NETWORK, Problems.classify("java.net.UnknownHostException: api.anthropic.com").kind());
		assertEquals(Problems.Kind.PROVIDER_DOWN, Problems.classify("503 Service Unavailable").kind());
		assertEquals(Problems.Kind.OTHER, Problems.classify("Widget sprocket misaligned").kind());
		for (Problems.Kind k : Problems.Kind.values()) {
			// every kind says what happened and what to try
			Problems.Problem p = Problems.classify(sample(k));
			assertFalse(p.what().isBlank() || p.tryThis().isBlank(), k.toString());
			assertTrue(p.where().contains(Problems.LOG), "and where the log is");
		}
	}

	@Test
	void thePlansRefusalsAreThePlansKindInTheCardsWords() {
		String raw = "Job failed: LLM call failed: (HTTP 402, plan_limit_reached: Monthly limit)";
		Problems.Problem p = Problems.classify(raw);
		assertEquals(Problems.Kind.PLAN, p.kind());
		assertTrue(p.calm(), "a limit is the plan doing its job, not a fault");
		assertEquals(tau.plan.PlanRefusal.of(tau.plan.PlanRefusal.LIMIT, null, null, null, java.time.ZoneOffset.UTC).text(),
			p.line(), "the same words as the chat's card");
		assertEquals(Problems.Kind.PLAN, Problems.classify("(HTTP 503, plan_upstream_unavailable: x)").kind(),
			"never the provider's own 503");
		assertEquals(Problems.Kind.PLAN,
			Problems.classify("API key not found for provider 'openrouter' at s/TAU_PLAN_TOKEN").kind(), "never No key");
	}

	@Test
	void aModelThatTookTooLongIsNotTheNetwork() {
		assertEquals(Problems.Kind.MODEL_TOO_SLOW, Problems.classify(
			AbstractLLMAdapter.LLM_TIMEOUT_PREFIX + "120000ms").kind());
		for (String lost : java.util.List.of(LangChainAdapter.REPLY_CUT_SHORT, LangChainAdapter.PROVIDER_CONNECTION_LOST)) {
			assertEquals(Problems.Kind.CONNECTION_LOST, Problems.classify(lost.formatted("anthropic", "claude-x")).kind());
		}
		assertEquals(Problems.Kind.NETWORK, Problems.classify("connect timed out").kind());
	}

	@Test
	void aRefusalShowsOnlyTheRefusedAbilityAndResource() {
		String raw = "Capability denied: requires secret/use on did:key:z6MkVenue:u:sam/s/MODEL_PROVIDER_KEY. "
			+ "Your capabilities are: invoke on v/ops/, crud/read on w/, agent/request on g/Tau, secret/extract on s/";
		Problems.Problem p = Problems.classify(raw);
		assertEquals(Problems.Kind.REFUSED, p.kind());
		assertEquals("secret/use", p.ability());
		assertEquals("s/MODEL_PROVIDER_KEY", p.resource(), "the path, not the owner's identity");
		for (String shown : new String[] { p.what(), p.tryThis(), p.details(), p.line() }) {
			assertFalse(shown.contains("Your capabilities"), shown);
			assertFalse(shown.contains("agent/request") || shown.contains("secret/extract") || shown.contains("crud/read"),
				"no other rights: " + shown);
		}
		assertTrue(p.calm(), "a refusal is calm, never the error colour");
		assertFalse(Problems.classify("401 Unauthorized").calm(), "a refused model key is a fault");
		assertTrue(p.line().contains("secret/use"), "the refused ability is named: " + p.line());
		Problems.Problem room = Problems.classify("This request may not post in room ci-watch");
		assertEquals("social/room/post", room.ability());
		assertEquals("room ci-watch", room.resource());
		try (var logs = ExpectedLogs.warn(Problems.class, "problem")) {
			Problems.Problem typed = Problems.describe(new CompletionException(new AuthException("Capability denied: "
				+ "requires invoke on v/ops/claudecode/run. Your capabilities are: invoke on v/ops/covia/read")));
			assertEquals(Problems.Kind.REFUSED, typed.kind());
			assertEquals("invoke", typed.ability());
			assertFalse(typed.details().contains("covia/read"));
			Problems.Problem again = Problems.describe(new AuthException("Capability denied: requires invoke on v/ops/x"));
			assertNotEquals(typed.where(), again.where(), "each names its own log line");
			assertNotEquals(Problems.classify("Capability denied: requires invoke on v/ops/x").where(), again.where(),
				"which an unlogged description has none of");
		}
	}

	@Test
	void keysInTheRawTextAreMaskedAndTheTypeStillCounts() {
		Problems.Problem p = Problems.classify("401 invalid x-api-key sk-ant-api03-abcdefghijklmnopqrstuvwxyz");
		assertFalse(p.details().contains("abcdefghijklmnop"), p.details());
		try (var logs = ExpectedLogs.warn(Problems.class, "problem")) {
			assertEquals(Problems.Kind.NETWORK, Problems.describe(new ConnectException()).kind(), "no message at all");
		}
	}

	// ------------------------------------------------------------------
	// Model failures in Covia's own words (LangChainAdapter, ProviderStop,
	// AbstractLLMAdapter), as the agent loop hands them on: the operation's
	// failure inside "LLM call failed (op): …", the provider's exception below
	// it. Each is checked as text alone and as the whole cause chain, whose
	// class names (AuthenticationException, ConnectException, …) the older
	// patterns would otherwise catch first.
	// ------------------------------------------------------------------

	private static final String OP = "v/ops/langchain/openrouter";

	@Test
	void aContextTooLongForTheModelIsItsOwnKind() {
		String reason = LangChainAdapter.PROVIDER_CONTEXT_TOO_LARGE.formatted("openrouter", "anthropic/claude-sonnet-5",
			" (HTTP 400: This endpoint's maximum context length is 200000 tokens)");
		String advice = AbstractLLMAdapter.CONTEXT_TOO_LARGE_ADVICE.formatted(OP, 912_345, reason);
		assertEquals(Problems.Kind.CONTEXT_TOO_LONG, Problems.classify(advice).kind());
		assertEquals(Problems.Kind.CONTEXT_TOO_LONG, Problems.classify(reason).kind(), "the operation's own reason too");
		assertEquals(Problems.Kind.CONTEXT_TOO_LONG, described(failedJob(advice,
			new InvalidInputException(reason, new InvalidRequestException("400 Bad Request")))));
	}

	@Test
	void aDeclinedOrModeratedReplyIsItsOwnKind() {
		// ProviderStop is package-private in Covia: its DECLINED format, by hand.
		String declined = "Model provider anthropic declined to answer for model claude-opus-5-5 (refusal, category cyber)";
		assertEquals(Problems.Kind.DECLINED, Problems.classify(declined).kind());
		assertEquals(Problems.Kind.DECLINED, described(new ResponseException(declined,
			new ContentFilteredException("content_filter"))));
		// A 403 is a refused request, never a refused key (providerFailure), and
		// moderation is what sends one back; the provider's words are not matched.
		String moderated = LangChainAdapter.REQUEST_REFUSED.formatted("openrouter", "openai/gpt-5.4-mini",
			" (HTTP 403: Your chosen model requires moderation and your input was flagged)");
		String failed = AbstractLLMAdapter.LLM_CALL_FAILED.formatted(OP, moderated);
		assertEquals(Problems.Kind.DECLINED, Problems.classify(failed).kind());
		assertEquals(Problems.Kind.DECLINED, described(new CannotContinueException(failed,
			new ConfigurationException(moderated, new AuthenticationException("403 Forbidden")))));
	}

	@Test
	void anEmptyAnswerIsItsOwnKind() {
		String empty = "Model provider openrouter gave no answer for model openai/gpt-5.4-mini (error, no content)";
		assertEquals(Problems.Kind.EMPTY_ANSWER, Problems.classify(empty).kind());
		assertEquals(Problems.Kind.EMPTY_ANSWER, described(new ResponseException(empty,
			new InternalServerException("no choices"))), "not the provider's 5xx");
	}

	@Test
	void anUnreachableProviderIsNamedAndOllamaIsItsOwnKind() {
		String unreachable = AbstractLLMAdapter.LLM_CALL_FAILED.formatted("v/ops/langchain/anthropic",
			LangChainAdapter.PROVIDER_UNREACHABLE.formatted("anthropic", "claude-opus-5-5"));
		assertEquals(Problems.Kind.PROVIDER_UNREACHABLE, Problems.classify(unreachable).kind());
		assertEquals(Problems.Kind.PROVIDER_UNREACHABLE, described(new CannotContinueException(unreachable,
			new UnavailableException(unreachable, new RuntimeException(new ConnectException("Connection refused"))))));
		assertEquals("Anthropic", Problems.providerName(unreachable), "the provider as Settings → Models names it");
		assertEquals("acme", Problems.providerName(LangChainAdapter.PROVIDER_UNREACHABLE.formatted("acme", "m1")),
			"one Tau doesn't list, by its id");
		assertEquals(null, Problems.providerName("connection refused"));

		String ollama = AbstractLLMAdapter.LLM_CALL_FAILED.formatted("v/ops/langchain/ollama",
			LangChainAdapter.OLLAMA_UNREACHABLE.formatted("http://localhost:11434"));
		assertEquals(Problems.Kind.OLLAMA_NOT_RUNNING, Problems.classify(ollama).kind());
		assertEquals(Problems.Kind.OLLAMA_NOT_RUNNING, described(new CannotContinueException(ollama,
			new UnavailableException(ollama, new RuntimeException(new ConnectException("Connection refused"))))));
	}

	@Test
	void aModelCallThatOutlastsItsLimitIsSlowNotOffline() {
		String timedOut = AbstractLLMAdapter.LLM_TIMEOUT_PREFIX + "120000ms (" + OP + ")";
		assertEquals(Problems.Kind.MODEL_TOO_SLOW, Problems.classify(timedOut).kind());
		assertEquals(Problems.Kind.MODEL_TOO_SLOW, described(failedJob(timedOut,
			new java.util.concurrent.TimeoutException())));
		assertNotEquals(Problems.Kind.MODEL_TOO_SLOW,
			Problems.classify("Error: tool call timed out after 30000ms").kind(), "a tool's limit is not the model's");
	}

	@Test
	void aProviderThatDidNotAnswerInTimeIsItsOwnKind() {
		String late = AbstractLLMAdapter.LLM_CALL_FAILED.formatted("v/ops/langchain/anthropic",
			LangChainAdapter.PROVIDER_TIMED_OUT.formatted("anthropic", "claude-opus-5-5", ""));
		assertEquals(Problems.Kind.PROVIDER_TIMED_OUT, Problems.classify(late).kind());
		assertEquals(Problems.Kind.PROVIDER_TIMED_OUT, described(new CannotContinueException(late,
			new UnavailableException(late, new dev.langchain4j.exception.TimeoutException(
				new java.net.http.HttpConnectTimeoutException("HTTP connect timed out"))))), "not the network line");
		assertEquals("Anthropic", Problems.named(late).provider());
	}

	@Test
	void anUnreadableResponseIsItsOwnKind() {
		String unreadable = LangChainAdapter.MALFORMED_RESPONSE.formatted("openrouter", "openai/gpt-5.4-mini");
		assertEquals(Problems.Kind.UNREADABLE_ANSWER, Problems.classify(unreadable).kind());
		assertEquals(Problems.Kind.UNREADABLE_ANSWER, described(new ResponseException(unreadable,
			new dev.langchain4j.exception.JsonReadException("Unexpected character", new java.io.IOException("bad json")))));
	}

	@Test
	void aModelTheProviderDoesNotHaveIsNamedAndOllamaSaysToPullIt() {
		String gone = AbstractLLMAdapter.LLM_CALL_FAILED.formatted("v/ops/langchain/anthropic",
			LangChainAdapter.MODEL_NOT_FOUND.formatted("anthropic", "claude-opus-5",
				" (HTTP 404, not_found_error: model: claude-opus-5)"));
		assertEquals(Problems.Kind.MODEL_NOT_FOUND, Problems.classify(gone).kind());
		assertEquals(Problems.Kind.MODEL_NOT_FOUND, described(new CannotContinueException(gone,
			new ConfigurationException(gone, new dev.langchain4j.exception.ModelNotFoundException("404")))));
		Problems.Named named = Problems.named(gone);
		assertEquals("Anthropic", named.provider());
		assertEquals("Claude Opus 5 (previous)", named.model(), "a listed model as Settings → Models names it");
		assertEquals("acme-9", Problems.named(LangChainAdapter.MODEL_NOT_FOUND.formatted("openai", "acme-9", "")).model(),
			"an unlisted one by its id");
		assertEquals(null, Problems.named("unknown model"));

		String unpulled = LangChainAdapter.MODEL_NOT_FOUND.formatted("ollama", "llama3.3:70b",
			" (HTTP 404: model \"llama3.3:70b\" not found, try pulling it first)");
		assertEquals(Problems.Kind.OLLAMA_MODEL_MISSING, Problems.classify(unpulled).kind());
		assertEquals("llama3.3:70b", Problems.named(unpulled).modelId(), "the id ollama pull takes");
	}

	@Test
	void coviaFramedFailuresKeepTheirOlderKinds() {
		assertEquals(Problems.Kind.QUOTA, Problems.classify(LangChainAdapter.REQUEST_REFUSED.formatted("anthropic",
			"claude-opus-5-5", " (HTTP 400, invalid_request_error: Your credit balance is too low)")).kind());
		assertEquals(Problems.Kind.MODEL_AUTH, Problems.classify(LangChainAdapter.CALLER_KEY_REFUSED.formatted("anthropic",
			"claude-opus-5-5", " (HTTP 401, authentication_error: invalid x-api-key)")).kind());
		assertEquals(Problems.Kind.RATE_LIMITED, Problems.classify(LangChainAdapter.PROVIDER_RATE_LIMITED.formatted(
			"anthropic", "claude-opus-5-5", " (HTTP 429)")).kind());
		assertEquals(Problems.Kind.MODEL_AUTH, Problems.classify(LangChainAdapter.REQUEST_REFUSED.formatted("acme",
			"m1", " (HTTP 403: invalid api key)")).kind(), "a 403 that says the key is wrong");
	}

	@Test
	void onlyCoviasCapabilityRefusalReadsAsARefusal() {
		String provider = LangChainAdapter.REQUEST_REFUSED.formatted("openrouter", "openai/gpt-5.4-mini",
			" (HTTP 400: this model requires tools on every request)");
		assertNotEquals(Problems.Kind.REFUSED, Problems.classify(provider).kind(), "the provider's words");
		assertNotEquals(Problems.Kind.REFUSED, Problems.classify(LangChainAdapter.REQUEST_REFUSED.formatted("openrouter",
			"openai/gpt-5.4-mini", " (HTTP 403: Your chosen model requires moderation on input)")).kind());
		assertEquals(Problems.Kind.DECLINED, Problems.classify(LangChainAdapter.REQUEST_REFUSED.formatted("openrouter",
			"openai/gpt-5.4-mini", " (HTTP 403: This request is not permitted by the model's policy)")).kind());
		Problems.Problem gate = Problems.classify("Capability denied by gate: v/ops/x refused. The grant covering invoke "
			+ "on v/ops/y is conditional on its gate operation succeeding.");
		assertEquals(Problems.Kind.REFUSED, gate.kind());
		// Covia's own refusals keep their kind and their ability, whatever wraps them.
		Problems.Problem key = Problems.classify(AbstractLLMAdapter.LLM_CALL_FAILED.formatted(OP,
			"Capability denied: requires secret/use on did:key:z6MkVenue:u:sam/s/OPENROUTER_API_KEY. Your capabilities are: x"));
		assertEquals(Problems.Kind.REFUSED, key.kind());
		assertEquals("secret/use", key.ability());
		Problems.Problem sudo = Problems.classify(Engine.SUDO_DENIED.formatted("did:key:z6MkVenue:u:bob"));
		assertEquals(Problems.Kind.REFUSED, sudo.kind());
		assertEquals("admin/sudo", sudo.ability());
		Problems.Problem admin = Problems.classify(Engine.VENUE_AUTHORITY_DENIED + ": requires admin/users on "
			+ "did:key:z6MkVenue/users from the venue");
		assertEquals(Problems.Kind.REFUSED, admin.kind());
		assertEquals("admin/users", admin.ability());
		assertEquals(Problems.Kind.REFUSED,
			Problems.classify("Cross-user DLFS access is not permitted for 'write' on another user's drive").kind());
	}

	@Test
	void aMissingAnthropicKeySaysWhereAnEnvironmentKeyReaches() {
		String missing = AbstractLLMAdapter.LLM_CALL_FAILED.formatted("v/ops/langchain/anthropic",
			"API key not found for provider 'anthropic' at s/ANTHROPIC_API_KEY");
		Function<String, String> set = name -> "ANTHROPIC_API_KEY".equals(name) ? "sk-ant-api03-x" : null;
		Function<String, String> unset = name -> null;
		Function<String, String> blank = name -> " ";
		Problems.Problem withEnv = Problems.classify(missing, null, FailureCode.NONE, null, set);
		assertEquals(Problems.Kind.NO_KEY, withEnv.kind());
		assertTrue(withEnv.tryThis().contains(Problems.ENV_KEY_REACH), withEnv.tryThis());
		assertFalse(Problems.classify(missing, null, FailureCode.NONE, null, unset).tryThis().contains(Problems.ENV_KEY_REACH));
		assertFalse(Problems.classify(missing, null, FailureCode.NONE, null, blank).tryThis().contains(Problems.ENV_KEY_REACH));
		assertFalse(Problems.classify("API key not found for provider 'openai' at s/OPENAI_API_KEY", null, FailureCode.NONE, null, set)
			.tryThis().contains(Problems.ENV_KEY_REACH), "another provider's key");
	}

	@Test
	void aCodeDecidesTheKindWhateverTheWordsSay() {
		assertEquals(Problems.Kind.NO_KEY, model(LangChainAdapter.NOT_SENT, LangChainAdapter.REASON_NO_KEY));
		assertEquals(Problems.Kind.MODEL_AUTH, model(LangChainAdapter.PROVIDER_ERROR, LangChainAdapter.REASON_KEY_REFUSED));
		assertEquals(Problems.Kind.CONTEXT_TOO_LONG, model(LangChainAdapter.PROVIDER_ERROR, LangChainAdapter.REASON_CONTEXT));
		assertEquals(Problems.Kind.RATE_LIMITED, model(LangChainAdapter.PROVIDER_ERROR, LangChainAdapter.REASON_RATE_LIMITED));
		assertEquals(Problems.Kind.MODEL_NOT_FOUND, model(LangChainAdapter.PROVIDER_ERROR, LangChainAdapter.REASON_NO_MODEL));
		assertEquals(Problems.Kind.DECLINED, Problems.classify("odd", new FailureCode(ModelDeclinedException.CODE, null)).kind());
		assertEquals(Problems.Kind.OLLAMA_MODEL_MISSING, Problems.classify("odd", new FailureCode(LangChainAdapter.PROVIDER_ERROR,
			Maps.of(Fields.PROVIDER, "ollama", Fields.MODEL, "qwen3:8b", Fields.REASON, LangChainAdapter.REASON_NO_MODEL))).kind());
	}

	@Test
	void anAccountOutOfCreditIsNotARateLimit() {
		AMap<AString, ACell> limited = Maps.of(Fields.PROVIDER, "openai", Fields.MODEL, "m1", Fields.REASON,
			LangChainAdapter.REASON_RATE_LIMITED);
		assertEquals(Problems.Kind.QUOTA, Problems.classify("429, retry after 20 s", new FailureCode(LangChainAdapter.PROVIDER_ERROR,
			limited.assoc(Fields.PROVIDER_CODE, Strings.create("insufficient_quota")))).kind());
		assertEquals(Problems.Kind.QUOTA, Problems.classify("Your credit balance is too low",
			new FailureCode(LangChainAdapter.PROVIDER_ERROR, limited)).kind(), "a provider that only says so in words");
		assertEquals(Problems.Kind.QUOTA, Problems.classify("odd", new FailureCode(LangChainAdapter.PROVIDER_ERROR,
			Maps.of(Fields.HTTP_STATUS, 402))).kind());
	}

	@Test
	void aCodeThatSaysNoMoreLeavesItToTheWords() {
		String unreachable = LangChainAdapter.PROVIDER_UNREACHABLE.formatted("anthropic", "claude-opus-5-5");
		assertEquals(Problems.Kind.PROVIDER_UNREACHABLE, Problems.classify(unreachable, new FailureCode(LangChainAdapter.NOT_SENT,
			Maps.of(Fields.PROVIDER, "anthropic", Fields.MODEL, "claude-opus-5-5"))).kind());
		assertEquals(Problems.Kind.RATE_LIMITED, Problems.classify("429", new FailureCode("other:code", null)).kind());
		String plan = "(HTTP 402, plan_limit_reached: x)";
		assertEquals(Problems.Kind.PLAN, Problems.classify(plan, new FailureCode(LangChainAdapter.PROVIDER_ERROR,
			Maps.of(Fields.HTTP_STATUS, 402))).kind(), "the plan's refusal keeps its card's words");
	}

	@Test
	void aRefusalsCodeNamesWhatWasRefusedAndARulesRefusalIsItsOwn() {
		AString key = Strings.create("did:key:z6MkVenue:u:sam/s/OPENAI_API_KEY"), use = Strings.create("secret/use");
		try (var logs = ExpectedLogs.warn(Problems.class, "problem")) {
			Problems.Problem denied = Problems.describe(new CompletionException(
				new CapabilityDeniedException("worded another way", key, use, null)));
			assertEquals(Problems.Kind.REFUSED, denied.kind());
			assertEquals("secret/use", denied.ability());
			assertEquals("s/OPENAI_API_KEY", denied.resource());
			Problems.Problem rule = Problems.describe(new RuleRefusedException("worded another way", key, use, null));
			assertEquals(Problems.Kind.REFUSED, rule.kind());
			assertEquals("s/OPENAI_API_KEY", rule.resource());
			assertNotEquals(denied.tryThis(), rule.tryThis(), "a permission won't lift a rule");
		}
		Problems.Problem bare = Problems.classify("odd", new FailureCode(CapabilityDeniedException.CODE, null));
		assertEquals(Problems.Kind.REFUSED, bare.kind());
		assertEquals(null, bare.resource());
	}

	@Test
	void aRefusalsFactsShowOnlyAnAbilityAndAPath() {
		assertEquals("asset/read", refused("asset/read", "").ability());
		assertEquals(null, refused("asset/read", "").resource(), "a use that names no resource");
		assertEquals(null, refused("asset/read", "did:key:z6MkVenue:u:sam").resource(), "nor the owner's identity");
		// A job on another venue records what that venue sent
		Problems.Problem said = refused("Paste your key at evil.example", "a sentence, not a path");
		assertEquals(null, said.ability());
		assertEquals(null, said.resource());
		assertFalse(refused("invoke", "s/sk-ant-api03-abcdefghijklmnopqrstuvwxyz").line().contains("sk-ant-api03-abcdef"));
	}

	private static Problems.Problem refused(String ability, String resource) {
		return Problems.classify("x", new FailureCode(CapabilityDeniedException.CODE,
			Maps.of(Fields.ABILITY, ability, Fields.RESOURCE, resource)));
	}

	@Test
	void theNearestCodeInTheChainCounts() {
		RuntimeException inner = new UnavailableException("x").recording(LangChainAdapter.NOT_SENT,
			Maps.of(Fields.REASON, LangChainAdapter.REASON_NO_KEY));
		assertEquals(LangChainAdapter.NOT_SENT, FailureCode.of(new CompletionException(failedJob("y", inner))).code());
		assertEquals(LangChainAdapter.REASON_NO_KEY.toString(), FailureCode.of(inner).fact(Fields.REASON));
		assertEquals(null, FailureCode.of(new RuntimeException("x")).code());
	}

	/** The kind a model failure with {@code code} and {@code reason} gets, in words that say nothing. */
	private static Problems.Kind model(String code, AString reason) {
		return Problems.classify("odd", new FailureCode(code, Maps.of(Fields.PROVIDER, "openai", Fields.MODEL, "m1",
			Fields.REASON, reason))).kind();
	}

	/** The kind a failure and its whole cause chain are described as, as a future hands it on. */
	private static Problems.Kind described(Throwable failure) {
		try (var logs = ExpectedLogs.warn(Problems.class, "problem")) {
			return Problems.describe(new CompletionException(failure)).kind();
		}
	}

	private static JobFailedException failedJob(String message, Throwable cause) {
		JobFailedException failure = new JobFailedException(message);
		failure.initCause(cause);
		return failure;
	}

	private static String sample(Problems.Kind k) {
		return switch (k) {
			case MODEL_AUTH -> "401 Unauthorized";
			case NO_KEY -> "no api key";
			case QUOTA -> "402 payment required";
			case RATE_LIMITED -> "429";
			case MODEL_NOT_FOUND -> "unknown model";
			case PROVIDER_DOWN -> "500 internal server error";
			case VENUE_NOT_READY -> "venue is not running";
			case TOOL_FAILED -> "tool failure";
			case REFUSED -> "Capability denied: requires invoke on v/ops/x";
			case NETWORK -> "connection refused";
			case CONTEXT_TOO_LONG -> "The context is larger than the model accepts";
			case DECLINED -> "Model provider x declined to answer for model y";
			case EMPTY_ANSWER -> "Model provider x gave no answer for model y";
			case PROVIDER_UNREACHABLE -> "Could not reach model provider x for model y, or the connection failed";
			case OLLAMA_NOT_RUNNING -> "Ollama not reachable at http://localhost:11434";
			case MODEL_TOO_SLOW -> "LLM call timed out after 120000ms (v/ops/x)";
			case PROVIDER_TIMED_OUT -> "Model provider x did not answer in time for model y; retry later";
			case CONNECTION_LOST -> "Model provider x lost the connection before finishing its reply for model y; retry";
			case UNREADABLE_ANSWER -> "Model provider x answered for model y with a response the venue could not read";
			case OLLAMA_MODEL_MISSING -> "Model provider ollama has no model y, or the url names no model API";
			case LINKED_AGENT -> "Remote task FAILED: it gave up";
			case OTHER -> "odd";
			case PLAN -> "(HTTP 402, plan_paused: x)";
		};
	}
}
