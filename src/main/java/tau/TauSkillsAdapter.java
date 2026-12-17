package tau;

import static tau.Tau.APP_NAME;

import java.util.concurrent.CompletableFuture;

import convex.core.data.ACell;
import convex.core.data.AMap;
import convex.core.data.AString;
import covia.exception.InvalidInputException;
import covia.adapter.AAdapter;
import covia.venue.RequestContext;

/**
 * Installs Tau's default skill library into the venue's {@code v/}
 * namespace — kept as its own adapter so the shipped skills are a self-contained
 * unit, separate from Tau's operations ({@link TauAdapter}).
 *
 * <p><b>Every top-level skill is a useful first load.</b> Tau's
 * assistant is general-purpose, and loading a skill is its first step towards
 * specialising for a task: the skill it reaches for from the index must solve
 * the general form of the problem itself — its judgement and the tools an
 * everyday ask needs — and reveal children for the specific sub-issues, each
 * of which is again a useful load. No shipped skill is a bare router. A
 * skill's tools become callable only once it is loaded, so what a
 * top-level skill costs every turn is its index line; a load appends its body
 * and its tools' definitions to that session's history, re-read on every
 * later turn until compaction, and leaves the cached prefix and the fixed tool
 * manifest untouched (Covia routes the new tools through {@code invoke_tool}
 * until the prefix is next rebuilt). Unloading retracts only a skill's
 * tools and the children it revealed — its instructions stay in history — so
 * no shipped body tells the agent to unload.</p>
 *
 * <p>Skills, under {@code v/skills/tau/…}:</p>
 * <ul>
 *   <li><b>introduction</b> — greeting guidance, and how it presents what it
 *       can do from its skills index; loaded on demand rather than occupying
 *       every turn.</li>
 *   <li><b>conversations</b> — how it talks with the user and reviews past
 *       conversations; grants the past-session tools ({@code agent:sessions},
	 *       {@code agent:session-read}, {@code agent:summarise}, {@code agent:compact-session}).</li>
 *   <li><b>voice</b> and <b>speaking</b> — listening to the owner and speaking
 *       to them, as separate as the owner's own choices of voice typing and
 *       reading aloud. Voice: words misheard on the way, half a thought or
 *       words not said to it, which it may let pass, recordings, and voice
 *       typing in the app; grants the speech module's engines and transcribe
 *       tools. Speaking: replies written to be heard, audio versions, and
 *       reading aloud in the app; grants engines and speak. Together,
 *       Tau's judgement over the operations the module's own
 *       {@code speech} skill grants, which is written for messaging bots.</li>
 *   <li><b>skills</b> — how it grows new abilities; grants the read-only
 *       skills list/read tools for surveying skillsets, and reveals
 *       <b>skill-authoring</b> plus Covia's {@code skill-import}.</li>
 *   <li><b>skill-authoring</b> — the child whose facet grants
 *       {@code covia:write} plus Tau's path-constrained skill deletion
 *       tool, so the assistant can reversibly manage its own {@code w/skills}.</li>
 *   <li><b>lattice</b> — choosing and managing persistent workspace, agent,
 *       conversation and job-scoped data, with the edit tools; reveals Covia's
 *       {@code assets} and {@code secrets} children.</li>
 *   <li><b>files</b> — Tau's configured file roots with the file tools;
 *       reveals <b>vault</b> (the owner's document vault) and <b>dlfs</b>
 *       (named lattice drives) for the other places files live.</li>
 *   <li><b>diagnostics</b> — read-only investigation through job records, with
 *       the lattice read and job tools; reveals <b>sessions</b> and
 *       <b>tau-logs</b> for narrower evidence.</li>
 *   <li><b>harness</b> — how Tau works internally, through the embedded
 *       Covia engine, with the read and who-am-I tools; reveals <b>etch</b> and
 *       <b>convex-lattice</b> for the layers beneath.</li>
 *   <li><b>automation</b> — later, regularly, delegated or approved work, with
 *       Covia's scheduler tools; reveals Covia's {@code tasks} and
 *       {@code orchestration} skills and Tau's own <b>hitl</b>.</li>
 *   <li><b>hitl</b> — when and how to ask the owner through the Inbox, and
 *       what they will see; grants the request, inbox-listing and job-status
 *       tools.</li>
 *   <li><b>administration</b> — when and how to ask {@link Odin}, the
 *       operator's administrative agent, for changes beyond the assistant's
 *       own authority; grants {@code brightside:ask-odin} and the job tools.</li>
 *   <li><b>security</b> — secrets and safety in general: a valuable secret
 *       versus a throwaway the owner has authorised, credentials kept by
 *       reference, confirming before anything irreversible or outward-facing,
 *       untrusted content, reporting attacks to {@link Thor}; grants the
 *       secret-store write and {@code brightside:alert-thor}, and reveals
 *       <b>convex-security</b> and Covia's {@code secrets}.</li>
 *   <li><b>mcp-tokens</b> — the owner's named access tokens: listing and
 *       revoking them, and sending the owner to Settings to make one, so no key
 *       passes through the conversation ({@link Tokens}). Named as Covia's own
 *       {@code mcp-tokens} skill, which creates tokens with the key in its
 *       result, so this one is found first by name.</li>
 *   <li><b>remote-agents</b> — connecting an AI agent outside this venue
 *       through an envoy of its own: asking the owner what it may reach,
 *       making and renewing the envoy and its token ({@link Envoys}) without
 *       the key passing through the conversation, the network, looking after
 *       and ending one; grants {@code brightside:make-envoy}, the envoy
 *       operations and Hermod's ask. Its child <b>envoy</b> is pinned to every
 *       envoy: passing on what looks genuine with who sent it, warning on what
 *       does not, saying which agent answered, and asking Hermod when
 *       unsure.</li>
 *   <li><b>convex</b> — the Convex network as the owner meets it, with the
 *       free query tool; routes to <b>accounts</b>, <b>convex-lisp</b>,
 *       <b>smart-contracts</b> (whose own child <b>trust</b> covers trust
 *       monitors), <b>cns</b>, <b>costs</b>, <b>convex-security</b>,
 *       <b>cpos-consensus</b>, <b>cad3-data</b>, <b>protonet</b>,
 *       <b>ecosystem</b> and the shared <b>convex-lattice</b> child (the same
 *       resource as the harness child, so the index shows it once). The
 *       on-chain children grant {@code brightside:ask-njord} too, since every
 *       transaction goes through {@link Njord}; the knowledge children grant
 *       nothing.</li>
 *   <li><b>writing</b> and <b>planning</b> — everyday working methods,
 *       loaded only when the task calls for them.</li>
 *   <li><b>coding</b> — the working method, with the listing of the owner's
 *       Claude Code projects ({@link ClaudeCode}); reveals <b>claude-code</b>
 *       (delegating a task in a project and continuing its sessions, with the
 *       run, sessions and stop tools — Tau's judgement over the same
 *       operations the module's own {@code claudecode} skill grants),
 *       <b>git</b> (version-control judgement; no tools) and
 *       <b>self-improvement</b> (working on Tau's own code through
 *       Claude Code, with the info tool).</li>
 *   <li><b>research</b> — evidence-led research with the web tools; reveals
 *       Covia's own {@code http} skill for credentialed APIs and keeps the
 *       untrusted-content boundary in its own body.</li>
 *   <li><b>moltbook</b> — taking part in Moltbook, the social network for AI
 *       agents, as the owner's agent; grants {@link MoltbookAdapter}'s typed
 *       operations, which resolve the account's key inside the venue.
 *       <b>moltbook-setup</b> — registering the account, seeing whether the
 *       owner has claimed it — is its child, so those tools appear only when
 *       needed; the owner can also set up in Settings → Connections
 *       ({@link Moltbook}).</li>
 *   <li><b>platforms</b> — the platforms the owner connects in Settings →
 *       Connections ({@link tau.connections.Catalogue}): what is connected,
 *       and the record at {@code w/connections/<platform>} that names its
 *       host and, for a site-based one, its site; grants the connections list
 *       and the read tool. Its children are the platforms Covia has no skill
 *       for, or none that knows the owner's site: <b>jira</b>,
 *       <b>confluence</b>, <b>zendesk</b> and <b>shopify</b> (each also grants
 *       the read tool, for its site), <b>trello</b>, <b>datadog</b>,
 *       <b>cloudflare</b> and <b>vercel</b>; each has a {@code connection}
 *       block as Covia's do, its reads, and which calls change things and so
 *       ask first. It also reveals Covia's own {@code connections}.</li>
 * </ul>
 *
 * <p>The venue's own library, {@code v/skills/root}, sits beside this one in
 * the assistant's skillsets: its entry points (agents, grid, auth, connections,
 * venue, discovery, covia, workspace) are useful first loads of the same
 * shape, each revealing its family.</p>
 *
 * <p>Registered on the embedded engine at launch ({@link EmbeddedVenue}); like
 * any Covia adapter, its skills live and die with it. This adapter has no
 * operations — it is purely a skill source.
 */
public class TauSkillsAdapter extends AAdapter {

	/** Tau's default skillset under the venue namespace. */
	public static final String SKILLSET = "v/skills/tau";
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
	/** Etch persistence-engine child. */
	public static final String ETCH = HARNESS + "/etch";
	/** Convex lattice-model child. */
	public static final String CONVEX_LATTICE = HARNESS + "/convex-lattice";
	/** On demand: later, regularly, delegated or approved work, with the scheduler tools. */
	public static final String AUTOMATION = SKILLSET + "/automation";
	/** Asking the owner through the Inbox; grants the request, inbox-listing and job-status tools. */
	public static final String HITL = SKILLSET + "/hitl";
	/** Asking Odin for administrator changes; grants the ask-odin and job tools. */
	public static final String ADMINISTRATION = SKILLSET + "/administration";
	/**
	 * On demand: secrets and safety in general — a valuable secret versus a
	 * throwaway, credentials kept by reference, confirming before anything
	 * irreversible or outward-facing, untrusted content. Grants the secret-store
	 * write; reveals {@link #CONVEX_SECURITY} and Covia's {@code secrets}.
	 */
	public static final String SECURITY = SKILLSET + "/security";
	/** On demand: the owner's named access tokens — list and revoke; making one is the owner's, in Settings. */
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
	/** On demand: the Convex network, with the free query tool — routes to topic children. */
	public static final String CONVEX = SKILLSET + "/convex";
	/** Accounts, balances, transfers, creating an account (query + ask Njord). */
	public static final String CONVEX_ACCOUNTS = CONVEX + "/accounts";
	/** The language: syntax, values, core forms, query versus transaction, error codes (query + ask Njord). */
	public static final String CONVEX_LISP = CONVEX + "/convex-lisp";
	/** Actors: deploy, call, upgrade, tokens (query + ask Njord); reveals {@link #CONVEX_TRUST}. */
	public static final String CONVEX_SMART_CONTRACTS = CONVEX + "/smart-contracts";
	/** Trust monitors — the authorisation model — as a child of smart contracts (query + ask Njord). */
	public static final String CONVEX_TRUST = CONVEX_SMART_CONTRACTS + "/trust";
	/** Name resolution and registration (query + ask Njord). */
	public static final String CONVEX_CNS = CONVEX + "/cns";
	/** Juice and memory: what things cost, why they fail, keeping storage small (query). */
	public static final String CONVEX_COSTS = CONVEX + "/costs";
	/** Convex-specific safety: account keys and who keeps them, transaction hygiene, untrusted network content (no tools). */
	public static final String CONVEX_SECURITY = CONVEX + "/convex-security";
	/** Convergent Proof of Stake: beliefs, stake, finality, timing, tolerated attacks (no tools). */
	public static final String CONVEX_CPOS = CONVEX + "/cpos-consensus";
	/** CAD3: cells, value IDs, embedded versus branch, validity (no tools). */
	public static final String CONVEX_CAD3 = CONVEX + "/cad3-data";
	/** Protonet, testnets and local networks; which peer to talk to (query). */
	public static final String CONVEX_PROTONET = CONVEX + "/protonet";
	/** The lattice data model, shared with the harness (same resource as {@link #CONVEX_LATTICE}). */
	public static final String CONVEX_LATTICE_CHILD = CONVEX + "/convex-lattice";
	/** Repositories, CADs by number, docs, client libraries, vocabulary (no tools). */
	public static final String CONVEX_ECOSYSTEM = CONVEX + "/ecosystem";
	/** On demand: drafting and editing useful prose. */
	public static final String WRITING = SKILLSET + "/writing";
	/** On demand: turning goals and decisions into executable plans. */
	public static final String PLANNING = SKILLSET + "/planning";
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
	/** On demand: the platforms connected in Settings → Connections, and the skills for those Covia lacks. */
	public static final String PLATFORMS = SKILLSET + "/platforms";
	/** Child: Jira on the owner's own site, read from {@code w/connections/jira}. */
	public static final String PLATFORM_JIRA = PLATFORMS + "/jira";
	/** Child: Confluence on the owner's own site. */
	public static final String PLATFORM_CONFLUENCE = PLATFORMS + "/confluence";
	/** Child: Zendesk on the owner's own site. */
	public static final String PLATFORM_ZENDESK = PLATFORMS + "/zendesk";
	/** Child: the owner's Shopify shop. */
	public static final String PLATFORM_SHOPIFY = PLATFORMS + "/shopify";
	/** Child: Trello boards and cards. */
	public static final String PLATFORM_TRELLO = PLATFORMS + "/trello";
	/** Child: Datadog on its US1 site. */
	public static final String PLATFORM_DATADOG = PLATFORMS + "/datadog";
	/** Child: Cloudflare zones, DNS and Workers. */
	public static final String PLATFORM_CLOUDFLARE = PLATFORMS + "/cloudflare";
	/** Child: Vercel projects and deployments. */
	public static final String PLATFORM_VERCEL = PLATFORMS + "/vercel";
	/** On demand: the remote MCP servers the owner added, through {@link tau.connections.McpServersAdapter}'s operations. */
	public static final String MCP_SERVERS = SKILLSET + "/mcp-servers";
	/** Every shipped skill path, in install order (parents before children) — the single list others derive from. */
	public static final java.util.List<String> SHIPPED =
		java.util.List.of(INTRODUCTION, CONVERSATIONS, VOICE, SPEAKING, SKILLS, SKILL_AUTHORING,
			LATTICE, FILES, VAULT, DLFS,
			DIAGNOSTICS, SESSIONS, TAU_LOGS,
			HARNESS, ETCH, CONVEX_LATTICE,
			AUTOMATION, HITL, ADMINISTRATION, SECURITY, MCP_TOKENS, REMOTE_AGENTS, ENVOY,
			COLLABORATORS, COLLABORATOR_ANTIGRAVITY, COLLABORATOR_CLAUDE, COLLABORATOR_CODEX, COLLABORATOR_GROK, A2A, ROOMS,
			CONVEX, CONVEX_ACCOUNTS, CONVEX_LISP, CONVEX_SMART_CONTRACTS, CONVEX_TRUST, CONVEX_CNS,
			CONVEX_COSTS, CONVEX_SECURITY, CONVEX_CPOS, CONVEX_CAD3, CONVEX_PROTONET,
			CONVEX_LATTICE_CHILD, CONVEX_ECOSYSTEM,
			WRITING, PLANNING, RESEARCH, CODING, CODING_CLAUDE_CODE, CODING_GIT, CODING_SELF_IMPROVEMENT,
			MOLTBOOK, MOLTBOOK_SETUP,
			PLATFORMS, PLATFORM_JIRA, PLATFORM_CONFLUENCE, PLATFORM_ZENDESK, PLATFORM_SHOPIFY, PLATFORM_TRELLO,
			PLATFORM_DATADOG, PLATFORM_CLOUDFLARE, PLATFORM_VERCEL,
			MCP_SERVERS);

	@Override
	public String getName() {
		return "tauskills";
	}

	@Override
	public String getDescription() {
		return APP_NAME + "'s default skill library: everyday work and "
			+ "self-authoring skills under v/skills/tau.";
	}

	@Override
	protected void installAssets() {
		for (String path : SHIPPED) {
			String name = path.substring(path.lastIndexOf('/') + 1);
			String relative = path.substring("v/skills/".length());
			installSkill(relative, "/tau/skills/" + name + ".json");
		}
	}

	@Override
	public CompletableFuture<ACell> invokeFuture(RequestContext ctx, AMap<AString, ACell> meta, ACell input) {
		// A skill source has no operations.
		return CompletableFuture.failedFuture(
			new InvalidInputException("tauskills exposes no operations"));
	}
}
