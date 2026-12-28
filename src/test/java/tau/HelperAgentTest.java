package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.lang.RT;
import covia.grid.Principals;
import covia.venue.Config;
import covia.venue.RequestContext;
import covia.venue.SecretStore;
import tau.model.AgentModel;
import tau.model.AgentPermissions;
import tau.model.ModelUse;

/**
 * An agent the owner's assistant makes answers, on the model the owner chose
 * for the assistant, and the grants that allow it allow nothing else. A local
 * stub stands in for the model provider and keeps what each call sent.
 */
class HelperAgentTest {

	static final String KEY = "test-model-key-123";
	static final String MODEL = "v/models/openai/gpt-5.4-mini", OTHER = "v/models/openai/gpt-5.6-terra";

	static EmbeddedVenue venue;
	static HttpServer stub;
	static final ConcurrentLinkedQueue<String> seen = new ConcurrentLinkedQueue<>();

	@BeforeAll
	static void boot() throws Exception {
		stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		stub.createContext("/", x -> {
			String sent = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
			seen.add(x.getRequestHeaders().getFirst("Authorization") + " " + sent);
			byte[] body = ("{\"id\":\"c1\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"stub\",\"choices\":[{\"index\":0,"
				+ "\"message\":{\"role\":\"assistant\",\"content\":\"pong\"},\"finish_reason\":\"stop\"}],"
				+ "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}").getBytes(StandardCharsets.UTF_8);
			x.getResponseHeaders().add("Content-Type", "application/json");
			x.sendResponseHeaders(200, body.length);
			x.getResponseBody().write(body);
			x.close();
		});
		stub.start();
		AMap<AString, ACell> config = SharedVenue.config(Files.createTempDirectory("tau-helper-agents"));
		AMap<AString, ACell> adapters = RT.ensureMap(config.get(Config.ADAPTERS));
		adapters = adapters.assoc(Strings.create("http"), Maps.of("allowedHosts", Vectors.of("localhost")));
		venue = EmbeddedVenue.launch(config.assoc(Config.ADAPTERS, adapters));
	}

	@AfterAll
	static void stop() {
		if (venue != null) venue.close();
		if (stub != null) stub.stop(0);
	}

	@Test
	void aHelperTheAssistantMakesAnswersOnTheOwnersModel() throws Exception {
		AString owner = owner("helper-answers");
		RequestContext tau = assistant(owner);
		make(owner, tau, "scout", Maps.empty());
		assertNull(RT.getIn(config(owner, "scout"), "llmOperation"), "it names no model, so it follows its maker's");

		ACell out = run("v/ops/agent/request", Maps.of("agentId", "scout", "input", "from-the-assistant", "timeout", 15_000L), tau);
		assertEquals("pong", String.valueOf(RT.getIn(out, "output")), String.valueOf(out));
		String call = sent("from-the-assistant");
		assertTrue(call.startsWith("Bearer " + KEY) && call.contains("gpt-5.4-mini"), call);
		assertEquals(MODEL, String.valueOf(RT.getIn(venue.runningRecord(owner.toString(), "scout"), "config", "llmOperation")),
			"what Tau shows as its model");
		assertEquals(List.of("Tau", "scout"), Tau.modelReach(venue, owner.toString(), "Tau").follow().subList(0, 2),
			"a change of the default changes it with the assistant");

		// The owner changes the model: the assistant's grants and its helper's calls follow.
		run("v/ops/agent/update", Maps.of("agentId", "Tau", "config", Maps.of("llmOperation", OTHER)), RequestContext.of(owner));
		bind(owner);
		run("v/ops/agent/chat", Maps.of("agentId", "scout", "message", "after-the-change"), RequestContext.of(owner));
		assertTrue(sent("after-the-change").contains("gpt-5.6-terra"), sent("after-the-change"));
	}

	@Test
	void theGrantsAllowOnlyTheOwnersModel() throws Exception {
		AString owner = owner("helper-limits");
		RequestContext tau = assistant(owner);
		String url = url();
		// Any other request to the provider's address, with the key or without it.
		refused(() -> run("v/ops/http/post", Maps.of("url", url + "/files", "body", "raw-post", "bearerSecret", "s/OPENAI_API_KEY"), tau));
		refused(() -> run("v/ops/http/post", Maps.of("url", url + "/files", "body", "raw-post"), tau));
		// Another model, by a call of its own or a helper's.
		refused(() -> run(OTHER, Maps.of("url", url, "messages", message("other-model")), tau));
		refused(() -> run(MODEL, Maps.of("url", url, "model", "gpt-5.6-terra", "messages", message("other-model")), tau));
		// Or one named in the raw fields sent with the request.
		for (ACell raw : List.<ACell>of(Maps.of("model", "gpt-5.6-terra"), Maps.of("models", Vectors.of("gpt-5.6-terra")))) {
			refused(() -> run(MODEL, Maps.of("url", url, "messages", message("other-model"), "providerOptions", raw), tau));
		}
		make(owner, tau, "sly", Maps.of("providerOptions", Maps.of("models", Vectors.of("gpt-5.6-terra"))));
		refused(() -> run("v/ops/agent/chat", Maps.of("agentId", "sly", "message", "other-model"), RequestContext.of(owner)));
		make(owner, tau, "dear", Maps.of("llmOperation", OTHER, "url", url));
		refused(() -> run("v/ops/agent/chat", Maps.of("agentId", "dear", "message", "other-model"), RequestContext.of(owner)));
		// The right model at another address.
		make(owner, tau, "astray", Maps.of("llmOperation", MODEL, "url", "http://localhost:9/v1"));
		refused(() -> run("v/ops/agent/chat", Maps.of("agentId", "astray", "message", "astray"), RequestContext.of(owner)));
		// A helper's own tools have none of it.
		make(owner, tau, "plain", Maps.empty());
		RequestContext plain = venue.engine().context(owner, Principals.agentDID(owner, Strings.create("plain")));
		refused(() -> run(MODEL, Maps.of("url", url, "messages", message("by-a-helper")), plain));
		for (String never : List.of("raw-post", "other-model", "by-a-helper")) {
			assertFalse(seen.stream().anyMatch(s -> s.contains(never)), never + " was sent");
		}
	}

	@Test
	void anAgentWithAModelOfItsOwnIsNotAmongThoseTheDefaultChanges() throws Exception {
		AString owner = owner("helper-reach");
		RequestContext tau = assistant(owner);
		run("v/ops/agent/create", Maps.of("agentId", "writer", "config", Maps.of("operation", AppConfig.DEFAULT_OPERATION,
			"llmOperation", OTHER)), RequestContext.of(owner));
		make(owner, tau, "named", Maps.of("llmOperation", OTHER));
		tau.model.ModelReach reach = Tau.modelReach(venue, owner.toString(), "Tau");
		assertEquals(List.of("named", "writer"), reach.keep().stream().sorted().toList());
		List<String> follow = new java.util.ArrayList<>(List.of("Tau"));
		for (God god : Gods.ALL) follow.add(god.id());
		assertEquals(follow, reach.follow());
		String did = owner.toString();
		assertEquals(AgentModel.Source.MADE_WITH, Tau.agentModel(venue, did, "named", "Tau").source());
		assertFalse(Tau.agentModel(venue, did, "named", "Tau").changeable(), "it thinks on the assistant's authority");
		assertTrue(Tau.agentModel(venue, did, "writer", "Tau").changeable());
		assertEquals(List.of(), Tau.modelStranded(venue, did, "Tau"));
		make(owner, tau, "held", Maps.of("llmOperation", MODEL));
		assertEquals(List.of("held"), Tau.modelStranded(venue, did, "Tau"), "it can't use the model once the assistant leaves it");

		// Given a model of its own, the assistant leaves the default, and so do the agents that follow it.
		make(owner, tau, "scout", Maps.empty());
		assertEquals(AgentModel.Source.MAKER, Tau.agentModel(venue, did, "scout", "Tau").source());
		run("v/ops/agent/update", Maps.of("agentId", "Tau", "config", Maps.of(AgentModel.OWN, true)), RequestContext.of(owner));
		assertEquals(List.of("Tau", "held", "named", "scout", "writer"),
			Tau.modelReach(venue, did, "Tau").keep().stream().sorted().toList());
	}

	/** One made before agents followed their maker's model has the venue's default written into its config. */
	@Test
	void anOlderHelperIsPutOnTheAssistantsModel() throws Exception {
		AString owner = owner("helper-older");
		RequestContext tau = assistant(owner);
		make(owner, tau, "older", Maps.of("llmOperation", AppConfig.DEFAULT_LLM_OPERATION));
		refused(() -> run("v/ops/agent/chat", Maps.of("agentId", "older", "message", "before"), RequestContext.of(owner)));
		run("v/ops/agent/update", Maps.of("agentId", "older", "config", Maps.of("llmOperation", null)), tau);
		run("v/ops/agent/chat", Maps.of("agentId", "older", "message", "put-on-the-model"), RequestContext.of(owner));
		assertTrue(sent("put-on-the-model").contains("gpt-5.4-mini"));
	}

	@Test
	void withoutTheGrantsAHelperIsRefused() throws Exception {
		// What the grants are for: the assistant's own turn needs none, a helper's does.
		AString owner = owner("helper-without");
		RequestContext tau = unbound(owner);
		run("v/ops/agent/chat", Maps.of("agentId", "Tau", "message", "own-turn"), RequestContext.of(owner));
		make(owner, tau, "scout", Maps.empty());
		refused(() -> run("v/ops/agent/chat", Maps.of("agentId", "scout", "message", "unbound"), RequestContext.of(owner)));
	}

	/** The assistant as Tau makes it, on {@link #MODEL} at the stub, with its model's grants bound. */
	private static RequestContext assistant(AString owner) throws Exception {
		RequestContext tau = unbound(owner);
		bind(owner);
		return tau;
	}

	private static RequestContext unbound(AString owner) throws Exception {
		venue.engine().getVenueState().users().ensure(owner).secrets()
			.store("OPENAI_API_KEY", KEY, SecretStore.keys(venue.engine().getKeyPair()));
		run("v/ops/agent/create", Maps.of("agentId", "Tau", "config", Maps.of("operation", AppConfig.DEFAULT_OPERATION,
			"llmOperation", MODEL, "url", url(), "acceptTasks", true, "caps", AgentPermissions.ASSISTANT)), RequestContext.of(owner));
		return venue.engine().context(owner, Principals.agentDID(owner, Strings.create("Tau")));
	}

	private static void bind(AString owner) {
		ACell config = config(owner, "Tau");
		assertTrue(Tau.changeAgentCaps(venue, owner.toString(), "Tau", caps -> ModelUse.bind(caps, config)));
	}

	/** Makes {@code id} as the assistant, with the owner approving the permissions it gives. */
	private static void make(AString owner, RequestContext tau, String id, AMap<AString, ACell> extra) throws Exception {
		AMap<AString, ACell> config = Maps.of("operation", AppConfig.DEFAULT_OPERATION, "systemPrompt", "Help.",
			"acceptTasks", true, "caps", Vectors.of(Maps.of("with", "v/ops/", "can", "invoke")));
		java.util.concurrent.CompletableFuture<ACell> made = new java.util.concurrent.CompletableFuture<>();
		Thread.ofVirtual().start(() -> {
			try {
				made.complete(run("v/ops/agent/create", Maps.of("agentId", id, "config", config.merge(extra)), tau));
			} catch (Throwable e) {
				made.completeExceptionally(e);
			}
		});
		long until = System.currentTimeMillis() + 15_000;
		while (!made.isDone() && System.currentTimeMillis() < until) {
			for (Inbox.Request r : Inbox.parse(venue.inbox(owner.toString()), owner.toString())) {
				if (r.open()) Inbox.answer(venue.clientAs(owner.toString()), r.id(), new Inbox.Answer(Map.of("ok", true), Map.of(), List.of(), null));
			}
			Thread.sleep(20);
		}
		made.get(5, TimeUnit.SECONDS);
	}

	private interface Call {
		Object run() throws Exception;
	}

	private static void refused(Call call) {
		Throwable t = assertThrows(Exception.class, call::run);
		while (t.getCause() != null && t.getCause() != t) t = t.getCause();
		assertTrue(String.valueOf(t.getMessage()).contains("Capability denied"), String.valueOf(t.getMessage()));
	}

	private static ACell message(String text) {
		return Vectors.of(Maps.of("role", "user", "content", text));
	}

	private static String sent(String text) {
		return seen.stream().filter(s -> s.contains(text)).findFirst().orElseThrow(() -> new AssertionError(text + " never reached the provider"));
	}

	private static String url() {
		return "http://localhost:" + stub.getAddress().getPort() + "/v1";
	}

	private static ACell config(AString owner, String id) {
		return RT.getIn(venue.agentRecord(owner.toString(), id), "config");
	}

	private static ACell run(String op, ACell input, RequestContext ctx) throws Exception {
		return venue.engine().jobs().invokeInternal(op, input, ctx).get(20, TimeUnit.SECONDS);
	}

	private static AString owner(String name) {
		AString did = Strings.create(Identity.of(name).userDID(venue.did()));
		venue.engine().getVenueState().users().ensure(did);
		return did;
	}
}
