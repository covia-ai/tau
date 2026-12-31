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
| *CI*, *Platforms* and *Installers* | as [RELEASE.md](RELEASE.md#what-runs-when) says | the unit and integration tests on Linux, macOS and Windows, x64 and arm64; every screen drawn in dark and light and kept as pictures; the dependency scan; each installer installed, self-tested and uninstalled with the data folder left alone; on a tag, the macOS and Windows signatures made and verified |
| The [self-test](LAUNCH.md#self-test) | in *CI* and *Platforms*, and on every installer | a first run with the offline echo bot through to a clean close, and a second launch that finds the first run's chat |
| The integration tests | in *Platforms* | a store an older build wrote, the agents of an install from before the rename, a store not closed cleanly, compaction across launches, taking over a running Tau, recovery keeping its keys |
| `tau.tools.UnlockCheck` | in *Platforms* | setup tried again after a failed start, unlocking, changing the passphrase, writing before Tau has started, taking over from a running Tau, a wrong stored passphrase, a start that fails, recovery with a damaged vault file, and setup over data already there, through the real windows |
| `tau.tools.ComparedSkills` | in *Platforms*, on Linux | each Covia skill that one of Tau's was written against is as it stood when the two were [last compared](SKILL_DISCOVERY.md#when-covia-changes-a-skill) |
| The [soak report](LAUNCH.md#soak-recording) | by hand, on a week's recording | no freeze, store repair or fork, and a clean close |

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
- The store needed a repair after a normal quit, or a system's
  [soak](#the-soak) report fails.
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
   may not open in the build that wrote it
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

7. Ask the assistant to overwrite a file, then switch to another application
   before the request reaches the Inbox. A desktop alert appears, pressing it
   opens that item, and answering it lets the work go on. Lock Tau and repeat:
   the alert says nothing of what it is about. With Tau in front the request
   shows in the window instead
   ([NOTIFICATIONS.md](NOTIFICATIONS.md)). Then ask for something that takes
   more than 15 seconds and switch application again: the alert names the agent
   and not the chat, and pressing it opens the chat with the reply.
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
- Note how the first alert shows, and anything the system asks before it
  does.
- Voice typing offers its download, then asks for the microphone, and works
  after a yes ([VOICE.md](VOICE.md)).
- The menu bar icon appears, and quitting from the Dock closes the store
  cleanly.

**Linux** (a stock Ubuntu desktop; x64, and arm64 where to hand)

- The `.deb` installs with the system's own installer and appears among the
  applications. The `.AppImage` runs after being made executable.
- On a desktop with no tray, close quits and minimise only minimises
  ([LAUNCH.md](LAUNCH.md#tray-minimise-close-quit)), and the window flashes
  where an alert would have shown. Note which the desktop under test has.

## Upgrades

Every candidate is installed over two things, each from a copy of real data:

- **the previous beta or release,** while it is running, letting the new one
  take over;
- **an install from before the rename,** with its data in `~/.brightside`
  and no `~/.tau` beside it, which Tau offers to bring over
  ([CONFIGURATION.md](CONFIGURATION.md#moving-an-older-install-to-tau)).

After each, check that chats open and carry on, that memory, skills, keys,
agents, schedules and connected tools are there, that a backup from before the
upgrade is in `backups/`, and that the Record and the Inbox still open.
The step-by-step list, with a made-up Brightside install to start from, is in
[RELEASE.md](RELEASE.md#trying-an-upgrade-by-hand).

## The soak

A soak starts from a beta's installers on Windows, macOS and Linux and runs
for seven days on a data folder of its own
([LAUNCH.md](LAUNCH.md#soak-recording)). `tau --soak-report` judges it. It
judges the beta's build, so a candidate is tagged only once each system's
report has passed, a person has read what each marks REVIEW, and nothing
merged since the beta touches how Tau starts, stores or closes. If something
does, the soak runs again from a build that has it.

## A beta and a candidate

| | Beta | Release candidate |
|---|---|---|
| Built on | a released Covia, or an unreleased one whose commit its notes name | a released Covia |
| *Platforms* passed on its commit | yes | yes |
| Signed on Windows, signed and notarised on macOS | yes | yes |
| By-hand checks | a fresh install and an upgrade on each system | everything on this page |
| Soak | starts from it | has passed |
| Known faults | listed in its notes | none from [What stops a release](#what-stops-a-release) |

## Writing down the result

In the draft release, under the notes, add one line for each system checked:
the machine and system version, who checked it and when, the time to a first
reply, and each fault found with its issue. A fault that could expose an
owner's data is reported privately, as [SECURITY.md](../SECURITY.md) says,
and is named in the draft only as "a security fault, tracked privately".
