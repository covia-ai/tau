# Inbox

How Tau shows the decisions waiting for the owner, tells them when a new
one arrives and carries their answer back. Why a decision belongs to the owner
is in [DESIGN.md](DESIGN.md); how the gods ask is in
[GODS.md](GODS.md#asking-the-owner). A design that adds notices needing no
answer is in [NOTIFICATIONS.md](proposals/NOTIFICATIONS.md).

- **One composed source.** The Inbox shows the acting principal's own inbox
  and the venue's, where the gods ask, merged into one list.
- **Observed whatever is on screen.** The inbox is observed for as long as a
  principal is bound, so a request that arrives while the window is minimised
  or in the tray still notifies.
- **One projection feeds everything.** The cards, the Inbox badge, the mark on
  the tray icon and the notifications all come from the same snapshot.
- **Only what is new notifies.** Requests already waiting when the inbox is
  bound are a quiet starting point; each open request notifies once.
- **An answer needs a request that is still open.** It goes through the venue's
  HITL operation as the request's owner.
- **No dead buttons after a restart.** Tau's own asks either take up their
  answer again or are closed as no longer needed, keeping their record.

## Where requests come from

`Inbox.Source` composes Covia's typed Inbox components for the acting principal
and the venue; when Tau acts as the venue's operator the two are one
inbox, read once. A request is known by its owner and id together, so the same
id in two inboxes stays two requests. Reading an account that does not exist
yet reads as absent and creates nothing, and a deleted account clears only its
own part of the list.

### The plan's daily note

With the paid plan on, work that runs without the owner (a scheduled task,
or an agent working on its own) may be refused by the plan with nobody
there to see the chat's card. `PlanNotices` follows every job's change
(`JobManager`'s update listener); on the first failed job of a UTC day that
is the owner's or one of their agents' (`<owner>:g:<id>`) and carries a
plan refusal that lasts (a limit, a model not included, a plan paused,
stopped or ended, or a missing or refused key; a busy service, a fault or
a failure of Covia's own account passes and keeps the day's note), it raises one note in the owner's Inbox, titled "Scheduled
tasks stopped", in the chat card's words with **Got it**, and one
notification. A refusal the chat showed as a card within half a minute
leaves no note, and the venue's own helpers never do. The day is held in
memory, so a restart may note the same day again; the note expires after a
day ([PLAN.md](PLAN.md#when-a-request-fails)).

## Observing

`ui/inbox/InboxBinding` observes the source through the
[Watcher](WATCHER.md#observing) from the moment a principal is bound, and is
closed on lock, on a switch of principal, on restart and on exit. Each change
is projected once, on the event thread, into the requests the screen, the badge,
the tray and the notifications use. A read that fails keeps the last snapshot
and goes to the log.

## Showing

The screen keeps unchanged cards and drafts by request owner and ID; switching
principal discards drafts. The badge and tray mark reflect open requests, and
only newly arrived requests trigger notifications. Lock clears the tray mark.
An agent of the owner's with an open request reads *Waiting on you* in the
sidebar, on the Agents map, and in the Agents table's State column, which
goes back to its run state once the request is answered.

The screen's header says when the next open request expires ("Next
expires in 28 min"); with no requests it reads *Nothing is waiting for
you*. Beside a chat, the Inbox panel reads *Inbox · 2 waiting* and each
request there offers *Answer in Inbox*.

A card's header is the request's title, who asked and when, and while it is
open how long it has left ("Asked by Odin · 27 Aug 2026, 14:02 · expires in
2 h"), with an amber *Waiting on you* badge; afterwards it shows the outcome:
*Answered*, *Rejected*, *Expired* or *Withdrawn*. An open card also shows a
route line from the asker to the owner. A card's title says in plain words
what it asks: one of Tau's checks before a change reads "Replace your note
plan?" or "Delete your file report.md in the vault?", its description names
the agent ("Tau wants to replace your note plan."), and the exact path and
operation are kept under a folded *Details* line. *Approve* is the primary,
*Decline* the secondary and *Reject…* a small button, which asks for an
optional reason. An answered card keeps its answer line ("Allow it? →
Approved") and any comment, and drops the choices it offered.

The cards the owner meets:

| Card | Raised by | Choices |
|---|---|---|
| A question from an agent or a god | its `v/ops/hitl/request` | each ask in turn: free text, *Approve* or *Decline*, one of several options, or checkboxes; *Answer* sends them all with an optional comment, from the card's one labelled comment box, and *Reject…* turns the request down. A single yes-or-no ask gets *Approve* and *Decline* buttons instead. An ask for a token says Tau can't sign one yet, and a grant offered with an answer is conferred only if its *Also grant …* box is ticked |
| "Replace …?", "Delete …?" or "Give … permissions?" | the change gate ([SKILLS.md](SKILLS.md#deletes-and-overwrites-wait-for-you)); a permissions card lists what the agent would be able to do | *Approve*, *Decline*, *Reject…*; *Always allow* too, on an overwrite or a delete in a place the card names ([SKILLS.md](SKILLS.md#deletes-and-overwrites-wait-for-you)); expires after 7 days |
| "Create the access token …?", "Make …?" and the like | one of Tau's privileged operations, when the owner's setting or the call itself asks ([PERMISSIONS.md](PERMISSIONS.md)) | *Approve*, *Decline*, *Reject…*; expires after 7 days, or when the call says |
| "Security action: access token … revoked" or "Access token … revoked" | Tau, when an agent revoked it without asking, giving the reason and what to do next ([PERMISSIONS.md](PERMISSIONS.md#access-tokens)) | *Got it*; expires after 30 days |
| "Envoy … cut off" or "Permission changed: …" | Tau, when an agent or a tool revoked an envoy's token, or changed who may do a privileged thing, without asking ([PERMISSIONS.md](PERMISSIONS.md)) | *Got it*; expires after 30 days |
| "Add the user …?" or "Issue a grant to …?" | a god's bridge, before a call that widens access (`OwnerApproval`) | *Approve*, *Decline*, *Reject…*; expires after 7 days |
| "Open a page on …?" or "Search the web from this chat?" | the web gateway ([SKILLS.md](SKILLS.md#reading-the-web)), the address or words in monospace | *Allow once*, *Allow this site for this chat* (a page only), *Block*; expires after 24 hours |
| "A page on … was not opened" or "A search was not run" | the web gateway, in a run with nobody there to ask | *Got it*; expires after 7 days |
| "Sign in to … again" | sign-in, when a connection needs it | *Approve* opens the connection's card in Settings and starts its sign-in; expires after 7 days |

## Answering

Only an open request in the current snapshot may supply the authority for an
answer, so a form left open on a request that has since changed asks for a
refresh instead of answering it. The answer goes through the venue's HITL
operation as the request's owner. Its completion belongs to the binding that
sent it, so it cannot update a different principal's view, and the inbox is
read again at once.

Only the owner answers to begin with. They can let the gods they choose, or any
agent they have allowed, answer a plain yes or no for them; the answer then says
who gave it and why. A yes to one of Tau's own asks given outside Tau's window
counts only when the owner's settings say so, and never on a request they
approve in Tau ([PERMISSIONS.md](PERMISSIONS.md#answering-approval-requests)).

An answer to one of Tau's own asks whose waiting call has already given up
is acted on at once and carries the chat on: Tau sends that chat one line in
the owner's name, marked as coming from the Inbox, saying what the owner
chose ([SKILLS.md](SKILLS.md#reading-the-web)).

## After a restart

The venue keeps an open request and its job across a restart, and an agent's
own ask has its answer carried back to its session by Covia. Some asks are
Tau's own, waited on by the running app: the web gateway's cards, the change
gate's and the gods' bridge approvals, and sign-in's *Sign in again* notice.
Each carries a mark in its request saying which it is (`OwnAsks`). Their
waiter goes with the process, so:

- **Asks whose waiting call has ended are closed.** A web card, a change
  approval or a bridge approval left open by the last run is closed when the
  venue next launches: the record keeps what was asked and shows why it was
  closed, and its job is cancelled with the same line. The call asks again if
  it is made again. A note ("Got it") needs no waiter and stays.
- **Sign-in notices are taken up again.** When the owner's store opens, each
  open notice is matched to the connection it records (`Notices`). One still
  needing a sign-in is listened to again, so a yes opens its sign-in, signing
  in withdraws it, and no second notice is raised for it; one that no longer
  needs it, or whose connection is gone, is closed with its reason.
