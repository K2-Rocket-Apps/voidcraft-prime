# ADR-0103: Universe address, shard fencing, and tick boundaries

- **Status:** **Proposed**. No cluster address, lease, or fence is composed into the running mod.
- **Decision date:** 2026-10-03
- **Owning issue:** [#346](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/346)
- **Related work:** [backend fence #348](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/348), [Laravel lease #4](https://github.com/K2-Rocket-Apps/voidcraft-prime-website/issues/4), [two-shard verification #4](https://github.com/K2-Rocket-Apps/voidcraft-infrastructure/issues/4)
- **Supplements, but does not mark Accepted:** [ADR-0025](0025-space-dimension-sectors-celestial-registry-and-transitions.md), [ADR-0002](0002-boundaries-authority-tick-thread-model.md), [ADR-0006](0006-ship-api-coordinate-lifecycle-and-error-model.md)
- **Verification:** Decision review and contract/fault fixtures required by #346/#348; no implementation evidence exists yet.

## Context

ADR-0025's one space dimension and 1000 km sector lattice describe **one Minecraft world** and its in-process interest/transition model. A cluster introduces distinct world generations that may reuse local coordinates. Calling a local sector coordinate globally unique would alias unrelated places. ADR-0025 D7's prepare/commit/settle is an in-process transition; `ShipRelocationPort.unsupported()` remains the live VS 2.4.11 boundary. It cannot be repackaged as distributed ship transfer.

ADR-0002 D2 says the pipeline runs from one `END_SERVER_TICK` hook, while `VoidcraftBootstrap` currently registers START and END hooks. D8 also specifies cross-model review for some ADRs, while the current `AGENTS.md` working agreement says independent same-family review is sufficient. These are documentation/decision conflicts, not reasons to assume either old text describes the current runtime.

## Proposed decision

### Stable location and routing envelope

Define a versioned `UniverseAddressV1` with `UniverseId`, `RealmId`, `SystemId`, `SectorId`, optional `BodyOrDimensionId`, and an explicitly named **local** position. `ShardId` is resolved through a versioned placement directory from the address; the directory owns the mapping rather than hiding a backend hostname in a coordinate. Preserve ADR-0025's integer celestial coordinates, per-system projection scale, bounds, and ADR-0006's named coordinate spaces. A backend switch cannot rename a place.

The route envelope adds `ShardId`, `BackendId`, `OwnerEpoch`, world-generation ID, artifact/content versions and directory revision. `OwnerEpoch` is **not** part of `UniverseAddressV1`, a ship key, or the local position. It is a monotonic authority token that changes on reassignment. Until a global identity migration is proved, resolve a ship by `(ShardId, world-local ShipKey)`; never assume current `ShipKey` values are cluster-global.

### Single-writer authority and failure

The Laravel cluster module proposes an atomic acquire/renew/release transaction using PostgreSQL time and compare-and-swap. Each new grant increments a signed PostgreSQL `BIGINT` epoch in the range `1..2^63-1`; exhaustion refuses a new grant and requires an explicit migration, never wrapping or reusing an epoch. Only one backend may write a shard's sealed world generation. Every durable sink and route/transfer mutation checks the current epoch at commit, not just at request admission. The backend must stop admitting gameplay mutations when renewal is lost before its safety deadline; the gateway must stop new routes to that backend. A partitioned JVM that still thinks it owns a shard must be unable to commit to shared durable state. Its local world copy is quarantined, never automatically promoted.

Reassignment requires a consistent checkpoint or an operator-visible `RECOVERY_REQUIRED` state. An expired lease alone cannot prove the previous world's latest writes were preserved. Database outage freezes new ownership and transfer decisions; existing simulation may run only inside a still-valid local lease and without unfenced shared writes. Automatic failover is conditional on a measured clock bound, a sealed compatible world generation, and tested restore policy.

### Tick and thread reconciliation before code

The existing P0–P10 ownership, stage ordering, and server-thread mutation constraints in ADR-0002 still apply. Before attaching network callbacks or a lease adapter, #346/#348 must inventory the actual START and END registrations, identify which phase each invokes, and amend ADR-0002 with verified source and tests. Lease/route I/O cannot block a tick; immutable asynchronous results must re-enter the authoritative server thread with epoch and lifecycle validation. The proposed cluster adapter has explicit success, stale, expired, incompatible and unavailable results. No network callback directly mutates ship state.

The D8 review-policy conflict needs its own explicit owner decision before an affected ADR is marked Accepted. Until then, archive the actual reviewers and methods used and do not claim cross-model review occurred if it did not. This proposed record neither rewrites D8's history nor treats `AGENTS.md` as proof that D8 was superseded.

## Alternatives considered

- **Use world coordinates or ADR-0025 `SectorId` alone as a global address:** rejected because two backend worlds can have the same local coordinates.
- **Put `BackendId` or epoch in the durable location:** rejected because deployment and ownership changes would rename a place.
- **Treat lease expiry as safe automatic failover:** rejected because the old world may contain unsealed writes and no restore consistency has been proved.
- **Attach cluster I/O to the old single-END-hook description:** rejected until the source and tests reconcile START/END behavior.

## Acceptance evidence required

The architecture issue must include address round trips across two worlds with equal local positions, version refusal, directory revision and stale-epoch fixtures, and a diagram of every durable commit boundary. The implementation and two-shard issues must prove an old epoch cannot write or route after a new grant, including a partition, restart, database outage, and sealed-generation recovery. Reference-host latency and tick measurements are required before a capacity statement. VS cross-process import is outside this ADR and remains unproven.
