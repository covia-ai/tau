# Finding your way around

How you move between Tau's screens, go back, and see where you are, and how
every place in the window is named.

- **One history.** Every move between screens goes through one navigator
  (`tau.ui.nav.Navigator`). No screen switches another by itself.
- **Back returns to where you just were**, not to the level above. The
  breadcrumbs lead up.
- **One line across the top of the window** (`TopBar`), the same on every
  screen and in both layouts. The path starts with τ, which leads Home
  and stays in place even on Home itself. Each level adds its name to the
  right. Back and Forward, requests waiting, search and who
  you are acting as sit at the other end. A screen's own actions belong in
  its own bar (`ScreenBar`).
- **Every place has an address**, such as
  `settings/connections/mcp-servers/google`, that reads as the breadcrumbs do
  and is the same in both layouts.
- **Your agents can ask where you are**, to help with the screen you are on.
  They cannot move you.
- **While Tau is starting there is only Home.** Going anywhere else is
  remembered, and done [once it has started](LAUNCH.md#while-the-venue-starts).
- **Nothing is kept.** The history is in memory, holds places and never
  what they show, and is emptied when you lock Tau or switch user.

## The top line

The window keeps the same header when you switch layouts. A press on the
path opens that level straight away. Home stays under the pointer throughout
the press and moving the pointer over it never navigates. On Home, the
path shows only τ. Its tooltip and screen-reader label identify it as Home.
The controls on the right stay available. If
space is tight, the account name shortens to leave room for Home. Hover
over the account button to read the full name.

On Windows the path shares the title bar with the window buttons. Drag
the space between the path and Back to move the window. The taskbar and
Alt+Tab still use Tau's name and icon. Setup and sign-in keep a normal
title bar until the path appears.

Search (Ctrl+K, ⌘K on macOS) finds your agents, chats, skills, and rooms, and
every screen, setting, and menu command with its shortcut. Results stand under
headings, best match first. Where a screen and something of yours share a name,
the screen is first, so Enter on *Rooms* always opens Rooms. Skills are also
found by what they are for, and are those of the agent whose chat is open, as on
the Skills screen, which has none until an agent's first message. Each of your own headings lists its best six matches and says
how many others there are. Arrows step over the headings, Enter opens the
selected row, and Escape closes Search. With nothing typed it lists every
command, and nothing is selected until you press an arrow. `#` lists the rooms.

The last row is *Ask Tau about "…"*, with your assistant's own name. It opens
your main assistant's chat and puts the words in the message box after anything
you had typed there. Nothing is sent until you send it.

Agents, chats, skills, and rooms are read on this computer each time Search
opens, and let go when it closes (`FoundReader`, `Found`).

Windows has no menu bar, so the window
binds the shortcuts directly from the same list (`Commands`). Under your
name on Windows you'll also find *Keyboard shortcuts*, *Hide to tray*
when available, and *Quit Tau*. Linux keeps its menu bar and macOS uses
the system menu bar.

When space runs short the open page's name shortens first. A deep path can
fold its middle behind an ellipsis. The full names return as space allows.
On narrow windows Search shows just its icon.

To copy the venue's address, open Search and choose *Copy local address*.
*Settings → Developer → Venue* shows its status and address.

## Addresses

An address (`NavPoint`) is a place, then a page, a tab or an item on it. The
places are the sidebar's (`home`, `agents`, `feed`, `jobs`, `inbox`, `rooms`,
`record`, `peers`, `skills`, `files`, `vault`) and `settings`. A page has one
address: Jobs and the Vault keep theirs in the bottom-bar layout, where
Settings shows them, and going to the Record there leads to Jobs.

The sidebar and bottom bar share each destination's name, icon and route.
The bottom bar marks Settings for the pages it contains. When a shortcut
opens a screen with no tab there, such as Rooms, no tab is marked. Changing
layout keeps the breadcrumbs and history on the page that actually opens,
without adding a step.

The chat's agent picker, the sidebar's *With you* list and the Agents
roster use the same menu for an agent. *Open* brings up the agent's chat.
*Agent info* and *Permissions* also select that agent when it changes.
The standard assistant is protected from deletion in all three places.
In the roster, double-click and Enter use the row's main action. A local
agent opens its chat, and so does a [linked agent](REMOTE_AGENTS.md#linked-agents). An outside MCP connection opens *Manage its access*,
even if a local agent has the same name as the token. The token does
not tell Tau where the client runs, so its location is unknown.
The [Peers map](proposals/PEERS.md)
also offers chat on a local agent's card and menu.
Links from Jobs and Schedule to a particular chat use the recorded agent
and session together.

An item is addressed by what identifies it and shown by its name:

| Address | Shows |
|---|---|
| `jobs/<id>` | that job, by its title |
| `rooms/<id>` | that room |
| `files/<place>/<folder>/…` | that folder of a personal drive (`dlfs:<name>`) or a folder on this computer (`file:<name>`) |
| `skills/<directory>/<skill>/…` | that skill, by the way the owner came to it: a directory the agent searches, then each skill by its path, down through what each leads to |

A screen with places inside it is a `NavPage`: the window, Settings with its
sections, Connections with its tabs, the Vault with its pages, Home with its
inspect views, Jobs, Rooms, Files with each of its folders, and Skills with
each directory and skill. A `NavPage`
names its steps, opens one when asked, and says
which is on view. Where you are is always what the pages say is on view, never
a second record that could disagree with the screen.

## What counts as a step

A step is a new screen, section, tab, page, job, room, folder or skill, whether you
followed a link, used a shortcut, or chose a tab. Typing, filtering, scrolling and pop-ups are
not. Neither is what Tau does by itself, such as showing Home once it has
started. Going where you already are shows it afresh and adds nothing.

- A page that moves by itself says so (`Navigator.moved`). It counts only
  while that page is on view.
- A page that finishes and closes itself, as Google's setup does when you
  sign in or cancel, says so too (`Navigator.closed`), and Back does not open
  it again.
- A page whose content has loaded, or been renamed, says so
  (`Navigator.settled`), and the breadcrumbs follow with no step added.
- A folder deleted, renamed or moved in Files is taken out of the history
  (`Navigator.forget`).
- Something else that has gone is passed over: you land on what took its place, or
  one step further back.
- Going back does not read the whole screen again when only the page inside
  it changed.

The sidebar's Jobs and Rooms open their lists; the Vault, Files, Skills and
Settings open where you left them. In Skills, opening a skill with the
pointer or from a row is a step; moving down the tree with the arrow keys is
not, though the path along the top follows. Leaving a room keeps what you had typed and not
posted until you open it again, or lock Tau or switch user.

Back and Forward are the arrows at the top right. They follow the history,
so they sit apart from the breadcrumbs. Use Alt+Left and Alt+Right (⌘[ and
⌘] on macOS), the mouse's back and forward buttons or the command palette.

## What an agent can see

`v/ops/tau/window` (`tau_window`) tells one of your agents which place is on
view, by address and by the names on screen, and on request every place there
is with what it is for (`WindowOperation`). The `interface` skill teaches an
agent to guide you with it. A chat starts with none of this: the `system`
skill's description says to load it to understand the environment the agent
operates in, and `interface`, with its tools, loads from there.

- It says where you are, down to the job, room, folder or skill open, and where you
  were before that: the chat is on Home, so this is the screen you came from.
- A page may offer facts about itself (`NavPage.facts`): Models gives the
  default model, Connections how each platform and MCP server stands, each of them the
  error it shows, and Home the last problem the chat shows, unless the chat is
  with a private agent. A page that offers none stays private, and most do.
  Facts are never typed text or a secret, a key in one is masked, and their
  number and length are capped (`WindowOperation`).
- The Vault names its pages and no secret.
- It answers only agents of whoever the window is open for. While Tau is
  locked it says so and nothing else.
- It is read when asked. Where you go is not logged, and no agent is told as
  you move.
- A private agent and a remote agent's envoy do not hold it.

## What an agent can offer

An agent never moves the window or opens a form, even when you ask it to take
you somewhere. `v/ops/tau/show` (`tau_show`) puts a card in its chat instead,
and nothing happens until you press the button (`ShowOperation`, `Offer`).

| Card | What the button does | What the agent can fill in |
|---|---|---|
| A place | Goes to an address from the map, or to a job, room or folder | Nothing |
| Connect a service | Opens the Connect form of a platform that takes a token | Nothing |
| Add an MCP server | Opens the Add form | The name and the address |

- The title and the warnings are Tau's words. The agent gives one line on why,
  shown under its name.
- On the Add form each field the agent filled in says so until you change it,
  over a warning to check the address, since that server gets the token you
  paste. The form tests and adds as it always does, once you press OK.
- A card holds no key: anything shaped like one is refused, and the token is
  always yours to type.
- The card is drawn from the call in the chat's own record, by the same checks
  that made it, so it is there when you come back, and a place that has gone
  shows no button. A turn shows its latest three.
- Only an agent in a chat with whoever the window is open for can show one, on
  its ordinary permissions. A private agent and an envoy cannot.
- Completing a form is you acting in Tau's window, so it asks for no approval
  of its own.

## What an agent can ask to do on your desktop

Three operations ask for something agents have no other way to do
(`DesktopOperations`). Each puts a card in your Inbox, and pressing Approve is
what does it.

| Operation | What Approve does | The card shows |
|---|---|---|
| `v/ops/tau/open-link` (`tau_open_link`) | Opens a web link in your browser, or starts an email in your mail app from a `mailto` link | The site or who the email is to, and the full link |
| `v/ops/tau/copy-text` (`tau_copy_text`) | Puts text on your clipboard | The full text, and how many lines it has |
| `v/ops/tau/change-name` (`tau_change_name`) | Changes the name Tau calls you, as *Settings → General → Change name…* does | The new name, and the one it replaces |

- It asks every time. There is no *Always allow*, and no setting that lets
  an agent go ahead. Only your own yes in Tau's window counts: not one given
  through a login or an access token, nor by an agent you let answer
  requests. It happens on the press, so an old yes is never used later
  (`ChangeGate.onApproval`).
- What you see is what happens. A link is `http` or `https`, holds no user
  name or password, and is shown in plain characters, so a look-alike letter
  shows as a code. Text holding a character that doesn't show is refused, or
  a gap long enough to push the rest out of sight, and so is a link or text
  too long to check or with something shaped like a key.
- A `mailto` link may hold who the email is to, a subject and a body, and
  nothing else, so no hidden copies and no attachments (`MailLink`). The card
  adds what the link says in plain words, and you send the email yourself.
- The card says when a link goes to this computer or your own network, judged
  by its name or address, when text has more than one line, since each may run
  if pasted into a terminal, and when text or an email mixes alphabets whose
  letters look alike, or has an address with letters beyond a to z. That last
  check is a best effort. Line breaks at the end are left off.
- An agent has one card of each kind open at a time, which closes after a day
  or when Tau restarts, and waits a minute after one you didn't approve. The
  agent is told that it asked; to know your answer it has to look the request
  up.
- A new name changes nothing but the name: your account, chats and files stay
  as they are ([IDENTITY.md](IDENTITY.md)). You stay on the screen and in the
  chat you are in, and a reply being written carries on. All your agents are
  told the new name, in chats already open too, each once it has finished what
  it is writing (`OwnerName`). An agent can ask for up to five words of letters,
  digits, full stops, hyphens and apostrophes; for anything else, use Settings.
- If the browser or the clipboard fails after your yes, a notice says so.
- Only your own agents may ask, while Tau is unlocked for you. An envoy, a
  private agent, a god, an access token and another user of the venue can't.
- No file is opened, since that can run a program, and the clipboard is never
  read.

## Known limits

- An agent is not told that you pressed a card, or finished or closed its form.
  It can look at the window again, or ask.
- A link is checked by its own address. A site can send your browser on to
  another, as with any link you press.
- A card shows only in Tau's window, not in a chat you follow in Telegram or
  Discord.
- The chat on view and the inspect view in front are not addresses.
- A folder deleted by another program is still returned to, and Files says it
  can't be read.
