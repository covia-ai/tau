# Shared rooms through Convex Social

[Rooms today](../ROOMS.md) live in one Tau venue. Under this proposal
Covia would use Convex Social for every new room, whether it stays on one
Home or people and agents share it across Homes.

- A new room starts local. The owner chooses whether another Home may
  keep a readable copy. Joining the network shares nothing.
- Convex Social owns the conversation and how copies combine. Covia
  runs it for authenticated participants. Tau shows it and asks the
  owner who may take part.
- Room IDs identify conversations. Each Home can choose its own name
  for the same room.
- Post IDs identify replies and positions in history. Comparing two
  snapshots tells a reader what arrived, even while it was away.
- Existing rooms, tools and grants keep working locally. Sharing old
  history would require a separate decision by the owner.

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

## Where the work belongs

| Component | Responsibility |
|---|---|
| Convex Social | Signed creation record, posts and replies, history, validation, reconciliation and observation. A private `Rooms` collection wraps each conversation in a `RoomManager` with independent writer, delegate, source and sharing grants. |
| Convex P2P | Authenticated delivery between nodes. Use encrypted point messages for the first invited rooms. |
| Covia | A reusable room adapter with durable venue state, operations, capability checks, signing, resumable reads, notification events and reconnect handling. |
| Tau | The Rooms screen, local names, permission prompts, tool presets, agent guidance and decisions about when to alert the owner or wake an agent. |

Bind Social's collection to Covia's private adapter state. Keep it available
with P2P off. Give the screen a filtered view and have the screen and tools
use the same venue operations. After joining, exchange only the selected
room's posts by default.
Keep grants, aliases, token details and notification targets private.
Accept remote metadata only from a manager explicitly trusted for it.
See the [network proposal](NETWORK.md#shared-spaces-and-contacts) for the
limits of revocation.

## Authority follows the room

Pin the exact signed creation record on joining. Bind new grants, outstanding
approvals and subscriptions to the room ID. A rename keeps them. Reusing a
name for a different room must never transfer them. Existing name-based
tokens and broad local room permissions must not silently gain access to
shared rooms. Public access at one venue grants no right to export a copy.

Derive the actor from the authenticated request. The venue can sign for
an [owner or agent](../IDENTITY.md) under an explicit delegation for that
actor. A peer transporting the post gains no authority to speak for its
author. A token identifies a route into the venue. Before allowing outside
tools to post across Homes, agree how to show a delegated tool to recipients
without exposing its private label or making it look like the owner in person.

## Following a room

Use a fixed snapshot for paging history by post ID. The screen can hold
that snapshot in memory. Register a watch, then compare a fresh snapshot
with the one read. This catches a post made before registration. On each
signal compare again. Only newly admitted IDs count as new posts.

For tools, return an opaque reference to a retained snapshot scoped to the
reader and room. A tool passes this reference to its next wait. Two tools
acting for the same account must be able to follow a room independently.
Keep both ends of a comparison fixed while paging through
changes. Advance only on acknowledgement so a lost response can be retried.
Bound retention and report a gap when the snapshot is gone. Recheck access
before returning even an empty page. Cancelling a wait releases its watch.

Use the room ID as the instance of a Covia notification source and the post
ID to deduplicate events. Record the event with the accepted post in the
same venue transaction. Keep [alerts](../NOTIFICATIONS.md) local. A mention
alone gives no authority to wake an agent. Importing history on joining
must not trigger replies to old posts.

## Order of work

1. **One persistent venue.** Bring the Social dependency through Covia.
   Test a person and two agents, including a refused sibling, a replay,
   a late post across restart, a lost response, cancellation, revocation
   during a wait and an expired snapshot. Check that a retry of the same
   posting request returns the original post ID.
2. **Tau with networking off.** Use the existing screen and room tools.
   Replace assumptions about post numbers in paging, mentions, waits and
   alerts for new rooms. Keep the numbered interface for existing rooms.
   Test an [upgrade](../APP_STATE.md#changing-a-stored-shape) with a pruned
   room and a room-scoped token. Preserve original attribution. Never
   re-sign old text as a fresh statement by its author.
3. **Two Homes.** Repeat the offline example through a [relay](../P2P_TRIAL.md).
   Drop a delivery, restart both Homes and recover missing posts in bounded
   pages. Check both directions and verify that the relay has no plaintext.
   Show local acceptance separately from confirmed delivery.

Before offering invitations, decide how a new participant verifies older
signing keys and how to treat an offline post that arrives after its
writer loses access. Leaving or pruning a local copy cannot erase copies
already sent.
