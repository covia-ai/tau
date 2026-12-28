package tau.connections;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.lang.RT;
import convex.core.util.JSON;

/**
 * The platforms the Connections screen offers, read once from
 * {@code tau/connections/platforms.json}: each platform's card, what it asks
 * for, the secret its skill reads, its one host and its Test call
 * ({@link Platform}). Adding a platform is a skill plus an entry here, or,
 * for a web search provider, an entry Tau's web gateway knows
 * (docs/CONNECTIONS.md); a test checks every entry against the skills, the
 * gateway's providers and the providers Covia lists.
 */
public final class Catalogue {

	/** A group of cards, in the screen's order, with the icon its cards wear. */
	public record Group(String id, String name, String icon) {
	}

	private static final String RESOURCE = "/tau/connections/platforms.json";
	private static Catalogue loaded;

	private final List<Group> groups;
	private final List<Platform> platforms;
	private final List<String> popular;

	private Catalogue(List<Group> groups, List<Platform> platforms, List<String> popular) {
		this.groups = List.copyOf(groups);
		this.platforms = List.copyOf(platforms);
		this.popular = List.copyOf(popular);
	}

	/** The shipped catalogue. */
	public static synchronized Catalogue get() {
		Catalogue c = loaded;
		if (c == null) {
			try (InputStream in = Catalogue.class.getResourceAsStream(RESOURCE)) {
				if (in == null) throw new IllegalStateException("Missing " + RESOURCE);
				c = parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
			loaded = c;
		}
		return c;
	}

	public List<Group> groups() {
		return groups;
	}

	public List<Platform> platforms() {
		return platforms;
	}

	/** The platforms most people connect first, for the empty screen. */
	public List<Platform> popular() {
		return popular.stream().map(this::byId).toList();
	}

	/** The platform with {@code id}, or null. */
	public Platform byId(String id) {
		for (Platform p : platforms) if (p.id().equals(id)) return p;
		return null;
	}

	public Group group(String id) {
		for (Group g : groups) if (g.id().equals(id)) return g;
		return null;
	}

	/** The platform whose secrets include {@code secretName}, or null: how a key pasted in chat finds its card. */
	public Platform bySecret(String secretName) {
		for (Platform p : platforms) if (p.secretNames().contains(secretName)) return p;
		return null;
	}

	/** Parses a catalogue in the shipped format. */
	static Catalogue parse(String json) {
		ACell root = JSON.parse(json);
		List<Group> groups = new ArrayList<>();
		for (ACell g : vec(RT.getIn(root, "groups"))) {
			groups.add(new Group(str(g, "id"), str(g, "name"), str(g, "icon")));
		}
		List<Platform> platforms = new ArrayList<>();
		for (ACell p : vec(RT.getIn(root, "platforms"))) platforms.add(platform(p));
		return new Catalogue(groups, platforms, strings(RT.getIn(root, "popular")));
	}

	private static Platform platform(ACell p) {
		Platform.Route route = switch (str(p, "route")) {
			case "token" -> Platform.Route.TOKEN;
			case "sign-in" -> Platform.Route.SIGN_IN;
			case "tab" -> Platform.Route.TAB;
			default -> throw new IllegalArgumentException("Unknown route for " + str(p, "id"));
		};
		ACell siteCell = RT.getIn(p, "site");
		Platform.Site site = (siteCell == null) ? null : new Platform.Site(str(siteCell, "suffix"), str(siteCell, "example"));
		List<Platform.Field> fields = new ArrayList<>();
		for (ACell f : vec(RT.getIn(p, "fields"))) {
			fields.add(new Platform.Field(str(f, "id"), str(f, "label"), bool(f, "secret"), bool(f, "site"),
				str(f, "placeholder")));
		}
		List<Platform.Secret> secrets = new ArrayList<>();
		for (ACell s : vec(RT.getIn(p, "secrets"))) {
			secrets.add(new Platform.Secret(str(s, "name"), str(s, "value"), str(s, "whenPrefix")));
		}
		ACell t = RT.getIn(p, "test");
		Platform.Test test = (t == null) ? null : new Platform.Test(str(t, "method"), str(t, "path"),
			stringMap(RT.getIn(t, "headers")), str(t, "body"), strings(RT.getIn(t, "account")), str(t, "accountPrefix"),
			str(t, "ok"), str(t, "error"), str(t, "scopesHeader"), str(t, "scopesPointer"),
			strings(RT.getIn(t, "writeScopes")), str(t, "writeWords"), str(t, "expiryHeader"),
			stringMap(RT.getIn(t, "warnPrefixes")));
		return new Platform(str(p, "id"), str(p, "name"), str(p, "group"), route, str(p, "tab"), str(p, "does"),
			str(p, "skill"), str(p, "core"), str(p, "host"), site, fields, secrets, test, str(p, "tokenUrl"),
			str(p, "tokenLink"), str(p, "scopes"), strings(RT.getIn(p, "prompts")), str(p, "usedBy"));
	}

	private static List<ACell> vec(ACell cell) {
		List<ACell> out = new ArrayList<>();
		if (cell instanceof AVector<?> v) for (long i = 0; i < v.count(); i++) out.add(v.get(i));
		return out;
	}

	private static List<String> strings(ACell cell) {
		return vec(cell).stream().map(c -> ((AString) c).toString()).toList();
	}

	private static Map<String, String> stringMap(ACell cell) {
		Map<String, String> out = new LinkedHashMap<>();
		if (cell instanceof AMap<?, ?> m) {
			for (var e : m.entrySet()) out.put(e.getKey().toString(), e.getValue().toString());
		}
		return out;
	}

	private static String str(ACell cell, String key) {
		ACell v = RT.getIn(cell, key);
		return (v == null) ? null : v.toString();
	}

	private static boolean bool(ACell cell, String key) {
		return RT.bool(RT.getIn(cell, key));
	}
}
