package tau;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import com.sun.net.httpserver.HttpServer;

import convex.core.data.AString;
import convex.core.data.Strings;
import convex.core.util.JSON;
import tau.model.Providers;

/** What each provider is asked, and what is kept of its answer, against a stand-in. */
class ModelListsTest {

	@RegisterExtension
	static final SharedVenue shared = new SharedVenue();

	private static final String KEY = "made-up-key";

	@TempDir
	Path folder;

	private static void saveKey(AString owner, String key) {
		shared.venue().engine().getVenueState().users().ensure(owner).secrets()
			.store("ANTHROPIC_API_KEY", key, shared.venue().secretKey());
	}

	@Test
	void keepsWhatAProviderListsAndOnAFailureTheListItHad() throws Exception {
		List<String> asked = new CopyOnWriteArrayList<>();
		int[] status = { 200 };
		HttpServer provider = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		provider.createContext("/", exchange -> {
			asked.add(exchange.getRequestURI() + " " + exchange.getRequestHeaders().getFirst("x-api-key"));
			byte[] out = "{\"data\": [{\"id\": \"claude-new-9\", \"display_name\": \"Claude New 9\"}]}".getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status[0], out.length);
			exchange.getResponseBody().write(out);
			exchange.close();
		});
		provider.start();
		try {
			AString owner = Strings.create(Identity.of("model-lists").userDID(shared.venue().did()));
			saveKey(owner, KEY);
			ModelLists lists = new ModelLists(folder,
				uri -> URI.create("http://127.0.0.1:" + provider.getAddress().getPort() + uri.getPath() + "?" + uri.getQuery()));
			assertTrue(lists.isOld(java.time.Instant.now()), "never had");
			assertEquals("", lists.check(shared.venue().engine(), owner.toString()));
			assertEquals(List.of("/v1/models?limit=1000 " + KEY), asked, "a provider without a key is not asked");
			var expected = Map.of("anthropic", List.of(new Providers.Model("claude-new-9", "Claude New 9")));
			assertEquals(expected, lists.lists());
			assertFalse(lists.isOld(lists.checked().plus(Duration.ofHours(24))));
			assertTrue(lists.isOld(lists.checked().plus(Duration.ofHours(25))));
			assertFalse(Files.readString(folder.resolve(ModelLists.FILE)).contains(KEY));

			status[0] = 500;
			try (var logs = ExpectedLogs.warn(ModelLists.class, "Could not list the models of Anthropic")) {
				assertEquals("Anthropic: HTTP 500", lists.check(shared.venue().engine(), owner.toString()));
				saveKey(owner, "bad\nkey");
				assertFalse(lists.check(shared.venue().engine(), owner.toString()).contains("bad"), "the key is never told");
			}
			assertEquals(expected, lists.lists());
			assertEquals(expected, new ModelLists(folder).lists(), "as saved");
		} finally {
			provider.stop(0);
		}
	}

	private static List<String> ids(String provider, String answer) {
		return ModelLists.models(Providers.byId(provider), JSON.parse(answer.replace('\'', '"'))).stream()
			.map(Providers.Model::id).toList();
	}

	@Test
	void listsEachProvidersChatModelsOnceInItsOrderAfterTheDefault() {
		assertEquals(List.of("gpt-5.6-terra", "gpt-6.3-astra", "gpt-4.1"), ids("openai", "{'data': [{'id': 'gpt-6.3-astra'},"
			+ "{'id': 'gpt-4.1'}, {'id': 'gpt-5.6-terra'}, {'id': 'gpt-4.1'}, {'id': 'gpt-image-2'}, {'id': 'whisper-1'}]}"));
		assertEquals(List.of("gemini-4"), ids("gemini", "{'models': [{'name': 'models/gemini-4', 'supportedGenerationMethods':"
			+ "['generateContent']}, {'name': 'models/embedding-1', 'supportedGenerationMethods': ['embedContent']}]}"));
		assertEquals(List.of("m-1"), ids("mistral", "{'data': [{'id': 'm-1', 'capabilities': {'completion_chat': true}},"
			+ "{'id': 'm-2', 'capabilities': {'completion_chat': false}}]}"));
		assertEquals(List.of("grok-5"), ids("xai", "{'models': [{'id': 'grok-5', 'output_modalities': ['text']},"
			+ "{'id': 'grok-imagine', 'output_modalities': ['image']}]}"));
		assertEquals(List.of("a/1"), ids("openrouter", "{'data': [{'id': 'a/1', 'architecture': {'output_modalities': ['text']}},"
			+ "{'id': 'a/2', 'architecture': {'output_modalities': ['image']}}]}"));
	}
}
