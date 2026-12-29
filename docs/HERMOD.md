# Hermod, the messenger

Hermod keeps the connections between remote agents and the owner's agents. An
envoy asks him when it is unsure, he hears when an envoy's token nears its
end, and he can stop, cut off and look after envoys. He is one of the gods;
what they share (the bridges, asking the owner, answering to Odin) is in
[GODS.md](GODS.md), and envoys themselves are in
[REMOTE_AGENTS.md](REMOTE_AGENTS.md). This is what is his alone. Code:
`Hermod`, and `Envoys` for the envoy operations.

- **An envoy that is unsure asks him** before it declines. He answers from
  what the envoy is for and what the owner has said before, or asks the owner
  through the Inbox.
- **What he answers an envoy, its remote agent reads**, so an answer keeps to
  that envoy and to what the owner would let that remote agent see.
- **He acts on envoys alone.** His bridge lends a user's namespace only for
  `v/ops/tau/list-envoys` and `v/ops/tau/manage-envoy`, which refuse
  anything Tau has not recorded as an envoy.
- **He narrows at once and widens only with the owner's yes.** He revokes a
  token or stops an envoy when he has grounds, and gives a token longer or
  ends an envoy as the owner's settings allow, which starts by asking them. Each change is reported to Odin.
- **He makes no envoy and no token.** The owner's assistant makes them.

## Why Hermod

An envoy carries an outsider's words. The owner's assistant, which made it,
holds nearly all the owner's authority, so an envoy that asked it for advice
would put those words where envoys exist to keep them out. An ordinary agent
of the owner's could do the job, but any assistant could widen or delete it,
and nothing would oversee it. A god is beyond the assistants' reach, answers
to Odin, and reaches every envoy whichever agent made it. What he holds beyond
every god's caps is small: seeing the venue's users, and looking after their
envoys and those envoys' tokens through his bridge.

## What reaches him

- **An envoy that is unsure** whether the owner would want something done.
  `v/ops/tau/ask-hermod` is among every envoy's tools, and the `envoy` skill
  says when to use it.
- **Tau, when an envoy's token nears its end.** Making a token or giving it
  longer schedules, as whoever did it, a reminder a week before the token
  ends, or a quarter of a shorter life before. When it fires,
  `manage-envoy` tells Hermod only if the token still ends then, so one given
  longer or made anew since stays quiet.
- **The owner's assistants**, through the `remote-agents` skill, when the
  owner wants envoys looked after or one looks wrong; **Thor**, when he has
  revoked the token of an envoy that was misused; and the owner.

## Answering an envoy

He answers from Tau's record of the envoy (the remote agent it is for and
the purpose the owner gave) its reach, the decisions he has recorded about
it, and what the owner would plainly want: pass it on, and to which of that
envoy's agents; decline; or the owner's word is needed. When he cannot tell,
he asks the owner through the Inbox and records the answer, so the next ask is
answered at once.

The answer becomes a tool result in the envoy's conversation, so the remote
agent reads it. It holds the verdict, which of the envoy's own agents to ask,
a reason in terms of what the envoy is for, and the owner's word about this
envoy as far as the owner would let this remote agent know it. It never holds
anything about another envoy or remote agent, the owner's agents beyond the
envoy's reach, secrets, keys or tokens, the owner's private material, his
memory beyond this envoy, the other gods' work, or that he suspects the remote
agent: then he declines plainly and tells Thor. An envoy's ask may lead him to
answer, ask the owner, tell Thor or narrow that envoy; never to widen
anything, and never to act on another envoy.

The ask bridge waits at most five minutes, and an envoy has no job tools to
follow a slower answer. So while the owner decides, the envoy tells its
remote agent to check back, and asks again then.

## What he can change

`v/ops/tau/list-envoys` shows a user's envoys: each one's record, reach,
whether it is stopped and why, and its token and when it ends.
`v/ops/tau/manage-envoy` makes one change to one envoy:

- **revoke** its token, which cuts the remote agent off at once and keeps the
  envoy and its conversations;
- **suspend** it, which stops it acting;
- **resume** it, only when a fault stopped it: a stop by Thor, the owner or
  himself stays ([GODS.md](GODS.md#deliberate-stops));
- **extend** its token on the same key, to 1 to 90 days from now (30 by
  default), so the remote agent needs nothing new;
- **refresh** its tools to what envoys are given now, keeping its reach;
- **end** it: revoke its token, then delete the envoy, its conversations and
  Tau's record of it.

The owner's assistant uses both too. Extending and ending go by the owner's
setting for envoys, which starts by asking them; revoking goes by that or by
their setting for revoking tokens, whichever lets the caller go further, so to
begin with Hermod revokes at once and Tau leaves the owner a notice. The rest
acts entirely as its caller and lends nothing
([PERMISSIONS.md](PERMISSIONS.md)). Hermod reaches them through his bridge,
naming the user. His prompt has him revoke or suspend at once when he has
grounds, giving the reason, refresh as routine, and leave asking about the other
two to the operation.

## What is never his

He makes no envoy, no token and no new key, and gives no envoy more reach:
those are the owner's, through their assistant. His bridge reaches no agent
or token of a user's that is not an envoy's. Secrets, grants, answering the
owner's Inbox and the other gods are beyond him. The venue's administration
is Odin's, and the network a remote agent comes in by is the owner's.

## Known limits

- Every ask and reminder is a Hermod turn; through its envoy, a remote agent
  can cause one for each question it asks.
- What he writes to an envoy is bounded by his judgement only, and his memory
  holds what the owner said about every envoy.
- That an envoy's ask leads only to answering about that envoy is his prompt,
  not his bridge. A steered ask could talk him into giving the asking envoy's
  token longer, or revoking, stopping or ending another envoy, conversations
  and all. Holding it in the bridge needs the bridge to see which envoy's ask
  drives his turn.
- He holds every god's reads, the file roots among them, though what he
  answers an envoy reaches an outsider.
- Nothing tells him when an envoy is stopped by a fault; he sees it when he
  looks.
- An envoy's token is the owner's, held to the envoy by its caps. Covia can also
  make one that acts as the envoy and ends with it (`issuer` on
  `token:create`), which Tau does not use yet.
