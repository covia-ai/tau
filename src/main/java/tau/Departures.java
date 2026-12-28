package tau;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import convex.auth.ucan.UCAN;
import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.AVector;
import convex.core.data.Blob;
import convex.core.data.Index;
import convex.core.data.MapEntry;
import convex.core.data.prim.CVMBool;
import convex.core.data.prim.CVMLong;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.LangChainAdapter;
import covia.adapter.McpClientSession;
import covia.exception.CapabilityDeniedException;
import covia.exception.RuleRefusedException;
import tau.connections.McpServersAdapter;
import tau.model.PrivateAgent;
import tau.model.Providers;

/**
 * What left this computer (docs/PRIVACY-ON-YOUR-MACHINE.md): every step the
 * venue's records show sending something off the machine, with where it went.
 * Read from two records the venue already keeps. The job records hold what was
 * run directly, by you, Tau, a schedule or a god. The agents' own records hold
 * each model call and tool call an agent made, because the venue runs those as
 * transient jobs that leave no job record: the agent's {@link Timeline} has
 * the calls of a turn that ran to its end, and its chat those of any other.
 *
 * <p>A step is a model call (a provider's model; Ollama on this computer stays
 * here), a web or API call (the host only, never the full address), a tool
 * server call (the server's host), a Claude Code run, a call to a remote agent
 * or another venue, a message sent through Telegram, Discord, Slack,
 * WhatsApp or Moltbook, or speech turned to text or text to speech (its
 * engine unknown, so shown). Nothing is read from a step but its operation and the
 * address it went to: no query strings, headers, bodies or secret references.
 * A step whose address cannot be read shows {@link #UNKNOWN}, never nothing.
 * A call that certainly sent nothing is left out: one the agent's caps refused
 * ({@link #refusedUnsent}), or a tool call that failed before its input was
 * sent. Where that can't be told, the call is listed.</p>
 *
 * <p>A conversation keeps no model beside each call, so one read from there
 * shows the agent's model as its record holds it now ({@link #model}).</p>
 */
public final class Departures {

	/** Where a step went when its address cannot be read. */
	public static final String UNKNOWN = "Unknown destination";

	/** Where a Claude Code run's prompt goes: Claude Code calls its own model provider. */
	public static final String CLAUDE_CODE = "Claude Code (its own model provider)";

	/** Whose step Tau's own daily look for a new version is ({@link UpdateCheck}): the owner's job, but not their doing. */
	public static final String UPDATE_CHECK = "Update check";

	/** What kind of step left. */
	public enum Kind {
		MODEL("Model call"),
		WEB("Web or API call"),
		TOOL_SERVER("Tool server"),
		CLAUDE_CODE("Claude Code run"),
		REMOTE_AGENT("Remote agent"),
		VENUE("Another venue"),
		MESSAGING("Message"),
		PAYMENT("Payment"),
		/** An operation whose reach is not known here: listed with an unknown destination, never left out. */
		OTHER("Other operation");

		public final String label;

		Kind(String label) {
			this.label = label;
		}
	}

	/** Where one step went: what kind it was and its destination. */
	public record Where(Kind kind, String destination) {
	}

	/**
	 * One step that left: when, which agent (an agent id, or "You" for a job
	 * not run by an agent), what kind, where to, the operation it ran, and the
	 * job it belongs to (null for an agent's own call, which has none).
	 */
	public record Step(long time, String agent, Kind kind, String destination, String operation, String jobId) {

		/** The step as the export writes it: derived fields only, never the record it came from. */
		public String json() {
			AMap<AString, ACell> m = convex.core.data.Maps.of(
				"time", Instant.ofEpochMilli(time).toString(),
				"agent", agent,
				"kind", kind.label,
				"destination", destination,
				"operation", operation);
			if (jobId != null) m = m.assoc(convex.core.data.Strings.create("job"), convex.core.data.Strings.create(jobId));
			return JSON.toString(m);
		}
	}

	/** What a step's classification needs from the venue beyond the step itself. */
	public interface Lookup {
		/** A tool server's address by its name, {@code venue} for {@code v/mcp}, else the owner's {@code w/mcp}; null if unknown. */
		String toolServerUrl(boolean venue, String name);

		/** The operation a tool name stands for, or null. */
		String toolOperation(String toolName);

		/** Whether a tool name is the agent harness's own (offered with no operation behind it). */
		default boolean harness(String toolName) {
			return false;
		}

		/** The host of the owner's MCP server added in Tau under {@code name}, or null if unknown. */
		default String tauServerHost(String name) {
			return null;
		}

		/** The site Tau's web search goes to, or null when none is set. */
		default String searchHost() {
			return null;
		}

		/** Nothing to look up. */
		Lookup NONE = new Lookup() {
			@Override
			public String toolServerUrl(boolean venue, String name) {
				return null;
			}

			@Override
			public String toolOperation(String toolName) {
				return null;
			}
		};
	}

	/** The harness's own tools: they run inside the venue and reach nothing. */
	private static final Set<String> HARNESS = Set.of("skill_load", "context_load", "context_unload", "more_tools",
		"compact", "complete_task", "fail_task", "park_task", "pinned_context", "subgoal", "complete", "fail");

	/** The id of a call the venue wrote into a conversation itself, to show the model something as its result (Covia's ToolCallIds). */
	private static final java.util.regex.Pattern DELIVERY = java.util.regex.Pattern.compile(
		"(?:context|context-pinned|context-observation|job-results)-[0-9a-f]{40}");

	/**
	 * The adapters whose operations run inside the venue on this computer:
	 * the lattice, files, agents and their harness, Tau's own operations (gods'
	 * bridges and envoys act through agents, whose calls are read from their
	 * conversations), the Inbox, notifications (whoever they are for reads them
	 * from the venue), keys and signing, and the rules an owner places on their
	 * own resources. Every other adapter is
	 * classified below or listed as {@link Kind#OTHER}; {@code PrivateAgentTest}
	 * fails when the catalogue has an adapter in neither set, so a new one is decided on.
	 */
	public static final Set<String> LOCAL = Set.of("covia", "memory", "memory-recall", "file", "dlfs", "vault",
		"archive", "hitl", "notify", "agent", "llmagent", "goaltree", "brightside", "tau", "job", "json", "jvm", "schema",
		"skills", "asset", "auth", "crypto", "secret", "token", "ucan", "user", "venue", "preferences", "scheduler",
		"room", "connections", "test", "privatescript", "rule",
		// Asks the Tailscale daemon on this computer, through its local API, about the tailnet.
		"tailscale",
		// Starts and stops a temporary Convex network inside the venue, which listens on this computer alone.
		"convex-peer");

	/** The adapters that may send something off this computer, each classified by {@link #classify}. */
	public static final Set<String> OUTBOUND = Set.of("http", "mcp", "claudecode", "langchain", "a2a", "remoteagent",
		"grid", "speech", "oauth", "convex", "p2p", "treasury", "callable", "telegram", "discord", "slack", "whatsapp",
		"moltbook", "mcpservers", "tauweb", "websocket");

	private static final Map<String, String> MESSAGING = Map.of("telegram", "Telegram", "discord", "Discord",
		"slack", "Slack", "whatsapp", "WhatsApp", "moltbook", "Moltbook");

	private Departures() {
	}

	// ------------------------------------------------------------------
	// One operation
	// ------------------------------------------------------------------

	/**
	 * Where running {@code op} with {@code input} sent something, or null when
	 * it stays on this computer.
	 */
	public static Where classify(String op, ACell input, Lookup lookup) {
		if (op == null) return null;
		if (lookup == null) lookup = Lookup.NONE;
		op = plain(op);
		if (op.startsWith("o/mcp/")) return toolServer(lookup.toolServerUrl(false, segment(op, "o/mcp/")));
		if (op.startsWith("v/models/")) {
			return model(op, null, text(input, "url"));
		}
		// Covia's adapter form ("http:get") names the same operation as its path.
		if (!op.contains("/") && op.indexOf(':') > 0) op = "v/ops/" + op.replace(':', '/');
		// Anything else (an asset by hash, an operation under o/ or w/) may run on any adapter: shown, not hidden.
		if (!op.startsWith("v/ops/")) return new Where(Kind.OTHER, UNKNOWN);
		String rest = op.substring("v/ops/".length());
		String adapter = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
		String sub = rest.contains("/") ? rest.substring(rest.indexOf('/') + 1) : "";
		// Tau's web reading: a page's site, or the search site, never the address or the words.
		// Tau's web reading: a page by its host, a search by the search site's. This computer is refused, as for http.
		if (rest.equals("tau/fetch") || rest.equals("tauweb/fetch")) {
			String url = text(input, "url");
			return PrivateAgent.loopback(url) ? null : new Where(Kind.WEB, orUnknown(PrivateAgent.host(url)));
		}
		if (rest.equals("tau/search") || rest.equals("tauweb/search")) {
			String host = lookup.searchHost();
			return (host != null && PrivateAgent.loopback("http://" + host + "/")) ? null : new Where(Kind.WEB, orUnknown(host));
		}
		if (isUpdateCheck(op)) return new Where(Kind.WEB, Releases.LATEST.getHost());
		if (LOCAL.contains(adapter)) return null;
		switch (adapter) {
			case "http": {
				String url = text(input, "url");
				// The venue's address policy refuses this computer and the local network, so such a call sent nothing.
				if (PrivateAgent.loopback(url)) return null;
				return new Where(Kind.WEB, orUnknown(PrivateAgent.host(url)));
			}
			case "websocket": {
				// What has arrived is kept here, so listing, reading and closing send nothing.
				// A send names only its socket, whose name the agent chose: shown, never taken for where it went.
				if ("send".equals(sub)) return new Where(Kind.WEB, UNKNOWN);
				if (!"connect".equals(sub)) return null;
				String url = text(input, "url");
				return PrivateAgent.loopback(url) ? null : new Where(Kind.WEB, orUnknown(PrivateAgent.host(url)));
			}
			case "mcp":
				return switch (sub) {
					case "tools-call", "tools-list", "add-server", "refresh" -> toolServer(first(text(input, "server"), text(input, "url")));
					case "remove-server", "add-tool", "create-token", "update-token", "delete-token", "get-token",
						"list-tokens" -> null;
					default -> sub.contains("/") ? toolServer(lookup.toolServerUrl(true, sub.substring(0, sub.indexOf('/')))) : null;
				};
			case "mcpservers", "mcp-servers":
				// Tau's own MCP servers: a call names the server, whose address the owner set on Settings.
				// Shown by the owner's name for it and its host: "notion · mcp.notion.com".
				if (!"call".equals(sub)) return null;
				String server = text(input, "server");
				String host = (server == null) ? null : lookup.tauServerHost(server);
				return new Where(Kind.TOOL_SERVER, (host == null) ? orUnknown(server) : server + " · " + host);
			case "claudecode":
				return ("run".equals(sub) || "session".equals(sub)) ? new Where(Kind.CLAUDE_CODE, CLAUDE_CODE) : null;
			case "langchain":
				if ("models".equals(sub) || sub.isEmpty()) return null;
				return model(op, text(input, "model"), text(input, "url"));
			case "a2a":
				// A linked agent's turn carries the agent's definition, an imported one may too: its endpoint is where it went.
				return new Where(Kind.REMOTE_AGENT, orUnknown(address(first(text(input, "url"), text(input, "agentUrl"),
					text(RT.getIn(input, "agent", "agent"), "endpoint"), text(RT.getIn(input, "agent"), "endpoint"),
					text(input, "agent")))));
			case "remoteagent":
				return new Where(Kind.REMOTE_AGENT, orUnknown(address(first(text(input, "url"), text(input, "agent")))));
			case "grid":
				return new Where(Kind.VENUE, orUnknown(address(first(text(input, "venue"), text(input, "url")))));
			case "speech":
				// The engine may be on this computer or a provider's; which one is not in the step, so it is shown, not hidden.
				return "engines".equals(sub) ? null : new Where(Kind.MODEL, UNKNOWN);
			case "oauth":
				// Completing a connection exchanges its code with the provider.
				return "complete".equals(sub) ? new Where(Kind.WEB, orUnknown(text(input, "provider"))) : null;
			case "convex":
				// Queries and transactions go to a Convex peer; keys, signing and encoding stay here.
				return ("query".equals(sub) || "transact".equals(sub)) ? new Where(Kind.OTHER, UNKNOWN) : null;
			case "p2p":
				if (!"send".equals(sub) && !"connect".equals(sub)) return null;
				AString did = RT.ensureString(RT.getIn(input, "did"));
				var key = did == null ? null : UCAN.fromDIDKey(did);
				return new Where("send".equals(sub) ? Kind.REMOTE_AGENT : Kind.VENUE,
					key == null ? UNKNOWN : UCAN.toDIDKey(key).toString());
			case "treasury":
				return "pay".equals(sub) ? new Where(Kind.PAYMENT, UNKNOWN) : null;
			default:
				String service = MESSAGING.get(adapter);
				// An adapter not known here, or a callable (which runs another operation): shown, not hidden.
				return (service != null) ? new Where(Kind.MESSAGING, service) : new Where(Kind.OTHER, UNKNOWN);
		}
	}

	/**
	 * Where a model call went: the provider and model in words
	 * ("Anthropic · Claude Opus 5.5"), or null for one on this computer (an
	 * Ollama model with Ollama here, or the offline test model).
	 * {@code ollamaUrl}: the address the call named for Ollama, if any.
	 */
	public static Where model(String llmOperation, String model, String ollamaUrl) {
		if (llmOperation == null) return new Where(Kind.MODEL, UNKNOWN);
		if (llmOperation.startsWith("v/test/")) return null;
		String op = Providers.fromRoute(llmOperation, model);
		String provider = Providers.providerOf(op);
		if ("ollama".equals(provider)) {
			String url = (ollamaUrl != null) ? ollamaUrl : PrivateAgent.ollamaUrl();
			if (PrivateAgent.loopback(url)) return null;
			return new Where(Kind.MODEL, "Ollama at " + orUnknown(PrivateAgent.host(url)));
		}
		Providers.Provider p = Providers.byId(provider);
		if (p == null) return new Where(Kind.MODEL, UNKNOWN);
		String label = Providers.shortLabel(op);
		String name = p.label().replace(" (local)", "");
		return new Where(Kind.MODEL, label.isBlank() ? name : name + " · " + label);
	}

	private static Where toolServer(String url) {
		String host = PrivateAgent.host(url);
		// A tool server on this computer is reached here; what it does itself is its own.
		if (host != null && PrivateAgent.loopback(url)) return null;
		return new Where(Kind.TOOL_SERVER, orUnknown(host));
	}

	/** A URL's host, or a {@code did:web} name's host; null for anything else. */
	static String address(String value) {
		if (value == null) return null;
		if (value.startsWith("did:web:")) {
			String rest = value.substring("did:web:".length());
			int colon = rest.indexOf(':');
			String host = (colon >= 0) ? rest.substring(0, colon) : rest;
			return host.replace("%3A", ":").toLowerCase(Locale.ROOT);
		}
		return PrivateAgent.host(value);
	}

	// ------------------------------------------------------------------
	// The records
	// ------------------------------------------------------------------

	/**
	 * Where Tau's web reading says a redirect took it: the list its gateway
	 * puts at the very end of its {@code redirects} field or its refusal.
	 * Anchored at the end, so text the page or a site wrote earlier in the
	 * same words is never read as the gateway's.
	 */
	private static final java.util.regex.Pattern HOPS = java.util.regex.Pattern.compile("(?:"
		+ java.util.regex.Pattern.quote(WebGateway.REDIRECTED.substring(0, WebGateway.REDIRECTED.indexOf("[%s]"))) + "|"
		+ java.util.regex.Pattern.quote(WebGateway.OPENED.substring(0, WebGateway.OPENED.indexOf("[%s]"))) + ")\\[([^\\]]*)\\]\\.\\s*\\z");

	/**
	 * The other hosts Tau's web reading sent to on one call, besides
	 * {@code listed}: each redirect hop's, in order, as the gateway's own
	 * words name them ({@code said}: its result's {@code redirects} field, or
	 * its refusal); this computer is left out, as for any web call.
	 */
	static List<String> webHops(String op, String result, String listed) {
		List<String> out = new ArrayList<>();
		if (!isWeb(op) || result == null) return out;
		java.util.regex.Matcher m = HOPS.matcher(result);
		if (!m.find()) return out;
		for (String h : m.group(1).split(", ")) {
			String host = h.strip();
			if (host.isEmpty() || host.equals(listed) || out.contains(host)) continue;
			if (PrivateAgent.loopback("http://" + host + "/")) continue;
			out.add(host);
		}
		return out;
	}

	/** {@code op} without the slashes at either end, which the venue ignores. */
	private static String plain(String op) {
		return (op == null) ? null : op.replaceAll("^/+|/+$", "");
	}

	private static boolean isUpdateCheck(String op) {
		return UpdateCheck.OP.equals(op) || "v/ops/brightside/check-update".equals(op);
	}

	private static final Set<String> WEB_READING = Set.of("v/ops/tau/fetch", "v/ops/tau/search", "v/ops/tauweb/fetch", "v/ops/tauweb/search");

	private static boolean isWeb(String op) {
		return op != null && WEB_READING.contains(op);
	}

	/**
	 * Whether {@code op} is Tau's web reading and {@code result} is its
	 * refusal before anything was sent: every such refusal ends with
	 * {@link WebGateway#NOTHING_SENT}, so only its ending is read.
	 */
	static boolean webRefused(String op, String result) {
		return result != null && result.strip().endsWith(WebGateway.NOTHING_SENT) && isWeb(op);
	}

	/** How a record from before Covia 0.13.0 says a model call had no key to make it with, whatever failure wraps it. */
	private static final java.util.regex.Pattern NO_KEY = java.util.regex.Pattern.compile("^(?:[\\w. ]+: )*API key not found for provider '");

	/**
	 * Whether the model call {@code record} holds failed for want of a key,
	 * before anything was sent: by the reason Covia records, or in an older
	 * record by its words. A provider's own words come inside Covia's "Model
	 * provider …", so a failure that began at the provider never reads as this
	 * one.
	 */
	static boolean hadNoKey(ACell record) {
		FailureCode failure = FailureCode.of(record);
		if (failure.code() != null) return LangChainAdapter.REASON_NO_KEY.toString().equals(failure.fact(covia.api.Fields.REASON));
		String error = text(record, "error");
		return error != null && NO_KEY.matcher(error).find();
	}

	/**
	 * How the venue's own refusal of a call under the caller's capabilities
	 * begins (Engine, CapabilityChecker): all that a tool result in a
	 * conversation, or a job from before Covia 0.13.0, says of it.
	 */
	static final String DENIED = "Capability denied";

	/**
	 * Whether a tool result is the venue's capability refusal: a failure
	 * ({@code isError}, or Covia's {@code "Error: "} form) whose text begins
	 * with {@link #DENIED}. A failure that only quotes those words, such as a
	 * tool server's own error text, is not one: that call reached the server.
	 */
	static boolean denied(ACell toolTurn) {
		String text = text(toolTurn, "content");
		if (text == null) return false;
		boolean failed = CVMBool.TRUE.equals(RT.getIn(toolTurn, "isError")) || text.startsWith("Error:");
		if (!failed) return false;
		String said = text.startsWith("Error:") ? text.substring("Error:".length()).strip() : text.strip();
		return said.startsWith(DENIED);
	}

	/** Covia's refusal to run an operation at all, by the caller's permissions or by the gate on them. */
	private static final java.util.regex.Pattern NOT_RUN = java.util.regex.Pattern.compile("(?:Error:\\s*)?" + DENIED
		+ "(?:: requires invoke on .*| by gate: .*\\. The grant covering invoke on \\S+ is conditional on its gate operation succeeding\\.)",
		java.util.regex.Pattern.DOTALL);

	/**
	 * Whether an agent's own call of {@code op} was certainly refused before it
	 * sent anything. The conversation keeps only a result's words, so they are
	 * read just for the operations here, whose words are always the venue's or
	 * Tau's own; a call of any other is listed whatever its result says. An
	 * HTTP call can also be refused at a redirect, after its first request, so
	 * there only a refusal to run the operation counts.
	 */
	static boolean refusedUnsent(String op, ACell toolTurn) {
		if (op == null || !denied(toolTurn)) return false;
		if (isWeb(op) || op.equals("v/ops/claudecode/run")) return true;
		return (op.startsWith("v/ops/http/") || op.equals(McpServersAdapter.CALL_OP))
			&& NOT_RUN.matcher(text(toolTurn, "content").strip()).matches();
	}

	/** Whether the job {@code record} holds was refused by the venue: its caller had no permission, or a rule forbade it. */
	static boolean refused(ACell record) {
		FailureCode failure = FailureCode.of(record);
		if (failure.code() != null) {
			return CapabilityDeniedException.CODE.equals(failure.code()) || RuleRefusedException.CODE.equals(failure.code());
		}
		String error = text(record, "error");
		return error != null && error.contains(DENIED);
	}

	/**
	 * Whether the call to a tool server that the job {@code record} holds failed
	 * before its input was sent. The server may still have been reached, and
	 * been given its own token, if connecting to it stopped part-way. A call
	 * that got no answer ({@link McpClientSession#NO_RESPONSE_CODE}) was sent.
	 */
	static boolean neverSent(ACell record) {
		return McpClientSession.NOT_SENT_CODE.equals(FailureCode.of(record).code());
	}

	/** How Covia says that a tool call was not sent, with any server and tool. */
	private static final java.util.regex.Pattern NOT_SENT = java.util.regex.Pattern.compile("Error: "
		+ java.util.Arrays.stream(McpClientSession.NOT_SENT.formatted("%s", McpClientSession.TOOL_CALL).split("%s", -1))
			.map(java.util.regex.Pattern::quote).collect(java.util.stream.Collectors.joining(".+")),
		java.util.regex.Pattern.DOTALL);

	/**
	 * As {@link #neverSent(ACell)}, for an agent's own call through Tau's
	 * operation, whose result in the conversation has only the words
	 * ({@link #refusedUnsent}).
	 */
	static boolean neverSent(String op, String result) {
		return McpServersAdapter.CALL_OP.equals(op) && result != null && NOT_SENT.matcher(result).matches();
	}

	/** What the gateway said on one call: its refusal or result text, else its result's {@code redirects} field. */
	static String said(ACell toolTurn) {
		if (toolTurn == null) return null;
		String text = text(toolTurn, "content");
		if (text != null) return text;
		return text(RT.getIn(toolTurn, "structuredContent"), "redirects");
	}

	/**
	 * The steps in {@code owner}'s job records that left: what you, Tau, a
	 * schedule or a god ran directly. Jobs an agent started are its own
	 * calls, which its conversation already holds ({@link #fromAgent}),
	 * except a linked agent's turn ({@link #linkedTurn}), which no
	 * conversation holds as a call.
	 */
	public static List<Step> fromJobs(Index<Blob, ACell> jobs, String owner, Lookup lookup) {
		List<Step> out = new ArrayList<>();
		if (jobs == null) return out;
		for (long i = 0; i < jobs.count(); i++) {
			MapEntry<Blob, ACell> e = jobs.entryAt(i);
			AMap<AString, ACell> record = RT.ensureMap(e.getValue());
			if (record == null) continue;
			JobList.Job job = JobList.project(e.getKey(), record, owner);
			String op = plain(job.operation());
			if (job.starter() == JobList.Starter.AGENTS && !linkedTurn(op, record.get(covia.api.Fields.INPUT))) continue;
			Where where = classify(op, record.get(covia.api.Fields.INPUT), lookup);
			if (where == null) continue;
			String error = text(record, "error");
			if (webRefused(op, error)) continue;
			if (where.kind() == Kind.MODEL && hadNoKey(record)) continue;
			if (where.kind() == Kind.TOOL_SERVER && neverSent(record)) continue;
			// This venue's own A2A send that could not be connected to left nothing there; one the agent may have
			// received stays. Read for Covia's own send alone, where the code is this venue's own account.
			if (job.operation() != null && JobList.A2A_SENDS.contains(job.operation()) && job.sentToAgentHere() && FailureCode.of(record).agentNotSent()) continue;
			// A look for a new version that was not Tau's own was refused before anything was sent.
			if (isUpdateCheck(op) && refused(record)) continue;
			// The gateway's own words only: its refusal, or its result's redirects field, never the page.
			String said = (error != null) ? error : text(record.get(covia.api.Fields.OUTPUT), "redirects");
			String who = isUpdateCheck(op) ? UPDATE_CHECK
				: (job.starter() == JobList.Starter.YOU) ? JobList.Starter.YOU.label
				: (job.agent() != null ? job.agent() : lastSegment(job.caller()));
			out.add(new Step(job.created(), who, where.kind(), where.destination(), op, job.id()));
			for (String hop : webHops(op, said, where.destination())) {
				out.add(new Step(job.created(), who, Kind.WEB, hop, op, job.id()));
			}
		}
		return out;
	}

	/**
	 * Whether a job is a linked agent's turn sent to its endpoint
	 * (docs/REMOTE_AGENTS.md, "Linked agents"). Covia starts it for whoever
	 * made the link, which may be one of the owner's agents, and it is in no
	 * conversation as a tool call: the conversation that asked holds only the
	 * question to the linked agent. It is told from an agent's own A2A call by
	 * carrying the linked agent's definition, where a call names an import.
	 */
	static boolean linkedTurn(String operation, ACell input) {
		return "v/ops/a2a/send".equals(operation)
			&& tau.model.LinkedAgent.ADAPTER.equals(text(RT.getIn(input, "agent", "agent"), "adapter"));
	}

	/**
	 * The steps of each agent in {@code records}, by its id ({@link #fromAgent}).
	 * An agent copied from another with its timeline holds the same turns as
	 * that one: each is listed once, for the agent that has its chat.
	 */
	public static List<Step> fromAgents(Map<String, ACell> records, Lookup lookup) {
		// Whole turns are compared only where two begin at once in a chat of the same id: comparing reads all they hold
		Map<String, Integer> alike = new HashMap<>();
		records.values().forEach(record -> new Timeline(record).entries().forEach(turn -> alike.merge(began(turn), 1, Integer::sum)));
		Set<ACell> listed = new HashSet<>();
		records.values().forEach(record -> {
			Set<String> chats = sessions(record).keySet();
			for (ACell turn : new Timeline(record).entries()) {
				if (alike.get(began(turn)) > 1 && chats.contains(chat(turn))) listed.add(turn);
			}
		});
		List<Step> out = new ArrayList<>();
		records.forEach((id, record) -> {
			Set<String> chats = sessions(record).keySet();
			out.addAll(fromAgent(id, record, lookup,
				turn -> alike.get(began(turn)) == 1 || chats.contains(chat(turn)) || listed.add(turn)));
		});
		return out;
	}

	/**
	 * The steps one agent took that left: each model call, and each tool call
	 * that reached off the computer and was not refused or left unsent. A turn
	 * is read from the agent's timeline, which holds the model each call went to
	 * and what its finished subgoals ran, or, when its calls aren't there, from
	 * its chat, at the agent's model as its record holds it.
	 */
	public static List<Step> fromAgent(String agentId, ACell record, Lookup lookup) {
		return fromAgent(agentId, record, lookup, turn -> true);
	}

	private static List<Step> fromAgent(String agentId, ACell record, Lookup lookup, Predicate<ACell> its) {
		List<Step> out = new ArrayList<>();
		Map<String, ACell> sessions = sessions(record);
		Timeline timeline = new Timeline(record);
		Map<String, Lookup> tools = new HashMap<>();
		sessions.forEach((id, session) -> tools.put(id, withToolIndex(session, lookup)));
		for (ACell turn : timeline.entries()) {
			if (its.test(turn)) ended(out, agentId, turn, tools.getOrDefault(chat(turn), (lookup != null) ? lookup : Lookup.NONE), lookup);
		}
		ACell config = RT.getIn(record, "config");
		Where model = model(text(config, "llmOperation"), text(config, "model"), null);
		sessions.forEach((id, session) -> {
			AVector<ACell> conversation = conversation(session);
			if (conversation == null) return;
			for (long j = 0; j < conversation.count(); j++) {
				ACell turn = conversation.get(j);
				if (!"assistant".equals(text(turn, "role")) || timeline.entryOf(id, turn) != null) continue;
				long ts = num(RT.getIn(turn, "ts"));
				AVector<?> calls = (RT.getIn(turn, "toolCalls") instanceof AVector<?> v) ? v : null;
				// One with no time is the venue's own copy of what an agent's turn completed with
				String source = text(turn, "source");
				boolean fromModel = ts > 0 && (source == null || source.equals("transition")) && !onlyDelivered(calls);
				if (fromModel && model != null) {
					out.add(new Step(ts, agentId, model.kind(), model.destination(), text(config, "llmOperation"), null));
				}
				if (calls == null || onlyDelivered(calls)) continue;
				Map<String, ACell> results = results(conversation, j);
				for (long k = 0; k < calls.count(); k++) {
					ACell call = (ACell) calls.get(k);
					call(out, agentId, ts, Timeline.Call.of(call, null), results.get(text(call, "id")), tools.get(id), lookup);
				}
			}
		});
		return out;
	}

	/** Adds what left in a turn that has ended, or in one of its subgoals, by the timeline's {@code frame} of it. */
	private static void ended(List<Step> out, String agentId, ACell frame, Lookup tools, Lookup lookup) {
		for (ACell modelCall : Timeline.modelCalls(frame)) {
			long ts = num(RT.getIn(modelCall, "ts"));
			String op = text(modelCall, "op");
			Where model = model(op, text(modelCall, "model"), null);
			if (model != null && !hadNoKey(modelCall)) {
				out.add(new Step(ts, agentId, model.kind(), model.destination(), op, null));
			}
			long replied = ts + num(RT.getIn(modelCall, "ms"));
			for (Timeline.Call call : Timeline.calls(modelCall)) {
				call(out, agentId, replied, call, call.outcome(), tools, lookup);
				if (call.frame() != null) ended(out, agentId, call.frame(), tools, lookup);
			}
		}
	}

	/** Adds what one of an agent's own tool calls sent, if it left and wasn't certainly stopped first. */
	private static void call(List<Step> out, String agentId, long ts, Timeline.Call call, ACell outcome, Lookup tools, Lookup lookup) {
		String name = call.name();
		String op = plain(call.operation());
		if (op == null) {
			if (name == null) return; // names no tool, so it runs nothing
			op = plain(name.contains("/") ? name : tools.toolOperation(name));
			if (op == null && (HARNESS.contains(name) || tools.harness(name))) return;
		}
		// A tool name that maps to no operation is still a call that may have left: shown, not hidden.
		Where where = (op == null) ? new Where(Kind.OTHER, UNKNOWN) : classify(op, call.input(), lookup);
		if (where == null || refusedUnsent(op, outcome)) return;
		String result = said(outcome);
		// Tau's web reading that stopped before sending (waiting, blocked, nobody to ask) sent nothing.
		if (webRefused(op, result) || neverSent(op, result)) return;
		out.add(new Step(ts, agentId, where.kind(), where.destination(), (op != null) ? op : name, null));
		for (String hop : webHops(op, result, where.destination())) {
			out.add(new Step(ts, agentId, Kind.WEB, hop, op, null));
		}
	}

	/** Newest first, at most {@code limit}. */
	public static List<Step> newestFirst(List<Step> steps, int limit) {
		List<Step> sorted = new ArrayList<>(steps);
		sorted.sort(Comparator.comparingLong(Step::time).reversed());
		return List.copyOf(sorted.subList(0, Math.min(limit, sorted.size())));
	}

	// ------------------------------------------------------------------

	/** An agent's chats, by their ids. */
	private static Map<String, ACell> sessions(ACell record) {
		Map<String, ACell> out = new LinkedHashMap<>();
		if (RT.getIn(record, "sessions") instanceof AMap<?, ?> sessions) {
			for (long i = 0; i < sessions.count(); i++) {
				MapEntry<?, ?> e = sessions.entryAt(i);
				out.put(Ids.text((ACell) e.getKey()), (ACell) e.getValue());
			}
		}
		return out;
	}

	/** Which chat a turn in the timeline belongs to, and when it began. */
	private static String began(ACell turn) {
		return chat(turn) + " " + num(RT.getIn(turn, "start"));
	}

	/** The id of the chat a turn in the timeline belongs to, or null. */
	private static String chat(ACell turn) {
		return Ids.text(RT.getIn(turn, covia.api.Fields.SESSION_ID));
	}

	/** Every turn of a session, as PrivateChats reads it: each frame's, compacted stretches opened. */
	private static AVector<ACell> conversation(ACell session) {
		return PrivateChats.conversation(session);
	}

	/** The session's own map of tool names to operations, ahead of {@code lookup}'s. */
	private static Lookup withToolIndex(ACell session, Lookup lookup) {
		Map<String, String> index = new HashMap<>();
		Set<String> harness = new HashSet<>();
		if (RT.getIn(session, "frames") instanceof AVector<?> frames) {
			for (long i = 0; i < frames.count(); i++) {
				if (!(RT.getIn((ACell) frames.get(i), "renderedContext", "toolIndex") instanceof AMap<?, ?> m)) continue;
				harness.addAll(HARNESS); // unless this index gives the name an operation
				for (long j = 0; j < m.count(); j++) {
					MapEntry<?, ?> e = m.entryAt(j);
					String op = text((ACell) e.getValue(), "operation");
					if (op != null) index.putIfAbsent(e.getKey().toString(), op);
					// A loaded skill's tool can be kept with its skill but no operation: not one of the venue's own.
					else if (text((ACell) e.getValue(), "source") == null && text((ACell) e.getValue(), "ref") == null) {
						harness.add(e.getKey().toString());
					}
				}
			}
		}
		Lookup base = (lookup != null) ? lookup : Lookup.NONE;
		return new Lookup() {
			@Override
			public String toolServerUrl(boolean venue, String name) {
				return base.toolServerUrl(venue, name);
			}

			@Override
			public boolean harness(String toolName) {
				return harness.contains(toolName) && !index.containsKey(toolName);
			}

			@Override
			public String searchHost() {
				return base.searchHost();
			}

			@Override
			public String toolOperation(String toolName) {
				if (toolName == null) return null;
				String op = index.get(toolName);
				return (op != null || harness(toolName)) ? op : base.toolOperation(toolName);
			}
		};
	}

	/**
	 * The results of the calls the turn at {@code asked} made, each by its
	 * call's id: those before the next assistant turn. A provider may use an id
	 * again in a later turn, and the result there must not hide this turn's
	 * call. An id used twice in one turn has no result here, so both calls are
	 * listed.
	 */
	private static Map<String, ACell> results(AVector<ACell> conversation, long asked) {
		Map<String, ACell> out = new HashMap<>();
		Set<String> twice = new java.util.HashSet<>();
		for (long i = asked + 1; i < conversation.count(); i++) {
			ACell turn = conversation.get(i);
			String role = text(turn, "role");
			if ("assistant".equals(role)) break;
			if (!"tool".equals(role)) continue;
			String id = text(turn, "id");
			if (id != null && out.put(id, turn) != null) twice.add(id);
		}
		out.keySet().removeAll(twice);
		return out;
	}

	/** Whether a turn's calls are only the venue's own way of showing the model something, which no model asked for. */
	private static boolean onlyDelivered(AVector<?> calls) {
		if (calls == null || calls.isEmpty()) return false;
		for (long i = 0; i < calls.count(); i++) {
			String id = text((ACell) calls.get(i), "id");
			if (id == null || !DELIVERY.matcher(id).matches()) return false;
		}
		return true;
	}

	private static String segment(String op, String prefix) {
		String rest = op.substring(prefix.length());
		int slash = rest.indexOf('/');
		return (slash >= 0) ? rest.substring(0, slash) : rest;
	}

	private static String lastSegment(String s) {
		if (s == null) return "";
		int colon = s.lastIndexOf(':');
		int slash = s.lastIndexOf('/');
		int at = Math.max(colon, slash);
		return (at >= 0 && at < s.length() - 1) ? s.substring(at + 1) : s;
	}

	private static String first(String... values) {
		for (String v : values) if (v != null && !v.isBlank()) return v;
		return null;
	}

	private static String orUnknown(String host) {
		return (host == null || host.isBlank()) ? UNKNOWN : host;
	}

	private static String text(ACell c, String key) {
		AString s = RT.ensureString(RT.getIn(c, key));
		return (s == null) ? null : s.toString();
	}

	private static long num(ACell c) {
		return (c instanceof CVMLong l) ? l.longValue() : 0;
	}
}
