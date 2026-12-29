# Eir, the healer

Eir repairs Tau itself: an agent stopped by a fault in the harness, a setup
that no longer works, a skill that does not load, what an upgrade leaves out
of date. She is one of the gods; what they share (the bridges, asking the
owner, answering to Odin) is in [GODS.md](GODS.md). This is what is hers
alone. Code: `Eir`.

- **She mends faults, not mistakes.** A fault is in the harness or the setup;
  a task an assistant got wrong, or a tool that rejected bad input, is not
  one, and she closes such a request without a change.
- **Tau calls her when its own cure fails**, as well as anyone asking. Tau's
  first cure (re-applying a configuration and resuming) is free; Eir costs
  model calls, so she comes in only when that has not worked.
- **She diagnoses before she repairs**, and fixes the cause: the agent's
  record and error, its session and context, the venue's setup, Tau's log.
- **Her prompt favours the smallest repair.** It requires asking before
  discarding work or changing owner-controlled behaviour. This is judgement,
  not an approval check enforced for every permitted repair.
- **Some things are never hers**: secrets, grants, the owner's Inbox,
  creating or deleting agents, and the gods. Every change she makes is
  reported to Odin.

## Why Eir

A broken agent may be unable to diagnose itself. Tau first tries deterministic
configuration repair; Eir investigates what remains. Her role is narrower
than Odin's administration, with an allowlist of repairs and reports to Odin
after action. She is not a general reviewer of task quality.

## What reaches her

Tau asks her by itself, as the venue operator or as the owner:

- **After a start whose check found a problem** the startup pass could not
  repair: a god missing, misconfigured or still stopped by a fault
  ([LAUNCH.md](LAUNCH.md#the-startup-pass)). The request says the pass has
  already re-applied and resumed, so starting again will not help by itself.
  She is asked once about a given set of problems: a later start that finds
  the same ones, as after a restart she brought about, does not ask again.
- **After an upgrade**, or when a start finds Tau's standard agent setup or
  a shipped skill changed since the last one: she brings the owner's account
  up to date with it.
- **When the owner's assistant stays stopped by a fault** after Tau resumed it
  and retried the message (`ChatSession`). While she is on it, the same fault
  does not ask her again. A failure that is the paid plan's (one of its
  refusal codes, its missing key, or its service out of reach) never asks
  her: nothing in the agent is broken, and the chat shows the plan's card
  ([PLAN.md](PLAN.md#when-a-request-fails)).

The owner's assistants ask her with `v/ops/tau/ask-eir`; the `diagnostics`
skill teaches them when ([SKILLS.md](SKILLS.md)). The other gods and the
owner may ask her too.

## What she can repair

Inside any of this venue's users' namespaces she can read what a diagnosis
needs (agents, their sessions and context, skills, workspace data, secret
names, schedules, Inbox requests, and connected accounts' status) and repair agents (re-apply or change a configuration,
resume, reload context, compact or delete a conversation, cancel a task,
stop one, bring one Tau made onto its current setup), skills (import,
write, delete) and workspace data. Under her own caps she reads the venue's
setup, its users and Tau's log (the read-only `logs` file root). Through her
bridge, so Odin hears of each, she can see the adapters (Covia guards seeing
them with the same right as changing them), enable, disable or configure
one, refresh an MCP server, compact the store at the next start, and restart
or relaunch Tau: the start that brings the gods back, since they are beyond
her reach.

Her prompt permits routine repairs without asking: resuming an agent stopped by
a fault, re-applying its configuration, reloading context, re-importing a
skill unchanged, refreshing an MCP server, restarting or relaunching into the
same build. A restart cuts short whatever is running, so she prefers the
smallest repair that works. Everything else (overwriting or deleting a skill
of the owner's, deleting or compacting a conversation, changing an agent's
tools, model or instructions, disabling or reconfiguring an adapter) she asks
the owner first, saying exactly what would change. Giving an agent
permissions it lacks waits for that user's yes in their Inbox whatever she was
told ([GODS.md](GODS.md)); taking some away does not.

### Upgrades

After a new version, or a change to Tau's agent setup or shipped skills, she
brings the owner's account up to date. Each agent Tau made goes onto Tau's
current setup through `v/ops/tau/upgrade-agent`, which changes only Tau's
own parts and keeps the agent's prompt, model, name, caps, the owner's
pins and any of Tau's parts that was changed on that agent
([SKILLS.md](SKILLS.md#what-the-assistant-starts-with)). Tools
and context nobody changed are replaced, so the upgrade can change behaviour; she reports it,
with what was kept.
A skill of the owner's in `w/skills` with the name of one Tau ships
shadows it ([SKILLS.md](SKILLS.md#namespaces)); when the owner's looks like an
older copy rather than their own variant, she offers to replace it, showing
what differs. An agent whose tools or loads name something that no longer
resolves, or that Covia keeps only for compatibility, gets the same offer.

A loop night that changes a shipped skill or the setup is enough to bring her
in, so the owner's agents pick up the loop's work the next start. Each agent
she upgrades is a change Odin is told about.

## What is never hers

Nothing she can run reveals or sets a secret, grants access, creates or
deletes an agent, schedules, talks to an agent as the user, or answers the
user's Inbox. A missing or rejected API key is the owner's to set in
Settings → Models; she says which. Changes to Tau itself (users,
integrations, grants) are Odin's, and she asks him. A fault in Tau's code is
the owner's: she says what fails and where.

## Known limits

- She thinks with your default model, so a fault in the model itself (no key,
  a provider down) stops her too. Tau warns about a missing key at start.
- A fault that stops the venue from starting is beyond any god; store repair
  and the last good build handle that ([LAUNCH.md](LAUNCH.md)).
- Chat setup preserves caps, but refreshes the main assistant's configured
  prompt and standard tools, and its model: your default, or the one you gave it. Repairs to those parts must agree with
  Settings and Tau's code ([SKILLS.md](SKILLS.md)).
- She is asked about the owner's chat assistant when its fault persists;
  another agent's fault reaches her only when someone asks.
