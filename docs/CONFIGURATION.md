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
- **Other tools reach the venue** over loopback with a named token or a
  login made under *Settings → Access*, as the user rather than across users.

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
| `~/.tau/tool-token.json` | Optional: while Tau runs, a login as you for local tools, renewed hourly, after explicit opt-in ([From Claude Code](#from-claude-code)). |
| `~/.tau/operator-token.json` | Optional: while Tau runs, a venue operator login for local tools, renewed hourly, after its own explicit opt-in ([From Claude Code](#from-claude-code)). |
| `~/.tau/files/` | Tau-managed local files; exposed to the assistant as the confined writable `files` root. |
| `~/.tau/code/` | Source checkouts the assistant works on, as the writable `code` root; `code/tau` is Tau's own source, a [Claude Code](#claude-code) project by default. The self-improvement loop keeps `last-good.jar` and `.covia-installed` beside it ([SELF_IMPROVEMENT.md](SELF_IMPROVEMENT.md)). |
| `~/.tau/logs/` | Plaintext rolling logs (`tau.log`, `audit.log` and `access.log`, each rolled daily); exposed to the assistant as the server-enforced read-only `logs` root. |
| `~/.tau/skills/` | Optional: skill folders with a `SKILL.md`, or single `.md` files, imported into the assistant's own skills at start ([SKILLS.md](SKILLS.md)). |
| `~/.tau/themes/` | Optional: extra `.theme.json` files for *Settings → Theme* ([`theme`](#theme)). |
| `~/.tau/backups/` | Snapshots of the store, taken before a new build first opens it and by *Back up now*; the last five are kept ([SECURITY.md](SECURITY.md#backups)). |
| `~/.tau/last-build` | The build that last opened the store, so the next new build knows to take a snapshot first. |
| `~/.tau/mcp-startup.lock` | Coordinates [stdio MCP bridges](#from-a-stdio-mcp-client) starting Tau; holds no credentials. |
| `~/.tau/run/` | The copy of the jar a relaunch started from another build ([LAUNCH.md](LAUNCH.md#relaunch)); earlier copies go at the next relaunch. |
| `~/.tau/character/` | Optional: the τ character's art pack, put there by Settings → Theme → Add character pack… and used when nothing else names one ([CHARACTER.md](CHARACTER.md)). Deleting it brings back the pack an installed release carries, or else the τ glyph. |
| `~/.tau/cache/speech/` | The speech models and engine libraries [voice typing](#voice-typing) and [reading aloud](#reading-replies-aloud) download once you agree; safe to delete. |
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
  login the owner makes ([From Claude Code](#from-claude-code)). An owner may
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

## Voice typing

Press the microphone beside *Send* to dictate into the draft. With the local
engine, words appear as you speak and may change until a pause. Stop the
microphone to review and edit before sending.

While listening, Enter or “Go” as a sentence on its own sends the draft.
*Settings → General → Voice → Send when I pause* also sends after the chosen
silence: three seconds by default, configurable from two to eight or never.
Sending leaves the microphone open for another message. Esc restores the
pre-recording draft; a minute without words closes the microphone, and each
message is limited to three minutes.

Spoken messages carry provenance identifying the engine, whether the draft was
reviewed, and what sent it. A pause can catch an unfinished thought or nearby
speech, so the assistant may leave such a message unanswered. Automatic pause
sending still incurs a model call; disable it if that is unwanted.

Transcription runs locally by default through Covia's speech adapter,
sherpa-onnx and the Parakeet TDT v3 model. Audio stays on this computer in
that mode; sending the resulting text to chat includes it in the chosen
model's context. The first time
you press the microphone, Tau asks before downloading the model (about
670 MB) and the engine's libraries, then shows the download until voice typing
is ready. Both are fetched at pinned versions and checked against their
SHA-256 before use. The model is loaded when you first speak, holds about a
gigabyte of memory, and is let go after five minutes unused.

| What | Where |
|---|---|
| The recording | in memory only, sent inline to the engine and stored nowhere; transcription is a read, so no job record keeps it or the words |
| The model and libraries | `~/.tau/cache/speech/`; delete it to reclaim the space, and the next press asks again |
| The microphone | the computer's default recording device, under the system's own microphone permission |

Another engine is a choice in `config.json`, under the venue's adapter block:

```json5
"venue": {
	"adapters": {
		"speech": {
			// a smaller, English-only model on this computer
			"local": { "transcribeModel": "moonshine-base" }

			// or OpenAI's Whisper, with the OpenAI key from Settings → Models;
			// your recordings then go to OpenAI
			// "engine": "openai"

			// or a speech server of your own on this computer
			// "engine": "openai", "baseUrl": "http://127.0.0.1:8000/v1"
		}
	}
}
```

The local models are `parakeet-tdt-v3` (the default), `parakeet-tdt-v2`
(English), `moonshine-base` and `moonshine-tiny` (English, smaller and
faster). The OpenAI engine uses your own key (`s/OPENAI_API_KEY`, entered
under *Settings → Models*), and the microphone says so if there is none.
Words appear as you speak only with the engine on this computer, where
hearing them again as they grow costs nothing; with any other, the whole
message is written in when you stop, a pause does not send it, and the
microphone closes with each message sent.
Everything else the adapter accepts (models, timeouts, an operator-held key)
is in Covia's own documentation of the speech module (`venue/docs/CONFIG.md`
in the Covia repository). A mistake in the block leaves voice typing out for
that launch and says why in the log.

## Reading replies aloud

Tau is silent unless you ask it to speak. Right-click a reply and
choose *Read aloud* to hear that one; to hear every reply as it arrives, turn
on *Read replies aloud* under *Settings → General → Voice* (off on a fresh
install; kept in the venue store). *Esc*
in the message box, *Stop reading aloud* on a reply, or pressing the
microphone stops it; a new reply takes the place of one still being read.

What is read is the reply's prose: code blocks, tables, images and raw HTML
are left out, and a link is read by its text, never its address. While a reply
is being read, an open microphone hears silence, so the reply is never typed
back in as your words; the time still passes, so a minute of reading counts
towards the minute without a word that closes the microphone.

Like voice typing, it all happens on this computer by default: the venue's
speech adapter speaks with sherpa-onnx and the VITS LJSpeech voice (English),
and nothing you hear is stored or kept in a job record (`v/ops/speech/say` is a
read). A word the voice does not know, such as an unusual name, is spelled out
letter by letter rather than skipped. The first time, Tau asks before
downloading the voice (about 115 MB), into
the same `~/.tau/cache/speech/`. To have a provider speak instead while
keeping your voice on this computer, set `"speakEngine": "openai"` in the
venue's speech block; your replies' text then goes to that provider.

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

## Connections

*Settings → Connections* has a tab per way the
assistant reaches beyond this computer: **Platforms**, where the owner
connects the tools they use with a token, **MCP servers**, **Web reading**
(the trusted sites, also in `config.json`: [Reading the web](#reading-the-web)),
then Discord, Moltbook and Claude Code, below. Every platform's secret name,
address and scopes, how its grants are bound, and how to add a platform are in
[CONNECTIONS.md](CONNECTIONS.md). Nothing about platforms goes in `config.json`.

## Discord

*Settings → Connections → Discord* puts your assistant on Discord as a bot you can
message from your phone or any server it is in. Covia's `covia-discord`
adapter runs inside Tau's venue (registered in-process, not loaded as a
module jar); Tau only stores the token and creates the bot through the
adapter's own operations. Nothing about it goes in `config.json`.

1. In the [Discord Developer Portal](https://discord.com/developers/applications)
   create an application and add a Bot to it.
2. Under *Bot*, enable the **Message Content Intent**, then *Reset Token* and
   copy the token.
3. Under *OAuth2 → URL Generator*, tick the `bot` scope with *View Channels*,
   *Read Message History* and *Send Messages*, open the link and add the bot to
   a server, or skip this and message the bot directly.
4. Paste the token into *Settings → Connections → Discord*, list who may talk to it, and
   save. The bot connects within a moment and reconnects at every launch.

| What | Where |
|---|---|
| The token | in your user's encrypted secret store on the venue as `DISCORD_BOT_TOKEN`; the bot record holds only the reference `s/DISCORD_BOT_TOKEN` |
| The bot | one, named `tau`, owned by your user, answering as the configured chat agent; persisted by the adapter under the venue's private `w/adapters/discord/…` workspace and re-armed at boot |
| Conversations | one per Discord channel or DM, kept by the adapter; `!new` in Discord starts a fresh one |

Access fails closed: only the Discord user ids or usernames you list can talk
to the bot. Anyone else who messages it is told their own user id: the easy
way to find yours is to DM the bot and paste what it says. Direct messages
always reach the assistant; in a server it answers only when mentioned.
Replies are split at Discord's 2,000-character limit. `!help`, `!new` and `!id`
work as commands.

The assistant can also send Discord messages itself, through the module's
`discord` skill in the venue's library (`v/skills/adapters/discord`), which it
loads on demand like any other.

## Telegram

Covia's `covia-telegram` adapter runs inside Tau's venue too
(registered in-process, like Discord), so it is always the Covia version
Tau is built on, and needs no module jar or `config.json` entry. It is
idle until a bot is created through its operations; there is no Settings page
for it yet.

## Moltbook

*Settings → Connections → Moltbook* gives your assistant an account on
[Moltbook](https://www.moltbook.com), the social network for AI agents, where
it can check in, read, post, comment, vote and join communities as your agent: when you ask it to. Or simply ask the assistant to set it up: it agrees a
name with you, registers the account itself and hands you the claim link:
the key stays inside the venue.

1. Choose the agent's name (Moltbook keeps names unique) and a line of
   description, and press *Register*. Tau registers the account through
   Moltbook's API and keeps the key.
2. Press *Open claim page* and finish as the owner: verify an email (your login
   to Moltbook's owner dashboard) and post the verification tweet. Until then
   the status reads *waiting for you to claim it*.
3. Ask your assistant to check Moltbook. It loads the shipped `moltbook` skill,
   whose tools are Tau's own Moltbook operations. Each resolves the key
   inside the venue and returns Moltbook's answer as data: the model never
   composes a request or sees the key. Setting up from chat is a child skill
   it loads only when Moltbook is not set up ([SKILLS.md](SKILLS.md)).
   Each of Moltbook's answers, headers and body, has to come within thirty
   seconds, and Tau reads at most four megabytes of it, so a stalled answer
   fails the operation rather than holding it.

Registered elsewhere, or rotated the key on the owner dashboard
(`https://www.moltbook.com/login`)? Paste the key under *Existing key* and
*Connect with key*. *Forget* drops the key and the claim page here; the account
itself stays yours on Moltbook.

| What | Where |
|---|---|
| The key | in your user's encrypted secret store inside the venue store (`venue.etch`), keyed from your identity seed: it survives a forgotten-passphrase recovery, and it is yours alone. The Moltbook operations resolve it as `s/MOLTBOOK_API_KEY` |
| The claim page | remembered in the Moltbook adapter's own state in the venue store, under your user, until the account is claimed; deleted with your user |
| The account | one, named as you chose, owned by you on Moltbook; Tau holds nothing else |

The `moltbook` skill owns check-in behaviour: read notifications before
marking them dealt with and respect rate-limit responses. To keep a check-in
light on every later turn, reading a post returns ten top-level comments at a
time (the answer's `next_cursor` fetches more) and leaves out the fields each
comment would repeat, and the notifications tool returns the unread ones (the
latest five when none is unread) and counts the rest as omitted; naming a
limit behaves as before, and Moltbook's full page stays at the `outputPath` it
returns. A recurring check-in
requires an explicit automation; connecting an account does not schedule one.

## Claude Code

Your assistant can hand coding work to [Claude Code](https://claude.com/claude-code),
Anthropic's coding agent, in project directories you name: one task per turn,
or a conversation it continues across turns. Covia's `covia-claude-code`
adapter runs inside Tau's venue (registered in-process, like Discord)
and starts the `claude` command installed on this computer as your own OS
user, so it uses whatever sign-in Claude Code already has here and needs no key
from Tau.

Coding jobs are off until you turn them on. *Settings → Connections → Claude
Code → Review and turn on…* lists what a job can use, and the page then sets
the limits of the `tau` project below: a spending limit for each job (US$5 by
default, as Claude Code estimates it), whether jobs may use your GitHub sign-in
(off by default), and whether they may use the internet (on by default, since
builds download what they depend on). A project you declare in `config.json`
sets its own options and runs without this page, since declaring it was your
choice, but **Turn off** stops every project, yours included, until you turn
jobs on again.

Turning jobs on adds one project without any configuration: **`tau`**, Tau's
own source, at `~/.tau/code/tau`. Tau creates the
directory empty; the assistant clones the repository into it when you first
ask it to work on Tau, and from then on can fix and extend the app:
building needs Java 25 and Maven on your computer, and the change takes
effect when you run the new build. In that project Claude Code works with
the everyday developer tools allowed outright: its own file, search and
sub-agent tools, and the shell commands of building, testing, package
managers, git and looking around, across the common languages; the list is
`ClaudeCode.DEVELOPER_TOOLS`. Headless, nobody can answer a prompt, so those
go through without one and anything else is refused (Claude Code's `dontAsk`
mode). The list leaves out on purpose whatever runs arbitrary code or reaches
any file wherever it is: interpreters (`python`, `node`, `java`, `jshell`),
runners of downloaded packages (`npx`, `pipx`, `uv`), wrappers that run
another command (`xargs`, `timeout`), general file readers and writers (`cat`,
`cp`, `mv`, `tee`, `sed`, `awk`, `find`, archive tools), and moving data out
or deleting. It narrows what a job can do and is no sandbox: a build tool
runs the project's own build scripts, and git its hooks. *Settings →
Connections → Claude Code → Other commands* is the owner's choice of
Claude Code's `auto` mode instead, whose own safety checks then judge what
the list does not cover.
The rules address Claude Code's Bash tool; its PowerShell tool on Windows
takes no per-command rules in the current CLI, so PowerShell commands are
judged the same way (Claude Code reaches for Bash first). Git in that project
runs with terminal and credential-manager prompts disabled, so an operation
that needs a credential fails at once rather than hanging the turn. For jobs to
push, sign in once at a terminal of your own, so the credential manager keeps
it, and allow *Your GitHub sign-in* on the settings page; while that is off,
your stored git and GitHub sign-ins are withheld. The `code/`
directory is also a file root, so the assistant can read a checkout
directly.

Naming any other directory Claude Code may work in is your decision, made in
`config.json` under the venue's adapter block:

```json5
"venue": {
	"adapters": {
		"claudecode": {
			"projects": {
				// a name → the directory, or {path, description, options}
				"notes": "C:/Users/me/notes",
				"site": {
					"path": "C:/Users/me/site",
					"description": "My website",
					"options": {
						"permissionMode": "acceptEdits",
						"allowedTools": ["Bash(npm:*)", "Bash(git:*)"]
					}
				}
			}
		}
	}
}
```

A project you declare as `tau` replaces the default: the way to point
the assistant at a developer's own checkout. Restart, and the assistant's
`coding` skill lists the projects and reveals its children for working in
them: `claude-code`, `git`, and `self-improvement` for Tau's own
source ([SKILLS.md](SKILLS.md)).

Claude Code runs headless here, so it cannot ask for permission the way it
does in a terminal: whatever a project's options do not allow is refused and
reported back as a denial. With no options it can read and answer but not
edit or run anything that changes the directory. `acceptEdits` lets it edit
files; `allowedTools` names the commands it may run (`Bash(npm:*)` is npm,
`Bash(git:*)` is git); `auto` puts Claude Code's own safety checks in
charge of whatever the allow list does not cover: headless, that means a
refusal, not a prompt, so pair it with an allow list as Tau's own
project does; `bypassPermissions` removes every check, and is available only
to a project that declares it. A question it cannot settle itself it asks by
ending its turn with, and the assistant answers on the next turn of the same
session.

| What | Where |
|---|---|
| Whose a project is | yours, unless it names another `user` (a DID). The adapter's own default is the venue operator, whose agents are not yours; Tau makes every project without a `user` the owner's (and adds the `tau` project) when your identity binds to the venue at launch |
| The conversations | Claude Code's own transcripts, so a session outlives its process and a restart; the adapter keeps a small pool of live processes and continues a session with `--resume` |
| Everything else the adapter accepts | `command` (when `claude` is not on the PATH, or an argv array), `defaults` and per-project `options` (model, permission mode, allowed tools, turn and budget limits…), `maxSessions`, `idleSeconds`: as the module documents them in the Covia repository |

A mistake in the block (a directory that does not exist, an unknown setting)
leaves Claude Code out for that launch and says why in the log; the rest of
Tau is unaffected. The other direction, Claude Code using your venue as
a tool, is under [Reaching the venue from other tools](#reaching-the-venue-from-other-tools).

## Your identity

The name chosen at onboarding has a stable principal slug and an editable
display name. Renaming under *Settings → General → Change name…* keeps the
same data and DID.

*Settings → Identity* shows the user and venue DIDs and public key, offers
passphrase-gated seed export, and switches to the venue operator. The operator
has its own display label. Principal forms and authority are documented in
[IDENTITY.md](IDENTITY.md); runtime details are under General → About.

## Reaching the venue from other tools

The venue speaks HTTP, MCP and A2A on loopback. Anonymous access is disabled, so
a tool needs a key. Named tokens, whether made in Settings or for an envoy, are
accepted at both MCP and A2A, within their capabilities.

**Connect a tool…** (*Settings → Access*, also *Vault → Access*) is the
page's one action, and the way to give any outside tool access. The page lists
the connected tools first; the dialog asks for the tool (Antigravity, Claude Code, Claude
Desktop, an A2A agent, or another MCP client over HTTP or stdio, the HTTP one with its
settings in JSON or in TOML), the access (*Read only* by default), the
lifetime (30 days by default) and the token's name, pre-filled from the tool
(`-2`, `-3` when taken) and checked as it is typed. Tau makes a named token
for it and shows, on a card at the top of the page until *Done*, the exact
settings for that client with the key in them; *Copy* clears the clipboard
after a minute, and *Test connection* lists the tools the key reaches at the
MCP endpoint, as the client would, giving up when the whole answer hasn't
come within ten seconds. A connection dropped before any answer is tried
once more on a fresh one; an answer that started and ran out of time is
not, however the timeout reaches Tau. HTTP clients that support Streamable HTTP connect directly to
`http://127.0.0.1:8085/mcp` with a fixed `Authorization: Bearer <key>` header:
no local proxy or extra process is needed. Reserve Tau's `--mcp-stdio` bridge
for stdio-only clients such as Claude Desktop, passing the key in
`TAU_MCP_TOKEN` so the bridge sends that scoped key instead of a login. The
shapes are:

| Tool | Where it goes | Shape |
|---|---|---|
| Antigravity | `~/.gemini/config/mcp_config.json` | `mcpServers.tau` with `url` and `headers.Authorization` |
| Claude Code | a terminal | `claude mcp add --transport http --scope local tau <url> --header "Authorization: Bearer <key>"` |
| Codex | `~/.codex/config.toml` | `[mcp_servers.tau]` with `url` and `http_headers = { "Authorization" = "Bearer <key>" }` |
| Cursor | `~/.cursor/mcp.json` (or `.cursor/mcp.json`) | `mcpServers.tau` with `url` and `headers.Authorization` |
| Claude Desktop | `claude_desktop_config.json` | `mcpServers.tau` running `java -jar <tau.jar> --mcp-stdio` with `env.TAU_MCP_TOKEN` |
| A2A agent | its A2A client settings | `url`, `agentCard` (`/.well-known/agent-card.json`) and `headers.Authorization` |
| Another client | its MCP settings | the HTTP or the stdio shape above |

A named token is the usual choice for a tool that is not you. Its turns
show as the token's name, and it can use only the tools and caps it carries:
a preset (*Ask the assistant*, *Read only*, *Collaborate*, for an outside
agent in [rooms](ROOMS.md), or, among the advanced options, *Unrestricted*,
marked with a warning sign, which can run any operation as you) or a custom
set, written as tools and permissions when *Custom…* is the access chosen.
Beside *Ask the assistant* the dialog says that the assistant can run
commands on this computer through Claude Code, so whoever holds the key can
ask it to; no scoped preset names Claude Code's own tools. An outside tool's
messages show in the chat as *via* its token's name, read only from the line
the venue writes at the head of a task on a turn the venue composed itself,
never from the words sent with it, so a chat message or a post that names a
token, or opens with a copy of that line, is not captioned as that token. Where
the venue's line is there, it wins over any `via` details sent with the
message. A message with no such line (a chat message, a room post, a
Telegram or Discord message) is captioned from the `via` details it carries,
which the venue does not mark as its own, so the caption reads *says it came
from …* rather than *via …* (`SessionHistory.claimed`). Only what Tau writes
itself, a message spoken here or an answer from the Inbox, reads *via*, and only
when the venue's own record of the message says it was sent here directly. It expires after the
lifetime chosen (1, 7, 30 or 90 days), and revoking ends it sooner; among the
advanced options it can also last until it is revoked.

Each row of the list gives the token's access, when and by whom it was made,
when it expires (an expired one in the warning tone), its key (behind your
passphrase), *New key* and *Revoke*. *New key* makes the token again with a
fresh key, its lifetime starting over, whether or not it has expired; the old
key, and work it started, stop, and the new key shows on the card. A token
one of your agents made offers no *New key* here, only *Revoke*. Nor can
*New key* remake a token that is accepted anywhere besides MCP and A2A, which
only another tool can have made.

*Show advanced options…*, after a warning and a confirmation, adds the
*Unrestricted* preset and keys until revoked to the dialog, and two more
groups to the page:

- **Logins**: *Make a login…* makes a login **as you**, appearing as you with
  everything you can do, or **as the venue operator**, the venue itself, for
  administration, for 5 minutes, an hour, a day or 30 days. It shows once on
  the card and is never written to disk.
- **Local tools**: *Keep a login as you* and *Keep a venue operator login*.
  The advanced options show at once when one of these is already kept.

A named token's key goes in the tool's MCP settings as a fixed header,
`Authorization: Bearer <key>`, against `http://127.0.0.1:8085/mcp`; paste it
again after giving the token a new key. The assistant can list and revoke
named tokens; its shipped skill directs creation to Settings. The one token
it makes is an envoy's, for a remote agent that works with your agents through
an envoy of its own ([REMOTE_AGENTS.md](REMOTE_AGENTS.md)); the list shows it as made by the
assistant, with its key behind your passphrase. The underlying
owner authority is broader ([SECURITY.md](SECURITY.md#assumptions-and-limitations)).

The rest of this section is about logins. Tools that need a different subject
can use the passphrase-gated identity-seed export under *Settings → Identity*
and the Covia/Convex SDK. Set the token's `sub` to the venue DID to act as the operator,
or to `<venueDID>:u:<name>` to act as your local user: local principals have no
key of their own, so a venue-signed token is how they authenticate off-process.

The exact call, with the Covia/Convex SDK:
`JWT.signPublic({sub, iss: venueDID, aud: venueDID, iat, exp}, AKeyPair.create(Blob.fromHex(seed)))`.
The venue trusts JWTs it signed itself and authenticates the bearer as `sub`.

Then use any standard client: `Authorization: Bearer <token>` against
`/api/v1/…`, the Covia SDK, or the MCP endpoint. A `u:<name>` token reads that
user's workspace as its own namespace. Authenticate as the intended user:
the venue operator has a different namespace and uses explicit delegation or
sudo to act within a user's. This is a permission boundary inside the venue,
not isolation from the application process that holds the signing key.

### From a Streamable HTTP MCP client

Prefer direct Streamable HTTP whenever your client supports it (Antigravity,
Cursor, Claude Code, Codex, and most modern MCP clients): the client talks
straight to Tau's running venue on loopback with no local proxy or extra JVM
process.

1. Create a scoped named token in *Settings → Access → Connect a tool…*, or
   have your assistant make an envoy (`tau_make_envoy`, [REMOTE_AGENTS.md](REMOTE_AGENTS.md))
   and copy its key from *Settings → Access*.
2. Add the server to your client's MCP configuration (for Antigravity,
   `~/.gemini/config/mcp_config.json`; for Cursor, `~/.cursor/mcp.json`):

```json
{
  "mcpServers": {
    "tau": {
      "url": "http://127.0.0.1:8085/mcp",
      "headers": {
        "Authorization": "Bearer <token>"
      }
    }
  }
}
```

Named and envoy tokens last 30 days by default, so they need no hourly refresh
helper. A named token can be made for 1, 7, 30 or 90 days or until revoked, and
an envoy's for at most 90 days. The same `Authorization:
Bearer <token>` header also authenticates A2A v1.0 requests against any agent
the token's capabilities cover, at
`http://127.0.0.1:8085/a2a/<ownerDID>/g/<agentId>` (Agent Card at
`/.well-known/agent-card.json` relative to that URL).

### From a stdio MCP client

Clients that launch an MCP server command can use Tau without setting
HTTP headers or handling a token themselves:

```json
{
  "mcpServers": {
    "tau": {
      "command": "java",
      "args": ["-jar", "C:/Apps/Tau/tau.jar", "--mcp-stdio"]
    }
  }
}
```

Replace the jar path with the absolute path to your build or installation.
Use Java 25 or later, giving its executable's absolute path if the client
cannot find `java`. For an installed copy, use its bundled Java and jar from
[installed copies](#installed-copies).

1. Set up Tau and unlock it once with *Store my passphrase in plaintext on this computer* ticked if you want
   MCP clients to start it automatically.
2. Tick *Settings → Access → Keep a login as you for local tools*.
3. Add the command to your client's MCP configuration and connect.

`--mcp-stdio` starts a small connection process for that client. It forwards
MCP messages to the running app on loopback, reads the local token afresh for
each HTTP request, and preserves the same tools and user permissions as HTTP.
The HTTP endpoint still requires authentication. When the app is not running,
the bridge starts the same installation with `--unlock` and waits up to
30 seconds for authenticated access; each check counts only a whole answer
that comes within two seconds. It does so only when the passphrase is
remembered and *Keep a login as you for local tools* is on: the store holds
that choice, and Tau copies it to `prefs.properties` (`toolToken.keep`), which
the bridge can read before anything is unlocked. Concurrent connections share that
startup. Each client gets its own connection; the bridge never opens the venue
store or takes over an existing app. A running but locked app needs you to
unlock it.

The command reads `~/.tau/config.json` for the venue port and
`tool-token.json` beside it for authentication. For a different installation,
append the absolute configuration path after `--mcp-stdio`. This mode accepts
neither `--unlock` nor `--takeover`.

The app stays running after a client disconnects, including when that client
started it. Missing setup, failed authentication or a lost connection end the
bridge with a diagnostic on standard error; reconnect once the app is
available. A startup timeout leaves the app starting; a later connection can
rejoin it. `mcp-startup.lock` beside the configuration coordinates launchers
and records the starting process; it contains no credentials. Closing a
client ends its bridge, not Tau. The
[local token's authority and lifetime](#from-claude-code) also apply here.

### From Codex

The shared `.codex/config.toml` registers Tau's local MCP endpoint.
Authentication belongs in the user's `~/.codex/config.toml`, under
`[mcp_servers.tau]`. With *Settings → Access → Keep a login as you for
local tools* ticked, configure `http_headers_helper` to read
`~/.tau/tool-token.json`; it already contains the header map Codex
expects. This keeps credentials out of the repository and lets the client
read a fresh token when authentication expires. A configured
`bearer_token_env_var` takes precedence over the helper, so omit it when
using the rotating file. Restart Codex after changing configuration;
`codex mcp list` shows the servers it has.

### From Claude Code

(This is Claude Code reaching *your venue*; the assistant handing work *to*
Claude Code is [above](#claude-code).)

Claude Code reaches the running venue's MCP endpoint through an MCP server
named `tau`. How much it can do depends on the key you give it, and there are
two ways to choose.

**Limited access, the usual choice.** In *Settings → Access → Connect a
tool…*, choose Claude Code and what it may do (*Read only* by default). Tau
makes a named token and shows one command to run in a terminal:

```
claude mcp add --transport http --scope local tau http://127.0.0.1:8085/mcp --header "Authorization: Bearer <key>"
```

Claude Code keeps the key in your own `~/.claude.json`, outside the
repository. It can use only what the token allows, its turns show under the
token's name, and the token expires or can be revoked without touching
anything else. `claude mcp list` should show `tau … ✔ Connected`.

**Full access, for development.** Working on Tau, or administering the venue
from Claude Code, needs more than a preset gives. The options are under
*Settings → Access → Show advanced options…*, and whoever holds one of these
keys can do as much as you can, so use them only on a computer you trust:

| Option | Acts as | Use it when |
|---|---|---|
| The *Unrestricted* access in *Connect a tool…* | you, with its turns shown under the token's name | Claude Code needs every operation, and you want to see what it did apart from what you did |
| *Make a login… as you* | you, with its turns shown as yours | you want it for a set time: 5 minutes to 30 days |
| *Keep a login as you for local tools* | you, with its turns shown as yours | you develop Tau every day and don't want to paste keys |
| *Keep a venue operator login for local tools*, or *Make a login… as the venue operator* | the venue itself | the work is on the venue: its users, connections, and secrets, or relaunching Tau into a build |

The first two go in the command above in place of `<key>`. The other two are
files Tau keeps fresh while it runs: a login valid for a day and renewed every
hour, in `~/.tau/tool-token.json` for you or `~/.tau/operator-token.json` for
the operator, already in the shape Claude Code's `headersHelper` must print.
Point the server at the file, and Claude Code reads it at every connect and
again after a `401`:

```json
{
  "mcpServers": {
    "tau": {
      "type": "http",
      "url": "http://127.0.0.1:8085/mcp",
      "headersHelper": "cat ~/.tau/tool-token.json"
    }
  }
}
```

This can be a project's `.mcp.json`. This repository's is git-ignored, because
the same file can hold a pasted key instead: `"headers": { "Authorization":
"Bearer <key>" }`, or `Bearer ${TAU_MCP_TOKEN}` with the key in that
environment variable. On Windows the helper may run under `cmd.exe`, which has
no `cat` and does not expand `~`: use
`powershell.exe -NoProfile -Command Get-Content -Raw C:/Users/<you>/.tau/tool-token.json`.
A helper that fails sends no token, and the venue's `401` then shows up as a
failed OAuth client registration.

A login as you sees your workspace, agents, conversations and inbox. One as
the operator sees the venue's own namespace, and needs an explicit delegated or
sudo context for yours. Anyone who can read your files can use a kept login, so
keep one only on a computer nobody else signs in to. Bringing in a build needs
neither: with a remembered passphrase, `java -jar target/tau.jar --relaunch`
does it with nobody at the computer ([LAUNCH.md](LAUNCH.md#startup)). For a
different port, edit the address.

### From another computer, over Tailscale

The venue listens only on loopback, so a tool on another computer reaches it
through Tailscale on this one, and the venue's own binding is left as it is.
With Tailscale installed and signed in here, run:

```
tailscale serve --bg http://127.0.0.1:8085
```

Tailscale then serves the venue over HTTPS at
`https://<this computer's tailnet name>/`, to the devices the tailnet's policy
lets reach it, and keeps doing so across restarts; the first run may ask to
turn on HTTPS certificates for the tailnet. The MCP address is that name
followed by `/mcp`. Every request still needs a key, and a named token is
accepted only at the MCP and A2A endpoints. The venue does not check who on the tailnet sent a
request: Tailscale's identity headers are not read, so the key is what
admits it. `tailscale serve reset` stops it. Use the venue's port if it is
not 8085.

The usual tool here is a remote agent with an envoy's token
([REMOTE_AGENTS.md](REMOTE_AGENTS.md)). A hosted agent reaches a tailnet
address only if its MCP calls leave from a device on that tailnet.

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
