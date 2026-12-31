# Design guidelines

Tau is a personal agent running on its owner's computer. These principles
guide product decisions; they are not claims that every intended safeguard
has been implemented.

- **The owner stays in control.** Make the scope and consequence of an action
  clear. Ask for decisions that belong to the owner, and respect deliberate stops.
- **Local state, explicit connections.** Keep the owner's state locally and
  explain when a model provider or integration receives it.
- **Plain language in everyday flows.** Use familiar words for tasks; reserve
  venue concepts for the technical views that need them.
- **Accessible machinery.** Keep settings, logs, identity and model context
  inspectable without crowding the main flow.
- **Useful defaults.** An empty configuration is valid. Default to authenticated
  loopback access and offer the echo bot when no model key is available.
- **Learn without obscuring authority.** Skills and memory help an assistant
  work; permissions must be enforced independently of its instructions.

The product is **Tau** (τ, two times π). The repository, Java packages,
build artefact and default data directory use `tau`. Configured venue and
assistant names are independent of the product name. Existing operation
addresses remain usable so stored calls can migrate individually
([ARCHITECTURE.md](ARCHITECTURE.md#operation-addresses)).

## Language and presentation

Prefer “your assistant”, “your name”, “memory” and “starting up”. An error
should explain the failed action and a useful next step; put diagnostic detail
in the logs or an expandable view. `tau.ui.Problems` does this for every
failure it is given: what happened, what to try, and where its log line is,
with the raw text behind *Details*. A refusal names only the refused ability
and resource, never the caller's other rights, and anything shaped like a key
is masked. The common model failures each have a line of their own: a
conversation too long for the model, a reply it declined, left empty or sent
in a form Covia couldn't read, a provider or Ollama out of reach, a provider
that didn't answer in time, a connection that dropped, a model that stopped
sending anything, a model the provider no longer has, and one Ollama hasn't pulled. They,
and a refusal, are recognised by the code and reason Covia records with the
failure, or where it records none by Covia's own wording (its "Capability denied"
and other "denied" messages for a refusal), since a provider's words vary. A
refusal by a rule on the resource says so, since no permission lifts it. A
paid-plan refusal reads in the chat card's words and in the calm style,
wherever it shows ([PLAN.md](PLAN.md#when-a-request-fails)). Raw
exception text never goes into a chat, a dialog, or a toast by itself; the words Tau's own checks write for the owner ("That name is already
in use.") are shown as written. Text the owner reads, from a dialog to the
comments in a new `config.json`, is in British English and joins its clauses
with commas, colons, semicolons, and full stops, never a dash, and a list
of three or more takes a comma before its last *and* or *or*.

Settings pages show controls, not introductory essays. Place an explanation
beside the control it explains. Keep a visible warning when someone needs to
understand a consequence before acting; fold one-time setup instructions away.
Use grouping, labels and icons to make choices legible rather than adding
more tiles or banners.

Everyday text uses two sizes, body and small; headings use lead, section and
title, and the largest, display, is for onboarding only. Drawn marks keep
their own sizes. Colour has one meaning each: green for what is good or
done, amber (with a lock or an hourglass) for what needs the owner or isn't
available, red for danger and failure, sky for actions, and grey for hints
only. Pop-up text wraps no wider than 440 (`Dialogs`) and is narrowed a
little when its last line would hold one word.

A screen is built from things, not from lines of text. A card is a raised
surface: lit from above, with a faint edge that gives it a shape on the
page. A row that stands for a thing leads with its mark: an icon on a small
neutral tile, never coloured by what it stands for, or a badge in the tone of
its status. A status in a list is a pill in its tone, and a list of what
something may do leads each line with a check, or with the hourglass where
it asks first. The looks live in `Card`, `IconTile`, `Badge`, `StatusLabel`
and `Readout`, so a screen gets them by using the component.

A page that shows one thing the owner has opened, such as a skill, shows its
structure and not a paragraph about it, and is put together from the same
parts as every other such page:

| Part | Component | Use it for |
|---|---|---|
| The way here | the breadcrumbs, by being a `NavPage` ([NAVIGATION.md](NAVIGATION.md)) | every level the owner can open, so each has an address and a way back |
| What this is | `PageHeader` | the thing's mark, its name, and a quiet line saying where it is kept |
| What it amounts to | `StatTile`, side by side | two to four figures or states worth seeing before anything is read |
| Something it is set to | `SettingCard` | a setting in words, with the button that changes it; what came of the change is said on it. Long text is changed on the card itself (`edit`), in a box as long as the text, so the page is all that scrolls |
| A part of it | `Section` | a heading, how many it holds, and its lines; what the heading means goes on its tooltip |
| Something inside it | `OpenRow` | a row that opens the thing it names: mark, name, one line, a few figures |

Names are plain words where Tau knows them ("Your skills"), with the path or
identifier as the quiet second line. Long text is the last thing on a page,
or behind a row that opens it.

Anything that acts is a button and looks like one. Words that are pressed are
only those that show or hide more in place. A list folded behind such words is
one the owner can do without: a fault, a warning or what an agent may do in
sum stays in view.

What the owner may change, they change on its page, where it is shown:

- The page keeps no copy. It shows the value the venue keeps and follows it;
  an edit is one write of that value, made as the owner through the venue's
  own operation, and the page then shows what the venue kept.
- Whether a change is allowed is the venue's to say, by its ordinary
  permission checks. Tau offers the change where it expects a yes and shows
  the venue's refusal, in the venue's words, where it gets a no. It never
  writes round a check.
- A save says no when the value changed while the owner was typing, and
  keeps what they typed. A page being edited is left as it is while the
  value is read again under it.
- What Tau ships is replaced on upgrade, so it is not edited in place: the
  page offers a copy that is the owner's.

How an agent behaves, and how the screens do, is the owner's to decide. What Tau
ships, in a skill, an agent's setup or a setting, is a default:

- The owner can change it on its page, and an agent can change it at their word.
- A change is theirs until they undo it. No start, update or repair puts Tau's
  back, and what they left alone goes on following Tau.
- Where theirs differs from Tau's, the page says so and offers Tau's again.
- What stays fixed protects the owner: a stored key's value is never shown to an
  agent, no agent widens its own permissions or drops its own approvals, and
  only the owner's press opens a link or copies text for them.

## Controls and navigation

Choose a button by what it does. The shared controls in `ui/components`
take their looks from `Styles` and `FlatLaf.properties`, so the same choice
follows the theme wherever it appears.

| What the owner does | How it looks |
|---|---|
| Follows the main action, such as Save or Continue | One filled primary button, with secondary choices beside it |
| Starts a chat or adds an item at the head of a list | A tinted button with an icon |
| Opens another page or acts on an item, such as Show in Jobs | A small outlined action |
| Removes or ends something, such as Revoke or Sign out | The same outline with a red edge and red text |
| Follows a link to a web page or document | Underlined text in the accent |
| Reveals more in place, such as Show more or Show the list | Quiet accent text without an underline |
| Filters the current view | A toolbar toggle with a tint while selected |

Ordinary actions in `Buttons` take keyboard focus and fire on release. A
`PressButton` responds on press, and a click on it leaves focus where it is.
Both use the same outline for the same action. The sidebar, Settings sections and
chat lists mark the selected row with the same accent bar.

A scrollbar's thumb is the only sign that a list goes on, so it shows at rest, at
3:1 on whatever it scrolls over, and stronger under the pointer
(`LAF.installDerived`). A screen does not colour its own.

Everything a click does, the keyboard does too. Tab reaches a control,
Enter or Space presses it, and Shift F10 or the menu key opens the menu a
right-click on it would (`Keys.onMenu`). A focus ring shows where the keyboard is,
and only while it is in use. A column of rows, such as the sidebar or the
chats, is one stop for Tab, and the arrow keys move within it (`RowKeys`). A
control that shows only an icon takes its spoken name from its tooltip, so
give every one a tooltip. A field takes its spoken name from the label
`addField` gives it, also when it stands inside a panel or a scroll pane as its
only input; elsewhere, set one. Something drawn, such as a figure
that opens a page, gets its keys from `Keys.onPress`. A form in a dialog
opens with the cursor in the field at fault, else in its first field unless it
starts with a tick box or a button, and Escape closes the dialog. Choosing Home
or an agent puts it in the message box, once the box speaks to that agent.
Until it does, nothing is sent: the message stays in the box for the owner to
send (`ChatBindings`), so it only ever reaches the agent named on screen.

The [breadcrumbs](NAVIGATION.md) draw every name alike, so going further in
only adds to the end of the path. A tab changes the page. A filter changes
what the page shows and leaves Back and the path alone.

## Showing the same item on different screens

Use the acting principal's lattice component as the source. A visible view
[watches](WATCHER.md) the component it shows. A list can watch one index
and draw its rows from that value. A detail view follows the individual
record. Keep the name and status consistent wherever the item appears.
The same [job](JOBS.md#the-detail), for example, has the same status in
Jobs, Record and Schedule even though the surrounding rows show different facts.

Choose the facts and layout for the task. Reuse the part that represents
the item or acts on it. `DetailRows` provides selectable fields, Copy and
Open for a detail view. `EntityLink` binds an action to the record so a
button and a menu item can share it. A chat needs both agent and session,
a room needs its name and a skill needs its full lattice path. Leave an
incomplete reference as text. Following a reference never runs an operation.

Open the item by its stable identifier through the [navigator](NAVIGATION.md).
Names, formatted times and shortened identifiers help someone recognise an
item. They can coincide, so keep the full identifier for the action. When
several records match, offer a choice. Drop the old view's links and
pending updates when the principal changes.

## Identity and first use

The owner chooses a display name. Renaming it must not change the principal
that owns their data ([IDENTITY.md](IDENTITY.md)). First run establishes the
vault and recovery phrase before chat. Returning users unlock and reach a
clean Home chat; saved conversations remain available
([ONBOARDING.md](ONBOARDING.md)).

## The assistant

Keep identity, runtime facts and working methods separate: the system prompt
defines the role, per-turn context supplies current facts, and skills supply
task-specific methods. Memory holds useful preferences and decisions rather
than duplicating the conversation archive ([SKILLS.md](SKILLS.md)).

The assistant can author skills and work on Tau's source through Claude Code.
Changes should be bounded, reviewable and tested. A new build takes effect
only when the owner, or Odin on their behalf, relaunches into it
([SELF_IMPROVEMENT.md](SELF_IMPROVEMENT.md)). Requests for decisions belong in
the [Inbox](INBOX.md); exposing a tool through a skill does not itself require
or establish approval.

A reply may say it did something only when a step backs it. When a reply
claims an act that changes something outside the conversation ("I've sent
it", "the meeting has been booked") and no tool in that turn succeeded, the
chat shows the reply as written with a quiet "Unverified" note under it, so
the owner checks before relying on it (`ClaimCheck`). A turn that stopped to
wait for the owner in the Inbox gets no such note: its step shows *Waiting
for you*, in amber with an hourglass, never a red *Failed*, since Tau knows
the wait from its own refusal's opening words. Once the owner answers and
Tau carries the chat on with the line saying what they chose, the step shows
that answer instead: *Approved* or *Allowed* in green, *Declined* or
*Blocked* in red. Each such line answers the earliest step still waiting
(`WaitAnswers`). Any successful tool
step in the turn counts as backing, since the check cannot tell which tool
would have done the act. The exchanges the venue makes itself, recorded as
tool steps though the agent did nothing, do not: context deliveries
(`pinned_context`, `loaded_context`), which come on a chat's first turn and
after its pinned memory changes, and the names the venue gives earlier jobs'
outcomes in the model's prompt (`get_job_results`, `tool_call_outcome`). A call
that outlives its time limit is a failed step reading "still running"; its
outcome arrives later as a user turn the venue marks `toolOutcome`, and the chat
shows it as a step of the reply it leads to, named by the tool, Done when the
job completed and Failed otherwise (`SessionHistory.lateOutcome`). Only a
completed one backs a claim. The earlier step that read "still running" then
reads Finished later, greyed, with the outcome inside, so nothing reads as
running once it has finished and Done or Failed shows only once, under the
reply it led to. It backs nothing in its own turn, whose reply was written
before the job ended.
A reply that broke off part way shows what had arrived with a quiet
"Interrupted" note under it, from the mark the venue keeps on that turn
(`interrupted`), so half an answer is never taken for a whole one.
A step the owner stopped reads *Stopped*, greyed with a square, never a red
*Failed*, since stopping was their own choice: Tau stops the call with a
reason of its own (`LiveTurn.STOP_REASON`), the venue returns that reason as
the call's result, and Tau knows the stop by it. Its tooltip says the
assistant went on without its result, and it backs nothing.
A step where the chat's agent asked another of the owner's agents names its
own state in its pill, apart from the asked agent's state now: done, it reads
*Answered Tau*, naming the agent that asked, so it never contradicts the
sidebar when that agent has since asked the owner something and is waiting.
The venue's own exchanges (`SessionHistory.VENUE_DELIVERIES`) are not the
agent's work, so the chat folds them away as steps from Home: a reply's opened
steps end with "2 steps from Home · Show", which shows them greyed with a
Home tag, and the palette's "Steps from Home: show or hide" (Ctrl+Shift+. or ⇧⌘.) shows them in every
reply, including one with no steps of its own, and is remembered on this
computer (`HomeSteps`). Context → Raw shows every stored turn as it is.
