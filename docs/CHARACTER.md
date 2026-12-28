# The τ character

The character is Tau's figure beside your work: a few signed poses and the
eyes that move over them, played by a small Swing player. Its art is in this
repository's `character/` directory, every build lays it beside the jar, and
a copy of Tau that finds no pack shows the τ glyph in every place the
character would stand.

- **The art is a pack beside the app.** A pack of images is found at run time: named, added by the owner, or bundled beside the jar by every build; without one, everything falls back to the τ glyph, and nothing else changes.
- **Signed poses only.** Poses are crossfaded, never rotated or re-drawn; the eyes are their own layer, so they can look, squash, and blink.
- **Motion reports a fact.** The figure changes because Tau's work did: a request arrives, the model thinks, a tool runs, another agent is asked, something waits on you.
- **Few places, and never in some.** Chats, the sidebar status, first launch, greeting empty states, and About; never the Record, the Vault, the Constellation, Rooms, agent rows or profiles, refusals, or errors.
- **Reduced motion is honoured.** The system's setting, the Motion choice in Settings, or `tau.motion` holds a still pose per beat.

## The art and the switch

The pack is a directory holding `character.json` and its images: per pose a
transparent square base and, where the eyes move, one screen-blend sprite per
eye with its box as fractions of the frame. Every image the index names is a
plain file name in the pack's own directory; an index that names a path, a
drive, a network name, or `..` is refused before anything is opened. An image
larger than 2048 px a side is refused from its header, before it is decoded.

Tau reads the directory named by the system property `tau.character.dir`, or
else the environment variable `TAU_CHARACTER_DIR`. With neither, it reads the
pack in the data folder's `character/` directory (`~/.tau/character/` by
default) when that holds a `character.json`, and else the pack bundled in a
`character/` directory beside the jar Tau runs from, as every build lays it. A pack that is named wins even
when it can't be read, so naming one is never silently overridden; a value
that is no usable path (a quoted Windows path, say) names nothing, and the log
says so once. With no pack, or with one that is missing, unreadable, refused,
or has no rest pose, `CharacterArt` is empty and every slot shows the τ glyph
(the plain τ in the greeting places, the brand τ in About and on first
launch). A pose the pack lacks, or whose image can't be read, falls back the
same way. Images are decoded the first time a pose shows. The resting one, which
the sidebar shows, is read on a thread of its own while the window is made.

**Settings → Theme → Add character pack…** puts a pack into the data folder:
choose the pack's folder, or a zip of it, either holding the pack itself or one
directory that does. `CharacterPacks` takes only the pack's own files (plain
names, no subdirectories, no links, at most 64 files and 32 MB), decodes every
pose, and only then replaces the pack there; a pack that fails, or a replace
that fails, leaves the old one in place and says why. Views made after that
show the character; the ones already
on screen keep the glyph until Tau restarts, and the dialog says so. While the
property or the environment names a pack, that one stays in use and the
dialog says that too. Uninstalling Tau leaves the data folder, and so the
pack, where it is.

## Builds

The art is kept in `character/`: `character.json`, its images, and
`NOTICE.md`. The art is © Covia Labs Pte. Ltd., all rights reserved, and is
not covered by the repository's EPL-2.0 licence; the notice says what it
may be used for.

`mvn package` copies the pack beside the jar, to `target/character/`, so
`java -jar target/tau.jar` shows the character. `packaging/package.sh image`
lays it in the application image beside `tau.jar`, so every installer
carries it; `TAU_CHARACTER_PACK` names another pack to lay there instead.
Only `character.json` and its images are copied, and the jar holds none of
them. The installed app's `--self-test` decodes every pose of the pack it
finds, and the end-to-end check requires it
([ARCHITECTURE.md](ARCHITECTURE.md#packaging)). A pack the owner adds still
wins over the bundled one.

Tau run from its classes, as the tests and the screenshot harness run it,
has no jar to look beside, and shows the glyph; the tests make stand-in
shapes of their own where they need art. To see the character there, name
the pack: `TAU_CHARACTER_DIR=character`.

The art's images are on `packaging/allowed-images.txt`, so a change to them,
like any image added to this repository, is a deliberate, reviewed one.
Keep the file names that `character.json` names, every name plain (no
paths), and every image at most 2048 px a side.

## Beats and poses

`Presence` maps each beat to what shows: rest for ready, working, and asking
an agent, with the eyes on the work or on the agent; the chin glove for
thinking; the clasp for waiting on you, with the floor glow warm, and for a
timed-out task; the asleep pose for a long idle; rest with the eyes squashed
and one hop for done; the excited pose and its jump for a milestone only.
Paused, cancelled, failed, refused, offline, and locked have no pose: the
glyph and a calm badge carry them.

A request coming in plays the catch: one spark flies in from your message and
the figure crossfades to the clasp and back. Each agent asked gets one spark
out to the step line, and none comes back; nothing flies when Tau hands back.
`LiveTurn` gives the turn's phase from the venue's agent events, so the figure
follows what really happened.

## Sizes and motion

Below 32 px only the glyph shows. The 32 px sidebar figure crossfades and
blinks, nothing more. From 96 px the eyes move, the figure breathes, and the
hop and jump play; from 128 px it floats too. Tau draws its own floor shadow,
which narrows as the figure rises.

`Motion` is Full, Reduced, or Off: the system property `tau.motion` wins,
then the owner's choice in *Settings → Theme → Motion* (kept as `ui.motion`
in `prefs.properties`) unless it is *Match the system*, then the operating
system's own setting where it can be read, else Full. The system's setting is
read in the background, the first time it is needed and again whenever *Match
the system* is chosen; until it is in, the level is Full. The player reads the
level on every frame, so a change shows from the next one.
Reduced keeps the crossfade and nothing else (no breathing, blinks, hops, or
sparks); Off swaps stills. The player's timer runs only while its view is
showing and something moves, and the loops stop a minute after the last beat.

## Where it shows

| Place | Size | Plays |
|---|---|---|
| Chats, beside the step line while a reply runs | 96 px | every beat of the turn |
| Sidebar status, there only while decisions wait for you | 32 px (the glyph when collapsed or on a quiet screen) | the clasp: crossfade and blink |
| First launch, Welcome and Finish | 176 px | the welcoming pose |
| Greeting empty states (an empty chat, the Inbox, the Feed, no skills) | 104 px | rest |
| About | 160 px | rest |

Nothing else makes the character; a test holds the list. Notifications are
still images.

## Known limits

- The eyes look towards the step line and the agent asked, not at exact things on screen, and there is no listening beat while you type.
- Finished steps land in place in the chip; there is no Record count in the window to go up.
