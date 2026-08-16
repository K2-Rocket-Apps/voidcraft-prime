# ADR-0019: Authoritative weapon-to-physical-consequence pipeline

- **Status:** **Proposed** — data-driven material/penetration math, bounded
  grid and blast occupancy, P7 resolve / P8 atomic commit, mutation budgets,
  protection and chunk deferral, Voidcraft-owned split observation with safe
  deferral, aggregate-only disclosure, and a threat model. Proved by golden,
  geometry, burst, lifecycle, threat, replication, inspector, and visit-count
  benchmark tests on every `./gradlew build`. This record is the contract
  Issue #24 implements against. Production weapons, charge reduction, frequency
  bypass, atmosphere, fire, repair, and a final damage engine are explicit
  non-goals.
- **Decision date:** 2026-08-16
- **Owner:** [Issue #23](https://github.com/CrazyMan28/voidcraft-prime/issues/23)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0013](0013-six-region-shield-classification.md)
- **Verification harness:** `PenetrationMathTest`, `GridTraversalGoldenTest`,
  `ExplosionVolumeTest`, `DamageValueTest`, `DamagePipelineGoldenTest`,
  `DamageBudgetBurstTest`, `DamageLifecycleTest`, `DamageThreatTest`,
  `DamagePipelineBenchmarkTest`, `DamageReplicationTest`, and
  `DamageInspectorTest` on every `./gradlew build`

## Context

Weapons must cause shield, armor, block, component, explosion, topology, and
atmosphere consequences without unbounded world mutation or corrupting
Valkyrien Skies ship ownership. Issue #23 needs an approved pipeline, data
contracts, budgets, protection policy, and split/merge transaction behaviour
before Issue #24 builds the production damage engine.

ADR-0002 already froze structure in P3–P7, resolved interactions in P7, and
committed atomic plans in P8. ADR-0003 already set mutation-plan budgets and
declared `damage-burst` a stress fixture. ADR-0005/0008/0010 measured that
Valkyrien Skies 2.4.11 emits no identity-level split; Issue #10 already owns
`enqueueOwnershipMigration`. ADR-0013 classifies a hit into one of six
ship-local shield regions. This record does not re-decide those facts.

## Decision D1 — Ten named stages, P7 resolve / P8 commit

The pipeline stages, in order, are:

| Stage | Phase | Input | Output / failure |
|---|---|---|---|
| Weapon / projectile | P7 | `DamageHit` (world impact, optional incoming, integer energy, stand-in shield cap and bypass permille, ray or blast, cause ref, sequence) | `INVALID_HIT` if the bound frame is missing, the version mismatches, or scale is not 1.0 |
| Shield resolution | P7 | absorb cap | `EnergyAccount.shieldAbsorbed` |
| Bypass | P7 | bypass permille 0..1000 | `bypassed` is provenance inside residual, not a third addend |
| Material / armor | P7 | `MaterialCatalog` | profile for the occupied type, or `voidcraft:default` |
| Penetration | P7 | integer strike | `CellStrike` with exact conservation |
| Block / component | P7 | occupancy + occupants | `BlockMutation` and `ComponentStrike` lists |
| Secondary explosion | P7 | blast occupancy | the `BLAST` kind is the volume; no recursive blast in the same plan |
| Mutation commit | P8 | admitted `DamagePlan` | whole or not at all |
| Topology invalidation | P8 | committed dirty cells | typed `InvalidationTopic`s after commit |
| Causal feedback | P8 | committed plan | `WEAPON_HIT` then `DAMAGE_COMMIT` |

Schema version is 1. Units are integer damage-energy (dimensionless prototype
units; Issue #24 may attach joules without changing identities). Tolerance is
exact integer equality. A client origin is refused before any hull read.

## Decision D2 — Integer energy identities

Two identities hold for every resolved hit:

```
incoming == shieldAbsorbed + residual
residual == armorSpent + toughnessSpent + leftoverExit + stopped
```

`bypassed` is counted inside `residual`. Shield absorb and bypass permille are
Issue #21 / #22 stand-ins. Charge is not reduced here.

`PenetrationMath.strike`: if incoming energy is at most armor class, the cell
is undamaged and every unit stops. Otherwise armor is paid, integrity removed
is `min(profile.integrity, floor(work / toughness))`, leftover continues only
when the cell is destroyed, and an undestroyed remainder is folded into
`toughnessSpent` so the cell identity stays exact. `stopped` is reserved for
Issue #24 per-cell remaining hit points and is zero in this prototype.

## Decision D3 — Data-driven materials, not Minecraft hardness

`MaterialProfile` is integrity ≥ 1, toughness ≥ 1, armor class ≥ 0, and a
remnant `BlockTypeId`. Unknown types receive `voidcraft:default` (1/1/0/AIR).
The Ship API still does not answer hardness. This catalog starts with the
default plus whatever a caller registers; balancing every vanilla block is a
non-goal.

## Decision D4 — Named occupancy, never an all-block scan

A ray is an Amanatides–Woo walk in model space. Cell membership is
`ModelPoint.containingCell()` (floor). A zero direction visits only the origin
cell. Equal-axis crossings advance X, then Y, then Z. A blast is the integer
Euclidean ball `dx²+dy²+dz² ≤ r²`, sorted by distance-squared then x, y, z.
Chebyshev cubes were rejected: they over-include corners.

Walk and ball are hard-capped at the tier hard mutation limit. A blast radius
above 16 is `INVALID_HIT` before enumeration (`(2r+1)³` would otherwise be
unbounded). Energy walks occupied cells in that order; leftover continues
through air. A destroyed cell becomes its remnant (`RemoveBlock` for air).
There is no global hull health.

Any `REGION_NOT_RESIDENT` sample defers the **whole** interaction. Chunk
loading is never performed to finish a hit.

## Decision D5 — Mutation units, first-plan exception, re-resolve

One mutation unit is one block mutation or one component health change. Budgets
are ADR-0003's mutation rows: S 64/96, L 192/384, M 320/640, Fleet 256/512.
The first admitted plan of a tick may exceed the hard limit. Later plans that
would exceed it are `BUDGET_DEFERRED` and must be **re-resolved** against fresh
state with a new sequence; the deferred plan is not replayed. Soft limit is a
queue metric, not a refusal.

Per-tick command rate is 8 resolves per ship. Overflow is `RATE_LIMITED`.
Queue metrics are admitted / units used / deferred / rate-limited / first-plan
flag. `damage-burst` remains a stress fixture: backpressure is expected.

## Decision D6 — Protection, salvage, and interruption

The adapter never evaluates protection (ADR-0006 D6). `ProtectionVerdict` is
application-owned. A deny is `PROTECTED` and consumes the sequence so a retry
cannot bypass the hook by replaying. Salvage and rollback are the same hook
(`SALVAGE` is a reason token, not a second API).

A resolved plan that is not committed leaves occupancy unchanged (save
interruption). `DamageHull.restore` keeps P8 atomic if a later step throws.
Unload is `SHIP_NOT_LOADED`. A duplicate sequence is `STALE_SEQUENCE`. A
cross-ship plan is `CROSS_OWNER`. A stale epoch is `EPOCH_SUPERSEDED`.

## Decision D7 — Split observation is not a VS identity event

After planned removals, a bounded 6-connected BFS from occupied neighbours of
the cut reports `CONNECTED`, `DISCONNECTED`, or `INCONCLUSIVE` (visit budget
256). It never mints a `ShipKey`. `INCONCLUSIVE` and `DISCONNECTED` without
caller-supplied successor evidence are the supported safe deferral: emit
`DAMAGE_TOPOLOGY` and keep the existing identity. Migration uses Issue #10's
`enqueueOwnershipMigration` only when the caller already holds a successor.
This is the policy VS 2.4.11 evidence supports; it does not assume engine
split/merge semantics beyond that evidence.

## Decision D8 — Component targeting and topology fan-out

A component is named by its stable `ComponentKey` and ship-local cell. A
destroyed cell maps occupant health to zero. A partial integrity hit reduces
current health by `integrityRemoved`, capped at zero. Fan-out is typed
`InvalidationTopic`s after commit: `DAMAGE_TOPOLOGY` always; shield absorb
adds `SHIELD_STATE`; block mutations add discovery, index, power, atmosphere,
and sensor topics; component strikes add index, power, propulsion, shield, and
sensor topics. Atmosphere, fire, and repair are not implemented; they receive
a dirty topic so Issue #24 can subscribe. Damage at tick T affects those
systems at T+1 (ADR-0002).

## Decision D9 — Clients never submit outcomes

`DamageHit` names no cells and no component outcomes. `DamageCommands` refuses
every `CLIENT` origin before a hull sample. `claimCells` exists so a spoofed
block list has a named entry point, and it is refused without reading the
list. Owners and allies receive aggregate-only projections (sequence, energy,
mutation units, partition). Unauthorized observers receive `omitted()`, not a
redacted cell list. The inspector is bounded to eight phrases and does not
list cells.

## Decision D10 — Threat model

| Abuse | Response |
|---|---|
| Client-origin resolve or commit | `UNAUTHORIZED_ORIGIN` before hull reads |
| Spoofed affected-block list | `claimCells` refused unread; hit record cannot carry cells |
| Replay / reordered sequence | `STALE_SEQUENCE` |
| Invalid projectile (negative energy, bad bypass, non-unit scale, radius > 16) | construction refusal or `INVALID_HIT` |
| Command flood | `RATE_LIMITED` (8 / tick) |
| Unbounded blast | radius cap + walk cap; no recursive secondary blast |
| Grief / salvage | server-configured `ProtectionVerdict` |
| Cross-owner mutation | `CROSS_OWNER` |
| Client information leak | unauthorized projection is empty; journal payloads name no cells |

## Rejected options

| Option | Reason rejected |
|---|---|
| Global hull health | Explicit non-goal; hides physical consequence |
| Destroy an unbounded volume | Explicit non-goal; walk/ball caps exist |
| Minecraft block hardness | Ship API must not decide a gameplay question |
| Invent a VS split identity | Contradicts ADR-0005/0008/0010 evidence |
| Replay a deferred plan | ADR-0002: re-resolve, do not commit stale mutations |
| Let the client name cells or outcomes | Authority leak |
| Recurse secondary explosions in one plan | Unbounded mutation in a single P8 commit |
| Implement atmosphere / fire / repair | Explicit non-goals; dirty topics only |

## Unresolved policy for Issue #24

1. Per-cell remaining integrity persistence (so `stopped` is non-zero).
2. Real shield charge reduction and frequency bypass numbers.
3. Whether a `DISCONNECTED` observation should quiesce the ship until a
   measured VS split arrives, or only dirty topology.
4. Production remnant types and the full material table.
5. Salvage inventory hooks beyond the protection reason token.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.damage.* \
  :voidcraft-domain:test --tests dev.voidcraft.domain.damage.* \
  :voidcraft-replication:test --tests dev.voidcraft.replication.damage.* \
  :voidcraft-diagnostics:test --tests dev.voidcraft.diagnostics.damage.* \
  checkFormat
./gradlew checkArchitectureSources checkArchitectureBytecode
./gradlew build
```
