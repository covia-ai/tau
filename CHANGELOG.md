# Changelog

What changed in Tau, newest first. Each entry names the doc that explains
the design; the docs say how things are, this file says what changed. Add to
**Unreleased** in the same commit as the change (see `AGENTS.md`).

## Unreleased (1.0.0)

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
- **Browser sign-in for MCP servers.** One-click providers and Google
  Workspace with the owner's own Google client: code and PKCE on a loopback
  address, discovery, registration, and tokens kept fresh. A sign-in that
  needs the owner again leaves an Inbox notice.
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

### Screens and behaviour

- Access page: connected tools first, one Connect action, logins behind
  *Advanced*.
- Claude Code settings: clearer controls; Tau's default Claude Code project
  loads no MCP servers.
- Tau's own Inbox asks stay answerable after a restart.

### Docs

- `CHANGELOG.md` (this file), a table of Tau's own adapters in
  [ARCHITECTURE.md](docs/ARCHITECTURE.md), and `scripts/check-docs.sh`, which
  CI runs on every push: every doc mapped in `AGENTS.md` and the
  `design-docs` skill, every link and anchor resolving.

### Release

- Version 1.0.0 from release tags (`v*`), betas as `1.0.0-beta.N`; macOS
  installers notarised with Developer ID and Windows signed through Artifact
  Signing ([CONFIGURATION.md](docs/CONFIGURATION.md)).
