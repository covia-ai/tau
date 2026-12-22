# Configuration reference

Tau keeps its own state under `~/.tau/`. Advanced configuration
lives in `config.json`; choices made in Settings are kept separately so that
hand-edited file and its comments stay intact.

- **Every key is optional.** An empty `{}` is valid; Tau supplies a
  working default for anything omitted. Changes take effect on restart.
- **The `venue` map is passed through.** Any key the Covia venue understands
  can be set, merged over Tau's private-by-default settings.
- **No secrets in the file.** Model keys, bot tokens and the Moltbook key
  live in the venue's encrypted secret stores, entered through Settings.
- **Back up a stopped installation.** Include custom storage paths, and omit
  plaintext remembered credentials unless the backup is separately protected.
  See [SECURITY.md](SECURITY.md#recovery-procedure).
- **Some things have a document of their own:** giving other tools access
  ([TOOL_ACCESS.md](TOOL_ACCESS.md)), connected services
  ([CONNECTIONS.md](CONNECTIONS.md)), Discord, Telegram, Moltbook and Claude
  Code ([INTEGRATIONS.md](INTEGRATIONS.md)), and speech ([VOICE.md](VOICE.md)).

## Where things live

| Path | What it is |
|---|---|
| `~/.tau/config.json` | Settings (JSON5: comments allowed). Hand-edited. |
| `~/.tau/prefs.properties` | Choices that act before the store opens or belong to this computer: the look, the window, startup and the tray ([below](#theme)); written by Tau, safe to delete. |
| `~/.tau/file-roots.json` | Folder access overrides saved from the Files screen; applied over configured roots at once and at each launch. |
| `~/.tau/trusted-sites.json` | Trusted sites added or removed on *Settings → Connections → Web reading*; applied over `config.json`'s list at once and at each launch. |
| `~/.tau/venue.etch` | The encrypted lattice store: conversations, memory, skills, agent state and personal drives. |
| `~/.tau/venue.etch.unclean-<stamp>` | The store as it was before a launch-time repair ([LAUNCH.md](LAUNCH.md)); remove it once the repaired store has proved itself, under [Data store space](#data-store-space). |
| `~/.tau/venue.etch.compact` | Present when compaction is asked for; the next launch compacts the store and removes it ([Data store space](#data-store-space)). |
| `~/.tau/vault.salt` | The non-secret salt for passphrase hardening. |
| `~/.tau/identity.enc` | The AES-GCM-encrypted Ed25519 identity seed. |
| `~/.tau/keys.enc` | Normally absent. Provider keys an older install kept here are moved into the venue's encrypted secret stores at launch, and the file deleted. |
| `~/.tau/identity.json` | Normally absent. The name an older install kept here is moved into the venue store at launch, and the file deleted. |
| `~/.tau/unlock.passphrase` | Optional remembered passphrase, stored as plaintext after explicit opt-in; exclude it from ordinary vault backups. |
| `~/.tau/tool-token.json` | Optional: while Tau runs, a login as you for local tools, renewed hourly, after explicit opt-in ([From Claude Code](TOOL_ACCESS.md#from-claude-code)). |
| `~/.tau/operator-token.json` | Optional: while Tau runs, a venue operator login for local tools, renewed hourly, after its own explicit opt-in ([From Claude Code](TOOL_ACCESS.md#from-claude-code)). |
| `~/.tau/files/` | Tau-managed local files; exposed to the assistant as the confined writable `files` root. |
| `~/.tau/code/` | Source checkouts the assistant works on, as the writable `code` root; `code/tau` is Tau's own source, a [Claude Code](INTEGRATIONS.md#claude-code) project by default. The self-improvement loop keeps `last-good.jar` and `.covia-installed` beside it ([SELF_IMPROVEMENT.md](SELF_IMPROVEMENT.md)). |
| `~/.tau/logs/` | Plaintext rolling logs (`tau.log`, `audit.log` and `access.log`, each rolled daily); exposed to the assistant as the server-enforced read-only `logs` root. |
| `~/.tau/skills/` | Optional: skill folders with a `SKILL.md`, or single `.md` files, imported into the assistant's own skills at start ([SKILLS.md](SKILLS.md)). |
| `~/.tau/themes/` | Optional: extra `.theme.json` files for *Settings → Theme* ([`theme`](#theme)). |
| `~/.tau/backups/` | Snapshots of the store, taken before a new build first opens it and by *Back up now*; the last five are kept ([SECURITY.md](SECURITY.md#backups)). |
| `~/.tau/last-build` | The build that last opened the store, so the next new build knows to take a snapshot first. |
| `~/.tau/mcp-startup.lock` | Coordinates [stdio MCP bridges](TOOL_ACCESS.md#from-a-stdio-mcp-client) starting Tau; holds no credentials. |
| `~/.tau/run/` | The copy of the jar a relaunch started from another build ([LAUNCH.md](LAUNCH.md#relaunch)); earlier copies go at the next relaunch. |
| `~/.tau/character/` | Optional: the τ character's art pack, put there by Settings → Theme → Add character pack… and used when nothing else names one ([CHARACTER.md](CHARACTER.md)). Deleting it brings back the pack an installed release carries, or else the τ glyph. |
| `~/.tau/cache/speech/` | The speech models and engine libraries [voice typing](VOICE.md#voice-typing) and [reading aloud](VOICE.md#reading-replies-aloud) download once you agree; safe to delete. |
| `<data folder>/soak/` | Only where [`soak`](#soak) is on: the soak's samples, events, daily summaries, and report ([LAUNCH.md](LAUNCH.md#soak-recording)); safe to delete. |

A folder given to `--self-test` holds a data directory of its own, with
`.tau-self-test` marking it as the self-test's and `self-test-report.txt`
([LAUNCH.md](LAUNCH.md#self-test)); it is never `~/.tau`.

To reset Tau completely, remove the whole data directory while
Tau is stopped.

If remembered unlock is enabled, omit `unlock.passphrase` from a normal backup:
putting the plaintext passphrase beside the encrypted vault defeats the backup's
passphrase protection. Include it only when the backup itself has equivalent
access controls and that trade-off is intentional.

*Settings → General → Open settings file* opens `config.json` in your editor;
*Open logs folder* on the same page opens the log directory. Changes to the file
take effect on restart.

Running `java -jar target/tau.jar path/to/config.json` uses a specific
configuration file instead, and that file's directory becomes the data
directory, with its own `files/`, `code/` and `logs/`. This keeps several
independent agents side by side.

For unattended startup, takeover and starting at Windows sign-in, see the
[launch modes](LAUNCH.md#startup). `--unlock` requires a remembered passphrase;
`--takeover` authorises replacing the running instance.

## Installed copies

The native installers (built by `packaging/package.sh`, see
[README.md](../README.md#installers)) put the program in one folder and
leave the data directory where it always is, `~/.tau/`. Installing,
upgrading and uninstalling never create, change or remove anything there;
remove `~/.tau` yourself, with Tau stopped, to reset it.

| Platform | Installer | Program folder | Bundled Java | Jar |
|---|---|---|---|---|
| macOS | `tau-<version>-mac-<arch>.dmg` | `/Applications/Tau.app` | `Contents/runtime/Contents/Home/bin/java` | `Contents/app/tau.jar` |
| Windows | `tau-<version>-windows-<arch>.msi` | `C:\Program Files\Tau` (chosen at install) | `runtime\bin\java.exe` | `app\tau.jar` |
| Linux | `tau-<version>-linux-<arch>.deb` | `/opt/tau` | `lib/runtime/bin/java` | `lib/app/tau.jar` |
| Linux | `tau-<version>-linux-<arch>.AppImage` | the AppImage itself | inside the image | inside the image |

`<arch>` is `x64` or `arm64`. To check an installed copy works, run its
launcher with `--self-test` and an empty folder ([LAUNCH.md](LAUNCH.md#self-test)).

The bundled runtime is a reduced Java 25 holding the modules listed in
`packaging/runtime-modules.txt`. It keeps its `java` command because a
[relaunch](LAUNCH.md#relaunch) starts the successor with the same Java as
the running app. Paths into an installed copy, such as an MCP client's
`command` and jar below, use the bundled Java and jar from the table;
an upgrade keeps them. The AppImage has no stable inner path, so point
tools at a separately built `tau.jar` instead.

The installer version is the `pom.xml` version without any suffix after the
numbers (`1.0.0-SNAPSHOT` and `1.0.0-beta.2` both install as 1.0.0, so on
Windows uninstall one beta before installing the next). A release tag sets the
version: the Installers workflow runs `packaging/set-version.sh` with the tag's
version (`v1.0.0` gives 1.0.0, `v1.0.0-beta.1` gives 1.0.0-beta.1), so the jar,
*About* and the installers' file names carry it. macOS refuses a version
starting with 0, so a 0.x version would show there as 1.x.

Installers are signed when the secrets of the repository's protected
`release` environment allow, which only a `v*` tag's run can use: on macOS a
Developer ID certificate, notarised and stapled (`MACOS_CERTIFICATE_P12`,
`MACOS_CERTIFICATE_PASSWORD`, `MACOS_SIGNING_IDENTITY`, `APPLE_ID`,
`APPLE_TEAM_ID`, `APPLE_APP_PASSWORD`); on Windows, Microsoft Artifact Signing
(`AZURE_TENANT_ID`, `AZURE_CLIENT_ID`, `AZURE_CLIENT_SECRET`,
`ARTIFACT_SIGNING_ENDPOINT`, `ARTIFACT_SIGNING_ACCOUNT`,
`ARTIFACT_SIGNING_PROFILE`) or else a certificate file
(`WINDOWS_CERTIFICATE_PFX`, `WINDOWS_CERTIFICATE_PASSWORD`). A `v*` tag's
run without them fails and drafts no release. Every run that isn't on a `v*`
tag builds unsigned installers, marked UNSIGNED in its log, and the systems
warn on their first launch. Every installer carries the τ character from
this repository's `character/` directory, signed or not
([CHARACTER.md](CHARACTER.md#builds)).

A `v*` tag's run also gathers every installer, the jar as
`tau-<version>.jar` and one `SHA256SUMS.txt` into a draft GitHub release,
titled *Tau by Covia* and the version, which a maintainer publishes
([RELEASE.md](RELEASE.md)). To check a download, run
`shasum -a 256 -c SHA256SUMS.txt --ignore-missing` on macOS or
`sha256sum -c SHA256SUMS.txt --ignore-missing` on Linux in the folder
holding both.

## Selecting an existing installation

Tau defaults to `~/.tau`, `code/tau`, `target/tau.jar` and agent id `Tau`.
It does not automatically move or rewrite an installation. To keep an existing
data directory, pass its `config.json` explicitly to `tau.jar`; to move it,
stop the app first and move the whole directory together. Check any absolute
store, file-root and project paths in configuration and saved file roots.

Set `chat.agentId` explicitly to the existing assistant's id before starting
if it is not `Tau`. Configured names and prompts are kept as supplied. Shipped
skills live at `v/skills/tau`, the app context load is `tau-context`, and the
default Claude Code project and Discord bot id are `tau`. Adjust stored pins,
agent configuration and integration records as needed; delete an old Discord
bot through its adapter before creating a replacement to avoid two connections.
Update launch commands, MCP configuration and any sign-in entry to name
`tau.jar`. The improvement scripts use `TAU_HOME` for a non-default directory
and `MAIN_AGENT` for a non-default assistant id.

Existing operation addresses and MCP tool names remain available alongside
the new `v/ops/tau` paths and `tau_` tool names
([ARCHITECTURE.md](ARCHITECTURE.md#operation-addresses)); the encrypted-store
key derivation is also unchanged ([SECURITY.md](SECURITY.md)).

## Moving an older install to `~/.tau`

Builds from before the rename kept their data in `~/.brightside`
(`%USERPROFILE%\.brightside` on Windows). Opened on a computer with that folder
and no install of its own, Tau offers to bring it over before first-run setup:

- **Bring it over** copies the folder to `~/.tau`, points any path into the old
  folder in `config.json`, `file-roots.json` and `prefs.properties` at the new
  one, and only then renames the original to `~/.brightside-before-tau`, which
  is the way back. Tau then asks for the same passphrase as before; the
  recovery phrase is unchanged. If `~/.tau` holds a setup that was never
  finished, that is set aside as `~/.tau-before-move`.
- **Start fresh** goes on to first-run setup with a new identity and leaves the
  old folder alone. Once that setup is finished, Tau doesn't offer again.
- **Quit** changes nothing, and Tau asks again next time.

Nothing is touched until you choose, and a copy that can't be made or is
stopped part way leaves the old folder as it was. Tau checks that the copy is
complete before using it. It says why when the old build is still running,
another Tau is already bringing the data over, the disk has too little room for
the copy, or the old `config.json` keeps the store outside the folder. An empty
`~/.tau-moving.lock` stays behind; it is what keeps two copies of Tau from
doing this at once. A launch with `--unlock` has
nobody to ask, so it only says that the folder is there. Code: `OlderFolder`.

**On Windows, if the old build started at sign-in**, turn its entry off in Task
Manager → Startup apps. Tau only ever changes its own entry
([LAUNCH.md](LAUNCH.md#starting-at-windows-sign-in)).

**By hand**, for a store kept elsewhere or when `~/.tau` is already in use: quit
the old build completely, copy `~/.brightside` to `~/.brightside-before-tau`,
rename any `~/.tau` aside, never merging two data folders, and rename
`~/.brightside` to `~/.tau` before opening Tau. Then correct any path in its
`config.json` that names the old folder.

Either way, before Tau first opens the store it takes a snapshot into
`backups/` ([SECURITY.md](SECURITY.md#backups)).

After the first open, check:

- **The assistant.** It keeps its old id, `Brightside`, whether or not
  `chat.agentId` in the older `config.json` names it. Leave that as it is:
  changing it makes a new, empty assistant beside the old one.
- **Tools connected from outside**, such as Claude Code or Claude Desktop: point
  any configuration that names the old folder at `~/.tau`, for example
  `~/.tau/tool-token.json`, and check each on *Settings → Access*.
- **Other agents.** Ask your assistant to have Eir bring the ones you made up
  to date, so that they use this build's skills and instructions
  ([EIR.md](EIR.md)).
- **A Discord bot** the old build ran shows in *Settings → Connections* and
  carries on. Setting one up there replaces it.
- **The model** in Settings → Models: pick and save it again if it is not the
  one you used.
- **Claude Code's project**: Tau's own source is expected at `code/tau`. Rename
  an old `code/brightside` only if it is a clean checkout; otherwise let Tau
  make a fresh one.

**To undo**, quit Tau, set the moved folder aside and put the copy back:

- macOS and Linux: `mv ~/.tau ~/.tau-failed && mv ~/.brightside-before-tau ~/.brightside`
- Windows (PowerShell): `Rename-Item "$env:USERPROFILE\.tau" .tau-failed; Rename-Item "$env:USERPROFILE\.brightside-before-tau" .brightside`

Then open the old build. Always go back to the copy, never to the moved
folder: Tau may have upgraded the store in it, and an older build cannot be
relied on to read it ([LAUNCH.md](LAUNCH.md#opening-a-store-an-older-build-wrote)).
Remove the copy once Tau has run well for a while.

To try the new build on the old folder without moving it, pass its
configuration file instead, as [above](#selecting-an-existing-installation):
`tau ~/.brightside/config.json`. Every plain launch still opens `~/.tau`, so
use this only for a trial.

## The file

```json5
{
  "theme": "dark",                      // or "light"
  "repairStore": true,                  // rebuild the store on launch after a crash

  "venue": {                            // a Covia venue config map
    "name": "Tau",
    "port": 8085
  },

  "chat": {
    "agentId": "Tau",                  // agent in your namespace
    "operation": "v/ops/llmagent/chat", // transition operation
    "llmOperation": "v/models/anthropic/claude-sonnet-5-5",
    "systemPrompt": "You are Tau, ..."
  }
}
```

### `theme`

`"dark"` (default) or `"light"`: the mode to start in, in Tau's own theme for
that mode: Tau Dark (the navy field) or Tau Light (the gold-ground system),
both with Tau's sky accent (#72C0FD, the start of the τ mark's gradient). *Settings → Theme* has the Light/Dark
switch, and under it the themes of that mode on offer: Tau's own first, then
FlatLaf's, the IntelliJ theme pack (Dracula, Nord, One Dark, Solarized, …) and
any `.theme.json` in the same format you drop into `themes/` beside this file
(*Open themes folder* on that page; restart to pick new files up), so each
mode keeps its own theme and the switch flips between them; on Tau's and
FlatLaf's own themes there is an accent colour too (Tau's own, the default, or
Sky, Teal, Leaf, Amber, Rose, or *Custom…*). Choices apply at once and
are remembered in `prefs.properties` (`ui.mode`, which may also be `system`
to follow the operating system's dark or light setting, `ui.theme.dark`,
`ui.theme.light`, and `ui.accent` as `#RRGGBB`), which then take precedence
over this key; delete those lines to return to the file's setting and Tau's
sky. A remembered choice of FlatLaf's plain Dark or Light is kept.
Whatever the theme, Tau's own text colours (secondary text, links and the
accent as text, and its red, green and orange) are made lighter or darker
until they read at WCAG AA (4.5:1) on the theme's background and cards, and
cards and selected rows stay close enough to the background for text to read
on them too. *Higher contrast*, beside the Light/Dark switch and remembered as
`ui.higherContrast`, raises all text to AAA (7:1), in the theme's own controls
as well as Tau's, placeholders to AA, and the borders of fields, buttons and
check boxes to 3:1.

The window's layout is remembered in `prefs.properties` too, all optional:
`ui.shell` (`rail`, the default: the sidebar; or
`classic`: the bottom bar, *Settings → Theme → Layout*), `ui.rail.collapsed`
(the sidebar as icons only, search for *Sidebar*), `ui.density`
(`comfortable` or `compact` rows in tables and lists, *Settings → Theme →
Density*), `ui.window.bounds` and
`ui.window.maximised` (the window's last size and place; without them it
opens at about 1200 × 800), and `ui.peers.examples` (`off` hides the example
homes on the Peers map, *Show examples*). On Linux and macOS,
`ui.developerMenu` (`shown`) adds the Developer menu under *Settings →
Developer → Developer menu*. Its commands are always available through
[Search](NAVIGATION.md#the-top-line), including on Windows.

On macOS the system's Tau menu holds About, Settings… (⌘,) and Quit (⌘Q).
Lock, Hide to tray and Relaunch sit at the foot of File. The system's Hide
owns ⌘H.

The rest of `prefs.properties` is written by Tau as you choose: `ui.homeSteps`
(`shown` shows the steps from Home in every chat, search for *Steps from Home*),
`ui.reveal.<name>` (which folding panels, such as the Jobs timeline, were left
open), `tray.keepOpen`, `startup.takeOver`, `startup.unlock` and
`startup.atSignIn` (*Settings → General → System tray* and *Startup*;
[LAUNCH.md](LAUNCH.md#startup)), and `plan.linked`, `plan.status`,
`plan.keyRotated` and `plan.keyRotating` ([`plan`](#plan)). Other choices made in Settings, such as *Send to the tray
when minimised*, *Read replies aloud*, *Send when I pause* and the kept logins
for local tools, are kept in the venue store instead
([APP_STATE.md](APP_STATE.md)); an older install's copies of them in
`prefs.properties` are moved there at launch.

### `repairStore`

`true` (default): a store that was not closed cleanly (a crash, a power cut,
a launch stopped dead) is rebuilt into a fresh file on the next launch, with
the old file kept beside it as `venue.etch.unclean-<stamp>`; the chat opens
with a note saying so. `false` stops the launch instead, for an owner who
would rather restore a backup by hand. How the repair works is in
[LAUNCH.md](LAUNCH.md).

### `soak`

`false` (default). `true` makes every launch on this file record a soak under
`soak/` beside the store, and `tau --soak-report <data folder>` judges it
([LAUNCH.md](LAUNCH.md#soak-recording)). Meant for a data folder and port kept
for the soak, so the owner's own Tau is never part of it:

```json5
{
  "soak": true,
  "venue": { "name": "Tau soak", "port": 18190 }
}
```

### `venue`

Accepts **any key the Covia venue runtime understands**: `mcp`, `a2a`,
`adapters`, `modules`, `auth`, `store`, `secrets`, and so on. The map is merged
over Tau's defaults recursively: nested maps keep omitted defaults,
while explicit scalar values and lists replace them. For example, changing
`auth.tokenExpiry` preserves `auth.public.enabled: false`; enabling anonymous
access requires setting `auth.public.enabled: true`. New venue options need
no Tau change.

Tau's defaults:

- bind to `127.0.0.1` (loopback only: nothing on your network can reach it);
  the venue also opens IPv6 loopback, `::1`, which is this computer too
- a persistent encrypted store at `~/.tau/venue.etch`, with its identity
  and encryption material injected only into the in-memory venue configuration
- anonymous HTTP and MCP access disabled; local tools must authenticate
- no users created on first sign-in (`users.autoCreate` false, Covia's own
  default): the venue's users are the owner and the users the owner adds, and
  a key that signs its own login is refused. Tau registers its own local
  users (`<venueDID>:u:<name>`) as it first acts for them
  (`EmbeddedVenue.clientAs`). Other tools act through a named token or a
  login the owner makes ([From Claude Code](TOOL_ACCESS.md#from-claude-code)). An owner may
  set `autoCreate` true for local testing; Tau ignores it, with a warning,
  while the venue is bound beyond loopback
- the MCP endpoint enabled at `http://127.0.0.1:8085/mcp` and the A2A endpoints enabled at `http://127.0.0.1:8085/a2a` and `/a2a/<ownerDID>/g/<agentId>`
- `maxToolIterations` 1000, so an agent's turn is not cut off after Covia's
  default of 30 tool calls
- `corsOrigins` `"loopback"`: a browser page may call the venue only from
  this computer (any localhost port); add an origin here to allow one more
- `logging.audit` and `logging.access` on: Covia's audit trail (sign-ins,
  refusals, token issue, secret writes) goes to `logs/audit.log` and one line
  per HTTP request to `logs/access.log`, so a connection from another tool
  leaves a record; neither holds request bodies or query strings
- `adapters.token.keepRawTokens` true, so the venue keeps each named token's
  key sealed and *Settings → Access* can show it again; set it false and a key
  is shown only when it is made or replaced

### Convex peer

`venue.adapters.convex.peer` selects the peer for Convex queries and
transactions, including treasury payments. It defaults to Covia's public
Convex peer. A treasury account or request may name that same peer; a
different peer is refused unless the owner enables
`venue.adapters.convex.anyPeer`. Relayed peers also pass Covia's outbound
host policy (`venue.adapters.http.allowedHosts`). For one local or private
network, configure its peer directly.

### `chat`

Describes the agent the window talks to. The agent is created on first use and
its configuration re-applied before the first message of each run.
Conversation history is kept across restarts and configuration changes.
Startup can submit separate work for the gods ([LAUNCH.md](LAUNCH.md#the-startup-pass)).

| Key | Meaning |
|---|---|
| `agentId` | The agent's id under your namespace: `<venueDID>:u:<name>/g/<agentId>`. Fresh and implicit defaults are described in [Agent identity](IDENTITY.md#agent-identity). |
| `operation` | The transition operation driving each turn. Default `v/ops/llmagent/chat`. |
| `llmOperation` | The model operation. Default `v/models/anthropic/claude-sonnet-5-5`. A model saved under *Settings → Models* is kept in the venue store and takes precedence over this key. OpenRouter and Ollama serve more models than the venue catalogues: `v/models/openrouter/<vendor>/<model>` or `v/models/ollama/<model>` names any of them, and one the catalogue lacks runs through the provider's own operation with that model. |
| `systemPrompt` | The assistant's identity, role and tone; absent, the default persona under the name the app shows for the assistant, not its `agentId`. Dynamic owner/model context comes from Tau's read-only context operation; task detail belongs in on-demand skills. |

A reply has no time limit. A turn takes as long as its model and tool calls
take: the venue bounds each model call, and Tau lets each tool call run
for up to an hour, so delegated work such as a Claude Code turn comes back with
its result. After eight seconds the reply's progress bubble shows how long
the reply has taken, and after twenty a stop control, which asks what to stop.
*Stop waiting* cancels the chat job: you can carry on at once, the assistant's
work runs on, and anything it finishes appears in the conversation. *Stop the
assistant* also ends what the agent is doing now, in every conversation, and
frees it for your next message.

Once a tool call has run for ten seconds, the bubble gives it a row of its own
under a hairline: the step's name, or *This step* when the line above already
names it, with the tool's own name in its tooltip, and how long the step has
been running. The line above keeps the reply's time, and the stop control
shows from then on. In a narrow chat the step's name is cut short first, so
its time and Stop step stay whole.

When the venue names the call's job on its live events, the row also offers
*Stop step*. It ends that call alone, with no question asked: Tau cancels
the call's job as you ([JOBS.md](JOBS.md#actions)), the assistant goes on
without its result, and the step then reads *Stopped*
([DESIGN.md](DESIGN.md#the-assistant)). The button reads *Stopping…* until
the call returns; if the stop fails, the chat says so and the button comes
back. The venue does not name the job yet
([covia#778](https://github.com/covia-ai/covia/issues/778)), so Stop step does
not show for now.

### `plan`

The paid plan: models included through the plan service, beside your own keys.
Off unless `enabled` is true. While it is off Tau shows nothing of the plan and
never contacts the plan service; with it on and no plan linked, it still makes
no call until you start a sign-up.

| Key | Meaning |
|---|---|
| `enabled` | Whether Settings → Plan, the picker's included entry, and refusal cards exist. Default `false`. |
| `url` | The plan service, for its signed calls and the included-model route. Default `https://plan.covia.ai`. It must be `https`, or plain `http` to this computer (`localhost`, `127.0.0.1`, `[::1]`) for a local service; any other `http` url leaves the plan off and logs why. |
| `siteUrl` | The site. Every page Tau opens for the plan, other than the sign-up page and the billing page the service hands back, is a `{siteUrl}/app/...` link (`plan`, `upgrade`, `account`, `plan-data`). Default `https://tau.covia.ai`. |
| `name` | The plan's name as shown before the service is reached. Default `Tau Plus`. |

A plan service on this computer, for a local test, also needs `localhost` in
`venue.adapters.http.allowedHosts`: the venue refuses model calls to this
computer's own addresses unless that list names the host.

How it works:

- **Sign-up.** Settings → Plan → **Get …** makes a call signed with the
  Home's venue key (an EdDSA JWT whose subject is your Agent ID, bound to the
  method, path, and body) and opens the service's sign-up page, which shows
  the same six-character code and fingerprint as Tau. Payment happens in the
  browser; no card detail reaches Tau. Tau checks every three seconds, for
  up to fifteen minutes, and the page says so while the service cannot be
  reached. When Tau stops waiting (the code expired, or the fifteen minutes
  passed) it never says what was charged: a checkout stays open at the
  service for thirty minutes after its code expires and can still be paid,
  so Tau looks once for a plan (as **I already have a plan** does) and links
  it if there is one. With none, it says how to finish linking if you paid.
- **The plan key.** On payment the service hands over a key once. Tau keeps
  it as the encrypted secret `TAU_PLAN_KEY`; it never appears in the
  configuration or the prefs. **I already have a plan** fetches a fresh key
  (after a reinstall, say), and the old one stops.
- **Daily rotation.** While Tau runs it replaces the plan key once it is 20
  hours old, looking every hour, so a copy taken off this computer stops
  working within a day of Tau running (a key copied while Tau was closed
  stops at the first rotation after it starts). The service itself refuses
  a key older than a day for model calls, the models list, and the plan's
  settings, with `plan_key_expired`; a computer that slept past its renewal
  meets that on its first call, and Tau renews the key at once (the key can
  still be rotated, since the rotation is signed by the Home), shows a card
  saying to send the message again, and leaves no Inbox note. It asks the service for a
  new key with a call signed by the Home and the key it holds, stores the new
  key, and uses it from then on; the old key keeps working for the service's
  five minutes of overlap, so calls already under way finish. An answer that
  never arrives is asked for again at once with the same key. A key that
  could not be stored leaves the old one in use, and Tau tries again every
  minute while the overlap lasts. Should the old key stop before a new one is
  kept, Tau restores the plan with a signed call, as **I already have a
  plan** does, at the next check or as soon as a call is refused; a restore
  that cannot reach the service leaves the plan linked, shown offline, and is
  tried again, so a rotation never asks you to link again. An ended plan's
  key is not rotated on the timer. **Rotate now** under *Details* rotates at
  once in the same way. The time of the last rotation is kept in the prefs as
  `plan.keyRotated`, and `plan.keyRotating` holds when a rotation that has
  not kept its key yet asked for it.
- **Agreed, not built yet: identity tokens in place of the plan key.** Tau is
  self-sovereign, so it will sign in to the plan service with identity tokens
  it writes itself, signed with the Home's key and addressed to that service
  alone. Each token has a scope: `model/use` for model calls, or `plan/manage`
  for the plan, its settings and billing. Only the model token is stored, so a
  copied one can't reach billing or raise a limit. The plan key, its daily
  rotation and *Rotate now* go, and Tau writes the next token by itself before
  the current one runs out. You will choose how long the model token lasts with
  `plan.tokenHours` (1 to 24, proposed default 24); the service refuses a token
  that lasts longer than a day. A copied token works until it expires.
  Do not extend the key's rotation in the meantime.
- **Included models** are named `v/models/included/<vendor>/<model>`. An
  agent on one runs through `v/ops/langchain/openrouter` with `url` set to
  `{url}/v1` and `apiKey` set to `s/TAU_PLAN_KEY`, so every request passes
  the service's checks. Choosing any other model clears that `url` and key
  from the agent. The model picker lists them as their own entry, *Included
  with your plan*, in its provider list; *Settings → Models* gives them a
  group of that name below your own providers, with one choice in force
  across the two, and no key field for an included model. *New agent* offers
  them too while a plan is linked and working, and its note then says the
  agent uses a model included with your plan. Without a working plan
  *Settings → Models* shows one row in the group that opens Settings → Plan,
  and *New agent* offers none.
- **What is kept locally.** The key (encrypted) and the last plan status, in
  `prefs.properties`, to draw the screen offline. The status is display only:
  the service enforces every limit. When the service is out of reach, busy,
  or at fault, Settings → Plan shows the cached status as offline.
- **Settings → Plan keeps itself current.** While the page is on screen it
  reads the plan at once and every ten seconds, so a change made in the
  browser (a cancel, a card fixed, a plan paid for) shows by itself; a read
  that finds nothing new, or finds the service still out of reach or busy,
  redraws nothing. An ended plan says the day it
  ended, from the service's `endedAt`; from a service without it, the
  period's end once that has passed, and otherwise no date.
- **Settings → Plan after a failure** says which it was, by status and
  code: out of reach, busy, a fault on the service, or this computer's clock
  (a refused signature, which never shows the link as stopped; only a
  refused key does). A past-due plan beyond its grace, or with no date,
  reads as paused. The operator's stop switch has its own line. **Manage
  billing** that cannot open says so in Tau, in Settings and on the card,
  and never falls back to the site's account page; a sign-up that cannot
  reach the service says so instead of opening the site. Unlinking while
  the service is away still unlinks this computer, and the page says the
  old key stops when this computer is next linked.
- **Refusals.** A request the plan refuses (limit reached, model not
  included, plan paused, plan ended, or key revoked) is refused before anything is
  sent to the model, and the chat says so with a next step. The card is drawn
  from the plan's status as Tau last read it and drawn again when the
  service's fresh status comes back. Today's limit resets at 00:00 UTC, shown
  as a time today or tomorrow where you are; **Raise today's limit** is
  offered only when today's limit is set below the default, and once raised
  the card says to send the message again. An ended plan offers **Get …**
  and your own keys, never billing. The operator's stop switch (the
  service's `serviceStopped`) has its own card with only your own keys, so
  it never reads as a billing problem. An included model on a computer with
  no plan key says so and offers **Link again**.
- **The provider's own account.** When the provider refuses the service's
  own account, the service answers `503 plan_upstream_unavailable`, never
  charged, and the card says the problem is on Covia's side. On an included
  model Tau never uses the key or credit wording for a failure with no plan
  code: a provider `401` or `402` gets the same card. A moderation refusal or
  a context that is too long keeps the chat's usual problem.
- **Answers.** Each answer from the service, headers and body, has to come
  within twenty seconds, and Tau reads at most a megabyte of it. A late
  answer counts as the service being unreachable; a longer one is an answer
  Tau can't read.
- **A busy or unreachable service.** A busy service answers `429
  plan_rate_limited`, also before anything is sent, and the chat shows a
  card saying the service is busy and to try again in a moment; `402` stays
  for billing. A fault in the service (`plan_unavailable`) gets a card that
  makes no claim about what was sent, since it may come after forwarding.
  When Tau cannot connect to the service at all on an included model, a
  card says so; the same failure on your own OpenRouter key keeps the
  chat's usual problem. A reply that did not come in time on an included
  model gets the fault's card, since a connect timeout and a reply that
  never came read the same. Whether the chat is on an included model is
  read from the open chat's agent. Each card offers your own keys as the
  next step.

## Model API keys

The default model operation needs a provider key. Enter it under
*Settings → Models*, which opens after first-run setup. It is written to the
encrypted secret stores on the venue (yours and the operator's, so your agents
and the gods each resolve their own copy) and takes effect immediately.

The process environment is a second source for the gods only. Covia reads a
secret from the environment only for the venue principal, whose agents are the
gods ([GODS.md](GODS.md)), and only when the venue's own store holds no secret
of that name. So `ANTHROPIC_API_KEY` set before launching reaches Odin and the
other gods until a key is saved in *Settings → Models*. Your assistant and your
other agents resolve keys from your own store alone, so they still need the key
entered in the app, and *Settings → Models* shows no key until it is. When
your assistant has no Anthropic key and `ANTHROPIC_API_KEY` is set, its failed
reply says that the environment key reaches only Tau's own helpers.

Each user's agents resolve that user's key (`s/ANTHROPIC_API_KEY` from their
own store), so different users on the venue can use different keys; manage
yours under *Settings → Secrets*. Do not put API keys in `config.json`.

For an offline smoke test with no key at all, set:

```json5
"chat": { "llmOperation": "v/test/ops/llm" }
```

This is the venue's echo test LLM. The app works end to end; the replies are just
echoes.

## Data store space

*Settings → General → Data store* shows how much disk `venue.etch` takes.
The store only grows: a value replaced or deleted stays in the file until the
store is compacted, which keeps everything still in use and drops the rest.
*Compact it the next time Tau starts* asks for that; the next launch
does it before the venue opens, once, and a dialog after start-up says what
the store held before and after. Clear the box to withdraw it. Nothing compacts the store
unasked. Why it waits for a start is in [LAUNCH.md](LAUNCH.md#compacting-the-store).

The same section lists the files kept from earlier repairs, when there are
any, and *Remove kept files…* deletes them after asking; keep them if
anything has seemed missing since a repair. *Back up now* copies the store,
and what opening it needs, into a snapshot under `backups/` and says where;
the passphrase and access tokens are never copied. *Delete backups…*
removes every snapshot after asking; each opens with the passphrase it was
taken with, so delete them after setting a new one
([SECURITY.md](SECURITY.md#backups)).

Odin can do both for the owner's assistants through `v/ops/tau/storage`
([ODIN.md](ODIN.md)); his judgement puts anything hard to undo, such as
removing the kept files, to the owner first.

## Reading the web

Tau's web reading ([SKILLS.md](SKILLS.md#reading-the-web)) takes three optional
settings under `venue.adapters.tauweb`. The trusted sites are also on
*Settings → Connections → Web reading* ([CONNECTIONS.md](CONNECTIONS.md#web-reading)),
and search itself is set up by adding a Tavily or Exa key on the Connections
screen ([CONNECTIONS.md](CONNECTIONS.md#web-search)).

```json
"venue": {
  "adapters": {
    "tauweb": {
      "trustedSites": ["en.wikipedia.org", "docs.python.org"],
      "searchUrl": "https://search.example/rss?q={query}",
      "searchProvider": "exa"
    }
  }
}
```

- `trustedSites`: sites a chat may open without asking even after it has used
  your private data. An entry without a port covers its subdomains too; a
  long or encoded address still asks. None by default. This is the list the
  Web reading tab shows and changes: a site added or removed there is kept in
  `trusted-sites.json` beside this file, which is left as written, and
  applies at once. The list in force is this one, less the sites removed on
  screen, plus those added there; a hand edit here shows on the tab after the
  next start. If `trusted-sites.json` can't be read, no site is trusted until
  it is fixed or removed. An entry many unrelated sites share (`co.uk`,
  `github.io`) is dropped with a warning in the log.
- `searchUrl`: the address a search is sent to when no search provider key is
  connected, with `{query}` where the words go (encoded). It should return
  HTML or an RSS or Atom feed. None by default.
- `searchProvider`: `tavily` or `exa`, the provider used first when keys for
  both are connected. Tavily by default.

With no provider key and no `searchUrl`, search says it isn't set up. The
settings in `config.json` are read when Tau starts; changing the adapter's
configuration while Tau runs does not change the trusted sites, which only
the Web reading tab does.

## Your identity

The name chosen at onboarding has a stable principal slug and an editable
display name. Renaming under *Settings → General → Change name…* keeps the
same data and DID.

*Settings → Identity* shows the user and venue DIDs and public key, offers
passphrase-gated seed export, and switches to the venue operator. The operator
has its own display label. Principal forms and authority are documented in
[IDENTITY.md](IDENTITY.md); runtime details are under General → About.

## Files and personal drives

The **Files** tab browses the running installation's folders and the acting
user's personal drives. The sidebar groups them into an expandable directory
tree; folders load on demand, and a folder gains its arrow once it has been
opened and found to hold folders. Select a directory in the tree or double-click
one in the contents view (Enter works too). The breadcrumbs at the top lead to
each folder above, Up (Alt+Up) to the one it is in, and Back to the last place
you were ([NAVIGATION.md](NAVIGATION.md)). The filter searches names in the current folder.

Select a file for details and a literal UTF-8 text preview, limited to the
first 64 KiB; select several with Ctrl or Shift and the preview says what they
come to. The preview sits beside the contents in wide windows and below
them in narrow ones; its eye button hides it to make more room. Very small
windows show the directory or the preview, switched with the eye button.
Refresh (F5)
re-reads storage, restoring the open tree branches and current location.
Browsing creates no jobs or model calls and performs no background scan.

Right-click a file or folder to open it, show it in the system's file
manager, save a copy, rename it (F2) or delete it (Delete). Right-click
elsewhere in a folder, or a folder in the sidebar, to make a folder
(Ctrl+Shift+N) or add files. Opening a file in its own app and showing it in
the file manager are offered for folders on this computer; a personal drive's
files are saved out instead. Drag items onto a folder in the list or the
sidebar: within one place a drag moves them, or copies with Ctrl held, and
between places it copies. Files and folders dropped in from the computer are
copied in; the originals stay. Nothing is replaced: a copy takes the next free
name, such as `report (2).pdf`. Each change runs as one of your file
operations, so it leaves a job, and a folder copy leaves one for each folder
and file in it. Deleting is permanent, with no bin. A read-only folder offers
no changes. Dragging out of the app and archive browsing are outside the
browser's scope.

The places files live are managed in the same screen. The **+** beside
Locations adds one of two kinds:

- **A folder on this computer** is a named directory available through the
  assistant's file tools. Choose a folder, give it a short name, and choose
  read-only or writable access. Right-click a folder in Locations to change its
  access or remove it from Tau; removing it takes away file-tool access,
  but does not delete its files or change other integrations, such as a Claude
  Code project using that directory.
- **A personal drive** is one of the acting user's DLFS drives, stored in the
  encrypted venue store. Name it and it opens at once; the assistant's DLFS
  skill can use it straight away. A user without any drives receives a
  `personal` drive when first opened. Setup is remembered, so later launches do
  not recreate an absent drive. Existing drives are kept.

Folder roots are installation-wide, while drives belong to the acting user
and are shared by that user's agents. Folder edits are saved in
`file-roots.json`, leaving comments and other configuration in `config.json`
intact. These overrides replace individual roots under `venue.file.roots`; a
null entry suppresses a root, including a built-in default. Adding, changing or
removing a folder applies at once: Tau saves it, then gives the running file
adapter the resulting roots through Covia's runtime adapter configuration, so
assistants can use a new folder in their next request. At launch the venue
reads the same overrides from `file-roots.json`.

Drive deletion is not offered yet.

## Schedule

*Settings → Schedule* lists what is set to run on its own: the reminders,
routines and check-ins that you, your assistant or any of your agents
scheduled through the venue's scheduler (the `automation` skill), soonest
first. A summary at the top says what is next, how many events repeat, and
whether any tracked run failed, is waiting for you or is still going. Each
event's card shows when it runs next, counting down while the page is open,
how often it repeats, and how its last run went. A tracked run that fired but
never started says *Couldn't start* and counts as a failure: the scheduler
keeps no record of such a fire
([covia#639](https://github.com/covia-ai/covia/issues/639)). A run still
going says how long it has been queued or running. Click a card for the
operation, input, exact times, history setting, last job and any error.
The details and the card's menu can both open the [last job](JOBS.md#the-detail)
by id and the conversation when the record names an agent and session.
They also let you copy the operation reference. Switching principals clears
the cards and discards outstanding reads and action results.

*New…* schedules any operation by reference, with a JSON5 input, a first run
and an optional repeat; an operation that doesn't resolve is refused there
rather than failing when it fires. *Run now* fires an event straight away; a
repeating one stays on its schedule. *Cancel* stops it for good, and asks
first. Right-click a card for these and more: *New from this…* starts a new
event with the same operation, input and timing, and the operation, handle,
last job and error can each be copied. An event can't be edited in place:
cancel it and schedule again.

Scheduling, running and cancelling each leave a job record; looking at the
page does not. Acting as the venue operator shows and manages the venue's own
schedule instead.

## Jobs

*Jobs* (in the sidebar, and in Settings) lists everything that has run or is running for the acting
principal: chats, agent tasks, scheduled runs, tool calls that were kept,
anything run through the venue. The newest are first. Filter by how a job
stands (all statuses, or one of active, waiting on you, failed, timed out,
completed and cancelled), by who started it (anyone, you, your agents, or
others acting for you, such as the gods) and by when (today, this week, the
default, or all time). A scheduled run counts as whoever scheduled it.

Above the list, *Show timeline* opens a timeline that draws the jobs as
bars in lanes: one for each agent, then you, then everyone else, across the
last hour, the last two hours, today, or just the span the jobs shown take
(*Fit*). Clicking a bar selects its job in the list, and the timeline stays
open or closed as you left it. How the page works is in [JOBS.md](JOBS.md).

Each row shows the job's status, what it was for, what it ran, who started it,
when, and for how long. Select one to act on it from the bar below the list,
or right-click it: pause or resume it where the work supports that, cancel it,
send it a message (an answer it asked for, or a word for the agent running
it), open the agent conversation it worked in, or copy its id or error.
Double-click a job, or press Enter, for its detail: every field of its record,
with its input, output, error and history in full, each copyable, and a link
to the job it ran inside. Back and the breadcrumbs lead out of it. Looking
leaves no job record; each action leaves one.

## Secrets

*Settings → Secrets* lists the acting user's encrypted secret store on the
venue: the values operations resolve as `s/<name>`: your provider API keys,
the Moltbook API key and the Discord bot token live here, alongside anything
stored with `secret:set`.
Names are listed openly; add or replace a value by name, or forget one. A
value is shown behind the vault-passphrase gate for that sitting. If the
passphrase is remembered on this computer, the gate opens without asking,
as it does for the primary seed. Acting as the
venue operator (Identity → switch user) shows the operator's store instead.

## Developer

*Settings → Developer* gathers what a developer needs in one place: the
venue's address, what it is bound to, its adapters and their status, and the
Tau and Covia versions; the settings file, with *Open settings file* and
*Open logs folder*; the log itself, with a level (All, INFO, WARN, ERROR) and a
text filter; *Show raw context* (what the model receives for the chat on
screen); and *Open dashboard*. The command palette keeps its own entries for
these.

*Copy diagnostics* copies a report for a bug: the versions, the platform, the
safe-defaults posture (the venue's binding, anonymous access, users created on
first sign-in, logins kept for local tools, a remembered passphrase, sealed
token keys, the audit logs), the adapters, and the last 200 log lines.
`Diagnostics.redact` takes out anything shaped like a key, a token, a signed
login, a seed, a passphrase, or an email address, the caller's list of rights
from a refusal, and the home folder, and a test seeds each shape into a log to
check that none survives.

## Environment variables

| Variable | Effect |
|---|---|
| `ANTHROPIC_API_KEY` | Key for the default model operation, for the gods only, and only while the venue's own store has none ([Model API keys](#model-api-keys)). Your assistant needs the key entered in *Settings → Models*. |
| `TAU_NO_TRAY=1` | Skip the system tray; closing the window quits. |
| `OLLAMA_BASE_URL` | Where Ollama answers, when `venue.adapters.langchain.ollamaUrl` does not say; without either, Ollama's default on this computer ([PRIVACY-ON-YOUR-MACHINE.md](PRIVACY-ON-YOUR-MACHINE.md)). |
| `TAU_MCP_TOKEN` | A named token's key for the `--mcp-stdio` bridge, which then sends it instead of the local login in `tool-token.json` (what *Connect a tool* writes for stdio clients); also an optional home for the token a `.mcp.json` can reference as `${TAU_MCP_TOKEN}` instead of embedding it. |
| `TAU_CHARACTER_DIR` | The directory holding the character's art pack (or the system property `tau.character.dir`); without one, the pack in `<data folder>/character/` (which Settings → Theme → Add character pack… fills), and without that the pack an installed release carries beside its jar; with none, the τ glyph stands in. See [CHARACTER.md](CHARACTER.md). |

*Settings → Theme → Motion* sets how much the character moves: *Match the
system*, *Full*, *Reduced*, or *Off*, kept as `ui.motion` in
`prefs.properties`. A level overrides the operating system's own setting. The
system property `tau.motion` (`full`, `reduced`, or `off`) wins over both.
