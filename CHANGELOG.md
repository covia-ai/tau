# Changelog

What changed in Tau, newest first. Each entry names the doc that explains
the design; the docs say how things are, this file says what changed. Add to
**Unreleased** in the same commit as the change (see `AGENTS.md`).

## Unreleased (1.0.0)

### Calmer screens

- A calmer look: everyday text in two sizes, one meaning per colour, small outlined buttons for actions inside the app with red text for removals, and underlines only for links that leave the app (DESIGN.md).
- New agent explains its permissions in a sentence, and why Unrestricted isn't available while something is connected, in amber (CONNECTIONS.md).
- An agent's page shows who it is, its permissions with *Change permissions*, and its model at the top, with the technical rows kept under *Details*; the agent's name and an info button in the chat header open it (IDENTITY.md).
- A chat that has used private data shows an amber *Private* chip in its header (SKILLS.md, PRIVACY-ON-YOUR-MACHINE.md).
- A step waiting for the owner shows *Waiting for you* instead of *Failed*, then *Approved*, *Allowed*, *Declined* or *Blocked* once they answer, and its turn no longer carries an "Unverified" note (DESIGN.md).
- Inbox cards from Tau's change checks say what changes in plain words, with the path and operation under *Details*; answered cards keep their answer and drop their choices (INBOX.md).
- Tool server tools show plain labels and chips that explain themselves: *Can make changes*, *Only reads*, *Not sure* (CONNECTIONS.md).
- Pop-up text is narrowed a little rather than end on a single word (DESIGN.md).

### Connections

- **Settings → Connections**, with Platforms, MCP servers and Web reading
  tabs beside the Discord, Moltbook and Claude Code ones
  ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- **Platforms.** A catalogue of platforms (GitHub, GitLab, Linear, Jira,
  Notion, Slack, Sentry, Cloudflare, Vercel, Confluence, Zendesk, Shopify,
  Trello, Datadog and more), each with Tau's own skill. Paste a token to
  connect; *Test* checks it against the platform. Every stored key and
  connected account is bound to its own platform's addresses, so it can't be
  sent anywhere else.
- **MCP servers.** Add remote MCP servers by address, test them, switch each
  tool on or off, or paste an `mcpServers` configuration. Agents reach them
  only through `v/ops/mcp-servers/tools` and `v/ops/mcp-servers/call`.
- **Agents know the owner's MCP servers.** `v/ops/mcp-servers/list`, pinned
  into every agent's context and run before each turn, names each server and
  its host, so asking for work in a connected service no longer needs the
  server named; the platforms skill checks it before saying a service isn't
  connected. Private agents are told they can't use them
  ([CONNECTIONS.md](docs/CONNECTIONS.md#mcp-servers)).
- A tool's description on the MCP servers tab shows two lines, with *Show
  more* (`ClampedText`) ([CONNECTIONS.md](docs/CONNECTIONS.md#mcp-servers)).
- The Record's *Left this computer* shows a call to an MCP server added in
  Tau by its name and host ([PRIVACY-ON-YOUR-MACHINE.md](docs/PRIVACY-ON-YOUR-MACHINE.md)).
- **Browser sign-in for MCP servers.** One-click providers and Google
  Workspace with the owner's own Google client: code and PKCE on a loopback
  address, discovery, registration, and tokens kept fresh. A sign-in that
  needs the owner again leaves an Inbox notice.
- Cancelling a browser sign-in after the browser came back keeps nothing:
  before, the tokens were still stored and kept fresh with no server added
  ([CONNECTIONS.md](docs/CONNECTIONS.md#signing-in)).
- An MCP server or sign-in server that sends its headers and then never
  finishes its answer no longer holds *Add*, *Test*, *Replace token*, a
  token renewal or *Sign out* for ever: the whole answer must come in time
  (`WholeAnswer`; [CONNECTIONS.md](docs/CONNECTIONS.md#testing-a-server)).
- A tool you switched off on an MCP server stays off even when one refresh
  doesn't list it; before, it came back on at its default when it reappeared
  ([CONNECTIONS.md](docs/CONNECTIONS.md#mcp-servers)).
- The Confluence, Jira, Zendesk, Shopify, Cloudflare and Trello skills name
  the bare site as the base and their paths from its root, so an agent no
  longer builds addresses such as `/wiki/wiki/…`
  ([CONNECTIONS.md](docs/CONNECTIONS.md#platforms)).
- Google's setup now says the client secret is kept encrypted apart from
  your secret store, which is where it is ([SECURITY.md](docs/SECURITY.md)).
- MCP tokens and sign-ins are sealed in the MCP servers adapter's own state
  under a key derived for it alone, moved there once from the vault
  ([SECURITY.md](docs/SECURITY.md)).
- **Web search platform.** Bring your own Tavily or Exa key; searches go only
  through Tau's search operation.

### Reading the web

- Agents read public pages and search through two Tau operations,
  `v/ops/tau/fetch` and `v/ops/tau/search` (`WebGateway`); no agent holds a
  general web grant ([SKILLS.md](docs/SKILLS.md#reading-the-web)).
- Once a chat has used the owner's private data, a new site, a long or
  encoded address and every search ask first. A run with nobody there is
  refused and leaves an Inbox note.
- A chat is private from its first turn when its agent's pinned context
  carries the owner's data, including anything remembered. This is strict on
  purpose; SKILLS.md says why and what the owner can do.
- A task handed over starts as private as the chat that handed it over.
- Each site a private chat was allowed has an address allowance of 2,000
  characters, after which it asks again, with the running total on the card.
- **Web reading** tab: the trusted sites list (names many unrelated sites
  share, such as `co.uk` or `github.io`, are refused), the search key in
  use, and the sites each chat was allowed, with *Forget*. Changes run as the
  owner's own job with a one-time ticket.
- The address the reader reaches is the one it checked, for every redirect.
- A web card closed without an answer (declined, withdrawn, expired) no
  longer blocks the request: only *Block* blocks, and the same request asks
  again with a new card ([SKILLS.md](docs/SKILLS.md#reading-the-web)).
- *Allow this site* answered after the agent stopped waiting lets the
  address the card was about through when the agent tries again; a long or
  encoded address no longer raises the same card in a loop
  ([SKILLS.md](docs/SKILLS.md#reading-the-web)).
- Pages and feeds are turned into text in one pass, so a page made of
  opening tags that never close (megabytes of `<svg `) no longer holds a
  processor for minutes after it was read; a normal page reads exactly as
  before (`WebPages`; [SKILLS.md](docs/SKILLS.md#reading-the-web)).

### Privacy

- **Private agent template**: a model served by Ollama on this computer and
  no way off it; its chat shows *Stays on this computer*
  ([PRIVACY-ON-YOUR-MACHINE.md](docs/PRIVACY-ON-YOUR-MACHINE.md)).
- **"Left this computer"** filter on the Record: every step that sent
  something off the computer, by destination, including each redirect hop,
  MCP server calls and steps Tau can't place (shown as unknown).
- **Check before you send**: card numbers, IBANs and national ids typed into
  chat are stopped, with the choice to ask the private agent instead.

### Security

- No Unrestricted agent while anything is connected, and no connection while
  an Unrestricted agent exists (`UnrestrictedGuard`).
- The owner's secrets are removed from replies that echo them, in raw,
  URL-encoded and base64 forms (`SecretEchoes`).
- Vercel tokens are recognised and masked in copied diagnostics; stored
  connection tokens are masked by value.
- Deletes, overwrites and giving an agent permissions ask the owner first;
  new main assistants are scoped ([IDENTITY.md](docs/IDENTITY.md)).
- Wide permissions can't be given through the gods.
- Odin's approval card for adding a user or issuing a grant shows everything
  Covia would act on: the bridge refuses any other field, a sign-in key with a
  new user, and proofs passed on with a grant, and names a user by
  `username` as well as by DID. A god's sudo reaches only a registered user,
  so it never brings one into being ([ODIN.md](docs/ODIN.md),
  [GODS.md](docs/GODS.md)).
- A chat captions a message *via* a token only from the venue's own line at
  the head of a task, on a turn the venue wrote, so a post or chat message that
  names a token, or copies that line, is not shown as coming through that token
  ([CONFIGURATION.md](docs/CONFIGURATION.md)).

### Screens and behaviour

- A Moltbook check-in reads ten top-level comments of a post at a time, without the fields every comment repeats, and only the unread notifications, so it carries far less through later turns (CONFIGURATION.md).
- Access page: connected tools first, one Connect action, logins behind
  *Advanced*.
- Claude Code settings: clearer controls; Tau's default Claude Code project
  loads no MCP servers.
- Tau's own Inbox asks stay answerable after a restart.
- **Inbox answers carry the chat on.** Allowing a site, blocking a request,
  or approving or declining an overwrite or delete after the agent stopped
  waiting is kept at once, and Tau sends that chat a line saying what was
  chosen, so the work continues without typing anything
  ([SKILLS.md](docs/SKILLS.md#reading-the-web), [INBOX.md](docs/INBOX.md#answering)).
- *Allow this site* starts a site's allowance once per card. Before, an
  answer handled late on a busy computer could restart the allowance after
  pages had been counted, letting more go to the site without asking
  ([SKILLS.md](docs/SKILLS.md#reading-the-web)).
- While a card waits, Tau tells the agent it will carry the chat on, so the
  agent says the request is in the Inbox and stops, instead of asking the
  owner to come back and say they answered (`WebGateway.CARRIED_ON`, the web
  tools' and research skill's wording, `ChangeGate.WAITING`).
- **Unrestricted says why it isn't available.** While something is
  connected, the New agent form greys the choice out with the reason, and an
  agent's page shows *Not available* with *Open Connections*; a refusal also
  shows a pop-up, and a new agent is offered with the scoped set instead
  ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- **Permissions at a glance.** An agent's page opens with its permissions,
  Scoped or Unrestricted, and *Change…*; the agent's menu has
  *Permissions…*.
- **Pop-ups.** Every pop-up wraps its words at a comfortable width, opens
  with a heading line, and names its buttons for what they do (*Remove*,
  *Sign out*, *Revoke*, *Make a new key*); a question that can't be undone
  defaults to Cancel. The *Add a trusted site* form's problem line wraps.
- A platform card on *Connections → Platforms* keeps its *Connected* chip
  beside the name and wraps its *Try asking* line, so in a narrow window the
  chip never slides under the *Test* button.

### Docs

- `CHANGELOG.md` (this file), a table of Tau's own adapters in
  [ARCHITECTURE.md](docs/ARCHITECTURE.md), and `scripts/check-docs.sh`, which
  CI runs on every push: every doc mapped in `AGENTS.md` and the
  `design-docs` skill, every link and anchor resolving.

### Release

- Version 1.0.0 from release tags (`v*`), betas as `1.0.0-beta.N`; macOS
  installers notarised with Developer ID and Windows signed through Artifact
  Signing ([CONFIGURATION.md](docs/CONFIGURATION.md)).
- A `v*` tag ends in a draft GitHub release: every platform's installers, the
  jar, and one `SHA256SUMS.txt`, checked against each run's checksums, the
  tag's version, and each file's architecture, with notes from this file, titled "Tau by Covia" and the version; a
  pre-release for a beta. Signing secrets live in a `release` environment
  that only tags use ([ARCHITECTURE.md](docs/ARCHITECTURE.md#packaging),
  [CONFIGURATION.md](docs/CONFIGURATION.md#installed-copies)).
- `packaging/package.sh` retries unmounting the dmg while macOS reports the
  fresh volume busy, so a local dmg build no longer stops before the
  Applications shortcut is saved ([ARCHITECTURE.md](docs/ARCHITECTURE.md#packaging)).
- Each push runs one quick CI job on Linux (image, docs and secret checks,
  then the build, tests and the jar's self-test), with the Covia build cached
  by commit. The process- and store-level tests are `*IT` classes that
  `mvn verify` runs, left to the QA run ([AGENTS.md](AGENTS.md)).
