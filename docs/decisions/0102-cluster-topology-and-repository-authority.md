# ADR-0102: Cluster topology and repository authority

- **Status:** **Proposed**. This records a target design for review, not an implemented cluster or an accepted deployment decision.
- **Decision date:** 2026-10-03
- **Owning issue:** [#345](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/345)
- **Related work:** [#335](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/335) (single-server public alpha), [#333](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/333) (measured Battle topology choice), [website contracts #1](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/1), [gateway compatibility #2](https://github.com/K2-Rocket-Apps/voidcraft-gateway/issues/2), [infrastructure network #2](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/2)
- **Companion:** [cluster architecture proposal](../architecture/VOIDCRAFT_ARCHITECTURE_PROPOSAL.md) and [filed issue graph](../architecture/ISSUE_GRAPH.md)
- **Verification:** Architecture and ownership review against the cited repositories and issues. No runtime experiment or deploy has verified this proposal.

## Context and decision boundary

Voidcraft Prime already owns a deep, authoritative single-backend game simulation. At the branch audit, the confirmed Laravel repository's `main` was CI-only, while `develop` contained a Laravel scaffold at commit `2d7ecb5` whose tests were failing and which had not been integrated into `main`. The gateway and infrastructure repositories contain planning material. A cluster design must preserve that simulation rather than quietly make the gateway or website a second game authority. The first public Battle alpha has an existing single-server path in #335. Issue #333 retains its requirement to measure multiple arenas in one JVM against separate Battle JVMs; this record does not pick the winner of that experiment.

## Proposed decision

1. Start the cluster experiment with **one public AWS Velocity edge**, the official Simple Voice Chat proxy integration, one private WireGuard path to compute, and two independently booted backend JVMs. The experiment measures forwarding, route switch, voice interruption, drain, reconnect, exposure, and capacity. It does not demonstrate distributed player inventory or physical-ship movement.
2. Use the Laravel platform as the durable **cluster control plane** and separate web/commerce authority. Its cluster and commerce modules require distinct roles, API scopes, queues, and schemas even if initially deployed together. PostgreSQL owns durable routes, leases, journals, and commerce records. Redis may cache reconstructible hints but is never authority.
3. Keep the mod as the sole authority for physical world and ship state, gameplay rules, damage, credits under the approved economy decision, and Battle outcomes. Each persistent Survival shard has one backend writer. The gateway chooses connections only from a current route and compatible backend metadata; it never resolves gameplay or edits a world.
4. Keep deployable responsibilities in four repositories: `voidcraft-prime` for game/VS adapters; `voidcraft-prime-website` for Laravel accounts, commerce and control plane; `voidcraft-gateway` for Velocity routing/voice-facing integration; `voidcraft-infrastructure` for IaC, networking, manifests, host lifecycle, backup and telemetry. A small allowlisted Node Agent begins with infrastructure until its privilege and release boundary justify a separate repository. Generic third-party commerce connectors remain a later extraction; the official Fabric interpreter stays in the mod.
5. Internet ingress is limited to the Minecraft TCP and voice UDP edge, plus separate HTTPS web ingress. Backend game/voice ports, database, Node Agent and management surfaces are private, authenticated, and firewalled. The design does not assume ordinary Cloudflare DNS proxy carries Minecraft or voice traffic.

## Rejected options for the first slice

| Option | Reason to defer |
|---|---|
| One enlarged JVM as the entire long-term cluster | It cannot prove backend switching or independent shard ownership; it remains valid for #335's earlier public alpha. |
| Kubernetes, event bus, or consensus service before a two-backend test | Adds operational failure modes before route, voice and authority behavior are measured. |
| Website, gateway and mod in one repository/deployable | Mixes incompatible toolchains, public attack surfaces and release cadence, and makes gameplay authority ambiguous. |
| Multiple public gateways at launch | TCP/UDP voice affinity and route recovery are not yet proven. |

## Invariants and consequences

- No client, gateway, payment callback, or Laravel process may author an authoritative ship or combat outcome.
- Runtime and schema contracts are versioned and authenticated; no repository reads another application's tables.
- Backend admission and routing require compatible Minecraft, Fabric, mod, VS, content and world-generation versions. A new jar is not a compatible jar merely because it boots.
- The network slice is not a promise of R710 player capacity, zero-loss failover, or ship portability. Publish measured percentiles, artifact IDs and failure observations before any such claim.
- No AWS or production resources are provisioned by accepting this document. Resource, cost, DNS and host-access choices remain explicit deployment gates.

## Review and acceptance gates

Before changing this record to Accepted, #345 must record the owner decision on cluster scope and its relationship to #335; the four repositories must agree on contract ownership; an independent reviewer must check the authority and trust boundaries; and #333's A/B topology criteria must remain visible. The network and VS feasibility experiments can reject or narrow later phases without invalidating the ownership boundary. No implementation issue becomes approved merely because this ADR is proposed or merged.
