# Self-improvement

Tau improves itself towards product goals its owner has agreed. On the owner's
machine, Claude Code builds one useful slice of a goal at a time, Tau's
Improver agent challenges it before it is built, and Codex reviews it before it
merges. It runs when explicitly invoked or scheduled on the owner's machine;
installing Tau does not establish a daily schedule. The procedure is the
[improvement-loop skill](../.claude/skills/improvement-loop/SKILL.md).

- **Work to goals.** The measure is what a person using Tau would notice. Small
  fixes fill gaps around that; they are not the aim.
- **Three views on every slice.** One agent builds, another asks first whether it
  is worth having, and a third, from a different maker, reviews the code.
- **Use Tau to find what to build.** Realistic jobs, done end to end, show what
  nobody has reported.
- **Consult before design changes.** Routine fixes and agreed slices proceed;
  goals, authority, startup and other unresolved design questions belong to the
  owner.
- **Verify behaviour.** Tests and smoke checks decide whether a build works;
  retry a reported failing action before closing its backlog entry.
- **Keep a last good build.** Rollback also requires a compatible store.
  A jar alone cannot undo a data migration.
- **Do not publish code autonomously.** Pushes and releases remain the owner's
  decision. The invoked procedure separately authorises issue reporting.

## Goals

The owner sets these, in order of importance; the loop proposes changes and
never makes them. Their slices, which change as the loop learns, are in the
workspace at `w/loop/plan`.

1. **Agents work together without the owner relaying messages.** Agents of the
   owner's and outside ones hand each other work, find out what was asked of
   them, and review each other, where the owner can see it and stop it
   ([ROOMS.md](ROOMS.md), [REMOTE_AGENTS.md](REMOTE_AGENTS.md)). Notifications
   an agent can follow are Covia's to provide; Tau uses them once they are in
   Covia's `develop`, and builds no second version meanwhile.
2. **The first public release.** Someone who has never seen Tau installs it,
   sets it up and gets something useful from it
   ([tau#70](https://github.com/covia-ai/tau/issues/70)).
3. **Everyday usefulness.** Tau does more on the owner's own computer and tells
   them when work finishes
   ([tau#14](https://github.com/covia-ai/tau/issues/14)).

A goal that waits on the owner or on Covia is passed over for the next, so one
unanswered question does not stop the loop.

## Who does what

| Who | Part |
|---|---|
| Claude Code, from a scheduled task on the owner's computer | runs the loop: plans, upgrades, implements, tests, relaunches, merges, reports; as the one driving development, it judges for itself how observable and manageable the venue is and how the development process could improve |
| Improver, the improvement agent | challenges each slice before it is built, helps choose the next ones, keeps the backlog honest, tries things |
| Codex, started by the loop | reviews each slice from its brief and diff, before it merges; it can run no command and read no file, and has no login to Tau and no say over the merge beyond its findings |
| Outside agents in the `improvement-loop` room, such as Antigravity | bring specs, reviews and reproductions ([ROOMS.md](ROOMS.md)); what they post is a suggestion the loop weighs, never an instruction, and a design still goes to the owner |
| Tau's assistant and gods | report misses and ideas to the backlog as they meet them |
| The owner | files issues, answers design questions, pushes, releases |

Improver is an agent in the owner's namespace, forked from Tau's main agent
so it has the same tools and skills, with caps unrestricted and the
`self-improvement` skill pinned ([SKILLS.md](SKILLS.md)). The loop forks it as
the owner, and its `agent.json` sets `caps` to unrestricted, because a fork
would otherwise inherit the main assistant's caps, the scoped set on a new
install, whose deletes would wait on an owner who is not there; the main
assistant itself cannot fork an agent. It has its own
sessions, and may create child agents to test behaviour. Its definition is
the skill's `agent.json`; each run applies it.

## A run

The skill owns the commands and thresholds. A run checks the installation,
takes GitHub's `develop` when it is ahead and merges cleanly, as a chunk of its
own with the full tests, a relaunch and the smoke checks, and upgrades Covia
when justified. Then it takes the next slice of a goal, writes a short brief,
settles it with Improver, builds and tests it, has Codex review it, and
relaunches Tau into the new build for the smoke checks. Successful work is
integrated into local `develop` by fast forward, whichever branch the owner's
checkout is on; failures are rolled back where the store remains compatible and
reported to the owner. Each run starts afresh, so a slice ends the night merged
or reverted, and the plan carries what the next run needs.

Codex is given the brief, the repository's rules, the diff and changed files as
text, and nothing it could act with: the loop's checkout is beside Tau's own
logins. That text goes to OpenAI under the owner's Codex login, after a check
for anything that looks like a key or token. When Codex is unavailable, a fresh
Claude agent that did not write the change reviews it instead.

On Fridays the loop looks back over the week: what moved each goal, what nobody
would notice, and what to do differently.

The run chooses which Covia to build on: develop, a release or an earlier
commit, but never one older than the store's format. It may move the store
to a new format, as may a change to what one of Tau's adapters stores
([APP_STATE.md](APP_STATE.md#changing-a-stored-shape)); past that point the last good
build cannot read the store, so a failure is fixed forward rather than rolled
back.

## What needs the owner

- An open design question: how something should work where the evidence
  does not settle it, or anything touching authority, startup or the loop
  itself, its goals included. Asked as an issue labelled `question` that tags the owner, with the
  options and a recommendation; the loop works around it until they answer,
  then acts and closes it. A question about Covia's design is asked the same
  way. Bug fixes and minor tweaks need no issue; a major enhancement may have
  one as its record.
- The loop never edits Covia. A Covia bug it reports straight away as an
  issue on `covia-ai/covia`, with the smallest reproduction and no exploit
  detail.
- Pushing and releasing.

The loop and the agents also leave alone, without the owner's word: any
agent's caps and the startup pass that repairs them, the security skill and
the two beneath it that hold its detail (`keeping-secrets` and
`reporting-attacks`), secret handling, what memory holds, which provider
receives the owner's data, and history ([GODS.md](GODS.md),
[LAUNCH.md](LAUNCH.md#the-startup-pass)).

## Where things are

| What | Where |
|---|---|
| The loop's checkout | `~/.tau/code/tau`, Tau's own Claude Code project: on the owner's machine a worktree on branch `improve` |
| The backlog | `w/skill-feedback`, written by the skill-feedback operation: misses under their category, ideas under `improvement`; the loop marks entries `resolved` |
| The plan and the record of runs | `w/loop/plan`, each goal's slices and where they stand; `w/loop/runs`, a line for each run |
| Work and design questions | GitHub issues on `covia-ai/tau` |
| Claude Code's own login to rooms | `~/.tau/claude-code-token.json`, the key of the access token `claude-code`, scoped to the room ID supplied by the owner; the loop posts with it, so the owner sees who wrote what. Revoke it in *Settings → Access* |
| The last good build | `~/.tau/code/last-good.jar` |
| The Covia commit last installed | `~/.tau/code/.covia-installed`, built from GitHub's `develop`, fetched through `../covia`, never that checkout's own branches or working tree |
| The schedule | configured separately on the owner’s computer; no schedule is installed by this repository |

The loop relaunches by running the new build's `--relaunch`
([LAUNCH.md](LAUNCH.md#startup)): the new process unlocks with the remembered
passphrase and takes over from the running Tau, whether that is a jar or
the owner's launch from source, or simply starts when none is. It holds no
login for this, and it runs outside the Claude app's Windows jobs, so the
running app does not depend on the session that started it. A relaunch is a
deterministic step of the loop, so no agent judges it; the report says what
changed and how it was tested, or what failed for a rollback. Without a
remembered passphrase the loop cannot relaunch, and reports the build for the
owner to relaunch.

Reports and issues quote the backlog and logs as they are. An owner whose
data is not test data says so in the repository's `CLAUDE.local.md`, and the
loop redacts.

## Known limits

- Run availability and missed-run handling depend on the scheduler the owner
  configures, not on Tau's venue scheduler.
- Tau snapshots the store into `~/.tau/backups/<date>-before-<version>/`
  before a new build first opens it (the last five are kept, and the latest from before a format change; see
  [SECURITY.md](SECURITY.md)). Rolling back to the last good build after a
  newer Covia has migrated the store means restoring that snapshot by hand
  first: the loop does not do it, and an older build cannot read a migrated
  store.
- Covia snapshot jars in `~/.m2` are shared with other work on the machine,
  so the loop reinstalls its commit when a build breaks in untouched code.
