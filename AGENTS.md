# AGENTS.md: Tau

Tau is a self-sovereign personal agent: a Swing/FlatLaf desktop app that
runs a complete Covia venue in its own process and chats, as the owner's own
named principal, with an agent on that venue. It is a product, not a demo
(`docs/DESIGN.md`). One Maven module, `ai.covia:tau`; launcher
`tau.Main`, desktop app `tau.Tau`.

## Never

- Launch Tau from a checkout (`mvn exec:java`, `java -jar target/tau.jar`)
  on a machine where Tau is installed and running: a second launch takes
  over the running instance.
- Skip, disable or weaken a test to make a build pass. A flaky test is fixed
  at its cause.
- Put a security finding in a public issue, PR, commit message or code
  comment. Findings go to the maintainers privately, as `SECURITY.md` says,
  each with its exploit path and a test that the fix keeps.
- Install a Covia build you are only trying out into the shared local Maven
  repository (see Build and test).
- Push, tag or release without the maintainers' word.

## Build and test

- Java 25+, Maven 3.9+. `covia.version` in `pom.xml` names the Covia line. A
  SNAPSHOT needs every Covia module the pom names (`venue`, `workbench` and the
  in-process `covia-*` modules) installed from `../covia`: `-pl venue -am`
  alone leaves the others stale.
- `mvn package` → `target/tau.jar`; `mvn test`. `mvn exec:java` runs the
  app, so only where no other Tau is running (see Never).
- Before calling work done, run `mvn -B -ntp clean verify` twice. A test that
  fails once in two runs is a defect to fix.
- To try Tau against Covia `develop`, or any Covia you have not reviewed,
  build that Covia into a separate Maven repository
  (`-Dmaven.repo.local=<folder>` on both builds), never into the shared one
  other work depends on.
- `mvn verify` adds the `*IT` classes: process- and store-level checks such
  as a crashed child JVM, subprocesses, upgrades and compaction across
  launches, a local Convex network, and takeover (failsafe). CI on each push
  is one Linux job (`.github/workflows/ci.yml`): the image, docs, and
  release-script checks, a secret scan, `mvn package` and the jar's
  self-test. It leaves the `*IT` classes to the QA run (the Platforms
  workflow). A test is an `*IT` only when it needs a process or launches of
  its own; everything else stays a unit test.
- Installers and releases: `packaging/package.sh all` builds this platform's
  installers into `target/installer/`. A `v*` tag runs the Installers
  workflow, which sets the version (`packaging/set-version.sh`) and drafts
  the release (`packaging/release.sh`, checked on every push by
  `packaging/release-test.sh`); see `ARCHITECTURE.md` (Packaging).
- Tests boot real venues headless and never put a window or tray icon on a
  desktop. Chat tests use the echo LLM `v/test/ops/llm`, so no API key. Test
  mechanism (wiring, state, behaviour), never UI or prose content.
- Classes run in parallel in one JVM. A class that only needs a venue takes
  one from `SharedVenue` as a user principal of its own; persistent Etch tests
  use `StoreTestDirectory`; an expected failure hides its logs with
  `ExpectedLogs`. A class that installs a look and feel wears `@ChangesLook`,
  not `@Isolated`, and one that builds Swing components or reads the look
  wears `@ReadsLook`. A negative check follows the asynchronous step's future
  or latch, never a pause. A class ends the jobs it leaves running, since a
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
| Product principles | `DESIGN.md` |
| Process shape, reads versus actions, boundaries, packaging | `ARCHITECTURE.md` |
| Skills, tools and memory; reading the web and when a chat counts as private | `SKILLS.md` |
| Startup, takeover, restart and relaunch, store repair, tray, exit | `LAUNCH.md` |
| Venue, user and agent principals | `IDENTITY.md` |
| The gods; Odin, Thor, Njord, Eir, Hermod; the treasury | `GODS.md`, `ODIN.md`, `THOR.md`, `NJORD.md`, `EIR.md`, `HERMOD.md`, `TREASURY.md`, `PAYMENTS.md` |
| Vault, keys, recovery, network exposure | `SECURITY.md` |
| First run, unlock, recovery, settings | `ONBOARDING.md` |
| `config.json`, files, integrations, reaching the venue from other tools | `CONFIGURATION.md` |
| Connections: platforms, their tokens, grants bound to each platform, testing, MCP servers, browser sign-in, web search, the Web reading tab | `CONNECTIONS.md` |
| What stays on the computer and what leaves, private agents, the Record's "Left this computer" | `PRIVACY-ON-YOUR-MACHINE.md` |
| Tau's own state in the venue | `APP_STATE.md` |
| Views following the lattice; the Jobs page; the Inbox | `WATCHER.md`, `JOBS.md`, `INBOX.md` |
| Collaboration rooms, where outside agents and the owner's agents talk | `ROOMS.md` |
| Remote agents, each working with the owner's agents through an envoy of its own | `REMOTE_AGENTS.md` |
| The τ character: its art named at run time, beats, sizes, motion, where it shows | `CHARACTER.md` |
| The daily self-improvement loop (procedure: the `improvement-loop` skill) | `SELF_IMPROVEMENT.md` |
| Ahead of the code: federation, the Peers map, memory proposals, trust in routes that speak for the owner | `NETWORK.md`, `PEERS.md`, `ADVANCED_MEMORY.md`, `TRUST.md` |
| The shipped skills and Tau's operations | `TauSkillsAdapter`, `TauAdapter` |
| Covia's conventions, vocabulary and design | `../covia/AGENTS.md`, `../covia/venue/docs/` |

## Keeping the docs true

Documentation is part of every change, not a later pass, so that anyone
(Covia's maintainers, or an agent on any coding platform) can pick Tau up from
the repository alone:

- When a change moves a decision or a name, fix the doc that owns it in the
  same commit (the `design-docs` skill says which).
- Add a line to **Unreleased** in `CHANGELOG.md` for anything a user, a
  maintainer or another agent would notice, naming the doc that explains it.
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
- Change case with `toLowerCase(Locale.ROOT)` and `toUpperCase(Locale.ROOT)`,
  never the bare forms, which follow the computer's language.
- The fundamental names (venue, operation, job, task, session, agent, vault
  and the operator) are never renamed, in code or on screen, without the
  product owner's explicit agreement.

## Writing

These apply to UI text, docs, code comments, commit messages and PR bodies:

- British English, the Oxford comma, and no em dashes: use a comma, colon,
  semicolon, full stop or brackets.
- Say what a thing is. Avoid "not X, but Y" and "isn't X, it's Y".
- Never number or count principles, pillars or similar lists.
- Name another product only where the reader connects to, chooses or
  recognises it (a model provider, a client to set up, a protocol), never in
  a comparison or a claim.
- No speed or memory figures, and no claim of automatic retry, rollback,
  undo or exactly-once delivery. For the record, say what it holds today:
  every job is recorded in order, timestamped and attributed, and the venue
  signs its state with its own key.
- The public repository carries no private identifiers, planning paths or
  security detail.

## Git

Remote `https://github.com/covia-ai/tau`. `develop` is the default
and working branch: commit there and merge to `master`. Releases come from
`v*` tags (see Build and test, on installers and releases); the workflow
drafts the release, and publishing the draft is the maintainers' check.

## When Tau runs you

If `COVIA_PROJECT` is set, Tau's own assistant is driving you, headless,
in its checkout at `~/.tau/code/tau`: the app improving itself.
Editing, building, testing, git and looking around are allowed outright and
nobody sees a permission prompt, so none will be waited on; your own safety
checks judge anything else, and a blocked action is reported, never worked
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
