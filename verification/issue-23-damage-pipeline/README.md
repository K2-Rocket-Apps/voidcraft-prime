# Issue #23 — Authoritative damage pipeline

Evidence for [Issue #23](https://github.com/CrazyMan28/voidcraft-prime/issues/23).
The governing decision record is
[ADR-0019](../../docs/decisions/0019-authoritative-damage-pipeline.md). This is an
architecture-and-prototype issue: the deliverable is the accepted contract Issue
#24 implements against, plus an offline reference implementation that proves the
contract is executable and bounded.

## What runs, and when

Every suite below runs on **every** `./gradlew build`.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.damage.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.damage.*'
./gradlew :voidcraft-replication:test --tests 'dev.voidcraft.replication.damage.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.damage.*'
./gradlew :voidcraft-adapter-fake:test --tests 'dev.voidcraft.adapter.fake.DamageOwnershipMigrationIntegrationTest'
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew checkLifecycleEvidence checkForceEvidence
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
scripts/gate-failure-experiments.sh
```

## Acceptance criteria to evidence

| Criterion | Evidence |
|---|---|
| ADR defines each pipeline input/output, units, version, ordering, failure, and causal record | ADR-0019 D1 (the ten-stage table with per-stage inputs, outputs, and failure codes), D2 (units, exact-integer tolerance, the one rounding rule), D5 (intra-tick admission order and cross-tick sequence order). Schema version is pinned by `DamagePlan.SCHEMA_VERSION` and refused otherwise. The causal record is `DamageCausalTest.commitWritesBothEntries`, which asserts `WEAPON_HIT` before `DAMAGE_COMMIT`, the hit's own `causeRef` on both, the committing tick, the dirty region, and both outcome payloads |
| Material/armor/penetration model is data-driven and demonstrated on representative geometries | `MaterialProfile`/`MaterialCatalog` are pure data with declared ranges; `DamageValueTest.unknownDefault` proves an unregistered type gets `voidcraft:default` rather than Minecraft hardness, and `balanceBoundaries` pins every range including the binding destroy-cost boundary. `PenetrationMathTest` covers bounce, destroy-with-leftover, partial, and exact-cost. `DamagePipelineGoldenTest.Geometry` covers thin, thick slab, sloped, corner, edge graze, and negative direction; `Pipeline.layeredPenetration` covers layered armour. Every assertion is an exact value, not a bound |
| Mutation budgets, staging, chunk policy, protection hooks, queue/backpressure, and recovery are explicit | ADR-0019 D5 and D6. `DamageBudgetBurstTest` — `planIsBoundedByUnitsNotCells` (96 units, not 192), `stackedOccupantsCannotEscapeTheCap`, `firstPlanOverTickBudgetLaterDeferred` (forward progress, then deferral, then a real re-resolve next tick), `serverTotalIsEnforcedAcrossShips`, `burstConverges` (169-cell plate, 10 offers/tick against an 8/tick rate; asserts convergence **and** that deferral and rate limiting were actually observed). `DamageLifecycleTest.serverBudgetResetsPerTick` runs 40 ticks against a total that a latching budget would exhaust in 13. Chunk policy: `chunkBoundary` plus `inconclusiveAroundAnUnloadedNeighbour`. Protection: `protectionRefusal`. Recovery: `commitRollsBackOnThrow`, `rollbackUnstagesTheTickLocalView`, `rollbackRestoresTheCommitWatermark`, `refusedCommitUnstages`, and `commitOrderIsAdmissionOrder` — between them they assert occupancy, component health, the published commit, the invalidation version, the commit watermark **and** the tick-local view are all restored, and that no admitted plan is silently dropped |
| Component/voxel targeting and topology fan-out preserve ship-local position and stable identity | `DamagePipelineGoldenTest.componentFanOut` and `partialComponentDamage` assert the `ComponentKey`, the ship-local cell, and both health values. `DamageFanOutTest` pins the exact topic set for shield-only, block-mutation, and component-strike plans, and `invalidationIsARegionAndCoalesces` asserts the obligation is a versioned `TopologyInvalidation` carrying the bounding `BlockRegion`, `COMMITTED_BLOCK_MUTATION`, and the plan's sequence as parent — and that two of them coalesce on the existing `BoundedInvalidationQueue` |
| VS split/merge and cross-owner mutation prototypes produce a supported policy or safe deferral | `DamagePipelineGoldenTest.Split` — `barSplit` (DISCONNECTED), `inconclusiveBar` (budget-bounded), `solidRemnantIsNotACut`, `mergeObservation`, `verdictIsIndependentOfCutOrder`, `visitsNeverExceedTheBudget`. `DamageOwnershipTransferTest` covers all six policy outcomes. `DamageOwnershipMigrationIntegrationTest` binds the sink to the real `IncrementalComponentDiscovery::enqueueOwnershipMigration` and proves a committed cut with successor evidence queues a bounded migration job on it, and that the safe deferral queues nothing. Cross-owner is a genuine two-hull prototype in `DamageLifecycleTest.crossOwner`: a plan legitimately resolved against ship B is refused by ship A's pipeline and mutates neither hull |
| Offline/reference implementation or prototype yields deterministic results within documented tolerance | Tolerance is exact integer equality (ADR-0019 D2) and every golden assertion is an exact value. `Split.verdictIsIndependentOfCutOrder` supplies the same asymmetric cut in both orders and requires one verdict — a witness that fails against an order-dependent walk *within one JVM*, which a repeated-resolve loop provably cannot do because the JVM's set salt is fixed per run. `Split.visitsNeverExceedTheBudget` drives an 81-cell cut at four budgets. `EnergyAccount` and `SplitObservation` refuse to exist if their invariants fail, and `DamageValueTest.identitiesAreEnforced` proves that guard fires |
| Threat model covers abuse, griefing, invalid projectiles, replay, and client information leaks | ADR-0019 D10. `DamageThreatTest` — client resolve and client commit refused at both layers with `sampleCount` unchanged, `claimCells` refused unread, the hit record's shape, seven malformed-hit refusals, the configured radius cap refusing before any sample, and reordering in both directions. `DamageLifecycleTest.forgedPlanOnAnAdmittedId`. `DamageReplicationTest` — aggregate-only owner/ally projection, omitted for everyone else, the projection shape, another ship is not an oracle, and nothing before a commit |

## Required tests to evidence

| Required test / experiment | Where |
|---|---|
| Golden shield/material/penetration/block/component pipeline cases | `DamagePipelineGoldenTest.Pipeline` (8 cases), `PenetrationMathTest` (5), `GridTraversalGoldenTest` (10), `ExplosionVolumeTest` (3), `DamageValueTest` (11) |
| Thin/thick/sloped/layered armor and edge/corner geometry experiments | `DamagePipelineGoldenTest.Geometry` — `thinWall`, `thickSlab`, `sloped`, `corner`, `edgeGraze`, `negativeDirection`; layering is `Pipeline.layeredPenetration`. `GridTraversalGoldenTest` adds the negative octant, negative start coordinates, both face-membership directions, and the underflow direction |
| Large explosion/damage burst budget and convergence prototype | `DamageBudgetBurstTest.burstConverges` and `DamagePipelineBenchmarkTest.blast-r16-dense` (radius 16 into a solid 33³, the configured maximum) |
| Unload, chunk boundary, save interruption, duplicate event, split/merge, rollback/protection | `DamageLifecycleTest` — `unload`, `chunkBoundary`, `inconclusiveAroundAnUnloadedNeighbour`, `saveInterruption`, `commitRollsBackOnThrow`, `rollbackUnstagesTheTickLocalView`, `rollbackRestoresTheCommitWatermark`, `refusedCommitUnstages`, `commitOrderIsAdmissionOrder`, `serverBudgetResetsPerTick`, `duplicateEvent`, `protectionRefusal`, `crossOwner`, `epochSuperseded`, `commitOnceInOneWindow`, `forgedPlanOnAnAdmittedId`, `rateLimited`, `tickLocalView`, `healthWrites`. Split/merge is `DamagePipelineGoldenTest.Split` and `DamageOwnershipTransferTest` |
| Adversarial malformed hit and client-spoof threat review | `DamageThreatTest` (7 cases) and `DamageReplicationTest` (4 cases) |
| Cross-model independent architecture/performance review | **Did not happen.** See [`review/`](review/README.md). Four independent same-family reviewer contexts across two rounds, with deliberately different briefs, found blockers that were fixed and re-verified by execution. AGENTS.md records that cross-model review is not required unless the repository owner asks for it, including on an issue labelled `review:cross-model` |

## Measured behaviour

Resolve-only timings, hull built outside the clock, 200 warm-up and 2000 measured
iterations per fixture. Host: 4-vCPU Linux x86-64 container, OpenJDK 17.0.19,
`DamagePipelineBenchmarkTest` as the harness. Reproduce with:

```bash
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.damage.DamagePipelineBenchmarkTest' --rerun-tasks -i | grep issue-23-benchmark
```

```
issue-23-benchmark host=Linux arch=amd64 cpus=4 jvm=17.0.19 warmup=200 measured=2000
issue-23-benchmark ray-8           units=8  dirty=8  splitVisited=0   truncated=true  min=46us   p50=78us   p95=144us  max=7071us
issue-23-benchmark blast-r3        units=96 dirty=96 splitVisited=155 truncated=true  min=77us   p50=137us  p95=196us  max=6290us
issue-23-benchmark blast-r16-dense units=96 dirty=96 splitVisited=246 truncated=true  min=1601us p50=1796us p95=1973us max=9550us
issue-23-benchmark bar-cut-600     units=1  dirty=1  splitVisited=256 truncated=false min=83us   p50=94us   p95=190us  max=3438us
```

The pathological row is the point: a radius-16 blast into solid matter sweeps
35937 candidate cells, samples at most the configured 1024 of them, and still
produces exactly 96 mutation units and at most 256 split visits — and reports
`truncated`, so a clipped blast is distinguishable from a complete one.
`bar-cut-600` is the control: it spends all its energy, so it is not truncated.
The suite asserts on units, visits and truncation, never on microseconds:
ADR-0003 D1 reserves absolute phase budgets for the unregistered `ref-server`,
and the maxima above are JIT and GC noise on a shared container.

## Server authority and disclosure

- Only `DamagePipeline` on the server creates a plan or commits one. A `CLIENT`
  origin is refused at `DamageCommands` and again at the pipeline, before the
  hull is sampled — asserted by `sampleCount` not advancing.
- Protection and ownership policy is server configuration: the pipeline holds a
  `ProtectionPolicy` for its lifetime and no caller can pass a verdict in. A
  reflective assertion in `DamageThreatTest` keeps that true as the API changes.
- Owners and allies see aggregates only. Everyone else receives
  `DamageShipProjection.omitted()`, which cannot be constructed carrying a field.

## Documented absences

These are absences, not passes. None of them is claimed as satisfied above.

- **No live dedicated-server projectile.** Production weapons are Issues #25 and
  #26; this issue's deliverable is the contract they resolve against. The
  dedicated-server and client smoke gates were run and are green, but they prove
  the mod boots and shuts down cleanly, not that a torpedo flew.
- **No Valkyrien Skies identity-level split.** VS 2.4.11 emits none (ADR-0005
  O5). The split policy is therefore a Voidcraft-owned observation plus a safe
  deferral, and the migration path is exercised against Issue #10's real engine
  with caller-supplied successor evidence rather than an invented one.
- **No cross-model review.** See the row above and [`review/`](review/README.md).
- **Absolute per-tick timings are unqualified.** No `ref-server` is registered
  (VISION.md's standing blocker), so the numbers above are one container.
- **Interest and sensor scoping of the damage projection.** Issue #23's
  multiplayer clause asks for "interest/sensor-appropriate" results.
  `DamageProjector` gates on `ObserverRelation` alone, because the contact model
  is Issue #34's — `ObserverRelation` defers it there in its own record. The
  authority half is satisfied and tested here: a client never submits cells or
  outcomes, and an unauthorized observer receives a projection that cannot carry
  a field. The interest half is deferred, and is unresolved item 9 in ADR-0019.
- **A weapon range.** A ray that overpenetrates is reported `truncated` because
  this resolver cannot tell "left the hull" from "reached the scan cap". Range
  belongs to Issue #24's projectile; unresolved item 8.
- **Not implemented, by explicit non-goal:** production weapons, the final damage
  engine, per-cell persisted integrity, real shield charge and frequency bypass,
  atmosphere, fire, repair, salvage inventory, and a balanced material table.
  Each has an entry in ADR-0019's unresolved-policy list for Issue #24.
