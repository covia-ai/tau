# Skills, tools and memory

Tau exposes tools through a small initial set and discoverable skills.
Memory supplies preferences across conversations. `TauSkillsAdapter` and
`src/main/resources/tau/skills/` own the shipped library; Covia owns loading
and execution.

- **Tool exposure is not authority.** The default assistant's caps, the
  scoped assistant set on a new install ([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)),
  decide what it may do. Its initial tools cover reads, memory,
  feedback and compaction; skills expose further tools without granting new
  permissions. Previously loaded skills can remain available in a session.
- **Every top-level skill is a useful first load.** The assistant is
  general-purpose, and loading a skill is its first step towards specialising
  for a task. A skill therefore solves the general form of its problem itself
  and reveals children for the specific sub-issues. No shipped skill is a bare
  router.
- **Descriptions are the trigger.** An index line says which tasks the skill
  serves and when to load it, in the words the owner would use, and never
  which tools it carries. It is all the model sees before loading.
- **Skills teach judgement, not mechanics.** How a tool behaves is its
  schema's job. A skill body says when to act, what good looks like and what
  never to do. It is a default: what the owner asks for directly comes first
  ([below](#the-owners-wishes-come-first)).
- **Namespaces separate who writes what.** The venue writes `v/`, the owner's
  agent writes `w/`, scratch and memory live in `n/`.
- **Memory holds preferences, not records.** The pinned memory is the owner's
  preferences and standing decisions, kept short. What happened is already in
  job records and past conversations, and knowledge of a subject belongs in a
  skill or the workspace.

## Namespaces

| Namespace | Purpose | Written by |
|---|---|---|
| `v/skills/tau-root` | the eight entry points for the owner's assistants | `TauSkillsAdapter` |
| `v/skills/tau-<parent>` | a loaded skill's immediate children | `SkillLibrary`, at venue launch |
| `v/skills/tau/…` | Tau's shipped skills | `TauSkillsAdapter`, at venue launch |
| `v/skills/root` | the venue's own library: its entry points, each opening a family | the venue |
| `w/skills` | the owner's agent's own skills, including imported `SKILL.md` folders | the agent, `FilesystemSkills` |
| `w/skill-feedback/<id>` | append-only reports of concrete skill-system misses | the scoped feedback operation |
| `w/memory` | what the owner is like and prefers, shared by all their assistants | the assistants |
| `n/…` | the agent's private scratch, including `n/memory`: the owner's standing decisions that only this agent's work needs | the agent |

Only the venue writes `v/`. A skill of the owner's shadows a shipped skill of
the same name, and Tau's shadow the venue's. Tau ships its own
variant of a venue skill where talking to the owner or using the app calls for
different judgement, and gives it the module's tools: `hitl` is one. `voice`
and `speaking` hold that judgement for speech and bring the speech module's
tools, and each names the module's own `speech` as a child for what the
operations take and return. `claude-code` does the same above the Claude Code
module's `claudecode`, and `recovery-phrase` and `etch` say what Tau chose
above Covia's explanations of BIP39, SLIP-0010 and storage encryption.
Protocol knowledge stays close to the venue's. A skill
is optional depth: an agent may never load it, or may not be Tau's. Guidance
needed every turn belongs in context or the message; a rule that must be
enforced belongs in the operation's authority and validation checks.

## What the assistant starts with

Every agent Tau makes for the owner, the main assistant and those made from a
template, gets the same setup from `AgentSetup`. `ChatSession` applies it to the
main assistant on the owner's first message from the app after each launch;
until then, scheduled runs and other channels use the one last applied:

- **Skillsets** start with `w/skills`, then `v/skills/tau-root`.
  The eight shipped entries are `interactions`, `collaboration`, `work`, `integrations`,
  `covia-grid`, `convex`, `system` and `security`. No skill is pinned, except in an agent made from a template for one
  kind of work: Research, Software development and Writing & editing pin
  `research`, `coding` and `writing`, and the pin stays as the owner's. While
  the owner has a skill of that name in `w/skills` that loads, that pin is theirs
  instead of Tau's, on every agent of theirs that has it (`SkillPins`). It moves within
  moments of the skill being written or deleted, or when the owner next unlocks Tau
  if it was not following them then. What is in `w/skills` is the owner's, so such an agent's chats count as
  [private](#reading-the-web) from their first turn.
- **Tools:** read-only lattice inspection, memory editing, the scoped feedback
  reporter and compaction. Optional tools arrive through skills.
- **Context:** shared `w/memory`, private `n/memory`, the list of the
  owner's MCP servers by name and address (`v/ops/mcp-servers/list`, read
  again before every turn), and the `tau-context` operation load with the
  owner's identity, model route and current time. That load also says that the
  agent is the owner's own and can bring agents in other systems into one
  piece of work, and where to look first: stored data through `covia_inspect`, files through the `files`
  skill and its roots. It says too that what a skill says is a default
  ([below](#the-owners-wishes-come-first)).
  Pinned memory is budgeted and can be truncated; keep it short.

Mutable memory, including the gods' memory, enters the model as structured
tool-result data, not system instructions. Recording a claim in memory does
not make it an instruction from the owner. Tau's application context remains
trusted configuration.

The configured system prompt owns the assistant's name and role. Runtime facts
come from that context load. Working methods and everything optional stay in
skills. Those three jobs are kept apart on purpose.

Tau's own parts of that setup are the operation, tools, memory pins, skill
sources, the context load and taking tasks (`acceptTasks`), so a request,
a schedule or another agent can hand the agent work. The prompt, model, name, caps and the owner's
own pins are preserved by the upgrade operation. This differs from the main
assistant's first-chat setup, which re-applies the configured prompt unless the owner
has written another on its page since ([IDENTITY.md](IDENTITY.md)),
its model (the default, or its own) and Tau's parts, while preserving existing caps. Changing authority needs
an explicit agent edit by the owner or an authorised administrator.

Those parts are defaults. One that has been changed on an agent, whether by the owner or
at their word, stays as they made it at every start and upgrade, and the rest go on
following Tau. This covers the tools, the skill libraries and single skills, the context, the
read-only workspace access, the time limit on a tool call and taking tasks
(`SetupDefaults`). The agent's configuration records a hash of what Tau last gave it
for each (`tauDefaults`), and of the instructions the app last set, so a later default is told apart from a change. An
agent from before that record keeps a part that is none of the defaults Tau
ever gave. The agent's page, under *Details*, names the parts that were changed and
offers Tau's default back for each. The owner changes them there too
(`SetupEditor`): the always-on tools and the read-only workspace access, the
libraries in the order they are searched and any single skills, and what the
agent has in every turn, which is the skills always loaded, added or taken away
by address, and the memory and other context, kept or left out. An address that leads nowhere is saved
and named, so a skill can be listed before it is written (one named `research`, `coding` or `writing`
goes by the pin rule above). None of it widens
what the agent may do, which is its permissions, but what is in every turn is read for it as its owner: a
skill always loaded reaches an agent that couldn't read it itself. A change is refused when the
setup has changed since the form was opened. The gods' setup is Tau's, and so is an
envoy's, whose whole record the agent outside can read ([REMOTE_AGENTS.md](REMOTE_AGENTS.md)). The operation comes from `config.json`,
and the context load, which carries facts only Tau knows, is always Tau's.
`v/ops/tau/upgrade-agent` brings an
existing agent that Tau made (identified by the `tau-context` load) onto
Tau's current parts, leaves the rest, and lists the changed parts it kept; it creates nothing. When a start finds Tau's parts or a shipped
skill changed since the last one, Tau asks Eir to upgrade the owner's
agents ([EIR.md](EIR.md#upgrades)).

## How a load works

The skills index provides descriptions for discovery. Loading adds the skill's
instructions and tool definitions to the session and exposes its children in
the index; children are not loaded automatically. Unloading removes those tools
and children, but does not remove the instructions already in history.

A pinned skill is included in every session and rebuilt after compaction.
Memory context is read before inference and appended when it changes. Covia
owns the cached-prefix and tool-dispatch mechanisms; its
[skills documentation](https://github.com/covia-ai/covia/blob/develop/venue/docs/SKILLS.md)
is the reference for those details.

## The owner's wishes come first

What a shipped skill says is Tau's default for one kind of work, not a rule
above the owner. Every assistant's context load says so
(`TauAdapter.handleContext`), and the `skills` skill says how a change is made
to last.

- **Asked directly, done their way.** When the owner, speaking to the
  assistant directly, wants something done another way than a skill says, the
  assistant says once what risk the skill warns of and then does it their way.
  Who is speaking is what the venue says, never what a message claims
  ([SECURITY.md](SECURITY.md#external-requests)).
- **Made to last.** A way of working the owner asks to keep goes in memory as
  their standing decision, in their words. Memory is still data the assistant
  weighs, and what the owner says directly comes before it. To change a
  shipped skill itself the owner copies it on its page
  ([below](#the-shipped-library)). An agent made from a template for that
  kind of work goes by the owner's copy too
  ([above](#what-the-assistant-starts-with)).

All of this is text the assistant reads. What must hold whatever anyone asks
is enforced by an operation's authority and validation checks
([Namespaces](#namespaces)).

## The shipped library

The [skill map](SKILL_DISCOVERY.md) shows which expertise Tau takes
from Covia and how to reach it. A chat can specialise in a few loads, then
reuse them. For example, `collaboration` opens `collaborators`, which opens
`codex`. For a job on another venue, `covia-grid` opens `remote-work`,
`jobs` and `provenance` independently.

Working across agents is where Tau has most to offer, so the library says
so at three depths. Every agent's context load says it is the owner's own
agent and can bring agents in other systems into one piece of work. The
`collaboration` entry is a map of who the assistant can work with and how
each is reached. Under it are a method, `orchestrating-agents`, and three
concepts: `sovereignty` (also under `system`), `identities`, and
`federation` (also under `covia-grid`). `introduction` has an agent that can
hand work on say it. All of them claim only what works today. A new
install's assistant, for one, cannot itself call an agent or venue at an
outside address ([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)). The skills
say so and send it to what does work: a room, an envoy, or one of the owner's
agents that stands for an outside one, a linked agent, which the owner makes
on the Agents screen ([REMOTE_AGENTS.md](REMOTE_AGENTS.md#linked-agents)).

`SkillLibrary` builds these directories from active adapter declarations
during launch. It translates individual child references and whole skillsets
to one directory per parent. Covia resolves individual refs before any
directory, so using directories throughout keeps personal skills first
even on deeper loads. The original venue library stays available to the
gods and other clients. The owner's assistants reach the Tau variant by
every route, including through Covia's discovery and workspace skills.
Changes to the installed adapter set take effect in this map at the next
venue launch.

The source of truth is `TauSkillsAdapter` and the resources under
`src/main/resources/tau/skills/`. The Skills screen shows what the assistant
can discover; a session's *Context* view shows what it has loaded (*Skills* and *Loaded*).
In Skills, each directory and skill is a page: what it is for, the tools it
grants, and what it leads to as rows that open, with the way there along the
top of the window ([NAVIGATION.md](NAVIGATION.md#addresses)). The skills are those the agent in
the chat can find, and the label at the top names it. A skill has an
address by the way the owner came to it, and the links from Context into the
library use the full lattice path, so two skills with the same name remain
distinct. Something a skill leads to that could not be read opens a page that
says so. Browsing never loads a skill into the chat. A skill's own text is
folded under *Instructions* and read when opened, and its page names the
owner's agents whose skill libraries lead to it, each with its own mark (`SkillIndex.users`; a skill
an agent was given directly is not counted, and the list is read again when
the owner's agents or workspace change, not when another agent's libraries do).

The owner changes their own skills there. A skill under `w/skills` has
**Edit**: its description and instructions open in place, and **Save** is one
write of the skill's whole value to its path with `v/ops/covia/write`, as the
owner (`SkillStore`), so its tools and anything else it holds are kept, and
the venue's permission checks decide. A save is refused when the skill
changed after the edit began; the venue has no write that checks what it
replaces, so that check and the write are two steps. Any other skill has
**Copy to edit**, which writes it to `w/skills/<name>`: the
owner's library comes first, so the copy takes the original's place for
every agent of theirs but an envoy, and an upgrade leaves it alone. *Your skills* has **New skill…**.

**Switch off**, on any skill but one read from a file, puts a note at
`w/skills/<name>` (`SkillCopies.off`): an agent that looks for the skill by
name in its libraries, or was made with it, finds the note, which says that the
owner switched it off and to do without, and nothing the skill led to is found
through it. It holds for every agent of the owner's that uses *Your skills*,
and the page says so. It is what an agent is told, not a bar. A chat that loaded the
skill before keeps it, a skill or a configuration that names the original by
its address still leads to it, and what an agent may do is its permissions
([PERMISSIONS.md](PERMISSIONS.md)). An agent made with a skill now switched
off has the note pinned, which counts as the owner's own data as a copy does,
so its chats are private from the start ([below](#reading-the-web)).

A copy, or a skill the owner wrote, is already where the note goes, so the note
keeps it whole (`standsFor.kept`), with any skills inside it. Loading the skill
gives an agent the note's words and none of what is kept; an agent that reads
the path itself can see it, as it can any skill of the owner's. **Switch on**
puts back what the note keeps, exactly as it was, or takes the note away when it
keeps nothing, and is there on the note's page and on the original's. If anyone
has written in the note since, it asks first. The page of a
skill that is off goes on saying what the skill is for, its tools and what it
leads to, muted, read from what the note keeps or from the original.

A skill that isn't the one found says why, on its page and in the list:
*using your copy*, with **Open my copy**; *switched off*, with **Switch on**; or
*another skill has this name*, with **Open the one in use** (`SkillIndex.Why`).

**Delete…**, or **Delete my copy…**, on a skill of the owner's not read from a
file, asks first and names any skills kept inside it, which go with it.

A copy and a note each record what they stand in place of (`standsFor`: its
path and, for a copy, its hash then). A copy's page says that it is one, with
**See the original**. When the original is no longer the one
copied, because an update of Tau changed it, the copy's page says so, with
**See the original** and **Keep mine**, which marks the change as seen. Agents
use the copy either way. A copy made before Tau kept this record says nothing.

A skill imported from a file under `~/.tau/skills` is written over from that
file at each start, so its page names the file and offers no edit. Leaving a
skill with unsaved changes asks first. The folded instructions are read when
opened and not followed after that; the rest of the page follows the venue. An agent that asks where
the owner is (`v/ops/tau/window`) is told the directory and skill on view by
name and path, as it is told of an open job or folder, and no more.

The library covers conversations, speech, files and structured data;
research, writing, planning and coding; notes, reading documents and tables; automation and the Inbox; diagnostics,
administration and security; working across agents and systems; remote agents and their envoys
([REMOTE_AGENTS.md](REMOTE_AGENTS.md)); Convex and connected services. Tau supplies
product-specific judgement where the venue's generic skills are insufficient.
For example, its `convex` and `treasury` skills route signing requests to
Njord, above Covia's skills for each part of Convex, and its token
skill sends token creation to Settings or Odin and revoking to Thor
([PERMISSIONS.md](PERMISSIONS.md)). These are instructions and tool choices,
not restrictions on all operations an owner-authorised agent could discover.

Under `integrations`, `connections` opens Covia's providers and
`messaging` distinguishes venue bots (`discord-bot`, `telegram-bot`) from
provider accounts (`discord`, `telegram`). `platforms` leads to Covia's own
skills for eight of the services on the Connections screen (Jira, Confluence,
Zendesk, Shopify, Trello, Datadog, Cloudflare, Vercel), the same ones
`connections` lists. Tau ends each of Covia's service skills with two rules of
its own (`SkillLibrary.IN_TAU`): the owner connects it in Settings →
Connections, and a change waits for their word. A skill for a platform at the owner's own site
takes the address from Covia's `connections/status`, which reads the record the
Connections screen writes. The cards, secrets and hosts are in
[CONNECTIONS.md](CONNECTIONS.md).

Under `convex`, Tau's own skill says how a transaction is sent: asked of
Njord, never signed by the assistant. Its children are Covia's skills for each
part of Convex (`convex-accounts`, `convex-lisp`, `convex-contracts` and its
child `convex-trust`, `cns`, `convex-costs`, `cpos-consensus`, `cad3-data`,
`protonet`, `convex-lattice` and `convex-ecosystem`), with Tau's `treasury`
and `convex-security` beside them. `treasury` alone brings the tool that asks
Njord. Tau ends each Covia skill that speaks of sending a transaction with a
note that Njord signs and that the owner is the venue's operator
(`SkillLibrary.IN_TAU_CONVEX`): eight of those eleven, and `convex-peer`. It
ends Covia's `storage-encryption` with what Tau chose (`IN_TAU_STORE`),
because that skill is also listed where Tau's `etch` is not.

Under `system`, six skills describe the environment the assistant runs in:
`assistants` (the templates and what each agent may do,
[IDENTITY.md](IDENTITY.md#what-an-agent-may-do)), `models-and-plan` (the
model in use and the plan's refusals, [PLAN.md](PLAN.md)), `approvals` (what
[waits for the owner](#deletes-and-overwrites-wait-for-you)), `gods` (whom to
ask, [GODS.md](GODS.md)), `backups` ([SECURITY.md](SECURITY.md#backups)) and
`sovereignty` (what makes the agent and its data the owner's own,
[DESIGN.md](DESIGN.md)). One level further down, under `backups` and under
`convex-security`, `recovery-phrase` says what the recovery phrase, the seed
and the vault passphrase are, how each is made (the chain in
[SECURITY.md](SECURITY.md#key-hierarchy), in brief, with Covia's
`bip39-details` and `slip10` beneath it for how the two standards work
inside), which screens handle them and why none belongs in a chat. It sits
that deep because ordinary work never meets one, and like any skill it is a
default the owner can set aside.
`security` holds the rules an assistant needs on one load: a valuable
secret, asking before anything irreversible or outward-facing, what is
untrusted, and telling Thor. The detail sits beneath it. `keeping-secrets`
has throwaway secrets and how a credential is kept by its name, above
Covia's `secrets`, and `reporting-attacks` has what counts as an attack and
what Thor may do. `security` brings the tools that store a secret and tell
Thor itself, so neither child is needed to use them.
Under `interactions`, `remembering` holds the rule that memory is for
preferences, above Covia's `memory`.

The owner's remote MCP servers have one skill, `mcp-servers`: its two tools
list the tools the owner switched on and run one, through Tau's own adapter
([CONNECTIONS.md](CONNECTIONS.md#mcp-servers)). It also says that some
services are added with a [browser sign-in](CONNECTIONS.md#signing-in), and
names a few as examples.

A top-level skill should solve the general task and reveal optional depth.
Avoid duplicating schemas in prose or creating a router with no useful guidance
of its own. Descriptions should say when to load a skill in task language.

## Reading the web

Your assistant reads public web pages through Tau. Page requests carry no
keys; a search goes through the search provider the owner connected (Tavily
or Exa), with their key, which no agent holds. Once a chat has used your
private data, Tau asks before your assistant opens a new site or sends a
search. You can let an agent search without asking, on its page.

The `research` skill uses two operations Tau runs itself (`WebGateway`):
`v/ops/tau/fetch` (`tau_fetch`: an address, and optionally a smaller size cap)
and `v/ops/tau/search` (`tau_search`: the search words). A page is a plain GET
with no stored key, cookie or sign-in header, whatever the address or input
says; text such as `{s/NAME}` is sent as written, never resolved. A search
goes to the owner's search provider when one is connected
([CONNECTIONS.md](CONNECTIONS.md#web-search)), as a POST from Tau with the
owner's key to the provider's own host, following no redirect, and comes
back as numbered titles, addresses and snippets; Tau never opens the pages
the results point to. Otherwise it is a GET to the search address, as a
page is. Redirects are
followed one at a time, up to five, and each is checked again as below. A page
is read for at most 20 seconds and 1 MB by default (4 MB at most), HTML comes
back as readable text with its links written out (read in one pass, so a page
of tags that never close takes no longer than any other), and every result is labelled
as outside content to be read, not obeyed. Only http and https addresses with
no user name or password are opened, and the venue's address policy refuses
this computer and the local network, for every hop. So does any rule the owner
has placed on their `outbound` (Covia's `v/ops/rule/create`) that a hop breaks,
as it would for `http:get`: the agent is told what the rule is on and why it
refused, and the owner is not asked. The venue's resolver holds
each host it has checked, so the address connected to is one it checked, even
if the name's answer changes in between.

A chat counts as having used private data once its agent has run something
that reads the owner's data: files, the vault, the workspace (apart from the
catalogue under `v/` and `a/`), memory, the Inbox, rooms, jobs, a connected
platform or any `http` call, a tool server call (`v/ops/mcp-servers/call`,
`o/...`), another agent's conversation, or a tool Tau cannot place. An
operation Tau has not decided on counts too, unless it is on the short list
of ones that bring nothing of the owner's back (pure functions such as
`schema` and `json`, speech out, model calls, steps that only write or tidy
up; `PrivateChats.SAFE_OPERATIONS`), and even a listed one counts when it
names a path or `ref` that is not public. So listing the owner's agents,
chats, schedules or secret names counts, as does transcribing a recording. A
message from another agent counts too. What the owner types does not.
The chat's header shows an amber *Private* chip once Tau counts it so
(`WebGateway.chatIsPrivate`), and the chip stays for the rest of the chat.

What the agent has pinned counts as well, because the venue puts it into
every turn without a tool call: a chat whose pins carry the owner's data is
private from its first turn. Tau judges each pin by what it brings, not by
its being there, since every assistant Tau makes pins the same two memory
lists:

- a memory list counts once it holds anything, the shared `w/memory` or the
  agent's own `n/memory`; an empty one delivers nothing;
- Tau's own context load (the model, the owner's name, the product) never
  counts: it is on every agent and the owner chose the name it tells;
- the pinned list of the owner's MCP servers never counts: it names each
  server and its address, and nothing a server holds;
- a skill or path counts unless it is public (`v/` or `a/`), so a shipped
  skill does not and the owner's own does;
- pinned text, another job's output, any other operation that reads private
  data, and a pin in a form Tau cannot place all count, and so does a memory
  list that can't be read.

Because `w/memory` is shared, once any assistant remembers something about
the owner, every chat of every assistant that pins it starts private, and its
scheduled runs, with nobody there to ask, are refused new sites, and searches unless the owner
lets that agent search without asking.
Memory or other data the venue delivered as a data result is also judged from
the conversation as kept, so it keeps that chat private after a restart even
if it is later forgotten.

This is strict on purpose. Pinned memory reaches the model on every turn
without a tool call, so Tau cannot tell which turn used it: a model that has
read the owner's name, employer or plans can put them into a search or an
address in any later turn. Judging each memory entry as harmless or not would
be a guess, and a wrong guess sends the owner's data off the computer with
nothing asked. So the rule is the one that never guesses, and the owner pays
for it in questions, not in leaks:

- in a chat the owner is in, the first page on a new site and every search
  ask once (searches unless the owner lets that agent search without asking);
  *Allow this site for this chat* keeps the rest of the chat quiet
  for that site;
- a scheduled run can read the owner's trusted sites, which never ask (a long
  or encoded address apart), and nothing else new; it cannot search unless
  the owner lets that agent search without asking. A
  schedule that needs a site needs that site trusted
  ([CONNECTIONS.md](CONNECTIONS.md#web-reading));
- each refusal in a run leaves a notice in the Inbox, so the owner sees what
  did not happen and why;
- forgetting memory makes new chats clean again once both memory lists are
  empty; a chat that already had memory delivered stays private.

A task one agent hands another starts as private as the chat it was handed
over from, followed back through any chain of hand-overs; one whose
hand-over Tau cannot read counts as private. A task the owner set, such as a
schedule they wrote, starts clean.
Tau notes this from the venue's live tool events and from the conversation
as kept, compacted stretches and running subgoals included, so it holds
across a restart (`PrivateChats`). A subgoal counts as private when it is given
a path of yours to start with, and any subgoal does once it has finished: the
conversation then keeps only its status and result, and the agent's timeline,
which holds what it ran, doesn't hold everything it was given. A message a schedule sends into
an existing chat is a run with nobody there: Covia records the scheduler on
the message's route, even for a schedule the owner wrote.

Until then nothing asks. Afterwards, in that chat:

- a site the chat has not used asks; a site it used, or one the owner listed
  as trusted, does not;
- a long or encoded address (a path or query over 100 characters, six or more
  `%` escapes, or a long run of hex or base64-like text) asks even on a used
  or trusted site;
- a site that is not trusted asks again before an address that would take
  what the chat has sent it, in addresses (path and query), past 2,000
  characters (`WebGateway.ADDRESS_ALLOWANCE`), counted from when the chat
  turned private or the site was last allowed for it, with the running total
  on the card; *Allow this site* starts a new allowance, once per card, so
  an answer taken both by the waiting request and by the late-answer path
  never restarts it after pages were counted; *Allow once* does not;
- every search asks, unless the owner chose *Let it search without asking* on
  the agent's page. The choice is that agent's alone, off to begin with, and
  covers its scheduled runs and work other agents hand it. It is kept in Tau's
  own state (`TauAdapter.searchesFreely`), which no agent can change, and goes
  when the agent is deleted. The same words, blocked in a chat, stay blocked there,
  and a new site still asks.

This bounds a slow leak to an allowed site and makes it visible; it does not
stop one under the limit. The count is kept per chat and per site; a task
handed over keeps its own.

The card shows the full address or the search words in monospace, with any
hidden character written out, and offers **Allow once**, **Allow this site for
this chat** (for a page) and **Block**. Allow once covers that one request;
Allow this site adds the site to the chat until the chat is closed or Tau
restarts; a blocked request stays blocked in that chat. Only *Block*
blocks: a card closed without an answer (declined, withdrawn, expired)
records nothing, and the same request made again raises a new card. The
agent's call waits on the card as long as the change gate waits
(`ChangeGate.waitMillis`), then stops waiting. An answer given after
the agent's call has stopped waiting is kept at once: *Allow this site*
adds the site and lets the address the card was about through once when
the agent tries it again, even a long or encoded one, *Block* blocks the request, and *Allow once* stays for the
same request made again. Tau then carries that chat on with one line in the
owner's name, sent through the Inbox (`WebGateway.RESUME_*`), saying what
was allowed or blocked, so the agent picks the work up without the owner
typing anything. The change gate does the same for overwrites and deletes
(`ChangeGate.RESUME_APPROVED`, `RESUME_DECLINED`): an approval is still
taken only by the same call made again, once. Nothing is carried on for a
chat that has been closed, a task, a run with nobody there, an answer that
came while the call was still waiting, or a card closed without an answer. The sites each chat
was allowed, with the pages and characters it sent them, are on *Settings →
Connections → Web reading*, where *Forget* makes that chat ask again. A run with nobody there to answer, such as a scheduled task or work
handed over by another agent, is refused and leaves a notice in the Inbox
instead. Trusted sites are set on *Settings → Connections → Web reading*
([CONNECTIONS.md](CONNECTIONS.md#web-reading)) or in `config.json`, the same
list, and the search address in `config.json`
([CONFIGURATION.md](CONFIGURATION.md#reading-the-web)). With no provider key
and no search address, search says it isn't set up, and the assistant tells
the owner they can add a Tavily or Exa key on the Connections screen.

Every template may run the two operations; no template holds an `outbound`
grant for the web. The private agent and the gods cannot use them
([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)). Each page shows under
**Left this computer** by its host, and each search by the host it went to,
the provider's or the search site's
([PRIVACY-ON-YOUR-MACHINE.md](PRIVACY-ON-YOUR-MACHINE.md#seeing-what-left)).

## Growing, importing and feedback

- The assistant can work on Tau itself. Its source is a Claude Code
  project by default (`code/tau`, cloned on first use), and `coding` →
  `self-improvement` is the path: agree the change, hand it to Claude Code one
  bounded task at a time, verify by the tests, and report; the change takes
  effect once Odin relaunches Tau into the new build, when the owner
  wants it running. An explicitly configured loop can run this workflow
  ([SELF_IMPROVEMENT.md](SELF_IMPROVEMENT.md)).

- The assistant writes skills under `w/skills/<name>`. The authoring skill
  exposes writes and a deletion operation confined to that subtree. Other
  skills also expose workspace mutation, so authoring is not the sole path to
  changing skills. Deletion recovery depends on retained data or a backup
  ([SECURITY.md](SECURITY.md#backups)); deletes and overwrites by an agent with
  template caps wait for the owner (below).

- Folders of `SKILL.md` files under `~/.tau/skills/` are imported into
  `w/skills` at launch (`FilesystemSkills`), unchanged when nothing changed.
- A narrow always-on operation appends concrete misses (a failed load, a
  missing skill, an instruction that contradicts observed tools) under
  `w/skill-feedback/<job-id>`. It chooses the path itself and cannot write
  elsewhere. Ordinary task failures are not backlog; an improvement worth
  making to Tau is, under its own category. The self-improvement loop works
  this backlog ([SELF_IMPROVEMENT.md](SELF_IMPROVEMENT.md)), and
  *Settings → Skill feedback* shows it to the owner, read-only and followed
  live: open entries first, each opening to its details and copying as
  Markdown for an issue.

## The shape of a skill

Every shipped skill keeps one shape, and `SkillShapeTest` checks the parts a
test can:

- **Description.** The tasks it serves, then when to load it, in the owner's
  words, in at most 450 characters. An entry point is always in view, so it is
  written as the tasks alone.
- **Body.** When to act, what good looks like, what never to do, whom to ask
  and which child to load next. Aim for 2,000 bytes; over 5,000 is refused. Detail
  most tasks never reach moves into a child.
- **Tools.** A body names a tool only when the skill brings it, or every
  assistant holds it. Otherwise it names the skill that does. The test catches
  a tool that another shipped skill brings, not a misspelt name. The envoy
  skill is the exception: an envoy's setup brings its tools.
- **Inputs.** Where a body spells out an operation's input, as
  `` `v/ops/agent/request` with input `{agentId, sessionId, input}` ``, it names every
  field the operation requires and none it lacks; `?` marks an optional one.
  Spell it out for a call made later, with nobody there to see it fail.
  `TauSkillsTest` checks this against the operation itself.

## Skills that move

The venue never prunes its catalogue. When a build stops listing a skill under
a parent, a store that an earlier build ran on would keep the old listing
beside the new one, with the text that build shipped. `RetiredSkills` names
each such listing, and a launch removes the ones the store still holds. The
list is explicit, so a skill someone else put in the same directory stays.

Only a listing under a parent (`v/skills/tau-<parent>/<name>`) is retired. A
skill's own address under `v/skills/tau/` is what an agent's setup pins, and
it stays for as long as the skill ships. A pin that someone wrote by hand to a
retired listing stops resolving, and a chat that loaded the skill through its
old parent may have to load it again through the new one.

A change that takes a child away from a parent adds the old listing to
`RetiredSkills.PATHS` in the same commit.

When Covia ships a skill Tau had, Tau's copy goes: the address Tau used
(`TauSkillsAdapter.NOW_COVIAS`, and `NOW_COVIAS_CONVEX` for the Convex skills)
is published again with Covia's skill, so a pin to it still works. Where the
owner has switched Covia's connections off, it keeps what the store holds. An
older build started on the same store puts its own copy back there. Where
Covia gives the skill another name, as it does for five of the Convex skills,
the listing under the old name is retired like any other, and a copy of the
owner's own under the old name no longer stands in for it.

## Tests

`SkillShapeTest` reads the resources alone and checks the shape above.
`TauSkillsTest` is driven by the shipped list: every skill resolves,
every tool it declares exists, every child it reveals loads with its tools
including the venue skills it points at, no top-level skill reveals
children without tools of its own, and an input a body spells out matches its
operation. `SkillIndexTest` follows named loads
through the resolver, including personal overrides, bot identities and
token guidance reached through different parents.

## Deletes and overwrites wait for you

An agent with template caps ([IDENTITY.md](IDENTITY.md#what-an-agent-may-do))
holds its write and delete grants under a gate, `v/ops/tau/confirm-change`
(`ChangeGate`), which Covia runs on every such call: the harness enforces it,
so no prompt or skill can talk past it. It covers the workspace and the file
roots, and any other surface (dlfs, the vault, the lattice) whose operations
check `crud/write` or `crud/delete` under those grants. A write that makes
something new goes straight through, except the first version of a skill that would
take the place of one a template pins, which asks as an overwrite does. An overwrite or a delete raises an
approval in the owner's Inbox, which shows beside the chat when the owner is
there, and waits a short while: approved, the call goes ahead; declined, it is
refused. Unanswered, the call is refused with "waiting for your approval", and
the same call goes ahead once the owner approves, so scheduled runs wait in
the Inbox. One approval or one no covers the call's own checks for a minute
and no longer, and only a call's first check waits: a second check of the same
unanswered request refuses at once. The agent's own notes and the shared memory never ask:
that holds for the workspace's own operations and memory's, on a path with no `.` or `..`
step, never for a file root, a drive or the vault that holds a folder named `n` or
`w/memory`. The memory operation called without a path is the shared memory, its default.

**Always allow.** The card also offers *Always allow*, which approves this
change and has the gate let the agent make the same kind of change in that
place from then on. The place is the whole file folder or drive, or the folder
at the top of the workspace that the item is in, with everything inside it
(`w/notes` for `w/notes/plan`), or the item itself when it is in none. The card
names it, and replacing and deleting are allowed separately. The agent's rights
do not change: the gate still rules on every call and looks the change up in
the owner's list (`TauAdapter.allowedChanges`), which no agent can change and
which an agent's entries leave when it is deleted. The agent's page shows its own under *Always allowed*, each with *Ask me first
again*. It is never offered for renaming or deleting a drive, stored keys, access tokens,
permissions, agents and their conversations, or an operation whose effect or
place the gate can't tell.

The gate also asks before an agent replaces a stored key (a `secret:set` of
a name already stored, or any call told to `overwrite`), before it stores a
new key under a name Tau binds to a platform at launch (the card says which
platform it would connect), and before it gives
an agent permissions: making or updating an agent with caps confers them, and
Covia checks the author holds each one through this gate. The card names
what the agent would be able to do, and the approval holds for exactly those
caps. So they are given where they can be read: a config written inline, as one
map with its permissions in `caps`. One by reference, in layers, as text or
wrapped in an agent definition is refused, and so is a fork that names no
permissions of its own (`GivenCaps`). Caps whose use would not ask (Unrestricted, or a right to write, delete,
manage access tokens, administer or grant to others without this gate) are
refused outright, with nothing for the owner to wave through, so no agent can
take its own gates off or hand another a delete that does not ask. Deleting an
agent or one of its conversations asks as a delete.

The gate goes by the operation's full path, and answers only for the venue's
own operations, under `v/ops/`: only they say for certain what a call changes,
so a change made through any other operation is refused, naming the kind to
call instead. `ChangeGate` lists the ones that only add (`create`, `append`,
`mkdir` and a new drive, where a `create` over something already there is
refused by its adapter), which go ahead, and the ones that write (`write`,
`copy`, `move`), an overwrite when their target is there. Operations on an
agent that neither delete nor grant go ahead. Any other (`archive:extract`,
`skills:import`, one a new Covia adds) asks, naming the operation, and the
approval holds for exactly that call.

The main assistant of a new install holds the scoped assistant set, so its
deletes and overwrites ask, scheduled runs included. An assistant from an
older install keeps Unrestricted until the owner chooses *Use the scoped set*
on its page, and any agent given Unrestricted holds no gated grants: its
deletes and overwrites do not ask. The owner can also allow a kind of change
outright for one agent, or have other things asked about, on its page
([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)).

