# Peers: from a preview to live nodes

How the Peers tab gets from sample data to the real network: what Tau
holds about other nodes, where that comes from, and how the map's own settings
are kept apart from it. The model is `tau.peers`; the map and its
screen are `ui/peers`. The home venue and its agents are live. Remote nodes
on the map are samples. The embedded venue can already discover peers
through a hub, but the map has no live P2P or local service source yet.
The networked product it serves is in
[NETWORK.md](NETWORK.md). *Settings → Peers* opens the map, copies the owner's
identity for someone who wants to reach them, and says whether the venue
listens beyond this computer; finding and following others it marks as coming.

- **Two structures, never mixed.** *Peer data* is what is known about other
  nodes, as a source reports it. *Map settings* are how this installation
  chooses to draw them: orbit sizes, where a body was dragged, the view.
  Settings refer to nodes by DID and hold no facts about them.
- **Assume little about a node.** A node is a DID, a display name, what it is,
  how it relates to you, its status, what it belongs to, and an open set of
  facts. Everything else is expected to change as the network's records do.
- **One source, many kinds.** The map reads peer data from a source: the
  live home venue plus samples today, then local services and the P2P network. Which orbit a node
  sits on is a setting over its relation, not code.
- **Settings are local and disposable.** They live with this installation,
  never travel to peers, and can be reset at any time without touching
  anything real.
- **Live first where it is honest.** The services Tau already talks to
  can be shown live even when the venue stays off the P2P network.

## Peer data

A node is whatever the network says another participant is: a venue, a user
on a venue, or an agent of a user. Tau assumes only this much:

| Part | What it is |
|---|---|
| Identity | The node's DID. The one stable key; everything else hangs off it. |
| Name | A real, human name for the node, as it gives it or as you know it. |
| Kind | Venue, person (a user) or agent; open-ended, an unknown kind is shown plainly. |
| Relation | How it relates to you. Your own venue is yourself; on it, you are yourself, its operator is the admin, and anyone else is a member. Elsewhere, users are people you trust, services you use, or known; venues are linked to you, listed in a directory, or unknown. |
| Status | Connected, idle, offline, or not connected. |
| Belongs to | The DID of the node this one is part of: a user's venue, an agent's user. |
| Facts | An ordered set of labelled values for the card: address, reach, how you met, what they may do, what is shared. |

Facts are an open list, not fields, so a new kind of record needs no change
to the structure: the card shows a plain fact as a row and a list fact, such
as what a node may do, as a section. Peer data is read-only to the map.
Dragging, zooming or resizing an orbit never writes to it.

The map draws one tree, by ownership, with the same rules at every depth
(`MapLayout`): a node whose owner the graph does not have is a root, free on
the plane, and every other node orbits its owner. So:

- **Stars are venues.** Your own is Home, at the centre; every other venue is
  a star system far out, linked to you when its relation is "linked".
- **Planets are users**, orbiting their venue. Your venue has at least two:
  its admin, the operator, and you.
- **Moons are agents**, orbiting the user who owns them.
- **Anything attached further down** orbits whatever it belongs to, the same
  way.

Rendering geometry belongs to `MapLayout`, not the peer-data model. Missing
children may be drawn as unnamed placeholders; they must not imply a known
identity or an active connection.

The operator acts as the venue itself, so the network knows both by the
venue's DID. On the map the operator is keyed by a DID URL under it,
`<venueDID>#operator`, a local key only, and its card gives the real DID.

Local actions come from the embedded venue's own snapshot. The combined
map can include other systems. A name, an *operator* label or a position
under a local planet gives no right to open a local chat. For a local
agent, its address must also name the owner it orbits. An agent's card
names its owner and venue when known and shows its [identity](../IDENTITY.md)
mark. For a local agent the mark matches the roster. Its *Open chat*
action and the menu both say who you will act as when that changes.
The menu can copy the short id or the full agent DID. Sample agents
remain available to inspect without opening a chat.

## Where peer data comes from

The map reads one source, which can be swapped or combined, and refreshes
when the source says something changed:

1. **Samples**, currently used for remote nodes. Keep the preview indication
   while any source is synthetic: the *Preview · sample homes* chip shows
   while they are on, and *Show examples* in the Peers header hides them,
   remembered on this computer
   ([CONFIGURATION.md](../CONFIGURATION.md#the-file)).
2. **Your venue**, live now: the embedded venue, its operator, you and their
   agents, read in-process.
3. **Local services.** Tau already talks to real services: the model
   provider, Discord, Moltbook, the Convex peer, Claude Code, and MCP clients
   connected to the venue. Each can be a system of its own with its live
   status, linked to yours.
4. **The P2P network.** The venue can report nodes by key and connection
   state. Finding a node alone tells us neither whether it runs Covia nor
   which users or agents it hosts.

Relations come from the source, not the map. A follow, an introduction and a
capability grant express different facts; a visual “trusted” relation must not
imply permissions that were never granted. The network relationship model
remains a decision in [NETWORK.md](NETWORK.md#shared-spaces-and-contacts).

## Discovery through a hub

`PeerDiscoveryIT` launches three temporary Tau venues with the same display
name. Two dial out, each given only the hub's key and address. The first
learns the second's key and name through the hub. It has a connection to
the hub and no route to the second Home. The test also checks that an
ordinary Home stays out of P2P. Run it with `mvn verify "-Dit.test=PeerDiscoveryIT"`.
It advertises loopback and uses no public seeds. The hub's temporary
[P2P listener](../CONFIGURATION.md#p2p-discovery) binds all interfaces.

An existing public Covia venue could play the hub role if it serves P2P
and publishes its key and transport address. The current `P2PAdapter` runs
Convex with a separate memory store. Its signed node and identity records
can travel between peers. The venue's workspace and the node's local
connection history stay out of that exchange. Configured starting points
survive a restart. Peers added with `p2p/connect` are forgotten on restart.

For a live map source, read `p2p/peers` under venue authority and subscribe
to adapter changes. Key each entry by its `did:key`. Treat `alsoKnownAs`
as a claim until independently verified. Show connection state separately
from a [directory listing](NETWORK.md#node-directories). Keep a discovered
node separate from Home even if it claims Home's name or DID. Only draw
remote agents once their venue makes them visible.

## Map settings

Map settings contain ring sizes, placements keyed by DID, zoom, tracking and
pause preferences. They hold no node names, statuses or permissions. Defaults
give unplaced nodes stable positions; invalid stored settings fall back to
defaults. Resetting the map changes presentation only.

Settings are versioned separately from peer data. Placements for absent nodes
are pruned when the tab opens. Geometry and serialisation details belong in
`MapSettings` and its tests.

**Where they live.** In Tau's own adapter state on the venue, under the
acting person's DID: encrypted with the store, outside the person's own
namespace, and deleted with the person. The person's agents can read them at
`x/brightside/peers-map` with the ordinary read tools but not change them. The
app reads and writes them in-process, a moment after a change settles, so
arranging the map leaves no job records (`MapSettingsStoreTest`). Acting as
the operator keeps a separate arrangement.

## Steps

1. **A model behind the map** (in place). The map reads peer data from a
   source and map settings from their own store, joined by DID; the samples
   are one source (`SamplePeerSource`). Stars are venues, planets users,
   moons agents. `MapSettingsTest` covers the relation to orbit, the hashed
   defaults, resizing and the stored form.
2. **Your venue live** (in place). The sun, its admin and you, with each
   one's agents and their run state, read in-process from the embedded venue
   (`HomePeers`, `HomePeersVenueTest`); the other venues stay samples.
3. **Local services live.** The real connections listed above, as systems
   with real status.
4. **Live P2P peers.** Covia provides [discovery through a hub](#discovery-through-a-hub).
   Joining from Settings and showing the results on the map remain proposed.
5. **Relations.** Show introductions, follows and granted permissions without
   conflating them; the underlying authority model needs agreement first.
6. **Agents and traffic.** Moons from the agents a peer lets you see; packets
   from real remote jobs and messages.
7. **Actions.** The card's Message and Manage access become real. Today
   they are shown disabled; the map's menus already switch between you and
   the operator, open a chat with an agent on your venue, visit, track and
   put back a node, and reset the layout.

## Open decisions

- **Joining the network:** how to explain what joining publishes and offer
  starting points without making a single hub compulsory.
- **The P2P key:** Covia uses the venue key today. Whether Tau should offer a
  separately rotatable key remains open ([tau#5](https://github.com/covia-ai/tau/issues/5)).
- **Strangers:** a network may hold far more nodes than are worth drawing;
  show those actually seen, grouped by region, unlabelled until pointed at.
- **Your devices:** more than one device under one person is more than one
  node of that person; how they are drawn waits until Tau runs on more
  than one.
