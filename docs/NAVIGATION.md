# Finding your way around

How you move between Tau's screens, go back, and see where you are, and how
every place in the window is named.

- **One history.** Every move between screens goes through one navigator
  (`tau.ui.nav.Navigator`). No screen switches another by itself.
- **Back returns to where you just were**, not to the level above. The
  breadcrumbs lead up.
- **The same header on every screen.** Back, then breadcrumbs ending in the
  open page's name, then what that screen can do.
- **Every place has an address**, such as
  `settings/connections/mcp-servers/google`, that reads as the breadcrumbs do
  and is the same in both layouts.
- **Nothing is kept.** The history is in memory, holds places and never
  content, and is emptied when you lock Tau or switch user.

## Addresses

An address (`NavPoint`) is a place, then a page, a tab or an item on it. The
places are the sidebar's (`home`, `agents`, `feed`, `jobs`, `inbox`, `rooms`,
`record`, `peers`, `skills`, `files`, `vault`) and `settings`. A page has one
address: Jobs, the Record and the Vault keep theirs in the bottom-bar layout,
where Settings shows them.

A screen with places inside it is a `NavPage`: the window, Settings with its
sections, Connections with its tabs, the Vault with its pages, and Home with
its inspect views. A `NavPage` names its steps, opens one when asked, and says
which is on view. Where you are is always what the pages say is on view, never
a second record that could disagree with the screen.

## What counts as a step

A step is a new screen, section, tab or page, whether you followed a link,
used a shortcut, or chose a tab. Typing, filtering, scrolling and pop-ups are
not. Neither is what Tau does by itself, such as showing Home once it has
started. Going where you already are shows it afresh and adds nothing.

- A page that moves by itself says so (`Navigator.moved`). It counts only
  while that page is on view.
- A page that finishes and closes itself, as Google's setup does when you
  sign in or cancel, says so too (`Navigator.closed`), and Back does not open
  it again.
- Something that has gone is passed over: you land on what took its place, or
  one step further back.
- Going back does not read the whole screen again when only the page inside
  it changed.

Back is the arrow at the top of every screen, *View → Back*, Alt+Left (⌘[ on
macOS), and the mouse's back button. Forward is beside it in the menu, on
Alt+Right (⌘]), and on the mouse. Both are in the command palette.

## Known limits

- Files steps back through its own folders first, then to the screen you came
  from. Jobs and Rooms have their own way back from a job and a room, and
  neither is an address yet.
- The chat on view and the inspect view in front are not addresses.
