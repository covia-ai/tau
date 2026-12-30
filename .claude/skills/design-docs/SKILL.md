---
name: design-docs
description: Tau's design documents under docs/, which one answers what, and the rules for writing or changing one. Use when reading, editing or adding documentation in this repository, or when a code change makes a doc wrong.
---

# Tau design docs

The `docs/` folder explains *why* things are the way they are, for a person or
an agent orienting before they work. `AGENTS.md` at the root is the short
guide and points here.

## Which doc answers what

| Read | For |
|---|---|
| `docs/QUICKSTART.md` | public, for new users: install, first launch, a model, a first chat, a helper agent, approvals, what was done, backing up |
| `docs/DESIGN.md` | product principles: a self-sovereign personal agent, no jargon, machinery hidden not removed |
| `docs/ARCHITECTURE.md` | the one-process shape, Tau's own adapters, the reads-versus-actions rule, runtime boundaries and key decisions, packaging |
| `docs/SKILLS.md` | how the assistant gets abilities: namespaces, what it starts with, how a load works, the shape of the shipped library, growing and feedback |
| `docs/SKILL_DISCOVERY.md` | the eight entry points, Tau and Covia skill map, and checks for discovery and collaboration |
| `docs/IDENTITY.md` | venue, user and agent principals; one root identity; switching user; known limits |
| `docs/PERMISSIONS.md` | privileged operations of Tau's: the grant and the owner's setting each needs, who holds what to begin with, creating and revoking access tokens, answering approval requests and why none approves its own, adding one |
| `docs/GODS.md` | the gods as a whole: venue-owned agents with specialist authority, when a job deserves one, the team, and what every god shares (bridges, overseer, a user of its own, asking the owner, deliberate stops) |
| `docs/ODIN.md` | Odin, a sub-article of GODS.md: why an administrator, what he may do, how he judges, checking the other gods |
| `docs/THOR.md` | Thor, a sub-article of GODS.md: why a guardian, responding to reported threats, what he may and may never change, known limits |
| `docs/NJORD.md` | Njord, a sub-article of GODS.md: why a treasurer, custody of the keys, how he judges a payment, known limits |
| `docs/EIR.md` | Eir, a sub-article of GODS.md: why a healer, what reaches her, what she repairs and what she asks first, upgrades, known limits |
| `docs/HERMOD.md` | Hermod, a sub-article of GODS.md: why a messenger, what reaches him, answering an envoy, what he can change through the envoy operations, known limits |
| `docs/TREASURY.md` | the treasury Njord spends through: rails, currencies and accounts, spend limits, budgets, paying, grants and operations, what is not built yet |
| `docs/PRIVACY-ON-YOUR-MACHINE.md` | public: what stays on the computer, what leaves and when, private agents, the Record's "Left this computer" filter, limits |
| `docs/SECURITY.md` | the recovery invariant, key hierarchy, algorithms, file roles, recovery procedure, network exposure, limitations |
| `docs/ONBOARDING.md` | first run, unlock, recovery from the phrase, settings afterwards |
| `docs/RELEASE.md` | releasing: what runs on `develop`, `qa` and a tag, the steps from a develop commit to a published release, the checks on a tag |
| `docs/QA.md` | checking a beta or a release candidate by hand: what the automated checks cover, what stops a release, the checks on every system and each system's own, upgrades, the soak |
| `docs/LAUNCH.md` | startup order, taking over a running instance, restart and relaunch, tray, exit |
| `docs/CONFIGURATION.md` | the reference: files under `~/.tau/`, `config.json`, API keys, the data store, files and drives, and what each settings page keeps |
| `docs/TOOL_ACCESS.md` | outside tools reaching the venue: connecting one, what a named token can do, managing tokens, logins, and setting up each client |
| `docs/INTEGRATIONS.md` | Discord, Telegram, Moltbook, and coding jobs handed to Claude Code: setting each up, where its keys are, what it can do |
| `docs/VOICE.md` | voice typing and reading replies aloud: the engines, what is downloaded, what leaves the computer |
| `docs/PLAN.md` | the Tau plan bought from Covia: signing up, the sign-in tokens Tau writes, included models, what each refusal shows |
| `docs/CONNECTIONS.md` | Settings → Connections: connecting a platform, the grants bound to its address, testing, every platform's secret and scopes, adding a platform, web search, signing in, MCP servers, the Web reading tab |
| `docs/WATCHER.md` | how views follow the lattice: watching a component, observing off screen, the shared pass, lifetime, absent values |
| `docs/NAVIGATION.md` | moving between screens: one history, Back and breadcrumbs, the address every place has, what counts as a step |
| `docs/JOBS.md` | the Jobs page: Covia's `Jobs` and `JobRecord` as its model, time ranges by seek, rows built only on screen, actions, known limits |
| `docs/INBOX.md` | the Inbox: where requests and notices come from, observing whatever is on screen, one projection for cards, badge, tray mark and alerts, answering |
| `docs/ROOMS.md` | collaboration rooms: posts and reading, waiting, rights and public rooms, the owner as moderator, telling the owner, letting an outside agent in |
| `docs/CHARACTER.md` | the τ character: its art named at run time and the glyph without it, beats and poses, sizes and motion, where it shows and never shows |
| `docs/REMOTE_AGENTS.md` | remote agents and their envoys: making one as the assistant, Tau's record of it, what an envoy and its token reach, renewing and ending, reaching the venue over Tailscale, linked agents the venue reaches over A2A, known limits |
| `docs/P2P_TRIAL.md` | two-Home P2P trial, test results, local snapshots and the identity question |
| `docs/APP_STATE.md` | Tau's own state in its adapters' venue state: state ownership, what stays in files, the rules for reading and writing it |
| `docs/SELF_IMPROVEMENT.md` | the daily self-improvement loop: who does what, a run, what needs the owner, where things are; the procedure is the `improvement-loop` skill |
| `docs/NOTIFICATIONS.md` | telling the owner: notices that only inform and requests that wait for an answer, how each ends, when and how loudly the owner is told, what belongs in Covia, what is still to come |

Designs that are not built yet are in `docs/proposals/`:

| Read | For |
|---|---|
| `docs/proposals/PAYMENTS.md` | how a payment will settle a payable the treasury recorded first, so it is paid at most once |
| `docs/proposals/NETWORK.md` | target state once venues meet venues |
| `docs/proposals/SHARED_ROOMS.md` | Convex Social rooms through Covia, local access, following late posts and sharing between Homes |
| `docs/proposals/PEERS.md` | the Peers map: peer data versus map settings, where nodes come from, the steps from preview to live nodes |
| `docs/proposals/TRUST.md` | proposed trust standings for external message routes: standings, who raises and lowers them, Thor and suspicion, the requirements on the venue, skills and protocols |
| `docs/proposals/ADVANCED_MEMORY.md` | proposals for tiered, provenance-gated memory with consolidation, recall and intents |
| `docs/proposals/LATTICE_VIEWS.md` | every screen as a thin view over the lattice component it shows: the rule, which screens follow it today, and the order the rest would move in, the Agents table first |

Covia's own design lives in `../covia/venue/docs/` (skills, agent context,
adapters, UCAN) and is not repeated here.

## Rules for a design doc

- **Overview first.** One or two sentences saying what the doc covers, then
  four to six key bullets a reader can stop after. Sections follow.
- **Orientation, not implementation.** Name the class or file a reader must
  go to, and no more. No per-file source maps, no method-by-method walkthroughs,
  no schemas or call shapes that the code and tests already state. If a fact
  will drift the next time the code moves, leave it to the code.
- **No history.** Not "previously", "no longer", "migrated from", issue
  numbers for things already done, or design intent that the code has since
  overtaken. An open limit may cite its issue once, in a "known limits" list.
- **One home per fact.** Say a thing in the doc that owns it and link from the
  others: files and their protection are CONFIGURATION's and SECURITY's, the
  key hierarchy is SECURITY's, principals are IDENTITY's, the skill library's
  shape is SKILLS's.
- **Unbuilt designs are proposals.** They live in `docs/proposals/` and say what
  is built today. When one is built, its facts move to the doc that owns them
  and what is left stays a proposal or goes.
- **British English, plain prose.** The words a person would use; Covia's
  names for venue concepts; no marketing.

## When code changes

A change that moves a decision or a name has a doc to keep true:

- a new or renamed skill, or a change to what one carries → `SKILLS.md`
- a new connection platform, or a change to how connections are stored, bound or tested → `CONNECTIONS.md`
- an outside tool's access, or setting up a client → `TOOL_ACCESS.md`; Discord,
  Telegram, Moltbook or Claude Code jobs → `INTEGRATIONS.md`; speech → `VOICE.md`;
  the Tau plan → `PLAN.md`
- a new screen or configuration key → `CONFIGURATION.md`, and
  `ARCHITECTURE.md` if runtime boundaries or entry points changed
- how you move between screens, or a new screen, tab or page → `NAVIGATION.md`
- how a view follows the lattice → `WATCHER.md`; the Jobs page → `JOBS.md`;
  the Inbox → `INBOX.md`
- a screen, button or step the quickstart names → `QUICKSTART.md`
- anything about keys, files or recovery → `SECURITY.md`, and `ONBOARDING.md`
  if the person's flow changed
- a privileged operation, or who may use one → `PERMISSIONS.md`
- anything about principals or switching user → `IDENTITY.md`
- a step that sends something off the computer, the private template, or the Record's
  "Left this computer" filter → `PRIVACY-ON-YOUR-MACHINE.md`
- a god's powers or judgement → that god's own doc (`ODIN.md`, `THOR.md`,
  `NJORD.md`, `EIR.md`, `HERMOD.md`); what every god shares, or a new god → `GODS.md`, and a new
  god gets a doc of its own with its motivation
- a new adapter of Tau's → the adapters table in `ARCHITECTURE.md`
- a new doc → add it to the table above and to the map in `AGENTS.md`
- a change that matters to the people who use Tau → **Unreleased** in
  `CHANGELOG.md`, a short summary (its rule is in `AGENTS.md`)

Fix the doc in the same commit as the code, and run `scripts/check-docs.sh`. Before committing a doc change,
read the top of the doc as a stranger: overview, bullets, then sections; no
stale claim, no duplicated fact, a link where another doc owns the detail.
