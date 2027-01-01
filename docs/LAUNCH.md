# Launch, takeover and exit

How a Tau process starts, what happens when one is already running, and
how it stops or restarts. Code: `Tau`, `Takeover`, `Relaunch`,
`EmbeddedVenue`, `Startup`, `TrayManager`.

- **The window comes first, and says nothing untrue.** It shows as soon as the
  passphrase is known and no other Tau is running, with the venue still
  starting behind it. A message can be written and sent straight away, and
  goes when the chat is ready; every other screen waits until it has something
  true to show.
- **Tau's own state is put right before anything runs.** A startup
  pass in Covia's launch hook migrates, repairs and verifies it, and submits
  jobs only for what it changes. The owner's agent is configured on the first
  message.
- **Two processes cannot share the store**, so a newcomer asks the running
  instance to step aside with a request only the venue's own key can sign, and
  waits for it to release the store before opening it. A relaunch is such a
  newcomer, started by the instance it replaces; a restart stays in the
  process and starts only the venue again.
- **Closing the window quits** unless the owner opts into the tray; quitting
  always flushes state, and waits for a launch in progress first.
- **The store is compacted only when asked**, at the start of the next
  launch, before the venue holds it.
- **A soak records itself** when its configuration asks, and a report
  command judges the recording against the bar: no freeze and no store repair.

## Startup

The launcher `Main` normally enters `Tau.main`. With `--mcp-stdio`,
it runs a connection to the app, starting it with the existing unattended
unlock flow when absent. `McpStartup` serialises concurrent cold connections
and waits for authenticated readiness; an existing app is never taken over.
Standard output carries MCP messages only; diagnostics go to standard error.
Closing the client's input ends that connection and leaves the app running.
See [stdio setup](TOOL_ACCESS.md#from-a-stdio-mcp-client).

With `--relaunch`, `RelaunchCommand` copies its jar into the run directory,
starts the copy with `--unlock --takeover` outside the caller's Windows job,
prints the new process id and exits. It is how a local tool, such as the
improvement loop, brings in a build or starts Tau without holding any login:
the new process unlocks with the remembered passphrase and authorises the
takeover with the venue's key. Without a remembered passphrase it refuses.

An argument that is not an option names the configuration file (by default
`config.json` in the data directory). An unknown option prints the options and
exits with 64; a configuration file that cannot be read is shown in a dialog
and exits with 66. `--unlock` with nothing set up, or with no remembered
passphrase, prints why and exits with 1; finding a Tau already running, it
says so and exits with 0.

Startup follows this order:

1. Read configuration, initialise logging and theme, and check for an existing
   instance before showing a window.
2. Complete onboarding or unlock the vault. The seed and store key must be
   available before the venue opens. The window shows
   [while the rest goes on](#while-the-venue-starts).
3. Handle an authorised takeover, any required store repair and requested
   compaction before opening the venue.
4. Register Tau's adapters and integrations in Covia's pre-start hook, then run
   the [startup pass](#the-startup-pass), before recovering jobs or starting
   workers. A failed hook closes the partially assembled venue. Covia's
   warnings about the Java it runs on are switched off first: an installed Tau
   brings [its own](RELEASE.md), and any other Java is its owner's affair.
5. Bind the owner's identity, move any provider keys an older install left
   in `keys.enc`, import changed filesystem skills and bind the views. Report
   launch or binding failures where the owner can see them. The main agent is
   configured on its first message; startup may separately configure gods and
   request Eir's help.
6. Show what the owner should know from this start (a model with no key,
   problems the startup pass left, a repair or compaction) in one dialog once
   the window is in front, never in a conversation. A launch into the tray
   keeps it until the window is opened.

The default listener is authenticated loopback; configuration can override it
([SECURITY.md](SECURITY.md#authentication-and-network-exposure)).

| Launch mode | Unlock and visibility | Existing instance |
|---|---|---|
| Ordinary launch | ask, unless automatic remembered unlock is enabled; show the window | ask to take over, unless the owner enabled automatic takeover |
| `--unlock` | require a valid remembered passphrase; start in the tray, or minimised without one | leave it running and exit |
| `--takeover` | use the remembered passphrase if available, otherwise ask; show the window | take over without asking |
| `--unlock --takeover` | unattended unlock; start in the tray or minimised | take over without asking |

An unattended launch with missing setup or an invalid remembered passphrase
fails without a window. If it has already displaced the previous instance,
it reports a subsequent failure in a dialog where possible. Settings → General
→ Starting and closing controls ordinary-launch preferences (*Take over a Tau that is
already running, without asking* and *Open Tau with my stored passphrase,
without asking*); command-line modes override them. Lock always asks for
the passphrase and leaves the venue running: named
tokens made for outside tools keep working while Tau is locked, and a kept
local login is removed until Tau is next opened with the passphrase.

### While the venue starts

What the owner waits for is the window, so only what it shows first is built
before it shows: Home. The other screens and the pages of Settings are each
built when first asked for (`Later`), or one at a time as soon as the window
is up. With the passphrase stored and used without asking, unlocking and
starting the venue go on beside the building of the window; otherwise the
window is built behind the unlock dialog, and takes its place when the
passphrase is accepted.

- **Home is as it will be**, with the composer's hint and the sidebar saying
  that Tau is starting. A backup, repair or compaction that holds up the start
  is named in the chat.
- **A message sent goes to the chat that opens**, unless it was changed in
  between. In a restart it was meant for the chat then on screen, so it waits in
  the box for the owner instead.
- **Another place, or an action, is remembered and done once Tau has started**;
  the last one asked for wins (`WhileStarting`). A new chat is what Home is
  already, so asking for one leaves what is written alone.
- **Lock is never forgotten.** Whatever else is asked for, Tau locks as soon as
  it has started, or has failed to. Until then the window has nothing of the
  owner's in it but what they have just written.
- **A start that fails goes back to the unlock dialog**, with the reason, where
  it can be tried again. So does a stored passphrase that does not work.
- **A takeover doesn't hold the window up for long.** It is made meanwhile, and
  shows as soon as the other instance has put its own away: two windows are
  never on screen together. That instance has still to save and end, which only
  the venue waits for. The new window opens where the old one was, or,
  if that was minimised, where it was last closed. If the old one is slow to go,
  the unlock dialog says what is being waited for until it has.
- **An `--unlock` launch shows no window** until the venue is up.

The window and the venue load many classes at the same moment. Convex's core
data classes refer to one another as they load, and two threads that enter such
a circle at different points can wait for each other for ever, so reading
`config.json`, which loads them, stays ahead of anything that starts a thread
using them.

### Starting at Windows sign-in

The opt-in setting under General → Starting and closing, *Start Tau when I sign in to
Windows*, requires a remembered passphrase
and a jar launch. It installs a per-user Windows `Run` entry using `--unlock`;
Task Manager can disable it. Each successful start updates the entry to the
Java executable and jar actually running, including a build selected by Odin.

Turning it off or forgetting the passphrase removes the entry. Entries for
other data directories are left alone. `StartAtSignIn` owns this integration;
its tests use a stand-in registry.

### The startup pass

`Startup` runs after adapters are registered and before recovered work starts.
It compares stored versions, brings gods onto the stored model and current
caps, resumes fault suspensions, and verifies the result. Without a stored
model, god setup waits. Deliberate suspensions remain in force.

**Saved peers.** Version 5 of Tau's adapter separates the old peer directory
into display settings and a pending import for each principal. Before
recovered work starts, the pass adds missing keys and names to the
[P2P adapter's directory](proposals/NETWORK.md#node-directories), whether or
not the config enables that adapter. A name Covia already holds wins; a peer
it holds with none takes Tau's. A name Covia refuses is tidied, or left out if
nothing of it can be shown, and the peer is kept. The import and removal of the
corresponding pending list commit together for each principal, and one that
fails holds up no other. It keeps its pending list, which moves when that
principal's directory next opens or at the next launch, and until then the
map takes no edits to saved peers. Both the list and any names stay out of the
read-only map view.

The pass records versions and a fingerprint of the standard agent setup and
shipped skills. Once serving, Tau asks Eir about unresolved problems and asks
her to upgrade the owner's agents when versions or that fingerprint changed
([EIR.md](EIR.md)). Repeated reports of the same problems are suppressed.

Unresolved god checks are logged and shown; they do not by themselves abort launch.
`StartupTest` checks that an over-privileged god is narrowed before it acts.

## Taking over a running instance

Two processes cannot share the store. `Takeover` checks the configured port
before the UI opens and again before venue launch. An accepted connection
counts as occupied, whether or not an answer follows: an authentication
refusal, or a request still on its way from a newcomer busy starting up, is
no sign that nothing is there.

A returning owner can authorise takeover; a new installation cannot, because
it does not hold the incumbent's seed. After unlock, the newcomer identifies
the incumbent using an operator token signed by that seed, made for that one
request ([SECURITY.md](SECURITY.md)). It requires a matching Tau identity and
obtains the process and store details, including the format of the store and
of each adapter's state in it, then requests authenticated shutdown. If any of them is newer than the newcomer
reads, it refuses and leaves the incumbent running, since nothing else could
open the store.
Each answer from the port, headers and body, has to come within its time
(two seconds for the status, ten for the operator calls), and the newcomer
reads at most a megabyte of it: whatever holds the port may be wedged, or not
Tau at all, so an answer that starts and never ends is refused like no
answer.

These calls deliberately use `v/ops/brightside/info` and
`v/ops/brightside/shutdown` so an older running instance can be replaced.
The newcomer waits for the listener, process and store lock to be released:
a closed port alone does not mean the store has finished flushing. Only then
does it open the venue. The incumbent puts its window away before it answers the
shutdown request, and says so (`offScreen`); an older one, which doesn't say, has
none once its port closes, or, when that took over four seconds, once its
process ends. `TakeoverIT` exercises the private-venue handshake.

## Restart and relaunch

Tau starts again in one of two ways, each an operation that needs
Covia's `admin/venue/restart` on the venue's process, as shutdown does: the
venue itself, or an agent whose caps include it, which Odin's do
([ODIN.md](ODIN.md)). Covia's own venue restart needs process control that
only a standalone venue has.

- **`v/ops/tau/restart`** stops the venue and starts it again inside this
  process: the same program, with the key it already holds. It picks up
  `config.json` and a compaction asked for, not new code.
- **`v/ops/tau/relaunch`** starts a new process that takes over, as above,
  running this program again or another Tau jar: this is how a new
  build comes in.

Either way an agent's work in flight resumes once the venue is back: it finds
the operation's answer in its conversation, and a call cut off by the stop was
cut off because the restart or relaunch worked. Both answer before anything
stops. `RestartTest` runs both on a venue whose app does nothing.

### Restart

The app validates the new configuration before stopping. After answering the
operation, it releases UI bindings, retains the key, closes the venue and
launches it again. An unlocked app returns to a clean Home chat as the owner;
a locked app remains behind the unlock dialog.

Restart is refused during startup, shutdown or another restart, and without a
desktop app. Launch failures are shown in the current view. Behind Lock,
unlocking retries launch; otherwise the owner can quit and start again.

### Relaunch

Choose *Relaunch Tau…* under your name at the top right to reopen the
current build. The same command is in the command palette, in the Tau
menu on Linux and in File on macOS. Tau asks first so you can save changes and send any
drafts. The desktop uses the same operation as Odin, with no replacement jar.

`Relaunch` starts the same Java and configuration with the current jar or class
path, or with another Tau jar supplied as a caller-readable content reference.
For example, `file://code/tau/target/tau.jar` selects a local build.
The jar is copied under `run/` so Windows file locking does not prevent later
builds; its main class must be Tau's. A jar whose SHA-256 differs from the
one this process runs waits for the owner: an Inbox card names the reference,
the hash and the size, and nothing starts before a yes. The operation reads
the jar once, hashes those bytes, and starts exactly them, so a file changed
while the card waits does not change what runs. Neither check is a code
signature or a sandbox; a holder of the venue's own authority (the operator
login) can also answer the card. Relaunching the program already running, or
`--relaunch` from the owner's own shell, asks nothing.

The successor uses takeover and preserves whether the app was visible or in
the tray. Without a remembered passphrase it asks for one. The incumbent
continues until the successor unlocks and requests shutdown, so failures
before handover leave it available. Failures after handover can leave neither
instance serving and are reported by the successor.

The operation returns the successor's process ID when it starts, not when it
is ready. A caller must verify readiness and the new process through
`v/ops/tau/info`. There is no “newer jar” check; a successor that cannot
read the store's format refuses the takeover, and this instance runs on.

On Windows the successor leaves the parent's process job, so ending a coding
session, or the Claude desktop app around it, does not end Tau: it breaks
away where the job allows, and otherwise WMI starts it, outside every job of
the parent's, with the user's own environment. WMI is asked through
PowerShell, whose answer must come within a minute, or PowerShell is stopped
and WMI counts as failed. Only if both fail does it stay in the job, which is
logged. `WindowsProcess` owns the platform mechanism.

Relaunch is refused while locked, while an earlier successor remains pending,
without a desktop app, or from an embedded launcher such as `mvn exec:java`
whose class path cannot start independently.

## Tray, minimise, close, quit

- Minimise goes to the taskbar. *Send Tau to the tray when minimised* is an
  opt-in under Settings → General → Starting and closing.
- Close quits. *Keep running in the tray when I close the window* is an
  opt-in. Closing the unlock dialog follows the same rule.
- *Hide to tray* (Settings → General → Starting and closing, or Ctrl+H on Windows and Linux) hides the window and
  keeps the venue running; the tray icon, or its *Show Tau*, brings it back.
  The tray menu also has *Open dashboard in browser*.
- Quit (*Exit* in the tray menu, or *Quit Tau* in Settings → General →
  Account) always flushes and exits.
- Without a tray (unsupported desktop, or `TAU_NO_TRAY=1`) there is
  nowhere to hide: close quits, minimise minimises.

## Exit and flush

Exit closes view bindings and the tray, waits boundedly for any launch in
progress, and closes the venue off the event thread before ending the process.
A shutdown hook covers Ctrl-C and SIGTERM. Concurrent closes wait for the
same final save; the venue closes before Etch's later file-close hook.
Forced termination can still require store repair.

## When the store was not closed cleanly

Etch refuses a writable open after an unclean stop. With `repairStore` enabled,
`StoreRepair` rebuilds into a fresh file, preserves the original as
`venue.etch.unclean-<stamp>` and installs the result before launch. If installing
the new file fails, it attempts to restore the original.

Repair restores the last checkpoint, not necessarily every published change.
Keep the preserved file until the recovered data is verified; Settings →
General → Your data shows how much the kept files take, and *Remove kept
files…* deletes them, which cannot be undone. The notice and
the log both name what the check found (the first few problems, and how many
more), not only how many there were. Set `repairStore: false` to stop instead and restore a
backup manually. Interrupted collection has additional limits below.

## Compacting the store

Etch only appends, so a value replaced or deleted stays in `venue.etch` until
the store is collected: everything the lattice root still reaches is copied
into a fresh file and the rest dropped. Covia can collect a running venue, but
the store can span two files. Etch recovers completed cutovers and discards
an abandoned target that never held a checkpoint. A crash after a collection
target was checkpointed and then changed can leave dirty files the
launch-time repair cannot put right. The start is the safe point: nothing
holds the store and nothing writes to it.

So compaction is asked for, from Settings → General → Your data (*Compact it
the next time Tau starts*) or by Odin
(`v/ops/tau/storage`), and leaves a `venue.etch.compact` request beside the
store. The next launch spends the request before anything else, so a
compaction cut short is not tried again at every start; `StoreSpace` then
opens the store, runs Covia's start-up collection on it and launches the venue
on the result, and the start-up dialog says what it held before and after.
A collection that fails leaves the store as it was. Covia hands back a store
even when it could not put the smaller file in place of the old one, and only
logs that, so the dialog goes by the size: a store that is no smaller is said to
be no smaller, never compacted.

How much disk comes back depends on how much was garbage: Etch grows a file in
steps as it writes, so a small store stays near the size of its last step.

## Updating

Tau looks once a day for a new version and says so in the Inbox
([INBOX.md](INBOX.md#a-new-version-of-tau)), but never fetches one. A new version
comes by installing its installer over the old one, which never touches `~/.tau`
([README.md](../README.md#installers)), or by a [relaunch](#relaunch) into a
newer jar. Its first launch opens the store as below. An install from before
the rename keeps its data in `~/.brightside`, which Tau offers to bring over
before it writes anything of its own
([CONFIGURATION.md](CONFIGURATION.md#moving-an-older-install-to-tau)).

## Opening a store an older build wrote

A build's first launch snapshots the store before opening it. If that fails,
Tau asks whether to try again, go on without a backup or quit; an unattended
launch stops with the reason ([SECURITY.md](SECURITY.md#backups)).

Covia migrates versioned venue state transactionally during launch; some
session data migrates lazily when used. Then the state of Tau's adapters
migrates, all in one transaction of its own
([APP_STATE.md](APP_STATE.md#changing-a-stored-shape)). A build that recognises
a newer unsupported state version, Covia's or an adapter's, refuses the store
before anything in it changes. If a step of Tau's own fails, Covia's migration
has already run, so going back takes the backup.

Do not assume an older jar can undo an upgrade. Builds predating version
checks may not refuse newer data safely, and migrated stores may be unreadable
to earlier builds. Keep a pre-upgrade store backup.

`BrightsideInstallIT` brings over and opens two whole data folders, from one of
the first Brightside builds and one of the last, and checks that everything in
them is there and still works, and that a backup made before the later one's
upgrade holds the store as it was. `CoviaMigrationIT` follows an
older store's chats through each stage of the upgrade. What only a person can
check is in [RELEASE.md](RELEASE.md#trying-an-upgrade-by-hand).

## Self-test

`tau --self-test <folder>` (the installed launcher, or `java -jar tau.jar`)
checks that a copy of Tau works end to end, headless, and exits; it is never
on otherwise. `SelfTest` runs the code the app runs, in a throwaway folder on a
free port, so a Tau already running is never touched:

- **First run, in an empty folder:** the Java in use is named, the venue comes
  up and answers on loopback (127.0.0.1; Covia also opens IPv6 `::1`) and on
  no other address this computer has, a website's browser
  request gets no Access-Control-Allow-Origin while a page on this computer
  does, onboarding with the
  offline echo bot saves an identity, one chat turn round-trips, a read-only
  named token lists tools over MCP and is refused once revoked, a room post is
  read back, and the venue closes.
- **Second run, in the same folder:** the store unlocks without a repair, so
  it was closed cleanly, and the first run's chat turn is still there.

Each step prints PASS, FAIL or SKIP (not checkable here, with the reason) and
is appended to `self-test-report.txt` in the folder, because the Windows
launcher has no console. The exit code is 0 when nothing failed, 1 when a step
failed, 2 when the folder is refused, and 64 when no folder is named. A folder
that does not exist yet is made. The folder must be empty, or one an earlier
self-test made (it holds `.tau-self-test`),
and is never the default data directory. The passphrase is a fixed throwaway
one: the folder holds nothing worth protecting. CI runs it on the built jar,
and on every installer after installing it ([README.md](../README.md#installers)).

## Soak recording

A soak leaves a real, installed Tau idle for a week and checks it stays
healthy: the bar is no freeze and no store repair, with the store closed
cleanly on quit. Tau records its own soak, because only the process itself
can see its heap, its threads and whether its event thread answers; and a
report command, shipped in the same jar, judges the recording. Nothing else
needs installing on any system.

- **Switching it on.** `"soak": true` in a `config.json` makes every launch
  on that file record ([CONFIGURATION.md](CONFIGURATION.md#soak)). A soak
  runs on a data folder and port of its own, named by passing that file to
  the launcher, so the owner's own Tau and data are never touched.
- **What it writes.** `SoakRecorder` writes only under `soak/` in the data
  folder: `samples.tsv`, one row a minute (heap in use, resident memory,
  threads, the size of the `venue.etch` files, how the venue answered on
  loopback, the longest the event thread took to answer, and the CPU time
  used), and `events.tsv`, a row for each start, clean stop, freeze, sleep or
  pause, silence of the venue, store repair, fork, and logged error. After
  midnight UTC it writes `day-<date>.txt`, the day's summary.
- **Freezes and sleeps.** A watchdog thread keeps one ping on the event
  thread and ticks four times a second. A ping unanswered for 2 seconds while
  the watchdog keeps time is a freeze, and every thread's stack is saved as
  `freeze-<stamp>.txt`. When the watchdog's own tick is late, the whole process
  stood still (the computer slept, or the system paused it): that is recorded
  as a gap and never counted as a freeze. A freeze that begins within a
  minute of waking says so, since waking can stall the event thread for a
  moment. Both are judged by the wall clock, since whether Java's monotonic
  clock runs during sleep differs between systems.
- **A silent venue.** Each sample asks the venue's open status route on
  loopback and records the answer: up, refused, a timeout, or another status.
  A venue that answered once and then stays silent for two samples has
  stopped serving while the window may still look alive, and every thread's
  stack is saved as `venue-silent-<stamp>.txt`, at most once an hour. Before
  its first answer the venue is still waiting on setup or unlock.
- **Repairs and forks.** A launch that finds the store not closed cleanly
  logs that it is repairing it, and the repair keeps the old file as
  `venue.etch.unclean-<stamp>`; either counts. A fork is Covia's error that
  the venue's record was changed by another writer, and that error line alone
  counts: the venue closes, while inside Tau the process stays up.
- **Runs and deaths.** Each launch on the soak's configuration writes a start
  line, and a launch that steps aside for, or takes over from, a running one
  is a run of its own. A run without a stop line whose process is gone, or
  that has written nothing for fifteen minutes, ended or stopped recording
  without stopping: a crash, a kill, a hang, or a power cut.
- **Closing cleanly.** A stop line says only that the process chose to exit.
  The store's own flag says whether it closed cleanly, and only the next
  launch reads it. So a quit counts as a clean close once a later launch on
  the same folder reached the venue answering without repairing the store.
- **The report.** `tau --soak-report <data folder>` (the installed launcher,
  or `java -jar tau.jar`) reads the recording, writes `report.txt` and every
  day's summary beside it, prints the report and exits 0 for a pass, 1 for a
  failure, 3 while not yet enough is recorded, 2 when the folder holds no soak
  and 64 when no folder is named. It opens no store, so it can run while the
  soak does.

The report fails on any freeze, store repair, fork, or run that ended or went
quiet without its stop line, and on three samples running in which the venue
did not answer after it had first answered. It is incomplete, never a pass,
until seven days are covered with the venue answering for at least half of
the minutes, and a quit has been followed by a launch that found the store
closed cleanly. Log errors, sleeps, event-thread stalls of half a second or
more, CPU while awake, and growth in memory, threads, or store size are listed
for a person to judge; CPU above 2% of one core and large growth are marked
REVIEW. Resident memory comes from `/proc` on Linux, `ps` on macOS and
`tasklist` on Windows, and is shown as unknown where the system does not say;
heap, threads and CPU time come from Java itself.

### What a soak cannot see

- **A freeze shorter than 2 seconds** is not a freeze; the longest wait each
  minute is recorded, and waits of half a second or more are counted.
- **A freeze while the system throttles a hidden window** (macOS App Nap)
  looks like a pause of the whole process and is not counted: keep the soak's
  window open and visible.
- **A store that is damaged but still reads** is not checked: a soak sees
  only what Etch reports when the store is next opened, which is why the bar
  asks for a quit and a reopen.
- **Losing power while asleep, or a kill.** A soak records that the process
  ended without stopping; whether the last checkpoint survived shows only at
  the next launch, as a repair or none. Deliberate kills and power cuts are
  tested by `StoreRepairIT` instead.
- **Which way the process was asked to stop.** Quit, closing the window and
  SIGTERM all end with the same stop line, so a run sheet that checks each
  notes the times.
- **A hang of the whole process** stops the recording itself: it shows as a
  run that went quiet, with no stacks, since nothing inside can write them.
- **Wording.** Forks and repairs are recognised by the log lines Covia and
  Tau write; tests tie both to the exact text, so a change of wording fails
  a test rather than the soak.

## When launch fails

`Venue failed to start` in the log names the cause. `File lock failed on
venue.etch` means another process still holds the store without answering on
the port: one stopped dead mid-exit, or a different tool holding the file:
wait a moment, or quit it. A wrong passphrase is reported on the unlock screen,
not in the log.

## Known limits

- A crash during a compaction leaves the store as it was or as compacted, and
  either opens. Two stores can still be left in files that only a repair by
  hand can open: one that a Tau built on Covia before 0.13.0 was compacting, and
  one collected while the venue ran (`v/ops/venue/gc`, which Tau never calls),
  until that venue next closes cleanly. The launch then stops rather than
  repairing the wrong file (`StoreRepair.isInterruptedCollection`), telling the
  owner to keep every `venue.etch` file as it is. Putting it right needs
  Convex's `etch` tools.
- A relaunch cannot name its jar by a plain `https://` URL: Covia resolves no
  web address as content yet
  ([covia-ai/covia#653](https://github.com/covia-ai/covia/issues/653)).
