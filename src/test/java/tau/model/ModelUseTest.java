package tau.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.lang.RT;
import covia.venue.Config;
import tau.connections.Grants;
import tau.plan.IncludedModels;

/** The grants that let the agents an assistant makes use its model: which, for which model, and beside what. */
class ModelUseTest {

	private static AMap<AString, ACell> runs(String modelOp) {
		Providers.Route r = Providers.route(modelOp);
		AMap<AString, ACell> config = Maps.of("llmOperation", r.operation());
		return (r.model() == null) ? config : config.merge(Maps.of("model", r.model()));
	}

	private static List<ACell> granted(ACell config) {
		AVector<ACell> caps = RT.ensureVector(ModelUse.bind(AgentPermissions.ASSISTANT, config));
		List<ACell> out = new ArrayList<>();
		for (ACell c : caps) if (ModelUse.grants(c)) out.add(c);
		assertEquals(AgentPermissions.ASSISTANT.count() + out.size(), caps.count(), "the rest is as it was");
		return out;
	}

	private static String at(ACell cap, String... path) {
		return String.valueOf(RT.getIn(cap, (Object[]) path));
	}

	@Test
	void everyModelTauOffersGetsItsKeyAndItsProviderAlone() {
		for (Providers.Provider p : Providers.ALL) {
			for (Providers.Model m : p.models()) {
				List<ACell> grants = granted(runs(Providers.modelOp(p.id(), m.id())));
				if (Providers.ECHO.equals(p.id())) {
					assertTrue(grants.isEmpty(), "the echo bot needs nothing");
					continue;
				}
				assertEquals(p.needsApiKey() ? 2 : 1, grants.size(), m.id());
				if (p.needsApiKey()) assertEquals("s/" + p.secretName(), at(grants.get(0), "with"));
				assertEquals("outbound", at(grants.get(grants.size() - 1), "with"));
				for (ACell g : grants) assertTrue(at(g, "nb", "url").matches("https?://[^/]+/"), g.toString());
			}
		}
	}

	@Test
	void anIncludedModelUsesThePlansTokenAtThePlansAddress() {
		List<ACell> grants = granted(Maps.of("llmOperation", IncludedModels.OPERATION, "model", "maker/one",
			"url", "https://plan.example/model/v1", "apiKey", IncludedModels.TOKEN_REF));
		assertEquals(IncludedModels.TOKEN_REF, at(grants.get(0), "with"));
		for (ACell g : grants) assertEquals("https://plan.example/", at(g, "nb", "url"));
	}

	@Test
	void anotherModelReplacesTheGrantsAndUnrestrictedNeedsNone() {
		ACell caps = ModelUse.bind(AgentPermissions.ASSISTANT, runs("v/models/openai/gpt-5.4-mini"));
		assertSame(caps, ModelUse.bind(caps, runs("v/models/openai/gpt-5.4-mini")), "nothing to write");
		ACell moved = ModelUse.bind(caps, runs("v/models/anthropic/claude-sonnet-5-6"));
		assertFalse(moved.toString().contains("OPENAI_API_KEY"), moved.toString());
		assertTrue(moved.toString().contains("ANTHROPIC_API_KEY"), moved.toString());
		assertEquals(AgentPermissions.ASSISTANT, ModelUse.bind(moved, runs(Providers.ECHO_OPERATION)));
		assertSame(Config.UNRESTRICTED, ModelUse.bind(Config.UNRESTRICTED, runs("v/models/openai/gpt-5.4-mini")));
	}

	@Test
	void onlyACallOfTheSameModelPasses() {
		ACell listed = runs("v/models/anthropic/claude-sonnet-5-6"), any = runs("v/models/openrouter/maker/one");
		assertNull(ModelUse.refusal("v/models/anthropic/claude-sonnet-5-6", Maps.empty(), listed));
		assertNull(ModelUse.refusal("v/models/anthropic/claude-sonnet-5-6", Maps.of("model", "claude-sonnet-5-6"), listed));
		assertNotNull(ModelUse.refusal("v/models/anthropic/claude-sonnet-5-6", Maps.of("model", "claude-opus-5-5"), listed));
		assertNotNull(ModelUse.refusal("v/models/anthropic/claude-opus-5-5", Maps.empty(), listed));
		assertNotNull(ModelUse.refusal("v/ops/http/post", Maps.empty(), listed));
		// Provider options go into the request as they are, so they must be the caller's own.
		ACell options = Maps.of("models", convex.core.data.Vectors.of("claude-opus-5-5"));
		String sonnet = "v/models/anthropic/claude-sonnet-5-6";
		assertNotNull(ModelUse.refusal(sonnet, Maps.of("providerOptions", options), listed));
		assertNull(ModelUse.refusal(sonnet, Maps.of("providerOptions", Maps.empty()), listed));
		ACell own = Maps.of("llmOperation", sonnet, "providerOptions", options);
		assertNull(ModelUse.refusal(sonnet, Maps.of("providerOptions", options), own));
		assertNotNull(ModelUse.refusal(sonnet, Maps.empty(), own));
		assertNull(ModelUse.refusal("v/ops/langchain/openrouter", Maps.of("model", "maker/one"), any));
		assertNotNull(ModelUse.refusal("v/ops/langchain/openrouter", Maps.of("model", "maker/two"), any));
		assertNotNull(ModelUse.refusal("v/ops/langchain/openrouter", Maps.empty(), any), "the provider's own default is another");
		assertNotNull(ModelUse.refusal("v/models/anthropic/claude-sonnet-5-6", Maps.empty(), Maps.empty()));
	}

	/** A platform at the model provider's own address keeps its own grants, and leaving it takes only those. */
	@Test
	void aConnectionAtTheSameAddressIsSeparate() {
		String site = "https://api.openai.com/";
		ACell caps = Grants.narrow(ModelUse.bind(AgentPermissions.ASSISTANT, runs("v/models/openai/gpt-5.4-mini")));
		assertFalse(Grants.reaches(caps, site), "the way to the model is no connection's");
		assertNull(Grants.boundOrigin(caps, "OPENAI_API_KEY"));
		ACell connected = Grants.connect(caps, List.of("PLATFORM_KEY"), site);
		assertTrue(Grants.reaches(connected, site));
		assertEquals(caps, Grants.disconnect(connected, List.of("PLATFORM_KEY")));
	}

	@Test
	void thePermissionsPageSaysItOnceAndStillKnowsTheSet() {
		List<String> words = AgentPermissions.words(ModelUse.bind(AgentPermissions.ASSISTANT, runs("v/models/openai/gpt-5.4-mini")));
		assertEquals(1, words.stream().filter(AgentPermissions.MODEL_WORDS::equals).count());
		assertTrue(AgentPermissions.assistantWords(words));
		assertTrue(AgentPermissions.assistantWords(AgentPermissions.words(AgentPermissions.ASSISTANT)));
		assertFalse(AgentPermissions.assistantWords(List.of(AgentPermissions.UNRESTRICTED_WORDS)));
	}
}
