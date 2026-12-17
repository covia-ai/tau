package tau;

import java.net.URI;
import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import convex.core.data.ACell;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Maps;
import convex.core.lang.RT;
import convex.core.util.JSON;
import tau.connections.Catalogue;
import tau.connections.Platform;

/**
 * A web search provider the owner connects with their own key on the
 * Connections screen (docs/CONNECTIONS.md, "Web search"), which
 * {@link WebGateway} sends a search to for the owner. Its host and secret
 * name come from its catalogue entry alone; the request is a POST of the
 * words and a small number of results, and the answer is turned into
 * numbered results the agent can read.
 */
enum SearchProvider {

	/** POST /search, the key as a bearer token; results carry {@code title}, {@code url} and {@code content}. */
	TAVILY("tavily"),
	/** POST /search, the key in {@code x-api-key}; results carry {@code title}, {@code url} and {@code highlights}. */
	EXA("exa");

	/** How many results a search asks for. */
	static final int RESULTS = 5;
	/** The longest snippet kept for one result. */
	static final int SNIPPET_MAX = 300;

	/** Its catalogue entry's id. */
	final String id;

	SearchProvider(String id) {
		this.id = id;
	}

	/** Its catalogue entry, which holds its one host and its secret's name. */
	Platform platform() {
		Platform p = Catalogue.get().byId(id);
		if (p == null || !p.webSearch()) throw new IllegalStateException("No web search entry for " + id);
		return p;
	}

	String host() {
		return platform().host();
	}

	/** The secret the owner's key is stored under. */
	String secret() {
		return platform().secretNames().get(0);
	}

	/** Its name as the owner sees it on the card. */
	String label() {
		return platform().name();
	}

	/** The search address on its own host. */
	URI uri() {
		return URI.create("https://" + host() + "/search");
	}

	/** The provider with catalogue id {@code id}, or null. */
	static SearchProvider byId(String id) {
		if (id == null) return null;
		for (SearchProvider p : values()) if (p.id.equals(id.strip().toLowerCase(Locale.ROOT))) return p;
		return null;
	}

	/** {@code req} with the key where this provider expects it. */
	HttpRequest.Builder authorise(HttpRequest.Builder req, String key) {
		return switch (this) {
			case TAVILY -> req.header("Authorization", "Bearer " + key);
			case EXA -> req.header("x-api-key", key);
		};
	}

	/** The request body: the words and a small number of results, with short snippets. */
	String body(String query) {
		ACell body = switch (this) {
			case TAVILY -> Maps.of("query", query, "max_results", RESULTS, "search_depth", "basic");
			// Highlights cost nothing extra; Tau cuts each snippet to SNIPPET_MAX itself.
			case EXA -> Maps.of("query", query, "numResults", RESULTS,
				"contents", Maps.of("highlights", convex.core.data.prim.CVMBool.TRUE));
		};
		return JSON.toString(body);
	}

	/**
	 * The answer as readable text: each result numbered, its title, its
	 * address and a short snippet. Null when the answer isn't one this
	 * provider gives.
	 */
	String results(String json) {
		ACell root;
		try {
			root = JSON.parse(json);
		} catch (RuntimeException e) {
			return null;
		}
		AVector<ACell> list = RT.ensureVector(RT.getIn(root, "results"));
		if (list == null) return null;
		StringBuilder out = new StringBuilder();
		int n = 0;
		for (ACell r : list) {
			String url = text(RT.getIn(r, "url"));
			if (url == null) continue;
			String title = text(RT.getIn(r, "title"));
			String snippet = snippet(r);
			if (n > 0) out.append('\n');
			out.append(++n).append(". ").append(title == null ? url : title).append('\n');
			out.append("   ").append(url).append('\n');
			if (snippet != null) out.append("   ").append(snippet).append('\n');
		}
		return (n == 0) ? "No results." : out.toString();
	}

	private String snippet(ACell r) {
		String s = switch (this) {
			case TAVILY -> text(RT.getIn(r, "content"));
			case EXA -> {
				List<String> parts = new ArrayList<>();
				AVector<ACell> h = RT.ensureVector(RT.getIn(r, "highlights"));
				if (h != null) for (ACell c : h) if (text(c) != null) parts.add(text(c));
				String joined = parts.isEmpty() ? null : String.join(" ... ", parts);
				yield (joined != null) ? joined : (text(RT.getIn(r, "text")) != null) ? text(RT.getIn(r, "text")) : text(RT.getIn(r, "summary"));
			}
		};
		if (s == null) return null;
		s = s.replaceAll("\\s+", " ").strip();
		if (s.isEmpty()) return null;
		return (s.length() > SNIPPET_MAX) ? s.substring(0, SNIPPET_MAX).strip() + "..." : s;
	}

	private static String text(ACell c) {
		return (c instanceof AString s && !s.toString().isBlank()) ? s.toString().strip() : null;
	}
}
