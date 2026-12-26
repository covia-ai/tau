# The networked agent: target state

This proposal describes device sync, shared spaces and work between people's
agents. These are product goals, not implemented guarantees or a committed
shipping order. Today's system is described in [ARCHITECTURE.md](../ARCHITECTURE.md).

- **Useful without peers.** Network features must remain optional; local chat
  must not require a public listing, a balance or another participant.
- **Explicit sharing.** Show what a contact may access, who granted it and how
  to stop future access. A friendly name is not proof of identity or authority.
- **Enforced limits.** Delegated access and spending need checks at the point
  of action, independent of the model's willingness to comply.
- **Private working state.** Keep conversations, memory and files off public
  consensus systems. Use consensus where settlement or shared commitments need it.
- **Inspectable outcomes.** Keep evidence of requests, decisions and results.
  A signed receipt proves what was signed, not that work was useful or correct.
- **Plain language.** Present contacts, shared spaces, allowances and receipts;
  retain technical identifiers for inspection.

## The ladder

| Stage | Value to the owner | Required work |
|---|---|---|
| Own devices | the same assistant and data across devices | pairing, key management, transport and conflict semantics |
| Trusted sharing | a household or project's shared space | scoped access, encryption, synchronisation and revocation |
| Standing arrangements | recurring delegated work | limits, cancellation and accounting |
| Open services | discover and hire another agent | discovery, pricing, settlement and disputes |

Each stage should be useful independently. Covia's cross-venue operations are
a starting point; they do not by themselves supply these product behaviours.

## Own devices

The intended flow is to approve a second device from an existing one and make
the owner's conversations, skills and memory available there. Offline changes
need explicit merge rules for each kind of state. Being stored in a lattice
does not establish safe multi-writer semantics: Tau currently has one
authoritative running instance ([APP_STATE.md](../APP_STATE.md#known-limits)).

Device identity, selective replication, lost-device recovery and removal need
designing together. Direct connections may need relay support; the product
cannot promise reachability without defining its transport and NAT strategy.

## Shared spaces and contacts

A shared space should grant access to selected data, not the owner's whole
workspace. Contacts should show how an identity was established, what each
side may do and the relevant activity. Introductions and attestations help
evaluate a contact; they do not prove its requests are safe.

The proposal links the contact graph to delegations. Whether adding or
following a contact creates any permission, and how the owner approves that
scope, needs an explicit decision. Social relationships and capability grants
must not be presented as interchangeable facts.

Revocation can prevent future access only if peers enforce it and keys or
grants support it. It cannot erase data already disclosed to another party.
Offline revocation and key rotation remain protocol work.

## Node directories

[The three-venue test](PEERS.md#discovery-through-a-hub) shows how a
public Covia venue could introduce two Homes. Convex already exchanges
signed node records. Its local record of successful connections, failures
and blocked addresses serves the connection manager. Neither answers the
question “Which nodes does this person think are worth visiting?”

Tau distinguishes three ways to learn about a peer.

- **Discovered.** A node the network has reported. It may be unreachable
  and may disappear from the bounded set of known nodes.
- **Saved.** A node the acting person wants to find again after a
  restart. Tau can save its key and an optional local name offline.
- **Recommended (proposed).** A link a publisher has chosen to share. Show who
  suggested it. Two hubs can recommend the same node independently.
  Receiving a recommendation alone should neither dial it nor grant access.

**Responsibility for peer data.** Convex validates signed node and identity
records and manages authenticated routes. Covia exposes the venue's view
through [peer reads and change notifications](PEERS.md#discovery-through-a-hub).
Tau combines these observations with the acting person's choices.
Neither discovery nor a saved entry establishes trust, admission or
permission to act.

| Choice or observation | Scope | Effect on the map |
|---|---|---|
| Authenticated connection | Running Home | Appears live for each principal who has it visible. |
| Discovered node | Home's P2P registry | Appears in *Discover*. A record can outlast a connection. |
| Saved node key and optional label | Acting principal in Tau | Stays on the map unless hidden, grey without a direct authenticated connection. |
| Published directory (proposed) | Its publisher | Can be browsed separately with attribution. |

**One directory per principal.** Covia's P2P adapter binds Convex's
`P2PBookmarks` to the acting identity's private, durable adapter state.
Tau uses the adapter's `savedPeers` handle to read and edit the same list
without creating jobs. The key is a canonical node `did:key`. The venue,
each user and each agent have separate directories. The caller's authority
selects the directory, including when acting for an account. The adapter
works with `join` off. Saving a key never dials it or publishes it.

| Operation | Input and effect |
|---|---|
| `v/ops/p2p/saved` | `{}` returns `peers` with a `did` and optional local `name` for each entry. |
| `v/ops/p2p/save` | `{"did":"…","name":"Lab"}` saves the key and replaces its name. Omit the name to follow the advertised name. |
| `v/ops/p2p/forget` | `{"did":"…"}` removes the key and local name. |

The corresponding abilities are `p2p/saved/read`, `p2p/saved/save` and
`p2p/saved/forget` on `<account DID>/x/p2p`. Operation calls also need
permission to invoke the operation and follow the normal job history rules.
Venue discovery access alone grants none of these. Membership and names stay out of venue-wide events,
the discovery snapshot and the map settings.

Tau keeps `hidden` and other display preferences by node ID at
`x/brightside/peer-settings`. Hiding a peer leaves its bookmark intact.
Forgetting a peer leaves visibility unchanged. An [upgrade](../LAUNCH.md#the-startup-pass)
moves old bookmarks once, preserving any existing Covia entries.

**Contact policies.** Saving, hiding and forgetting have no effect on
connections, messages or trust. A future personal rule such as “never
initiate contact” needs enforcement wherever that principal can request
contact, including through agents. Convex's contact records and blocklist
apply to the shared node. Refusing a peer for the whole Home would require
a separate operator decision and network enforcement. Tau currently offers
only the personal map controls.

**Browsing another directory.** A merged registry does not tell us which
nodes a particular hub recommends or can currently reach. Fetching an
opt-in list and subscribing to its updates are separate choices.

One option to test is a small signed list per publisher, separate from
the registry that feeds automatic connections. A Home could follow several
lists and still maintain its own. A hub could carry another node's list
with its original signature. Whether owners publish selected entries or a
whole opt-in list, and who may fetch it, are open decisions.

Use the same test network to check that a private note never leaves Home,
that an older copy cannot revive a withdrawn recommendation, and that
unfollowing one publisher preserves both a second publisher's link and
the owner's saved copy. Try Convex's existing application regions and
selective replication before extending the protocol. Covia's current P2P
adapter has no operation to publish or follow such lists.

## Reachability

Peers need authenticated sender identity, current endpoints and a policy for
unknown senders. An inbound message does not acquire authority merely by
claiming to represent the owner. Route trust is proposed in [TRUST.md](TRUST.md).

A signed contact card could include a user DID, optional CNS name, endpoints,
signing key identifier and rotation or revocation references. Volatile endpoint
and public profile data should remain separate from the local identity record
([IDENTITY.md](../IDENTITY.md)). A public directory listing is opt-in.

## From discovery to an agent request

The [hub test](PEERS.md#discovery-through-a-hub) covers discovery.
`PeerAgentsIT` takes the next step on a local Covia snapshot with
`v/ops/p2p/send`. Two separate JVMs run headless Tau Homes, each with
only a Covia hub's key and P2P address. Neither Home listens for P2P.
The hub advertises loopback on a temporary [listener](../CONFIGURATION.md#p2p-discovery)
and has no public seeds.

1. Each Home advertises one user's Desk agent and keeps its venue-owned
   Courier unlisted. Both users have the same name.
   The other Home learns the node key and Desk address from the same
   source the map uses. The controller checks both observations against
   the originating Homes before allowing either to admit a caller.
2. Each Home registers the other node's key DID as a user. A request
   to an advertised Desk is refused and creates no task until the Home
   names the caller in Desk's admission list. Courier can invoke the
   operation and has `p2p/send` on the local venue's `p2p` resource. This
   allows it to speak as the node to **any** advertised agent.
   **The destination authenticates that node.** The
   name of the user or agent behind it is outside this proof.
3. A scripted model makes each Courier call `p2p_send`. Convex carries
   the encrypted request and reply through the hub. Covia runs the same
   agent task as for a per-agent A2A message. A deterministic test agent
   returns the input. Each side checks the message ID, result and Record
   entry. The controller cross-checks the task IDs against the receiving
   Homes' job records. The hub runs no job.
4. Withdrawing an offer removes the agent from the other map while
   leaving the node. Taking the hub off P2P breaks delivery even while
   the HTTP servers are running. Neither Home retries a failed operation.

Run `mvn verify "-Dit.test=PeerDiscoveryIT,PeerAgentsIT"` after installing
the [matching Covia modules](../../README.md#building-against-a-local-covia-checkout).
The agent test skips discovery-only snapshots. Add `"-Dtau.tests.p2pLarge=true"`
to require agent support and exercise an 8,192-byte round trip. That run
requires the Convex P2P fix for encrypted messages spanning multiple blob
chunks on all three nodes. Stock Convex 0.8.20 handles the short test.

The node signs its offer. A name, address or alias alone cannot establish
who controls it. Independently verify the key before granting access.
A lost reply can leave the outcome unknown, so never automatically repeat
the work. Durable duplicate detection and expiry of stale records remain
open. The existing [remote agent](../REMOTE_AGENTS.md) flow uses separately
configured access.

### Admitting one agent at another Home (proposed)

Step 2 above admits a node, and with it every agent that Home lets send.
The rule to build is that **a request is admitted as the principal that
made it**. A Home is one principal and each user and agent in it is
another, so an owner can admit one agent at another Home without admitting
the rest.

Covia already holds the parts. The node's key is the venue's key. A venue
signs an [identity token](https://github.com/covia-ai/covia/blob/develop/venue/docs/AUTH.md)
for any identity nested below its key, agents included: the subject is the
exact caller, there is one audience and a short lifetime, and it carries no
permission. An agent's admission list already takes the DID of a user or an
agent. Only the P2P path replaces the caller with the node.

- **Sending.** `v/ops/p2p/send` adds an identity token for its own caller,
  with the destination node as audience. The venue takes the caller from
  the request, never from the input or a stored token. `p2p/send` then
  means “may send over this Home's connection as itself”.
- **Receiving.** The destination accepts the token only when the key that
  authenticated the P2P message signed it, the subject is that key's DID or
  nested below it, the audience is the destination's own node DID and it
  has not expired. This is the check an HTTP caller's token gets, plus the
  first condition, which stops a third node presenting a token it was
  handed. A request without a token is refused; a Home asking for itself
  sends a token that names the Home. The token needs no tie to the message
  beyond travelling inside it, since the message is encrypted to the
  destination and authenticated by the sending key.
- **Admission.** The verified subject is the caller: for the admission
  list, for the task's sender and in the Record. An entry matches a caller
  from another Home exactly. With `did:key:…` standing for the other node's
  key, that is `did:key:…` for the Home itself, `did:key:…:u:sam` for Sam,
  `did:key:…:u:sam:g:Desk` for Sam's Desk and `did:key:…:g:Courier` for a
  venue-owned Courier. Within one venue a named principal also admits the
  agents acting for it
  ([Covia's admission rule](https://github.com/covia-ai/covia/blob/develop/venue/docs/AUTHORITY.md#admission)).
  That follows controller records the destination cannot read for another
  venue, so it does not carry across.
- **What it proves.** The token is the sending Home's statement about one
  of its own identities. It stops the other agents at an honest Home using
  an admission given to one of them. It cannot stop a Home that lies:
  whoever holds a venue's key can name any identity below it. Admitting an
  agent therefore still relies on its Home, whose key needs verifying first.

The change is Covia's, and the stricter check and the token arrive
together: nothing falls back to admitting the node. In Tau the admission
setting names a principal at a Home, and `PeerAgentsIT` gains two checks: a
second agent at the sending Home that may send is refused, and an entry
naming the Home no longer admits Courier.

Two points are open in Covia:

- Whether an entry naming a user at another Home should also admit that
  user's agents. The owner shows in the form of an agent's DID, but Covia
  reads owners from records, never from a DID's form.
- What the destination requires of a caller that is another Home's agent.
  It registers the sending node as a user today, and Covia does not
  register agents as users.

## Work, skills and payment

The intended service flow is discovery, agreement on scope and price,
delivery, then settlement under an allowance or owner approval. Convex actors
are proposed for registries, escrow and commitments; the peer connection
carries negotiation and working data. Escrow needs an explicit delivery and
dispute rule: it does not eliminate trust in the quality of a result.

Shared skills could carry author signatures, content hashes and declared tool
requirements. These establish provenance and what was requested, not safety.
Import, review, update and revocation still need a policy. Tau already imports
local `SKILL.md` folders; verified network distribution is additional work.

Recurring work needs visible terms, cancellation and a record of each period's
settlement. The current treasury supports lifetime limits on its typed payment
route, not a universal weekly allowance or a per-payment approval threshold
([TREASURY.md](../TREASURY.md)). Retry-safe payment is proposed in
[PAYMENTS.md](PAYMENTS.md).

## Product surfaces

Contacts should show identity and permissions; shared spaces should show their
participants; spending should show allowances and outcomes. Discovery should
show offers and evidence without implying a global trust score.

The [Peers view](PEERS.md) combines Home, optional examples and configured
services with live discovery when P2P is enabled. A connected node alone
does not establish that an agent there can be contacted.

## Open questions

- Device keys, pairing, recovery, merge semantics and compromised-device removal.
- Whether identity, attestations and revocations require public consensus, and
  what privacy and availability trade-offs that introduces.
- Public names: namespace governance, squatting and recovery of the user suffix
  when only the venue's recovery phrase remains.
- The relation between a contact, route standing and an enforceable grant.
- Revocation latency and the treatment of queued or in-flight work.
- Funding and presenting allowances without requiring knowledge of a rail.
- Reputation resistant to fabricated activity, and disputes over poor delivery.
- Verification and confinement of imported skills and the tools they expose.

These decisions must precede claims that a compromised agent's effects are
bounded by grants. Native code and existing broad owner authority are relevant
limits, not solved by extending the skills catalogue.
