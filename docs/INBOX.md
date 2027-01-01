# Inbox

How Tau shows the owner what is waiting for their decision and what they
should know, tells them when something arrives, and carries their answers back.
Why a decision belongs to the owner is in [DESIGN.md](DESIGN.md); how the gods
ask is in [GODS.md](GODS.md#asking-the-owner); when to ask and when only to
tell is in [NOTIFICATIONS.md](NOTIFICATIONS.md).

- **Two kinds of card.** A request waits for an answer. A notice tells the owner
  something, and nothing waits on it.
- **One composed source.** The Inbox shows the acting principal's own inbox
  and the venue's, where the gods ask, merged into one list.
- **Observed whatever is on screen.** The inbox is observed for as long as a
  principal is bound, so what arrives while the window is minimised, in the tray
  or locked is still told.
- **One projection feeds everything.** The cards, the badge and dot, the mark on
  the tray icon and the alerts all come from the same snapshot.
- **Only requests count as waiting.** The badge, the tray mark and an agent's
  *Waiting on you* are for them alone; a notice shows as a dot.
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

## Where notices come from

Notices are Covia notifications (`Notifications`). An agent leaves its owner one
with `v/ops/notify/send`, and may replace or take back its own. Tau's own say
what they are, which decides how loudly the owner is told and how the notice
ends:

| Kind | Raised for | Ends |
|---|---|---|
| Security | an access token revoked because of a threat, an envoy cut off, a change to who may do privileged things, a warning from Thor | when the owner presses *Seen* |
| Needs fixing | a connection that has to be signed in to again | when it is put right |
| News | a new version of Tau, a link or text you approved that couldn't be opened or copied, a scheduled run that failed, scheduled work the plan stopped, a token revoked because the owner asked, and whatever an agent sends | when it is read |
| Quiet | a page or a search refused in a run with nobody there | when it is read; it is never announced |

A security notice comes from the operation that acted, so it never rests on an
agent remembering to send one. An agent's reason is quoted apart from what Tau
says was done. Thor alone may leave one in his own words, with
`v/ops/tau/warn-owner`; every other agent's notice is ordinary news, and only
Tau's own notices lead anywhere when pressed.

A notice says who it is from as the venue recorded it, on its card and in its
alert, and only Tau's own go by Tau's name. An agent is always called *your
agent*, since it may have any name. One sent with the owner's own authority,
through an access token, a login or a schedule, reads *Sent as you, not by Tau*:
the venue doesn't record which of those it was.

News of the same matter takes the last one's place: one notice a site for each
agent, one a connection, one a schedule, one for the plan and one for a new version. Covia limits how many unread
notices an agent may leave.

### A new version of Tau

`UpdateCheck` asks GitHub at most once a day, while Tau is unlocked, which
release is the latest, and a newer one than this build leaves one notice, whose
button opens the release's page in the browser. Tau downloads and installs
nothing.

- **Once a version.** A notice the owner has cleared doesn't come back until
  there is a newer version still. It goes by itself once that version is
  running, or if the release is withdrawn.
- **Full releases only.** A candidate is told of its release and of later ones,
  never of another candidate. A build from source never asks.
- **Quiet when it can't tell.** Offline, or with no release or an odd answer,
  it says nothing and asks again a day later.
- **In the open.** Each look is a job of the owner's, listed on the Record
  among [what left this computer](PRIVACY-ON-YOUR-MACHINE.md#what-leaves-and-when),
  which says what is sent. Only Tau itself can make it, never an agent, a
  connected tool or an access token.

The switch is in *Settings → General → Application*, on until the owner turns it
off ([CONFIGURATION.md](CONFIGURATION.md#theme)).

### The plan's daily notice

With the paid plan on, work that runs without the owner (a scheduled task,
or an agent working on its own) may be refused by the plan with nobody
there to see the chat's card. `PlanNotices` follows every job's change
(`JobManager`'s update listener); on the first failed job of a UTC day that
is the owner's or one of their agents' (`<owner>:g:<id>`) and carries a
plan refusal that lasts (a limit, a model not included, a plan paused,
stopped or ended, or a sign-in the service keeps refusing; a busy service, a
fault or a failure of Covia's own account passes and keeps the day's notice), it
leaves one notice, titled "Scheduled tasks stopped", in the chat card's words. A
refusal the chat showed as a card within half a minute leaves none, and the
venue's own helpers never do. The day is held in memory, and the same day's
notice raised again after a restart is the same notice
([PLAN.md](PLAN.md#when-a-request-fails)).

### A scheduled run that failed

A schedule runs with nobody there, so a run of the owner's schedules, or of
their agents', that fails or is refused leaves one notice,
"A scheduled task failed" (`ScheduleNotices`, on the same listener). It names
the schedule as [Jobs](JOBS.md) does, the owner's name for one still pending
and otherwise what the run was for, gives the first line of the error, and
opens the job. A request to an agent fails when the agent's turn does, so it
is told the same way.

- **One notice a schedule.** While the owner hasn't read it, later failures of
  that schedule add nothing, so a repeating schedule that keeps failing tells
  once and the notice opens the first run that went wrong. Once it is read, the
  next failure is news again. This is held in memory: after a restart the next
  failure takes the notice's place, unread.
- **A later run that works leaves it standing.** It is news of a run that
  didn't happen, which stays true.
- **Not every failure is here.** A refusal by the plan that lasts has the
  plan's notice above. A run that isn't kept in the job history (scheduled with
  `track` off) has no job to open and leaves none.

Nothing runs while Tau is closed. A schedule that came due meanwhile runs once
when Tau opens, however many of its times passed, and is told like any other if
it fails. A notice whose sender gave it a time of its own (`occurredAt`) more
than a minute before it arrived shows that time ahead of its arrival, on its
card and in its alert, and is still listed by when it arrived: a reminder for
09:00 that Tau delivers at 18:02 reads "for 09:00 · arrived …". The automation
skill has the assistant give a one-off reminder that time. A repeating
schedule's input is fixed, so its late notice has only its arrival until Covia
stamps a late fire itself.

A run in flight when Tau closes is different: closing cancels it, and after a
crash the next start marks it failed, both with nobody listening. So once the
venue is open and the owner known, `ScheduleNotices` looks once at the latest
2,000 of the owner's jobs:

- **A run the last close cut off** leaves "A scheduled task was stopped", which
  opens the run. Nothing is rerun. Tau stores nothing for this: a run counts as
  the last close's when it was stopped after the last of the owner's jobs
  created before this start, and one whose notice is still in the Inbox, read
  or not, isn't told again. A schedule is told once, by its latest run. A
  notice no longer kept can come back if Tau is opened and closed again with
  no job of the owner's in between.
- **Work that carries on isn't told.** A request queued on an agent, or a run
  waiting for a job at another venue, survives the close and carries on after
  it, so it was not cut off. A run whose
  adapter can pause it is paused by the close and waits in [Jobs](JOBS.md) to
  be resumed; none of the adapters Tau ships does outside tests.
- **A run of this start that failed before the listener was attached** is told
  as a failure.

## Observing

`ui/inbox/InboxBinding` observes both sources through the
[Watcher](WATCHER.md#observing) from the moment a principal is bound, and is
closed on a switch of principal, on restart and on exit. While Tau is locked a
binding with no screen keeps the alerts going. Each change is projected once, on
the event thread, into the requests and notices that the screen, the badge, the
tray and the alerts use. A read that fails keeps the last snapshot and goes to
the log.

## Showing

From the top, the screen has:

1. **Security**: security notices the owner hasn't marked as seen.
2. **Waiting on you**: open requests, the soonest to expire first.
3. **Notices**, newest first, the unread ones marked *New*. Opening the Inbox
   reads them, and they stay in place until the owner leaves the screen.
4. **Earlier**: notices already read, and requests that have ended. A request
   that expired unanswered counts as unread until it has been on view.

### One request at a time

One request is open, and every other is a line: its title, who asked and when,
and how long it has left. Pressing a line opens that request and folds the one
that was open, keeping whatever was typed in it. The line where a request came
from is drawn in the open one alone.

- **The next opens when the open one has gone.** That is once the venue has
  taken the answer, or the request has run out or been withdrawn, so an answer
  that fails to send leaves its request open to try again. The one after it
  opens, or the first when there is none after.
- **Nothing in the list takes a press for half a second after that**, so a
  click or a key meant for the last request can't answer the next. If the
  keyboard was in the list it goes to the next request's line, never to one
  of its buttons.
- **The comment box opens from *Add a comment***, beside the buttons. It hides
  again only while it is empty, so nothing is sent that isn't in view.
- **Tab goes through a request in order**: its questions, the comment, then its
  buttons. In a text box too it moves on, and types nothing.
- **What arrives never takes its place**, even when it is to expire sooner.
- **One you fold away stays folded** until you come back to the Inbox.

### Finding one

The search box looks for every word you type in all that a card says: its
title, who sent it, its text, and a question's choices. Below it a filter for
each kind has its count: *Questions*, *Approvals* (a request whose buttons are
its answers), *Security*, and *Notices*. Both clear when you leave the screen.

A notice that a filter or a search leaves out isn't read by looking, and while
one is in use you are told of what arrives as you are anywhere else in Tau
(`InboxScreen.showsEverything`). An alert, or *Answer* in a chat, clears them
to bring its own item forward.

### The rest of the screen

A notice is a line until it is opened, with its buttons at the end of the line
where they and the whole title fit, and under its text otherwise. An alert
opens the one it is about. News is read once its line has been on view, whether
or not it was opened, and a security notice can be marked as seen from its line.
A request that ran out while the owner was away is
marked *New* as well, until they have seen it. A security notice that has been
marked as seen is no longer marked at all. When a link doesn't open in the
browser, the notice says so under its own line, with the address to copy.

*Mark all as seen* takes every security notice listed at once. A notice opens the place
in Tau it is about ([NAVIGATION.md](NAVIGATION.md)), starts its connection's
sign-in, or opens a new version's page in the browser. News is cleared 30 days after it was read; security notices stay as the
record of what was done.

The screen keeps unchanged cards and drafts by owner and ID; switching
principal discards drafts. The amber badge and the tray mark reflect open
requests. With none, the Inbox shows a plain dot for unread notices, and a red
one for a security notice not yet seen. Lock clears the tray mark.
An agent of the owner's with an open request reads *Waiting on you* in the
sidebar, on the Agents map, and in the Agents table's State column, which
goes back to its run state once the request is answered.
Tau matches the asking agent by owner and id. The caller's agent DID
identifies both when present. When Covia omits the caller, the agent
belongs to the account whose Inbox holds the request. A venue agent's
question can appear in your Inbox without marking your own agent of
the same name as waiting.

Beside the search box is when the next open request expires ("Next
expires in 28 min", and from two days on in days); with nothing in the Inbox it reads
*Nothing is waiting for you*, and there is no bar. That and the time left on each request
keep counting while the screen is open. *Answered.* and *Rejected.* show under
the list for a few seconds; an answer that didn't go through says why, and
stays until you try again or leave. Beside a chat, the Inbox panel reads *Inbox · 2
waiting* and each request there offers *Answer in Inbox*. In a chat, a turn held up
by a question from that chat reads *Waiting for your answer*, and *Answer*
opens the request.

A request's header is its title, who asked and when, and while it is
open how long it has left ("Asked by Odin · 27 Aug 2026, 14:02 · expires in
2 h"), with an amber *Waiting on you* badge; afterwards it shows the outcome:
*Answered*, *Rejected*, *Expired* or *Withdrawn*. The one that is open also shows a
route line from the asker to the owner, under its title. A card's title says in plain words
what it asks: one of Tau's checks before a change reads "Replace your note
plan?" or "Delete your file report.md in the vault?", its description names
the agent ("Tau wants to replace your note plan."), and the exact path and
operation are kept under a folded *Details* line. *Approve* is the primary,
*Decline* the secondary and *Reject…* a small button, which asks for an
optional reason. An answered card keeps its answer line ("Allow it? →
Approved") and any comment, and drops the choices it offered.

The requests the owner meets:

| Card | Raised by | Choices |
|---|---|---|
| A question from an agent or a god | its `v/ops/hitl/request` | each ask in turn: free text, *Approve* or *Decline*, one of several options, or checkboxes; *Answer* sends them all with an optional comment, from the card's one labelled comment box, and *Reject…* turns the request down. A single yes-or-no ask gets *Approve* and *Decline* buttons instead. An ask for a token says Tau can't sign one yet, and a grant offered with an answer is conferred only if its *Also grant …* box is ticked |
| "Replace …?", "Delete …?" or "Give … permissions?" | the change gate ([SKILLS.md](SKILLS.md#deletes-and-overwrites-wait-for-you)); a permissions card lists what the agent would be able to do | *Approve*, *Decline*, *Reject…*; *Always allow* too, on an overwrite or a delete in a place the card names ([SKILLS.md](SKILLS.md#deletes-and-overwrites-wait-for-you)); expires after 7 days |
| "Create the access token …?", "Make …?" and the like | one of Tau's privileged operations, when the owner's setting or the call itself asks ([PERMISSIONS.md](PERMISSIONS.md)) | *Approve*, *Decline*, *Reject…*; expires after 7 days, or when the call says |
| "Open a link to …?", "Start an email to …?" or "Copy text to your clipboard?" | one of your agents ([NAVIGATION.md](NAVIGATION.md#what-an-agent-can-ask-to-do-on-your-desktop)), the link or text in full in monospace | *Approve*, which does it there and then, *Decline*, *Reject…*; expires after 24 hours |
| "Add the user …?" or "Issue a grant to …?" | a god's bridge, before a call that widens access (`OwnerApproval`) | *Approve*, *Decline*, *Reject…*; expires after 7 days |
| "Open a page on …?" or "Search the web from this chat?" | the web gateway ([SKILLS.md](SKILLS.md#reading-the-web)), the address or words in monospace | *Allow once*, *Allow this site for this chat* (a page only), *Block*; expires after 24 hours |

## Telling the owner

`ui/inbox/Alerts` decides what is announced; what is on view in the Inbox never
is. What was already there when the inbox is bound is summed up in one line on
unlocking ("2 waiting for you, 1 expired, 3 notices") and not announced again.
The owner can turn each kind off
([NOTIFICATIONS.md](NOTIFICATIONS.md#telling-the-owner)).

| | When | Held back |
|---|---|---|
| A security notice | as it arrives | never |
| A request | as it arrives, and once more before it expires, unless it had less than a day | one a minute from each agent, the rest told together |
| Other notices, but quiet ones | as they arrive | the same |

Elsewhere in Tau the alert is a short message inside the window. In another app
it is a desktop notification, which opens the item itself; the window flashes
where the computer can't show one. While Tau is locked it says only that there
is a question, some news or a security action to show, and a private agent's
says only which agent it is from.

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
gate's and the gods' bridge approvals. Each carries a mark in its request
saying which it is, read only where the request's route, which the venue
keeps, says Tau raised it (`OwnAsks`). Their waiter goes with the process, so:

- **Asks whose waiting call has ended are closed.** A web card, a change
  approval or a bridge approval left open by the last run is closed when the
  venue next launches: the record keeps what was asked and shows why it was
  closed, and its job is cancelled with the same line. The call asks again if
  it is made again.
- **An older sign-in request becomes a notice.** One left open by a Tau that
  asked *Sign in again* as a request is closed when the owner's store opens, and
  a notice takes its place if the connection still needs it (`Notices`).

Notices need no waiter. A sign-in notice stands across the restart, with no
second one beside it, and is withdrawn once its connection is signed in to, or
is gone.
