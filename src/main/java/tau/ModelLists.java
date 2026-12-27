package tau;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.Vectors;
import convex.core.data.prim.CVMBool;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.venue.Engine;
import tau.connections.Grants;
import tau.connections.WholeAnswer;
import tau.model.Providers;
import tau.model.Providers.Model;
import tau.model.Providers.Provider;

/**
 * Each provider's own list of models, asked for with the owner's stored key,
 * which goes to that provider's address alone. One that fails is logged and
 * keeps the list it had. The lists are public, so they are kept in a plain
 * file, whose date is when they were last had.
 */
public final class ModelLists {

	private static final Logger log = LoggerFactory.getLogger(ModelLists.class);

	static final String FILE = "models.json";

	private static final Map<String, URI> ADDRESSES = Map.of(
		"anthropic", URI.create("https://api.anthropic.com/v1/models?limit=1000"),
		"openai", URI.create("https://api.openai.com/v1/models"),
		"xai", URI.create("https://api.x.ai/v1/language-models"),
		"gemini", URI.create("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"),
		"deepseek", URI.create("https://api.deepseek.com/models"),
		"mistral", URI.create("https://api.mistral.ai/v1/models"),
		"openrouter", URI.create("https://openrouter.ai/api/v1/models?limit=1000"));

	private static final List<String> NOT_CHAT = List.of("audio", "realtime", "transcribe", "tts", "image", "instruct");

	private static final int MAX_ANSWER = 16 << 20;
	private static final Duration WITHIN = Duration.ofSeconds(20);

	private final Path file;
	private final UnaryOperator<URI> route;
	/** Follows no redirect, so a key stays with its provider. */
	private final HttpClient http = HttpClient.newHttpClient();
	private volatile Map<String, List<Model>> lists;

	public ModelLists(Path folder) {
		this(folder, UnaryOperator.identity());
	}

	/** {@code route} turns a provider's address into the one asked: for tests. */
	ModelLists(Path folder, UnaryOperator<URI> route) {
		this.file = folder.resolve(FILE);
		this.route = route;
		this.lists = read(file);
	}

	/** Each provider's models as last listed, by provider id. */
	public Map<String, List<Model>> lists() {
		return lists;
	}

	/** When the lists were last had, or null if never. */
	public Instant checked() {
		try {
			return Files.getLastModifiedTime(file).toInstant();
		} catch (IOException e) { // no file yet
			return null;
		}
	}

	/** Whether there are no lists, or they are over a day old. */
	boolean isOld(Instant now) {
		return lists.isEmpty() || checked().isBefore(now.minus(Duration.ofHours(24)));
	}

	/** Asks each provider {@code owner} has a key for. Returns what failed, or an empty text. Blocks: call off the event thread. */
	public synchronized String check(Engine engine, String owner) {
		Map<String, List<Model>> next = new HashMap<>(lists);
		List<String> failures = new ArrayList<>();
		boolean answered = false;
		for (Provider p : Providers.ALL) {
			URI address = ADDRESSES.get(p.id());
			if (address == null) continue;
			String key = engine.resolveSecret("s/" + p.secretName(), engine.context(Strings.create(owner)),
				Grants.origin(address.getHost()));
			if (key == null || key.isBlank()) continue;
			try {
				next.put(p.id(), ask(p, address, key));
				answered = true;
			} catch (Exception e) {
				// The error for a key no header can carry quotes it.
				String failure = p.label() + ": " + String.valueOf(e.getMessage()).replace(key, "(key)");
				log.warn("Could not list the models of {}", failure);
				failures.add(failure);
			}
		}
		lists = Map.copyOf(next);
		if (answered) save();
		return String.join("\n", failures);
	}

	private List<Model> ask(Provider p, URI address, String key) throws Exception {
		HttpRequest.Builder request = HttpRequest.newBuilder(route.apply(address));
		switch (p.id()) {
			case "anthropic" -> request.header("x-api-key", key).header("anthropic-version", "2023-06-01");
			case "gemini" -> request.header("x-goog-api-key", key);
			default -> request.header("Authorization", "Bearer " + key);
		}
		HttpResponse<byte[]> answer = WholeAnswer.send(http, request.build(), MAX_ANSWER, WITHIN);
		if (answer.statusCode() != 200) throw new IOException("HTTP " + answer.statusCode());
		return models(p, JSON.parse(new String(answer.body(), StandardCharsets.UTF_8)));
	}

	/** The chat models in a provider's answer, in its order after Tau's default. */
	static List<Model> models(Provider p, ACell answer) {
		ACell data = RT.getIn(answer, "data");
		AVector<ACell> entries = RT.ensureVector((data != null) ? data : RT.getIn(answer, "models"));
		if (entries == null) throw new IllegalArgumentException("no list of models in the answer");
		Map<String, Model> models = new LinkedHashMap<>();
		for (ACell entry : entries) {
			String id = RT.getIn(entry, p.id().equals("gemini") ? "name" : "id").toString().replaceFirst("^models/", "");
			ACell label = switch (p.id()) {
				case "anthropic" -> RT.getIn(entry, "display_name");
				case "gemini" -> RT.getIn(entry, "displayName");
				case "openrouter" -> RT.getIn(entry, "name");
				default -> null;
			};
			if (chats(p.id(), id, entry)) models.put(id, new Model(id, (label != null) ? label.toString() : Providers.nameOf(id)));
		}
		return Providers.startingWith(p.defaultModelId(), models.values());
	}

	private static boolean chats(String provider, String id, ACell entry) {
		return switch (provider) {
			case "openai" -> id.startsWith("gpt-") && NOT_CHAT.stream().noneMatch(id::contains);
			case "gemini" -> lists(RT.getIn(entry, "supportedGenerationMethods"), "generateContent");
			case "mistral" -> CVMBool.TRUE.equals(RT.getIn(entry, "capabilities", "completion_chat"));
			case "openrouter" -> lists(RT.getIn(entry, "architecture", "output_modalities"), "text");
			case "xai", "deepseek" -> lists(RT.getIn(entry, "output_modalities"), "text");
			default -> true;
		};
	}

	/** Whether {@code values} has {@code wanted}, or the provider doesn't say. */
	private static boolean lists(ACell values, String wanted) {
		return values == null || values.toString().contains(wanted);
	}

	private void save() {
		AMap<AString, ACell> all = Maps.empty();
		for (var list : lists.entrySet()) {
			AVector<ACell> models = Vectors.empty();
			for (Model m : list.getValue()) models = models.conj(Maps.of("id", m.id(), "label", m.label()));
			all = all.assoc(Strings.create(list.getKey()), models);
		}
		try {
			Files.writeString(file, JSON.toStringPretty(all) + "\n");
		} catch (IOException e) {
			log.warn("Could not save {}", file, e);
		}
	}

	private static Map<String, List<Model>> read(Path file) {
		if (Files.notExists(file)) return Map.of();
		Map<String, List<Model>> lists = new HashMap<>();
		try {
			ACell saved = JSON.parse(Files.readString(file));
			for (String provider : ADDRESSES.keySet()) {
				if (!(RT.getIn(saved, provider) instanceof AVector<?> entries)) continue;
				List<Model> models = new ArrayList<>();
				for (ACell entry : entries) {
					models.add(new Model(RT.getIn(entry, "id").toString(), RT.getIn(entry, "label").toString()));
				}
				lists.put(provider, models);
			}
		} catch (IOException | RuntimeException e) {
			log.warn("Could not read {}", file, e);
		}
		return lists;
	}
}
