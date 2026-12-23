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

For a first directory experiment in Tau, keep three things distinct:

- **Discovered.** A node the network has reported. It may be unreachable
  and may disappear from the bounded set of known nodes.
- **Saved.** A node the owner wants to find again after a restart. Keep the
  key, the owner's label and any private notes locally. Saving a link
  should work while offline.
- **Recommended.** A link a publisher has chosen to share. Show who
  suggested it. Two hubs can recommend the same node independently.
  Receiving a recommendation alone should neither dial it nor grant access.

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

The [hub test](PEERS.md#discovery-through-a-hub) proves that one Home
can learn another Home's key through a third node. The next test should
use only public Covia operations from Tau. Run two outbound-only Homes
and a listening hub locally, with no public seeds. Keep a plain Convex
P2P node in the network to check what Tau can infer from discovery alone.

1. **Join.** Give each Home just the hub's key and P2P address. Check
   that both learn the other nodes without a preloaded directory. Check
   that a fresh outbound-only Home without seeds stays isolated. Repeat
   with a second seed, stop the first and restart one Home. Record which
   routes and records survive and which have to be learned again.
2. **Identify.** Match nodes by key, even when names coincide. A node can
   serve several principals and a principal can publish several nodes.
   Distinguish a signed P2P advertisement from a live connection. Verify
   lattice exchange with a plain Convex peer even if it publishes no name.
   Show a remote agent only after verifying which venue offers it and under
   what identity. Keep an unlisted agent private.
3. **Request.** Have one agent send an authorised request to the advertised
   agent through the hub. Check the caller and grant at the destination.
   Match the result to the original request and expected responder.
   A relay accepting a message proves only the first hop. Repeat without
   the grant and verify that the destination refuses before running work.
4. **Lose contact.** Withdraw the publication and check that an older copy
   cannot restore it. With the only route down, distinguish an unreachable
   destination from a request whose outcome is unknown. Never repeat a
   possibly accepted operation just because its reply was lost.

Convex supplies signed records and transport. Covia needs to expose the
verified service binding and carry the request through its existing agent
and permission checks. Tau consumes those results for the map and actions.
The wire format and choice of request transport remain open. Today's
[remote agents](../REMOTE_AGENTS.md) use separately configured access.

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
