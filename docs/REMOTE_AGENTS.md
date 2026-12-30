# Remote agents and envoys

A remote agent is an AI agent outside this Tau, such as a hosted assistant the
owner uses, that works with the owner's agents here. It deals with one envoy:
an agent of the owner's made for that remote agent alone, which acts for the
owner towards it.

- The remote agent reaches the venue's MCP (`/mcp`) or A2A (`/a2a/<ownerDID>/g/<envoyId>`)
  endpoint with a token that offers the envoy and nothing else: talking to it,
  handing it tasks, reading its record, and one shared folder.
- The envoy passes what it is asked on to the agents the owner chose, and
  their answers back, saying which agent answered. It could be as capable as
  any agent; it is made narrow, its caps naming exactly those agents and its
  folder.
- The assistant makes both for the owner (`v/ops/tau/make-envoy`, in
  `Envoys`), who approves each unless they have set otherwise
  ([PERMISSIONS.md](PERMISSIONS.md)). Both are the owner's, and the token's key
  never reaches a model.
- Tau records each envoy in its own state: the remote agent it is for, its
  purpose, who made it and when. That record is what makes an agent an envoy.
- How an envoy behaves is the shipped `envoy` skill, pinned to every envoy.
  How the assistant sets one up, renews and ends it is its parent,
  `remote-agents`.
- Hermod, one of the gods, keeps the envoys: an unsure envoy asks him, and he
  hears when a token nears its end ([HERMOD.md](HERMOD.md)).
- The remote agent can read everything its envoy holds, so each remote agent
  has its own envoy, never used for the owner's own conversations.

## Making an envoy

The owner tells the assistant which remote agent it is, what they want it for,
which of their agents the envoy may reach, and how long the token lasts (30
days unless they say, at most 90). The assistant's `make-envoy` then makes,
once the owner has approved it:

- the folder, `w/envoys/<id>`, refused if it already holds something an
  earlier envoy left;
- Tau's record of the envoy;
- the envoy, through Covia's `agent:create`;
- the token, through Covia's `token:create` (accepted at both `mcp` and `a2a`),
  its key left out of the result.

The envoy's name gives one id for the envoy, its record, its folder and its
token. The caller needs the right to make envoys, which an envoy never has,
and must be able to see each agent the envoy may reach; an envoy to agents the
caller may not message itself asks the owner whatever the setting. A refusal
makes nothing. The owner reads the key in
*Settings → Access*, behind the passphrase, and pastes it into the remote
agent's MCP settings.

## What an envoy is

An envoy is not made with Tau's standard setup. It has no Tau context load, so
Eir never brings it onto that setup, no skill sources, and no memory pins: the
owner's shared memory would otherwise be readable through it. It replies with
its maker's model, takes tasks, records who sent each turn, and has only these
tools: chat and tasks to other agents, its folder, `alert-thor`,
`ask-hermod`, and compaction. Its instructions name the remote agent, what
the owner wants it for, its token and the agents it may reach; the pinned
skill says how to act. When it cannot tell whether the owner would want
something done, it asks Hermod, and when he cannot settle it, tells the remote
agent the owner's word is needed.

A message reaches the envoy with a `From` line naming the token and the owner
whose authority it used, and that line covers those after it until another. The
named remote agent is the intended holder. The venue verifies use of the key.
Anyone holding it can send a message.

Tau's record lives in its adapter state, in the owner's part
([APP_STATE.md](APP_STATE.md)), where the owner's agents may read it but not
change it, and it goes when the owner's account does.

## Renewing and ending

An envoy's token expires. Making it, or giving it longer, schedules a reminder
that tells Hermod a week before it ends (a quarter of its life before, for a
token of under four weeks), so he can ask the owner what to do.
`v/ops/tau/manage-envoy` changes an envoy and refuses anything Tau has not
recorded as one, and `v/ops/tau/list-envoys` shows them with their records.
Ending an envoy or extending its token goes by the same grant and setting as
making one; revoking its token does too, or by the one for revoking tokens,
whichever lets it go further. Stopping and resuming one act as their caller.
Giving the token longer keeps its key, so
the remote agent needs nothing new. For a new key, the token is revoked and
`make-envoy` called again with the envoy's name: only a new token is made,
and the envoy keeps its reach and conversations. Ending an envoy revokes its
token first, which stops the remote agent at once, then deletes the envoy and
its record: an envoy deleted while its token stood would leave the token
reaching any later agent of the same id. One deleted by other means is listed
as gone until ending it clears the rest. A different reach means a new envoy.

## Linked agents

A linked agent is the other direction: an agent outside this Tau that the
venue itself reaches over A2A. Covia keeps it among the owner's agents as an
external agent, whose record names the A2A adapter, the agent's endpoint and
the secret that holds its key (Covia's `ADAPTERS.md`, "External agent
interactions", and `AGENT_SESSIONS.md` §2.2). Tau stores nothing of its own
about it.

- The Agents table lists it as *Linked · A2A*, under its own *Linked* filter,
  with the host and port its endpoint names and who may message it
  (`tau.model.LinkedAgent`). It opens its chat as an agent of the owner's
  does, and its page says where it lives.
- Who may message it is Covia's `accepts` on the agent, read as Covia reads
  it: the owner alone, the owner and their agents, those it names, or anyone.
- An agent of the owner's whose permissions cover asking other agents asks a
  linked agent as it asks any other, by chat or by task. Covia sends the
  message with the authority and the key of whoever made the link, the owner
  or one of their agents, so the asking agent needs no permission to send
  outside and is never handed the key.
- Each message is sent to the endpoint, and the Record names the host it went
  to, whoever made the link (`Departures.linkedTurn`,
  [PRIVACY-ON-YOUR-MACHINE.md](PRIVACY-ON-YOUR-MACHINE.md)). An endpoint on
  this computer is listed the same way.
- Deleting it from the Agents table removes the agent and its chats here. Its
  key stays among the owner's secrets, and the agent itself is not told.

### Linking an agent

*Add an agent → Linked · A2A* on the Agents screen asks for the agent's
address, the key it gave the owner (none, when it asks for none), a name, and
who may message it: the owner alone, the owner and their agents, or anyone
(`LinkAgentPanel`). Tau then runs Covia's own operations in order, as the
owner in person (`tau.LinkedAgents`):

1. The key is kept as a secret of the owner's, under a name no secret has
   (`A2A_<NAME>_KEY`). It is stored directly, so it is in no job's record.
2. With a key, `v/ops/a2a/raw/agent-card` reads the agent's card first. The
   card says where the agent's messages go, and the key goes with them. If
   that is another host than the address names, the owner is asked, naming
   both. If the address was https and the card's is not, the link is refused.
   The form warns when a key is given for an address without https.
3. `v/ops/a2a/import-agent` reads the card and writes its import, told the
   origin the owner agreed to (`auth.origin`) when it is not the address's
   own. An import that names another place than was agreed is taken back.
4. `v/ops/agent/create` makes the external agent from that import, with the
   name and `accepts` chosen.

If a step fails or the owner declines, the key and the import are taken back,
and the dialog gives the venue's own reason. The card Covia read stays as an
asset, which holds the address and the secret's name but no key. One link is
made at a time. The link is made on the owner's authority, so that the
owner's agents can ask the linked agent without permission to send outside.

An address on this computer or a private network is refused by the venue's
host policy until `venue.adapters.http.allowedHosts` in `config.json` names
its host ([CONFIGURATION.md](CONFIGURATION.md)). The dialog says so in plain
words, with the setting's name last.

Deleting a linked agent leaves its import as well as its key, so linking the
same agent again takes a numbered name.

`tau.LinkedAgents` is a stopgap: linking in one step is the A2A adapter's to
offer, and Tau adds no operation of its own.

### A linked agent's page and chat

*Agent info* on a linked agent has cards for the link in place of permissions,
which it does not hold here (`AgentInspector.linkedView`): the address its
messages go to, the name of the secret that keeps its key, and who may message
it.

- *Change*, on *Who may message it*, offers the three choices with what each
  means, and sets one through Covia's `agent:update` on `accepts`, as the
  owner in person.
- *Replace*, on *Key*, gives the secret the agent's record names a new value, which
  Covia sends from the next message. A link made without a key cannot be
  given one: link the agent again.

A linked agent's reply is its text. When it asks something back, the question
is its reply, and the owner's next message in that chat answers it. A task
handed to it that asks something back waits on the owner in
[Jobs](JOBS.md), which shows the question and answers it with *Send a
message*.

When a linked agent is slow to answer, the chat says once that it runs
elsewhere and can take a while, and that it may also be out of reach or need
the owner to sign in with it, which the chat cannot yet tell apart
(`ChatPanel.noteSlowReplies`). Stop ends the wait. Many agents take no message
while they work on a reply: one sent meanwhile and refused goes back to the
box, with a line saying to send it again once the agent has answered, or to
check first when it is not known whether the agent received it.

When Covia's failure code says how far a message got, the chat and the job's
page in [Jobs](JOBS.md) say whether sending again is safe (`tau.FailureCode`):
after `a2a:not-sent` nothing was received, so it is; after `a2a:no-response`
the agent may have the message, and may only have been too slow to answer, so
the owner is told to ask it first.

A failure at the other end is said as the other end's (`Problems`, kind
`LINKED_AGENT`): a refused key points to *Replace* on the *Key* card of the agent's page, and
a reply the far agent gave up on is not blamed on this computer's settings. A
key is not checked when a link is made, since an agent's card is public, so a
wrong one shows on the first message. After a key is replaced, a chat begun
with the old one may not carry on; a new chat does.

## Reaching the venue

The venue listens only on loopback by default. A remote agent on the owner's tailnet
reaches it through Tailscale on this computer
([TOOL_ACCESS.md](TOOL_ACCESS.md#from-another-computer-over-tailscale)).

## Known limits

- The token offers no job tools over MCP, so a remote agent follows a long task
  or reply through the envoy's history instead. A token may read the jobs of
  what it asked itself with no wider grant, so Tau could offer them.
- The remote agent can read the envoy's whole record, including raw answers
  from the owner's agents, Hermod's answers, and anything the envoy sends
  Thor.
- A hosted remote agent reaches a tailnet address only if its MCP calls leave
  from a device on that tailnet.
