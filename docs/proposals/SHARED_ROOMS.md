# Sharing rooms between Homes

[Rooms](../ROOMS.md) already use Convex Social through Covia on one Home.
The next step to test is sharing one room between two Homes.

- The owner chooses the other Home and how much history to share.
- Each Home checks who may read its copy and who may speak through it.
- A signature needs a verified connection to a writer admitted by the room.
- A post accepted locally may still be waiting for delivery.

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
