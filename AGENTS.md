# AGENTS.md: Tau

Tau is a self-sovereign personal agent: a Swing/FlatLaf desktop app that
runs a complete Covia venue in its own process and chats, as the owner's own
named principal, with an agent on that venue. It is a product, not a demo
(`docs/DESIGN.md`). One Maven module, `ai.covia:tau`; launcher
`tau.Main`, desktop app `tau.Tau`.

## Build and test

- Java 25+, Maven 3.9+. `covia.version` in `pom.xml` names the Covia line. A
  SNAPSHOT needs every Covia module the pom names (`venue`, `workbench` and the
  in-process `covia-*` modules) installed from `../covia`: `-pl venue -am`
  alone leaves the others stale.
- `mvn package` → `target/tau.jar`; `mvn test`; `mvn exec:java`.
- `mvn verify` adds the `*IT` classes: process- and store-level checks such
  as a crashed child JVM, subprocesses, upgrades and compaction across
  launches, a local Convex network, and takeover (failsafe). CI on each push
  is one Linux job (`.github/workflows/ci.yml`): the image, docs, and
  release-script checks, a secret scan, `mvn package` and the jar's
  self-test. It leaves the `*IT` classes to the Platforms workflow, which a
  push to `qa` runs. A test is an `*IT` only when
  it needs a process or launches of its own; everything else stays a unit test.
- Installers and releases: `packaging/package.sh all` builds this platform's
  installers into `target/installer/`. A release is tested on `qa`, tagged
  there as a candidate, then as itself; see `RELEASE.md`.
- Tests boot real venues headless and never put a window or tray icon on a
  desktop. Chat tests use the echo LLM `v/test/ops/llm`, so no API key. Test
  mechanism (wiring, state, behaviour), never UI or prose content.
- Classes run in parallel in one JVM. A class that only needs a venue takes
  one from `SharedVenue` as a user principal of its own; persistent Etch tests
  use `StoreTestDirectory`; an expected failure hides its logs with
  `ExpectedLogs`. A class that installs a look and feel wears `@ChangesLook`,
  not `@Isolated`, and one that builds Swing components or reads the look
  wears `@ReadsLook`. Build components on the event thread: `@OnEventThread`
  on the test or class, or `EventThread.get` where the test waits for work. A negative check follows the asynchronous step's future
  or latch, never a pause. A test that names agents for the whole process
  (`Orbit.setAgents`) holds the `tau.ui.orbit.Orbit.names` lock and gives them
  ids no test without it uses. A class ends the jobs it leaves running, since a
  venue's close waits out its grace for them; a test that answers gate cards
  late gives up at once through `ShortGateWaits.givingUpSoon`, and a refused
  connection uses a port from `ClosedPorts`. The test JVM runs the C1
  compiler alone (`argLine` in `pom.xml`). Keep the run under ten seconds.

## Where the detail lives

Design docs are in `docs/`; the `design-docs` skill
(`.claude/skills/design-docs/SKILL.md`) maps them and holds the rules for
changing them. Keep this file short: detail goes to the doc or class that
owns it.

| Topic | See |
|---|---|
| The quickstart for a new user: install to first backup | `QUICKSTART.md` |
| Product principles | `DESIGN.md` |
| Process shape, reads versus actions, boundaries, packaging | `ARCHITECTURE.md` |
| Skills, tools and memory; reading the web and when a chat counts as private | `SKILLS.md` |
| The eight skill entry points, Tau and Covia skill map, and discovery checks | `SKILL_DISCOVERY.md` |
| Releasing: the `qa` branch, candidates, tags and what each runs | `RELEASE.md` |
| Checking a beta or a release candidate by hand: what each system needs, what stops a release | `QA.md` |
| Startup, takeover, restart and relaunch, store repair, tray, exit | `LAUNCH.md` |
| Venue, user and agent principals | `IDENTITY.md` |
| The gods; Odin, Thor, Njord, Eir, Hermod; the treasury | `GODS.md`, `ODIN.md`, `THOR.md`, `NJORD.md`, `EIR.md`, `HERMOD.md`, `TREASURY.md` |
| What agents may do through Tau's privileged operations: grants, the owner's settings, access tokens, answering approval requests | `PERMISSIONS.md` |
| Vault, keys, recovery, network exposure | `SECURITY.md` |
| First run, unlock, recovery, settings | `ONBOARDING.md` |
| `config.json`, files under `~/.tau/`, and what each settings page keeps | `CONFIGURATION.md` |
| Outside tools reaching the venue: named tokens, logins, and setting up each client | `TOOL_ACCESS.md` |
| Discord, Telegram, Moltbook, and coding jobs for Claude Code | `INTEGRATIONS.md` |
| Voice typing and reading replies aloud | `VOICE.md` |
| The Tau plan bought from Covia: signing up and in, included models, refusals | `PLAN.md` |
| Connections: platforms, their tokens, grants bound to each platform, testing, MCP servers, browser sign-in, web search, the Web reading tab | `CONNECTIONS.md` |
| What stays on the computer and what leaves, private agents, the Record's "Left this computer" | `PRIVACY-ON-YOUR-MACHINE.md` |
| Tau's own state in the venue | `APP_STATE.md` |
| Moving between screens: Back, breadcrumbs, and the address every place has | `NAVIGATION.md` |
| Views following the lattice; the Jobs page; the Inbox | `WATCHER.md`, `JOBS.md`, `INBOX.md` |
| Telling the owner: a notice or a request, how each ends, time limits, alerts | `NOTIFICATIONS.md` |
| Collaboration rooms, where outside agents and the owner's agents talk | `ROOMS.md` |
| Proposal for adopting Convex Social rooms in Covia and Tau | `proposals/SHARED_ROOMS.md` |
| Remote agents, each working with the owner's agents through an envoy of its own; linked agents the venue reaches over A2A | `REMOTE_AGENTS.md` |
| Local trial of agent discovery and A2A tasks through a Covia P2P hub | `P2P_TRIAL.md` |
| The τ character: its art named at run time, beats, sizes, motion, where it shows | `CHARACTER.md` |
| The daily self-improvement loop (procedure: the `improvement-loop` skill) | `SELF_IMPROVEMENT.md` |
| Proposals, ahead of the code: federation, the Peers map, memory, trust in routes that speak for the owner, paying a payable once, every screen a thin view over the lattice | `proposals/NETWORK.md`, `proposals/PEERS.md`, `proposals/ADVANCED_MEMORY.md`, `proposals/TRUST.md`, `proposals/PAYMENTS.md`, `proposals/LATTICE_VIEWS.md` |
| The shipped skills and Tau's operations | `TauSkillsAdapter`, `TauAdapter` |
| Covia's conventions, vocabulary and design | `../covia/AGENTS.md`, `../covia/venue/docs/` |

## Keeping the docs true

Documentation is part of every change, not a later pass, so that anyone
(Covia's maintainers, or an agent on any coding platform) can pick Tau up from
the repository alone:

- When a change moves a decision or a name, fix the doc that owns it in the
  same commit (the `design-docs` skill says which).
- `CHANGELOG.md` is a short summary for the people who use Tau, not a commit
  history. Update **Unreleased** when a change is important to them: improve
  the line that already covers it before adding one, say it in a sentence, and
  link the doc, issue or commit that has the detail. Most changes need no line.
- A new doc goes in the table above and in the `design-docs` skill's table;
  a new adapter of Tau's goes in `ARCHITECTURE.md`.
- Before tagging a release, read `README.md` top to bottom against the
  build: every link answers, every feature it names is in this release, and
  *Where this is going* lists nothing that has shipped.
- `scripts/check-docs.sh` checks that every doc is mapped and every link and
  anchor resolves; CI runs it on every push. Run it before committing.

## Conventions

- British English in code and UI text as well as docs. Tabs in Java and XML.
- Covia's names for venue concepts: venue, engine, adapter, operation, agent,
  session, job. On screen a session is a chat and the owner's venue is their
  Home; code and docs keep Covia's names, using those words only to name what
  the screen shows.
- Screens are composed from `ui/components`; a new look is a style class in
  `tau/ui/FlatLaf.properties` worn through `Styles`, and colours come
  from `Theme`.
- Any change to what one of Tau's adapters stores adds a migration step and its
  state to `AdapterStatesTest` ([APP_STATE.md](docs/APP_STATE.md#changing-a-stored-shape)).
- Give `supplyAsync`, `runAsync` and `delayedExecutor` an executor (a virtual
  thread, unless order matters). By default they share Java's common pool,
  whose few workers also deliver every HTTP client answer, so one blocking task
  there can hold up the rest and stop time limits falling.
- Change case with `toLowerCase(Locale.ROOT)` and `toUpperCase(Locale.ROOT)`,
  never the bare forms, which follow the computer's language.

## Git

Remote `https://github.com/covia-ai/tau`. `develop` is the default and
working branch: commit there. `qa` holds the release under test and takes only
its fixes; `master` holds what shipped ([RELEASE.md](docs/RELEASE.md)).

## When Tau runs you

If `COVIA_PROJECT` is set, Tau's own assistant is driving you, headless,
in its checkout at `~/.tau/code/tau`: the app improving itself.
Editing, building, testing, git and looking around are allowed outright and
nobody sees a permission prompt, so none will be waited on; anything else
(an interpreter, a general file command, a download, opening or changing a
file outside the checkout with your file tools) is refused unless the owner
chose Claude Code's `auto` mode, and a blocked action is reported, never worked
around. To ask something, end the turn with the question: the assistant
answers on the next turn of the same session, taking it to the owner when it
is theirs to decide. Only the final message comes back, so make it a faithful
report of what was done, which tests ran and what remains. Never launch
Tau from the checkout (`mvn exec:java`, `java -jar`): the instance
driving you is running on this machine, and a second launch would take it
over. Build with `mvn package` and say that Tau must be relaunched into
that build, which the owner, or Odin on their behalf, does.
Commit on the branch the checkout is on after each meaningful, tested
chunk of work; pushing,
merging to `master` and releasing need the owner's explicit word, relayed in
the prompt.
