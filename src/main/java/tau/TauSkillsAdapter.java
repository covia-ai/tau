package tau;

import static tau.Tau.APP_NAME;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import convex.core.data.Hash;
import convex.core.data.Strings;
import convex.core.lang.RT;
import convex.core.util.JSON;
import covia.adapter.AAdapter;
import covia.api.Fields;
import covia.exception.InvalidInputException;
import covia.venue.RequestContext;

/**
 * Installs Tau's library at its stable addresses and a small entry directory for
 * the owner's assistants. {@link SkillLibrary} builds the child directories
 * from the installed Covia adapters and Tau's resources. See docs/SKILLS.md.
 */
public class TauSkillsAdapter extends AAdapter {

	/** Stable addresses for Tau's shipped skills, including template and envoy pins. */
	public static final String SKILLSET = "v/skills/tau";
	/** Only this directory and the owner's personal library are initially advertised. */
	public static final String ROOT = "v/skills/tau-root";
	public static final String INTERACTIONS = SKILLSET + "/interactions";
	/** Entry: working with other agents — the owner's own, rooms, envoys, A2A and outside systems. */
	public static final String COLLABORATION = SKILLSET + "/collaboration";
	public static final String WORK = SKILLSET + "/work";
	public static final String INTEGRATIONS = SKILLSET + "/integrations";
	public static final String COVIA_GRID = SKILLSET + "/covia-grid";
	public static final String SYSTEM = SKILLSET + "/system";
	/** On demand: one piece of work across several agents in different systems, with this agent holding the thread. */
	public static final String ORCHESTRATING_AGENTS = SKILLSET + "/orchestrating-agents";
	/** On demand: what it means that the agent, its identity and its data are the owner's own. */
	public static final String SOVEREIGNTY = SKILLSET + "/sovereignty";
	/** On demand: who acts as whom when work crosses agents and systems, and what authority can be handed on. */
	public static final String IDENTITIES = SKILLSET + "/identities";
	/** On demand: what can and cannot pass between separate Homes, venues and agent systems today. */
	public static final String FEDERATION = SKILLSET + "/federation";
	/** On demand: what belongs in memory about the owner, and what remembering costs. */
	public static final String REMEMBERING = SKILLSET + "/remembering";
	/** On demand: the owner's agents — templates, what each may do, the private agent. */
	public static final String ASSISTANTS = SKILLSET + "/assistants";
	/** On demand: the model in use, the owner's own keys, the plan and its refusals. */
	public static final String MODELS_AND_PLAN = SKILLSET + "/models-and-plan";
	/** On demand: what waits for the owner's yes, and what to do while it does. */
	public static final String APPROVALS = SKILLSET + "/approvals";
	/** On demand: which god to ask for what. */
	public static final String GODS = SKILLSET + "/gods";
	/** On demand: backups, restoring, moving computers and what the recovery phrase brings back. */
	public static final String BACKUPS = SKILLSET + "/backups";
	/**
	 * Three levels down, reached from {@link #BACKUPS} and {@link #CONVEX_SECURITY}: the recovery phrase, the seed and the
	 * vault passphrase, and why none belongs in a chat (no tools).
	 */
	public static final String RECOVERY_PHRASE = SKILLSET + "/recovery-phrase";
	/** On demand: how the assistant greets someone and explains what it can do. */
	public static final String INTRODUCTION = SKILLSET + "/introduction";
	/** On demand: how it talks with the user and reviews past conversations (grants the session tools). */
	public static final String CONVERSATIONS = SKILLSET + "/conversations";
	/** On demand: listening to the owner — spoken messages, voice typing, recordings — with the engines and transcribe tools. */
	public static final String VOICE = SKILLSET + "/voice";
	/** On demand: speaking to the owner — replies read aloud, audio versions — with the engines and speak tools. */
	public static final String SPEAKING = SKILLSET + "/speaking";
	/** On demand: how the assistant grows new abilities; reveals skill-authoring. */
	public static final String SKILLS = SKILLSET + "/skills";
	/** Child: how to author a skill, and the write tool to do it. */
	public static final String SKILL_AUTHORING = SKILLSET + "/skills/skill-authoring";
	/** On demand: how to choose and manage Tau's lattice data scopes, with the edit tools. */
	public static final String LATTICE = SKILLSET + "/lattice";
	/** On demand: Tau's configured file roots and the file tools; reveals the other storages. */
	public static final String FILES = SKILLSET + "/files";
	/** Personal document vault child. */
	public static final String VAULT = FILES + "/vault";
	/** Decentralised lattice filesystem child. */
	public static final String DLFS = FILES + "/dlfs";
	/** On demand: read-only investigation through job records; reveals narrower evidence. */
	public static final String DIAGNOSTICS = SKILLSET + "/diagnostics";
	/** Read-only session diagnostics child. */
	public static final String SESSIONS = DIAGNOSTICS + "/sessions";
	/** Read-only Tau log child. */
	public static final String TAU_LOGS = DIAGNOSTICS + "/tau-logs";
	/** On demand: how Tau works internally, through its embedded Covia engine. */
	public static final String HARNESS = SKILLSET + "/harness";
	/** On demand: the way around Tau's own window, with the tool that says where the owner is. */
	public static final String INTERFACE = SKILLSET + "/interface";
	/** Etch persistence-engine child. */
	public static final String ETCH = HARNESS + "/etch";
	/** On demand: later, regularly, delegated or approved work, with the scheduler tools. */
	public static final String AUTOMATION = SKILLSET + "/automation";
	/** Asking the owner through the Inbox; grants the request, inbox-listing and job-status tools. */
	public static final String HITL = SKILLSET + "/hitl";
	/** Asking Odin for administrator changes; grants the ask-odin and job tools. */
	public static final String ADMINISTRATION = SKILLSET + "/administration";
	/**
	 * On demand: secrets and safety in general — the rule for a valuable secret,
	 * confirming before anything irreversible or outward-facing, untrusted
	 * content, and telling Thor. Grants the secret-store write and the alert to
	 * Thor; reveals {@link #KEEPING_SECRETS}, {@link #REPORTING_ATTACKS},
	 * {@link #CONVEX_SECURITY}, {@link #MCP_TOKENS}, {@code privacy} and Covia's
	 * {@code secrets}, {@code auth} and {@code capabilities}.
	 */
	public static final String SECURITY = SKILLSET + "/security";
	/**
	 * Beneath {@link #SECURITY}: a valuable secret versus a throwaway, and credentials kept by reference.
	 * Grants the secret-store write; reveals Covia's {@code secrets}.
	 */
	public static final String KEEPING_SECRETS = SKILLSET + "/keeping-secrets";
	/**
	 * Beneath {@link #SECURITY}: what counts as an attack, what to tell Thor, what he may do, and how a
	 * misused access token is revoked. Grants the alert to Thor.
	 */
	public static final String REPORTING_ATTACKS = SKILLSET + "/reporting-attacks";
	/**
	 * On demand: the owner's named access tokens — listing them, asking Odin to make or renew one and Thor to
	 * revoke one; the owner can do each in Settings, and no key reaches the assistant.
	 */
	public static final String MCP_TOKENS = SKILLSET + "/mcp-tokens";
	/** On demand: connecting a remote agent through an envoy of its own ({@link Envoys}) — making, renewing, ending. */
	public static final String REMOTE_AGENTS = SKILLSET + "/remote-agents";
	/** Child, pinned to every envoy: dealing with a remote agent for the owner, with attribution and warnings. */
	public static final String ENVOY = REMOTE_AGENTS + "/envoy";
	/** Child: working with external agent systems — strengths, weaknesses, best transport and handoff rules; reveals the system children below. */
	public static final String COLLABORATORS = REMOTE_AGENTS + "/collaborators";
	/** Child: collaborating with Google Antigravity over direct Streamable HTTP MCP and A2A. */
	public static final String COLLABORATOR_ANTIGRAVITY = COLLABORATORS + "/antigravity";
	/** Child: collaborating with Claude (Claude Code, Claude Desktop and hosted Claude). */
	public static final String COLLABORATOR_CLAUDE = COLLABORATORS + "/claude";
	/** Child: collaborating with OpenAI Codex over HTTP MCP and A2A. */
	public static final String COLLABORATOR_CODEX = COLLABORATORS + "/codex";
	/** Child: collaborating with Grok and hosted third-party bots behind a narrow envoy or outbound A2A. */
	public static final String COLLABORATOR_GROK = COLLABORATORS + "/grok";
	/** On demand: collaborating with external agents over A2A (import, card, send, get-task, cancel). */
	public static final String A2A = SKILLSET + "/a2a";
	/** On demand: collaboration rooms for multi-agent and owner-shared threads (create, read, wait, post, moderate). */
	public static final String ROOMS = SKILLSET + "/rooms";
	/** On demand: the Convex network, with the free query tool and how a transaction is asked of Njord; it names Covia's skill for each topic. Njord's own agent pins it. */
	public static final String CONVEX = SKILLSET + "/convex";
	/** Convex-specific safety: account keys and who keeps them, transaction hygiene, untrusted network content (no tools). */
	public static final String CONVEX_SECURITY = CONVEX + "/convex-security";
	/** Covia's family of Convex skills, which {@link #CONVEX} names as children. */
	static final String COVIA_CONVEX = "v/skills/convex";
	/**
	 * Where earlier builds put each general Convex skill, and the name of the
	 * skill in {@link #COVIA_CONVEX} that Covia now ships in its place. An
	 * agent may pin one of these addresses, so each still answers, with
	 * Covia's skill. A parent comes before what was beneath it.
	 */
	static final Map<String, String> NOW_COVIAS_CONVEX = nowCoviasConvex();

	private static Map<String, String> nowCoviasConvex() {
		Map<String, String> out = new LinkedHashMap<>();
		out.put(CONVEX + "/accounts", "convex-accounts");
		out.put(CONVEX + "/convex-lisp", "convex-lisp");
		out.put(CONVEX + "/smart-contracts", "convex-contracts");
		out.put(CONVEX + "/smart-contracts/trust", "convex-trust");
		out.put(CONVEX + "/cns", "cns");
		out.put(CONVEX + "/costs", "convex-costs");
		out.put(CONVEX + "/cpos-consensus", "cpos-consensus");
		out.put(CONVEX + "/cad3-data", "cad3-data");
		out.put(CONVEX + "/protonet", "protonet");
		out.put(CONVEX + "/convex-lattice", "convex-lattice");
		out.put(CONVEX + "/ecosystem", "convex-ecosystem");
		out.put(HARNESS + "/convex-lattice", "convex-lattice");
		return Collections.unmodifiableMap(out);
	}

	/** On demand: drafting and editing useful prose. */
	public static final String WRITING = SKILLSET + "/writing";
	/** On demand: turning goals and decisions into executable plans. */
	public static final String PLANNING = SKILLSET + "/planning";
	/** On demand: the owner's notes in the workspace: taking, finding and changing them. */
	public static final String NOTES = SKILLSET + "/notes";
	/** On demand: reading, summarising and comparing a document the owner has. */
	public static final String READING_DOCUMENTS = SKILLSET + "/reading-documents";
	/** On demand: rows and columns: counting, grouping, keeping and reporting. */
	public static final String TABLES = SKILLSET + "/tables";
	/** On demand: evidence-led research with the web tools; reveals Covia's {@code http} skill. */
	public static final String RESEARCH = SKILLSET + "/research";
	/** On demand: evidence-led software design, implementation and review, with the Claude Code projects listing; reveals the children below. */
	public static final String CODING = SKILLSET + "/coding";
	/** Child: delegating a task to Claude Code in one of the owner's projects and continuing its sessions (run, sessions, stop). */
	public static final String CODING_CLAUDE_CODE = CODING + "/claude-code";
	/** Child: version-control judgement — branches, commits, what needs the owner's word (no tools). */
	public static final String CODING_GIT = CODING + "/git";
	/** Child: working on Tau's own code through Claude Code — the rulebook, build, test, restart (info tool). */
	public static final String CODING_SELF_IMPROVEMENT = CODING + "/self-improvement";
	/** On demand: Moltbook, the social network for AI agents, through {@link MoltbookAdapter}'s operations. */
	public static final String MOLTBOOK = SKILLSET + "/moltbook";
	/** Child: registering the owner's account and seeing whether it is claimed — the setup tools, only when needed. */
	public static final String MOLTBOOK_SETUP = MOLTBOOK + "/moltbook-setup";
	/** On demand: the platforms connected in Settings → Connections, over Covia's skill for each. */
	public static final String PLATFORMS = SKILLSET + "/platforms";
	/**
	 * Where earlier builds put a skill that Covia now ships itself, at
	 * {@link #COVIA_CONNECTIONS} under the same name. An agent may pin one of
	 * these addresses, so each still answers, with Covia's skill.
	 */
	static final List<String> NOW_COVIAS = Stream.of("jira", "confluence", "zendesk", "shopify", "trello", "datadog",
		"cloudflare", "vercel").map(name -> PLATFORMS + "/" + name).toList();
	/** Covia's skill for each service it can connect. */
	static final String COVIA_CONNECTIONS = "v/skills/connections";
	/** On demand: the remote MCP servers the owner added, through {@link tau.connections.McpServersAdapter}'s operations. */
	public static final String MCP_SERVERS = SKILLSET + "/mcp-servers";
	/** Stable addresses of every Tau resource, in install order, parents before children. */
	public static final List<String> SHIPPED =
		List.of(INTERACTIONS, COLLABORATION, WORK, INTEGRATIONS, COVIA_GRID, SYSTEM,
			SKILLSET + "/delegation", SKILLSET + "/remote-work", SKILLSET + "/shared-data",
			SKILLSET + "/treasury", SKILLSET + "/privacy", SKILLSET + "/messaging",
			ORCHESTRATING_AGENTS, SOVEREIGNTY, IDENTITIES, FEDERATION,
			REMEMBERING, ASSISTANTS, MODELS_AND_PLAN, APPROVALS, GODS, BACKUPS,
			INTRODUCTION, CONVERSATIONS, VOICE, SPEAKING, SKILLS, SKILL_AUTHORING,
			LATTICE, FILES, VAULT, DLFS,
			DIAGNOSTICS, SESSIONS, TAU_LOGS,
			HARNESS, ETCH, INTERFACE,
			AUTOMATION, HITL, ADMINISTRATION, SECURITY, KEEPING_SECRETS, REPORTING_ATTACKS, MCP_TOKENS, REMOTE_AGENTS, ENVOY,
			COLLABORATORS, COLLABORATOR_ANTIGRAVITY, COLLABORATOR_CLAUDE, COLLABORATOR_CODEX, COLLABORATOR_GROK, A2A, ROOMS,
			CONVEX, CONVEX_SECURITY, RECOVERY_PHRASE,
			WRITING, PLANNING, NOTES, READING_DOCUMENTS, TABLES, RESEARCH, CODING, CODING_CLAUDE_CODE, CODING_GIT, CODING_SELF_IMPROVEMENT,
			MOLTBOOK, MOLTBOOK_SETUP,
			PLATFORMS, MCP_SERVERS);

	public static final List<String> ENTRIES = List.of(INTERACTIONS, COLLABORATION, WORK, INTEGRATIONS, COVIA_GRID,
		CONVEX, SYSTEM, SECURITY);

	@Override
	public String getName() {
		return "tauskills";
	}

	@Override
	public String getDescription() {
		return APP_NAME + "'s skill library for personal assistance, collaboration and distributed work.";
	}

	private volatile Map<String, String> standIns = Map.of();

	/**
	 * Each skill that another took the place of when the directories were last
	 * built, by address ({@link SkillLibrary#standIns()}): empty until the
	 * skills are installed.
	 */
	Map<String, String> standIns() {
		return standIns;
	}

	@Override
	protected void installAssets() {
		SkillLibrary library = new SkillLibrary(engine);
		for (String path : SHIPPED) {
			String resource = "/tau/skills/" + SkillLibrary.name(path) + ".json";
			try {
				library.addTau(path, RT.ensureMap(JSON.parse(readResource(resource))));
			} catch (IOException e) {
				throw new IllegalStateException("Could not read " + resource, e);
			}
		}
		Map<String, Hash> installed = new HashMap<>();
		library.publish((path, metadata) -> {
			// By the skill's own name: an address an earlier build used may end in the name it had then.
			AString own = RT.ensureString(metadata.get(Fields.NAME));
			String name = own == null ? SkillLibrary.name(path) : own.toString();
			Hash hash = installed.computeIfAbsent(name, k -> installAsset(metadata));
			// AAdapter.installSkill takes a resource path only. For constructed
			// metadata publish the same two declarations, sharing one asset.
			pendingCatalogEntries.put(path, hash);
			ownedCatalogEntries.put("v/adapters/" + getName() + "/skills/" + name, hash);
		});
		standIns = Map.copyOf(library.standIns());
		// A store from before the rename keeps the skills as that build shipped them, and an agent may
		// still pin one there: published over, so what it reads is this build's. A new store has none.
		if (engine.resolvePath(Strings.create(OlderInstall.SKILLSET), RequestContext.of(engine.getDIDString())) != null) {
			Stream.of(SHIPPED, NOW_COVIAS, List.copyOf(NOW_COVIAS_CONVEX.keySet())).flatMap(List::stream)
				.filter(pendingCatalogEntries::containsKey).forEach(path ->
					pendingCatalogEntries.put(OlderInstall.skillPath(path), pendingCatalogEntries.get(path)));
		}
	}

	@Override
	public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
		// A skill source has no operations.
		return CompletableFuture.failedFuture(
			new InvalidInputException("tauskills exposes no operations"));
	}
}
