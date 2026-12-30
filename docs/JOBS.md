# Jobs

How the *Jobs* screen (in the sidebar, and in Settings) shows the acting principal's jobs and acts on them,
with Covia's own lattice components as its domain model. What the page offers
the owner is described in [CONFIGURATION.md](CONFIGURATION.md#jobs); Covia's
job model is in [Covia Jobs](https://github.com/covia-ai/covia/blob/develop/venue/docs/JOBS.md).

- **Covia's components are the model.** The list wraps the principal's `Jobs`
  component, their job index, and the detail wraps one job's `JobRecord`; the
  [Watcher](WATCHER.md) keeps each current while it is on screen.
- **Time order comes free.** Covia keys the index by job id and ids rise with
  creation time, so a time range is a seek and a count, not a scan.
- **Only the rows on screen are built.** However long the history, the list
  projects a row's summary only when it is about to be drawn.
- **Actions go through Covia.** Pausing, resuming, cancelling and messaging use
  Covia's job operations as the principal, since only its job manager can stop
  running work.
- **A job that waits on you says what for.** Its page shows the words whoever
  runs it gave (the record's progress message) and what to do. A task handed
  to an agent that asks something back, such as a
  [linked agent](REMOTE_AGENTS.md#linked-agents)'s, is answered with *Send a
  message*. Where an agent was asked, the message goes to that agent
  (`agent:message`), on the task or in the chat the job belongs to, since
  `job:message` keeps nothing for one of the venue's own agents. A question put
  to the [Inbox](INBOX.md) is answered there and takes no message. A job that
  needs you to sign in or give permission says where.
- **Looking leaves no trace.** Reading the page submits nothing; each action
  leaves the job record it should.
- **Agents read the same index.** The jobs operation (`v/ops/tau/jobs`,
  `JobsOperation`) lists a user's jobs from a start time in the same way,
  under the right to read the user's jobs. Each job is a view of its record
  for an agent: the record's own names, local times, by default the fields
  saying who ran what and how it ended, others on request as `covia_list`'s
  `fields` asks for them, and large values shortened as `covia_inspect`
  shortens them. Thor and Odin run it inside a user's namespace through their
  bridges. No skill brings it to the owner's assistants: the standard set holds
  `job/read`, which follows a job whose id is known, and not the `crud/read`
  on `j` that listing needs, here or through `covia_list`.
  It takes `start` (an ISO-8601 time, a date, or epoch milliseconds; without
  one, the latest jobs), `status` (one or a list), `caller`, `limit` (1 to
  200, default 50) and `fields` (at most 16), lists oldest first, and refuses
  any other input, so a misnamed `since` fails rather than listing everything.

## The list

`JobList` filters the acting principal's job index off the event thread. A
time range seeks by time-ordered job ID without reading records. Status and
caller filters must scan records within that range. Row summaries are built
on demand, and selection follows the job ID across refreshed indexes.

## The timeline

`JobLanes` draws the jobs above the list, when *Show timeline* opens it, as
bars in lanes: one per agent, Tau's own first in the sidebar's order, then
the principal, then everyone else, across the last hour, the last two hours,
today, or the span of the jobs shown. A bar runs from submission to its end,
or to now while it is going, with a mark for its state. It summarises the list
and never replaces it: a bar selects its row, a selected row marks its bar,
and Enter or a double-click opens the detail. Whether it is open is kept as
`ui.reveal.jobs.timeline` in `prefs.properties`.

## The detail

`JobStatus` uses the status code from the job record for the same words,
icon and colour in the list, the detail, the Record table and a tracked
run in [Schedule](CONFIGURATION.md#schedule). A pending
job is queued, a started job is running. The timeline uses the same words.
Copy and export keep the original record.

The Record, Schedule and [room waits](ROOMS.md) open the same `jobs/<id>` address.
The Jobs screen resolves the full id against the acting principal's
`Jobs` component, even if a list filter would hide the job.
When the principal changes, Record clears both its jobs and its *Left
this computer* entries. Neither table accepts a late read for the
previous principal.

`JobDetail` follows a `JobRecord` and shows its status, attribution, input,
result, error and history. It is laid out as the other pages of one thing are
([DESIGN.md](DESIGN.md)): three tiles (how it went, who started it, when),
*What ran*, *What it produced* when there is an output or an error, and the
record itself (id, input, history) folded under *Record*, which stays open
once opened while the job is on view. Each job is a place of its own, by its id
([NAVIGATION.md](NAVIGATION.md)). Reading an unavailable job shows “not found”, and
so does a job whose record is deleted while it is open; see
[Watcher’s absent values](WATCHER.md#absent-values-and-failures).

An operation that runs another its caller names, such as a god's run bridge,
hides in its record what the other declares secret, as Covia's own do: its
adapter overrides `passesOn` ([Covia's adapter guide](https://github.com/covia-ai/covia/blob/develop/venue/docs/ADAPTERS.md)).
The caller still gets the whole answer. In the detail a hidden value reads
`HIDDEN`, with a line saying what that means, and an input or output hidden
whole says so in words. It never becomes the job's title.

The row menu and detail both open the chat named by the job's agent and
session. For a room wait they also open the room identified by the ID in its input.
The detail links to the parent job when one is recorded.
A job a schedule started has a `schedule` field in its record: the row and the
detail then read *Your schedule*, or name whose it was, and the detail names
the schedule and opens *Settings → Schedule*. The *Started by* filter counts it
under *A schedule* alone, whoever made it.
A job that a scheduled job starts in turn has no such field, only its parent.
Jobs and Schedule use `OperationRef` to show the name with the full asset
reference. In either menu, *Copy operation* copies the reference alone.
Copy beside a job's Operation field keeps the recorded name with it.

## Actions

The bar under the list, the right-click menu and the detail act on a job
through Covia's job operations as the acting principal (`JobList`), off the
event thread, and then read the list and any open detail again at once.

Stop step in a chat stops one running tool call as the owner, through Covia's
`agent:cancelTurn` with the call's id and Tau's stop reason
(`ChatSession.stopStep`). The call's job then shows here as *Cancelled*, with
the reason in its detail. A stopped reply's chat job shows as *Cancelled* too.

## Known limits

- A time range on the page, or the operation's start, can rarely include a
  job created just before it, whose id ran ahead of the venue's clock, as
  Covia's `Job.lowestIDAt` allows.
- A finished job's record does not say which access token it came through:
  Covia keeps a job's route only while it runs.
- A scheduled run's record names its event by id only. The detail finds the
  event's title among the acting principal's pending events, so a one-off
  that has run or a cancelled schedule shows the id alone.
- A tool call has a job here only when its agent keeps them
  (`recordToolCalls`), so a running call in a chat doesn't link to one. The
  chat shows the call, how long it has run and *Stop step* instead.
