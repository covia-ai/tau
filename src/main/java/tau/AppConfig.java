package tau;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.MapEntry;
import convex.core.data.Maps;
import convex.core.data.Strings;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.api.Fields;
import covia.venue.Config;

/**
 * Tau configuration: a JSON5 file (default {@code ~/.tau/config.json})
 * in sections.
 *
 * <ul>
 *   <li>{@code theme} — {@code "dark"} (default) or {@code "light"}, the mode to start
 *       in; the mode and themes chosen in Settings → Theme are kept in
 *       {@code prefs.properties} and take precedence</li>
 *   <li>{@code venue} — a Covia venue config map. Keys given here replace
 *       Tau's defaults recursively, so any venue
 *       option the Covia runtime understands can be set without Tau
 *       knowing about it.</li>
 *   <li>{@code chat} — the agent the chat window talks to.</li>
 *   <li>{@code claudeCode}: the projects Claude Code works in under the limits
 *       set in Settings ({@link ClaudeCodeProjects}).</li>
 *   <li>{@code plan}: the paid plan ({@link tau.plan.PlanSettings}); off unless
 *       {@code enabled} is true, and then only its screens and calls appear.</li>
 * </ul>
 *
 * <p>Everything the file omits falls back to a default, so an empty object is
 * a complete configuration. {@link #load} writes {@link #DEFAULT_TEMPLATE} when
 * the file does not exist yet, so the user has something commented to edit.
 */
public final class AppConfig {

	private static final Logger log = LoggerFactory.getLogger(AppConfig.class);

	/** Default data directory: config, venue store, identity key and logs. */
	public static final Path HOME = Path.of(System.getProperty("user.home"), ".tau");

	/** Default configuration file. */
	public static final Path DEFAULT_FILE = HOME.resolve("config.json");

	public static final int DEFAULT_PORT = 8085;
	public static final String DEFAULT_VENUE_NAME = APP_NAME;
	public static final String DEFAULT_THEME = "dark";

	/** Default assistant id; an explicit configuration can select any existing agent. */
	public static final String DEFAULT_AGENT_ID = "Tau";
	/** Plain persona chat transition — the recommended choice for a chat agent. */
	public static final String DEFAULT_OPERATION = "v/ops/llmagent/chat";
	/** The venue's own default model operation (see AbstractLLMAdapter). */
	public static final String DEFAULT_LLM_OPERATION = "v/models/anthropic/claude-sonnet-5-6";
	/** The echo bot, {@link tau.model.Providers#ECHO_OPERATION}. */
	public static final String ECHO_LLM_OPERATION = tau.model.Providers.ECHO_OPERATION;
	public static final String DEFAULT_SYSTEM_PROMPT = defaultSystemPrompt(DEFAULT_AGENT_ID);

	/** The main agent's default persona under {@code name}: {@link tau.model.Persona#main}. */
	private static String defaultSystemPrompt(String name) {
		return tau.model.Persona.main(name);
	}
	/**
	 * Chat settings: which agent the window talks to and how it is configured.
	 * A reply has no deadline: a turn takes as long as its model and tool calls
	 * take, each of which the venue bounds itself, and the user can stop waiting
	 * from the chat.
	 */
	public record Chat(String agentId, String operation, String llmOperation, String systemPrompt) {
	}

	/** Written to a fresh config file so users have a commented starting point. */
	public static final String DEFAULT_TEMPLATE = """
		{
			// Tau configuration: edit and restart Tau to apply.
			// Every key is optional; delete this file to restore the defaults.
			// Your chosen name is kept in the venue store (not here).

			// Look and feel to start in: "dark" or "light". The mode and themes chosen
			// in the app (Settings → Theme) are remembered in prefs.properties and win over this.
			"theme": "dark",

			// If Tau wasn't closed cleanly (a crash, a power cut), its data
			// store is rebuilt on the next launch and the old file kept beside it.
			// Set false to be stopped instead, and restore a backup by hand.
			"repairStore": true,

			// The embedded Covia venue. Any Covia venue config key is accepted here
			// and replaces Tau's default for that key. Defaults: bound to
			// 127.0.0.1, encrypted persistent store at ~/.tau/venue.etch,
			// anonymous access disabled, users auto-created, MCP endpoint enabled,
			// plus confined files and code (writable) and logs (read-only) roots.
			// Claude Code projects are added in the app (Settings → Connections →
			// Claude Code), which keeps them in this file. One with options of its
			// own goes under "adapters": {"claudecode": {"projects": {...}}} here
			// (docs/INTEGRATIONS.md).
			// Voice typing transcribes on this computer; "adapters": {"speech": {...}}
			// can choose another engine or model (docs/VOICE.md).
			"venue": {
				"name": "Tau",
				"port": 8085
				// Model API keys do NOT belong in this file. Enter them in the app
				// (Settings → Models): they are stored in the encrypted secret
				// stores on the venue. An ANTHROPIC_API_KEY exported before
				// launching reaches only the gods, and only while the venue's
				// own store has no key (docs/CONFIGURATION.md).
			},

			// The agent the chat window talks to. Created on first use at
			// <your DID>/g/<agentId>; the settings below are re-applied on startup.
			"chat": {
				"agentId": "Tau",
				"operation": "v/ops/llmagent/chat",
				// Model operation used for replies. The model chosen in the app
				// (Settings → Models) is kept in the venue store
				// and takes precedence over this key.
				// Use "v/test/ops/llm" for an offline echo bot.
				"llmOperation": "v/models/anthropic/claude-sonnet-5-6"
				// How the assistant should behave. Leave it out to use Tau's
				// default persona (a warm, private personal assistant):
				// ,"systemPrompt": "You are Tau, ..."
			}
		}
		""";

	private static final AString K_CHAT = Strings.intern("chat");

	private final Path home;
	private final String theme;
	private final boolean repairStore;
	private final boolean soak;
	private final AMap<AString, ACell> venue;
	/** The venue map as config.json and Tau's defaults give it, before the changes made in Settings. */
	private final AMap<AString, ACell> configuredVenue;
	private final Chat chat;
	private final tau.plan.PlanSettings plan;
	/** The system prompt config.json sets, or null for the default persona. */
	private final String configuredSystemPrompt;
	/** The file as parsed. */
	private final AMap<AString, ACell> raw;

	private AppConfig(AMap<AString, ACell> raw, Path home) {
		this.raw = raw;
		this.home = home;
		this.theme = string(raw, "theme", DEFAULT_THEME);
		this.repairStore = bool(raw, "repairStore", true);
		this.soak = bool(raw, "soak", false);
		this.configuredVenue = noAutoCreateBeyondLoopback(merge(defaultVenue(home), RT.ensureMap(raw.get(Strings.create("venue")))));
		this.venue = TrustedSites.apply(FileRoots.apply(configuredVenue, home), home);
		AMap<AString, ACell> c = RT.ensureMap(raw.get(K_CHAT));
		this.configuredSystemPrompt = string(c, "systemPrompt", null);
		this.chat = new Chat(
			string(c, "agentId", DEFAULT_AGENT_ID),
			string(c, "operation", DEFAULT_OPERATION),
			string(c, "llmOperation", DEFAULT_LLM_OPERATION),
			systemPromptFor(APP_NAME));
		AMap<AString, ACell> p = RT.ensureMap(raw.get(Strings.create("plan")));
		String planUrl = string(p, "url", tau.plan.PlanSettings.DEFAULT_URL);
		boolean planOn = bool(p, "enabled", false);
		if (planOn && !tau.plan.PlanSettings.reachableSafely(planUrl)) {
			// Identity tokens never travel in the clear to another host.
			log.warn("plan.url must be https, or http to this computer; the plan stays off");
			planOn = false;
		}
		this.plan = new tau.plan.PlanSettings(
			planOn,
			planUrl,
			string(p, "siteUrl", tau.plan.PlanSettings.DEFAULT_SITE),
			string(p, "name", tau.plan.PlanSettings.DEFAULT_NAME));
	}

	/**
	 * Loads the configuration at {@code file}, writing the default template
	 * first if it does not exist. The file's directory becomes the data home
	 * (venue store, identity key).
	 */
	public static AppConfig load(Path file) throws IOException {
		Path abs = file.toAbsolutePath().normalize();
		Path home = abs.getParent();
		if (!Files.exists(abs)) {
			Files.createDirectories(home);
			Files.writeString(abs, DEFAULT_TEMPLATE);
			log.info("Wrote default configuration to {}", abs);
		}
		return parse(Files.readString(abs), home);
	}

	/** Parses JSON5 configuration text; {@code home} is the data directory. */
	public static AppConfig parse(String json5, Path home) {
		ACell parsed = JSON.parseJSON5(json5);
		AMap<AString, ACell> raw = RT.ensureMap(parsed);
		if (raw == null) throw new IllegalArgumentException("Configuration must be a JSON object");
		return new AppConfig(raw, home.toAbsolutePath().normalize());
	}

	/** Tau's venue defaults for a given data directory. */
	public static AMap<AString, ACell> defaultVenue(Path home) {
		Path files = ensureDirectory(home.resolve("files"));
		Path code = ensureDirectory(home.resolve(ClaudeCode.CODE_DIR));
		Path logs = ensureDirectory(home.resolve("logs"));
		return Maps.of(
			Fields.NAME, DEFAULT_VENUE_NAME,
			Fields.HOSTNAME, "localhost",
			Fields.PORT, DEFAULT_PORT,
			// Local desktop venue: never listen beyond this machine by default.
			Config.BIND_ADDRESS, "127.0.0.1",
			// Persistent Etch store. Vault injects its encryption key and identity
			// seed in memory before launch; neither is written here in plaintext.
			Config.STORE, home.resolve("venue.etch").toString(),
			// Only the owner and the users the owner adds are users: a key
			// that signs its own login is refused, as Covia does by default.
			// The app's own clients register this venue's local users
			// (EmbeddedVenue.clientAs); other tools use a token the owner makes.
			Config.USERS, Maps.of(Config.AUTO_CREATE, false),
			// This is a private personal venue: HTTP and MCP require authentication.
			Config.AUTH, Maps.of(Config.PUBLIC, Maps.of(Config.ENABLED, false)),
			// Browser pages may call the venue only from this computer: Covia's
			// default answers any web origin, which would let any website read the
			// venue's open discovery route (/api/v1/status: name, identity,
			// version). The venue's own dashboard is same-origin and unaffected;
			// local web tooling on another localhost port still works.
			Config.CORS_ORIGINS, "loopback",
			// Private Network Access preflights are left to Covia, which answers
			// them while the venue is bound to loopback (so local web tooling
			// can reach it) and refuses them once it is bound wider.
			// A turn is not cut off after Covia's default of 30 tool calls: long
			// work such as working through a feed needs more. Covia should have
			// no default limit at all (covia#694).
			Config.MAX_TOOL_ITERATIONS, 1000L,
			// A record of who signed in and what outside tools called, from the
			// first connection on: Covia's audit trail (sign-ins, refusals, token
			// issue, secret writes) and one line per HTTP request, each to its own
			// rolling file under logs/ (tau/logback.xml). Covia logs neither
			// request bodies nor query strings.
			Config.LOGGING, Maps.of(Config.AUDIT, true, Config.ACCESS, true),
			// Confined host-file roots: a durable area Tau may manage, the
			// source checkouts the assistant works on (Tau's own at
			// code/tau, see ClaudeCode), and a server-enforced read-only
			// view of its operational logs.
			Config.FILE, Maps.of(Config.ROOTS, Maps.of(
				"files", Maps.of(
					"path", files.toString(),
					"description", APP_NAME + "-managed local files"),
				ClaudeCode.CODE_DIR, Maps.of(
					"path", code.toString(),
					"description", "Source checkouts the assistant works on; " + APP_NAME + "'s own source at "
						+ ClaudeCode.PROJECT + " (a Claude Code project)"),
				"logs", Maps.of(
					"path", logs.toString(),
					Config.READ_ONLY, true,
					"description", APP_NAME + " operational logs (read-only)"))),
			// MCP and A2A endpoints so local and remote agent tooling can connect to the venue.
			Fields.MCP, Maps.of(),
			Strings.intern("a2a"), Maps.of(),
			// Voice typing transcribes on this computer, so what the owner says
			// never leaves it. The venue may fetch sherpa-onnx's pinned native
			// libraries with the model; neither is fetched until the owner agrees
			// to the download (tau.voice).
			Config.ADAPTERS, Maps.of(
				"speech", Maps.of(
					"engine", "local",
					"local", Maps.of("fetchNatives", true)),
				// The venue keeps each access token's key sealed under its secret
				// store, so the owner can see a named token's key again in
				// Settings rather than Tau writing it to a file (tau.Tokens).
				"token", Maps.of("keepRawTokens", true)));
	}

	/** Creates an app-owned file root without making configuration failure fatal. */
	private static Path ensureDirectory(Path path) {
		Path normal = path.toAbsolutePath().normalize();
		try {
			return Files.createDirectories(normal);
		} catch (IOException e) {
			// FileAdapter will skip a missing root and report it in the venue log.
			log.warn("Could not create Tau file directory {}", normal, e);
			return normal;
		}
	}

	/** Merge nested maps; explicit scalar and collection values replace defaults. */
	static AMap<AString, ACell> merge(AMap<AString, ACell> base, AMap<AString, ACell> over) {
		if (over == null) return base;
		AMap<AString, ACell> result = base;
		long n = over.count();
		for (long i = 0; i < n; i++) {
			MapEntry<AString, ACell> e = over.entryAt(i);
			ACell value = e.getValue();
			AMap<AString, ACell> nested = RT.ensureMap(base.get(e.getKey()));
			AMap<AString, ACell> override = RT.ensureMap(value);
			if (nested != null && override != null) value = merge(nested, override);
			result = result.assoc(e.getKey(), value);
		}
		return result;
	}

	private static String string(AMap<AString, ACell> m, String key, String dflt) {
		if (m == null) return dflt;
		ACell v = m.get(Strings.create(key));
		if (v == null) return dflt;
		return (v instanceof AString s) ? s.toString() : v.toString();
	}

	private static boolean bool(AMap<AString, ACell> m, String key, boolean dflt) {
		if (m == null) return dflt;
		ACell v = m.get(Strings.create(key));
		return (v instanceof CVMBool b) ? b.booleanValue() : dflt;
	}

	/** Data directory (the config file's directory). */
	public Path home() {
		return home;
	}

	/**
	 * Where the user drops filesystem skills (agentskills.io {@code SKILL.md}
	 * folders or single {@code .md} files); imported into the agent's own
	 * {@code w/skills} on start. Defaults to {@code <home>/skills}.
	 */
	public Path skillsDir() {
		return home.resolve("skills");
	}

	/** {@code "dark"} or {@code "light"}. */
	public String theme() {
		return theme;
	}

	/**
	 * Whether a store left open by a crash is repaired on launch (the default)
	 * rather than the launch stopping for the owner to restore a backup. See
	 * {@link StoreRepair}.
	 */
	public boolean repairStore() {
		return repairStore;
	}

	/** Whether this run records a soak under {@code soak/} beside the store ({@code tau.soak.SoakRecorder}). */
	public boolean soak() {
		return soak;
	}

	/**
	 * The owner's trusted sites for web reading: config.json's list with the
	 * changes made on screen kept beside it ({@link TrustedSites}).
	 */
	public TrustedSites trustedSites() {
		return new TrustedSites(home, configuredVenue);
	}

	/** The projects Claude Code may work in, as the file named them when it was read. */
	ClaudeCodeProjects claudeCodeProjects() {
		return ClaudeCodeProjects.of(raw, home);
	}

	/** The complete venue config to launch: defaults with the user's keys applied. */
	public AMap<AString, ACell> venueConfig() {
		return venue;
	}

	/**
	 * {@code venue} with {@code users.autoCreate} off unless the venue listens
	 * on this computer alone: an owner may turn it on for local testing, but
	 * a venue reachable from elsewhere never registers whoever signs in.
	 */
	static AMap<AString, ACell> noAutoCreateBeyondLoopback(AMap<AString, ACell> venue) {
		if (!CVMBool.TRUE.equals(RT.getIn(venue, Config.USERS, Config.AUTO_CREATE))) return venue;
		if (loopback(RT.ensureString(venue.get(Config.BIND_ADDRESS)))) return venue;
		log.warn("users.autoCreate is ignored: the venue listens beyond this computer, so only the owner and the users they add may sign in");
		AMap<AString, ACell> users = RT.ensureMap(venue.get(Config.USERS));
		return venue.assoc(Config.USERS, users.assoc(Config.AUTO_CREATE, CVMBool.FALSE));
	}

	/** Whether {@code bind} is a loopback address; unset binds every interface. */
	private static boolean loopback(AString bind) {
		if (bind == null) return false;
		if (bind.toString().equalsIgnoreCase("localhost")) return true;
		try {
			return java.net.InetAddress.ofLiteral(bind.toString()).isLoopbackAddress();
		} catch (IllegalArgumentException notALiteral) {
			return false;
		}
	}

	/**
	 * Whether the venue listens on this computer alone: bound to a loopback
	 * address. Unset, Covia binds every interface; a host name other than
	 * {@code localhost} is not known to be this computer without looking it up.
	 */
	public boolean listensLocallyOnly() {
		return loopback(RT.ensureString(venue.get(Config.BIND_ADDRESS)));
	}

	/** HTTP port the venue will listen on. */
	public int port() {
		ACell p = venue.get(Fields.PORT);
		return (p instanceof CVMLong l) ? (int) l.longValue() : DEFAULT_PORT;
	}

	public Chat chat() {
		return chat;
	}

	/** Whether config.json names the assistant itself, rather than leaving it to the default. */
	boolean namesAssistant() {
		return string(RT.ensureMap(raw.get(K_CHAT)), "agentId", null) != null;
	}

	/** This configuration with {@code agentId} as the assistant, as if config.json named it. */
	AppConfig withAssistant(String agentId) {
		AMap<AString, ACell> c = RT.ensureMap(raw.get(K_CHAT));
		if (c == null) c = Maps.empty();
		return new AppConfig(raw.assoc(K_CHAT, c.assoc(Strings.intern("agentId"), Strings.create(agentId))), home);
	}

	/** The paid plan's settings; {@link tau.plan.PlanSettings#OFF} unless the file turns it on. */
	public tau.plan.PlanSettings plan() {
		return plan;
	}

	/**
	 * The configured assistant's system prompt when it goes by {@code name}:
	 * config.json's own prompt if it sets one, else the default persona under
	 * that name. The name is the one the app shows, never the agent id, which
	 * on older installs is still {@code Brightside}.
	 */
	public String systemPromptFor(String name) {
		return (configuredSystemPrompt != null) ? configuredSystemPrompt : defaultSystemPrompt(name);
	}
}
