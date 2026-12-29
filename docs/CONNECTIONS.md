# Connections

*Settings → Connections* is where the owner gives their assistant the tools
they already use. Its **Platforms** tab holds one card per platform Tau knows,
its **MCP servers** tab the remote MCP servers the owner adds
([MCP servers](#mcp-servers)), and its **Web reading** tab the trusted sites,
the search key in use and the sites each chat was allowed
([Web reading](#web-reading)). The Discord, Moltbook and Claude Code tabs beside
them are described in [INTEGRATIONS.md](INTEGRATIONS.md). Search
and the command palette also find the page as *Integrations*.

## How connecting works

1. The owner presses *Connect…* on a card and pastes a token (and, for a
   platform with sites of its own, their site and login email). The form says
   where to make the token, which narrow scopes to pick, and that the
   assistant can do whatever the token allows.
2. Tau stores each secret the platform's skill reads, under that skill's name,
   in the owner's encrypted secret store, replacing any earlier one. It never
   shows a stored token again: *Replace token…* starts empty.
3. Tau writes a small record at `w/connections/<platform>` with the address
   the platform was connected to (`host`, and `baseUrl` for a site-based
   platform) and how the last test went. The record holds no secret.
4. Tau gives the owner's assistant the right to use those secrets, and to
   reach the internet, at that address only (below). A web search key is the
   exception: no agent is granted it ([Web search](#web-search)).
5. Tau tests the connection at once ([Testing](#testing)) and the card shows
   *Connected as …*, or *Check this* with the reason in plain words.

A key pasted into a chat is caught before it is sent. When it is a platform's
token that needs nothing else, the question offers *Save as your <Platform>
connection*, which does the steps above (asking first when a token for that
platform is already stored) and shows the test's answer. *Remove…* deletes
the platform's secrets, its record and the assistant's grants for it, after a
warning that the token keeps working at the platform until it is revoked
there.

## What your agent may do with a connection

Public web pages need no connection: the assistant reads them through Tau with
no keys ([SKILLS.md](SKILLS.md#reading-the-web)). Searching needs a search
provider's key, which Tau uses itself ([Web search](#web-search)).

The owner's assistant holds no blanket use of stored keys and no internet of
its own ([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)). Each connection
adds two grants, bound with `nb.url` to the platform's address, for example
`https://api.github.com/`:

- `secret/use` on each of the platform's secrets (`s/GITHUB_TOKEN`), so the
  key can be put into a request only when the request goes to that address;
- `outbound/http` on the owner's `outbound`, so the assistant may send
  requests to that address.

The venue checks both against where each request is going, so one
platform's token cannot be sent to another address, nor to another connected
platform. Connecting again, or connecting a site-based platform to a new
site, replaces the binding; removing it takes the grants away, keeping the
outbound grant for an address another connection still uses. The address is
taken from the catalogue, or from the site the owner typed after it was
checked against the platform's own domain, never from the record or anything
else an agent can write. The assistant's caps view lists each binding in words ("Use the key
GITHUB_TOKEN without seeing it, only with api.github.com").

**Connected accounts.** An account the owner connects by signing in at a
provider (the venue's `oauth` adapter, at `x/oauth/<provider>`) is bound the
same way. The assistant holds no use of connected accounts of its own. When
Tau completes a connection for the owner (`Tau.completeAccount`, after
`oauth:complete`), it adds `oauth/use` on that account, bound with `nb.url`
to each of the provider's API addresses, with outbound there, and
disconnecting it through Tau (`Tau.disconnectAccount`) takes them away
(`Grants`). Each launch, and each switch to the scoped set, binds the
accounts exactly as `oauth:status` lists them, so one connected or
disconnected elsewhere (another of the owner's apps, or Thor) is caught then;
when the venue can't say, no account binding moves. The addresses are fixed
in Tau for GitHub, Google and Microsoft; a provider without them gets no
grant, so its token goes nowhere through the assistant. Tau's own screens
don't start a connected account yet. These accounts are separate from the
MCP servers Tau signs in to ([Signing in](#signing-in)), which no agent is
granted.

The assistant's Moltbook key has its own grant, bound to
`https://www.moltbook.com/`: Tau's own adapter names Moltbook's API as the
key's destination, so the key can't be named for any other address. An
older assistant's unbound Moltbook grant becomes the bound one when its caps
are next narrowed. Model keys are used by the harness that runs the model,
not by the assistant's caps.

**An Unrestricted agent.** Grants bind nothing for an agent that may do
everything its owner can: Covia's Unrestricted covers `secret/use` and
`oauth/use` on everything the owner holds, at any address, so such an agent
could use a connected platform's key or a connected account's token through
any operation that resolves one (`http`, `mcp/tools-call`, a bridged
`o/mcp/` operation). Whether to have one beside a connection is the owner's
choice, made on Tau's own screens after they are told what it means:

- *Make it Unrestricted* on the assistant's page, and *Unrestricted* for a
  new agent, ask first and name what is connected. The new agent's question
  also offers the scoped set.
- Storing a connection's key while any of the owner's agents is Unrestricted,
  or holds caps as wide in effect (use of the owner's keys or accounts bound
  to no address), names those agents and asks *Connect it*: from the
  Platforms, Discord and Moltbook tabs, Settings → Secrets, and a key caught
  in a chat message. The Platforms tab says when the assistant is one, and
  offers *Use the safer permissions*.

Before either goes ahead, Tau puts a Covia rule on each key that has one site
(`KeyConsent`, `KeyRules`, `v/ops/rule/create` with `nb.url`): the key can be used there or
nowhere, by every agent, whatever it was granted. Only the owner acting
directly makes, changes or deletes a rule, and Tau's own tests of a connection
and web searches are the owner's, so they still work. If the rules can't be
read or made, nothing is stored and no agent is made Unrestricted. The rule stays when
the agent goes back to the scoped set. A rule the owner wrote on the same key
stands, and Tau adds none beside it: two rules naming different sites would
leave the key usable nowhere. The question then names the address that rule
gives. Connecting the platform again moves Tau's rule
to the new site, and deleting the key in Tau (*Remove…* on the platform's
card, *Forget* in Settings → Secrets or for Moltbook) deletes the rule. The
platform's card says which site its keys are kept to when every one of them
is, and the card of one connected with a pasted token has *Stop keeping it
there…* for a rule of Tau's.

What a rule does not do, which the question says too: an Unrestricted agent
can still use the key for anything it allows at its site without asking,
delete it, or store another in its place. A platform whose site is the
owner's own (Jira, Confluence, Zendesk, Shopify) is kept to the site the
assistant's grant names, so one stored by name and never connected has none, and an
account with several addresses (Google) can't be kept by a rule, which holds
one. The question names each of those as able to go to any address. The page
of an assistant that is Unrestricted says the same of what is connected now
(*Your connections*), which matters for one an older install left that way
beside tokens stored before there were rules: connecting such a platform
again keeps its key to its site.

No agent makes this choice (`UnrestrictedGuard`), but for one key: an agent
that registers an account of its own on Moltbook stores that account's key. While any of the owner's
agents is Unrestricted, an agent's `secret:set` through the change gate and a
god's sudo `secret:set` are refused for a catalogue platform's key or
Moltbook's, naming the agent. While anything is connected (a catalogue
platform's key stored, the Moltbook key, or a connected account), a god's
`agent:create` with no caps, or `agent:create` or `agent:update` with caps
that would use the owner's keys or accounts at any address, is refused through
its bridge, naming what is connected. Each refusal says that the owner can do
it on Tau's screens. Completing a connected account beside an Unrestricted
agent is refused too: no screen of Tau's starts one yet.

The MCP servers' tokens need none of this: they are sealed apart from the
owner's store ([MCP servers](#mcp-servers)). The switch back to the scoped set
binds every stored token of a platform with a fixed address, and one of a
site-based platform when a rule names a site of that platform's; without a rule its card asks
to connect again, since a site is taken only from the owner. Because a stored
token of such a platform is bound at the next launch whoever stored it, an
agent storing a new key under one of those names (`TELEGRAM_BOT_TOKEN`,
`SLACK_BOT_TOKEN` and the like) asks the owner first: the card names the
platform it would connect (`ChangeGate`, [SKILLS.md](SKILLS.md)). Access
tokens with the owner's whole authority are bound by a rule as an agent is,
and by nothing where there is none; take a login as the owner to be as free
as the owner is (see
[SECURITY.md](SECURITY.md#what-the-main-assistant-may-do)).

**Read-only tokens.** A connection gives the assistant whatever the token
allows at that platform. The scopes on each card are the narrowest that let
the platform's skill read; pick write scopes only when the assistant should
make changes.

## Web search

The **Web search** group offers Tavily and Exa. The owner brings their own
key, and each search is billed to their account with that provider.

- The consumer is Tau's web gateway (`WebGateway`, `SearchProvider`), not a
  skill: the catalogue entry says `usedBy: web-search` in place of a skill.
- No agent gets any grant to the key: connecting adds no `secret/use` and no
  outbound, and the switch to the scoped set binds none. An agent searches
  only through `v/ops/tau/search`, so a chat that has used private data
  still asks before every search, unless the owner lets that agent search
  without asking ([SKILLS.md](SKILLS.md#reading-the-web)).
- Tau reads the key from the owner's store for the provider's address
  (`https://api.tavily.com/` or `https://api.exa.ai/`), taken from the
  catalogue, and POSTs the words with a small number of results to that host
  alone, after the venue's address policy and the owner's rules on
  `outbound`, following no redirect. The key is
  never in a result, a message, a log line or a card.
- With both connected, Tavily goes first unless `searchProvider` in
  `config.json` names the other ([CONFIGURATION.md](CONFIGURATION.md#reading-the-web)).
  With neither, the `searchUrl` address is used when one is set; otherwise
  search says it isn't set up and points the owner here.
- "Left this computer" shows each search by the host it went to: the
  provider's, or the search address's.

## Testing

*Test* (and *Test connections* for every connected platform) runs inside Tau,
not through the assistant. It decrypts the stored secrets in memory, makes one
fixed read request to the platform's own address (GitHub `GET /user`, Slack
`auth.test`, and so on), and reports only the answer: who the token belongs to,
what it can do when the platform says, and when it expires. The request is
https only, goes to the connection's address and nowhere else, follows no
redirect, reads at most a megabyte of the answer, and gives up when the whole
answer, headers and body, hasn't come within a few seconds. A site-based platform's site is the one bound
in the assistant's permissions at *Connect*, never the record at
`w/connections/<platform>`, which an agent can write; with none bound, the
Test says Tau doesn't know the site and sends nothing. A failure says which kind it was
(not accepted, missing a permission, wrong site, unreachable, redirected) and
what to do. Neither the token nor the response body is shown or written to a
job record; the record at `w/connections/<platform>` keeps the outcome and the
account name.

Tavily's Test is `GET /usage`, which reports the key's usage and runs no
search. Exa has no check that runs no search, so its Test is one search for a
single result, billed to the owner's Exa account like any other.

## Signing in

Some services connect with a browser sign-in instead of a pasted token: their
remote MCP servers, and Google Workspace. Each has a card under **Sign in** on
the MCP servers tab (the Platforms tab's Google cards lead there). Tau runs
the sign-in itself (`tau.connections.signin`), so no outside app or helper is
involved.

Before the browser opens, Tau refuses a sign-in that would overwrite
something the owner already has (a server of the same name added with a
pasted token, say), and any sign-in while the owner's assistant is
Unrestricted, as it refuses to add a server with a token.

1. Tau finds where to sign in. It asks the server for its protected resource
   metadata (RFC 9728), then the sign-in server's own metadata (RFC 8414),
   and refuses one that isn't https, doesn't name itself as it should, or
   doesn't offer PKCE with S256. Every address sign-in sends to, including
   each one a server's answers name, must also pass the venue's own address
   check, so a server can't point sign-in at this computer, the owner's
   network, or a host the operator blocked.
2. It registers itself with the sign-in server (RFC 7591) where the server
   allows that, as a desktop app with no secret. Where it doesn't, the owner
   brings a client of their own (Google, below).
3. It opens the provider's page in your browser, with a PKCE challenge and a
   random state, and listens once on `127.0.0.1` on a free port. The first
   answer with the right state ends the listening; one without it is ignored
   and Tau goes on waiting, a second is refused, and
   the listener closes after five minutes if nothing comes. If Tau can't
   open the browser, it shows the address to copy.
4. It exchanges the code for tokens, stores them (see
   [SECURITY.md](SECURITY.md#runtime-secret-handling)), and hands each
   server to the MCP servers tab, which tests it with the new token and
   records it as one of the owner's servers, its token sealed as
   `MCP_<NAME>` ([MCP servers](#mcp-servers)). From there it is an ordinary server: its
   tools start with the same switches as a server added with a token, and
   agents reach it only through Tau's own two operations. No agent is
   granted its token, its address or anything sign-in keeps.
   Cancelling before Tau keeps the tokens keeps nothing: the code is not
   traded, or when it already was, what came back is dropped. On a first
   sign-in it is also revoked at the provider where it can be. Signing in
   again, it is dropped without being revoked, and the earlier connection
   stays as it was: at a provider where one revoke ends the whole grant,
   revoking the new tokens could cut off the old ones that still work. This
   is the same rule as a first sign-in where no server could be added (below).
   Once the tokens are kept it is too late to cancel, and the servers are
   added.
   Every answer from the sign-in server, headers and body, has to come
   within 15 seconds, so a token endpoint that stalls can't hold a
   renewal, or *Sign out* waiting behind it, for ever.

A signed-in server is renewed by signing in again, which keeps the owner's
switches, and removed by *Sign out…*, which removes every server that
sign-in kept; it has no *Replace token…* or *Remove…*. When some servers
can't be added, the tab names each one with its own reason; a first sign-in
where none could be added is signed out again, so nothing half-added stays.
Signing in to Google again with fewer services removes the servers for the
services dropped, with their switches and their tokens.

Tau renews the access token on its own a few minutes before it ends (a tenth
of its life, between one and five minutes, with up to 30 seconds of jitter),
and when the computer wakes from sleep, starting from each launch and unlock
(`SignInKeeper`). Tau's `v/ops/mcp-servers/call` reads the sealed bearer
token on every call, so a renewed token is used from the
next call with nothing recorded again; a call the server refuses with a 401
asks for a renewal at once and is tried once more with the new token. When
the provider refuses the renewal (`invalid_grant`) or the client
(`invalid_client`), the connection shows *Sign in again* and one notice goes
to the Inbox; its button opens the MCP servers tab and signs in again
there (Google with the owner's stored client, the same services and the same
choice of read only or changes). The notice holds across a restart
([INBOX.md](INBOX.md#after-a-restart)); signing in withdraws it. A network failure is tried again later
instead. *Sign out* revokes the token at the provider (RFC 7009) where it
can, then deletes what Tau stored and the servers it kept.

The wording for a failed sign-in names what happened: the browser closed or
the five minutes ran out, you chose not to allow it, the provider didn't
accept Tau's client, or the browser's answer never arrived.

### One-click servers

| Service | Server | |
|---|---|---|
| Notion | `https://mcp.notion.com/mcp` | One click |
| Linear | `https://mcp.linear.app/mcp` | One click |
| Sentry | `https://mcp.sentry.dev/mcp` | One click |
| Atlassian | `https://mcp.atlassian.com/v1/mcp/authv2` | One click. Your site admin may need to allow new apps first. |
| Cloudflare | `https://mcp.cloudflare.com/mcp` | One click |
| Vercel | `https://mcp.vercel.com` | Not yet: Vercel only lets in clients it has reviewed. Use a token on the Platforms tab. |

Each address comes from the vendor's own documentation, and each one-click
server's published metadata offers the standard flow (resource metadata,
S256 and registration). The list is `tau.connections.signin.Providers`.

### Google Workspace

Google's MCP servers for Gmail, Google Calendar, and Google Drive need a
client of your own, because Google doesn't let apps register themselves.
Google's personal mode makes one in a few minutes, just for your own Google
Account, with no app verification and no cost:

1. Open
   [Google's personal setup for a desktop client](https://console.cloud.google.com/auth/overview/personal?apis=ws,wsmcp,tasksmcp&clientType=desktop&isAgent=true)
   and sign in with the Google Account your agent should use.
2. Under **Select Project**, pick a project or choose **Create a new
   project**. Google turns on the Gmail, Calendar and Drive APIs and their MCP
   servers.
3. Check the **Application type** is **Desktop app**, give it a **Name** such
   as Tau, leave **Use this client for an AI-powered agent** selected, accept
   the Google API Services User Data Policy, and choose **Continue**.
4. Copy the **Client ID** and **Client Secret** into Tau's Google setup. You
   can find the client again under Google Auth Platform, then **Clients**. The
   setup is a page of its own that [Back](NAVIGATION.md) leaves, and it keeps
   what you paste until you sign in, cancel, or lock Tau.

Tau checks the shape of what you paste (a Client ID ends in
`.apps.googleusercontent.com`; a Client Secret usually starts `GOCSPX-`),
then signs in once for all the services you choose. Each gets its own
server and bearer secret (`MCP_GMAIL`, `MCP_GOOGLE_CALENDAR`,
`MCP_GOOGLE_DRIVE`).

Read only is chosen to start with, and asks for the narrowest scopes:
`gmail.readonly`; `calendar.calendarlist.readonly`,
`calendar.events.freebusy` and `calendar.events.readonly`; `drive.readonly`.
*Also allow sending and changing* adds `gmail.compose` and `gmail.modify`,
`calendar.events`, and `drive.file` (only the files the agent makes). Your
agent can do whatever you allow, as you, in your Google Account; sign in
again to change the choice.

## Platforms

| Platform | Secret | Address | What to choose |
|---|---|---|---|
| GitHub | `GITHUB_TOKEN` | `api.github.com` | A fine-grained token for only the repositories you choose, with read-only access to Contents, Issues, Pull requests and Metadata. |
| GitLab | `GITLAB_TOKEN` | `gitlab.com` | The read_api scope. Choose api only if your agent should make changes. |
| Linear | `LINEAR_API_KEY` | `api.linear.app` | A personal API key with Read access only. Add Write only if your agent should change issues. |
| Jira | `ATLASSIAN_AUTH` | your site under `.atlassian.net` | A classic API token. It acts with your own Jira permissions, so a read-only Jira account keeps your agent read-only. |
| Asana | `ASANA_TOKEN` | `app.asana.com` | A personal access token. Asana tokens carry your full access, so there is no read-only choice. |
| ClickUp | `CLICKUP_TOKEN` | `api.clickup.com` | Your personal API token. It carries your full access, so there is no read-only choice. |
| monday.com | `MONDAY_TOKEN` | `api.monday.com` | Your personal API token, from your avatar, then Developers, then My access tokens. It acts with your own board permissions. |
| Airtable | `AIRTABLE_TOKEN` | `api.airtable.com` | A personal access token with data.records:read and schema.bases:read, for only the bases you choose. |
| Trello | `TRELLO_AUTH` | `api.trello.com` | An API key from a Power-Up you own, then a token for it with read access only (scope=read). |
| Notion | `NOTION_TOKEN` | `api.notion.com` | An internal integration with Read content only, then share just the pages it needs with it. |
| Confluence | `CONFLUENCE_AUTH` | your site under `.atlassian.net` | A classic API token. It acts with your own Confluence permissions, so a read-only account keeps your agent read-only. |
| Google Drive | signs in |  | Through Google's MCP server with your own Google client ([Signing in](#google-workspace)). |
| Gmail | signs in |  | Through Google's MCP server with your own Google client ([Signing in](#google-workspace)). |
| Google Calendar | signs in |  | Through Google's MCP server with your own Google client ([Signing in](#google-workspace)). |
| Calendly | `CALENDLY_TOKEN` | `api.calendly.com` | A personal access token, from Integrations, then API and webhooks. |
| Slack | `SLACK_USER_TOKEN`, `SLACK_BOT_TOKEN` | `slack.com` | A bot token (xoxb-) from an app you install, with channels:read, channels:history and users:read. Add chat:write only if your agent should post. A user token (xoxp-) sees what you see. |
| Discord | `DISCORD_BOT_TOKEN` | `discord.com` | Set up on the Discord tab ([INTEGRATIONS.md](INTEGRATIONS.md#discord)). |
| Telegram | `TELEGRAM_BOT_TOKEN` | `api.telegram.org` | The bot token BotFather gives you for /newbot. The bot sees only chats it is added to. |
| Twilio | `TWILIO_AUTH` | `api.twilio.com` | Your Account SID with an auth token. Twilio tokens carry the whole account's access, so keep this one to accounts your agent should use. |
| SendGrid | `SENDGRID_KEY` | `api.sendgrid.com` | A restricted key with read-only access. Add Mail Send only if your agent should send email. |
| Zendesk | `ZENDESK_AUTH` | your site under `.zendesk.com` | An API token you already have, which acts with your own agent role. Zendesk no longer lets anyone create one, and existing ones stop working on 30 April 2027. Tau can't use the OAuth tokens that replace them. |
| Intercom | `INTERCOM_TOKEN` | `api.intercom.io` | An access token from a private app in the Developer Hub, with read permissions only unless your agent should reply. |
| Sentry | `SENTRY_TOKEN` | `sentry.io` | A personal token with org:read, project:read and event:read only. |
| PagerDuty | `PAGERDUTY_TOKEN` | `api.pagerduty.com` | A read-only REST API key. |
| Datadog | `DATADOG_API_KEY`, `DATADOG_APP_KEY` | `api.datadoghq.com` | An API key, and an application key limited to read scopes such as monitors_read and dashboards_read. |
| Cloudflare | `CLOUDFLARE_API_TOKEN` | `api.cloudflare.com` | A custom user token with read permissions only, such as Zone Read, DNS Read and Workers Scripts Read. |
| Vercel | `VERCEL_TOKEN` | `api.vercel.com` | A token scoped to the one team it needs, with an expiry date. |
| Stripe | `STRIPE_KEY` | `api.stripe.com` | A restricted key with Read access to the resources your agent needs, such as Balance, Charges and Customers. Avoid your full secret key. |
| HubSpot | `HUBSPOT_TOKEN` | `api.hubapi.com` | A private app with read scopes only, such as crm.objects.contacts.read and crm.objects.deals.read. |
| Shopify | `SHOPIFY_TOKEN` | your site under `.myshopify.com` | An Admin API token with read_orders, read_products and read_customers only. One from a custom app made in your shop's admin keeps working. New apps are made in Shopify's Dev Dashboard, and their tokens last 24 hours, so you would replace yours each day. |
| Tavily | `TAVILY_API_KEY` | `api.tavily.com` | An API key from your Tavily account. Each search uses your Tavily credits. |
| Exa | `EXA_API_KEY` | `api.exa.ai` | An API key from your Exa dashboard. Each search, and each Test, is billed to your Exa account. |

Slack's token is stored as `SLACK_USER_TOKEN` when it starts `xoxp-`, and as
`SLACK_BOT_TOKEN` otherwise. Jira, Confluence, Zendesk, Twilio and Trello
store a ready-made authorisation header, built from the email or id and the
token the owner typed, so the skill sends it as it is.

## Adding a platform

The catalogue is `src/main/resources/tau/connections/platforms.json`, read by
`tau.connections.Catalogue` into `Platform` records. An entry names the
platform, its group, what the assistant can do with it, the skill that uses
it (or `usedBy: web-search` for a search provider Tau's gateway uses), and
either a fixed `host` or a `site` suffix. `fields` are what the
Connect form asks for; `secrets` turn them into stored values (`{token}`,
`Bearer {token}`, `Basic b64({email}:{token})`, and `whenPrefix` to choose
between names by the token's prefix). `test` is the one read request
`PlatformTest` makes: its method and path on the connection's address (a path
may name a stored secret, as Telegram's does; a failure never quotes the
address), its headers (which may name stored secrets), where the account name and the
success flag are in the answer, and which headers carry scopes and expiry.
`tokenUrl` and `scopes` feed the form, with `tokenLink` to name the link when it
isn't for creating a token. Beside the entries, `groups` names
the groups the page lists platforms under, and `popular` the platforms shown
first, as *Most used*.

Each platform uses the skill Covia's own `connections` adapter ships for it
(`ConnectionsCoverageTest` keeps every one of them on the page), so one Covia
doesn't know needs its skill there first. `CatalogueTest` checks every entry:
an https host, the host, secrets and site record its skill reads, a test that
only names its own secrets. A new search provider needs a `SearchProvider` beside Tavily and
Exa as well as its entry. If the platform's tokens have a well-known prefix, add the shape
to `KeyShapes` under the catalogue's secret name, so diagnostics mask it and
chat catches it.

## MCP servers

The **MCP servers** tab, beside Platforms, adds remote MCP servers and says
which of their tools the owner's agents may use.

**Adding a server.** *Add a server…* asks for a name, the server's address
and, if it needs one, a bearer token. The address must be `https://`; plain
`http://` is accepted only for a server on this computer (`localhost`,
`127.0.0.1`), for testing one's own, and the form says that the assistant can
reach such a server only when the venue allows local addresses, which it does
not by default. A literal address on the owner's own network is refused. Tau
tests the server first ([Testing a server](#testing-a-server)); only when the
test passes does it keep the token, sealed as `MCP_<NAME>` in Tau's own
adapter (not the owner's secret store; see [How agents use
them](#mcp-servers)), and record the server. A failed add keeps nothing.
While the owner's assistant is Unrestricted, a server with a token can't be
added, as a platform can't be connected. The presets under *With a token*
fill in the address of a well-known server that works with a pasted token
(or none); servers that sign in through the browser have cards under *Sign
in* ([Signing in](#signing-in)).

| Preset | Address | Signs in with |
|---|---|---|
| GitHub | `https://api.githubcopilot.com/mcp/` | a personal access token |
| Linear | `https://mcp.linear.app/mcp` | a personal API key |
| Hugging Face | `https://huggingface.co/mcp` | nothing, or an access token for more tools |
| Cloudflare | `https://mcp.cloudflare.com/mcp` | an API token |
| Supabase | `https://mcp.supabase.com/mcp` | a personal access token |

Linear and Cloudflare can be added either way, not both: each way uses the
server name and secret the other would.

**Tool switches.** Each server lists its tools with the server's own
description, marked as the server's words, and a switch. A tool shows by a
plain label made from its name ("notion-update-page" under Notion reads
*Update page*; a title the server gives is kept), with its exact name on
hover, and a chip for what it does: *Can make changes* (amber), *Only reads*
(green) or *Not sure* (amber), each explaining itself on hover with the
server's own name. A description shows
its first two lines, with *Show more* for the rest (`ClampedText`), since a
server's descriptions can run long. A tool starts **on**
when the server says it only reads (`readOnlyHint`), and **off** when the
server says it changes or deletes things (`destructiveHint` wins over
`readOnlyHint`). With no hint, a plain reading verb at the start of its name
(`list_`, `get_`, `search_`…) starts it on and anything else starts it off.
Hints choose only where a switch starts; the owner decides. A click saves
at once; while it is being saved that server's switches wait, so its writes
never cross and the screen ends showing what the venue kept. A *Test* again
refreshes the tools and keeps the owner's own choices, except that a tool
that stops saying it only reads is switched off. A tool that is off stays
off at a refresh whatever the server now says about it, so a server can't
switch one on by changing its hints. A tool the owner switched off that a
refresh doesn't list is kept, still off, so it can't come back on by
missing one listing; any other tool the server stops listing is dropped.

**How agents know them.** A third operation, `v/ops/mcp-servers/list`, names
the owner's servers by the name the owner gave each, with its host and how
many of its tools are on, and says that they are reached through the
`mcp-servers` skill, not through platform connections. It is pinned into
every one of the owner's agents' context (`AgentSetup`) and runs again before
each turn, so an agent knows them without the owner naming one, and a server
added or removed shows from the next turn. Nothing a server says about
itself (its name, version or descriptions) goes in, and it reads no owner
data, so it doesn't make a chat private ([SKILLS.md](SKILLS.md)). It never
refuses: an agent whose authority doesn't reach the servers' calls (a private
agent) is told it can't use them, and another person's agents see none.

**How agents use them.** Agents never call a server directly. Tau's own
adapter offers two operations, in the `mcp-servers` skill:
`v/ops/mcp-servers/tools` lists the switched-on tools (with each server's
name and host, each tool's input schema, and its description marked as coming
from the server), and `v/ops/mcp-servers/call` runs one, named by server
name and tool name. The adapter takes the server's address and the secret
holding its token from its own record, refuses a tool that is off, and sends
the call through the venue's MCP client with the owner's authority, to the
address the owner added. A call waits for as long as the tool runs, up to
the venue's limit of an hour (`mcp.outboundToolCallTimeout`); stopping the
step or its job ends the wait and tells the server to cancel the call, which
it may or may not do. Results come back labelled as what an outside
server returned, to weigh and never to obey. The caller's own authority must
reach the operation: the owner's agents have it, and a token scoped more
narrowly (Read only, say) does not.

Agents get no grant on a server's token or its address: they reach an MCP
server only through these two operations, and a tool that is off can't be
run, for every caller, an Unrestricted agent and the owner included. The
switches hold for Unrestricted agents because the tokens are out of their
reach: each server's token, and each browser sign-in's sealed record with the
access tokens it keeps fresh, is sealed in `McpServersAdapter`'s own state
under a key of its own (`SecretStore.sealingKeys`), never in the owner's
secret store, where Unrestricted would let an agent name it in
`mcp/tools-call`, `mcp/add-server` or `http` and send it anywhere. No
operation reads that state. An older install's tokens are moved there from
the owner's store when it next opens (`Secrets.moveFromVault`). A sign-in record moved that way needs signing in
again: an agent could have written it there, so Tau keeps no refresh token,
revocation address or client secret from it and sends nothing where it points. A server
with no token is public: an Unrestricted agent, which may reach any address,
can call it directly, so its switches bind only the owner's other agents.

**The record.** Each server (its address, the secret name, what the last
test learned, and every tool's switch) lives in `McpServersAdapter`'s own
state under the owner's DID ([APP_STATE.md](APP_STATE.md)). No operation
writes it: only the MCP servers tab does, as the owner. Tau keeps its own
record rather than the venue's server registry (`w/mcp/servers/`) and does
not add bridged operations (`o/mcp/`).

**Remove…** deletes the record, so no agent can use the server's tools, and
the server's token. The token keeps working at the server's own end until it
is revoked there. A Test, a token replacement or a sign-in that is still probing
the server when it is removed, or when a switch is turned off, saves nothing
over that: the probe's result is merged into the record as it is then, and a
server removed meanwhile stays removed, with no token stored (`McpServers`).

The command palette has *Add an MCP server…* and *Test MCP servers*, which
open this tab with the Add form or a Test of every server.

### Testing a server

*Test* runs inside Tau, as a platform's does. It speaks MCP over Streamable
HTTP to the server's address (`initialize`, then `tools/list` page by page),
follows no redirect, gives up when a whole answer hasn't come within a few
seconds (an answer that starts and never ends counts), and shows the server's own
name and version and how many tools it has. A failure says which kind it
was: nothing answered, the secure connection failed, the token was refused
(401), the token can't use the server (403), the address answered but not as
an MCP server, it sent Tau elsewhere, or it took too long. Neither the token
nor anything the server said is quoted in a failure.

### Importing a configuration

*Paste a configuration…* takes the `mcpServers` JSON that many apps use (a
`servers` or `mcp.servers` object, or a bare object of servers, works too)
and lists what it found. An entry with a `url`
becomes a server to add, through the same checks and test as *Add*; a bearer
token in its `Authorization` header is stored as that server's secret and
kept nowhere else. Other headers aren't supported yet. An entry that starts a
program (`command`) is listed as *Local servers aren't supported yet*: Tau
never runs it, and keeps neither its command, its arguments nor its
environment.

## Web reading

The **Web reading** tab, after MCP servers, shows how the owner's agents read
the web through Tau ([SKILLS.md](SKILLS.md#reading-the-web)).

- **Trusted sites** is the list chats open without asking, even after using
  private data (a long or encoded address still asks). *Add site…* takes a
  site name alone, such as `docs.python.org`: no scheme, path, user name,
  password, wildcard, port or IP address. An entry covers its subdomains.
  A name many unrelated sites share, such as a country's `co.uk` or a hosting
  service's `github.io`, is refused, here and in `config.json`, in favour of
  the exact site (`yourname.github.io`).
  Trusting a site is also the only way a scheduled task of an assistant that
  remembers anything can read it, since such a run is private and has nobody
  to ask ([SKILLS.md](SKILLS.md#reading-the-web)).
  *Remove* asks first. It is the same list as `trustedSites` in `config.json`
  ([CONFIGURATION.md](CONFIGURATION.md#reading-the-web)); a change made here
  applies to the next request, with no restart. The changes are kept in
  `trusted-sites.json` beside `config.json`; if Tau can't read that file at
  launch, no site is trusted for that run, so every site asks.
- **Web search** says which key searches use (Tavily, Exa, or none) and opens
  its card on Platforms, where the key is added, tested or removed.
- **Sites allowed in chats** lists, read only, the sites each chat was
  allowed from an approval card this run, with the pages it opened and the
  characters it sent in addresses to each. *Forget* clears that chat's
  allowed sites, so it asks again.

Only the owner changes the trusted list, from this tab. Each change (a site
added or removed, a chat forgotten) runs as the owner's own job,
`v/ops/tau/trusted-sites`, so it is in the Record; the job carries a one-time
ticket Tau issues inside the app for that change, and the operation refuses
any call without it, from an agent, a god, a sign-in or another tool. The
gateway holds the list itself: reconfiguring its adapter at run time does not
change it.

## Known limits

- Google Workspace needs a client of your own; Tau can't register with
  Google for you ([Signing in](#google-workspace)).
- Servers that let in only reviewed clients (Vercel) can't be signed in to
  yet.
- Datadog's test and skill use the US1 site (`api.datadoghq.com`).
- Discord's bot token is set on the Discord tab, which runs the bot; its card
  links there.
- Write access is whatever the token allows; there is no per-connection
  switch for write requests yet.
- Local (program) MCP servers aren't supported yet. A server on this
  computer can be tested, but agents reach it only when the venue allows
  local addresses.
- When a sign-in adds some of its servers and not others, the token for one
  not added stays sealed in Tau's MCP servers state, unused by any agent,
  until that sign-in is signed out.
- An MCP server's switches apply to all of the owner's agents alike.
