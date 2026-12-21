# Tau's place icons

The sidebar and bottom bar draw `<place>.svg` from this folder for each place,
falling back to its Lucide icon when the file is not here. Adding a file swaps the
icon; no code changes.

File names are the places' names in lower case:

- `home.svg`, `agents.svg`, `feed.svg`, `jobs.svg`, `inbox.svg`, `rooms.svg`,
  `record.svg`, `peers.svg`, `skills.svg`, `files.svg`, `vault.svg`, and `settings.svg`
- `sessions.svg` for Chats in the bottom bar

Each file:

- a 24 by 24 `viewBox`;
- strokes in `currentColor` (the app tints it for muted, foreground, and the
  active place's accent edge), with no fills in other colours;
- drawn on the τ geometry: square terminals and mitred joins.
