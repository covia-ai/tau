# Hermod, the messenger

Hermod keeps the connections between remote agents and the owner's agents. A
relay asks him when it is unsure, he hears when a relay's token nears its end,
and he can stop, cut off and look after relays. He is one of the gods; what
they share — the bridges, asking the owner, answering to Odin — is in
[GODS.md](GODS.md), and relays themselves are in
[REMOTE_AGENTS.md](REMOTE_AGENTS.md). This is what is his alone. Code:
`Hermod`, and `Relays` for the relay operations.

- **A relay that is unsure asks him** before it declines. He answers from
  what the relay is for and what the owner has said before, or asks the owner
  through the Inbox.
- **What he answers a relay, its remote agent reads**, so an answer keeps to
  that relay and to what the owner would let that remote agent see.
- **He acts on relays alone.** His bridge lends a user's namespace only for
  `brightside:list-relays` and `brightside:manage-relay`, which refuse
  anything that is not a relay.
- **He narrows at once and widens only with the owner's yes.** He revokes a
  token or stops a relay when he has grounds, and gives a token longer or ends
  a relay when the owner agrees. Each change is reported to Odin.
- **He makes no relay and no token.** The owner's assistant makes them.

## Why Hermod

A relay carries an outsider's words. The owner's assistant, which made it,
holds nearly all the owner's authority, so a relay that asked it for advice
would put those words where relays exist to keep them out. An ordinary agent
of the owner's could do the job, but any assistant could widen or delete it,
and nothing would oversee it. A god is beyond the assistants' reach, answers
to Odin, and reaches every relay whichever agent made it. What he holds beyond
every god's caps is small: seeing the venue's users, and their relays through
his bridge.

## What reaches him

- **A relay that is unsure** whether the owner would want something done.
  `brightside:ask-hermod` is among every relay's tools, and the `relaying`
  skill says when to use it.
- **Tau, when a relay's token nears its end.** Making a token or giving it
  longer schedules, as whoever did it, a reminder a week before the token
  ends, or a quarter of a shorter life before. When it fires,
  `manage-relay` tells Hermod only if the token still ends then, so one given
  longer or made anew since stays quiet.
- **The owner's assistants**, through the `remote-agents` skill, when the
  owner wants relays looked after or one looks wrong; **Thor**, to revoke the
  token of a relay that is misused, since stopping a relay does not stop its
  remote agent reading it; and the owner.

## Answering a relay

He answers from the relay's instructions and reach, the purpose and decisions
he has recorded about it, and what the owner would plainly want: pass it on,
and to which of that relay's agents; decline; or the owner's word is needed.
When he cannot tell, he asks the owner through the Inbox and records the
answer, so the next ask is answered at once.

The answer becomes a tool result in the relay's conversation, so the remote
agent reads it. It holds the verdict, which of the relay's own agents to ask,
a reason in terms of what the relay is for, and the owner's word about this
relay as far as the owner would let this remote agent know it. It never holds
anything about another relay or remote agent, the owner's agents beyond the
relay's reach, secrets, keys or tokens, the owner's private material, his
memory beyond this relay, the other gods' work, or that he suspects the remote
agent: then he declines plainly and tells Thor. A relay's ask may lead him to
answer, ask the owner, tell Thor or narrow that relay; never to widen
anything, and never to act on another relay.

The ask bridge waits at most five minutes, and a relay has no job tools to
follow a slower answer. So while the owner decides, the relay tells its
remote agent to check back, and asks again then.

## What he can change

`brightside:list-relays` shows a user's relays: each one's instructions,
reach, whether it is stopped and why, and its token and when it ends.
`brightside:manage-relay` makes one change to one relay:

- **revoke** its token, which cuts the remote agent off at once and keeps the
  relay and its conversations;
- **suspend** it, which stops it passing anything on;
- **resume** it, only when a fault stopped it: a stop by Thor, the owner or
  himself stays ([GODS.md](GODS.md#deliberate-stops));
- **extend** its token on the same key, so the remote agent needs nothing
  new;
- **refresh** its tools to what relays are given now, keeping its reach;
- **end** it: revoke its token, then delete the relay and its conversations.

Both operations act entirely as their caller and lend nothing, so the owner's
assistant uses them too; Hermod reaches them through his bridge, naming the
user. His prompt has him revoke or suspend at once when he has grounds and tell
the owner, refresh as routine, and extend or end only with the owner's yes.

## What is never his

He makes no relay, no token and no new key: those are the owner's, through
their assistant. His bridge reaches no agent or token of a user's that is not
a relay's. Secrets, grants, answering the owner's Inbox and the other gods
are beyond him. The venue's administration is Odin's, and the network a
remote agent comes in by is the owner's.

## Known limits

- Every ask and reminder is a Hermod turn; through its relay, a remote agent
  can cause one for each question it asks.
- What he writes to a relay is bounded by his judgement only, and his memory
  holds what the owner said about every relay.
- That a relay's ask leads only to answering about that relay is his prompt,
  not his bridge. A steered ask could talk him into giving the asking relay's
  token longer, or revoking, stopping or ending another relay, conversations
  and all. Holding it in the bridge needs the bridge to see which relay's ask
  drives his turn.
- He holds every god's reads, the file roots among them, though what he
  answers a relay reaches an outsider.
- A relay is known by its pinned `relaying` skill, so whoever controls one
  can take it out of the relay operations by removing the pin.
- Nothing tells him when a relay is stopped by a fault; he sees it when he
  looks.
- A relay's token is its maker's, the assistant's. One issued by the relay
  itself would reach no more than the relay and end with it, but Covia lets a
  request issue a token only as whoever it acts as.
