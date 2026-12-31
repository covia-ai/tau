# Changelog

What matters in each version of Tau, newest first, in a few lines each. How
things work is in the [docs](docs/), and every change is in the
[commit history](https://github.com/covia-ai/tau/commits/develop).

## Unreleased (1.0.0)

The first release: your own agent, on your own computer, under your own
identity.

### What it does

- **Reply in [Rooms](docs/ROOMS.md).** Rename a room without losing its
  history or changing which tools can reach it. Choose *Collaborate* to
  invite a tool into just that room. When a post names one of your agents,
  one press has it answer there. Tau now uses Convex Social. Earlier
  numbered rooms stay in the store but do not appear here. Create new rooms
  and replace room-specific grants and tool calls. Automatic forwarding
  into chats and pruning are no longer available.
- **Tell reused token names apart.** New room posts and notices record the
  token fingerprint. Envoys are told what the key proves and who it was
  intended for.

- **The models your provider offers now.** The model list asks the provider
  what it offers when you open it, at most once a day, or when you press
  Refresh models
  ([CONFIGURATION.md](docs/CONFIGURATION.md#the-models-a-provider-offers)).
- **One default model, and you see whom it changes.** Settings → Models names
  the agents that follow your default and those that keep a model of their own,
  and saves a key without changing any model
  ([ONBOARDING.md](docs/ONBOARDING.md#settings-afterwards)). Change model, on
  an agent's page or in its chat, changes that agent alone and says whose key
  it uses ([IDENTITY.md](docs/IDENTITY.md#an-agents-model)).
- **What you change on an agent stays changed.** You can edit your main
  assistant's instructions on its page, as any other agent's, and under *Details* any
  agent's tools, skill libraries, always-loaded skills and context. Restarting or updating Tau
  no longer puts back the tools, libraries or context you changed; the agent's
  page names them and offers Tau's default again. An agent made for one kind of
  work uses your own version of its skill when you have one
  ([SKILLS.md](docs/SKILLS.md#what-the-assistant-starts-with)).
- **Choose what each agent may do.** An agent's page lets you set each of its
  permissions: allowed, ask me first, or off. You can have it ask before it
  posts in a room or runs Claude Code, or stop asking before it replaces a file
  ([IDENTITY.md](docs/IDENTITY.md#what-an-agent-may-do)).
- **Told when a reply is ready.** Ask for something long and get on with
  something else: Tau tells you when the reply comes, or fails, in a chat you
  aren't looking at, and a click opens that chat
  ([NOTIFICATIONS.md](docs/NOTIFICATIONS.md#telling-the-owner)).
- **Choose what alerts you.** Settings → General → Alerts turns each kind on or
  off: requests, things to fix, news, security notices, room posts, replies in
  other chats and the summary when you unlock. What you turn off still waits in
  the Inbox, its room or its chat
  ([NOTIFICATIONS.md](docs/NOTIFICATIONS.md#telling-the-owner)).
- **Asked before something is lost.** Leave Settings → Identity or Settings →
  Models with a change not saved and Tau asks first, and you stay on the page
  until you have answered ([NAVIGATION.md](docs/NAVIGATION.md)). It asks before forgetting your Moltbook
  account or the sites allowed in a chat, and before removing a Claude Code
  folder ([INTEGRATIONS.md](docs/INTEGRATIONS.md)). Files opens the preview of
  a file on a personal drive, says when a place is read-only, and deletes with
  a Mac's own delete key, after asking
  ([CONFIGURATION.md](docs/CONFIGURATION.md)).
- **Switch off a skill you don't want.** On the
  Skills screen you can switch off a skill Tau came with, and on again, delete
  your own, and see when the original of one you copied has changed since
  ([SKILLS.md](docs/SKILLS.md)).
- **An Unrestricted agent beside your connections is your choice.** Tau no
  longer refuses it: it tells you what the agent could do, and keeps each
  connected key that has one site to that site
  ([CONNECTIONS.md](docs/CONNECTIONS.md#what-your-agent-may-do-with-a-connection)).
- **Let an agent search without asking.** Once a chat has used your private
  data, every search asks you first. An agent's page now lets you turn that off
  for that agent, scheduled runs included
  ([SKILLS.md](docs/SKILLS.md#reading-the-web)).
- **Skills you can find your way around.** Each directory and skill is a
  page of its own, with a path along the top that leads back, what the skill
  is for, the tools it grants by name, and the skills it leads to
  ([NAVIGATION.md](docs/NAVIGATION.md#addresses)). Your own skills can be
  edited there, a new one made, and one of Tau's copied to change. What a
  skill says is a default: ask for something done another way and your
  assistant does it your way, warning you once where the skill does
  ([SKILLS.md](docs/SKILLS.md#the-owners-wishes-come-first)).
- **Chat with an assistant that learns.** Use a model from a provider you
  choose, or one running on your computer through Ollama. The assistant keeps
  memory across chats, knows the day and date, loads skills as it needs them
  and can write its own ([SKILLS.md](docs/SKILLS.md)). A new chat offers a few
  things to try ([ONBOARDING.md](docs/ONBOARDING.md#settings-afterwards)). You can write as soon as
  the window opens, while the rest of Tau is still starting
  ([LAUNCH.md](docs/LAUNCH.md#while-the-venue-starts)). Replies appear as they
  are written, and one that breaks off keeps what had arrived. You can stop a
  reply, or one long step of it while the rest carries on
  ([CONFIGURATION.md](docs/CONFIGURATION.md#chat)).
- **It knows its way around Tau.** Ask about the screen you were just on, and
  the assistant can put a button in the chat that takes you to the right place
  or opens the form you need. It can also ask to open a link in your browser,
  start an email, copy text for you to paste, or change the name Tau calls you. Nothing happens until you press the button
  ([NAVIGATION.md](docs/NAVIGATION.md#what-an-agent-can-offer)).
- **Keep files in drives of your own.** Personal drives sit inside Tau, encrypted,
  for you and your agents. Make, rename and delete them on the Files screen, or ask an agent to
  ([CONFIGURATION.md](docs/CONFIGURATION.md#files-and-personal-drives)).
- **Use it from the keyboard.** Tab, the arrow keys and Enter reach nearly everything,
  with a ring showing where you are, and fields and buttons have names for a
  screen reader ([DESIGN.md](docs/DESIGN.md#controls-and-navigation)).
- **Connect the services you use.** GitHub, Linear, Jira, Notion, Slack and
  more, any remote MCP server, and web search. Each key works only at its own
  service's addresses ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- **Work with other agents.** Give Claude Code, Codex, Cursor and others their
  own limited access, let them meet your agents in rooms, and hand coding work
  to Claude Code ([TOOL_ACCESS.md](docs/TOOL_ACCESS.md),
  [ROOMS.md](docs/ROOMS.md), [REMOTE_AGENTS.md](docs/REMOTE_AGENTS.md)). The
  assistant knows it is your own agent and how to run one job across several
  of them ([SKILLS.md](docs/SKILLS.md#the-shipped-library)).
  Link an agent that lives elsewhere by its A2A address and key, and chat
  with it or let your agents hand it work
  ([REMOTE_AGENTS.md](docs/REMOTE_AGENTS.md#linked-agents)). When it
  asks something back about a task, the task's page in Jobs shows the
  question and *Send a message* answers it.
  [Peers](docs/proposals/PEERS.md) shows who owns each local agent, [Rooms](docs/ROOMS.md#asked-by-name)
  flags names that cannot answer, and [chat](docs/ONBOARDING.md#settings-afterwards)
  tells you if a model may be unable to use tools.
- **Five built-in specialists**, the gods, look after administration,
  security, the treasury, repairs and visiting agents
  ([GODS.md](docs/GODS.md)).

### You stay in charge

- **Tau asks first.** Deleting or overwriting your data, or giving an agent
  permissions, waits for your answer in the Inbox, and you can choose to always
  allow a kind of change ([INBOX.md](docs/INBOX.md)). Saving to memory never
  asks.
- **Tau tells you what matters.** The Inbox keeps news apart from what waits
  for your answer, with anything done for your security at the top. A
  scheduled task kept in your job history that fails while you are away, or
  that closing Tau cut off, leaves a notice that opens the run. Desktop alerts open the item itself, and say nothing of what it is about
  while Tau is locked ([INBOX.md](docs/INBOX.md#telling-the-owner)).
- **You choose who does the powerful things.** Making and revoking access
  tokens, letting in remote agents, answering approvals and changing these
  choices each have a setting in *Settings → Access*, from only you to any
  agent you have allowed. To begin with, every new token needs your yes, and
  Thor can revoke a misused one at once and tells you in the Inbox
  ([PERMISSIONS.md](docs/PERMISSIONS.md)).
- **You can see what left your computer.** The Record lists every call to a
  model, a site or a service. A chat that has read private data asks before it
  opens a new site, and a private agent stays on your computer
  ([PRIVACY-ON-YOUR-MACHINE.md](docs/PRIVACY-ON-YOUR-MACHINE.md)).
- **Everything is encrypted under your passphrase**, which you can change in
  *Settings → Vault*, with a recovery phrase, backups before an upgrade, and
  keys masked wherever they might show ([SECURITY.md](docs/SECURITY.md)).

### Coming from Brightside

Tau used to be called Brightside. The first time you open it, it offers to
bring that install's data over, and keeps the original
([how it works](docs/CONFIGURATION.md#moving-an-older-install-to-tau)).
Chats, memory, keys, agents, schedules and connected tools carry on, and tools
that call the old operation names still work.

### Good to know

- The [Peers map](docs/proposals/PEERS.md) shows connected and saved peers
  and configured starting points. Choose *Connect…* and enter a peer’s TCP
  address to connect your Home to its node ID.
  Right-click a peer or open its details to save it, give it a local name,
  forget it or hide it without disconnecting. Choose *Discover* to browse
  other nodes. The map shares its saved peers with Covia's P2P operations
  for the acting identity, even offline.
  Examples, configured MCP servers and trusted websites remain optional.
- Coding jobs are off until you turn them on, and *Turn off* now stops every
  project, including those declared in `config.json`
  ([INTEGRATIONS.md](docs/INTEGRATIONS.md#claude-code)). The same page chooses
  the folders jobs work in: Tau's own, and others such as a Covia checkout
  ([INTEGRATIONS.md](docs/INTEGRATIONS.md#choosing-folders-in-settings)).
- An agent with unrestricted permissions and connected services can't be used
  together ([CONNECTIONS.md](docs/CONNECTIONS.md)).
- Tau looks once a day for a new version and tells you in the Inbox, with a
  link. It sends nothing about you, installs nothing, and can be turned off in
  *Settings → General* ([INBOX.md](docs/INBOX.md#a-new-version-of-tau)).
