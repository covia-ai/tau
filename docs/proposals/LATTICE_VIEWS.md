# Lattice views: every component a thin view over the lattice

A proposal for how every screen in Tau gets what it shows: each view is
handed the Covia lattice component it stands for and follows it through the
[watcher](../WATCHER.md), holding no copy of the data and little logic of its
own. Some screens work this way today and some are handed lists by the main
window. This says what the rule is, which screens are which, and the order
in which the rest would move, starting with the Agents table. Nothing here is
built until it is agreed.

- **A view is handed a component, never a list.** `setJobs(Jobs)` is the
  pattern: the view watches the component while it is on screen and stops
  when it is given another or told to clear.
- **A view keeps no copy.** What it shows is worked out from the watched
  value each time that value changes. It keeps only what is the view's own:
  the selection, the filter, the scroll position, by stable id.
- **The working out is a pure function.** From lattice values to rows, with
  no Swing in it, so it is tested without a window. `JobList` and `WithYou`
  are written this way.
- **Looks come from values, words come last.** A mark, a tone or a pill is
  chosen from the value the venue holds, such as a run state or a grant, and
  the words for it are formatted at the end. Nothing reads its look back out
  of a sentence.
- **The main window only wires.** It hands each screen the acting
  principal's components when the principal changes and tells it to clear on
  lock. It does not read the venue for a screen or build its rows.
- **A view never writes the lattice.** What the owner does goes through an
  operation, and the view then asks its watch to read at once.

## Where Tau is today

Follow the lattice through the watcher:

| Screen | What it watches |
|---|---|
| Jobs, the job detail | the principal's `Jobs` and one `JobRecord` |
| Record | the principal's `Jobs` |
| Rooms | the rooms' view, and `Jobs` for who is waiting |
| Settings, Access | the access tokens |
| Settings, Skill feedback | the feedback it lists |
| Inbox | the requests and notices, observed off screen too ([INBOX.md](../INBOX.md)) |

Handed their data, or reading it themselves when asked to refresh:

| Screen | How it is fed now | The component it would follow |
|---|---|---|
| Agents table | as built so far, below; before that the main window read states, tokens and rooms off the event thread when the screen was entered, built the rows and handed them over | the principal's `Agents`, the access tokens, the rooms |
| "With you" in the sidebar | handed agents, states and requests | `Agents` and the `Inbox` |
| An agent's own page | handed a summary read once | one `Agent` |
| Chat list | handed the sessions when the chat changes them | the agent's sessions |
| Vault, Secrets | handed the names | the principal's `SecretStore` |
| Settings, Schedule | reads the schedule on `refresh()` | the scheduler's state |
| Skills | handed the skillsets and index | the skill paths in the principal's workspace |
| Files | reads the folder on `refresh()` | a drive's listing; folders on the computer are not lattice data |
| Peers | fed by its sources | its own proposal covers this ([PEERS.md](PEERS.md)) |

The first table's screens stay current by themselves. The second table's
show what was true when they were last told, which is why an agent that
starts work while the Agents table is open still reads as asleep there
until the screen is entered again.

## The rule in practice

**One watch per component, one function per view.** A view that shows one
component watches it. A view that joins several, as the Agents table joins
agents, tokens and rooms, watches each and runs the same function over the
latest of each, so a change in any one redraws it.

**Projections live beside the model, not in the screen.** `tau.JobList`
turns a jobs index into rows and `ui/shell/WithYou` turns agents and
requests into the sidebar's rows. Each screen in the second table gets the
same: a small class that takes values and returns records, which the
renderer paints.

**Rows carry values.** A row holds the run state the venue names and the
grant as the caps hold it. The renderer chooses the mark from those, through
the shared components ([DESIGN.md](../DESIGN.md)), and formats the words.

**Selection and scroll survive a change.** A new value replaces the rows,
and the view restores its selection by id.

**What is not lattice data stays as it is.** `config.json`, folders on the
computer, a provider's list of models and a connection test's result are
read where they are needed. A view over them is still thin, but it has
nothing to watch.

## The Agents table first

The Agents table is the clearest case: it is the screen where staleness
shows, and everything it needs is already a lattice component.

1. `AgentsScreen` takes the acting principal's `Agents`, and the access
   tokens and rooms it already lists, in place of `setRows`. It watches each
   while it is on screen.
2. A projection, in the style of `JobList`, turns those values and the
   Inbox's open requests into the rows: your agents, the built-in ones when
   acting as the operator, and connected tools. The rule that the main
   assistant is listed before the venue holds a record for it lives there.
3. The orbit map beside the table is drawn from the same rows, as now.
4. The main window's own read for this screen goes: its worker, the rows it
   builds and the version counter that guards them.
5. The sidebar's "With you" then follows the same `Agents` value in place of
   the lists it is handed, so the two cannot disagree.

The table's columns, actions and look do not change. The test of the step is
that an agent's state changes in the table while it is open, with no visit
away and back.

Built so far: the principal's own rows. `AgentRoster` is the projection, and
the main window hands the table whatever it makes of the principal's `Agents`
each time that value changes, so an agent made, renamed or deleted by anyone
shows while the table is open. An agent's run state in the table is the one
the venue observes, which the main window already follows each second for
"With you"; the record's own status is what a row shows until that arrives.
The sidebar's list of agents, and every name drawn from it, follows the same
value whatever is on screen, through the same projection as the table. The
connected tools' rows follow the access tokens and the rooms each has posted
in: a change to either starts the read again while the table is open, one
read at a time. That
read stays off the event thread, since it goes through every room's posts, so
its worker stays. What is left of step 4 is the list of agents `Tau` still
reads for itself when a chat is bound or the sidebar is refreshed.

## After the Agents table

In order of how much a stale view costs the owner: an agent's own page, the
chat list, Secrets, Schedule, then Skills. Each is one small change of its
own: a component in, a projection, the pushed list out. Files and Peers are
left until last, since part of what each shows is not lattice data.

The chat list, built so far: the list and the open chat were already drawn
from the agent's record, read on the agent's own events and every fifteen
seconds. They now follow the record itself while the chat shows, so a chat
renamed, deleted or started from anywhere else appears within about a second,
and the fifteen-second read is gone. The list is still handed its rows by the
chat's views rather than reading the record itself.

An agent's own page, built so far: the Agent tab was already read again on
the agent's own events and when the list of agents changed. It now also
follows the configuration in the agent's record while it shows, so a change
to its own model, instructions or permissions made by anyone appears without
leaving the tab. Not followed: a model inherited from the agent that made it,
and the list of changes the owner always allows, which are kept elsewhere.
The summary it shows is still read by the app off the event thread, since it
asks the venue what the agent is allowed.

Secrets, built so far: the list follows the owner's secret store while the
page shows. The names are still read through the app, which decides whose
store it is.

Schedule, built so far: a first try followed the venue's `Schedule`
component alone and made the page worse, since that is written when an event
fires, not when its job ends. The page now reads again, in silence, when the
venue's schedule or the acting principal's jobs change while it shows. Both
are wider than the page: any account's event or any job of the principal's
starts a read, so during a chat the page reads about once a second. One read runs
at a time, and a change during it is read after it. A reading that says what
the page does changes nothing; one with the same events makes again only the
rows that differ, where they were; one that fails leaves the page as it is.
No such read is made while Run now, Remove or New is being asked about or
is in flight: the action reads when it ends. The refresh button still reads
at any time. A reading with events added, gone or in another order makes
every row again. The events are still read through `scheduler:list`, off
the event thread. An event that repeats each second still has its own row
made again each second.

## Open questions

- **Failed reads.** A view can ask the watcher to tell it that its value
  has gone ([WATCHER.md](../WATCHER.md#absent-values-and-failures)), and a
  deleted agent leaves the `Agents` value or stays in it as terminated, so the
  table sees either as a change. A read that fails still shows the last
  value with nothing on screen to say so.
- **Display names.** An agent's name is read from its configuration, with a
  fallback for the main assistant. Whether that belongs in the projection or
  in one shared place for every screen that names an agent is undecided.
- **What a pass costs.** A watch of one component is read when it changes, and
  one that combines several once a second, all on one thread. A
  dozen more watches is small, but a projection that walks every agent's
  record on each change should be measured with a few hundred agents.
- **Reads that need a principal's rights.** The main window reads tokens
  through the app today. A view handed the token component directly must
  still see only what the acting principal may.
- **Covia.** Nothing here is known to need a change in Covia. If a screen's
  data turns out to have no component to watch, that is a request to Covia,
  not a second copy kept in Tau.
