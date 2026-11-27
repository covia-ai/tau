# Remote agents and relays

A remote agent is an AI agent outside this Tau, such as a hosted assistant the
owner uses, that works with the owner's agents here. It talks to one relay: an
agent of the owner's made for that remote agent alone.

- The remote agent reaches the venue's MCP endpoint with a token that offers
  the relay and nothing else: talking to it, handing it tasks, reading its
  record, and one shared folder.
- The relay passes what it is asked on to the agents the owner chose, and
  their answers back, saying which agent answered. Its caps name exactly
  those agents and its folder.
- The assistant makes both for the owner (`brightside:make-relay`, in
  `Relays`), as itself. So the token is the assistant's, listed as made by
  it and narrowed with it, and its key never reaches a model.
- How a relay judges what to pass on is the shipped `relaying` skill, pinned
  to every relay. How the assistant sets one up, renews and ends it is its
  parent, `remote-agents`.
- Hermod, one of the gods, keeps the relays: an unsure relay asks him, and he
  hears when a token nears its end ([HERMOD.md](HERMOD.md)).
- The remote agent can read everything its relay holds, so each remote agent
  has its own relay, never used for the owner's own conversations.

## Making a relay

The owner tells the assistant which remote agent it is, what it is for, which
of their agents the relay may reach, and how long the token lasts (30 days
unless they say, at most 90). The assistant's `make-relay` then makes, all as
the assistant:

- the folder, `w/relays/<id>`, refused if it already holds something an
  earlier relay left;
- the relay, through Covia's `agent:create`;
- the token, through Covia's `mcp:create-token`, its key left out of the
  result.

The relay's name gives one id for the relay, its folder and its token. The
caller must be able to grant every capability the relay and its token carry,
so a relay, or any agent narrower than the owner's assistant, cannot make one.
A refusal makes nothing. The owner reads the key in *Settings → Access*,
behind the passphrase, and pastes it into the remote agent's MCP settings.

A token stands for its maker, so the assistant makes it rather than the owner:
only the owner in person can make a token that stands for them (Covia's
[ACCESS_TOKENS.md](https://github.com/covia-ai/covia/blob/develop/venue/docs/ACCESS_TOKENS.md)). Settings cannot
give an agent's token a new key.

## What a relay is

A relay is not made with Tau's standard setup. It has no Tau context load, so
Eir never brings it onto that setup, no skill sources, and no memory pins: the
owner's shared memory would otherwise be readable through it. It replies with
its maker's model, takes tasks, records who sent each turn, and has only these
tools: chat and tasks to other agents, its folder, `alert-thor`,
`ask-hermod`, and compaction. Its instructions name the remote agent, its
token and the agents it may reach; the pinned skill says how to relay. When it
cannot tell whether the owner would want something done, it asks Hermod, and
when he cannot settle it, tells the remote agent the owner's word is needed.

A message reaches the relay with a verified `From` line naming the token and
its maker, the assistant. The relay treats such a message as the remote
agent's, whatever it claims.

## Renewing and ending

A relay's token expires. Making it, or giving it longer, schedules a reminder
that tells Hermod a week before it ends, so he can ask the owner what to do.
`brightside:manage-relay` changes a relay and refuses anything that is not
one, and `brightside:list-relays` shows them; both act entirely as their
caller. Giving the token longer keeps its key, so the remote agent needs
nothing new. For a new key, the token is revoked and `make-relay` called again
with the relay's name: only a new token is made, and the relay keeps its reach
and conversations. Ending a relay revokes its token first, which stops the
remote agent at once, then deletes the relay: a relay deleted while its token
stood would leave the token reaching any later agent of the same id. A
different reach means a new relay.

## Reaching the venue

The venue listens only on loopback. A remote agent on the owner's tailnet
reaches it through Tailscale on this computer
([CONFIGURATION.md](CONFIGURATION.md#from-another-computer-over-tailscale)).

## Known limits

- The token has no job tools. Reading a job needs `job/read` on all of the
  owner's jobs, so a remote agent follows a long task or reply through the
  relay's history instead, until a token can read the jobs it started alone.
- The remote agent can read the relay's whole record, including raw answers
  from the owner's agents, Hermod's answers, and anything the relay sends
  Thor.
- A hosted remote agent reaches a tailnet address only if its MCP calls leave
  from a device on that tailnet.
