# Peers: from a preview to live nodes

The Peers map shows Home, its users, their agents and your saved peers.
If the venue has
[joined the P2P network](../CONFIGURATION.md#p2p-discovery), the map also
shows connected peers and configured starting points. *Discover* includes other known nodes for this
visit. Their advertised agents appear where Covia supports that ([not in its `develop` yet](../CONFIGURATION.md#p2p-discovery)). *Show services*
adds the owner's configured MCP servers and trusted websites.
*Show examples* adds sample homes. Both optional layers start hidden. [Agent requests](NETWORK.md#from-discovery-to-an-agent-request)
work in a local experiment. Starting one from a map card, directories
and following remain proposals.
The model is `tau.peers` and the screen is in `ui/peers`. *Settings → Peers*
opens the map, copies the owner's identity and says where the venue's
web API listens.

- **Two structures, never mixed.** *Peer data* is what is known about other
  nodes, as a source reports it. *Map settings* are how this installation
  chooses to draw them: orbit sizes, where a body was dragged, the view.
  Settings refer to nodes by map key and hold no facts about them.
- **Assume little about a node.** A node has a reference, a display name, what it is,
  how it relates to you, its status, what it belongs to, and an open set of
  facts. Everything else is expected to change as the network's records do.
- **One source, many kinds.** The map combines the embedded venue, P2P
  peers, configured services and optional examples. A node's relation determines its orbit.
- **Settings are local and disposable.** They live with this installation,
  never travel to peers, and can be reset at any time without touching
  anything real.
- **Separate configuration from reachability.** A service can be shown
  even when the venue stays off the P2P network. Its last test describes
  that test alone.

## Peer data

A Tau node (`tau.peers.Node`) is the map's view of an entity. The source
keeps the underlying record and decides which facts to expose. This lets a
website and a lattice peer use the same selection, card and menu without
requiring the website to run any network protocol beyond the web.

| Part | What it is |
|---|---|
| Reference | Stable map key, plus the identifier the person can inspect and copy and its label. |
| Name | A real, human name for the node, as it gives it or as you know it. |
| Kind | Peer, venue, person, agent, MCP server or website. An unknown kind is shown plainly. |
| Relation | How it relates to you. Your own venue is yourself; on it, you are yourself, its operator is the admin, and anyone else is a member. Elsewhere, users are people you trust, services you use, or known; venues are linked to you, listed in a directory, or unknown. |
| Status | Connected, idle, offline, not connected or configured. |
| Belongs to | The map key of the parent, for example a user's venue or an agent's user. |
| Facts | An ordered set of labelled values for the card: address, reach, how you met, what they may do, what is shared. |

Facts are an open list, not fields, so a new kind of record needs no change
to the structure: the card shows a plain fact as a row and a list fact, such
as what a node may do, as a section. Peer data is read-only to the map.
Dragging, zooming or resizing an orbit never writes to it.

The map draws one tree, by ownership, with the same rules at every depth
(`MapLayout`): a node whose owner the graph does not have is a root, free on
the plane, and every other node orbits its owner. So:

- **Stars are venues, P2P nodes or services.** Your own venue is Home, at the centre. Every other venue is
  a star system far out, linked to you when its relation is "linked".
- **Planets are users**, orbiting their venue. Your venue has at least two:
  its admin, the operator, and you.
- **Agents** orbit their user at Home. An advertised agent orbits the peer
  offering it, which is all the map can establish from the signed record.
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

1. **Samples** use `did:example` identifiers. Each sample's card marks it as an example.
   *Show examples* in the Peers header reveals them, remembered on this computer
   ([CONFIGURATION.md](../CONFIGURATION.md#the-file)).
2. **Your venue**, live now: the embedded venue, its operator, you and their
   agents, read in-process.
3. **Configured services.** The optional [services layer](#configured-services)
   reads the owner's MCP server records and domains trusted for web reading.
4. **The P2P network.** The venue reports nodes by key and connection
   state. A peer may also publish specific agent addresses. Its other users
   and agents stay out of the map.

Relations come from the source, not the map. A follow, an introduction and a
capability grant express different facts; a visual “trusted” relation must not
imply permissions that were never granted. The network relationship model
remains a decision in [NETWORK.md](NETWORK.md#shared-spaces-and-contacts).

## Configured services

*Show services* is off by default. Turning it on or returning to the map
reads local records for the named owner. The operator sees none of the
owner's services. The map makes no requests to servers or websites.
It shows up to 64 service stars, MCP servers ordered by their local names
then websites by domain. The overview lists the first four and gives the
total when the map reaches its limit.

`ServicePeers` projects a server's label, local name, last test result and
tool counts. It omits the URL, token reference and tool definitions.
Websites come from the trusted sites list, only for entries that pass
Tau's domain checks. An MCP server and a website at the same host remain
distinct. Each offers its own copy action. A service key combines its kind
with a hash of the owner's DID and the local server name or normalised
domain. This keeps the literal service identifiers out of stored positions.

To add a kind, project the entity into a `Node` with a stable
`Node.Reference`, supply the nodes through a `PeerSource` and use a
`PeerLayer` for a group whose visibility the owner controls. Layout follows
the map key and parent. Any domain action still needs its source's own
identity and permission checks.

## Discovery through a hub

`PeerDiscoveryIT` launches three temporary Tau venues with the same display
name. Two dial out, each given only the hub's key and address. The first
learns the second's key and name through the hub. It has a connection to
the hub and no direct connection to the second Home. The test also checks that an
ordinary Home stays out of P2P. Run it with `mvn verify "-Dit.test=PeerDiscoveryIT"`.
It advertises loopback and uses no public seeds. The hub's temporary
[P2P listener](../CONFIGURATION.md#p2p-discovery) binds all interfaces.

An existing public Covia venue could play the hub role if it serves P2P
and publishes its key and transport address. The current `P2PAdapter` runs
Convex with a separate memory store. Its signed node and identity records
can travel between peers. The venue's workspace and the node's local
connection history stay out of that exchange. Configured starting points
survive a restart. Peers added with `p2p/connect` are forgotten on restart.

While the screen is showing, `P2PSource` subscribes to the adapter before
reading with the venue's authority. Where Covia supplies the separate
reads, the default view and *Saved peers* use `v/ops/p2p/connections`. Other filters use
`v/ops/p2p/discover`. Tau follows the exclusive `after` cursors through
the Home's signed records while the same view is wanted. It filters those
records locally and reuses them for searches until a refresh or peer
change. No query text or personal labels go to the adapter. The older
`v/ops/p2p/peers` supplies the data when the requested operation is absent.
A failed read shows as unavailable.

A single background reader combines bursts of events and checks the
adapter registry version each second so a change of configuration with no peers still reaches the
screen. Hiding the screen stops the reader and releases its subscription.
These reads leave no job records. Browsing never joins or dials.

**Connecting.** A starting point stays visible by its configured TCP address
even before the first signed record arrives. The card distinguishes that
address from TCP addresses advertised by the node. *Copy P2P address* and
*Connect…* use the configured address, which is changed in the
configuration. For any other peer you enter the address its operator gave
you. Those the node advertises are only listed.

On a joined Home, confirming *Connect…* runs `v/ops/p2p/connect` as the
Home operator with the selected `did:key` and the address you reviewed.
Covia checks the peer's key. The card waits up to 15 seconds for
confirmation. If Home hasn't reached the peer by then, it cancels the job and
says so. Covia then stops dialling that address for this attempt. It may still dial it
as a starting point, for another *Connect…* that finished or is waiting, or
because the peer's own record advertises it. A peer that finished connecting is redialled until the node stops. A node with a different key also shows as
no confirmation. The command leaves the starting points and your personal
directory unchanged. A TCP endpoint doesn't establish a web URL or permission to invoke remote operations.

Each peer is keyed by its `did:key`. A name can arrive later, and may
duplicate Home's. The map ignores claimed aliases and shows the key,
connection status and route on the card. A node offering to forward
messages and a node naming an intermediary are separate claims. Neither
guarantees delivery. Discovery gives no access
or [directory listing](NETWORK.md#node-directories).

**Names and controls.** A peer's label shows your local name first,
then its advertised name, then the configured address or *Unnamed peer*. Two peers can share a name.
Select one to check its type, fingerprint, node ID, connection and
route. The card and right-click menu share the same actions bound to
that node key. *Remove from map* hides it and its agents for the acting
person on this computer, before the drawing limit. *Discover → Removed
from map* lists removed peers for restoration. Older removals stored
only as hashes need the peer to be known again, or *Restore all to map*.
[Visibility preferences](../CONFIGURATION.md#p2p-discovery) survive
restarts independently of layout resets. They never change a route, a
published identity or an access decision.

**Personal directory.** *Save peer…* keeps the key and an optional name.
*Edit local name…* changes that override. Clearing it follows the advertised
name again. The card keeps a different advertised name visible and search
matches both. Saved peers without a connection stay grey, even when the
Home has left the network. *Forget peer…* clears the saved key and name
without reversing a removal. See [node directories](NETWORK.md#node-directories)
for storage and access. While the map is open, a [watcher](../WATCHER.md)
checks the acting principal's saved list for changes through Covia operations.
It reads the local adapter without jobs or a P2P subscription to private data.

An agent marked *Advertised* is a claim by that node. Its map key combines
the node key and the full agent address, so another peer advertising the
same address gets its own entry. A remote entry can never open a local
chat. Withdrawing the offer removes the agent when the updated identity
arrives. An offer is visible only while its parent is on the map.

**Visibility and reachability.** Only an authenticated connection reported by
Covia counts as live. A signed record can outlast the process that sent it.
*Discover* searches the local registry by name or node ID. The relay filters
distinguish peers offering to forward messages from peers that name points
of presence. When Covia supplies `pointsOfPresence`, the card shows the
node IDs it lists. *Who lists this node?* searches those declarations for
the selected key, matching exactly. It can find peers with a direct
connection too. The results describe the publishers' claims. They cannot
show which nodes a hub recommends, currently reaches or forwards for.

The overview offers the first four peers. *Whole map* includes up to 64
matching nodes, connected ones first and then ordered by key. Search
and filtering run before this limit. The overview gives the matching total.
The limit bounds the cost of comparing each pair of stars when placing them. At most 64 advertised
agents are drawn across those peers. Neither limit discards saved placements.

## Map settings

Map settings contain ring sizes, placements keyed by node, zoom, tracking and
pause preferences. They hold no node names, statuses or permissions. Defaults
give unplaced nodes stable positions; invalid stored settings fall back to
defaults. Resetting the map changes presentation only.

Settings are versioned separately from peer data. Placements for absent nodes
are pruned on a complete snapshot. Existing DID keys are unchanged. Hiding a
layer keeps its placements. A connections-only read cannot rule out other known peers.
It keeps placements, as do pending, failed, filtered and truncated reads. Geometry and serialisation details belong in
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
   source and map settings from their own store, joined by key. The samples
   are one source (`SamplePeerSource`). `MapSettingsTest` covers the relation to orbit, the hashed
   defaults, resizing and the stored form.
2. **Your venue live** (in place). The sun, its admin and you, with each
   one's agents and their run state, read in-process from the embedded venue
   (`HomePeers`, `HomePeersVenueTest`).
3. **Configured services** (in place). Other connections and live status
   can follow when their sources supply them.
4. **Live P2P peers** (in place). The map follows Covia's
   [discovery through a hub](#discovery-through-a-hub). Joining from
   Settings remains proposed.
5. **Relations.** Show introductions, follows and granted permissions without
   conflating them; the underlying authority model needs agreement first.
6. **Traffic.** Show packets from real remote jobs and messages.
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
