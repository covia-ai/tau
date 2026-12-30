# Identity

Tau's venue, users and agents are named from one root identity: a 32-byte
Ed25519 seed. Provider credentials and treasury signing keys are separate
secrets; the root seed does not replace them.

- **The venue** is the seed's `did:key`: it signs tokens, owns the store's
  encryption key, and is what other venues will know Tau by.
- **The owner** is a user of that venue, `<venueDID>:u:<slug>`, with no key of
  its own: the venue signs for it, and the chat acts as it so every turn is
  attributed to the owner rather than to "the operator".
- **An agent** is a sub-principal of its owner, `<userDID>:g:<agentId>`,
  bounded by its capabilities, never by its name.
- **The slug is fixed once chosen.** Renaming yourself changes the display
  name only; it never switches you to a different, empty agent.

| Principal | Form | Key | State |
|---|---|---|---|
| Venue | `did:key:z6Mk…` | the identity seed | `venue.etch`; the `v/` catalogue |
| User (the owner) | `<venueDID>:u:<slug>` | none: the venue signs for it | `w/`, `g/`, `s/`, `h/` under the user |
| Treasury | `<venueDID>:u:njord--treasury` | none: reached only through Njord's bridge | the signing keys in its `s/` |
| Agent | `<userDID>:g:<agentId>` | none: acts under the owner, capability-scoped | `<userDID>/g/<agentId>`; `n/` while it runs |
| Anonymous | `<venueDID>:public` | none | none; public access is off by default |

## Venue identity

The seed comes from the BIP39 recovery phrase chosen or imported at onboarding
(key hierarchy in [SECURITY.md](SECURITY.md)). The venue's DID is the
`did:key` of its public key, fixed the moment the seed exists and reproduced by
the phrase on any machine; Tau defaults to loopback and does not assign a
`did:web` alias. The venue key signs the bearer tokens the venue trusts,
identifies the venue to other venues ([NETWORK.md](proposals/NETWORK.md)), and derives
the key that encrypts the store. It is Convex-capable, but Tau does not
yet create or link a Convex account to it.

## User identity

The owner picks a **name**. `Identity` keeps two forms apart: the display
name exactly as typed, which the UI shows and the assistant says; and the
slug, a lower-case DID-safe label used only to form the principal.
The identity record holds name, slug and the full DID, and lives in the venue
store in Tau's adapter state ([APP_STATE.md](APP_STATE.md)), so the
recovery phrase brings it back with the store. The DID is pinned when the
home venue first launches and must equal `<runningVenueDID>:u:<slug>` on every
later launch, so a copied or edited profile cannot quietly move the UI to
another principal.

The user has no key: the owner-controlled venue key is its signing authority.
Off-process tools act as the user with a venue-signed token whose subject is
the user DID ([CONFIGURATION.md](CONFIGURATION.md)). Model API keys are kept
per user in the venue's encrypted secret stores, so each user's agents resolve
that user's key. *Settings → Identity* shows the name, the user DID, the home
venue DID, the venue's public key and, behind the passphrase, the seed; the
identicons beside them derive from the venue's public key and are a comparison
aid, not a substitute for checking the value.

**Switching user.** *Settings → Identity → Switch user* switches the app to
the venue principal itself for the session: the agents pane lists the venue's
own agents ([the gods](GODS.md), Odin first), the chat talks to them and the Inbox is
the venue's. The operator has a display name of its own, kept in
the same record as `operator`; it is a label only, since the operator is the
venue itself and has no slug or user DID. Every launch starts as the user.

**The treasury** is a user too, kept by Njord, the treasurer
([NJORD.md](NJORD.md)). A user and its agents use only their own secrets, so the
signing keys in the treasury's store can be used by nothing but a context
acting as the treasury, and Tau's bridges reserve that context for Njord.
This is a venue permission boundary, not isolation from native code running
in the same process ([SECURITY.md](SECURITY.md#assumptions-and-limitations)).
Its slug, `njord--treasury`, is one no name can produce, since `Identity`
collapses runs of separators.

## Agent identity

An agent is `<userDID>:g:<agentId>`, the same `g` namespace its record lives
in. A bare path in its configuration, `w/skills` or `n/memory`, still means
the owner's namespace: the DID says who acted, not whose data a path names.

Tau uses Covia's `AgentAddress` to resolve a chat step's agent reference.
An agent DID and the corresponding `<ownerDID>/g/<id>` path point to one
agent. Two owners can each have an agent with the same id and display name.
Only the acting principal's agents take their names and activity from the
current roster. Switching principal clears the roster, its activity and
pending reads before showing the next principal's agents.

The default agent is `Tau` (`chat.agentId`), including when this key is omitted.
Set the key explicitly to use an existing assistant's id and retain its memory
and conversations.
A new agent's id is
the name the owner typed in plain letters (`AgentRef.newId`): accents are
dropped, anything else an id cannot hold becomes `-`, a number is added when
another agent has the id, and a name with no Latin letter or digit gets
`agent`. It never changes. The record keeps the name as typed, in
`config.name`, and the assistant's skills tell it to do the same for an agent
it makes. The display name is the one the record sets; without one, the
standard agent shows as the app's name, `Tau`, whatever its id, and any other
agent as its id (`AgentRef.displayName`). The default system prompt names the
assistant as the app shows it, not by its id ([`chat`](CONFIGURATION.md#chat)). What
makes an agent itself is its record: its system prompt, its model, its private
memory at `n/memory` (across sessions, not shared with the owner's other
agents), its sessions, and the skills it can see. The owner writes a new
agent's system prompt in the New agent dialog, starting from a template, and
can change any agent's later on its Agent tab, the standard agent's too; a god's
is fixed. The editor can start again from Tau's default. Tau's default text improves with
updates, and anything else stays as it was written. `chat.systemPrompt` in `config.json`
also sets the standard agent's, and the later of the two changes stands. The new agent's chat
explains [model warnings](ONBOARDING.md#settings-afterwards) once. Other
setup warnings, such as two skills of one name, appear in the creation
dialog in Covia's words (`ChatSession.createWarnings`). What it knows of the owner
in `w/memory` it shares with their other agents. Each turn, the read-only
`tau-context` load (`v/ops/tau/context`) tells it who its owner is, its own agentId, and the
day, date and time zone at the start of the session. The load's words on manner,
such as answering ordinary questions directly, hold only where the agent's own
instructions and the owner don't say otherwise.

An agent's page, its Agent tab, is a card for each thing the owner can make
their own, each with a button that says what it does (`AgentCards`,
`SettingCard`). At the top, always in view, is who it is: its mark, name, run
state, kind, Agent ID, where it lives and when it was last active, with *Stop*
while it works. What went wrong comes next, in red, whenever there is
something: its last error, and what it is set up with that is *Unavailable*.
Then the cards:

- **How it works**: the first lines of its instructions, with *Show more*, and
  whether they are the owner's or Tau's. *Edit* opens them on the card itself,
  to change there (`InstructionsEditor`). While they are open the page stays as
  it is, whatever the agent does meanwhile, and leaving it with words not saved
  asks first: another tab, agent or user, locking, and closing Tau. Instructions
  that something else changed meanwhile are not written over, and a save that
  fails keeps the words, with why. *Start from Tau's default* types the default
  over them, which undo takes back.
- **What it may do**: *Scoped* in green or *Unrestricted* in amber, how many
  things it does outright and how many wait for the owner's yes. *Show the
  list* has every permission, those that ask under *Asks you first*, and the
  buttons for each. *Choose* sets them one by one.
- **Model**: its name, where it comes from and whose key it uses
  ([An agent's model](#an-agents-model)). *Change* asks for another.
- **What it always knows**: what is in every turn. *Change* edits it.
- **Tools and skills**: how many tools are always ready and where it finds
  skills, with *Show the list*. *Change tools* and *Change skills* edit them
  ([SKILLS.md](SKILLS.md#what-the-assistant-starts-with)).

The cards name Tau's own tools and context in plain words, and what the owner
added as it is kept. Everything technical is under *Technical details*: Id,
Agent ID, owner, operation, tasks, timeline, the limit on one turn, the exact
address of all that the cards name, and the raw summary. What came of a change
is said on its own card, and in the chat. A card without a button is one the
owner can't change there: a god's page says that Tau looks after it, and an
envoy's says which parts make it an envoy.

The standard assistant is made by its first message; until then the tab says
it hasn't started. In a chat, the agent's name in the header and the info
button beside it open this page, as Cmd-I (Ctrl-I) does.

### An agent's model

`AgentModel` reads an agent's model from its record, and where it comes from:

- **Its own.** An agent the owner made keeps the model it was given, whatever
  the default becomes. *Change* on its page's *Model* card, or the model's name with
  the arrow above the message box in its chat, changes it for that agent
  alone, from its next message. The form's title names the agent, its first
  line says who changes, and the line under the choice says whose key pays.
- **The owner's default**, chosen in *Settings → Models*
  ([ONBOARDING.md](ONBOARDING.md#settings-afterwards)). The standard assistant
  follows it, or can be given a model of its own in the same form, and put back
  on the default there. `config.ownModel` marks its record while it has its
  own. The gods always use the default.
- **Its maker's**, for an agent the assistant made: the assistant's own, which
  it follows, or one the assistant named. The owner can't change either on its
  page, since it thinks with the assistant's authority (below). A scoped
  assistant can let the agents it makes use only the model it has itself, so
  one made for the assistant's present model can't use it once the assistant
  has another. The form names those before the change; the assistant can then
  change them.

A key belongs to the owner, not to an agent: there is one for each provider,
shared by all their agents, and the page says which one the agent uses. An
agent whose configuration names a key of its own (`config.apiKey`, which an
agent or an outside tool can set) uses that, and the page says so. Moving it to
another provider clears that key, with the address and options meant for the
last one, so no provider is sent another's key. A model whose provider has no
key yet is refused in the form.

*Limit on one turn*, under *Technical details*, is how many tool steps the agent may
take before its turn is stopped (`TurnLimit`). *Change limit* writes the
agent's own `config.maxToolIterations`; an empty field takes it away, so the
agent follows the default, which the page and the field both show: the
venue's [`maxToolIterations`](CONFIGURATION.md), or for a goal tree, where
each goal and subgoal has the limit to itself, Covia's built-in 50. Covia
passes over a value it can't use without a word, so the form refuses one. The
page has no limit for an agent whose turns Covia doesn't run, such as a
linked agent. The owner can set it for every agent, the standard one and the
gods included: applying their configuration again leaves it alone.

An agent has no independent identity key. It acts within its configured
capabilities and its owner's authority, which may include using that owner's
credentials. Tau's default owner agent holds the scoped assistant set on a new
install (below); loading skills neither narrows nor widens it.

### What an agent may do

An agent made in the New agent dialog starts with its template's caps
(`AgentPermissions`), not Unrestricted. Every one may run operations (each
still checks what it touches), read the workspace and the file roots, follow its jobs,
keep its own notes and the shared memory, load skills, and ask the owner
through the Inbox. Personal assistant adds writes and deletes in the workspace
and the file roots, and handing work to the owner's other agents; Research
adds workspace writes; Software development adds file-root writes and deletes
and workspace writes; Writing & editing adds workspace writes and deletes;
Blank slate adds nothing; Private takes away (below). Every write and delete grant is gated by
`v/ops/tau/confirm-change`, which asks the owner or finds that they always allow
the change ([SKILLS.md](SKILLS.md#deletes-and-overwrites-wait-for-you)).

Reaching the internet takes an `outbound` grant (`outbound/http` on the
owner's `outbound`) besides the right to run `http:get` and `http:post`. No
template holds one. The main assistant gets one per connected platform, bound
with `nb.url` to that platform's address, beside the use of that platform's
keys bound the same way ([CONNECTIONS.md](CONNECTIONS.md#what-your-agent-may-do-with-a-connection)).
The venue's address policy keeps every agent off this computer and the local
network regardless. Covia checks the same grant when an agent sends to an
outside A2A agent, runs an operation on another venue or follows its job
there, so a new install's assistant starts none of those; importing an A2A
agent asks the owner first. An outside agent the owner has made one of their
agents is another matter: asking it takes only the right to ask the owner's
agents, and the call goes out on the owner's authority. Such an agent is a
linked agent, which the owner makes on the Agents screen
([REMOTE_AGENTS.md](REMOTE_AGENTS.md#linked-agents)). Outside agents reach Tau through access tokens, envoys and
rooms ([TOOL_ACCESS.md](TOOL_ACCESS.md), [REMOTE_AGENTS.md](REMOTE_AGENTS.md)).

Public web pages and searches need no `outbound` grant: they go through Tau's
own `v/ops/tau/fetch` and `v/ops/tau/search`, which hold no key for any agent and ask the
owner first once a chat has used private data, unless, for a search, they
let that agent search without asking ([SKILLS.md](SKILLS.md#reading-the-web)). Running operations covers them for
every template, the Research template and the main assistant among them. The
private agent's set does not name them, and the gateway refuses it, the gods
and the venue's own agents besides.

**Private (stays on this computer)** goes further: it scopes `invoke` as
well (`PrivateAgent.CAPS`), so no grant added later reaches the internet: it names
the workspace, memory, file and Inbox operations and Tau's context load and
change gate, and nothing else, so `http`, `mcp`, `a2a`, `grid`, `remoteagent`,
`agent`, model, messaging and Claude Code operations are all outside it. It has
no stored keys or connected accounts, no grants over the owner's other agents
(it cannot hand work to one, which may run on a cloud model), no rooms or
schedules, and no workspace writes, the shared memory included, since cloud
agents read those; it keeps its own notes and writes to the file roots through
the change gate. Tau's own operations (the gods' bridges, envoys, Moltbook)
act with grants of their own that the caller's caps do not limit, so they
refuse an agent whose caps are within the private set
(`TauAdapter.refusePrivate`): the private agent cannot reach a god either.
Unrestricted is not offered with it. Its model is an Ollama model, chosen from
those Ollama reports installed, and Ollama must answer at a loopback address.
The agent is created with `config.privateAgent`; whether it is still private
is read from its record each time (`PrivateAgent.state`): its caps a subset of
the template's and its model local; the form that changes it accepts no other. The chat shows "Stays on this computer"
while it is, and its page says when it no longer is. `PrivateAgentTest` walks
the venue's catalogue to show the caps cover no operation that reaches off
the computer. See [PRIVACY-ON-YOUR-MACHINE.md](PRIVACY-ON-YOUR-MACHINE.md).

**The main assistant** of a new install gets the scoped assistant set
(`AgentPermissions.ASSISTANT`), derived from what its skills, tools, and loads
call, each run under the set by `AssistantScopeTest` and every shipped tool
placed by `AssistantInventoryTest`: the base above; gated writes and deletes
in the workspace, the file roots and the owner's drives (the vault among
them); its Moltbook key, used without being seen and only at Moltbook; each
connected platform's keys, used without being seen and only at that
platform's address (a connected account's token likewise, at its
provider's, once Tau completes its connection);
listing keys, and storing a new key (replacing one asks); making agents (asks when it gives one permissions), asking and
messaging them, and changing them and their conversations (asks before
changing what one may do, or deleting); reading the Inbox; running and
cancelling the owner's schedules; reading, posting in, and creating rooms;
storing assets; letting the agents it makes use its own model (below); listing the owner's access tokens; making and changing envoys,
as the owner's setting for it allows ([PERMISSIONS.md](PERMISSIONS.md)); and Claude Code in the owner's projects. The gods are asked through
Tau's bridges, which carry their own grant, and a relaunch is Odin's to run,
so neither needs more. It cannot widen its own caps: Covia refuses caps their
author does not hold, and an agent it makes without caps gets none.

**The agents it makes** think with its authority, not the owner's: Covia runs
an agent's model calls as whoever made it. One whose config names no model
runs on the assistant's, the one the owner chose, and follows it when the owner
chooses another. So its *Model* card has no button, and names the assistant
instead. For those calls the assistant holds two grants
(`ModelUse`): the use of that model's key and the way to its provider, both
bound to the provider's address and gated by `v/ops/tau/confirm-model`, which
lets through only a call of that model, with the same provider options. So neither the assistant nor a helper
can read the key, send it elsewhere, use another model with it, or make any
other request there. The assistant could call the model itself. Tau binds the
grants when the assistant is first ready in a launch and after each change of
its model. `HelperAgentTest` runs all of this.

What the set does not cover, in the list on the agent's page as *Needs an extra
grant*: copying an agent (`agent:fork`), deleting a stored key, using a stored
key or connected account it was not given, signing with a stored seed (Njord
signs) or setting up a Discord or Telegram bot, seeing a stored key's value
(no agent ever can), adding or removing tool servers, reaching the internet
directly, disconnecting a connected account, handing out access
(`ucan:issue`), creating, changing or revoking an access token or reading its
key, reading the venue's settings, and running the venue (people,
adapters, restarts, and relaunches), which Odin does when asked. What it does
without asking, listed as *Doesn't ask first*: making something new, its own
notes and the shared memory, running or cancelling one of the owner's
schedules, reading public pages and searching through Tau until a chat has
used private data ([SKILLS.md](SKILLS.md#reading-the-web)), and Claude Code's
own edits inside its project.

**Choosing for yourself.** Those sets are where an agent starts. *Choose what
it may do…* on its page lists each permission they are made of, with *Allowed*,
*Ask me first* and *Off* (`AgentRights`, `RightsEditor`), and saving writes the
agent's caps. What asks is the same gate. Where the owner chooses that, it asks about a post in a room,
a new room, a Claude Code run or a stored asset, call by call, and the card shows everything the call is given;
finding its Claude Code projects doesn't ask. Choosing *Ask me first* takes back what was
always allowed there. These bound the choices:

- *Ask me first* is there only where the gate really asks. Reads, messages to
  other agents and schedules are allowed or off.
- Making or changing other agents and storing keys can be asked about or off, never
  allowed outright: through another agent's permissions, or a key that connects
  a platform, an agent could give itself more than its owner chose. As before, a new
  agent with no permissions and a new key that connects nothing don't ask.
- Only the main assistant is offered making agents, since those think on
  [its grants for its model](#what-an-agent-may-do).
- An agent another agent made is held to its maker's permissions as well as its
  own, so its page says so and it can't be made Unrestricted.
- A room open to everyone stays open to the owner's agents. An agent can open a
  room to everyone only for what it may do in it itself.
- A permission a wider one takes in says which. Writing to the workspace takes
  in the shared memory, which never asks.

A grant the form has no line for is listed at its end, to keep or take away, but
for those bound to an address: a connection's and the model's stay as they
are. An agent made to stay on this computer can only be given less. The form
isn't on an envoy's page, whose permissions are its remote agent's terms, or a
god's.

*Unrestricted* is an explicit, labelled choice: in the New agent dialog, and
on an agent's page (*Make it Unrestricted…*, under the list of what it
may do), which says that
its deletes and overwrites will not ask, scheduled runs included, and what it
could do with anything the owner has connected. Tau then keeps each connected
key that has one site to it ([CONNECTIONS.md](CONNECTIONS.md#what-your-agent-may-do-with-a-connection)). An
assistant from an older install keeps the caps it has, less any the scoped set
has since given up (its rights over access tokens, unless granted since), and
one still on the standard set is given the right to make envoys once, unless
its owner has chosen its permissions; its
page offers *Use the scoped set…* in one click, listing what changes. Choosing the permissions of an
Unrestricted agent starts from the scoped set, or for another agent the personal assistant's. The agent's page (*Agent
info*) lists what it may do in plain words. Caps are an owner's decision:
setting up an existing agent never changes them.

Covia can issue a UCAN to an agent's Agent ID after an Inbox approval, but the agent
cannot yet present that grant on later calls (see below). Tau's `hitl` skill
therefore offers no grants. An Inbox answer is not a general interception or
approval mechanism for tool calls. Per-agent keys and accounts are a proposal
in [NETWORK.md](proposals/NETWORK.md).

## Known limits

- One venue serves one owner
  ([tau#3](https://github.com/covia-ai/tau/issues/3)).
- An agent cannot yet present a grant the owner approved: the token reaches it
  as text in its conversation, not as authority it holds
  ([covia#447](https://github.com/covia-ai/covia/issues/447)), so the `hitl`
  skill offers no grants. An approval that runs one exact call is
  [covia#592](https://github.com/covia-ai/covia/issues/592).
