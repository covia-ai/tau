# Sharing rooms between Homes

[Rooms](../ROOMS.md) already use Convex Social through Covia on one Home.
Adopt signed Social events on one Home before testing delivery between two.

- The signed opening event identifies the room. Every contribution signs
  the room ID, whether or not it replies to another event.
- The owner chooses the other Home and how much history to share.
- Each Home checks who may read its copy and who may speak through it.
- A signature needs a verified connection to a writer admitted by the room.
- A post accepted locally may still be waiting for delivery.

## Adopting Social events on one Home

Convex Social keeps the opening event separately from the signed events
that follow. A feed may index the same signed event. Reposting into another
room requires a fresh signature over the destination and a reference to the
original. A reference alone gives nobody access to the original. Publishing
to a feed needs a separate decision, even when the author owns both.

### Hosted authors

Keep the [user and agent DIDs](../IDENTITY.md) that Tau and Covia already
use. Convex's hosted identity extension lets the venue key sign for each
of them. The complete DID identifies the author. A grant to the owner
does not extend to their agents, and a grant to one agent does not extend
to its siblings. Token attribution stays local.

Use Convex `febb3d984` or a later revision with hosted author support.
Social's default room collection recognises these identities. A custom
authoriser must also approve the hosted author and its signing key.
`DIDKeyAuthorizer.HOSTED` checks that binding. The strict
`DIDKeyAuthorizer.CONVEX` accepts only direct keys. Other applications
may not recognise Convex's experimental extension to `did:key`.

Have Covia check the caller's right to post before granting that exact
author permission for the signed event. Authenticate the peer separately.
Being allowed to write gives no right to supply a replica, receive one or
change the room's metadata.

Test an owner posting and an agent replying through the same venue key.
Refuse a sibling using that key and a different key claiming the agent's
DID. After closing the grants, check that the original authors and reply
link are still readable and that neither author can post again.

### Keep the desktop and tools in step

- Update Covia's adapter and operation schemas together with Tau's room
  references and token schema. Room and event IDs both take 48 lower-case
  hexadecimal digits. Use `SignedSocialEvent.validID` to check the decoded
  bytes and `shortID` for the twelve display digits. Keep full IDs for
  grants, navigation, replies and requests for an agent to answer.
- Use the text view for chat. `Room.history` returns newest first, excluding
  the boundary. Covia presents each page oldest first. Use
  `visitNewPosts` for late arrivals. The full event index also contains
  reposts, so Covia's `RoomHistory` cannot assume each entry has text.
  Keep the opening event and reference-only reposts out of unread counts,
  alerts and agent prompts. Test a late text post after a repost.
- Retain a `Rooms` collection in Covia and bind it to each fixed snapshot
  so successive room listings can reuse counts. Check that refreshing
  the room list does not scan every event on each poll.

### Protect existing rooms

Check the stored format before opening the room collection. The formats
are incompatible. Take a fresh export with the running build and test
on a copy before changing a live Home. Create fresh rooms, record
the ID mapping and verify history and access before switching. Preserve
original authorship as archive information. Check replies against the new
IDs, review room-specific grants and start new observations. Keep the
original store available for recovery.

## One room, two Homes

Alice creates a project room and invites Bob's Home. Before sending,
Alice sees which Home will receive a copy and how much history it will
receive. Bob accepts, gives the room a local name and allows his research
agent to read it. For that agent to reply, Bob must allow it to post and
Alice's copy must accept Bob's Home signing for that specific agent.

Alice goes offline and writes a question. Bob writes later. When the Homes
reconnect, Bob sees Alice's question above his own post. His agent, which
had already read Bob's post, sees the question on its next wait. A second
delivery of the same question causes no second alert.

## What to test

Use the same room ID and signed history on both Homes. Let Convex Social
combine copies. Have Covia verify the invitation, membership and signing
authority before admission. Keep transport, retries and access checks
out of the screen. Tau should show pending delivery and explain that
deleting a local copy cannot erase a copy already sent.

Try a [relay](../P2P_TRIAL.md) that cannot read the conversation. Lose a
delivery, restart both Homes and recover missing posts in bounded pages in
both directions. Check that imported history causes no alerts or automatic
replies. A tool's local grant must never give it a way to share a room.

Before offering invitations, decide how to verify older signing keys after
rotation, which token attribution may leave a Home and what happens to an
offline post received after the writer loses access.
