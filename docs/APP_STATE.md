# Tau's own state

Tau keeps what is its own, and owned by no Covia region, in its
adapters' state inside the venue. That state is a lattice value at
`:adapters/<name>` in the venue store, and each adapter owns its shape. Covia
keeps conversations, agents, skills, secrets and scheduled work. DLFS keeps
files. Tau's adapters keep the rest. How adapter state works is
Covia's (`venue/docs/ADAPTERS.md`, "Private state and user-managed storage",
in the Covia repository).

- **One store.** Adapter state is encrypted with the venue store, backed up
  with it and recovered by the recovery phrase. It commits in the same
  transactions as users, agents and secrets.
- **Shaped by Tau.** Any CAD3 value, behind the adapter's own methods.
  Nothing outside the adapter reads or writes the raw value.
- **The installation's part and each person's part.** Installation-wide
  values sit at the top. A person's sit under `users/<did>`, written through
  the person's own view, so a write racing their deletion is refused, and
  they are removed when the person is deleted.
- **Readable by their agents where that helps.** `x/brightside` shows a person
  their own part, read-only, through the ordinary read tools.
- **Separate application state from external files.** Pre-launch settings,
  vault envelopes, logs and the owner's ordinary files remain outside the
  store ([CONFIGURATION.md](CONFIGURATION.md#where-things-live)).

## What it holds

| State | Owning adapter |
|---|---|
| Identity, model, startup checks, how long agents wait for a silent model, and app preferences | `TauAdapter`, retaining the `brightside` state id |
| Per-principal Peers map layout and visibility | `TauAdapter` |
| [Saved node keys and local names](proposals/NETWORK.md#node-directories) | Covia's `P2PAdapter` |
| Each person's envoys: the remote agent each is for, its purpose, who made it and when ([REMOTE_AGENTS.md](REMOTE_AGENTS.md)) | `TauAdapter` |
| The changes each person always allows their agents, by agent ([SKILLS.md](SKILLS.md#deletes-and-overwrites-wait-for-you)) | `TauAdapter` |
| The agents each person lets search from private chats without asking ([SKILLS.md](SKILLS.md#reading-the-web)) | `TauAdapter` |
| Who each person lets do each privileged thing, by ability, and whether their assistant has been given the envoy grant ([PERMISSIONS.md](PERMISSIONS.md#the-settings)) | `TauAdapter` |
| Moltbook account metadata | `MoltbookAdapter` |
| Each person's remote MCP servers: address, token's name, last test, tool switches; and their tokens and browser sign-ins, sealed ([CONNECTIONS.md](CONNECTIONS.md#mcp-servers)) | `McpServersAdapter` |
| Treasury accounts, budgets and payment ledger | `TreasuryAdapter` |
| Collaboration rooms and their posts, shared across the venue ([ROOMS.md](ROOMS.md)) | `RoomAdapter` |
| Each person's web-reading requests they blocked, per chat ([SKILLS.md](SKILLS.md#reading-the-web)) | `WebGateway` |

The adapters own their schemas. Call their methods rather than duplicating
storage keys in views or operations.

The skill-feedback backlog stays in the person's Covia workspace, because the
assistant reads and writes it there with its ordinary tools. Secrets stay in
the person's secret store; adapter state holds no credentials.

File roles and protection are documented once in
[CONFIGURATION.md](CONFIGURATION.md#where-things-live) and
[SECURITY.md](SECURITY.md#files-and-their-recovery-role).

## Rules

- **Methods, not paths.** Each value has a reader and a writer on its adapter
  (`TauAdapter`, `MoltbookAdapter`, `McpServersAdapter`, `TreasuryAdapter`,
  `RoomAdapter`, `WebGateway`).
  Screens and operations call those; nothing else names a key.
- **A person's part through their view.** Reads and writes for a person use
  the adapter state bound to that person. Each adapter's user-deletion hook
  removes `users/<did>`, and its agent-deletion hook what it keeps for one agent.
- **Several changes, one transaction.** Values that must change together are
  written in one venue transaction, together with any secret or user change
  they go with. Nothing outside the venue is called inside one.
- **Saved before it is reported.** When the person is told something is
  saved, the venue's durability barrier comes first (`EmbeddedVenue.durable`).
- **Shapes are versioned.** Any change to what an adapter stores raises that
  adapter's version, as below.

## Changing a stored shape

Each adapter's state has a version, the number of its `stateSteps`, and the
store records the version it has reached. An adapter with no steps is at
version 0. The mechanism is Covia's (`venue/docs/ADAPTERS.md`, "Versioned
state and migration").

A change to what an adapter stores is made in one commit:

1. **Add a step** at the end of the adapter's `stateSteps`: a `MigrationStep`
   class of its own, a pure function from the old state to the new. A value
   renamed, moved, given a new meaning or dropped is such a change. So is a
   new one, whose step may return the state as it is: an older build would not
   know to keep the new value true, so the version keeps it off that store.
2. **Add the new state** to the adapter's entry in `AdapterStatesTest`, after
   the old one, and write and read what changed there.

`AdapterStatesTest` holds all that each adapter stores at every version,
written out by hand. It fails when the code reads or writes anything but the
newest of them, when the steps do not bring an older one into it, and when an
adapter is added without its state.

- **A step never changes once it is on `develop`**, because builds of `develop`
  open real stores. A mistake in one is put right by the next step.
- **At launch, all of Tau's adapters migrate in one transaction**, after
  Covia's own state and before any of them registers (`EmbeddedVenue.migrate`).
  If one step fails, the launch stops and none of their state has changed. State
  newer than the build reads is refused before the venue opens the store.
- **An older build cannot go back** to a store whose version has moved, so a
  rollback past such a change needs the backup made before it.
- **A change that needs more than the adapter's own state**, such as moving a
  value to or from a person's secrets, is not a step. It belongs in the startup
  pass ([LAUNCH.md](LAUNCH.md#the-startup-pass)).
- **What is sealed is out of a step's reach**, and out of the test's sight. A
  browser sign-in is sealed as text with a version of its own (`Sealed`), and its
  reader has to take every version written.

## Known limits

- One venue is one authoritative running instance. Two of a person's devices
  editing apart do not merge part by part. Device sync waits on P2P in the
  venue ([covia#587](https://github.com/covia-ai/covia/issues/587)) and the
  venue's own replication rules.
- A screen that combines several components still notices changes by comparing
  immutable values once a second ([WATCHER.md](WATCHER.md#known-limits)).
