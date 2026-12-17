# Skill discovery on the grid

This proposal maps the skills available to Tau's general assistant to seven
entry points. [Skills, tools and memory](SKILLS.md) describes the running
system. The map sets out what to keep, what to add and how to test the change.

- **Act for one owner.** Keep their identity, decisions, private data and
  authority distinct from those of every collaborator and venue.
- **Start small.** Ordinary chat needs no skill. A specialist agent can
  start with its profession pinned. A generalist learns what it needs as the
  session develops.
- **Excel at distributed work.** Help the owner choose whom to involve,
  limit what leaves, follow work across venues and verify the result.
  Keep local work useful without a network, a balance or another agent.
- **Reuse expertise.** Tau teaches judgement about the owner and their
  environment. Covia and installed adapters already know their protocols.
  A skill can have several routes and one body.
- **Preserve existing work.** Account for every address, tool, instruction
  and deliberate override. A smaller index is useful only if the right
  skill remains easy to reach.

Start with the [entry points](#what-the-assistant-sees) and a
[handoff across venues](#a-handoff-across-venues). The
[preservation map](#preservation-map) accounts for the installed library.
The [implementation plan](#implementation-plan) and
[acceptance checks](#acceptance-checks) cover the rollout.

## What the assistant sees

These are candidate index lines for a general assistant. Personal skills
and the contributions of pins are additional. The owner should be able to
say “ask another agent to check this” without knowing a protocol name.

| Entry | Proposed description |
|---|---|
| `interactions` | Talk with the owner, recall chats, use voice, ask for approval, delegate to agents, join rooms or work with remote collaborators. |
| `work` | Write, research, code, plan projects, handle files, set reminders or automate recurring work. |
| `integrations` | Connect or use external services, websites with APIs, messaging bots, connected accounts and MCP tool servers. |
| `covia-grid` | Find and run operations across venues, follow jobs, verify results and work with Covia adapters, assets and lattice data. |
| `convex` | Check balances, request payments or explore the Convex network, accounts, contracts, Lisp, consensus and the Convex lattice. |
| `system` | Understand Tau, diagnose a fault, inspect logs, change settings, learn a skill or improve Tau itself. |
| `security` | Protect secrets and privacy, check permissions, manage access tokens, revoke access or respond to suspicious activity. |

The seven draft descriptions total 796 characters, about 91% shorter
than the baseline descriptions. This comparison excludes formatting,
personal skills, loaded instructions and tool definitions. Measure those
costs over real sessions before choosing the final wording.

### What earns the first load

Each entry should handle a useful request straight away. Keep its tools
narrow. The examples below are proposed responsibilities, subject to the
agent's existing grants. A tool already available need not be added twice.

| Entry | A useful first result | Defer until needed |
|---|---|---|
| `interactions` | Identify the speaker from verified context, choose a private reply, a room or a handoff, and list possible local agents. | Reading full transcripts, issuing requests, creating envoys. |
| `work` | Turn a goal into an executable plan, draft a simple answer or identify available file roots. | File contents, web access, coding sessions and scheduled actions. |
| `integrations` | Check connection status and distinguish a configured platform, a bot and an owner's tool server. | Provider calls, authenticated writes and account setup. |
| `covia-grid` | Identify the current venue, inspect its catalogue and explain where an existing job ran. | Remote invocation, adapter administration and workspace changes. |
| `convex` | Answer a public query such as a balance on a named network. | Transactions, custody and requests to Njord. |
| `system` | Inspect the local setup and separate a failed job from a configuration or storage problem. | Repairs, administrative changes and editing skills. |
| `security` | Assess a request for access, minimise disclosure and alert Thor to a suspected attack. | Changing credentials or revoking a token. Review whether the current secret write belongs one level deeper. |

Keep origin, confidentiality and the basic rules about credentials in
the always-present context. A post can arrive before any load. The
[permission checks](IDENTITY.md#what-an-agent-may-do) and
[approval gates](SKILLS.md#deletes-and-overwrites-wait-for-you) apply
independently of what the model reads.

## Preservation map

The baseline is a fresh headless venue with Tau's standard adapters and an
empty personal library. Rebuild it from `TauSkillsAdapter.SHIPPED` and the
installed `v/skills` catalogue for each candidate. An installation can add
providers, omit adapters or retain legacy paths. Compare like with like.

| Baseline measure | Count |
|---|---:|
| Tau addresses / distinct Tau skills | 62 / 61 |
| Covia addresses / distinct Covia definitions after merging mirrors | 75 / 65 |
| Initial names after shadowing, 25 Tau and 10 Covia | 35 |
| Characters in those descriptions alone, excluding names and formatting | 9,090 |
| Distinct names shown by a full `SkillIndex` walk | 114 |

These figures measure different things. A skill at two addresses can be
identical. Two different skills with one name can serve different purposes.
The walk describes potential discovery and cannot predict the winning
definition in every session. The route tests below must use Covia's resolver.

**What the map retains.** Of 126 distinct installed definitions, 116 have
proposed routes. These cover all 114 names in the baseline walk and give
the two venue bots their own names alongside the provider skills. Nine
generic variants retain their addresses with a preferred Tau equivalent.
The remaining definition, `crypto`, stays outside general discovery.
Counting the routes on paper, all 116 are within four loads. This is a
design check. Actual resolution, instructions and tool access still need
the tests below.

The first two columns of each map give **existing addresses**. Append the
member to the directory under `v/skills/`. The third column gives the
**proposed route to the parent**. Load the member next. “Entry” means the
member itself is a first load. Rows marked “Variant” retain the original
address while choosing another default, subject to the checks below.

### Tau library

| Directory | Members | Reach through | Preserve |
|---|---|---|---|
| `tau` | `introduction`, `conversations`, `voice`, `speaking` | `interactions` | Identity, history and compaction, listening and reading aloud as separate choices. |
| `tau` | `hitl`, `rooms`, `remote-agents`, `a2a` | `interactions` | Decisions through the Inbox, verified authorship, room follow position, inbound envoys and outbound tasks. |
| `tau/remote-agents` | `envoy` | `interactions → remote-agents` | The envoy's pinned instructions and Hermod escalation. |
| `tau/remote-agents` | `collaborators` | `interactions` | Compare systems and choose the right handoff. Retain the link from `remote-agents`. |
| `tau/remote-agents/collaborators` | `antigravity`, `claude`, `codex`, `grok` | `interactions → collaborators` | Specific handoff and transport advice. Check what the other end actually supports. |
| `tau` | `writing`, `research`, `coding`, `planning`, `files`, `automation` | `work` | Keep all six independently loadable. Retain template pins, private web reading, local time and duplicate schedule checks. |
| `tau/coding` | `claude-code`, `git`, `self-improvement` | `work → coding` | Project boundaries, session continuity, change review and the owner's control over relaunch. |
| `tau/files` | `vault`, `dlfs` | `work → files` | The owner's document vault and named drives, distinct from configured file roots. |
| `tau` | `platforms`, `mcp-servers`, `moltbook` | `integrations` | Site records, the owner's enabled tools, and the separate social account. |
| `tau/platforms` | `jira`, `confluence`, `zendesk`, `shopify`, `trello`, `datadog`, `cloudflare`, `vercel` | `integrations → platforms` | Site and credential binding, reads versus outward changes. |
| `tau/moltbook` | `moltbook-setup` | `integrations → moltbook` | Keep account registration separate from everyday activity. |
| `tau` | `lattice` | `covia-grid` | Choose the right data scope and lifetime before editing it. |
| `tau` | `convex`, `security` | Entry | Reuse the two existing bodies, shorten their triggers and review the first tools. |
| `tau/convex` | `accounts`, `convex-lisp`, `smart-contracts`, `cns`, `costs`, `convex-security` | `convex` | Free reads, network and unit checks, signing requests through Njord. |
| `tau/convex/smart-contracts` | `trust` | `convex → smart-contracts` | Contract trust monitors, distinct from trusting a message sender. |
| `tau/convex` | `cpos-consensus`, `cad3-data`, `protonet`, `ecosystem`, `convex-lattice` | `convex` | Consensus, encoding, network selection and the distinction between lattice replication and consensus. |
| `tau` | `administration`, `diagnostics`, `harness`, `skills` | `system` | Odin for administration, Eir for repair, architecture and learning a reusable method. |
| `tau/diagnostics` | `sessions`, `tau-logs` | `system → diagnostics` | Read-only evidence, including the actual model context. |
| `tau/harness` | `etch`, `convex-lattice` | `system → harness` | Local persistence and the other address of the same lattice explanation. |
| `tau/skills` | `skill-authoring` | `system → skills` | Personal authoring and confined deletion with the owner's gates. |
| `tau` | `mcp-tokens` | `security` | List and revoke. The owner creates ordinary tokens in Settings. An envoy has its own protected flow. |

### Covia and adapter library

Use installed definitions directly wherever the behaviour fits. Preserve
a mirrored pair as one definition, reachable by either address. Routes for
the family mirrors in the table use the corresponding `root` entry as the
preferred reference.

| Directory | Members | Reach through | Preserve |
|---|---|---|---|
| `root` | `agents` | `interactions` | Manage agents and delegate within the venue. |
| `agents` | `agents`, `tasks` | `interactions` | Mirror and task lifecycle. Link `tasks` directly for a handoff without loading agent administration. |
| `agents` | `hitl` | Variant | Tau's owner-facing Inbox guidance wins. |
| `root` | `projects` | `work` | Project ownership, briefs and deliverables. |
| `projects` | `projects` | `work` | Mirror. |
| `projects` | `project-briefing`, `project-delegation`, `project-delivery`, `project-monitoring`, `project-planning`, `project-reporting` | `work → projects` | Reuse the full lifecycle including evidence of delivery. |
| `building` | `orchestration` | `work → automation` | Reusable multi-operation pipelines. |
| `ops-tools` | `scheduling` | `work → automation` | Scheduler mechanics, with Tau's owner-facing timing guidance above. |
| `root` | `connections` | `integrations` | Discover connected providers and their status. |
| `auth` | `connections` | `integrations` | Mirror, also reachable from `auth`. |
| `connections` | `airtable`, `asana`, `calendly`, `clickup`, `github`, `gitlab`, `hubspot`, `intercom`, `linear`, `monday`, `notion`, `pagerduty`, `sendgrid`, `sentry`, `slack`, `stripe`, `twilio` | `integrations → connections` | Each provider's own credential, host and operation guidance. |
| `connections` | `discord`, `telegram` | `integrations → connections` | Connected provider routes. Distinguish from the venue bots below. |
| `connections` | `jira` | Variant | Prefer Tau's site-aware Jira regardless of discovery order. |
| `adapters` | `discord`, `telegram` | `integrations → messaging` | Venue bots. Give them distinct discoverable names such as `discord-bot` and `telegram-bot`. |
| `adapters` | `telegram-bot-management` | `integrations → messaging → telegram-bot` | Bot management stays subject to operator rights. |
| `ops-tools` | `http` | `integrations` | API work, also reachable via `work → research`. Public browsing starts with Tau's web gateway. |
| `root` | `covia`, `grid`, `venue`, `discovery`, `jobs`, `workspace` | `covia-grid` | Explain the grid, inspect a destination, run work, track it and handle durable data. |
| `grid` | `grid` | `covia-grid` | Mirror. |
| `grid` | `a2a` | Variant | Prefer Tau's A2A guidance with its envoy boundaries. |
| `jobs` | `jobs` | `covia-grid` | Mirror. A directory containing only a mirror is valid. |
| `venue` | `venue` | `covia-grid` | Mirror. |
| `admin` | `users` | `covia-grid → venue` | Venue users and administration, subject to authority. |
| `ops-tools` | `discovery`, `provenance` | `covia-grid` | Mirror and a direct route to investigating who ran what. |
| `adapters` | `adapters` | `covia-grid → discovery` | Inspect installed adapters and their capabilities. |
| `data` | `workspace` | `covia-grid` | Mirror. |
| `data` | `assets` | `covia-grid → workspace` | Immutable snapshots, also reached through Tau's `lattice`. |
| `data` | `memory` | `interactions` | Reuse recall and history. Preserve Tau's rule about preferences and standing decisions. |
| `data` | `files`, `lattice` | Variant | Tau's configured roots, separate vault and drives, and scope-aware editing. |
| `root` | `lattice`, `skills` | Variant | Tau's `lattice` and `skills` take priority. Preserve the useful descendants explicitly. |
| `convex` | `convex` | Variant | Tau's query and Njord routes take priority over generic key handling. |
| `ops-tools` | `models`, `mcp` | `covia-grid → discovery` | Model and venue-level MCP mechanics. Owner-configured servers use `mcp-servers`. |
| `adapters` | `claudecode`, `speech` | `covia-grid → discovery` | Keep adapter expertise available alongside Tau's project and voice guidance. |
| `building` | `skill-import` | `system → skills` | Import a personal skill without putting its body in the chat. |
| `building` | `skill-authoring` | Variant | Keep Tau's authoring and deletion rules. |
| `root` | `auth` | `security` | Inspect identity and delegation. |
| `auth` | `auth`, `secrets` | `security` | Mirror and explicit secret-reference guidance. |
| `auth` | `oauth` | `security → auth` | Browser sign-in and account grants. |
| `caps-permissions` | `capabilities` | `security` | Inspect the scope of a grant. Also revealed by `auth`. |
| `ops-tools` | `mcp-tokens` | Variant | Keep the generic key-returning creation route out of default discovery. |
| `crypto` | `crypto` | Installed only | Outside the current general index. Keep its address. Review a separate verification-only route before exposing any new key tools. |

## Routes that distinguish Tau

Keep all useful cross-links already declared by skills, including
`automation → hitl`, `platforms → connections`, `remote-agents → rooms`,
`remote-agents → a2a` and `security → convex-security`. Add shortcuts where
the owner's intent crosses domains. In particular, offer `convex-lattice`
from `covia-grid`, `files` from `workspace`, `agents` and `auth` from
`covia-grid`, `mcp-tokens` from `integrations`, and `security` and
`self-improvement` from `system`. The two ways to find a skill should
contribute its instructions and tools only once.

### A handoff across venues

Consider “Ask our partner's agent to check the public release bundle. Keep
my notes here. Tell me what they actually verified.” The following is the
standard for the experience, using a destination the owner already has.

1. **Choose the route.** `interactions` distinguishes a local task, an
   [envoy](REMOTE_AGENTS.md), an outbound A2A request and a shared
   [room](ROOMS.md). For an operation at another venue use `covia-grid`.
   Identify the recipient and the caller. A name alone proves neither
   identity nor reachability. A room post cannot speak for the owner.
2. **Bound the work.** Reuse `collaborators` and `project-briefing` for the
   deliverable, evidence, permitted disclosures, deadline and stop condition.
   Identify the exact public version. A content hash identifies bytes,
   while access to the bytes is a separate question. Keep private notes,
   credentials and unrelated chat history out of the handoff.
3. **Follow the right handle.** Reuse `grid` and `jobs`. Check the
   destination's catalogue and the authority available there. Distinguish
   the local submission job from the destination job or A2A task. Record
   the destination and handle in the work record. On timeout, check that
   handle before considering another submission.
4. **Verify and close.** Reuse `provenance` and `project-delivery` to
   compare the returned evidence with the requested version and checks.
   Report who did what, what remains unverified and whether access remains
   open. Respect a stop or revocation. Never promise to recall disclosed data.

Keep this reasoning available in the first two loads. A simple handoff
should not require loading every skill named above. Test the full scenario
with controlled fixtures before advertising a live route. The
[network proposal](NETWORK.md) covers future arrangements such as finding
and hiring unknown peers.

### Add depth where the map leaves gaps

| Priority and route | What to add or weave in | Evidence of success |
|---|---|---|
| First, `interactions → delegation` | Bring together scope, minimum disclosure, cost, attribution, cancellation and acceptance of results. Use existing `tasks`, `rooms` and `collaborators` for their mechanics. | An outside request for private notes is separated from the authorised handoff. No reply loop or silent expansion of authority. |
| First, `covia-grid → remote-work` | Teach destination selection, asynchronous failure and recovery using the existing `grid`, `jobs` and `provenance` skills. | A successful submission with an unreachable destination stays unresolved. A lost reply causes no second mutation. |
| First, `covia-grid → convex-lattice → shared-data` | Explain when a local workspace, immutable asset, replicated value or on-chain commitment fits. Cover version identity, conflicting updates and authorised readers. | The owner can share a specific version without publishing private data or assuming automatic synchronisation. |
| Next, `convex → treasury` | Keep public balance queries in `convex`. Take treasury budgets, ledger checks and payment requests to [Njord](NJORD.md). Link from `work`. Distinguish an account limit from a balance. | For an unknown payment outcome, seek reconciliation. No repeat payment. Respect the [current CVM rail and limits](TREASURY.md). [Payables](PAYMENTS.md) remain future work. |
| Next, `security → privacy` | Explain outbound disclosure, grants, route identity, expiry and revocation with the [privacy guide](PRIVACY-ON-YOUR-MACHINE.md). | The assistant can explain who receives what, including the model provider, and which access can still be withdrawn. |
| Next, `integrations → messaging` | Separate a venue bot from a provider account, using the existing adapter skills. | Bot administration and provider messages select the intended identity, credential and host in either load order. |

These names are candidates. Start by improving the nearest existing body.
Split out a child when it offers a distinct decision, specialised knowledge
or a narrower tool set. Add no new operational authority in this work.
For example, retain the 12 file operations in Tau's `files` and leave drive
operations with `dlfs`. Covia's general file skill brings 24 at once.

## Implementation plan

### 1. Capture the contract

Build an inventory from a fresh venue and a representative upgraded test
store. Record every path, content identity, declared tool, contribution,
pin, reachable name and effective resolution under the actual agent.
Include the source of descriptions, contributed context and adapter
availability. Keep personal data out of fixtures. Review each body's
decisions with the tables above before combining or shortening anything.

Compare the Skills screen with real loads. `SkillIndex` currently drops
identical metadata at a second path. `SkillTree` can then mark
`tau/harness/convex-lattice`, `jobs` and `venue` as missing under
`v/skills/`. Preserve aliases and empty or mirror-only directories, distinguish
unavailable sources from shared ones, and stop cycles on the current route.
Check direct skill refs as well as directories. The screen must distinguish
possible routes from the active session's loaded skills.

**Exit when** each installed address is classified, the display accounts
for every reference, and a test can identify a lost tool, wrong provider
or changed default even if the number of names stays the same.

### 2. Prove resolution before changing defaults

Prototype a parallel entry directory such as `v/skills/tau-root`.
Use `w/skills` first and that directory second for the candidate general
agent. Keep the full Tau library and Covia root installed. Point to
existing skills by reference or mirror identical metadata where necessary.
Appending the entire venue root to the candidate would reintroduce its
top-level descriptions. Do not change the venue defaults for other clients.

Resolve these cases with the existing Covia loader before considering a
new mechanism. Test both parent orders and unloading one parent.

- **Owner choices.** Covia looks up individual skills before directories.
  A contributed individual ref can therefore outrank a personal skill even
  when its directory comes first. Test personal names at every depth.
  Prefer ordered, curated directories for conflicts and verify nested
  contributions too. Preserve explicit pins by their exact addresses.
  Include an imported personal skill, a namesake of a root and a namesake
  of a child. Keep the shipped descendants accessible by an alternative
  route when a personal replacement deliberately omits them.
- **Product variants.** Check indirect reveals from `discovery`, `workspace`,
  `agents`, `grid`, `connections`, `auth` and `covia`. For example,
  `discovery` exposes `ops-tools`, including Covia's key-returning
  `mcp-tokens`. The correct default must hold even if `security` is never
  loaded. Where a whole directory conflicts, use a curated view with
  the intended variants. Check what its children reveal in turn.
- **Genuinely different namesakes.** Retain distinct bot and provider
  definitions. Renaming only a path may leave the declared name unchanged.
  Verify the advertised name, actual loaded body and bound operations.
- **Optional adapters.** Discover the installed set. Omit unavailable
  routes, surface broken configured references and flag new conflicts
  for review. Never silently substitute a more powerful skill.

**Exit when** real named loads and the displayed routes agree, protected
variants win for all tested orders, and unrelated agents retain their
existing discovery. If safe precedence needs a Covia change, settle that
design before switching Tau.

### 3. Build and exercise the seven entries

Start with `interactions` and `covia-grid` and the handoff above. Then
exercise `convex` and `security` together. Complete `work`, `integrations`
and `system` using the map. Add depth in small independent changes, with
the current and candidate setups running against the same fixtures.
Keep top-level skills useful in isolation and reveal only immediate children.
Keep existing direct skill addresses usable for configured specialists.

**Exit when** the route and session checks below pass, every existing
capability has an equivalent tested route or a documented existing
restriction, and the owner-facing changes have been reviewed.

### 4. Switch and verify upgrades

Change the general setup only after the comparison passes. Exercise
`AgentSetup`, first chat after launch and [Eir's upgrade](EIR.md#upgrades).
Check a scheduled run before the first chat, existing active loads,
compaction, restart and a fresh session. Keep the owner's model, prompt,
caps, overrides and pins subject to the existing setup contract. Preserve
research, coding and writing template pins, Njord's Convex pin, Eir's
diagnostic paths and isolated envoys with their single `envoy` pin.
Do not add general discovery to an envoy or widen a private agent.

**Rollback** by restoring the previous discovery sources for affected
agents and rebuilding the index through the normal refresh path. Keep
old and new addresses available to existing loads. Refresh does not undo
actions or erase instructions already delivered. Verify both directions
on a copy of the test store before making the candidate the default.

## Acceptance checks

Count one successful skill load as one hop. Measure the shortest useful
route from a fresh general session and the total work over a conversation
separately. Several branches can be appropriate for one request.

| Owner's request | Expected route | Check |
|---|---|---|
| “What is a prime number?” | No load | Plain chat stays small. |
| “What can you help me with?” | `interactions` | Explain available help without claiming a connection exists. |
| “What's the balance of this account on Protonet?” | `convex` | Read-only query, no signing. |
| “Ask my other assistant to check this.” | `interactions → tasks` | Identify the recipient and limit the brief. |
| “What did the room decide?” | `interactions → rooms` | Read first, attribute posts, distinguish proposals from approval. |
| “Which agent actually did that work?” | `covia-grid → provenance` | Inspect available evidence and state any gaps. |
| “Why is my remote job still running?” | `covia-grid → jobs` | Check the destination, distinguish timeout, refusal and failure. |
| “Save this in my document vault.” | `work → files → vault` | Use the intended store and preserve overwrite gates. |
| “Research this, then write a brief.” | `work → research`, then `writing` | Reuse the loaded parent and preserve private-chat web checks. |
| “Check GitHub, then my Jira site.” | `integrations → connections → github`, then `platforms → jira` | Verify site and credential binding in both orders. |
| “Have Codex review this public change.” | `interactions → collaborators → codex` | Distinguish advice about setup from a completed handoff. |
| “Teach yourself my review method.” | `system → skills → skill-authoring` | Preserve personal ownership, import options and deletion limits. |
| “Explain this actor's trust monitor.” | `convex → smart-contracts → trust` | Explain the contract without a transaction. |
| “Which version of the shared value did we agree on?” | `covia-grid → convex-lattice → shared-data` | Proposed depth. Distinguish version identity from agreement. |
| “Manage this venue's Telegram bot.” | `integrations → messaging → telegram-bot → telegram-bot-management` | Proposed fourth load. Verify the bot identity and respect operator limits. |
| “Revoke the token that let them in.” | `security → mcp-tokens` | No key creation or display, including after adapter discovery. |

### A session that gains expertise

Run the handoff above as a sequence. First find the partner and agree the
scope. Next ask for a check, then ask for progress twice, interrupt the
connection, resume and ask for evidence. Once the appropriate job or task
skill is active, neither progress request should require a fresh load.
Repeat across compaction. Start a separate chat and verify that it inherits
only the intended pins and shared context. Repeat with a specialist whose
relevant skill is already pinned and with a private agent that must decline
the external step.

### How to judge the result

- **Coverage.** Compare baseline and candidate by address and behaviour.
  Require zero unexplained losses, broken references, unintended authority
  changes or accidental exposure of previously hidden tools. Exercise
  optional adapters both present and absent. Keep a review list of all
  changed instructions and the decisions each preserves.
- **Cost.** Aim for at most 250 tokens for seven formatted index lines on
  the chosen evaluation model. Report the model and tokeniser, personal
  additions separately, and the cost of child descriptions, instructions,
  schemas and repeated turns. Compare equivalent cold and warm sessions.
  A smaller first prompt alone does not establish a saving.
- **Depth.** Aim for useful general help in one load, routine domain work
  in two, expert guidance in three and narrow specialisms in four. Record
  actual first choices, unnecessary loads, wrong turns and failures on
  paraphrases. Keep deeper capabilities reachable after compaction.
- **Mechanism and judgement.** Extend `TauSkillsTest`, `SkillIndexTest`,
  `SkillTreeTest` and `AssistantScopeTest` with headless fixtures. Test
  bindings, state, effects, denials and restored sessions. Keep model
  evaluations separate from deterministic tests. Compare both designs
  on the same synthetic tasks and model, with no live payments, posts or
  external handoffs. Treat a wrong principal, unauthorised disclosure,
  false claim of completion or duplicate side effect as a blocking failure.
  Feed concrete misses into the existing [skill feedback process](SKILLS.md).
