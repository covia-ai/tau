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
- The assistant makes both for the owner (`brightside:make-envoy`, in
  `Envoys`), as itself. So the token is the assistant's, listed as made by it
  and narrowed with it, and its key never reaches a model.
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
all as the assistant:

- the folder, `w/envoys/<id>`, refused if it already holds something an
  earlier envoy left;
- Tau's record of the envoy;
- the envoy, through Covia's `agent:create`;
- the token, through Covia's `token:create` (accepted at both `mcp` and `a2a`),
  its key left out of the result.

The envoy's name gives one id for the envoy, its record, its folder and its
token. The caller must be able to grant every capability the envoy and its
token carry, so an envoy, or any agent narrower than the owner's assistant,
cannot make one. A refusal makes nothing. The owner reads the key in
*Settings → Access*, behind the passphrase, and pastes it into the remote
agent's MCP settings.

A token stands for its maker, so the assistant makes it rather than the owner:
only the owner in person can make a token that stands for them (Covia's
[ACCESS_TOKENS.md](https://github.com/covia-ai/covia/blob/develop/venue/docs/ACCESS_TOKENS.md)). Settings cannot
give an agent's token a new key.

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

A message reaches the envoy with a verified `From` line naming the token and
its maker, the assistant. The envoy treats such a message as the remote
agent's, whatever it claims.

Tau's record lives in its adapter state, in the owner's part
([APP_STATE.md](APP_STATE.md)), where the owner's agents may read it but not
change it, and it goes when the owner's account does.

## Renewing and ending

An envoy's token expires. Making it, or giving it longer, schedules a reminder
that tells Hermod a week before it ends (a quarter of its life before, for a
token of under four weeks), so he can ask the owner what to do.
`brightside:manage-envoy` changes an envoy and refuses anything Tau has not
recorded as one, and `brightside:list-envoys` shows them with their records;
both act as their caller. An assistant that may change the envoy but holds no
right over tokens ends it, or revokes or extends its token, once the owner
approves that call in the Inbox. Giving the token longer keeps its key, so
the remote agent needs nothing new. For a new key, the token is revoked and
`make-envoy` called again with the envoy's name: only a new token is made,
and the envoy keeps its reach and conversations. Ending an envoy revokes its
token first, which stops the remote agent at once, then deletes the envoy and
its record: an envoy deleted while its token stood would leave the token
reaching any later agent of the same id. One deleted by other means is listed
as gone until ending it clears the rest. A different reach means a new envoy.

## Reaching the venue

The venue listens only on loopback by default. A remote agent on the owner's tailnet
reaches it through Tailscale on this computer
([CONFIGURATION.md](CONFIGURATION.md#from-another-computer-over-tailscale)).

## Known limits

- The token has no job tools. Reading a job needs `job/read` on all of the
  owner's jobs, so a remote agent follows a long task or reply through the
  envoy's history instead, until a token can read the jobs it started alone.
- The remote agent can read the envoy's whole record, including raw answers
  from the owner's agents, Hermod's answers, and anything the envoy sends
  Thor.
- A hosted remote agent reaches a tailnet address only if its MCP calls leave
  from a device on that tailnet.
