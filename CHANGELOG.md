# Changelog

What changed in Tau, newest first. Each entry names the doc that explains
the design; the docs say how things are, this file says what changed. Add to
**Unreleased** in the same commit as the change (see `AGENTS.md`).

## Unreleased (1.0.0)

### The character

- Tau's character comes with every build. Its art is in this repository's `character/` directory, `mvn package` lays it beside `target/tau.jar`, and every installer carries it, signed or not; before, only a release tag's installers did, reading it from a private repository with a token. The installed-app check now always requires every pose to decode. The art is © Covia Labs Pte. Ltd., all rights reserved, outside the EPL-2.0 licence (`character/NOTICE.md`) ([CHARACTER.md](docs/CHARACTER.md)).

### First run

- Choosing Ollama in *Settings → Models* or a new agent offers the models you have installed, instead of starting with a Qwen you may not have. With none, it suggests one and says how to get it. *Test* works for any Ollama or OpenRouter model, not only those Covia lists ([ONBOARDING.md](docs/ONBOARDING.md)).
- A key that passes *Test* in *Settings → Models* is no longer lost on the way to the chat: *Save and start chatting* appears under the answer, and leaving the page with a key not saved asks about it, as it did for a model. A chat that fails for want of a working key or model has a button that opens the page ([ONBOARDING.md](docs/ONBOARDING.md)).

### Skills

- A room says who was asked by @name and has not posted since: you, your agents and your access tokens, by name. Reading or waiting on one of your rooms gives the list, a post gives its own names back at once so a mistyped name is caught, and the Rooms screen shows the same under the room's name. A name that is no one, or more than one, is flagged instead of shown as waiting. Visitors are never told which names exist ([ROOMS.md](docs/ROOMS.md#asked-by-name)).
- The agent a room tells of its posts hears yours too, so you can ask it something in the room and it answers there; before, only other people's and outside agents' posts reached it. The rooms skill says to give a room an agent that can do nothing else (ROOMS.md).
- Your agents can see which screen of Tau you are on, and every screen there is, to guide you: the `interface` skill under `system`, with `tau_window`. It reads places and never what a page shows, answers only for whoever the window is open for, and moves nothing ([NAVIGATION.md](docs/NAVIGATION.md)).
- The general assistant starts with seven [skill families](docs/SKILL_DISCOVERY.md), alongside the owner's personal skills. It can specialise in delegating work, recovering remote jobs, sharing versioned data, treasury decisions, privacy and messaging as a chat develops. Tau uses the installed Covia skills and distinguishes Discord and Telegram bots from connected accounts ([SKILLS.md](docs/SKILLS.md)).

### Releases

- A release is tested on a `qa` branch before it is tagged: a push there runs the tests on every platform, the screens, and the dependency scan. A `v*` tag is refused unless its commit passed them, and a release unless a candidate such as `v1.0.0-rc.1` was built from the same commit. Before, a release could be drafted while those checks were still running or had failed ([RELEASE.md](docs/RELEASE.md)).
- The release pipeline fails closed: a `v*` tag whose signing secrets are missing, or whose signatures do not verify, stops and drafts no release, and other runs are marked UNSIGNED. The jar is built once in a job with no secrets, and the signing jobs only package and sign it. Passwords reach the signing tools on standard input or through the certificate store, never as arguments. The native libraries inside `tau.jar` and the dmg are signed on macOS. A tag refuses a SNAPSHOT Covia unless started by hand with `allow-snapshot-covia`, and the release notes name the Covia it was built on (RELEASE.md, CONFIGURATION.md).

### Stability

- Tau knows one of its own access tokens when it sees one: it stops a message holding one before it goes into a chat, and masks it in titles and in a problem's details, as it does other keys (SECURITY.md).
- With the paid plan on, Tau replaces its plan key about every 20 hours, inside the day after which the plan service now refuses a key for model calls. A computer that slept past that renews the key on its first refused call (`plan_key_expired`) and says to send the message again (CONFIGURATION.md, SECURITY.md).
- The vault survives a crash while saving: `identity.enc`, `vault.salt`, and `keys.enc` are written to a temporary file, flushed, and renamed into place, so the previous copy stays whole until the new one is, and the next start tidies anything an interrupted save left (SECURITY.md).
- *Test connection* asks the venue once when its answer starts and then runs out of time: on Java 26, whose HTTP client times the body as well as the headers, a timeout it reports wrapped inside a broken chunked body was taken for a dropped connection and asked again. Java 25, which Tau ships with, reports it unwrapped (CONFIGURATION.md).
- Voice typing hears from the start: the short hush that keeps a reply being read aloud out of the microphone could also apply before Tau had said anything, just after the computer started (CONFIGURATION.md).
- A soak records itself: with `"soak": true` in its `config.json`, Tau writes a sample a minute, including CPU and how the venue answered, and every freeze, sleep, silence of the venue (with every thread's stack), store repair, fork, and logged error under `soak/`, with a summary each day. `tau --soak-report <data folder>` judges the run against the bar of no freezes and no store repairs over seven days, and a quit that a later launch found closed cleanly (LAUNCH.md, CONFIGURATION.md).
- Google's sign-in setup keeps the Client ID and Client Secret you pasted when you look at another page and come back, until you sign in, cancel, or lock Tau (CONNECTIONS.md).
- A soak's stop line is the last thing written: a sample or a freeze check still under way as Tau quits adds nothing after it (LAUNCH.md).
- An approval card names exactly what a call would change, whatever other fields the call carries, and Tau's change check answers only for the agent or person making the call (SKILLS.md).
- Access tokens are yours to create, change and revoke, in *Settings → Access*: the standard assistant only lists them, unless you give it the right ([SECURITY.md](docs/SECURITY.md#what-the-main-assistant-may-do)). It can still end an envoy, or change how long its token lasts, once you approve ([REMOTE_AGENTS.md](docs/REMOTE_AGENTS.md#renewing-and-ending)).
- Tau's change check goes by an operation's full path: your agents change your data through the venue's own operations, and one Tau doesn't know asks you first ([SKILLS.md](docs/SKILLS.md#deletes-and-overwrites-wait-for-you)).
- Eir and Thor ask you before giving an agent more permissions, as Odin does ([GODS.md](docs/GODS.md)).
- A room post made with an access token reaches the owner's agent as made through that token, by name, not as written by the owner (ROOMS.md).
- *Left this computer* lists the WebSockets an agent opens and what it sends on them. The standard assistant has no grant to use one (PRIVACY-ON-YOUR-MACHINE.md).
- The chat captions a message as spoken here, or as an answer from your Inbox, only when the venue's own record says it was sent here directly (CONFIGURATION.md).
- Details and logs mask three more kinds of key: Mistral keys, Discord bot tokens, and signed logins.
- Moving an install from before the rename, from `~/.brightside` to `~/.tau`, is written down with a copy to go back to and how to undo it (CONFIGURATION.md).

### Development

- Tau's own adapter state is at version 1, which holds the owner's choice of Claude Code's auto mode, so a build from before it leaves a store this one has used alone (APP_STATE.md).
- The improvement loop posts in rooms as `claude-code`, through an access token of its own, not as the owner (SELF_IMPROVEMENT.md).
- The improvement loop works to product goals the owner sets, one useful slice at a time, instead of looking for the smallest fix. Improver challenges each slice before it is built, Codex reviews the code before it merges, the loop gives Tau realistic jobs to find what to build next, and it looks back each Friday (SELF_IMPROVEMENT.md).
- What each of Tau's adapters stores is versioned and guarded: any change to it needs a migration step, or the build fails. All of them migrate together at launch or not at all, and a build too old to read one leaves the running Tau alone instead of taking over from it (APP_STATE.md, LAUNCH.md).
- The improvement loop takes GitHub's `develop` first when it is ahead, merges cleanly, and passes every check, and works with outside agents such as Antigravity through the `improvement-loop` room, weighing what they post as suggestions (SELF_IMPROVEMENT.md).
- The improvement loop takes work only from issues a maintainer opened, and treats backlog entries and comments as reports to check.
- Tests build Swing components on the event thread, with `@OnEventThread` on a test or class or `EventThread.get` for one component, so one test's HTML labels no longer change the widths another measures (AGENTS.md).

### Wording

- The README says where Tau is today: an early preview until the first release, what has landed (connections bound to their platform, scoped access for coding agents, what left this computer, long tool calls), that a source build shows the τ glyph and that there is no update check yet; the user-docs links point at `docs/` until docs.covia.ai/tau is published. `AGENTS.md` adds a README check before each release tag (README.md, AGENTS.md).
- Messages in the app, the start-up dialogs, and the comments in a new `config.json` use commas, colons, and full stops in place of dashes (DESIGN.md).
- *Settings → Access* says what an operator login can do in plain words: managing users, connections, and the venue's secrets (CONFIGURATION.md).
- Five shipped skills (convex, files, moltbook-setup, security, and self-improvement) describe themselves on the Skills screen without dashes (SKILLS.md, DESIGN.md).
- Lists in Settings, Connections, New agent, Agent info, the Record, and the chat take a comma before their last *and* or *or* (DESIGN.md).
- *Recover Tau* says that the recovery phrase reopens saved API keys along with chats and memory, as ONBOARDING.md and SECURITY.md already said, and an IT checks that a provider key still resolves for the owner's agents and the gods after a recovery (ONBOARDING.md).

### Calmer screens

- Schedule and Jobs share links to chats and job details, and *Copy operation* gives the full asset reference. A room wait links back to its room ([JOBS.md](docs/JOBS.md#the-detail), [DESIGN.md](docs/DESIGN.md#showing-the-same-item-on-different-screens)).
- The agent picker shares the roster menu, and skill links follow the full library path ([NAVIGATION.md](docs/NAVIGATION.md), [SKILLS.md](docs/SKILLS.md)).
- Switching users clears Schedule and ignores late results from the previous user ([CONFIGURATION.md](docs/CONFIGURATION.md#schedule)).
- Jobs and Record share status labels, icons and colours. In Rooms, *Show in Jobs* opens the waiting job or lets you choose among several ([JOBS.md](docs/JOBS.md#the-detail), [ROOMS.md](docs/ROOMS.md)).
- Switching users clears both Record views, including any *Left this computer* entries still arriving for the previous user ([JOBS.md](docs/JOBS.md#the-detail)).
- Removed *This computer · Running* from the top bar. Search still offers *Copy local address* ([NAVIGATION.md](docs/NAVIGATION.md#the-top-line)).
- On Windows, the Home breadcrumb and window buttons share one line. Search (Ctrl+K) has every menu command, and shortcuts still work without a menu bar ([NAVIGATION.md](docs/NAVIGATION.md#the-top-line)).
- Choose *Relaunch Tau…* under your name at the top right or in the command palette to reopen the current build ([LAUNCH.md](docs/LAUNCH.md#relaunch)).
- The Home breadcrumb now shows just τ. The top bar stays in place when you press it. Moving the pointer back over it cannot repeat the press or make the path disappear ([NAVIGATION.md](docs/NAVIGATION.md#the-top-line)).
- Filters on Agents, Rooms, Jobs and Record use the same selection tint. Settings and chat lists share the sidebar’s selection bar. Buttons use the same styles across screens and allow extra room for labels that could be cut short ([DESIGN.md](docs/DESIGN.md#controls-and-navigation)).
- A single press opens a destination once, even when it selects a row. The bottom bar shares the sidebar’s place icons and leaves Home unmarked on screens without a tab. Switching layout keeps the breadcrumbs on the page in view ([NAVIGATION.md](docs/NAVIGATION.md)).
- A calmer look: everyday text in two sizes, one meaning per colour, small outlined buttons for actions inside the app with red text for removals, and underlines only for links that leave the app (DESIGN.md).
- New agent explains its permissions in a sentence, and why Unrestricted isn't available while something is connected, in amber (CONNECTIONS.md).
- An agent's page shows who it is, its permissions with *Change permissions*, and its model at the top, with the technical rows kept under *Details*; the agent's name and an info button in the chat header open it (IDENTITY.md).
- A chat that has used private data shows an amber *Private* chip in its header (SKILLS.md, PRIVACY-ON-YOUR-MACHINE.md).
- A step waiting for the owner shows *Waiting for you* instead of *Failed*, then *Approved*, *Allowed*, *Declined* or *Blocked* once they answer, and its turn no longer carries an "Unverified" note (DESIGN.md).
- Inbox cards from Tau's change checks say what changes in plain words, with the path and operation under *Details*; answered cards keep their answer and drop their choices (INBOX.md).
- A card asking to replace or delete something offers *Always allow*: that agent then makes that kind of change in that place, named on the card, without asking. Its page lists what you always allow, each with *Ask me first again* (SKILLS.md).
- Tool server tools show plain labels and chips that explain themselves: *Can make changes*, *Only reads*, *Not sure* (CONNECTIONS.md).
- Pop-up text is narrowed a little rather than end on a single word (DESIGN.md).
- A tool call running for ten seconds gets a row of its own in the reply's progress bubble, with its name and its own time, while the bubble keeps the reply's time; the bubble now fits a narrow chat (CONFIGURATION.md).
- A tool step the owner stopped shows a muted *Stopped* badge instead of a red *Failed* (DESIGN.md).
- *Stop step* in that row ends one running tool call and lets the reply carry on; it shows once the venue names the call's job on its live events (CONFIGURATION.md, JOBS.md).

### Connections

- Added a `rooms` skill covering collaboration room creation, blocking waits, moderation and loop prevention, added **Antigravity** and **A2A agent** to *Settings → Access → Connect a tool…*, and made `scripts/check-docs.sh` fall back to `python` when `python3` is absent ([ROOMS.md](docs/ROOMS.md), [CONFIGURATION.md](docs/CONFIGURATION.md), [SKILLS.md](docs/SKILLS.md)).
- Shipped a `collaborators` skill hierarchy under `remote-agents` (with sub-skills for Antigravity, Claude, Codex and Grok) explaining each agent system's strengths, limits, preferred transport (Streamable HTTP MCP, A2A, rooms or stdio) and handoff rules ([SKILLS.md](docs/SKILLS.md), [REMOTE_AGENTS.md](docs/REMOTE_AGENTS.md)).
- A2A (Agent2Agent) endpoints (`/a2a` and `/a2a/<ownerDID>/g/<agentId>`) are now enabled by default on loopback alongside MCP; named tokens and envoy tokens are accepted at both MCP and A2A within their scoped capabilities, and a shipped `a2a` skill guides agents in calling external A2A agents ([CONFIGURATION.md](docs/CONFIGURATION.md), [REMOTE_AGENTS.md](docs/REMOTE_AGENTS.md), [SKILLS.md](docs/SKILLS.md)).
- A message captioned from its own `via` details (a Telegram or Discord message, a room post) now reads *says it came from …*, since the sender supplies them; a spoken message, an Inbox answer and a token the venue names still read *via* ([CONFIGURATION.md](docs/CONFIGURATION.md)).
- Backups now include `trusted-sites.json`, and *Settings → General* offers *Delete backups…*: each snapshot still opens with the passphrase it was taken with ([SECURITY.md](docs/SECURITY.md#backups)).
- A chat with a finished subgoal counts as private after a restart, since the venue keeps only the subgoal's result and not what it read ([SKILLS.md](docs/SKILLS.md#reading-the-web)).
- An operation Tau has not decided on now makes a chat private unless it is on a short safe list, and a listed one still does when it names a private path or `ref`; listing agents, chats, schedules or secret names, or transcribing a recording, counted as nothing before ([SKILLS.md](docs/SKILLS.md#reading-the-web)).
- Testing a site-based platform (Jira, Confluence, Zendesk, Shopify) sends only to the site bound at Connect, never to the site in its workspace record, which an agent can write (CONNECTIONS.md).
- A browser sign-in moved out of an older install's secret store needs signing in again: Tau no longer refreshes or revokes at addresses an agent could have written there (CONNECTIONS.md, SECURITY.md).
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
- Cancelling *Sign in again* after the browser came back no longer revokes
  the new tokens, which at some providers ended the connection that still
  worked: they are dropped and the earlier connection is kept. A cancelled
  first sign-in still revokes them
  ([CONNECTIONS.md](docs/CONNECTIONS.md#signing-in)).
- An MCP server or sign-in server that sends its headers and then never
  finishes its answer no longer holds *Add*, *Test*, *Replace token*, a
  token renewal or *Sign out* for ever: the whole answer must come in time
  (`WholeAnswer`; [CONNECTIONS.md](docs/CONNECTIONS.md#testing-a-server)).
- A platform's *Test* no longer waits for ever on an answer that starts
  and never ends, or reads one without limit: the whole answer must come
  within the time, and Tau reads at most a megabyte of it
  ([CONNECTIONS.md](docs/CONNECTIONS.md#testing)).
- *Test connection* on *Settings → Access* gives up when the venue's whole
  answer hasn't come within ten seconds, and doesn't ask a second time when
  the answer started and stalled
  ([CONFIGURATION.md](docs/CONFIGURATION.md#reaching-the-venue-from-other-tools)).
- A plan service that sends its headers and then never finishes its answer
  no longer holds Settings → Plan for ever: the whole answer must come within
  twenty seconds, and Tau reads at most a megabyte of it
  ([CONFIGURATION.md](docs/CONFIGURATION.md#plan)).
- A Moltbook operation no longer waits for ever on an answer that starts and
  never ends, or reads one without limit: the whole answer must come within
  thirty seconds, and Tau reads at most four megabytes of it
  ([CONFIGURATION.md](docs/CONFIGURATION.md#moltbook)).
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
- A server's or platform's *Test* button comes back when the test fails
  outright, and stays *Testing…* through a redraw, so the same test never runs
  twice at once ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- An MCP server's tool switches wait while one of them is being saved, so a
  quick on-then-off can no longer leave the tool on while the screen shows it
  off, and a reload that read the servers before the save reads them again
  ([CONNECTIONS.md](docs/CONNECTIONS.md#mcp-servers)).
- Logging out mid sign-in cancels the sign-in, so its panel no longer stays
  and blocks signing in to another provider, and its ending no longer reloads
  the tab under whoever is acting next; a read on any Connections tab that
  lands after a log-out draws nothing ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- *Use the safer permissions* on the Platforms and MCP servers tabs waits
  until the switch is written, and the notice goes once it is; before, the MCP
  servers tab read too soon and offered the button again, and a second press
  started a second switch. Changing the assistant's permissions now also
  re-reads the MCP servers tab ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- *Test connections* and *Connect* from the command palette read the
  Platforms tab first, so on the first visit they test what is connected
  rather than saying nothing is, and Connect never opens while the assistant
  is Unrestricted ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- When *Use the safer permissions* is refused, the Platforms or MCP servers
  tab says so in one line and points to the chat, which gives the reason
  ([CONNECTIONS.md](docs/CONNECTIONS.md)).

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
- A web card's wait can be set for one gateway (`WebGateway.approvalWait`),
  with the change gate's wait still the default, so `WebGatewayTest`'s steps
  meant to go unanswered give up at once and the class runs in about 5
  seconds rather than 19 ([SKILLS.md](docs/SKILLS.md#reading-the-web)).

### Privacy

- The privacy page says that asking before a private chat reads a new site covers web reading only, and that what the owner connects (a tool server, a platform, Claude Code) gets what the assistant sends without a card (PRIVACY-ON-YOUR-MACHINE.md).
- A chat stays private, and Left this computer keeps its calls, after the chat is compacted, since the turns under each compacted stretch are read too; Left this computer also reads a subgoal while it runs (SKILLS.md, PRIVACY-ON-YOUR-MACHINE.md).
- Left this computer reads only the venue's and Tau's own words on a call: a tool server's error that quotes "Capability denied" no longer hides the call, a page can no longer add hosts to the list, and each site an agent's page read was redirected through is listed (PRIVACY-ON-YOUR-MACHINE.md).
- A schedule that sends a message into an existing chat counts as a run with nobody there, by the scheduler route Covia records on the message, so a private chat's new site or search is refused with a note rather than waiting on a card (SKILLS.md).
- **Private agent template**: a model served by Ollama on this computer and
  no way off it; its chat shows *Stays on this computer*
  ([PRIVACY-ON-YOUR-MACHINE.md](docs/PRIVACY-ON-YOUR-MACHINE.md)).
- **"Left this computer"** filter on the Record: every step that sent
  something off the computer, by destination, including each redirect hop,
  MCP server calls and steps Tau can't place (shown as unknown).
- **Check before you send**: card numbers, IBANs and national ids typed into
  chat are stopped, with the choice to ask the private agent instead.

### Security

- Odin's changes in a user's data now wait for that user's yes in their Inbox, as their own assistants' do: a delete, an overwrite, or an agent made or given permissions. An agent with the user's whole authority is made only by the user, never by Odin for them (ODIN.md, GODS.md).
- Claude Code in Tau's own project refuses whatever its allow list does not cover (`dontAsk`), and the list no longer allows interpreters, runners of downloaded packages, wrappers that run another command, or general file readers and writers. *Settings → Connections → Claude Code → Other commands* turns on Claude Code's `auto` mode instead, as the owner's choice (CONFIGURATION.md).
- A relaunch into a jar other than the one running waits for the owner's yes on an Inbox card that names the jar, its SHA-256 and its size, and starts exactly the bytes the card showed (LAUNCH.md, ODIN.md).
- A room's rights are its owner's to give: another user reads, waits on or posts in a private room only with the owner's grant or the room's public rights, and reading `x/room` shows each caller only the rooms they may read (ROOMS.md).
- Only the owner (in person, through their agents, or through their tokens) and the venue itself can put a task to a god; another user of the venue is refused before the bridge lends anything (GODS.md).
- The venue no longer creates a user for any key that signs in: only the owner, the users the owner adds, and the named tokens and logins the owner makes can act, so another program on the computer can no longer make itself a user. `users.autoCreate` set in `config.json` is ignored while the venue listens beyond this computer (CONFIGURATION.md, SECURITY.md).
- Sign-in sends only to addresses the venue's own address check passes, so a server's metadata can't point it at this computer, the owner's network, or a host the operator blocked (CONNECTIONS.md).
- With the paid plan on, the plan key is replaced every day while Tau runs, so a copy taken off the computer stops working at the next rotation. A rotation that fails part way keeps the old key in use and tries again every minute while it still works, and one whose old key has already stopped restores the plan, so a rotation never asks you to link again; Rotate now works the same way, and an ended plan's key is left alone (CONFIGURATION.md, SECURITY.md).
- The paid plan's `url` must be https, or plain http to this computer for a local plan service; any other http url leaves the plan off, so its signed calls and key never travel in the clear (CONFIGURATION.md).
- No Unrestricted agent while anything is connected, and no connection while
  an Unrestricted agent exists (`UnrestrictedGuard`).
- The owner's secrets are removed from replies that echo them, in raw,
  URL-encoded and base64 forms (`SecretEchoes`).
- Vercel tokens are recognised and masked in copied diagnostics; stored
  connection tokens are masked by value.
- Deletes, overwrites and giving an agent permissions ask the owner first;
  new main assistants are scoped ([IDENTITY.md](docs/IDENTITY.md)).
- Wide permissions can't be given through the gods.
- A task an outside tool hands in is captioned with the token the venue names,
  even when the message carries `via` details naming another
  ([CONFIGURATION.md](docs/CONFIGURATION.md)).
- An agent whose caps let it use the owner's keys at any address now blocks
  connecting as an Unrestricted one does ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- Backup snapshots and their folder are now readable by the owner alone,
  rather than taking the default mode ([SECURITY.md](docs/SECURITY.md#backups)).
- No connection's key is stored while an Unrestricted agent exists, by an
  agent's own `secret:set` or a god's sudo, as the owner's screens already
  refused ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- Removing an MCP server, or switching one of its tools off, while a Test,
  a token replacement or a sign-in is probing it now stands: the probe no
  longer saves its earlier copy over the change
  ([CONNECTIONS.md](docs/CONNECTIONS.md#mcp-servers)).
- An agent storing a new key under a platform's name (one Tau binds at
  launch, such as `TELEGRAM_BOT_TOKEN`) now asks the owner first, naming the
  platform it would connect ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- A write under a path that only looks like an agent's own notes or the shared
  memory (`n/../Documents/report.docx` in a file root, or a folder named `n`
  in a drive or the vault) now asks like any other overwrite
  ([SKILLS.md](docs/SKILLS.md)).
- Redoing a tag's draft release removes any file on the draft that the run
  did not make, so when the run ends the draft holds only what
  `SHA256SUMS.txt` lists ([ARCHITECTURE.md](docs/ARCHITECTURE.md)).
- Odin's grant card names each resource in full under the venue's DID, as
  Covia signs it, and the bridge refuses a grant entry carrying anything but
  `with` and `can` ([ODIN.md](docs/ODIN.md)).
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

- Back, on every screen, returns to where you just were: the left arrow at the top right, *View → Back*, Alt+Left (⌘[ on macOS) or the mouse's back button, with Forward beside it. Breadcrumbs show where you are and lead up, and Google's sign-in setup is a page of its own ([NAVIGATION.md](docs/NAVIGATION.md)).
- One line runs across the top of the window in both layouts: τ, which leads Home, and the breadcrumbs from the left, then Back, Forward and search, and your name in the corner with the menu for switching user. It takes the place of the status strip and of each screen's own title, and your name is no longer in the sidebar too. Settings is an item like the others at the foot of the sidebar ([NAVIGATION.md](docs/NAVIGATION.md)).
- Each job, room and folder is a place Back returns to, in place of the ways back Jobs, Rooms and Files each had. What you had typed in a room and not posted waits there when you leave it ([NAVIGATION.md](docs/NAVIGATION.md)).
- A job opened from the Record no longer says *Job not found* when Jobs had not been looked at since it ran (JOBS.md).
- A failed reply names four more model failures with a next step: a provider that didn't answer in time, which read as a network fault; an answer Covia couldn't read; a model the provider no longer has, named with its provider; and a model Ollama hasn't pulled, with the `ollama pull` command, where it said the model wasn't available to your key (DESIGN.md).
- A failed reply names the common model failures with a next step, where it said "Something went wrong": a conversation too long for the model, a reply the model declined (a 403 moderation included) or left empty, a provider or Ollama Tau couldn't reach, and a model call that outlasted its limit, which read as a network fault. A provider's words such as "requires X on Y" or "not permitted" no longer read as a refused permission. With no Anthropic key and `ANTHROPIC_API_KEY` in the environment, the line says that key reaches only Tau's own helpers (DESIGN.md, CONFIGURATION.md).
- An Inbox question card has one comment box, the labelled *Comment (optional)* under the choices; each question's own unlabelled field is gone (INBOX.md).
- The Agents table's State column reads *Waiting on you* for an agent with an open question, as the map and the sidebar do, in place of *Asleep* (INBOX.md).
- A finished step where Tau asked another of your agents reads *Answered Tau* in place of *answered*, so it no longer seems to contradict the sidebar when that agent is waiting on you (DESIGN.md).
- Messages that send you to remember the passphrase name the checkbox as the unlock screen shows it, *Store my passphrase in plaintext on this computer*, instead of an older label (CONFIGURATION.md).
- The `--mcp-stdio` bridge starts Tau again when it isn't running: *Keep a login as you for local tools* had moved into the store, out of reach of the bridge before unlock, so every unattended start was refused. Tau now copies the choice to `prefs.properties` at each start and each change (CONFIGURATION.md).
- With the paid plan on, Settings → Models shows the included models in their own *Included with your plan* group, below your own providers and never under the API key, and New agent offers them while a plan is linked (CONFIGURATION.md).
- With the paid plan on, a busy plan service, a fault in it, and a plan service Tau cannot reach each show a calm card in the chat with your own keys as the next step, in place of the generic error (CONFIGURATION.md).
- With the paid plan on, Settings → Plan turns to Ended by itself after a cancel in the browser, reading the plan every ten seconds while the page is on screen (a read that changes nothing, including one that finds the service still out of reach, leaves the page as it is), and an ended plan says the day it ended: before, a plan cancelled at once showed the end of a period it never reached ([CONFIGURATION.md](docs/CONFIGURATION.md#plan)).
- With the paid plan on, the chat's plan cards follow the approved wording: an ended plan, the operator's stop switch, a computer with no plan key, and a refusal of the service's own provider account each have their own card; today's limit shows today or tomorrow; Raise today's limit is offered only below the default; a card is drawn again when the plan's fresh status comes back (CONFIGURATION.md).
- A paid-plan refusal on the Jobs page and in notes reads in the chat card's words, calmly (DESIGN.md).
- With the paid plan on, work that runs without you and is refused by the plan leaves one Inbox note a day, in the chat card's words, and one notification (INBOX.md).
- Settings → Plan names what went wrong (out of reach, busy, a service fault, or this computer's clock), shows the cached status as offline after a fault or busy answer, reads a past-due plan beyond its grace as paused, shows the operator's stop switch, and says when billing cannot open instead of sending you to the site; a clock the service refuses no longer shows the link as stopped (CONFIGURATION.md).
- A failure that is the paid plan's (a refusal, its missing key, its service out of reach) no longer asks Eir to repair the agent, which is not broken (EIR.md).
- A plan sign-up that Tau stops waiting for no longer says nothing was charged: Tau looks once for a plan paid late and links it, or says how to finish linking if you paid; the waiting page says when the plan service cannot be reached (CONFIGURATION.md).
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
- Closing *New agent* before it has read what is connected no longer leaves a
  hidden native window behind when the answer arrives (`NewAgentPanel`).
- *Permissions…* on an agent that can't be read no longer makes the next
  plain opening of an agent's page jump to its permissions (`SessionViews`).
- A platform card on *Connections → Platforms* keeps its *Connected* chip
  beside the name and wraps its *Try asking* line, so in a narrow window the
  chip never slides under the *Test* button.
- Taking over a running instance no longer waits for ever on something on
  the port that sends its headers and then never finishes its answer: each
  whole answer must come in time, and at most a megabyte of it is read
  ([LAUNCH.md](docs/LAUNCH.md#taking-over-a-running-instance)).
- The `--mcp-stdio` bridge's check that Tau is up no longer waits for ever on
  something on the port that never finishes its answer: only a whole answer
  within two seconds counts
  ([CONFIGURATION.md](docs/CONFIGURATION.md#from-a-stdio-mcp-client)).
- On Windows, a relaunch whose PowerShell helper hangs no longer waits for
  ever: its answer must come within a minute, or the helper is stopped and
  the relaunch carries on as when WMI fails
  ([LAUNCH.md](docs/LAUNCH.md#restart-and-relaunch)).
- Leaving a room on the Rooms screen ends the wait that followed it, which
  before ran on as a job for up to a minute and held the venue's close for
  its shutdown grace ([ROOMS.md](docs/ROOMS.md#the-rooms-screen)).

### Docs

- The README says how to connect a coding agent (*Connect a tool…* on Settings → Access) and where Connections are, and that a new install's assistant is scoped, with overwrites, deletes and grants asking first (IDENTITY.md, CONNECTIONS.md).
- The docs were checked against the launch build end to end:
  - INBOX.md lists every Inbox card with its choices and how long it waits; ONBOARDING.md uses the screens' exact labels and no longer describes a raw-seed import or a change-passphrase screen, which do not exist.
  - LAUNCH.md uses the exact tray and Settings labels and adds the launch exit codes and how updates arrive; IDENTITY.md lists everything the scoped set needs an extra grant for.
  - CONFIGURATION.md lists every file in the data folder and every `prefs.properties` key, the Jobs timeline and the *Timed out* filter, and how to check a release download against `SHA256SUMS.txt`; JOBS.md gives the jobs operation's inputs and limits.
  - SECURITY.md lists exactly what a backup copies (not `trusted-sites.json`) and how Odin's approval cards and a god's bridge are limited; PRIVACY-ON-YOUR-MACHINE.md adds connection tests, sign-ins, and speech downloads to what Tau itself sends.
  - GODS.md gives the ask bridge's size, wait, and grant limits; TREASURY.md describes account custody, id and amount rules, ledger statuses, `pay`'s messages, and Settings → Treasury; HERMOD.md gives extend's range; NJORD.md says who asked comes from the verified From line.
  - ROOMS.md gives the room operations and their limits; PEERS.md describes *Show examples*, the preview chip, and the map actions that work today; AGENTS.md and the README describe the single CI job and the release scripts.
- CONFIGURATION.md and a new `config.json`'s comments say that an `ANTHROPIC_API_KEY` in the environment reaches only the gods, and only while the venue's own store has no key; the assistant needs the key entered in Settings → Models (CONFIGURATION.md).
- AGENTS.md tells a Claude Code session that Tau runs to commit on the branch the checkout is on, as the self-improvement skill does; the README's closing line names the Covia Grid alone.
- CONFIGURATION.md says what a local plan service needs: `localhost` in `venue.adapters.http.allowedHosts`, or included-model calls to it are refused.
- CONFIGURATION.md says what a local plan service needs: `localhost` in `venue.adapters.http.allowedHosts`, or included-model calls to it are refused. A test holds that the list in config.json reaches the venue.
- `CHANGELOG.md` (this file), a table of Tau's own adapters in
  [ARCHITECTURE.md](docs/ARCHITECTURE.md), and `scripts/check-docs.sh`, which
  CI runs on every push: every doc mapped in `AGENTS.md` and the
  `design-docs` skill, every link and anchor resolving.

### Release

- Release installers carry the τ character: a tag's run reads the pack from its private repository with the `release` environment's `TAU_CHARACTER_TOKEN` and lays it beside the jar, where an installed Tau finds it when nothing else names a pack. The installed app's `--self-test` reports the pack it decodes, and the end-to-end check holds a bundled pack to that. Builds without the token, forks included, show the glyph as before ([CHARACTER.md](docs/CHARACTER.md#builds), [ARCHITECTURE.md](docs/ARCHITECTURE.md#packaging)).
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
- The release job refuses an installer that its platform's checksums do not
  list, instead of releasing it unchecked, and the release notes keep this
  file's section when the checkout gives it Windows line endings
  ([ARCHITECTURE.md](docs/ARCHITECTURE.md#packaging)).
- The Linux desktop file stays LF in every checkout, so an AppImage built
  from a checkout that converts line endings passes `desktop-file-validate`
  ([ARCHITECTURE.md](docs/ARCHITECTURE.md#packaging)).
- Each push runs one quick CI job on Linux (image, docs, and secret checks,
  then the build, tests, and the jar's self-test), with the Covia build cached
  by commit. The process- and store-level tests are `*IT` classes that
  `mvn verify` runs, left to the QA run ([AGENTS.md](AGENTS.md)).
- The unit run is markedly shorter: tests end the jobs they leave running,
  give up at once on approval cards they answer late, click without the press
  delay, and run on the C1 compiler alone; no test was removed or weakened
  ([AGENTS.md](AGENTS.md)).
