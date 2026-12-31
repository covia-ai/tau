# Security and vault recovery

The security properties of Tau as implemented, for reviewers,
operators and anyone testing whether an installation can be recovered. It is
not a claim that the host computer, the Java process, the model provider or
user-installed skills are trusted in all circumstances.

- **One root seed.** It establishes the venue's signing identity and derives
  the key that opens the store. Provider credentials and treasury keys are
  separate secrets.
- **Recovery needs the data.** The phrase reproduces the identity; the phrase
  plus a retained store recovers its contents. The passphrase does not
  reproduce either.
- **Encryption has a scope.** The store and seed envelope are encrypted.
  Logs, configuration, ordinary files and optional remembered credentials
  are not all protected by that encryption.
- **Authenticated loopback is the default.** Configuration can override it.
  Models, tools and integrations may send data to external services.
- **Principals separate venue authority, not processes.** Chat acts as the
  owner's user; the desktop application and embedded venue share one JVM and
  one trust boundary.

The implementation is `Vault`, `Mnemonic` and the recovery flow in
`Tau`; the person-facing flow is [ONBOARDING.md](ONBOARDING.md); the
files are listed in [CONFIGURATION.md](CONFIGURATION.md).

## The recovery invariant

The seed has two independent uses: it creates the venue's Ed25519 key pair,
its `did:key` and its signing authority, including the access tokens the venue
trusts; and it deterministically derives the master key that opens
`venue.etch`. The BIP39 recovery phrase reproduces that seed. Therefore:

> **Recovery phrase + retained `venue.etch` = the same venue identity and the
> same lattice state.**

The phrase cannot recreate data if the store has been lost, and a copy of the
store cannot be decrypted without the seed. The salt is not needed when the
phrase is available: Tau creates a new salt and wraps the recovered seed
under a new passphrase. The salt is needed to unlock the existing identity
envelope with the old passphrase.

## Key hierarchy

```text
new 12-word phrase (128 bits of entropy + BIP39 checksum)
                  │
                  ├─ BIP39 PBKDF2-HMAC-SHA-512/2048, empty BIP39 passphrase
                  ▼
             64-byte BIP39 seed
                  │
                  ├─ SLIP-0010 Ed25519 master derivation, empty path
                  ▼
          PRIMARY ED25519 SEED (32 bytes)
             │                         │
             │                         └─ SHA-256("brightside-etch-v1" || seed)
             │                                            │
             │                                  32-byte Etch master key
             │                                            │
             │                         Etch HKDF-SHA-256 + per-file salt
             │                              ┌──────────────┴──────────────┐
             ▼                              ▼                             ▼
      Ed25519 key pair              ChaCha20 file key          HMAC-SHA-256 header key
             │                              │                             │
      venue DID and signatures       encrypted data records      authenticated v3 header

login passphrase + vault.salt
                  │
                  └─ Argon2id ──► 32-byte passphrase key
                                      ├─ AES-256-GCM ──► identity.enc (primary seed)
                                      └─ AES-256-GCM ──► keys.enc (older installs' keys)
```

New installations generate twelve words; import and recovery also accept
the other standard lengths, up to twenty-four; a phrase entered where a store
already exists must open it before the identity is saved, and there a
shorter phrase of three, six or nine words, made the same way, is taken too.
The BIP39 passphrase is empty, so there is no "25th word". The recovery phrase is a bearer-equivalent master secret and
belongs offline. The raw seed can be revealed under *Settings → Identity*
behind the vault passphrase; it reproduces the identity and the store key but
cannot be turned back into the phrase. A passphrase remembered in plaintext
passes that gate, and the one on *Settings → Secrets*, without being asked
for: anyone who can read the file already has it, so asking would prove
nothing.

## Algorithms and parameters

| Purpose | Construction | Specification |
|---|---|---|
| Recovery words | BIP39 English mnemonic; 12 words by default, from `SecureRandom` | [BIP-0039](https://github.com/bitcoin/bips/blob/master/bip-0039.mediawiki) |
| Phrase to BIP39 seed | PBKDF2-HMAC-SHA-512, 2,048 iterations, salt `"mnemonic"`, 64-byte output | [BIP-0039](https://github.com/bitcoin/bips/blob/master/bip-0039.mediawiki) |
| BIP39 seed to primary seed | SLIP-0010 Ed25519 master derivation, empty path, left 32 bytes | [SLIP-0010](https://github.com/satoshilabs/slips/blob/master/slip-0010.md) |
| Venue identity and signatures | Ed25519 from the primary seed | [RFC 8032](https://www.rfc-editor.org/rfc/rfc8032) |
| Venue access tokens | JWT/JWS signed with Ed25519 (`EdDSA`); `iss`, `sub`, `aud`, `iat`, `exp` | [RFC 7519](https://www.rfc-editor.org/rfc/rfc7519), [RFC 8037](https://www.rfc-editor.org/rfc/rfc8037), [RFC 8725](https://www.rfc-editor.org/rfc/rfc8725) |
| Passphrase hardening | Argon2id v1.3; 64 MiB, 3 iterations, parallelism 1, 16-byte random salt, 32-byte output | [RFC 9106](https://www.rfc-editor.org/rfc/rfc9106) |
| Seed and key-staging envelopes | AES-256-GCM; fresh 96-bit nonce, 128-bit tag, no associated data; `nonce ‖ ciphertext ‖ tag` | [NIST SP 800-38D](https://csrc.nist.gov/pubs/sp/800/38/d/final) |
| Etch master key | `SHA-256(UTF8("brightside-etch-v1") ‖ primarySeed)` | [FIPS 180-4](https://csrc.nist.gov/pubs/fips/180-4/upd1/final) |
| Etch file subkeys | HKDF-SHA-256 with Etch's per-file salt and separate cipher and MAC contexts | [RFC 5869](https://www.rfc-editor.org/rfc/rfc5869) |
| Etch data confidentiality | ChaCha20 random-access overlay with a 256-bit derived file key | [RFC 8439](https://www.rfc-editor.org/rfc/rfc8439) |
| Etch header authenticity | HMAC-SHA-256 over each of two v3 header copies | [RFC 2104](https://www.rfc-editor.org/rfc/rfc2104) |
| Lattice value identity | Canonical CAD3 encodings and SHA3-256 content identifiers, a Merkle DAG | [CAD003](https://docs.convex.world/docs/cad/encoding) |

The `brightside-etch-v1` label is part of the encrypted-store format, not the
product name. It stays fixed so the same seed continues to open the same data.

Argon2id comes from Bouncy Castle; AES-GCM and `SecureRandom` from the Java
Cryptography Architecture; BIP39, SLIP-0010, Ed25519 and Etch from the
Covia/Convex runtime. Versions are in `pom.xml`. The SHA-256 derivation is
used only with a uniformly random seed and is not a password KDF; Etch then
performs its own domain-separated HKDF derivations.

Assistants read Tau's part of this chain from the `recovery-phrase` skill
([SKILLS.md](SKILLS.md#the-shipped-library)), and the store's part of it from
`etch`. How BIP39, SLIP-0010 and a venue's storage encryption work inside is in
Covia's `bip39-details`, `slip10` and `storage-encryption`, which those two
name as children. A change here to something Tau chose changes Tau's two
skills in the same commit.

### Etch confidentiality and integrity boundary

Tau requests Etch v3 with the ChaCha20 cipher and does not encrypt the
index, so the root radix index and file-layout metadata are plaintext; data
records, including their content-address keys and encodings, are encrypted.
File size and layout are therefore visible to someone who copies the file.
The venue says whether its store is encrypted in its own report of its
settings (`v/ops/venue/show-config`, as `storage.stateEncrypted`), a value
it reads from the store itself. Odin and Eir can read that report, and
`StartupTest` holds that it is true of a store launched as Tau launches it,
new or reopened.

Etch v3 is not a whole-file AEAD container. Its dual-copy header, including
the root hash and clean-close state, is authenticated; ChaCha20 gives the body
confidentiality but not a per-record authentication tag, and CAD3's Merkle
structure is not an AEAD tag over every physical byte. Backups are still
required against corruption, malicious modification and storage failure.

A new file carries a non-secret hint derived from the Etch master key, and a
wrong key fails that check before the header is verified, so a wrong seed
fails before the venue starts. Tau uses that property to validate a
candidate recovery phrase before replacing any credential.

## Files and their recovery role

The data home is the directory holding `config.json`, by default
`~/.tau/`. The full listing is in
[CONFIGURATION.md](CONFIGURATION.md); what matters for recovery:

| Path | Protection | Recovery significance |
|---|---|---|
| `venue.etch` | ChaCha20 under the seed-derived key; see the boundary above | **Required** to recover conversations, memory, skills, agents and the secret stores |
| `identity.enc` | the seed, AES-GCM under the passphrase key | With `vault.salt` and the passphrase, recovers the seed. Replaceable from the phrase; rewritten when the passphrase changes |
| `vault.salt` | non-secret, made at setup or by recovery and never by an unlock, and kept when the passphrase changes | Needed for old-passphrase unlock; not for phrase recovery. Back it up anyway |
| `keys.enc` | provider keys from an older install, AES-GCM | Normally absent; moved at launch into the stores inside `venue.etch` |
| `unlock.passphrase` | **plaintext**, after explicit opt-in | Anyone who reads it can unlock the vault. Exclude from ordinary backups; cleared on recovery and when the passphrase changes; Tau says so if the file can't be deleted |
| `tool-token.json` | **plaintext** user bearer token, after explicit opt-in | Anyone who reads it can act as the user until it expires (a day at most). Not needed for recovery; removed on quit and on recovery |
| `claude-code-token.json` | **plaintext** key of the access token `claude-code`, only where the [improvement loop](SELF_IMPROVEMENT.md) has one | Anyone who reads it can read and post in rooms and read the workspace until it expires or is revoked in *Settings → Access*. Not Tau's own file, so quitting leaves it |
| `operator-token.json` | **plaintext** venue operator bearer token, after explicit opt-in | Anyone who reads it can act as the venue itself until it expires (a day at most): its users, adapters and secrets, and relaunching Tau into any jar, since the venue's authority also answers the relaunch card. Not needed for recovery; removed on quit and on recovery |
| `config.json`, `prefs.properties`, `file-roots.json`, `trusted-sites.json`, `claude-code-folders.json` | plaintext, no secrets; folder overrides include local paths and access choices; trusted sites are the owner's changes to `trustedSites`; the Claude Code folders are the ones chosen in Settings, none of which may hold these files or the store ([INTEGRATIONS.md](INTEGRATIONS.md#choosing-folders-in-settings)) | Back up when customised; a snapshot copies them all ([Backups](#backups)) |
| `backups/` | copies of `venue.etch`, `identity.enc`, `vault.salt`, `config.json`, `prefs.properties`, `file-roots.json`, `trusted-sites.json`, `claude-code-folders.json` and an older install's `identity.json`; the store and envelope stay encrypted, the settings files plain | The last five snapshots, and the latest from before a format change ([Backups](#backups)); a copy of the store is as sensitive as the store |
| `skills/`, `files/`, `code/` | plaintext, the owner's own | Outside the encrypted store; back up if they matter. Review third-party skill instructions and the tools they expose; `code/tau` is a checkout Claude Code works in as your OS user, once you turn coding jobs on: a job starts with an allow list of developer commands that run without asking, its file tools open files only in the job's folder, and the rest is refused unless you choose Claude Code's own `auto` checks or the job is given others ([INTEGRATIONS.md](INTEGRATIONS.md#claude-code)) |
| `model-lists/` | plaintext, no secrets: the models each provider listed, and when it was asked ([CONFIGURATION.md](CONFIGURATION.md#the-models-a-provider-offers)) | Not needed; safe to delete |
| `logs/` | plaintext, rotated | Not needed; may contain operational detail |
| `run/` | a copy of the jar a relaunch started from another build | Not needed; it is code that runs as the OS user ([LAUNCH.md](LAUNCH.md#relaunch)) |
| `cache/speech/` | public downloads, each pinned by SHA-256: the speech model and sherpa-onnx's native libraries, which load into the process | Not needed; fetched again only once the owner agrees ([VOICE.md](VOICE.md#voice-typing)) |

Sensitive files are set to mode `0600` where the filesystem supports it; on
Windows they inherit the user's directory ACL. The seed and derived store key
enter the venue configuration in memory just before launch and are never
written to `config.json`; there is no plaintext `venue.key` and no plaintext
legacy mode.

### How vault files are saved

`identity.enc` is the only encrypted copy of the seed, and `vault.salt` and
`keys.enc` are the only copies of what they hold, so the vault never writes
any of them in place, and a save survives a crash while saving. Each save
writes the new bytes to a temporary file beside the target
(`identity.enc.tau-saving`, owner-only from the moment it exists), asks the
operating system to flush it to the disk, then renames it over the target in
one atomic step and flushes the directory where the platform allows (Windows
does not open a directory for that). Until the rename the previous copy is
untouched, so a crash, a power cut, or a failed write leaves either the old
copy or the new one, whole. Where the filesystem cannot rename atomically,
the old copy is set aside as `identity.enc.tau-previous` while the new one
moves in, and removed only once the new one is in place and flushed.

Before the vault is read, at start-up and at every unlock or recovery, Tau
tidies what an interrupted save left. A leftover `.tau-saving` file is
removed and never used, since a torn copy cannot be told from a whole one
without the key. A copy left aside as `.tau-previous` is put back, as the
last one known whole. A first save that never finished therefore leaves no
vault, and Tau starts onboarding again. How far a flush reaches the disk
itself is up to the operating system and the drive.

## Backups

`Backups` snapshots the data store into `backups/<date>-<reason>/` in the data
folder: before a new build first opens the store (when any schema upgrade
runs, with the store still closed; a build is known by its version and when
it was built, recorded in `last-build` with the format it left the store in),
and when the owner chooses *Back up now* (*Settings → General → Data store*). A
snapshot holds `venue.etch`, `identity.enc`, `vault.salt`, `config.json`,
`prefs.properties`, `file-roots.json`, `trusted-sites.json`,
`claude-code-folders.json` and, before an
older install's name is in the store, its `identity.json`
(`Backups.FILES`). It never holds `unlock.passphrase`, `tool-token.json`,
`operator-token.json` or `keys.enc`, so opening a snapshot takes the
passphrase or the recovery phrase, as the store itself does. A snapshot's
`identity.enc` stays under the passphrase it was taken with: after recovery
or *Settings → Vault* sets a new one, an older snapshot still opens with the old passphrase, so
delete the snapshots if the old one may be known to someone else: *Delete
backups…* beside *Back up now* removes them all, after asking, and says how
many it couldn't. One left in part holds `PARTLY-DELETED.txt` and is tried
again at the next snapshot. Snapshot
folders and files are the owner's alone (`rwx------`, `rw-------`) where the
filesystem has POSIX permissions. The last five are
kept, and beside them the latest from before a build that changed the stored
format, since an older build can only open that one. An upgrade has one snapshot
however many starts it takes: a start that fails may already have changed the
store, so the next makes no other, and none is pruned until a start succeeds.
A build from before this rule, run again, prunes by count alone. `skills/`, `files/` and `code/` are outside the store and outside
snapshots; back them up separately if they matter.

**When the snapshot before an upgrade can't be made**, for want of disk space
say, Tau asks before it opens the store: try again, go on without a backup, or
quit. A launch with nobody to ask (`--unlock`) stops with the reason, having
changed nothing. A copy that fails part way is removed, and no older snapshot
goes to make room for it.

**Restoring a snapshot.**

1. Quit Tau (tray icon → Quit), so nothing holds the store.
2. Move the current `venue.etch` (and `identity.enc` and `vault.salt`, if
   restoring those too) aside, out of the data folder, rather than deleting
   them.
3. Copy the snapshot's files into the data folder.
4. Start Tau and open it with the passphrase, or the recovery phrase.

A snapshot taken while Tau ran (*Back up now*) restores like
a store that was not closed cleanly: Tau checks and rebuilds it at the first
start ([LAUNCH.md](LAUNCH.md#when-the-store-was-not-closed-cleanly)).
Keep the moved-aside files until the restored data is verified.

## Recovery procedure

**What to back up.** The recovery phrase, offline and apart from the computer;
and consistent backups of the whole data home, above all `venue.etch`. Quit Tau before copying so the store records a clean
close. Keep the original until the recovered installation is verified.
Recording the non-secret venue DID and public key beside the backup gives an
independent fingerprint to compare afterwards; the identicons on the Identity
page are a quick visual aid, and a reviewer compares the full value.

**Forgotten passphrase.** From the unlock screen, choose *Forgot passphrase?*,
enter the phrase and a new passphrase. Tau then:

1. normalises and checksum-validates the words;
2. derives the candidate seed through BIP39 and SLIP-0010, and the candidate
   Etch master key;
3. if a store exists and is not open, opens it far enough to check the key
   identity and authenticate the header; if the venue is running, compares the
   candidate with the in-memory seed;
4. only then makes a new `vault.salt` if it is missing or damaged (a damaged
   one is kept as `vault.salt.damaged`) and writes the recovered seed into a
   new `identity.enc`; once that is saved, clears the remembered passphrase and
   the tool logins, and deletes any `keys.enc`;
5. launches the venue with the recovered seed and reopens the store.

With `identity.enc` gone altogether, Tau starts as a new install: import the
phrase there. The store keeps its owner, and the name typed becomes how Tau
addresses them.

Without a store, step 3 has nothing to validate and recovery restores the
identity only. A valid but unrelated phrase is rejected when a store is
present because it cannot authenticate the header. Afterwards, verify the DID
and public key, look at conversations and memory, and confirm the expected
slug is in use. Provider keys reopen with the store; nothing to re-enter.

**Recovery matrix.**

| Material retained | Identity | Lattice data | Provider keys |
|---|---|---|---|
| Whole data home + passphrase | Yes | Yes | Yes |
| `venue.etch` + phrase | Yes; new envelope and salt are made | Yes | Yes |
| `venue.etch` + raw seed | Yes, with Convex tooling | Yes | Yes |
| Phrase only | Yes; same seed and venue identity | No; an empty store can be created | No |
| Envelope + salt + passphrase, no store | Yes | No | No |
| `venue.etch` alone | No | No | No |

There is no online recovery service, no escrow and no operator backdoor.

### Changing the passphrase

*Settings → Vault* changes the passphrase of an unlocked Tau
(`Tau.changePassphrase`, `Vault.changePassphrase`). It always asks for the
current passphrase, even one stored on this computer. No operation does this,
so an agent or an outside tool cannot, and the passphrases reach no log or job.

- **One file changes.** The seed in `identity.enc` is encrypted again under a
  key from the new passphrase and saved as [above](#how-vault-files-are-saved),
  so a crash or a full disk at any moment leaves the old passphrase or the new
  one working. `vault.salt` is kept because a new salt would be a second file,
  and a crash between the two would leave neither working. The salt is not a
  secret, and a different passphrase gives a different key under it.
- **What stays.** The seed, the store and its keys, the recovery phrase, the
  named tokens and the logins for local tools: none depends on the passphrase,
  and the owner has just proved who they are. Recovery, where they could not,
  withdraws the tool logins.
- **What goes.** A stored passphrase, with opening Tau or starting at sign-in
  without asking, as in recovery. It goes only after the new envelope is in
  place, so a change that fails leaves the stored one working.
- **Old copies.** Each backup, and any other copy of `identity.enc`, still
  opens with the passphrase it was made under, and the seed inside is the same.
  So does the folder kept from an
  [older install](CONFIGURATION.md#moving-an-older-install-to-tau), which may
  also hold its stored passphrase in plaintext. The page counts the backups and
  names that folder, but deletes neither.
- **What it can't undo.** Someone who has already opened a copy has the seed,
  and any token or login they took still works: revoke those in
  *Settings → Access*.
- **An older install's `keys.enc`** is under the old passphrase, so its keys
  move into the secret stores first. If they can't, the change is refused.
- **A missing or damaged vault file** is said to be that, not a wrong
  passphrase. Put `identity.enc` and `vault.salt` back from the same backup,
  which opens with the passphrase it was made under. With no backup, lock
  Tau and use the recovery phrase under *Forgot passphrase?*. The unlock window
  says the same. One exception: a `vault.salt` of the right length with other
  contents can't be told from a wrong passphrase.

## Authentication and network exposure

By default the venue binds HTTP to `127.0.0.1`, and Covia also opens IPv6
loopback `::1`; both reach only this computer. It disables the anonymous public
principal, requires venue authentication for the API, MCP and A2A, and, while
bound to loopback, permits browser Private Network Access preflights so local
web tooling can reach the authenticated API. Bound to any other address, the
venue refuses those preflights unless `allowPrivateNetwork` is set. Browser
pages may call the venue only from this computer (`corsOrigins` is
`"loopback"`). Covia's own default also lets in Covia's hosted apps, and any
website once the venue is bound beyond this computer or `trustedProxies` names
a proxy, which could then read the venue's discovery route (`/api/v1/status`,
which answers without a key and names the venue, its identity and its version).
These are defaults: `config.json` overrides the venue map, including bind, CORS
and authentication. The endpoint is plain HTTP; binding beyond loopback needs a
TLS boundary and restrictive policy, and a reviewer inspects the effective
configuration first. Authenticating is
not admission: the venue creates no user on first sign-in, so a process on
this computer that signs its own login with a fresh key is refused, and only
the owner, the users the owner adds and the named tokens and logins the owner
makes can act ([CONFIGURATION.md](CONFIGURATION.md#venue)). Tau never turns
that on while the venue is bound beyond loopback. Reaching it from
another computer does not need that: Tailscale's serve, run on this computer,
leaves the venue on loopback and carries HTTPS to the tailnet devices its
policy admits, each request still needing a key
([TOOL_ACCESS.md](TOOL_ACCESS.md#from-another-computer-over-tailscale)).

*Settings → Access* makes two kinds of access, and says which it is making.
Outside tools get named tokens: *Connect a tool…*, the page's one action,
makes one with a scoped preset and gives the tool's settings. Logins, the
*Unrestricted* preset and keys that last until revoked, which carry everything
the user can do or never stop on their own, sit behind *Show advanced
options* with a warning and a confirmation, each login in a dialog of its own
behind a second warning, and show at once only when a local login is already
kept. A key or login copied from the page is cleared from the clipboard after
a minute if nothing else was copied meanwhile, and so is a value copied from
*Settings → Secrets*. A stored key or value that you show in either page's list
is hidden again when you leave the page; one just made stays until you press
*Done*. No scoped preset names Claude Code's tools; a preset that can
hand the assistant work says beside it that the assistant can run commands.

- **A login** is an Ed25519-signed bearer token for the current user or, as an
  advanced option, the venue operator: `iss = aud = <venueDID>`, `sub` the
  chosen principal. Its requests are that principal's. It is shown for copying
  and never persisted. The exceptions are opt-in, each by its own setting:
  *Keep a login as you for local tools* writes a user login to
  `tool-token.json`, and *Keep a venue operator login for local tools* writes
  an operator login to `operator-token.json`. Each is valid for a day and
  replaced every hour while Tau runs, so a tool on this computer can read it
  at each connect; each is deleted on quit, on *Lock* until the
  next unlock, when its option is turned off, and on recovery, which also
  turns both options off. Treat a copied login as a password until it
  expires.
- **A named token** is a Covia access token for the venue's MCP and A2A
  endpoints: its requests are the user's, but only within the caps set on it,
  and at MCP only with the tools it lists. The agent sees the token named on
  each turn. Tau makes, remakes with a new key
  and revokes it in-process as the user in person (`Tokens`), so its key never
  passes through an operation's result or the model. The venue keeps the key
  sealed under its secret store (`adapters.token.keepRawTokens`, on by
  default); Settings shows it again behind the passphrase, as a secret's
  value. A named token expires after the lifetime chosen when it is made:
  30 days unless the owner picks 1, 7, or 90 days, or until revoked.
  An agent the owner lets do so makes one through Tau, an envoy's among them,
  with the same key handling: the key is left out of the result
  ([PERMISSIONS.md](PERMISSIONS.md#access-tokens)).

Instance takeover invokes only `v/ops/brightside/info` and
`v/ops/brightside/shutdown`, the names an older build answers to as well, each
with an operator token of its own made to last ten seconds, as long as the
request may take; a venue also allows a minute for clocks that differ
([LAUNCH.md](LAUNCH.md)).

The desktop chat acts as the named user, not the operator, and Covia's
capability checks remain the boundary between principals. The user has no key
of its own; the venue key signs for it and is shown separately on the Identity
page. The identity record in the store pins slug and DID, and launch requires the saved DID to
equal `<runningVenueDID>:u:<slug>`, so a copied or edited profile cannot move
the UI to another principal. The in-process application and the venue share
one trust boundary.

## External requests

Covia records a request's route separately from its content and renders it
as a `From` line before the message for the model. The route names authenticated
principals and handovers through tokens, channels, agents and sudo. A token
identifies its issuer, not the person holding it. A copied label in message
text cannot replace the recorded route. Unreadable routes are marked unknown.
Covia leaves the line out when the owner's messages, or those through one
token, keep arriving the same way, so the last line covers what follows it.
Tau tells its agents how to read all this in `TauAdapter.REQUEST_PROVENANCE`. In the chat, *via* names the token,
channel, room or other user a message came from, read from the same record and
never from the words sent with it
([TOOL_ACCESS.md](TOOL_ACCESS.md#who-a-message-came-from)).

**A signed owner login does not identify an external tool.** An MCP request
using one, including Tau's optional local-tool login, reads as from the owner,
signed in over MCP. That says how it arrived, not which tool sent it. Use a
named access token when the agent needs to tell the tool from the owner; a copied login
cannot prove the owner's presence or intent.

Tau's shared context and the gods' instructions require the whole route to
be considered: an external sender does not become the owner merely because
an intermediate call acts with the owner's authority. Token use, scheduled
work and agent messages are not evidence of the owner's present approval.
The ask bridges preserve provenance and token context while explicitly
granting a request to the named god ([GODS.md](GODS.md#the-bridges)).
A new agent cycle starts as that agent; the incoming messages keep
their routes, but its outgoing work does not automatically inherit every
source that influenced it.

**Provenance informs judgement; it does not confine the agent.** An admitted
request can cause the assistant to use its own authority. Its caps are checked
at actions, but they are not automatically reduced to the external sender's
caps. A new install's assistant holds the scoped assistant set, whose
overwrites, deletes, and grants of permissions ask the owner first, scheduled
runs included ([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)); an older
install's keeps Unrestricted until the owner switches it on its page. Routine
chat setup preserves the caps an agent has ([SKILLS.md](SKILLS.md)). A model persuaded
by hostile content can still misuse any power it holds. Native code running
in the process is outside that boundary ([ARCHITECTURE.md](ARCHITECTURE.md)).

The regression tests check route preservation, separation of forged content
from provider-facing attribution, token enforcement and persistent agent
restrictions. They do not establish resistance to every prompt injection or
test a production model's judgement. Enforced approval for consequential
actions and route-specific trust remain design work in [TRUST.md](proposals/TRUST.md).

## What the main assistant may do

A new install's assistant holds the scoped assistant set, not Unrestricted
([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)): everything its shipped
skills and tools use, within the owner's namespace. Its overwrites and
deletes, replacing a stored key, and giving another agent permissions raise an
approval in the Inbox and wait for it, scheduled runs included
([SKILLS.md](SKILLS.md#deletes-and-overwrites-wait-for-you)), unless the owner
has allowed a kind of change outright on its page. It may list the
owner's access tokens, but not create, change or revoke one, or read its key:
it asks Odin to make one and Thor to revoke one, as the owner allows in
*Settings → Access* ([PERMISSIONS.md](PERMISSIONS.md)).
An older install's main assistant loses that right at the next launch; another
agent made from the same set keeps it, each use asking first, until the owner
changes its permissions on its page. The assistant may use its
Moltbook key without seeing it, at Moltbook only. It has no blanket use of stored keys or
connected accounts and no internet of its own: each platform the owner
connects on *Settings → Connections* gives it the use of that platform's
keys, and outbound requests, at that platform's address only. A connected
account is usable only once Tau completes its connection, and then only at
its provider's addresses
([CONNECTIONS.md](CONNECTIONS.md#what-your-agent-may-do-with-a-connection)).
It reads public web pages and searches through Tau, holding no key for either
(a search provider's key is used by Tau itself, at that provider alone,
[CONNECTIONS.md](CONNECTIONS.md#web-search)): once a chat
has used the owner's private data, Tau asks before it opens a new site, a
long or encoded address, or sends a search, and a run with nobody there is
refused with an Inbox notice ([SKILLS.md](SKILLS.md#reading-the-web)). The
trusted sites that never ask are changed only by the owner, on the Web
reading tab, each change a recorded job no agent can make
([CONNECTIONS.md](CONNECTIONS.md#web-reading)). A site the chat may open
that is not trusted asks again before an address that would take what the
chat has sent it past 2,000 characters, counted from when it turned private
or the site was last allowed for the chat, showing the running total; the
allowance ends with the chat or a restart.
A prompt-injected assistant can still misuse a connected platform within what
its token allows, so pick read-only tokens. Its model's key is used for each
turn by the agent loop, not by the assistant's tools, so it needs no grant.
It cannot sign with a stored seed (Njord signs, from his own treasury) or set
up a Discord or Telegram bot (the owner does); a bot's token is used as its
owner. No grant binds what an Unrestricted agent does with a stored key or
connected account, so having one beside a connection is the owner's choice
alone, made after a warning, and Tau then keeps each key that has one site to
it with a Covia rule. The agent can still delete or replace the key
([CONNECTIONS.md](CONNECTIONS.md#what-your-agent-may-do-with-a-connection)). An older
install's Unrestricted assistant uses tokens stored before then unbound, until
they are connected again or it is switched to the scoped set. It cannot widen its own caps,
take its own gates off, or make an agent with more than it holds; it can still
ask an Unrestricted agent of the owner's, or a god, to do what it may not, and
that agent acts under its own caps. An older install's assistant keeps Unrestricted until the owner chooses
*Use the scoped set* on its page; *Make it Unrestricted* there is labelled
with what it gives up. The gods keep their own caps.

A god's bridge, run as one of the venue's users through Covia's `user:sudo`
([GODS.md](GODS.md#the-bridges)), reaches only a user this venue has
registered and not deleted, so sudo never brings a principal into being. Odin adds a user
(`user/create`) or issues a grant over the venue's resources (`ucan/issue`) only once
the owner approves that call in the Inbox. The approval card shows every field
Covia reads for the call (`did` or `username` for a user; `aud`, `att` and
`exp` for a grant), naming a user of this venue by name and any other DID in
full, and the bridge refuses any other field before it raises the card
(`OwnerApproval`): a sign-in key never rides along with a new user, and a
grant never passes on proofs ([ODIN.md](ODIN.md#how-he-judges)).

Covia's `test` adapter is off in a real install, and on only while the owner's
model is the offline echo bot ([CONFIGURATION.md](CONFIGURATION.md)).

## Runtime secret handling

- `DLFS_KEY` is the key Covia makes for a user's personal drives. Without it
  every file in them is out of reach for good, so *Vault → Secrets* lists it
  but neither forgets nor sets it (`Tau.DRIVES_KEY`).
- A chat message is checked before it is sent. Text shaped like a key
  (`KeyShapes`) can be stored as a secret instead. Personal data
  (`PersonalData`: a card number passing Luhn, an IBAN passing its check, a
  Singapore NRIC or FIN with its check letter, a US social security number
  written ddd-dd-dddd, a UK National Insurance number) stops the message until
  the owner chooses to send it anyway, remove it, or, when they have a private
  agent that keeps its work on this computer, ask that agent instead. The
  agent offered is one other than the chat on screen whose record is still
  private (`PrivateAgent.state`); of several, the one used last, else the
  first by name. Choosing it switches the chat to that agent's latest
  conversation and sends the message there as the owner's, only once that
  chat is bound (`PrivateHandoff`); it never reaches the agent the owner was
  talking to, and a switch that fails or lands elsewhere sends nothing.
  Detection is by form and checksum only, so it misses what is written
  differently; it is a guard against accidents, not a filter.

- A connection's test runs in Tau, not through an agent: the stored token is
  decrypted in memory for one fixed https read to the connection's own
  address, with no redirects, and only the outcome is kept
  ([CONNECTIONS.md](CONNECTIONS.md#testing)).

- An MCP server's token, pasted or from a browser sign-in
  ([CONNECTIONS.md](CONNECTIONS.md#signing-in)), is kept sealed in Tau's own
  `McpServersAdapter` state under a key derived for it alone
  (`SecretStore.sealingKeys` with `tau/mcp-servers/tokens/v1`), written and
  read directly and never through an operation. It is not in the owner's
  secret store, so no `secret/use`, Unrestricted included, can name it: the
  owner's tool switches hold for every agent. The access token is kept as the
  server's `MCP_<NAME>`, which Tau's own MCP servers operations read,
  sending it only to the address the owner's record holds. Everything else
  of a sign-in (the refresh token, the client secret, the sign-in, token and
  revocation addresses, and the scopes) is sealed together as `OAUTH_<ID>`
  beside it. An older install's tokens move there from the owner's store when
  it next opens. A sign-in moved that way needs signing in again, since an
  agent could have written its addresses there. A renewed refresh token is saved before the new
  access token. Tokens never appear in logs, job records or diagnostics;
  `KeyShapes` masks Google's client secret, access token and refresh token
  shapes, Tau's own access tokens (`cvtok_`), and Vercel's prefixed tokens (`vcp_`, `vci_`, `vca_`, `vcr_`,
  `vck_`). An older Vercel token is 24 letters and digits with nothing of its
  own, like many ordinary ids, so *Copy diagnostics* masks it, and every
  other connection token, by matching the values the owner stored for the
  catalogue's platforms and the MCP servers' sealed tokens, not by shape. The listener for the browser's answer binds only `127.0.0.1`,
  takes one answer with the right state and Host, and closes. *Sign out*
  revokes at the provider and deletes both.

- Tau signs in to the paid plan's service with identity tokens it writes
  itself, signed with the Home's venue key and addressed to that service
  alone. The only one stored is for model calls (`TAU_PLAN_TOKEN`, in the
  owner's secret store). A copy of it can use the included models within the
  plan's limits until it ends, at most a day after it was written, or sooner
  if the owner chose so. It can't read the plan, raise a limit, open billing,
  or be used at another service, and whoever holds it can't renew it: each of
  those needs the venue key. It can't be cancelled before it ends. Tokens that
  manage the plan last five minutes, are written one for each request, and
  are never stored. A refusal from the service can change how long a token
  lasts and the time Tau writes in it, never whom it is for or what it may do
  ([PLAN.md](PLAN.md#signing-in)).

- Where Tau itself sends one of the owner's secrets (its MCP servers
  operations and their Test, web search through the owner's provider,
  Moltbook), it removes that secret from the reply before an agent sees it
  (`SecretEchoes`).

- Passphrase and temporary seed arrays are cleared on the paths that expose
  them, best-effort. Java strings, UI components, the clipboard, provider SDKs
  and JVM copies cannot be reliably zeroed; use seed export and token copy only
  in a trusted desktop session and clear the clipboard after.
- The seed and derived keys necessarily exist in the running JVM; a debugger,
  a malicious same-user process or a compromised JVM can read them.
- Undo in a text input cannot bring back a secret (`Undo`). Password fields,
  the recovery phrase and the words asked back from it, and a pasted MCP
  configuration keep no undo history, and neither does read-only text, where
  keys and the seed are shown. Text the app takes out of the message box, such
  as a key moved into a secret, is forgotten with it, and *Lock* forgets what
  every input in the window held.
- *Lock* clears the user's UI and session state but leaves the
  venue running: a session lock, not key erasure. Named tokens made for outside
  tools keep working while Tau is locked; revoke one in *Settings → Access* to
  stop it. Quit to release in-memory keys.
- Model calls send the assembled context to the chosen provider under its
  terms; a local model avoids that disclosure.

## Assumptions and limitations

- The phrase compromises both identity and any copied store, because both
  converge on one seed by design. Keep it apart from data backups.
- The minimum passphrase length is eight characters; Argon2id raises the cost
  of guessing but cannot make a weak passphrase strong.
- The remembered passphrase is plaintext by the owner's decision and relies
  only on OS-account and filesystem protection. While it is remembered, the
  reveals it would otherwise gate (the primary seed, a secret's value) open
  without asking. Starting at Windows sign-in, which needs it, brings the
  app up unlocked for whoever signs in to that Windows account. Only the owner
  can turn that on, but while it is on, the jar Windows starts is whichever
  one the app last ran from, including one Odin or the improvement loop
  relaunched it into.
- Etch's index is plaintext and its body cipher is not whole-file AEAD.
- Recovery deletes any `keys.enc`, which only the forgotten passphrase could
  open, before it rewrites the identity envelope, so keep an untouched backup
  until it succeeds. A failed rewrite leaves the old envelope whole and never
  invalidates the phrase or the store key.
- A custom store path is recovery metadata the phrase does not reproduce.
- Filesystem ACLs, disk encryption, backups, malware protection and physical
  security are the host's responsibility.
- Capabilities constrain venue operations, not native code. Odin can load
  modules and relaunch into another jar, the latter only once the owner
  approves its SHA-256 on an Inbox card; Claude Code runs as the OS user.
  Those paths can reach data and keys outside venue capability checks.
- Web reading bounds a slow leak to a site a chat was allowed, and makes it
  visible; it does not stop one. A chat that has used private data can still
  send up to 2,000 characters in addresses to each site it was allowed before
  Tau asks again, and an address can carry data in ways no check of its shape
  will catch. The running total for each site shows on the approval card and
  under *Sites allowed in chats*.
- External-message caution is prompt policy. Route-specific delegated
  authority is proposed in [TRUST.md](proposals/TRUST.md), not enforced today.
- Separating the signing seed from the store key, and transactional rekey, are
  [tau#5](https://github.com/covia-ai/tau/issues/5).

## Reviewer verification

`MnemonicTest`, `VaultTest`, `VaultSavingTest`, `SafeFileTest`,
`ChangePassphraseTest`, `PassphraseChangeTest` and
`RememberedPassphraseTest` verify deterministic phrase-to-seed derivation,
authenticated failure on a wrong passphrase, preservation of the salt,
rejection of a wrong recovery seed, reopening the same stored value with the
same seed under a new passphrase, that a save which fails partway or a
leftover temporary file leaves the old identity opening, that a power cut at
each step of a passphrase change leaves one of the two working, that a vault
from the first build can change its passphrase, that a failed recovery forgets
nothing and setup replaces no identity it did not write, and the plaintext
remembered-unlock contract:

```shell
mvn "-Dtest=MnemonicTest,VaultTest,VaultSavingTest,SafeFileTest,ChangePassphraseTest,PassphraseChangeTest,GettingBackInTest,RememberedPassphraseTest" test
```

*Platforms* also runs `tau.tools.UnlockCheck` on every system: a first start
that fails and is tried again, unlocking, a changed passphrase, recovery with a
damaged `vault.salt`, and setup over data already there, each through Tau's own
windows across real launches, with no passphrase left in any file or log.

A release review adds a copy-based drill: create a test installation, record
its DID and public key, write a distinctive marker, quit, copy the data home,
discard the passphrase, recover the copy from the phrase, and compare the
fingerprint and the marker.
