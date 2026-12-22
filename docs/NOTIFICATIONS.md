# Notifications

This proposal covers whatever Tau brings to its owner unprompted: news that
something happened, and questions that something is waiting on. How the Inbox
works today is in [INBOX.md](INBOX.md); what is missing is under
[Where it stands](#where-it-stands).

- **One Inbox, two kinds.** A *notice* tells the owner something, and nothing
  waits for them. A *request* holds something up until the owner answers or
  its time runs out.
- **The difference is whether anything waits, not how much it matters.** A
  security notice can be more urgent than a request and still need no answer.
- **Telling, seeing and answering are separate.** Missing a desktop alert loses
  nothing, and seeing a request never answers it.
- **Only requests count as waiting.** They stay above the notices, however many
  notices arrive.
- **Silence is never a yes.** Every request says what happens if nobody
  answers, and ends exactly once.
- **Covia keeps the record; Tau does the telling.** How loudly depends on what
  happened, never on what an agent claims.

## Ask first, or act and tell

A question asked of the owner by an agent is Covia's human in the loop
(HITL): a job waits until the answer comes. That is right when the answer
decides something, and wrong as a way to pass on news. The test is what would
stop if the owner never looked. If nothing would, it is a notice.

Not every request needs its answer. Some hold work until one comes; for others
the agent carries on without it when the time runs out. Both are requests,
because something awaits the owner, and the card says which it is.

| | A request, before | A notice, after |
|---|---|---|
| **Fits an act that** | widens access, destroys what can't be restored, spends, or speaks to someone else | only narrows or protects, where waiting would let harm go on |
| **Example** | Odin giving an agent more permissions | Thor revoking an access token because of a credible threat |
| **The owner then** | approves or declines | reads it, and follows up with an action of their own if they disagree |

Where the owner's settings let an agent do something privileged without
asking, the notice takes the request's place. Either way the owner hears of
it.

A question never stands in for a notice. *Got it* as the only answer keeps
a job waiting for nothing, and "Shall I undo it?" makes a finished act look
unfinished.

## What an item carries

Both kinds say:

- **who** raised it, as the venue recorded it, never as the text claims;
- **what** happened or is asked, in plain words, with the exact operation and
  path folded under *Details*;
- **why**, with an agent's reason quoted as its own words, apart from the facts;
- **where** to go: the chat, agent, token or job it is about, by its
  [address](NAVIGATION.md);
- **when**, and whether the owner has seen it.

An item goes to the inbox of the user it concerns, or to the venue's when it
concerns the venue as a whole.

A request adds its questions, what is waiting on them, when it expires and
one line on what happens without an answer: "Nothing is deleted", or "Tau
carries on without the page".

**One matter is one item.** The same news again updates its notice, with a
count. The same question again joins the open request. What came of an answer
shows on the request's own card, so an approval that then fails marks that
card as unseen and doesn't raise a second item.

## How a notice ends

| It ends when | Used for |
|---|---|
| the owner has seen it | ordinary news; showing it in the Inbox is enough |
| the owner presses *Seen* on it | a security action; it stays pinned until then |
| the problem it describes is fixed | a connection that needs signing in to again, or scheduled work the plan has stopped; it clears itself, seen or not |

## How a request ends

| End | When | What was waiting is told | The owner sees |
|---|---|---|---|
| **Answered** | the owner approves, declines or replies | the answer | the answer, then what came of it |
| **Rejected** | the owner turns the question itself down | that it was turned down, and why if they said | their reason |
| **Expired** | its time runs out | that no answer came | the card marked unseen, saying what didn't happen |
| **Withdrawn** | it isn't needed any more | why | the reason, with no alert |

A request can go stale while it is open:

- **What it is about has changed.** An approval covers what the card showed.
  If the file, agent or key is different by the time the approval is used,
  nothing runs and the owner is asked again with the new facts. If the agent
  has lost the right to make the change, nothing runs at all.
- **Whoever asked has gone.** A request to do something carries the exact call.
  Approving it runs that call once, whether or not the agent is still waiting,
  so an approval given the next morning works for a scheduled task too. One
  approval covers the whole call, however many checks the call meets. A request
  that can't work that way is withdrawn when its asker goes, so no card is left
  with a button that does nothing.
- **It has settled itself.** Whatever raised it withdraws it with the reason.
- **It was answered elsewhere.** A card in the chat and a card in the Inbox are
  the same request, so answering one closes both, and only the first answer
  counts.

Every approval Tau raises expires: after seven days, or after 24 hours when it
widens access or opens a page. An agent may let its own question wait longer.

## Telling the owner

Tau chooses how to tell the owner from this table. An agent can't mark its own
item as urgent.

| What happened | Kind | Alert |
|---|---|---|
| A security action was taken for the owner, or Thor found a threat | notice, until *Seen* | at once, never held back for grouping |
| An approval or a question | request | on arrival, and once more shortly before it expires |
| Something is stopped until the owner fixes it | notice, until fixed | once, when it starts |
| An agent has news, such as a finished task | notice | once, grouped by agent |
| Something small was skipped, such as a page in a run with nobody there | notice | none; it waits in the Inbox |
| A room has new posts, or a chat finished in the background | none; the room or chat is the record | once, grouped |

How the alert appears depends on where the owner is:

- **Looking at the item:** no alert.
- **Elsewhere in Tau:** a short message inside the window.
- **In another app:** a desktop notification, which opens the item itself. The
  window flashes where the computer can't show one.
- **Tau is locked:** the notification says only that Tau has a question, some
  news or a security action to show, with nothing of what it is about.
- **Tau was closed, or the owner was away:** one summary on unlocking, such as
  "2 waiting for you, 1 expired, 3 notices".

Quiet hours are the computer's own do-not-disturb setting; Tau adds none. An
alert carries the title alone, since the operating system may keep it, and a
private agent's alert carries only the agent's name. Grouped alerts come at
most once a minute from each source.

An answer comes only from the owner in person. A phone or a chat app could tell
them too, but not take the answer.

## In the Inbox

From the top:

1. **Security notices** not yet acknowledged. Several raised close together
   are one card.
2. **Waiting on you:** open requests, the soonest to expire first.
3. **Notices,** newest first, with unseen ones marked.
4. **Earlier:** notices and requests that have ended.

The amber count on the Inbox and the mark on the tray icon are for open
requests alone, as is an agent's *Waiting on you*. Unseen notices show a plain
dot, and an unacknowledged security notice a red one.

## When Tau acts for the owner's security

Thor revokes an access token because of a credible threat. The owner finds:

> **Thor revoked the access token "Laptop"**
>
> Today at 14:02. Tools using this token can't reach Tau any more. To let one
> back in, make a new token.
>
> Thor's reason: "It was used from a tool you don't have connected."
>
> *Make a new token…* · *Ask Thor about this* · **Seen**

- **The operation raises it, not the agent.** The act and its notice are one
  step, so telling the owner never depends on an agent remembering to.
- **Facts and reasons are kept apart.** The operation states what was done. The
  reason is quoted as plain text, because it may repeat an attacker's words.
- **It says when the owner asked for it,** so their own request doesn't read
  as an alarm.
- **Following up is a new action of the owner's,** with its usual checks, and
  the notice says plainly what can't be undone.
- **It can't be imitated or hidden.** Only Tau's own operations raise a
  security notice, among them one that is Thor's alone, for a threat he hasn't
  acted on. Any other agent's notice carries its name and is an ordinary one.
  No agent can mark an item as seen, change it or delete it.

## Keeping it useful

- **Limits.** Each agent may have only so many open requests and unseen notices.
  One more is refused with the reason, so the agent can combine or withdraw
  some. A security notice is never refused.
- **Retention.** An ordinary notice goes 30 days after it was seen. Ended
  requests and security notices stay until the owner deletes them, as the
  record of what was decided and done.
- **Fewer questions.** A question the owner always answers the same way belongs
  in a setting or an *Always allow*, not in the Inbox.

## What belongs where

Tau is a view onto a Covia venue, and other clients show the same inbox. A
notice seen, or a request withdrawn, in one must read the same in all of
them, so the record and its rules belong in Covia.

| Covia | Tau |
|---|---|
| A notice beside the request in the same inbox, raised without holding a job, and a seen mark on both ([covia#793](https://github.com/covia-ai/covia/issues/793)) | Which kind each of Tau's own events is, and how loudly it is told |
| Withdrawing one's own item, with the reason shown ([covia#702](https://github.com/covia-ai/covia/issues/702)) | Desktop alerts, the lock, the summary on unlocking |
| Running the exact call once on approval ([covia#592](https://github.com/covia-ai/covia/issues/592)), after checking that its target is unchanged | The Inbox's order, badges, wording and links |
| Which operation raised an item, so a client can tell the venue's own from an agent's | Raising a security notice from each operation that takes such an action |
| Limits for each asker, a default expiry, and retention | The values Tau sets for them |

COG-16, Covia's specification for HITL, would gain the notice, the seen mark
and withdrawal. It leaves alerts to the client, which suits this split.

## Where it stands

The Inbox, its cards, the answers and their return to the agent work today
([INBOX.md](INBOX.md)). Everything in it is a request, so:

- News goes out as questions: the web gateway's and the plan's *Got it* notes,
  Thor's warnings, and *Sign in again*. Each counts as waiting for the owner.
- An approval of a change has no expiry, and one given after the call has
  stopped waiting takes effect only if the agent makes the call again.
- Every new request is announced as "needs your decision". One that arrives
  while Tau is locked is never announced, and the notification opens the
  window, not the item.

The order of work:

1. **Covia:** the notice, the seen mark, and withdrawing with a reason.
2. **Tau:** the Inbox's sections and counts, the alerts, and today's notes,
   warnings and sign-in cards moved over to notices.
3. **Both:** approvals that carry their exact call, first for changes, then for
   web pages.

A feature that must tell the owner something before then uses today's *Got it*
note, and moves over with the others.

## Open questions

- Is seven days the right wait for an unanswered approval?
- Should news from agents alert on the desktop, or only wait in the Inbox?
- Which alerts can the owner switch off? The proposal is all of them, security
  included, since every item still waits in the Inbox.
