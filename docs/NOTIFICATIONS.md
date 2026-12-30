# Notifications

How Tau brings things to its owner unprompted: news that something happened,
and questions that something is waiting on. This is the reasoning, and the
target; what the Inbox shows and does today is in [INBOX.md](INBOX.md), and what
is still missing is under [Where it stands](#where-it-stands).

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
- **A request says something is waiting; a notification tells the owner.**
  Covia keeps both, and a request raises a notification like any other event.
- **Tau decides how loudly to tell,** by what happened, never by what an agent
  claims.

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

## How a request and a notification fit together

Covia keeps the two apart, each doing one job:

- **HITL holds the question.** The request, its answer, its time limit and the
  job waiting on it stay in the owner's HITL inbox, as today.
- **The `notify` adapter does the telling.** A notification is an event with its
  recipients, and each recipient reads it and archives it for themselves. A
  notice is a notification and nothing more.

HITL publishes a notification whenever a request opens or lapses, in the same
step as the change itself. Desktop alerts, unread marks and any later channel
then follow one feed, and none needs to know about HITL.

| When | The request | Its notification |
|---|---|---|
| It is asked | open, and something waits | published, so the owner is told |
| The owner sees it | still open | read |
| The owner clears the notification | still open, still under *Waiting on you* | archived |
| The owner answers | closed, and the asker is told | withdrawn |
| Its time runs out | closed, and the asker is told | a new one says what didn't happen |
| It is withdrawn | closed with the reason | withdrawn, with no alert |

So a notification can be read, cleared or missed without touching the
question. *Waiting on you* is read from the requests, never from the
notifications.

## What an item carries

Both kinds say:

- **who** raised it, as the venue recorded it, never as the text claims;
- **what** happened or is asked, in plain words, with the exact operation and
  path folded under *Details*;
- **why**, with an agent's reason quoted as its own words, apart from the facts;
- **where** to go: the chat, agent, token or job it is about, by its
  [address](NAVIGATION.md);
- **when**, and whether the owner has read it.

An item goes to the inbox of the user it concerns, or to the venue's when it
concerns the venue as a whole.

A request adds its questions, what is waiting on them, when it expires and
one line on what happens without an answer: "Nothing is deleted", or "Tau
carries on without the page".

**One matter is one item.** Newer news of the same matter takes the place of the
last notice and is unread again. The same question again joins the open request.
What came of an answer shows on the request's own card, so an approval that then
fails marks that card as unread and doesn't raise a second item.

## How a notice ends

| It ends when | Used for |
|---|---|
| the owner has read it | ordinary news; showing it in the Inbox is enough |
| the owner presses *Seen* on it | a security action; it stays pinned until then |
| the problem it describes is fixed | a connection that needs signing in to again; it clears itself, read or not |

## How a request ends

| End | When | What was waiting is told | The owner sees |
|---|---|---|---|
| **Answered** | the owner approves, declines or replies | the answer | the answer, then what came of it |
| **Rejected** | the owner turns the question itself down | that it was turned down, and why if they said | their reason |
| **Expired** | its time runs out | that no answer came | the card marked unread, saying what didn't happen |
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

## How long a request waits

Whoever asks sets the time limit, because only they know when the answer stops
being useful. A request that names none lapses after seven days. An agent is
told, where it learns to ask:

- **Set the limit to when a yes stops being useful or safe,** such as when a
  price runs out or a meeting starts.
- **Leave time to see it.** The owner may be asleep or away, so allow less than
  a day only when the answer is worthless after that.
- **Keep the seven days** when nothing makes the question urgent, and go longer
  only for a decision with a later date.
- **A short limit isn't a way to hurry the owner,** and doesn't make the alert
  any louder.
- **Say what happens without an answer,** and do that when the time runs out.
  Asking the same thing again at once isn't an option.

An approval that widens access is no exception: whoever asks can give it less
time when it matters. The seven days are Covia's default, which a venue can set
otherwise, and Tau's own requests start from the same.

The owner is reminded once before a request lapses, unless it was given less
than a day.

## Telling the owner

Tau chooses how to tell the owner from this table. An agent can't mark its own
item as urgent.

| What happened | Kind | Alert |
|---|---|---|
| A security action was taken for the owner, or Thor found a threat | notice, until *Seen* | at once, never held back for grouping |
| An approval or a question | request | on arrival, and once more before it lapses |
| Something is stopped until the owner fixes it | notice, until fixed | once, when it starts |
| An agent has news, such as a finished task | notice | once, grouped by agent |
| Something small was skipped, such as a page in a run with nobody there | notice | none; it waits in the Inbox |
| A room has new posts | none; the room is the record | once, grouped |
| A reply comes, or fails, in a chat the owner isn't looking at | none; the chat is the record | once for each message sent from Tau's window |

How the alert appears depends on where the owner is:

- **Looking at the item:** no alert.
- **Elsewhere in Tau:** a short message inside the window.
- **In another app:** a desktop notification, which opens the item itself. The
  window flashes where the computer can't show one.
- **Tau is locked:** the notification says only that Tau has a question, some
  news or a security action to show, with nothing of what it is about.
- **Tau was closed, or the owner was away:** one summary on unlocking, such as
  "2 waiting for you, 1 expired, 3 notices".

An alert of a reply opens its chat. In the window it names the agent and the
chat; on the desktop only the agent, since a chat's title may be the owner's own
words, and only for a failure or a reply that took 15 seconds or more. None
comes for a reply the owner stopped, for work a schedule or an outside tool
started, or for a message sent while the agent was still answering the one
before it.

The owner turns each kind of alert on or off in *Settings → General → Alerts*:
requests, things to fix, news, security notices, new posts in rooms, replies in
other chats, and the summary on unlocking. All are on to begin with. Off means no alert on the
desktop or in the window: for requests, neither on arrival nor before one
lapses, and the summary leaves out the kinds that are off. The item itself still waits in
the Inbox, its room or its chat, and still counts there. None of Tau's operations
changes these.

Quiet hours are the computer's own do-not-disturb setting; Tau adds none. An
alert carries the title alone, since the operating system may keep it, and a
private agent's alert carries only the agent's name. Grouped alerts come at
most once a minute from each source.

A phone or a chat app could tell the owner through the same feed. **Who may
answer is a setting of the owner's,** as for every privileged operation of
Tau's: only the owner in Tau's own window, or also whoever they choose. Covia
takes no answer from an agent, so one the owner lets answer does it through an
operation of Tau's that checks the setting, and the card says who answered.

## In the Inbox

From the top:

1. **Security notices** not yet acknowledged. One button marks them all as
   seen, so a burst of them takes one press.
2. **Waiting on you:** open requests, the soonest to expire first.
3. **Notices,** newest first, with unread ones marked.
4. **Earlier:** notices that have been read or cleared, and requests that have
   ended.

The amber count on the Inbox and the mark on the tray icon are for open
requests alone, as is an agent's *Waiting on you*. Unread notices show a plain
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

- **The operation raises it, not the agent.** Tau's operation leaves the notice
  as soon as it has acted, so telling the owner never depends on an agent
  remembering to.
- **Facts and reasons are kept apart.** The operation states what was done. The
  reason is quoted as plain text, because it may repeat an attacker's words.
- **It says when the owner asked for it,** so their own request doesn't read
  as an alarm.
- **Following up is a new action of the owner's,** with its usual checks, and
  the notice says plainly what can't be undone.
- **It can't be imitated or hidden.** Only Tau's own operations raise a
  security notice, among them one that is Thor's alone, for what he did with
  his other tools or a threat that needed nothing done. Any other agent's
  notice carries its name and is an ordinary one. No agent can change or delete
  another's, and marking the owner's as read takes a grant that no standard
  agent has.

## Keeping it useful

- **Limits.** Each agent may have only so many unread notices, 20 to start with,
  and in time only so many open requests. One more is refused with the reason,
  so the agent can combine or withdraw some. A security notice is never refused.
- **Retention.** An ordinary notice is archived 30 days after it was read. Ended
  requests and security notices stay, as the record of what was decided and
  done.
- **Fewer questions.** A question the owner always answers the same way belongs
  in a setting or an *Always allow*, not in the Inbox.

## What belongs where

Tau is a view onto a Covia venue, and other clients show the same requests and
notifications. One read, answered or withdrawn in any of them must show the
same in all, so the records are Covia's. Covia has no interface of its own, so
everything about showing them is Tau's, and so are the rules on who may do what,
which Tau's own operations check.

| Covia | Tau |
|---|---|
| Notifications: a sender the venue vouches for, a read mark and an archive for each recipient, and a history | One Inbox of the owner's notifications and requests, with its order, badges, wording and links |
| An agent notifying its owner, up to a limit, and replacing or withdrawing what it sent | The alerts, the lock and the summary on unlocking |
| A notification when a request opens or lapses | A security notice from each operation that takes such an action |
| Seven days for a request that names no limit | The guidance above for agents, and its own cards keeping to it |
| Withdrawing one's own request with a reason ([covia#702](https://github.com/covia-ai/covia/issues/702)) | Who may answer |
| Running the exact call once on approval ([covia#592](https://github.com/covia-ai/covia/issues/592)), if its target is unchanged | |

The design of Covia's part is in its `venue/docs/AGENT_NOTIFICATIONS.md`. The
kind of event and its sender are enough for Tau to choose the alert, so a
notification needs no urgency of its own.

## Where it stands

Notices, the Inbox's sections, the alerts and the time limits work today
([INBOX.md](INBOX.md)). Still to come:

- **An approval carries its exact call**
  ([covia#592](https://github.com/covia-ai/covia/issues/592)), first for changes,
  then for web pages. Until then one given after the call has stopped waiting
  takes effect only if the agent makes the call again, and an approval that then
  fails doesn't mark its card as unread.
- **Withdrawing a request with a reason**
  ([covia#702](https://github.com/covia-ai/covia/issues/702)). An agent can't yet
  take back a question it no longer needs answered; a god can, through its
  bridge.
- **A limit on an agent's open requests,** beside the one on its unread notices.
- **Asking about a notice from the notice itself.** The owner follows up in a
  chat, or at the place the notice opens.
- **Rooms** announce new posts in their own way ([ROOMS.md](ROOMS.md)), not
  through the same feed.
