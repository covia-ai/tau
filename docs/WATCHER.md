# Watcher

How Tau's screens, and the few things that must keep up off screen,
follow the venue's lattice: the lattice tells one shared watcher that a
component has changed, and the watcher reads it and tells whoever asked. It lives in `ui/binding/Watcher`.

- **A view wraps its domain component.** One call,
  `Watcher.watch(view, component, changed)`, keeps a view current with the
  Covia lattice component it shows; the view decides what to do with each new
  value.
- **What is not a view observes.** `Watcher.observe(read, changed)` keeps up
  from the call until it is closed, whatever is on screen, for things such as
  noticing that a request has arrived.
- **The lattice's callback only marks.** It runs on the thread that wrote the
  value, which may hold a claim others wait for. It sets a flag and wakes the
  watcher's thread: it takes no lock, reads no value and never waits. Put no
  work there.
- **One thread does the reading.** It reads the first change after a quiet
  spell at once, and then about once a second while changes go on.
- **Hidden views pause; observers continue.** View watches follow Swing's
  showing state and pause while minimised. Explicit observers do not.
- **A view can ask to be told its value has gone.** One that does not keeps
  what it last showed. A failed read always leaves the previous view visible,
  which is a limitation, not a freshness guarantee.

## Watching a component

A view hands the watcher the lattice component it shows, such as a job's
`JobRecord`, and a callback. The callback runs on the event thread, first when
the view comes on screen and then whenever the component's value changes; it is
the view's to decide what a change means, whether laying itself out again or
handing the value to a model. The two-argument form, `watch(view, component)`,
simply revalidates and repaints a view that reads its component as it paints.
A view of a part of a component passes the component and a `read` of that part.

A view of more than one component passes only a `read` that combines their
values, as the Agents table does for its connected tools. That is read on every
pass, so prefer a component where there is one.

The view holds the watch it gets back. It closes it when it is given another
component, such as the jobs of a different principal, and calls `refresh()` to
read at once rather than at the next pass, as after an action it took.

## Observing

Some things must keep up when nothing is on screen: a request that arrives
while the window is in the tray should still notify. `observe(read, changed)`
watches what `read` returns, which may combine several components, from the
call until the watch is closed; given a component instead, it reads when that
changes. Its owner closes it when the reason for it
ends, as the app does for the Inbox on lock, principal switch and exit
([INBOX.md](INBOX.md)).

## From a write to a view

1. A write to the lattice calls each watch on what changed, on the writer's own
   thread. The watcher's callback marks its watch and wakes the watcher's
   thread.
2. That daemon thread reads the marked components and compares immutable
   values. A burst is read about once a second, and at once when a view comes on
   screen or asks for a refresh.
3. Each changed value is delivered in order as an event of its own on Swing's
   event thread, so a view that opens a dialog holds back no other. A
   callback that opens one shows its value first.

Nothing reads a component again until it changes, so a delivery must never be
lost: one read or view that fails costs the others nothing.

Once a second a pass also reads what has no component to watch, tries again a
read that failed or found nothing (unless the view passed `gone`), and checks
that each view is still on screen. The next pass starts a second after the last
one finished, so a slow read delays every watch, but never a writer. A
component the lattice cannot watch, such as a computed one, is read on every
pass.

## Lifetime

View watches read only while showing and not minimised. A view that leaves the
screen ends its subscription to the lattice, and one that comes back subscribes
and then reads. The subscription is weak, so a watch that nobody closed ends
once nothing holds it. Delivery checks the
view again on the event thread. Closing a watch discards pending deliveries
and releases the view; bindings must close when selection or principal changes.
Observers remain active until explicitly closed.

## Absent values and failures

A component bound to a place with nothing in it, such as a job whose record
has been deleted, has no value. A view of one record passes the watcher a
second callback, `gone`, and is told once when the value it showed goes away,
or when there is none the first time it comes on screen; the job detail then says the job
was not found. A value that returns is delivered again, even the same one. A
view that passes no `gone` is told nothing and keeps what it last showed,
which suits a list whose index is always there.

A read that fails keeps the last value, logs once until a read succeeds, and
tells the view nothing; there is no on-screen failure state. An explicit
error result is a design question for the watcher and its consumers, not just
a wording fix.

## Testing

`WatcherTest` builds a watcher with no thread, drives each pass itself and
decides what counts as on screen and minimised, so the lifetime rules are
checked without a desktop or a clock. `JobListTest` checks that the component
handles a screen holds stay live as the venue changes.

## Known limits

- Convex marks lattice watches as experimental. Only the watcher uses them.
- Convex compares the old and new value on the writer's thread before it calls
  a watch, which hashes what changed. Tau cannot move that work.
- What combines several components (Skills, Schedule, secrets, the Inbox, rooms,
  connected tools) and agents' run states, which are not in the lattice, are
  still read once a second.
