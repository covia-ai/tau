# Tool access

How Claude Code, Codex, Cursor and other tools reach your venue, over HTTP, MCP
or A2A, and what each kind of key lets them do. Remote agents with an envoy of
their own are in [REMOTE_AGENTS.md](REMOTE_AGENTS.md).

- **Every tool needs a key.** The venue listens on this computer only, and
  anonymous access is off.
- **Limited by default.** *Connect a tool…* makes a named token with the access
  you choose, *Read only* unless you say otherwise.
- **Full access is there for development**, behind the advanced options: an
  *Unrestricted* token, or a login as you or as the venue operator.
- **Tokens are yours.** You make, change and revoke them under *Settings →
  Access*, and each tool's work shows under its token's name.
- **Named tokens, whether made in Settings or for an envoy, work at both MCP and
  A2A**, within their capabilities.

## Connecting a tool

**Connect a tool…** (*Settings → Access*, also *Vault → Access*) is the way to
give any outside tool access. The page lists the connected tools first; the
dialog asks for:

- the tool: Antigravity, Claude Code, Claude Desktop, an A2A agent, or another
  MCP client over HTTP or stdio, the HTTP one with its settings in JSON or in
  TOML;
- the access, *Read only* by default. For *Collaborate*, choose one existing
  room belonging to your account. Create it first in Rooms if needed.
- the lifetime, 30 days by default;
- the token's name, pre-filled from the tool (`-2`, `-3` when taken) and checked
  as it is typed.

Tau makes a named token for it and shows, on a card at the top of the page until
*Done*, the exact settings for that client with the key in them. *Copy* clears
the clipboard after a minute. *Test connection* lists the tools the key reaches
at the MCP endpoint, as the client would, and gives up when the whole answer
hasn't come within ten seconds. A connection dropped before any answer is tried
once more on a fresh one; an answer that started and ran out of time is not,
however the timeout reaches Tau.

Clients that support Streamable HTTP connect directly to
`http://127.0.0.1:8085/mcp` with a fixed `Authorization: Bearer <key>` header:
no local proxy or extra process is needed. Reserve Tau's `--mcp-stdio` bridge
for stdio-only clients such as Claude Desktop, passing the key in
`TAU_MCP_TOKEN` so the bridge sends that scoped key instead of a login. The
shapes are:

| Tool | Where it goes | Shape |
|---|---|---|
| Antigravity | `~/.gemini/config/mcp_config.json` | `mcpServers.tau` with `url` and `headers.Authorization` |
| Claude Code | a terminal | `claude mcp add --transport http --scope local tau <url> --header "Authorization: Bearer <key>"` |
| Codex | `~/.codex/config.toml` | `[mcp_servers.tau]` with `url` and `http_headers = { "Authorization" = "Bearer <key>" }` |
| Cursor | `~/.cursor/mcp.json` (or `.cursor/mcp.json`) | `mcpServers.tau` with `url` and `headers.Authorization` |
| Claude Desktop | `claude_desktop_config.json` | `mcpServers.tau` running `java -jar <tau.jar> --mcp-stdio` with `env.TAU_MCP_TOKEN` |
| A2A agent | its A2A client settings | `url`, `agentCard` (`/.well-known/agent-card.json`) and `headers.Authorization` |
| Another client | its MCP settings | the HTTP or the stdio shape above |

## What a named token can do

A named token is the usual choice for a tool that is not you. Its turns
show as the token's name, and it can use only the tools and caps it carries:
a preset (*Ask the assistant*, *Read only*, *Collaborate*, for an outside
agent in one [room](ROOMS.md), or, among the advanced options, *Unrestricted*,
marked with a warning sign, which can run any operation as you) or a custom
set, written as tools and permissions when *Custom…* is the access chosen.
Beside *Ask the assistant* the dialog says that the assistant can run
commands on this computer through Claude Code, so whoever holds the key can
ask it to; no scoped preset names Claude Code's own tools.

*Collaborate* grants read, wait and post in the selected room only. It gives
no workspace access. Choose by name and ID. Give the tool the full ID from
*Copy room ID* in Rooms. A rename keeps the same grant. Older grants for
numbered rooms do not cover Social rooms. Issue a new token for the chosen
room and retire the old one. *New key* keeps the existing scope.

A token expires after the lifetime chosen (1, 7, 30 or 90 days), and revoking
ends it sooner; among the advanced options it can also last until it is revoked.

## Managing tokens

Each row of the list gives the token's access, when and by whom it was made,
when it expires (an expired one in the warning tone), its key (behind your
passphrase), *New key* and *Revoke*. *New key* makes the token again with a
fresh key, its lifetime starting over, whether or not it has expired; the old
key, and work it started, stop, and the new key shows on the card. A token
one of your agents made offers no *New key* here, only *Revoke*. Nor can
*New key* remake a token that is accepted anywhere besides MCP and A2A, which
only another tool can have made.

A named token's key goes in the tool's MCP settings as a fixed header,
`Authorization: Bearer <key>`, against `http://127.0.0.1:8085/mcp`; paste it
again after giving the token a new key.

*What agents may do* sets who may create and revoke tokens, make envoys for
remote agents ([REMOTE_AGENTS.md](REMOTE_AGENTS.md)), answer your approval
requests, and change these permissions, from only you in Tau to any agent you
have allowed ([PERMISSIONS.md](PERMISSIONS.md)). A token made for you this way
is listed with your own, its key behind your passphrase.

## Advanced options

*Show advanced options…*, after a warning and a confirmation, adds the
*Unrestricted* preset and keys until revoked to the dialog, and two more
groups to the page:

- **Logins**: *Make a login…* makes a login **as you**, appearing as you with
  everything you can do, or **as the venue operator**, the venue itself, for
  administration, for 5 minutes, an hour, a day or 30 days. It shows once on
  the card and is never written to disk.
- **Local tools**: *Keep a login as you* and *Keep a venue operator login*.
  The advanced options show at once when one of these is already kept.

## Who a message came from

An outside tool's messages show in the chat as *via* its token's name. That
name is read from the route the venue records with each message
(`SessionHistory.origin`), never from the words sent with it, and it wins over
any `via` details the message carries. Another user's token has their name in
front, *via user sam's claude-code*, and a message another user sends themselves
is *via user sam*. A user of another venue is only *another user*, since their
name there can be anyone's. In a chat with one of the gods, which belong to the
venue, that goes for the owner too.

A Discord or Telegram message names the channel, the kind of chat and the
sender's handle, such as *via Discord · direct · sam*. The list of open tasks the
venue writes into a chat after a request is *via your Home*.

Anything else is captioned only when the message carries `via` details of its
own. What Tau writes itself, a message spoken here or an answer from the Inbox,
reads *via …* when the venue's record says it was sent here directly. Any other
details are only what the message says of itself, so they read *says it came
from …* (`SessionHistory.claimed`).

## Signing a login yourself

Tools that need a different subject can use the passphrase-gated identity-seed
export under *Settings → Identity* and the Covia/Convex SDK. Set the token's
`sub` to the venue DID to act as the operator, or to `<venueDID>:u:<name>` to act as your local user: local principals have no
key of their own, so a venue-signed token is how they authenticate off-process.

The exact call, with the Covia/Convex SDK:
`JWT.signPublic({sub, iss: venueDID, aud: venueDID, iat, exp}, AKeyPair.create(Blob.fromHex(seed)))`.
The venue trusts JWTs it signed itself and authenticates the bearer as `sub`.

Then use any standard client: `Authorization: Bearer <token>` against
`/api/v1/…`, the Covia SDK, or the MCP endpoint. A `u:<name>` token reads that
user's workspace as its own namespace. Authenticate as the intended user:
the venue operator has a different namespace and uses explicit delegation or
sudo to act within a user's. This is a permission boundary inside the venue,
not isolation from the application process that holds the signing key.

## From a Streamable HTTP MCP client

Prefer direct Streamable HTTP whenever your client supports it (Antigravity,
Cursor, Claude Code, Codex, and most modern MCP clients): the client talks
straight to Tau's running venue on loopback with no local proxy or extra JVM
process.

1. Create a scoped named token in *Settings → Access → Connect a tool…*, or
   have your assistant make an envoy (`tau_make_envoy`, [REMOTE_AGENTS.md](REMOTE_AGENTS.md))
   and copy its key from *Settings → Access*.
2. Add the server to your client's MCP configuration (for Antigravity,
   `~/.gemini/config/mcp_config.json`; for Cursor, `~/.cursor/mcp.json`):

```json
{
  "mcpServers": {
    "tau": {
      "url": "http://127.0.0.1:8085/mcp",
      "headers": {
        "Authorization": "Bearer <token>"
      }
    }
  }
}
```

Named and envoy tokens last 30 days by default, so they need no hourly refresh
helper. A named token can be made for 1, 7, 30 or 90 days or until revoked, and
an envoy's for at most 90 days. The same `Authorization:
Bearer <token>` header also authenticates A2A v1.0 requests against any agent
the token's capabilities cover, at
`http://127.0.0.1:8085/a2a/<ownerDID>/g/<agentId>` (Agent Card at
`/.well-known/agent-card.json` relative to that URL).

## From a stdio MCP client

Clients that launch an MCP server command can use Tau without setting
HTTP headers or handling a token themselves:

```json
{
  "mcpServers": {
    "tau": {
      "command": "java",
      "args": ["-jar", "C:/Apps/Tau/tau.jar", "--mcp-stdio"]
    }
  }
}
```

Replace the jar path with the absolute path to your build or installation.
Use Java 25 or later, giving its executable's absolute path if the client
cannot find `java`. For an installed copy, use its bundled Java and jar from
[installed copies](CONFIGURATION.md#installed-copies).

1. Set up Tau and unlock it once with *Store my passphrase in plaintext on this computer* ticked if you want
   MCP clients to start it automatically.
2. Tick *Settings → Access → Keep a login as you for local tools*.
3. Add the command to your client's MCP configuration and connect.

`--mcp-stdio` starts a small connection process for that client. It forwards
MCP messages to the running app on loopback, reads the local token afresh for
each HTTP request, and preserves the same tools and user permissions as HTTP.
The HTTP endpoint still requires authentication. When the app is not running,
the bridge starts the same installation with `--unlock` and waits up to
30 seconds for authenticated access; each check counts only a whole answer
that comes within two seconds. It does so only when the passphrase is
remembered and *Keep a login as you for local tools* is on: the store holds
that choice, and Tau copies it to `prefs.properties` (`toolToken.keep`), which
the bridge can read before anything is unlocked. Concurrent connections share that
startup. Each client gets its own connection; the bridge never opens the venue
store or takes over an existing app. A running but locked app needs you to
unlock it.

The command reads `~/.tau/config.json` for the venue port and
`tool-token.json` beside it for authentication. For a different installation,
append the absolute configuration path after `--mcp-stdio`. This mode accepts
neither `--unlock` nor `--takeover`.

The app stays running after a client disconnects, including when that client
started it. Missing setup, failed authentication or a lost connection end the
bridge with a diagnostic on standard error; reconnect once the app is
available. A startup timeout leaves the app starting; a later connection can
rejoin it. `mcp-startup.lock` beside the configuration coordinates launchers
and records the starting process; it contains no credentials. Closing a
client ends its bridge, not Tau. The
[local token's authority and lifetime](#from-claude-code) also apply here.

## From Codex

The shared `.codex/config.toml` registers Tau's local MCP endpoint.
Authentication belongs in the user's `~/.codex/config.toml`, under
`[mcp_servers.tau]`. With *Settings → Access → Keep a login as you for
local tools* ticked, configure `http_headers_helper` to read
`~/.tau/tool-token.json`; it already contains the header map Codex
expects. This keeps credentials out of the repository and lets the client
read a fresh token when authentication expires. A configured
`bearer_token_env_var` takes precedence over the helper, so omit it when
using the rotating file. Restart Codex after changing configuration;
`codex mcp list` shows the servers it has.

## From Claude Code

(This is Claude Code reaching *your venue*; the assistant handing work *to*
Claude Code is in [INTEGRATIONS.md](INTEGRATIONS.md#claude-code).)

Claude Code reaches the running venue's MCP endpoint through an MCP server
named `tau`. How much it can do depends on the key you give it, and there are
two ways to choose.

**Limited access, the usual choice.** In *Settings → Access → Connect a
tool…*, choose Claude Code and what it may do (*Read only* by default). Tau
makes a named token and shows one command to run in a terminal:

```
claude mcp add --transport http --scope local tau http://127.0.0.1:8085/mcp --header "Authorization: Bearer <key>"
```

Claude Code keeps the key in your own `~/.claude.json`, outside the
repository. It can use only what the token allows, its turns show under the
token's name, and the token expires or can be revoked without touching
anything else. `claude mcp list` should show `tau … ✔ Connected`.

**Full access, for development.** Working on Tau, or administering the venue
from Claude Code, needs more than a preset gives. The options are under
*Settings → Access → Show advanced options…*, and whoever holds one of these
keys can do as much as you can, so use them only on a computer you trust:

| Option | Acts as | Use it when |
|---|---|---|
| The *Unrestricted* access in *Connect a tool…* | you, with its turns shown under the token's name | Claude Code needs every operation, and you want to see what it did apart from what you did |
| *Make a login… as you* | you, with its turns shown as yours | you want it for a set time: 5 minutes to 30 days |
| *Keep a login as you for local tools* | you, with its turns shown as yours | you develop Tau every day and don't want to paste keys |
| *Keep a venue operator login for local tools*, or *Make a login… as the venue operator* | the venue itself | the work is on the venue: its users, connections, and secrets, or relaunching Tau into a build |

The first two go in the command above in place of `<key>`. The other two are
files Tau keeps fresh while it runs: a login valid for a day and renewed every
hour, in `~/.tau/tool-token.json` for you or `~/.tau/operator-token.json` for
the operator, already in the shape Claude Code's `headersHelper` must print.
Point the server at the file, and Claude Code reads it at every connect and
again after a `401`:

```json
{
  "mcpServers": {
    "tau": {
      "type": "http",
      "url": "http://127.0.0.1:8085/mcp",
      "headersHelper": "cat ~/.tau/tool-token.json"
    }
  }
}
```

This can be a project's `.mcp.json`. This repository's is git-ignored, because
the same file can hold a pasted key instead: `"headers": { "Authorization":
"Bearer <key>" }`, or `Bearer ${TAU_MCP_TOKEN}` with the key in that
environment variable. On Windows the helper may run under `cmd.exe`, which has
no `cat` and does not expand `~`: use
`powershell.exe -NoProfile -Command Get-Content -Raw C:/Users/<you>/.tau/tool-token.json`.
A helper that fails sends no token, and the venue's `401` then shows up as a
failed OAuth client registration.

A login as you sees your workspace, agents, conversations and inbox. One as
the operator sees the venue's own namespace, and needs an explicit delegated or
sudo context for yours. Anyone who can read your files can use a kept login, so
keep one only on a computer nobody else signs in to. Bringing in a build needs
neither: with a remembered passphrase, `java -jar target/tau.jar --relaunch`
does it with nobody at the computer ([LAUNCH.md](LAUNCH.md#startup)). For a
different port, edit the address.

## From another computer, over Tailscale

The venue listens only on loopback, so a tool on another computer reaches it
through Tailscale on this one, and the venue's own binding is left as it is.
With Tailscale installed and signed in here, run:

```
tailscale serve --bg http://127.0.0.1:8085
```

Tailscale then serves the venue over HTTPS at
`https://<this computer's tailnet name>/`, to the devices the tailnet's policy
lets reach it, and keeps doing so across restarts; the first run may ask to
turn on HTTPS certificates for the tailnet. The MCP address is that name
followed by `/mcp`. Every request still needs a key, and a named token is
accepted only at the MCP and A2A endpoints. The venue does not check who on the tailnet sent a
request: Tailscale's identity headers are not read, so the key is what
admits it. `tailscale serve reset` stops it. Use the venue's port if it is
not 8085.

The usual tool here is a remote agent with an envoy's token
([REMOTE_AGENTS.md](REMOTE_AGENTS.md)). A hosted agent reaches a tailnet
address only if its MCP calls leave from a device on that tailnet.
