# Releasing Tau

How a commit on `develop` becomes a published release. What ships is the
commit that was tested.

- **`develop`** takes direct pushes, checked by one quick Linux job.
- **`qa`** holds the release under test. A push there runs the heavy checks,
  and after the first it takes only fixes to that release.
- **A candidate** (`v1.0.0-rc.1`) is tagged on `qa` and tried by hand.
- **A release** (`v1.0.0`) is tagged on a candidate's commit.
- A maintainer decides twice: to tag a candidate, and to publish a release.

## What runs when

| You push | What runs |
|---|---|
| `develop`, or any branch | *CI*: the image, docs, release-script and secret checks, the unit tests, and the jar's self-test, on Linux |
| `qa` | *CI*, and *Platforms*: unit and integration tests on all six platforms, every screen drawn in dark and light, getting in and out of Tau through its own windows, Covia's skills against the copies Tau last compared, and the dependency scan |
| a `v*` tag | *Installers*: the tag check, then signed installers for every platform, each installed and self-tested, and a draft release |

*Platforms* and *Installers* can also be run by hand on any branch.
*Installers* then builds unsigned and drafts nothing, and a pass of *Platforms*
anywhere but `qa` does not count towards a release.

While `pom.xml` names a SNAPSHOT Covia, a run builds it from Covia's `develop`
as it is when the run starts. To build on one commit instead, give a run started
by hand its full id as `covia-commit`. The run fails at once if no branch or tag
of Covia holds that commit, or if `pom.xml` names a released Covia. The run's
summary names the Tau, Covia and Convex commits. An installer names them too,
in the details of About Tau and in its self-test.

Every run uses the one Temurin build of JDK 25 pinned, with its checksums, in
`.github/actions/setup-jdk`, and an installer's runtime is made from it. It
moves only when that file is changed, so each Java security update has to be
taken up there. Windows on ARM uses the newest Microsoft build of OpenJDK 25,
as Temurin has none for it.

`packaging/release-check.sh` refuses a tag before anything is built unless its
commit is on `qa` and both *CI* and *Platforms* passed on it there. A release also
needs a candidate of its version built from the same commit. If a tag was
pushed too early, re-run the failed jobs once the checks are green.

## The steps

1. **Start the test.** Copy a `develop` commit to `qa`, a fast-forward:

   ```shell
   git push origin <commit>:refs/heads/qa
   ```

   If it is refused, the last release's fixes were not merged back (step 6).
   Before pushing, run the check that tells
   [when Covia has changed a skill](SKILL_DISCOVERY.md#when-covia-changes-a-skill)
   that one of Tau's was written against, so that *Platforms* does not find
   the change first.
2. **Wait for *CI* and *Platforms*** to pass, and look through the screenshots
   *Platforms* keeps. A failure is fixed on `qa` and the checks run again.
3. **Tag a candidate**, counting from 1:

   ```shell
   git push origin <commit>:refs/tags/v1.0.0-rc.1
   ```

   The signing jobs wait for a maintainer's approval. The run ends in a draft
   pre-release holding the installers.
4. **Try the candidate by hand**, from its installers:
   - install it fresh, set up, chat, quit, and open it again;
   - install it over the previous release while that is running, and let it
     take over: the chats, settings, and connections are all still there
     ([checklist](#trying-an-upgrade-by-hand));
   - try what this release changes.

   The whole list, system by system, and what stops a release are in
   [QA.md](QA.md).

   A candidate installs with the release's own number, so on Windows uninstall
   one before installing the next
   ([CONFIGURATION.md](CONFIGURATION.md#installed-copies)). A problem is fixed
   on `qa`, then steps 2 to 4 again with the next candidate.
5. **Release.** Tag the candidate's commit, then read the draft and publish it:

   ```shell
   git push origin <commit>:refs/tags/v1.0.0
   ```

   Publishing it as GitHub's *latest release* is what tells everyone running
   Tau, within a day ([INBOX.md](INBOX.md#a-new-version-of-tau)). Deleting that
   release takes the notice back the same way.

6. **Afterwards**, merge `qa` into `develop` so no fix is lost, and move
   `master`, which holds what shipped, to the released commit.

## Trying an upgrade by hand

`BrightsideInstallIT`, `OlderInstallIT` and `CoviaMigrationIT` upgrade real old
stores on every platform. This checks what they can't: the installer, the
window, and the system's own prompts. Do it once each on Windows, macOS and
Linux, on the first candidate, whose installers are signed, and again when a
candidate changes startup, stored data or the installers.

Use a spare computer or a spare account on one, never one whose Tau matters.
There, start from both of these in turn:

- **the previous release or beta**, set up and used for a few minutes: two
  chats, one renamed; an agent of your own, and another you stopped; a note, a
  skill and a file; a connection with its key; an outside tool connected in
  *Settings → Access*; a scheduled job; a question left waiting in the Inbox;
  light mode and a voice choice. On Windows, remember the passphrase and turn on
  *Start Tau when I sign in to Windows*;
- **an install from before the rename**: unzip
  `src/test/resources/tau/brightside-install/install.zip` into the home folder,
  which gives `~/.brightside`, with no `~/.tau` there. The passphrase is
  `a made-up passphrase`. Its model only repeats what you write and its keys are
  made up, so choose another in *Settings → Models*, with a real key, before the
  chat check. Skip the lines on *Connections*, *Access* and the old version,
  which it has nothing for.

| | Windows | macOS | Linux |
|---|---|---|---|
| Install over the old one | run the `.msi`; uninstall first if the version number is the same | drag to *Applications* and replace, quitting the old one first if macOS asks | `sudo apt install ./tau-….deb`; for the AppImage, replace the file |
| Data folder | `%USERPROFILE%\.tau` | `~/.tau` | `~/.tau` |
| Also check | the install prompt names the publisher; *Start Tau when I sign in to Windows* still works after signing out and in | it opens without a warning about an unknown developer; the tray icon is in the menu bar | the deb and the AppImage both open the same data; the app is in the menu once |

Then, for each:

- [ ] Leave the old Tau running, if the installer lets you, and open the new
      one. (From before the rename: it first offers to bring the data over, and
      `~/.brightside-before-tau` is left behind.)
- [ ] The old passphrase opens it. A wrong one doesn't.
- [ ] If the old one was still running, the new one asks to take over, and the
      old one closes. (It doesn't ask when the setting to take over without
      asking is on.)
- [ ] `backups/` in the data folder has a new `…-before-<version>` folder with
      `venue.etch` in it.
- [ ] No error is shown at the start. Your name is right, and it did not ask
      for one.
- [ ] The assistant is the one you had, under its old name. Every chat is
      listed with its title and opens whole.
- [ ] Carry on an old chat. The reply arrives in the same chat and remembers it.
- [ ] Your own agents are there. One that was stopped is still stopped.
- [ ] Notes, your own skills and files are there.
- [ ] *Settings*: the model, theme, voice and startup choices are as they were.
- [ ] *Settings → Connections*: a key saved before still passes its test.
- [ ] *Settings → Access*: an outside tool connected before still gets in.
- [ ] *Settings → Schedule* lists the old jobs, and *Run now* on one works.
- [ ] A question waiting in the Inbox is still there and can be answered.
- [ ] Quit, open it again, and look once more: nothing has changed, and there
      is no second backup.
- [ ] Go back: quit, set the upgraded store aside, restore the backup
      ([SECURITY.md](SECURITY.md#backups)), install the old version again and
      open it. It is as it was before the upgrade.
- [ ] Open the upgraded store in the old version instead. It refuses, and the
      new version still opens it. (A version with no change to the stored
      format opens it, which is fine.)

Write down the platform, both version numbers and each line that failed. A
failure that loses or hides anything of the owner's stops the release.

## The tag's run

The tag sets the version and gives the macOS and Windows jobs the signing
secrets ([CONFIGURATION.md](CONFIGURATION.md#installed-copies)). It fails
closed: missing credentials, or a signature that does not verify, stop it
before anything is gathered; any run that isn't on a tag is marked UNSIGNED.

A tag is built on a released Covia. `packaging/covia-record.sh` refuses a
SNAPSHOT unless the run was started by hand on the tag with
`allow-snapshot-covia`, and the release notes name the Covia, with its commit
for a SNAPSHOT. Such a run must also be given `covia-commit`: use the commit
*Platforms* tested, from its summary, and the same one for the release as for
its candidate.

The last job, `packaging/release.sh`, takes every platform's installers and
checks each against its own checksums (an installer its checksums do not list
is refused), the tag's version, and its architecture. It adds the jar, writes
one `SHA256SUMS.txt` and notes from this version's section of `CHANGELOG.md`
(or Unreleased), and makes a draft GitHub release, a pre-release when the
version has a suffix. Running it again by hand on a tag redoes that tag's
draft and removes any file on it that the run did not make, so when the run
ends the draft holds only what `SHA256SUMS.txt` lists. A file added after the
run is the publisher's to check. A published release is never changed.

`packaging/release-test.sh`, run by CI, checks these scripts against made-up
runs, and the workflows' rules for tags, `qa`, and secrets.
