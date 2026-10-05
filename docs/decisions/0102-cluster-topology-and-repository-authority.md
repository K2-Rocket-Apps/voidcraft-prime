# ADR-0102: Cluster topology and repository authority

- **Status:** **Accepted** for the ownership boundary and staged experiment below. No cluster runtime or deployment is accepted as implemented.
- **Proposed:** 2026-10-03. **Owner decision:** 2026-10-04, through the instruction to complete [#345](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/345) and merge its decision into `main`.
- **Owning issue:** [#345](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/345)
- **Related work:** [#335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) (single-server Public Alpha), [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) (measured Battle topology choice), [#334](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/334) (persistent-sector research), [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) (proposed space model), [website contracts #1](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/1), [gateway compatibility #2](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/2), [infrastructure network #2](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/2)
- **Companion:** [cluster architecture proposal](../architecture/VOIDCRAFT_ARCHITECTURE_PROPOSAL.md) and [filed issue graph](../architecture/ISSUE_GRAPH.md)
- **Verification:** Document and issue consistency review, plus an independent authority and trust-boundary review, recorded below. No runtime experiment or deploy has verified the cluster.

## Context and decision boundary

Voidcraft Prime owns an authoritative single-backend game simulation. The Laravel platform, gateway and infrastructure repositories have separate trust and release boundaries. The cluster plan must supplement the mod's [Ship API and server-authority rules](0002-boundaries-authority-tick-thread-model.md), not replace its gameplay architecture. [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) is still Proposed; the qualified Valkyrien Skies adapter has no supported physical-hull relocation path. The first public Battle alpha has a single-server path in #335, and #333 separately requires measurements before choosing a concurrent-Battle topology.

This decision accepts repository ownership, a single-gateway starting design, and the order of evidence. It does not accept a player-transfer protocol, global ship identity, multi-server Battle topology, cloud spend, or a capacity target. Those require their own approved issues and evidence.

## Decision D1 — Scope and sequence

1. Keep #335's **single-server Fleet Battle Public Alpha M1–M3 first**. Cluster architecture and compatibility experiments may run alongside it without becoming Public Alpha prerequisites. #333 remains the M5/post-alpha Battle topology decision: experiment A measures two concurrent matches in one JVM against #326's single-match baseline; experiment B demonstrates a proxy, lobby and two Battle servers with a player round trip to the lobby. #333 then requires its own accepted topology ADR and implementation issues. This ADR selects neither winner nor relaxes either experiment.
2. Start the cluster experiment with **one public AWS Velocity edge**, the official Simple Voice Chat proxy integration, one private WireGuard path to compute, and two independently booted backend JVMs. Measure forwarding, route switch, voice interruption, drain, reconnect, exposure and latency/bandwidth. A route switch is a connection change between independently authoritative worlds, not a durable player-inventory or active-ship handoff.
3. Use the Laravel platform as the durable **cluster control plane** and separate web/commerce authority. Its cluster and commerce modules require distinct roles, API scopes, queues and schemas even if initially deployed together. PostgreSQL owns durable cluster routes, shard leases, transfer/control-plane journals and commerce records, never the mod's gameplay or station-control leases and causal journal. Redis may cache reconstructible hints but is never authority.
4. Keep the mod as the sole authority for physical world and ship state, gameplay rules, damage, credits under the approved economy decision, and Battle outcomes. Each persistent Survival shard has one backend writer and a fenced lease. The gateway chooses connections only from a current route and compatible backend metadata; it never resolves gameplay or edits a world.
5. Keep deployable responsibilities in four repositories: `voidcraft-prime` for game/VS adapters; `voidcraft-prime-website` for Laravel accounts, commerce and control plane; `voidcraft-gateway` for Velocity routing/voice-facing integration; `voidcraft-infrastructure` for IaC, networking, manifests, host lifecycle, backup and telemetry. A small allowlisted Node Agent begins with infrastructure until its privilege and release boundary justify a separate repository. Generic third-party commerce connectors remain a later extraction; the official Fabric interpreter stays in the mod.
6. Internet ingress is limited to the Minecraft TCP and voice UDP edge, plus separate HTTPS web ingress. Backend game/voice ports, database, Node Agent and management surfaces are private, authenticated, and firewalled. The design does not assume ordinary Cloudflare DNS proxy carries Minecraft or voice traffic.

## Decision D2 — One authority for each runtime fact

An executor may carry or cache a fact without becoming its authority. The [full data map](../architecture/VOIDCRAFT_ARCHITECTURE_PROPOSAL.md#6-single-authority-data-map) names additional commerce and content facts.

| Fact | Sole deciding authority | Other systems' permitted role |
|---|---|---|
| Current player socket and backend attachment | Velocity gateway for the live connection | Laravel supplies a committed route and epoch; the backend admits or refuses the connection. The gateway cannot grant a shard lease or invent a durable route. |
| Durable player route assignment and revision | Laravel cluster coordinator | Gateway attaches the live socket only to an authorized compatible backend; no route is created by a read-only lookup. |
| Survival shard lease, owner and fencing epoch | Laravel cluster coordinator, committed in PostgreSQL | Gateway and Node Agent observe; a backend must fail closed on lost or expired ownership. |
| Gameplay and physical world state, including ship pose, blocks, inventory and damage | One fenced Voidcraft backend for that world generation | Laravel may store a scoped projection or transfer journal; gateway never simulates or edits gameplay. |
| Durable player-transfer state and commit | Laravel cluster transfer coordinator | Source and destination backends validate and persist their own gameplay state; gateway changes the live route only after an authorized transfer decision. The exact protocol remains a later ADR. |
| Ship identity in the first slice | Owning Voidcraft backend, scoped as `(ShardId, local ShipKey)` | Laravel assigns `ShardId` and may index a location; it cannot mint a global `ShipKey` before the identity migration decision. The owning backend retains physical ship state. |
| Battle match allocation and instance lifecycle | Laravel cluster coordinator | Node Agent executes an allowlisted desired state; Battle backend runs gameplay. This does not choose #333's topology. |
| Winner, damage and gameplay match result | Authoritative Voidcraft Battle backend for the current match instance | Laravel's durable Battle ledger accepts only an authenticated, idempotent result with the current `MatchId`, instance generation and epoch; it rejects a stale instance and never calculates a winner. |
| Administrative failed/abandoned match status | Laravel cluster coordinator from fenced instance lifecycle | This is a terminal operational status when a backend crashes or cannot complete; it is not a fabricated gameplay winner. |
| Durable platform records (accounts, links, cluster metadata, orders, payments and entitlements) | Laravel platform, with separate cluster/account/commerce roles and schemas | Provider owns external settlement; mod and gateway consume authorized API projections. No shared application tables. |

Each route, transfer and shared durable side effect that depends on a shard owner must carry the current epoch. A disconnected old backend cannot revive a world generation or commit through a stale epoch. Detailed fencing, recovery and world-generation sealing belong to the shard-ownership issues, not to an untested claim in this ADR.

## Decision D3 — Repository, deployable and contract ownership

| Component / repository | Deployable and contract owned here | Trust boundary | Release owner |
|---|---|---|---|
| Mod — [`K2-Rocket-Apps/voidcraft-prime`](https://github.com/K2-Rocket-Apps/voidcraft-prime) | Fabric mod/backend, Ship API, VS adapter, gameplay and local world persistence; owns internal gameplay/Ship API contracts and consumes platform-published service schemas. | Authoritative Minecraft server; no checkout, provider webhook, storefront or tenant-admin code. | Mod repository maintainers. |
| Platform — [`K2-Rocket-Apps/voidcraft-prime-website`](https://github.com/K2-Rocket-Apps/voidcraft-prime-website) | Laravel web/API and private cluster control plane; account, cluster, transfer, commerce and entitlement API schemas. | Public HTTPS web ingress is separate from private service APIs, database roles and payment credentials. No Minecraft simulation. | Platform repository maintainers. |
| Gateway — [`K2-Rocket-Apps/voidcraft-gateway`](https://github.com/K2-Rocket-Apps/voidcraft-gateway) | Velocity plugin/configuration, forwarding and route/voice adapters; consumes the platform-published route and gateway/backend API schemas and owns gateway-specific configuration. | Internet-facing game edge; no durable route truth, gameplay rule or world write. | Gateway repository maintainers. |
| Node Agent — initially [`K2-Rocket-Apps/voidcraft-infrastructure`](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure) | Small allowlisted host service for desired/observed instances and artifact execution, consuming the platform's agent API. A separate repo is deferred until an independent privileged-daemon release boundary is justified. | Private privileged host boundary; no public management port or arbitrary shell API. | Infrastructure repository maintainers until a split is approved. |
| Infrastructure — [`K2-Rocket-Apps/voidcraft-infrastructure`](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure) | IaC, WireGuard/firewall/DNS, immutable manifests, deployment and backup/restore automation; deployment artifact contract. | Cloud and host-admin credentials, private network and production changes; no game or commerce authority. | Infrastructure repository maintainers. |

The official Fabric entitlement interpreter stays in the mod. Generic third-party commerce connectors are deferred to a separately approved reuse/release boundary. Each API schema has one publishing repository and versioned compatibility fixtures; the consuming repository pins a published contract rather than reading the publisher's application tables. [Website contracts #1](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/1) owns the exact DTOs and migration rules.

## Decision D4 — Public edge and private surfaces

```text
Internet players -- Minecraft TCP + SVC voice UDP --> AWS Velocity/SVC edge
Internet web users ----------- HTTPS -------------> Laravel public web/API ingress
                                                   [public boundary ends here]
AWS edge -------- private WireGuard --------------> backend game + private voice ports
AWS edge -------- private authenticated API ------> Laravel cluster service routes
Backend JVM ----- private authenticated API ------> Laravel cluster service routes
Node Agent ------ private authenticated API ------> Laravel cluster service routes
Laravel --------- private DB connection ----------> PostgreSQL
```

Only Minecraft TCP and the public voice UDP port terminate at the game edge. The web HTTPS ingress is a separate public surface; its cluster and management routes are private and separately authenticated. Backends use a backend-scoped service identity on that private API for lease, transfer and result operations; the gateway and Node Agent use distinct scopes. Backend game/voice, Node Agent, database and management ports have no direct Internet route and are restricted by VPC/WireGuard and host firewalls. The game hostname uses DNS-only routing; ordinary Cloudflare web proxying is not assumed to carry Minecraft or voice traffic. Velocity forwarding authentication is required, but it does not substitute for a private backend network. Voice behavior during backend switches must be observed live before any seamless-voice claim.

## Rejected options for the first slice

| Option | Reason to defer |
|---|---|
| One enlarged JVM as the entire long-term cluster | It cannot prove backend switching or independent shard ownership; it remains valid for #335's earlier public alpha. |
| Kubernetes, event bus, or consensus service before a two-backend test | Adds operational failure modes before route, voice and authority behavior are measured. |
| Website, gateway and mod in one repository/deployable | Mixes incompatible toolchains, public attack surfaces and release cadence, and makes gameplay authority ambiguous. |
| Multiple public gateways at launch | TCP/UDP voice affinity and route recovery are not yet proven. |

Multiple Battle arenas in one JVM are **not rejected** here. They avoid extra JVM and proxy overhead but share a tick and failure domain; #333 must measure them against separate Battle JVMs. One public edge and two backend JVMs add proxy, WireGuard, version checks, private service authentication, memory and operator work, but expose route and ownership failures early. The lone edge is a single point of failure. A second public edge adds routing and voice affinity complexity before those behaviors are measured.

The AWS account/region, DNS control, exact host sizing, PostgreSQL hosting choice and monthly spend require the infrastructure issue's owner decision before resources are created. Capacity and player-count claims require measured R710/reference-host workloads, including tick, CPU, GC, storage and network percentiles; the architecture alone supplies none.

## Invariants and consequences

- No client, gateway, payment callback, or Laravel process may author an authoritative ship or combat outcome.
- Runtime and schema contracts are versioned and authenticated; no repository reads another application's tables.
- Backend admission and routing require compatible Minecraft, Fabric, mod, VS, content and world-generation versions. A new jar is not a compatible jar merely because it boots.
- The network slice is not a promise of R710 player capacity, zero-loss failover, or ship portability. Publish measured percentiles, artifact IDs and failure observations before any such claim.
- No AWS or production resources are provisioned by accepting this document. Resource, cost, DNS and host-access choices remain explicit deployment gates.
- No active Survival ship or world crosses a backend merely because its player connection does. [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) has one proposed space dimension per world and an unsupported VS relocation port; its sector lattice cannot be silently partitioned into independent backend worlds. A shard ID supplements that model and disambiguates local coordinates.

## Alignment, missing evidence and follow-up owners

| Source or risk | Decision here / unresolved blocker | Follow-up owner |
|---|---|---|
| [#335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) Public Alpha | Single-server M1–M3 stays first; cluster work is outside its critical path. No existing alpha acceptance criterion changes. | #335 owner and its implementation issues. |
| [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) concurrent Battle | A: measure two concurrent matches in one JVM against #326. B: prove proxy + lobby + two Battle servers and a player lobby→Battle→lobby round trip. Its accepted topology ADR and implementation issues remain required. This ADR selects neither outcome. | #333 owner after #313, #315, #322, #326, #329 and #331. |
| [#334](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/334) and [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md) | No live space composition, supported cross-process VS relocation, or global ship-identity migration is established. | #334/#37 space owners and supported-VS API research [#347](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/347). |
| Cross-repo control APIs and route/lease recovery | Exact DTOs, authentication, epoch checks, world-generation sealing, loss-of-control behavior and fault tests remain unproven. | [Website contracts #1](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/1) and shard-ownership issues. |
| Voice, mod compatibility and capacity | FabricProxy-Lite/CrossStitch compatibility, SVC renegotiation and R710 tick/CPU/GC/network capacity have no live two-backend evidence. | [Gateway compatibility #2](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/2), [infrastructure network #2](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/2), performance issues #234/#326. |
| Existing document drift | [ADR-0002](0002-boundaries-authority-tick-thread-model.md) and the architecture plan describe one END hook while current bootstrap registers START and END; performance prose also predates gameplay. Do not attach cluster hooks to stale prose. | Mod architecture maintainers under a separate approved reconciliation issue. |

Accepting this record does not approve ADR-0103–0105, ADR-0025, or any filed implementation issue. The network and VS experiments may reject or narrow later phases without creating a second game authority or changing #335/#333 by implication. No AWS, gameplay, gateway, website or Node Agent implementation is delivered by this documentation decision.

## Review record — 2026-10-05

The #345 owner-directed completion on 2026-10-04 accepts D1's scope and #335 relationship. The published [platform contract catalog](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/blob/main/docs/contracts/README.md), [gateway decision index](https://github.com/K2-Rocket-Apps/voidcraft-gateway/blob/main/docs/decisions/README.md), and [infrastructure decision index](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/blob/main/docs/decisions/README.md) agree with D2–D3 at the repository boundary: Laravel publishes cluster service schemas and durable decisions, the gateway owns live connections, the mod owns gameplay, and infrastructure owns hosts and the initial Node Agent. These documents are still Proposed where they define downstream DTOs or implementation behavior; [website issue #1](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/1) owns their acceptance.

Separate agent contexts reviewed the source constraints, the authority/trust paths, and the issue alignment. They found and drove these corrections before push:

1. The source review found that “PostgreSQL owns leases and journals” could be read as moving gameplay/station leases and the causal journal out of the mod. D1 now limits PostgreSQL to cluster and platform records and explicitly leaves active ships on their owning backend under ADR-0025's unsupported relocation boundary.
2. The authority review found a missing backend-to-private-control-plane path. D4 now shows it and names backend-scoped credentials, distinct from gateway and agent scopes. It also found that a crashed match cannot author its own terminal status and that an old instance must not submit a result. D2 and the proposal data map now separate backend-authored gameplay outcomes from coordinator-authored failed/abandoned status and require current `MatchId`, generation and epoch for ledger acceptance.
3. The issue-alignment review found #333's experiments described too generally. D1 and the alignment table now preserve the exact two-match comparison against #326, the proxy/lobby/two-server player round trip, and #333's later accepted ADR and implementation issues. #335's single-server M1–M3 path remains first.

The corrected authority and edge paths were traced again against the proposal, the three repository decision/catalog indexes, [ADR-0002](0002-boundaries-authority-tick-thread-model.md), [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md), and #333/#335's issue bodies. A local Markdown check found 215 relative links and no missing targets; `git diff --check` found no whitespace errors. This is document consistency evidence, not a runtime or capacity measurement.
