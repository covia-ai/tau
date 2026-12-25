# Checking a beta and a release candidate

What a person checks by hand before a beta or a release candidate of Tau is
published, what the automated checks have already shown by then, and what
stops a release. The steps of a release itself are in
[RELEASE.md](RELEASE.md).

- **The automated checks come first.** A person starts only on installers
  from a run that passed, and does not repeat what that run proved.
- **By hand means what only a person can see:** the system's own warnings
  and prompts, the window on a real screen, the tray and the alerts, sleep
  and wake, and whether an upgrade kept everything.
- **Every system is checked on a real machine,** not only in CI: Windows,
  macOS on Apple silicon and on Intel, and a Linux desktop.
- **A beta may go out with known faults, listed in its notes.** A release
  candidate may not: anything under [What stops a release](#what-stops-a-release)
  means another candidate.
- **A check uses a data folder of its own** unless it is the upgrade check,
  and the upgrade check starts from a copy.
- **The result is written down** in the draft release, system by system,
  before anyone publishes it.

## What the automated checks cover

| Check | When it runs | What it shows |
|---|---|---|
| *CI* | every push | the unit tests on Linux, the docs, release-script and secret checks, and the jar's [self-test](LAUNCH.md#self-test) |
| *Platforms* | a push to `qa`, each night on `develop`, or by hand | unit and integration tests on Linux, macOS and Windows, x64 and arm64; every screen drawn in dark and light and kept as pictures; the shipped dependencies scanned for known vulnerabilities |
| *Installers* | a `v*` tag, or by hand | each installer built, installed, self-tested from the installed copy and uninstalled, with the data folder left alone; on a tag, signatures made and verified |
| The self-test | in *CI* and on every installer | a first run in an empty folder with the offline echo bot, one chat turn, a named token over MCP, a room post, a clean close, and a second launch that finds the first run's chat |
| The integration tests | in *Platforms* | a store an older build wrote, an install from before the rename, a store not closed cleanly, a full disk, taking over a running Tau, recovery keeping its keys |
| The soak report | by hand, on a week's recording | no freeze, store repair or fork, and a clean close ([LAUNCH.md](LAUNCH.md#soak-recording)) |

None of these shows a window on a real desktop, a system's warning about an
installer, a desktop alert, a tray icon, a real model answering, or an upgrade
of data a person has lived in.

## What stops a release

Any one of these means no release from this candidate:

- *CI* or *Platforms* did not pass on the candidate's commit, or a signature
  did not verify.
- Data is lost or unreadable: a chat, memory, a key, a schedule, a connection
  or the identity is missing after an install, an upgrade, a restart or a
  recovery.
- Tau does not open, cannot be unlocked with the right passphrase, or cannot
  be recovered with the right recovery phrase.
- A fresh install cannot reach a first reply from a model by following what
  the screens say.
- The store needed a repair after a normal quit, or the soak report fails.
- Something leaves the computer that
  [PRIVACY-ON-YOUR-MACHINE.md](PRIVACY-ON-YOUR-MACHINE.md) says stays, or the
  Record does not list a call that left.
- A known security fault is open.
- An installer is refused by its system, or installs a version, architecture
  or signature other than the one its name says.
- The candidate is built on an unreleased Covia.

A beta is held only by the first three and by an installer that will not
install. Anything else it has is written in its notes.

## Before starting

1. Take the installers and `SHA256SUMS.txt` from the draft release, and check
   each file against its line.
2. On each machine, note the system's version and whether a Tau is already
   installed and running.
3. Keep a copy of any data folder the check will touch
   ([CONFIGURATION.md](CONFIGURATION.md#where-things-live)). An upgraded store
   does not open in the build that wrote it
   ([LAUNCH.md](LAUNCH.md#opening-a-store-an-older-build-wrote)).
4. Have a model to hand: a provider's key, or Ollama with a model installed.

## On every system

Do these in order on each machine. Time the first one.

**A fresh install**

1. Install on a machine, or an account, with no `~/.tau`. Note every warning
   the system shows and what it took to get past it.
2. Open Tau and follow first run to the end: passphrase, recovery phrase,
   a model. Note the time from starting the download to the first useful
   reply.
3. Ask something that needs a tool, such as a note saved to memory, and
   something that reads the web. Open the Record and find both calls.
4. Quit, open Tau again and unlock. The chat, the memory and the model choice
   are still there, and nothing was repaired.
5. Lock, then unlock with a wrong passphrase and then the right one.
6. *Forgot passphrase?* with the recovery phrase, on a copy of the folder.
   Everything is still there afterwards.

**Day to day**

7. Leave a request waiting in the Inbox, by asking the assistant to overwrite
   a file. A desktop alert appears, pressing it opens that item, and answering
   it lets the work go on. Lock Tau and repeat: the alert says nothing of what
   it is about.
8. Turn on the tray options under *Settings → General*. Minimise, close, hide
   and bring Tau back from the tray icon; *Exit* in its menu quits.
9. Start a second Tau while the first is running. It offers to take over, and
   after it does the chats are there.
10. Put the computer to sleep with Tau open, for at least ten minutes. On
    waking, the window answers and a chat turn works.
11. Stop a long reply, and stop one long step of a reply while the rest
    carries on.
12. Connect one platform under *Settings → Connections*, test it, and use it
    from a chat. Connect one coding tool under *Settings → Access* with the
    narrowest choice and see it listed.

**How it looks**

13. Walk every item in the sidebar and every Settings page in dark and in
    light, at the narrowest window Tau allows and at full screen. Nothing is
    cut off, overlaps or is unreadable. The pictures *Platforms* keeps show
    each screen as drawn headless; this step is for what a real screen adds:
    scaling, fonts and the title bar.
14. On a display set above 100% scaling, and on a second monitor, the window
    and its dialogs open on the right screen at the right size.
15. Use Tau from the keyboard alone for one chat turn and one visit to
    Settings.

**Leaving**

16. Uninstall. `~/.tau` is untouched. Install again and unlock: everything is
    there.

## Each system's own checks

**Windows** (x64, and arm64 where a machine is to hand)

- The `.msi` shows the publisher's name, not *Unknown publisher*, and
  SmartScreen does not block it. On a beta, note what it showed.
- Installing over a running Tau of the previous version takes over cleanly.
  Uninstall a beta before installing the next: both install as the same
  version ([CONFIGURATION.md](CONFIGURATION.md#installed-copies)).
- The Start menu entry and the tray icon carry Tau's icon, and the alert
  appears in the notification centre.
- A coding job or a connected tool that starts a process runs without a
  console window flashing up.

**macOS** (Apple silicon and Intel, each with its own `.dmg`)

- The `.dmg` opens and Tau starts from `/Applications` with no Gatekeeper
  refusal: it is notarised and stapled. Try it with the network off as well.
- The first alert asks for permission to notify, and alerts arrive once it is
  given.
- Voice typing asks for the microphone, and works after a yes.
- The menu bar icon appears, and quitting from the Dock closes the store
  cleanly.

**Linux** (a stock Ubuntu desktop; x64, and arm64 where to hand)

- The `.deb` installs with the system's own installer and appears among the
  applications. The `.AppImage` runs after being made executable.
- On a desktop with no tray, close quits and minimise only minimises
  ([LAUNCH.md](LAUNCH.md#tray-minimise-close-quit)).
- Alerts arrive through the desktop's own notifications.

## Upgrades

Every candidate is installed over two things, each from a copy of real data:

- **the previous beta or release,** while it is running, letting the new one
  take over;
- **an install from before the rename,** with its data in `~/.brightside`,
  which Tau offers to bring over
  ([CONFIGURATION.md](CONFIGURATION.md#moving-an-older-install-to-tau)).

After each, check that chats open and carry on, that memory, skills, keys,
agents, schedules and connected tools are there, that a backup from before the
upgrade is in `backups/`, and that the Record and the Inbox still open.

## The soak

A soak starts from the beta's installers on each system and runs for seven
days on a data folder of its own ([LAUNCH.md](LAUNCH.md#soak-recording)).
`tau --soak-report` judges it. A candidate is not tagged until all three
systems' reports pass, and a person has read what each report marks REVIEW.

## A beta and a candidate

| | Beta | Release candidate |
|---|---|---|
| Built on | a released Covia, or one named Covia commit | a released Covia |
| *Platforms* passed on its commit | yes | yes |
| Signed and notarised | yes | yes |
| By-hand checks | a fresh install and an upgrade on each system | everything on this page |
| Soak | starts from it | has passed |
| Known faults | listed in its notes | none from [What stops a release](#what-stops-a-release) |

## Writing down the result

In the draft release, under the notes, add one line for each system checked:
the machine and system version, who checked it and when, the time to a first
reply, and each fault found with its issue. A fault that could expose an
owner's data goes to the private security tracker and is named in the draft
only as "a security fault, tracked privately".
