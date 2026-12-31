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

Update Covia's Convex dependency, adapter and operation schemas together.
Room and event IDs will both take 48 lower-case hexadecimal digits. Check
the reserved bytes as well as the length. Update Tau's room references and
token schema in the same rollout. Keep the full IDs for grants, navigation,
reply targets and requests for an agent to answer.

Covia should keep exposing text posts to Tau. Exclude the opening event
and reference-only reposts from post counts, history, waits and alerts.
Test mixed events, including a late text post after a repost. Check that
refreshing the room list does not scan every event on each poll. Keep the
acting principal distinct from the signing key and local token details.

Before changing a live Home, take a fresh export with the running build and
test on a copy. The formats are incompatible. Create fresh rooms, record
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
