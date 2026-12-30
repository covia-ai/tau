# Permissions for privileged operations

Tau's own operations let an agent do on the owner's behalf what the owner does
on screen. A few of those are privileged: they hand out or cut off access to
the owner's Home, answer for the owner, or change these rules. Each needs two
things: a grant to the agent, and the owner's setting for it. This is how both
are checked, and what holds to begin with. Code: `Privilege`, `Privileges`,
`Approvals`, `Hands`; every phrase the owner reads is in `PrivilegeWords`.

- **One rule for all of them.** Every privileged operation offers the same
  choices, and none has a rule of its own. Answering approval requests and
  changing these settings are two more operations with a setting each.
- **The stricter of the two wins.** A setting never gives an agent something it
  has not been granted, and a grant never gets past a setting.
- **Everything the owner's authority reaches, it reaches here**, unless the
  owner has kept it to Tau's own window. An access token with full access
  (*Unrestricted*) needs no grant and is asked nothing past the first two
  choices.
- **An approval is for one exact call.** The same call again, with the same
  input, goes ahead once; a different one asks for itself.
- **A refusal says what would help**: that the grant is missing and who has it,
  or that the owner has kept it to themselves and where to change that.

## The settings

*Settings → Access* has one choice for each privilege, for all the owner's
agents at once, and says who has been granted it. `v/ops/tau/permissions` tells
an agent the same, and whether it may itself. Each choice lets everyone the one
before it does, and more:

| Stored as | On screen | An agent or limited token granted it | A god granted it | Full access: a token or login |
|---|---|---|---|---|
| `owner` | Only me, in Tau | refused | refused | refused |
| `owner-approves` | Others can ask, I approve in Tau | asks | asks | asks |
| `gods` | *The gods granted it, by name*, without asking me | asks | goes ahead | goes ahead |
| `agents` | Any agent I've allowed, without asking me | goes ahead | goes ahead | goes ahead |

The stored names never change with the wording. Three things hold whatever the
choice:

- An agent's grant marked to ask still asks.
- A call that would hand on more than its caller may do itself unasked asks,
  such as an agent making a token with wider access than its own. A god acts in
  the owner's account with authority lent for each call, so what counts as its
  own to give is only reading the workspace: unasked, Odin makes a read-only
  token, and one that writes, posts or gives an agent work asks. Only the
  owner's own full access is held to nothing here.
- "In Tau" is Tau's own window on this computer. A call counts as the owner's
  there only when its route is a direct start in this process and nothing else;
  a login or a token names the door it came through.

When the owner lets others go ahead without them, Settings first says what that
opens up and asks them to confirm.

A god's call waits for the owner's answer; an assistant's gives up soon, so the
chat goes on, and Tau tells it there when the answer comes. The owner has 7
days, or as long as the call says: every privileged operation that can ask
takes an optional `approvalTimeout` in seconds, from a minute to 30 days, so an
agent can ask for less when the call is only worth making for a while. A card
nobody answers in time closes, the call is refused saying so, and the same call
made later asks again.

These are Tau's rules, for Tau's operations: Covia checks grants and runs the
operation, and knows nothing of the settings. They live in Tau's own state, each
kept under the ability it governs, where an agent can read but not write them
([APP_STATE.md](APP_STATE.md)).

## The privileges

| On screen | Ability, on `x/tau/…` | Covers | Starts as | Granted to |
|---|---|---|---|---|
| Create access tokens | `tau/token/create` | `create-token`, `update-token` | `owner-approves` | Odin |
| Revoke access tokens | `tau/token/revoke` | `revoke-token`, and `manage-envoy` to revoke an envoy's token | `gods` | Thor, Hermod |
| Make and change envoys | `tau/envoy/manage` | `make-envoy`, and `manage-envoy` to revoke or extend a token or end an envoy | `owner-approves` | Hermod, and assistants on the standard set |
| Answer approval requests | `tau/approval/answer` | `answer-approval` | `owner` | Odin, Thor |
| Change these permissions | `tau/permission/manage` | `set-permission` | `owner` | Odin |

An envoy's token can be revoked by either of the two that cover it, whichever
lets the caller go further. Answering approval requests has no `owner-approves`:
approving an approval is the approval itself.

A grant is a Covia capability like any other, so it narrows, can carry a gate
that asks whatever the setting, and is checked by Covia. An Unrestricted agent
holds them all, and the settings still apply to it.

## Access tokens

Odin makes and renews tokens for the owner's other agents; the assistant asks
him. A token made this way is the owner's, like one made in Settings, for 1 to
90 days. Its key is never in the answer: it is in *Settings → Access*
behind the passphrase and, when asked for, in a new stored secret that other
operations can use by name. For `collaborate`, supply `room` with the full ID
of one existing room belonging to that account. The approval covers that
room alone. Changing rooms requires a new approval when approval is enabled.

Thor revokes them; the assistant and Odin ask him. Revoking only ever cuts
access, so it starts without a card, and he says why: a credible threat, or
that the owner asked. Tau itself then leaves a notice in the owner's Inbox,
with the token, who revoked it, the reason they gave, what stops working and
what to do next ([INBOX.md](INBOX.md#where-notices-come-from)). A revoke the owner made
or approved needs none.

Creating and revoking are separate, and to begin with no god does both.

## Answering approval requests

Covia lets nobody but the owner answer a request in their Inbox: no agent can be
granted that. Tau works with it: when the owner's setting lets others answer,
`v/ops/tau/answer-approval` checks who is asking, and Tau then gives the answer
as the owner's window would. Who answered, and their reason, stay on the
request for the owner to read.

**What can be answered.** One yes or no, for this once. A request that asks for
words, a choice, a token to sign or a grant, or offers more than one thing, is
left to the owner, and *Always allow* is never ticked for them. So is any card
raised because the owner approves that kind of call in Tau.

**What counts.** Covia records what was answered, not who by or where. So Tau
notes each answer it passes on itself, and a yes to one of Tau's own cards
counts only if it was given in Tau's window, or by someone the setting lets
answer. A yes from outside Tau, by a login or a full-access token, counts only
when the setting is past the owner alone, and never on a card the owner
approves in Tau. One that doesn't count changes nothing: the call is refused
saying so, and made again it asks again. A no always counts.

**Nobody approves their own request.** Tau works out who had a hand in the
request and in the answer: the agent or god that made the call, whoever wrote
in the chat it came from, and any access token used. A yes is refused when
anyone is on both sides, so an agent can't approve what it asked for, have
another agent ask for it, or have another agent approve it. A no only stops
what was asked, so needs no such check.

Covia's record goes one step back: it says who wrote to an agent, not who had
asked them to. So everyone is known only when each message came from the owner,
in Tau or through a login or a token of theirs. Where one came from another
agent, a schedule or a message channel, Tau can't rule the overlap out and
leaves the request to the owner. In practice an agent or god can say yes only
when the owner asked it to directly, about a request from an agent the owner
was talking to directly. When a god acts in someone's namespace, its bridge
carries who had a hand in the call, since the venue's own record of that step
doesn't.

## Adding a privileged operation

Give it a `Privilege`: a new one, or one it belongs under, and its phrases in
`PrivilegeWords`, among them what letting others do it opens up. The operation
calls `Privileges.begin` first, checks its input, then `approve` with what it is
about to do in words the owner can judge, and acts with the owner's authority
only after that. List it in `TauAdapter.PRIVILEGED`, so a god's bridge leaves
the asking to it. The new choice appears in Settings by itself.

The recovery phrase and the passphrase have no operation, so there is nothing to
set. One that ever reaches them starts as `owner`.

## Known limits

- These settings rule Tau's operations. Covia's own over the same things
  (`v/ops/token/…`, `v/ops/hitl/…`) go by Covia's grants alone, without these
  settings, notices or cards, and whoever has the owner's full access has those
  too. No agent on the standard set, and no god, can make or revoke a token with
  them ([IDENTITY.md](IDENTITY.md#what-an-agent-may-do)).
- What counts as a yes is settled for the cards Tau raises. A question an agent
  puts in the Inbox itself is answered as Covia has it.
- Swaying an agent by what it reads, a file or a post in a room, is not
  recorded as having a hand in what it does.
- The reason in a notice is the agent's own account. Tau can say which token was
  revoked and by whom, not whether the threat was real.
- Whoever may change these permissions may let themselves do all the rest, which
  is why that starts with the owner alone.
