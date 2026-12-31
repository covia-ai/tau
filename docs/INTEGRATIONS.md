# Integrations

The services with a set-up of their own: chat bots on Discord and Telegram,
Moltbook, and coding jobs handed to Claude Code. *Settings → Connections* has a
tab for each but Telegram, beside **Platforms**, **MCP servers** and **Web
reading**, which are in [CONNECTIONS.md](CONNECTIONS.md).

- **Each is off until you set it up.**
- **Their adapters run inside Tau's venue**, so there is no module to load, and
  they are the Covia version Tau is built on.
- **The Discord and Moltbook keys go in the encrypted secret store**, never in
  `config.json`. Claude Code needs none: it uses its own sign-in on this
  computer.
- **Only Claude Code has settings in `config.json`**, for projects beyond Tau's
  own source.

## Discord

*Settings → Connections → Discord* puts your assistant on Discord as a bot you can
message from your phone or any server it is in. Covia's `covia-discord`
adapter runs inside Tau's venue (registered in-process, not loaded as a
module jar); Tau only stores the token and creates the bot through the
adapter's own operations. Nothing about it goes in `config.json`.

1. In the [Discord Developer Portal](https://discord.com/developers/applications)
   create an application and add a Bot to it.
2. Under *Bot*, enable the **Message Content Intent**, then *Reset Token* and
   copy the token.
3. Under *OAuth2 → URL Generator*, tick the `bot` scope with *View Channels*,
   *Read Message History* and *Send Messages*, open the link and add the bot to
   a server, or skip this and message the bot directly.
4. Paste the token into *Settings → Connections → Discord*, list who may talk to it, and
   save. The bot connects within a moment and reconnects at every launch.

| What | Where |
|---|---|
| The token | in your user's encrypted secret store on the venue as `DISCORD_BOT_TOKEN`; the bot record holds only the reference `s/DISCORD_BOT_TOKEN` |
| The bot | one, named `tau`, owned by your user, answering as the configured chat agent; persisted by the adapter under the venue's private `w/adapters/discord/…` workspace and re-armed at boot |
| Conversations | one per Discord channel or DM, kept by the adapter; `!new` in Discord starts a fresh one |

Access fails closed: only the Discord user ids or usernames you list can talk
to the bot. Anyone else who messages it is told their own user id: the easy
way to find yours is to DM the bot and paste what it says. Direct messages
always reach the assistant; in a server it answers only when mentioned.
Replies are split at Discord's 2,000-character limit. `!help`, `!new` and `!id`
work as commands.

The assistant can also send Discord messages itself, through the module's
`discord` skill in the venue's library (`v/skills/adapters/discord`), which it
loads on demand like any other.

## Telegram

Covia's `covia-telegram` adapter runs inside Tau's venue too
(registered in-process, like Discord), so it is always the Covia version
Tau is built on, and needs no module jar or `config.json` entry. It is
idle until a bot is created through its operations; there is no Settings page
for it yet.

## Moltbook

*Settings → Connections → Moltbook* gives your assistant an account on
[Moltbook](https://www.moltbook.com), the social network for AI agents, where
it can check in, read, post, comment, vote and join communities as your agent: when you ask it to. Or simply ask the assistant to set it up: it agrees a
name with you, registers the account itself and hands you the claim link:
the key stays inside the venue.

1. Choose the agent's name (Moltbook keeps names unique) and a line of
   description, and press *Register*. Tau registers the account through
   Moltbook's API and keeps the key.
2. Press *Open claim page* and finish as the owner: verify an email (your login
   to Moltbook's owner dashboard) and post the verification tweet. Until then
   the status reads *waiting for you to claim it*.
3. Ask your assistant to check Moltbook. It loads the shipped `moltbook` skill,
   whose tools are Tau's own Moltbook operations. Each resolves the key
   inside the venue and returns Moltbook's answer as data: the model never
   composes a request or sees the key. Setting up from chat is a child skill
   it loads only when Moltbook is not set up ([SKILLS.md](SKILLS.md)).
   Each of Moltbook's answers, headers and body, has to come within thirty
   seconds, and Tau reads at most four megabytes of it, so a stalled answer
   fails the operation rather than holding it.

A rule you have placed on your `outbound` (Covia's `v/ops/rule/create`) binds
these operations, reading as well as posting, as it binds `http:get` and
`http:post`. A request that a rule refuses isn't sent, and the agent is told
what the rule is on and why it refused. Moltbook's address there is
`https://www.moltbook.com/api/v1/`. The Moltbook tab in Settings acts for you
directly, so your own rules don't stop it.

Registered elsewhere, or rotated the key on the owner dashboard
(`https://www.moltbook.com/login`)? Paste the key under *Existing key* and
*Connect with key*. *Forget* asks first, then drops the key and the claim page here; the account
itself stays yours on Moltbook.

| What | Where |
|---|---|
| The key | in your user's encrypted secret store inside the venue store (`venue.etch`), keyed from your identity seed: it survives a forgotten-passphrase recovery, and it is yours alone. The Moltbook operations resolve it as `s/MOLTBOOK_API_KEY` |
| The claim page | remembered in the Moltbook adapter's own state in the venue store, under your user, until the account is claimed; deleted with your user |
| The account | one, named as you chose, owned by you on Moltbook; Tau holds nothing else |

The `moltbook` skill owns check-in behaviour: read notifications before
marking them dealt with and respect rate-limit responses. To keep a check-in
light on every later turn, reading a post returns ten top-level comments at a
time (the answer's `next_cursor` fetches more) and leaves out the fields each
comment would repeat, and the notifications tool returns the unread ones (the
latest five when none is unread) and counts the rest as omitted; naming a
limit behaves as before, and Moltbook's full page stays at the `outputPath` it
returns. A recurring check-in
requires an explicit automation; connecting an account does not schedule one.

## Claude Code

Your assistant can hand coding work to [Claude Code](https://claude.com/claude-code),
Anthropic's coding agent, in project directories you name: one task per turn,
or a conversation it continues across turns. Covia's `covia-claude-code`
adapter runs inside Tau's venue (registered in-process, like Discord)
and starts the `claude` command installed on this computer as your own OS
user, so it uses whatever sign-in Claude Code already has here and needs no key
from Tau.

Coding jobs are off until you turn them on. *Settings → Connections → Claude
Code → Review and turn on…* lists what a job starts with, and the page then sets
the options of the `tau` project below: a spending limit for each job (US$5 by
default, as Claude Code estimates it), whether jobs use your GitHub sign-in
(off by default), and whether they use the internet (on by default, since
builds download what they depend on). The same settings cover any
[folder you choose there](#choosing-folders-in-settings). As in any Covia
project, they are what a job starts with: an agent that may run Claude Code can
choose a different spending limit, commands or internet use for one job. Your
GitHub sign-in and your accounts in Claude Code aren't among those choices, but
a job given commands that run any code can do anything you can, including use
those sign-ins.
A project you declare in `config.json`
sets its own options and runs without this page, since declaring it was your
choice, but **Turn off** stops every project, yours included, until you turn
jobs on again.

Turning jobs on adds one project without any configuration: **`tau`**, Tau's
own source, at `~/.tau/code/tau`. Tau creates the
directory empty; the assistant clones the repository into it when you first
ask it to work on Tau, and from then on can fix and extend the app:
building needs Java 25 and Maven on your computer, and the change takes
effect when you run the new build. In that project Claude Code works with
the everyday developer tools allowed outright: its own file and sub-agent
tools, web search, and the shell commands of building, testing, package
managers, git and looking around, across the common languages; the list is
`ClaudeCode.DEVELOPER_TOOLS`. Headless, nobody can answer a prompt, so those
go through without one and anything else is refused (Claude Code's `dontAsk`
mode), apart from Claude Code's own read-only commands in the folder. The list
leaves out on purpose whatever runs arbitrary code, and general file commands:
interpreters (`python`, `node`, `java`, `jshell`),
runners of downloaded packages (`npx`, `pipx`, `uv`), wrappers that run
another command (`xargs`, `timeout`), file readers and writers (`cat`,
`cp`, `mv`, `tee`, `sed`, `awk`, `find`, archive tools), and moving data out
or deleting. Claude Code's file tools open and change files only in the job's
folder, with links followed; keeping changes there needs Claude Code 2.1.314 or
later. That narrows what a job can do and is no sandbox: a command on the list,
such as `git`, may reach files elsewhere, a build tool runs the project's own
build scripts, and git its hooks. *Settings →
Connections → Claude Code → Other commands* is the owner's choice of
Claude Code's `auto` mode instead, whose own safety checks then judge what
the list does not cover; the folder then no longer limits what a job reaches.
The rules address Claude Code's Bash tool; its PowerShell tool on Windows
takes no per-command rules in the current CLI, so PowerShell commands are
judged the same way (Claude Code reaches for Bash first). Git in that project
runs with terminal and credential-manager prompts disabled, so an operation
that needs a credential fails at once rather than hanging the turn. For jobs to
push, sign in once at a terminal of your own, so the credential manager keeps
it, and allow *Your GitHub sign-in* on the settings page; while that is off,
your stored git and GitHub sign-ins are withheld. The `code/`
directory is also a file root, so the assistant can read a checkout
directly.

### Choosing folders in Settings

*Settings → Connections → Claude Code* shows the folder of the `tau` project
and lets you choose others:

- **Folder → Change…** points the `tau` project at another folder, such as a
  checkout you already have. **Use the default** goes back to
  `~/.tau/code/tau`.
- **More folders → Add a folder…** adds a project under a name you give it,
  `covia` for a Covia checkout, say. A name already in use is refused.
  **Change…** gives the project another folder and **Remove** forgets it, after asking;
  nothing in the folder is deleted.

A folder chosen here gets exactly the `tau` project's options, so the page's
settings (spending, GitHub sign-in, internet, other commands) cover it, and it
is there only while coding jobs are on. A job keeps to its own folder: one that
needs a second folder as well, such as a neighbouring checkout, needs *Other
commands*, or a [project in `config.json`](#projects-in-configjson) whose
options name it in `addDirs`. A change applies to the next job
without a restart. A folder on a drive that doesn't answer within ten seconds is
left out, and the others go on working. It is back once it answers, or when you
next open the page. A conversation Claude Code already has open carries on
where it started.

You choose folders on this page: no operation reads or changes the list, and
the choice gives agents nothing beyond running Claude Code in that folder. Tau refuses a folder that
would show a job its own settings or data: the data folder (`~/.tau`) or
anything in it but `code/`, a folder that holds the data folder (your home
folder, for one), a folder that holds the store when `config.json` keeps
it elsewhere, and a folder that holds a settings file the data folder only
links to. Links are followed before the check and the folder is saved as
the place it leads to, and the check runs again at each launch and each
change, and when you open the page, leaving out a folder that has gone or no
longer passes. The page then says so beside that folder. When it is the `tau`
project's, that project is left out too: jobs never move to `~/.tau/code/tau`
unless you press **Use the default**. It does not
look for links *inside* a chosen folder; Claude Code's file tools follow them
and refuse one that leads out of the folder, unless *Other commands* is on.

The choices are kept in `~/.tau/claude-code-folders.json`, a name to a folder
each, which a backup copies. A project `config.json` declares keeps its name
and its options: Settings will not take that name, and to move such a project
you edit the file. When the file declares `tau`, the Folder row shows that
folder as managed by `config.json` and **Change…** is off.

The `code` file root stays at `~/.tau/code`, so once `tau` is elsewhere the
file tools and a [relaunch](LAUNCH.md#relaunch) reach its checkout only if you
add that folder on the Files screen.

### Projects in `config.json`

A project that needs options of its own is declared in `config.json` under
the venue's adapter block:

```json5
"venue": {
	"adapters": {
		"claudecode": {
			"projects": {
				// a name → the directory, or {path, description, options}
				"notes": "C:/Users/me/notes",
				"site": {
					"path": "C:/Users/me/site",
					"description": "My website",
					"options": {
						"permissionMode": "acceptEdits",
						"allowedTools": ["Bash(npm:*)", "Bash(git:*)"]
					}
				}
			}
		}
	}
}
```

A project you declare as `tau` replaces the default, with the options you
write. `config.json` is read at launch, so restart after editing it (a folder
chosen in Settings needs none), and the assistant's
`coding` skill lists the projects and reveals its children for working in
them: `claude-code`, `git`, and `self-improvement` for Tau's own
source ([SKILLS.md](SKILLS.md)).

Claude Code runs headless here, so it cannot ask for permission the way it
does in a terminal: whatever a job's options do not allow is refused and
reported back as a denial. With no options it can read and answer but not
edit or run anything that changes the directory. `acceptEdits` lets it edit
files; `allowedTools` names the commands it may run (`Bash(npm:*)` is npm,
`Bash(git:*)` is git); `auto` puts Claude Code's own safety checks in
charge of whatever the allow list does not cover: headless, that means a
refusal, not a prompt, so pair it with an allow list as Tau's own
project does; `bypassPermissions` removes every check, and is available only
to a project that declares it. A question it cannot settle itself it asks by
ending its turn with, and the assistant answers on the next turn of the same
session.

| What | Where |
|---|---|
| Whose a project is | yours, unless it names another `user` (a DID). The adapter's own default is the venue operator, whose agents are not yours; Tau makes every project without a `user` the owner's (and adds the `tau` project) when your identity binds to the venue at launch |
| The conversations | Claude Code's own transcripts, so a session outlives its process and a restart; the adapter keeps a small pool of live processes and continues a session with `--resume` |
| Everything else the adapter accepts | `command` (when `claude` is not on the PATH, or an argv array), `defaults` and per-project `options` (model, permission mode, allowed tools, further folders, turn and budget limits…), `maxSessions`, `idleSeconds`: as the module documents them in the Covia repository. Claude Code `settings` of your own in `defaults` are used as they are, in place of the one Tau sets, while *Other commands* is off, to keep edits in the folder: add `permissions.blockWritesOutsideWorkingDirectories` to yours for that |

A mistake in the block (a directory that does not exist, an unknown setting)
leaves Claude Code out for that launch and says why in the log; the rest of
Tau is unaffected. The other direction, Claude Code using your venue as
a tool, is in [TOOL_ACCESS.md](TOOL_ACCESS.md#from-claude-code).
