# Hermod, the messenger

This proposal adds a fifth god, Hermod, who keeps the connections between
remote agents and the owner's agents: he sets relays up for the owner, watches
them, manages them, and is who a relay asks when it is unsure. Nothing in it is
built. Relays as they are today are in [REMOTE_AGENTS.md](REMOTE_AGENTS.md);
what every god shares is in [GODS.md](GODS.md).

- **His reason to be a god is independence**: from the relays, which carry an
  outsider's words, and from the owner's assistant, which holds nearly all the
  owner's authority and must not take those words in.
- **A relay's token would be the relay's own**, so it reaches no more than the
  relay does and ends with it. That needs a change in Covia.
- **Tau checks; Hermod judges.** Deterministic checks wake him once for each
  concrete condition: a token near expiry, a relay stopped by a fault, a relay
  or token out of shape. No patrols.
- **He narrows at once and widens only with the owner's yes.** He acts on
  relays through one Tau operation that refuses anything else, and each change
  is reported to Odin.
- **What he writes to a relay, the remote agent reads.** An answer holds only
  what the owner would let that remote agent see. While he works on a relay's
  question, his bridge would let him only read or narrow that relay.

## Why a god

GODS.md admits a god for authority ordinary agents should not hold,
independence from the agents it acts on, or responsibility across the venue.
Three ways to do this job were weighed:

- **A skill on the owner's assistant**, as `remote-agents` is today. The
  assistant can already make, renew and end relays. But it acts only when the
  owner talks to it, so nothing watches between chats; and a relay that asked
  it for advice would put an outsider's words into the agent with nearly all
  the owner's authority, in the owner's own conversations — the thing a relay
  exists to prevent.
- **An ordinary agent of the owner's** with caps over relays alone. It would
  be independent of the relays, but every assistant of the owner's can
  reconfigure or delete it, so an assistant turned by injected content could
  widen it; its caps would have to be rewritten for every new relay; and it
  answers to no overseer.
- **A god.** The venue owns it, so no assistant reaches it; it answers to
  Odin; it watches every user's relays; and its run bridge can act on a relay
  whichever agent made it.

What Hermod needs that neither of the others gives is independence from both
the relays and the assistant, standing to cut off any relay whoever made it,
and one place that knows every relay and what the owner has said about it.
His cost is model turns, which the triggers and consultations below bound.

He too takes in an outsider's words, through relays' questions, while holding
more than a relay. What keeps that from being the assistant's problem over
again is how little he holds: relays alone, through an operation that refuses
anything else; reads narrower than every god's (open question 4); and, while
he works on a relay's question, only reading or narrowing that relay
([What an ask may cause](#what-an-ask-may-cause)).

## Making a relay

The owner tells the assistant which remote agent it is, what it is for, which
agents the relay may reach and for how long, as today. The `remote-agents`
skill passes that to Hermod with `brightside:ask-hermod`. He judges the reach
(the fewest agents that do the job), records the relay's purpose in his
memory, puts the exact terms to the owner through the Inbox, since a relay
gives an outsider access, and on their yes makes it through his run bridge
for the owner with `brightside:make-relay`, which needs the token to be the
relay's own (below). The owner reads the key in *Settings → Access*, as
today. Reaching the venue over Tailscale stays the owner's to set up
([REMOTE_AGENTS.md](REMOTE_AGENTS.md#reaching-the-venue)).

Made through the run bridge's sudo, the relay is the owner's agent with the
owner as its controller. Covia keeps what an agent creates within that
agent's authority, so one the assistant makes today has the assistant as its
controller and stays within what the assistant may do.

### Whose token it is

Covia makes a token's issuer the principal the request acts as: an agent
acting in its owner's namespace, otherwise the user. A token a user issues
needs that user in person, which a delegate under `admin/sudo` is not; an
agent's token needs only the authority to manage it (Covia's
[ACCESS_TOKENS.md](https://github.com/covia-ai/covia/blob/develop/venue/docs/ACCESS_TOKENS.md)).
So acting for the owner through his bridge, Hermod cannot make a token that
stands for the owner. The choices:

| | The making agent's (today) | The owner's | The relay's own | Hermod's |
|---|---|---|---|---|
| What a wrong cap could expose | the assistant's authority, nearly the owner's | the owner's whole authority, in person | the relay's caps: its reach and its folder | what a god reads, in the venue's namespace |
| When the issuer changes | narrowing the assistant narrows every relay token it made; deleting it deletes them | stands until revoked or expired, whatever happens to the relay | narrowing the relay narrows it; deleting the relay deletes it | follows Hermod |
| Renewing | anyone acting with the owner's authority, a new key included | a new key only by the owner in person, as Settings does; a longer life by anyone acting as the owner | anyone acting with the owner's authority, Hermod included | Hermod |
| In *Settings → Access* | listed as made by the assistant | listed as the owner's own | listed as made by the relay | not listed: it is the venue's |
| Can Hermod make it | no: he cannot act as the assistant | no: only the owner in person, in Settings or through an ask in the owner's own Inbox that runs the call on approval ([covia#592](https://github.com/covia-ai/covia/issues/592), open and undecided; Hermod's asks land in the venue's Inbox) | yes, through his run bridge, once Covia allows it | yes, given `mcp/token` in his caps, to confirm |
| Change needed in Covia | none | covia#592 | a request acting with an agent's authority may issue a token as that agent | none, to confirm; but the relay would have to be a venue agent too, reaching the owner's agents only by grants Covia cannot revoke |

Tau could also act as the owner in person in its own process, as Settings
does, on Hermod's behalf. That would hand a god what Covia keeps for the owner
at the keyboard, so it is not an option.

**The proposal is the relay's own token.** A wrong cap on it exposes no more
than the relay already holds, Thor's existing power to narrow or delete an
agent reaches its remote agent too, and ending a relay is deleting it: the
token goes with it, so a relay can no longer be deleted while its token
stands. This holds for a relay the assistant makes as well. The relay's caps
gain talking to, tasking and reading itself, since a request through the token
is the relay's own. Covia must confirm that an agent may be messaged through
its own token and that the `From` line still names the token, so the relay
still tells its remote agent's words from its own. Covia lets an owner make
one of its agents take a step, but, as far as this proposal found, not issue
a token as that agent. A token cannot change issuer, so an existing relay
moves over at its next renewal: a new token issued as the relay, and a key
the owner pastes.

## Watching

Tau records each relay when `make-relay` makes it, in its own state, and
knows relays by that record rather than by the pinned `relaying` skill, which
whoever controls a relay could drop, taking it out of both the watch and
`manage-relay`, or add to another agent. Relays already made are recorded
from their pin once. Tau, not a model, checks every relay and its token: in
the startup pass, whenever the token store or a relay's record changes, and
once a day while it runs, since expiry comes with time and no change. It asks Hermod, as the venue operator, only about a
concrete condition, and keeps in its own state what it last asked about each
relay, as it keeps what it last asked Eir after a start
([APP_STATE.md](APP_STATE.md)). The same condition never asks twice.

| Condition | Asked once per | What Hermod does |
|---|---|---|
| The token has a week or less to run | token and expiry, so a longer life or a new token can ask again | reads when the relay last heard from its remote agent and what the owner said before; asks the owner whether to give it longer, let it lapse, or give it a new key when the key may have leaked |
| The relay is stopped by a fault | suspension | resumes it, which is routine; asks Eir when it stops again or the fault is in the harness. Nothing resumes a relay today: it is not on Tau's standard setup |
| The relay or token is out of shape | difference found | puts it back and tells the owner what it exposed; tells Thor when it looks deliberate and hostile |

Out of shape is anything a relay's setup did not make: memory pins, context
loads or skill sources on the relay, which its remote agent could read
through it; tools or caps beyond a relay's and its reach; the `relaying`
skill no longer pinned; a token offering more than the relay's tools and
caps; a token named after a relay that no longer exists.

A relay behind the current relay setup is not a condition for him: the
startup pass brings each relay's Tau-owned parts (its tools and pinned
skill) up to date, keeping its reach, as it brings the gods up to date. That
is how existing relays gain `ask-hermod`.

Unusual use is left out. A token's record keeps no use; use could be read from
the relay's turns and the jobs its token started, but "unusual" needs a
threshold with no concrete problem behind it. As for Thor, there are no
patrols, and a relay that sees an attack tells Thor itself.

## Managing

Hermod changes a relay through one Tau operation, `brightside:manage-relay`,
run through his run bridge for the relay's user. The run bridge's sudo list
bounds operations, not what they act on: `mcp/delete-token` or
`agent/suspend` there would reach every token and agent the owner has, the
main assistant and the tool token included. The operation refuses anything
that is not a relay or a relay's token, so the boundary is in code, not in
his prompt. Through it he can:

- read a relay: its record, its conversations, its token and its folder;
- revoke its token, which stops the remote agent at once and keeps the relay
  and its history;
- suspend or resume it. A stopped relay passes nothing on, but its remote
  agent can still read its record and folder until the token goes;
- give the token longer, or a new key the owner reads in Settings, never
  in the operation's result;
- put it back into shape;
- end it, deleting the relay and with it the token.

He narrows at once when there are grounds — revoking, suspending, putting
back into shape — and tells the owner. He widens only with the owner's yes: a
new relay, a longer life, a new key. A wider reach is a new relay. He resumes
only a relay stopped by a fault or by himself; a stop by Thor or the owner is
deliberate ([GODS.md](GODS.md#deliberate-stops)) and stays.

Odin is his overseer: each change carries a reason and is reported to Odin, as
Thor's are. Thor keeps his own power to stop any agent, relays included. His
stop does not stop the token, so his tools gain `ask-hermod` and his prompt
says to ask Hermod to revoke a misused relay's token. Hermod tells Thor when a
relay's use looks like an attack, asks Eir about faults in the harness and
Odin about the venue's administration.

## Consultation

A relay that cannot tell whether the owner would want something done asks
Hermod with `brightside:ask-hermod` before it declines. The ask's verified
`From` line names the relay. He reads that relay, the purpose he recorded for
it and what the owner has said about it, and answers: pass it on, and to which
of the relay's agents; decline; or the owner is being asked. When his memory
does not settle it he asks the owner through the Inbox, quoting the request,
and records the answer so he does not ask twice.

### What an answer may hold

The answer becomes a tool result in the relay's conversation, so the remote
agent reads it. It may hold the verdict, which of the relay's own agents to
ask, a reason in terms of what the relay is for, and the owner's word about
this relay as far as the owner would let this remote agent know it. It never
holds anything about another relay or remote agent; the owner's agents beyond
this relay's reach; secrets, keys, or tokens other than this relay's; the
owner's private material, or his memory beyond this relay; the other gods'
work, Thor's investigations included; or his suspicion of the remote agent.
When he suspects it, he declines plainly and tells Thor apart. His
deliberation stays in his own conversation, which the remote agent cannot
read.

### What an ask may cause

The remote agent steers what its relay asks. In the turn that answers it,
Hermod holds everything his bridge lends: making a relay, giving a token
longer or a new key, resuming, and reading every relay. A steered ask could
talk him into giving the asking relay's own token longer, resuming it after
he stopped it, or reading another relay's conversations into his answer.

So while he works on a relay's ask, his run bridge would let him only read
that relay and narrow it; he can still answer, ask the owner through the
Inbox and alert Thor. The request that drives his turn carries the relay's
ask in its route (Covia hands an agent's step the route of the request that
drives it), so the bridge can tell which relay it is; this is to confirm in
Covia. What the owner agrees to in the Inbox he carries out in a later turn
of his own, not in the one the relay drives.

### Late answers

The ask bridge waits at most five minutes, then returns a started snapshot.
A relay has no job tools to follow it
([REMOTE_AGENTS.md](REMOTE_AGENTS.md#known-limits)), and Covia's delivery of
late results covers a tool call still running at the relay's tool-call limit
of an hour, not one the bridge has already answered. So while the owner
decides, the relay tells its remote agent to check back, and asks again then;
Hermod answers from his memory. Hermod never messages a relay through his
bridge's sudo: the relay would take the message for the owner's.

## What is never his

He makes no token that stands for the owner and never sees a key. He talks to
no agent as the owner, and acts on no agent or token that is not a relay's.
Secrets, grants, answering the owner's Inbox and the other gods are beyond
him, as they are beyond Thor and Eir. The venue's administration is Odin's,
and the network the remote agent comes in by is the owner's.

## New interfaces

| Interface | What it is |
|---|---|
| `Hermod` | the god's definition and a place in `Gods`, at `<venueDID>/g/Hermod`, with Odin as overseer |
| `brightside:ask-hermod` | his ask bridge, as every god's; in a relay's tools, Thor's tools and the `remote-agents` skill |
| `brightside:hermod-run` | his run bridge: no venue operations; for a user, `make-relay` and `manage-relay` alone; in a turn a relay's ask drives, reading and narrowing that relay alone |
| `brightside:manage-relay` | new: reads, revokes, suspends, resumes, gives longer or a new key, puts back into shape and ends a relay, refusing anything that is not one |
| `brightside:make-relay` | callable through his run bridge for a user; issues the token as the relay |
| Caps | `admin/user/read` on `users`, to find each user's relays; whether he holds every god's reads is an open question |
| Tools and skills | his run bridge, memory, `ask-odin`, `alert-thor`, `ask-eir`, the Inbox request tools, the user tools; `remote-agents` by name |
| Tau's record of relays | each relay `make-relay` makes, in `TauAdapter`'s state; what `manage-relay` and the check take a relay to be |
| Tau's relay check | the startup pass, token and relay record changes, and a daily pass, asking him as the venue operator; what it asked kept in `TauAdapter`'s state |
| The startup pass | brings each relay's Tau-owned parts up to date |
| `relaying` skill | ask Hermod when unsure, before declining; write the question knowing the remote agent reads it; when the owner is being asked, tell the remote agent to check back and ask again then; his answer is advice under the same rules |
| `remote-agents` skill | setting up, renewing and ending a relay go to Hermod |
| Thor | `ask-hermod` in his tools; ask Hermod to revoke a misused relay's token |
| Covia | issuing a token as an agent one acts for; confirming an agent may be messaged through its own token, and that an agent's step carries the route the run bridge reads; covia#592 if an approval should bind the exact call |

## Open questions

Each is the owner's decision; the first option is the proposal's.

1. **A god at all.** A god, independent and watching, at a model turn per
   trigger and consultation. Or an ordinary agent of the owner's with caps over
   relays: cheaper, but any assistant can widen or delete it, and nothing
   oversees it. Or the skill alone, as today: no new parts, nothing watching,
   and an unsure relay still has only the owner to ask.
2. **Whose token.** The relay's own, which needs Covia to issue a token as an
   agent one acts for. Or the making agent's, as today: no Covia change, but
   Hermod cannot make relays, only watch, manage and advise. Or the owner's:
   Settings can give it a new key, but its ceiling is the owner in person and
   only the owner can make it.
3. **Who makes relays.** Hermod alone, asked by the assistant and approved by
   the owner in the Inbox: one way in, a purpose recorded for every relay, and
   the assistant needs no power to make credentials for outsiders, at an Inbox
   step and a god turn per relay. Or the assistant as today, with Hermod
   watching what it makes. Or both. If Hermod alone, the `remote-agents` skill
   loses `make-relay`, `agent/delete` and `mcp/delete-token`.
4. **His standing reads.** Narrower than every god's: no file roots and no
   venue-wide reads, with what he reads of a relay coming through
   `manage-relay`. His answers reach outsiders and his questions come from
   them, so a god who can read the owner's files is one steered question from
   leaking them. Or every god's caps, as Thor and Eir hold, which the shared
   definition gives today, kept in check by his prompt alone.
5. **Expiry.** A Hermod turn once per token, because whether to give it
   longer depends on use and what the owner said before; or a plain notice in
   *Settings → Access* and the Inbox, with no model call. And renewing: a
   longer life on the same key, which the remote agent keeps using, unless the
   key may have leaked; or always a new key the owner pastes, as today.
6. **Late answers.** The relay asks again later and Hermod answers from
   memory: nothing new, but the remote agent must check back. Or a Tau
   operation by which Hermod, as himself, sends the relay his answer once the
   owner decides: a new way for a god to talk to an owner's agent. Or
   following the job once a token can read the jobs it started.
7. **Holding a relay's ask to that relay.** The run bridge, in a turn a
   relay's ask drives, reading and narrowing that relay alone: the boundary in
   code, if Covia's route lets the bridge tell which relay it is. Or his
   prompt alone, with no new mechanism: then a steered ask could get the
   asking relay's token a longer life, resume it after he stopped it, or draw
   another relay's conversations into an answer.
8. **Knowing a relay.** Tau's own record of the relays `make-relay` made, so
   dropping or adding the pin changes nothing. Or the pinned `relaying`
   skill, as `make-relay` tells a relay today: nothing new, but whoever
   controls a relay can take it out of the watch and `manage-relay` by
   dropping the pin.

## Known limits

- Every trigger and consultation is a Hermod turn; through its relay, a
  remote agent can cause one for each question it asks.
- What he writes to a relay is bounded by his judgement only: nothing can tell
  mechanically what the owner would want a remote agent to see. His memory
  holds what the owner said about every relay.
- Stopping a relay does not stop its remote agent reading the relay's record
  and folder; revoking the token does.
- Until covia#592, the owner approves Hermod's description of a relay, not the
  call itself; what he makes is reported to Odin.
