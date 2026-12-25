# Architecture

Tau is one JVM process holding a Swing desktop app and a complete Covia
venue: single Maven module `ai.covia:tau`, launcher `tau.Main`
and desktop application `tau.Tau`. The desktop application is a client of the Embedded
Venue API within that process, with direct access to venue state and services.

- **The Embedded Venue API is the application API.** Tau deliberately
  couples to the venue's Java APIs, immutable lattice values, services and live
  events. The remote HTTP and MCP APIs serve external clients; they do not
  define or limit the desktop application's integration.
- **The venue owns application state and behaviour.** Views read state directly
  and perform actions through the appropriate embedded APIs. Chat uses the
  venue's agent framework under the acting principal. View selection and
  presentation belong to the UI.
- **Configuration is data.** The owner's `venue` map is merged over defaults
  and handed to the venue, so new venue options need no Tau change.
- **One UI kit, themed by FlatLaf.** Every screen is composed from
  `ui/components`; no screen hard-codes a colour or a font.
- **Skills carry the abilities.** The assistant starts small and loads what a
  task needs ([SKILLS.md](SKILLS.md)).

Product principles are in [DESIGN.md](DESIGN.md); startup, takeover and exit
in [LAUNCH.md](LAUNCH.md); keys and recovery in [SECURITY.md](SECURITY.md);
the file and API keys in [CONFIGURATION.md](CONFIGURATION.md).

## Operation addresses

Tau publishes `v/ops/tau/<operation>` with `tau_` MCP tool names. Documents,
skills and messages use these names and no others.

### Names from before the rename

Tau was once called Brightside. An older install must open, keep everything it
holds and carry on, so a few old names stay in the code. None is shown to the
owner, and nothing new uses one.

**Kept for good**, because stored data or a running older build depends on
them:

- `v/ops/brightside/<operation>` and its MCP tool names, beside the new ones,
  with the same implementation, state and checks: stored jobs, schedules,
  skills and outside tools call them, and a takeover asks an older build to
  shut down through them ([LAUNCH.md](LAUNCH.md)).
- The app adapter's id, `brightside`, which is also its dispatch id
  (`brightside:<operation>`), the name of its state, and its paths
  `v/adapters/brightside` and `x/brightside` ([APP_STATE.md](APP_STATE.md)).
- The `brightside-etch-v1` label, part of the store's encryption
  ([SECURITY.md](SECURITY.md)).

**Read or replaced** where an older install holds them, all in `OlderInstall`:
the assistant's default id, the skills' old paths (published again with this
build's skills, only in a store that has them), the context every agent loads,
the Discord bot's name, and the version recorded at the last launch.
`OlderInstallIT` opens a real store from before the rename and checks them.
`OlderFolder` brings the old data folder over at first run, once the owner says
so ([CONFIGURATION.md](CONFIGURATION.md#moving-an-older-install-to-tau)).

## Tau's own adapters

`EmbeddedVenue` registers these beside Covia's own, before the venue starts.
Each owns its state in the venue ([APP_STATE.md](APP_STATE.md)); the doc in
the last column owns the detail.

| Adapter (name) | Class | What it does | See |
|---|---|---|---|
| `brightside` | `TauAdapter` | the app's operations (`v/ops/tau/...`) and state | [APP_STATE.md](APP_STATE.md) |
| `tauskills` | `TauSkillsAdapter` | the shipped skills, platform skills among them | [SKILLS.md](SKILLS.md) |
| `tauweb` | `WebGateway` | reading pages and searching, with the private-chat checks | [SKILLS.md](SKILLS.md#reading-the-web) |
| `mcpservers` | `tau.connections.McpServersAdapter` | the owner's remote MCP servers, their sealed tokens and sign-ins | [CONNECTIONS.md](CONNECTIONS.md#mcp-servers) |
| `moltbook` | `MoltbookAdapter` | the owner's Moltbook record | [INTEGRATIONS.md](INTEGRATIONS.md#moltbook) |
| `treasury` | `tau.treasury.TreasuryAdapter` | rails, accounts, limits and payments | [TREASURY.md](TREASURY.md) |
| `room` | `RoomAdapter` | collaboration rooms | [ROOMS.md](ROOMS.md) |

Covia's Discord, Telegram, Claude Code and speech adapters are registered the
same way, from the in-process `covia-*` modules rather than as module jars. A
mistake in the `claudecode` or `speech` block of `config.json` is logged and
leaves that adapter out of the launch rather than failing it
([INTEGRATIONS.md](INTEGRATIONS.md#claude-code),
[voice typing](VOICE.md#voice-typing)).

## The shape of it

```
Tau application ──► Embedded Venue API (in-process Java)
                            ├─ state reads and live subscriptions
                            ├─ engine, adapters and venue services
                            └─ LocalVenue operations as the acting principal
                                         │
                                 embedded Covia venue
                                 lattice state → venue.etch
                                         │
External clients ──► HTTP / MCP on loopback
```

For MCP clients that launch a stdio subprocess, `Main` selects `McpStdio`
before loading the desktop app. It bridges to the venue using the local-tool
login, or a named token's key when `TAU_MCP_TOKEN` carries one, starting the
desktop app separately when needed;
the MCP SDK handles HTTP sessions and streams.
The bridge owns no venue or store. Setup is in
[TOOL_ACCESS.md](TOOL_ACCESS.md#from-a-stdio-mcp-client).

`Main` likewise runs `--self-test` and `--soak-report` headless, before
anything loads AWT, and exits: the self-test in a throwaway folder of its own,
the soak report reading a recorded soak without opening its store
([LAUNCH.md](LAUNCH.md#soak-recording)).

## Reads

Read application state through the Embedded Venue API. Direct lattice reads
and subscriptions use the venue's in-process data structures and events,
without serialisation or durable jobs. Computed reads can use the venue's
read-only operations transiently. A remote-client abstraction is unnecessary
for these local interactions.

## Actions

Make application state changes through the appropriate embedded venue APIs,
using their validation, permissions and persistence semantics. Use operations
where the venue models an action as an operation, and direct service APIs where
those are the idiomatic interface. The lattice remains authoritative; the UI
projects its state rather than maintaining a separate application model.

## Key decisions

**Keep I/O off Swing's event thread.** Launch, shutdown, model calls, file
access and desktop integration run in the background. Deliver UI changes on
the event thread and discard results belonging to a previous selection or
principal.

**Views follow venue state.** Visible views use the shared
[watcher](WATCHER.md); explicit observers, such as the [Inbox](INBOX.md),
continue off screen. The UI owns presentation and selection, not a second
copy of the application model. [Jobs](JOBS.md) uses Covia's job records.

**Lay out only the page on view.** Swing lays out every card and tab of a
window, hidden or not. The main window, Settings and the chat's tabs put their
pages in a `Deck`, or a `Sheet` for a tab, where a hidden one waits until it is
shown; put new pages there too. To measure start, memory and the time each
screen takes, run `tau.tools.ScreenBench`; its class comment says how.

**Files retain their access boundary.** The file browser works through Covia's
file and DLFS adapters as the acting user. Reads create no jobs; changes use
operations and leave records. Folder access and personal drives have different
scopes ([CONFIGURATION.md](CONFIGURATION.md#files-and-personal-drives)).

**Recovery follows typed conditions.** A missing saved session starts a new
conversation only for the agent adapter's recognised unknown-session code.
Other failures preserve the selection and surface the error; message wording
never decides recovery.

**The venue owns conversation execution.** Chat displays its history and live
events. A turn has no overall deadline; individual tool calls have the
configured timeout ([CONFIGURATION.md](CONFIGURATION.md#chat)). In-flight
status shows reported facts, not an invented account of the model's thinking.
A reply's text comes on those events as the model writes it (`LiveTurn`), and
the stored turn replaces it once the reply is in.

**Speech is an explicit choice.** Voice typing writes into the draft and uses
the chosen send rule. Reading aloud is separately enabled. Both use the
venue's speech adapter; engine settings and data handling belong in
[VOICE.md](VOICE.md#voice-typing). Assistant Markdown renders
through Covia Workbench; the owner's text stays as typed.

**Lifecycle must preserve state.** Tray support is optional. Shutdown closes
the venue before process exit, with a shutdown hook for process termination.
Takeover and recovery rules live in [LAUNCH.md](LAUNCH.md).

## Packaging

The Covia version is selected in `pom.xml`; the snapshot build instructions
are in [README.md](../README.md#try-it). Every in-process Covia module is
the same version. Integration follows Covia's
[embedder contract](https://github.com/covia-ai/covia/blob/develop/venue/docs/EMBEDDING.md): live-user components
for reads, explicit workspace paths and transactions for writes, and the
venue clock for timestamps and short-lived grants. Expected operation
refusals use Covia's typed exceptions so their reason reaches the caller.

The runnable jar is built by `maven-shade-plugin` with the services
transformer, because Jetty, Javalin and LangChain4j rely on
`META-INF/services`, and drops convex-restapi's bundled OpenAPI plugin so the venue
serves its own document. Logging is configured programmatically from
`tau/logback.xml` because the venue jar ships a root `logback.xml` of
its own.

Native installers wrap that same jar. `packaging/package.sh` links a reduced
runtime with `jlink` from `packaging/runtime-modules.txt` (the modules `jdeps`
finds plus those libraries load reflectively), keeping its `java` command for
`Relaunch`, then builds an application image and installers from it with
`jpackage`: dmg, msi and deb, and an AppImage through `appimagetool`. On
Linux, and in an unsigned macOS build, the image carries Java's start-up cache
(`tau.aot`, `package.sh cache`), written by one run of the self-test on the
runtime it ships with: Tau starts in about 40% less time. Java checks the
runtime, the options, the kind of heap, and the jar's size and date, and starts
without the cache when they differ, as after a new `tau.jar` is swapped in; the
self-test reports which. Signing
happens between the image and the installer so the launcher inside is signed
too. On macOS `package.sh` also signs the native libraries packed inside
`tau.jar` (`packaging/macos/sign-jar-natives.sh`), which jpackage leaves
alone and the notary service inspects, and signs the dmg last.
`.github/workflows/installers.yml` builds `tau.jar` once, in a job that holds
no secret; each platform's job packages that same jar and builds nothing from
source, so the jobs that can hold signing secrets run only packaging and
signing tools. No password is an argument of a command
(`packaging/macos/import-certificate.sh` on macOS, the certificate store on
Windows). The installers own only their program folder and never touch the
data directory.
Every image also carries the τ character's pack from `character/`, laid
beside the jar, and the installed-app check requires that it decodes
([CHARACTER.md](CHARACTER.md#builds)).

A release is tested on the `qa` branch, tagged there, and drafted by that
workflow on GitHub; the steps and the checks are in [RELEASE.md](RELEASE.md).

The icon is painted by `tau.ui.Icons`: the τ as the app draws it (Inter
Bold, in the τ gradient) on a navy tile, for the Dock, taskbar and title
bars. On macOS the menu-bar tray shows a black τ marked as a template image
(`apple.awt.enableTemplateImages`), so the system tints it for a light or dark
bar, and a waiting decision shows as a dot cut free of it. Elsewhere the tray
shows the tile, with a red dot. The installers' `.icns` and `.ico` are built
from `src/main/resources/icons/tau/tau-<size>.png`, which
`packaging/IconExport.java` writes from the same painter, along with `tau.svg`. The dmg carries an
Applications shortcut beside `Tau.app`, added by `package.sh` after jpackage,
whose own Finder-scripted layout fails quietly where the build may not drive
Finder.
