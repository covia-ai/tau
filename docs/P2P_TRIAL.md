# Two Tau Homes exchanging agent tasks over Convex P2P

**For Chirdeep · 23 December 2026 · Local integration trial**

Two Tau Homes discovered each other's agents through a Covia hub and
completed authorised agent-to-agent (A2A) tasks in both directions.
Each Home started with just the hub's key and P2P address.

- **Discovery.** The Homes ran in separate JVMs with outbound-only P2P
  connections. Each published one Desk agent in its signed lattice identity.
  Tau's map found both offers by node key despite identical names. Each
  Home's Courier agent stayed unlisted.
- **Admission.** Registering the other node as a user was insufficient.
  Desk refused the request without creating a task until its owner
  admitted the sending node.
- **Execution.** A scripted model made each Courier call `p2p_send`, and the
  Desk that answered was a test stand-in that returned its input, not a model.
  Convex relayed encrypted messages. Covia used its existing A2A task
  handling. Each returned task ID matched a job on the receiving Home.
  The hub ran no jobs.
- **Disconnection.** Withdrawing Desk removed its offer while the peer
  remained visible. Stopping P2P on the hub stopped delivery even with
  both HTTP servers running. No new REST API was needed.

## What the trial uncovered

Short requests worked on Convex 0.8.20. Encrypted messages spanning
multiple 4 KiB chunks could be dropped. The fix in Convex `0436a3bb1`
keeps the wire format unchanged. With the patched P2P module on all three
nodes, repeated 8,192-byte requests and matching replies passed.

Tau `1cab73d` passed all 29 integration tests. The unit suite reported
1,899 tests, three skipped and no failures. Covia `8746a821` supplied the
adapter. A separate candidate for Covia's local `develop` (`bb61774b`)
passed 382 checks.

A request gives up after 15 seconds. The sender is told only that it may
have run, while the receiving Home's task can carry on, so an agent that
takes longer, as a real model often will, cannot reply this way.

## Reproducing the run

The command below uses **unpublished snapshots installed on the test
machine**. The Covia build selects `convex-p2p:0.8.20-tau-SNAPSHOT` and
keeps the other Convex modules at 0.8.20. The hub advertises loopback,
but its temporary [listener](CONFIGURATION.md#p2p-discovery) binds all interfaces.

```powershell
mvn -o verify "-Dcovia.version=0.13.0-8746a821-tau-SNAPSHOT" "-Dtau.tests.p2pLarge=true"
```

See [PeerAgentsIT](../src/test/java/tau/PeerAgentsIT.java) and the
[network design](proposals/NETWORK.md#from-discovery-to-an-agent-request).

## Follow-up through the Covia development venue · 24 December 2026

The running desktop and a [second Home](CONFIGURATION.md#join-a-second-home-through-the-same-hub)
used the standard Tau build. Each made an outbound connection to the same
verified node at `venue-test.covia.ai:18888`. The second Home's Peers map
found the desktop by its key. An independent client verified both signed
records. Neither Home had a P2P listener.

A separate pair of temporary Tau processes used the experimental adapter
and the development venue as their only hub. In a temporary copy of
`PeerAgentsIT`, each sender checked the discovered key against the other
process's fresh key before sending.
Each discovered the other's Desk, was refused before admission and then
completed a short task through the relay. Both task IDs matched the jobs
at the receiving Homes. The desktop took no part in those tasks.

The development listener was temporary and restricted to the test
network's public IP. A normal redeployment can remove it. The hub
forwarded messages and ran no agent for this trial.

## The sending agent's identity

**A receiving venue should admit one remote agent independently of its
Home.** Today the destination authenticates the sending node. Any local
agent granted permission to send as that node can use its identity. Under
the [proposed rule](proposals/NETWORK.md#admitting-one-agent-at-another-home-proposed)
the sending venue vouches for the calling agent with an identity token, and
the destination admits that agent by name. Expiry of stale offers and
recovery after a lost reply remain open.
