# Two whole Brightside installs

Data folders written by Brightside builds from before the rename, for
`BrightsideInstallIT` to bring over and open. Everything in them is made up:
the owner, the passphrase, the keys and the identity seed.

| Files | Built from | Covia | What it holds |
|---|---|---|---|
| `install.zip`, `expected.txt` | `66e0aa32`, 11 November 2026 | 0.11.0, the release | a name changed since setup, a model and preferences, the gods, two chats with the assistant, an agent with a pinned skill and narrow rights that was stopped on purpose, notes, a skill, provider and Moltbook keys, two scheduled jobs, a waiting question, a file, a personal drive, a treasury budget |
| `first-install.zip` | `e47aae54`, 26 August 2026 | 0.9.5, the release | the owner's name and a provider key in files beside the store, as builds then kept them, two chats, a note, a skill, a secret, a scheduled job, a waiting question |

`expected.txt` is how the November build showed its chats
(`V0Install.describe`).

`BrightsideInstall.java` and `FirstInstall.java` made them. They compile only
in those builds, so they are kept here as records and not built. To make one
again:

```
git worktree add --detach ../tau-old 66e0aa32
cp src/test/resources/tau/brightside-install/BrightsideInstall.java ../tau-old/src/test/java/brightside/
cd ../tau-old
mvn test -Dtest=BrightsideInstall -Dbrightside.install.out=<empty directory>
```

then zip the `.brightside` folder it made, and copy that and `expected.txt`
here. `FirstInstall.java` goes in `src/test/java/covia/brightside/` of
`e47aae54`.
