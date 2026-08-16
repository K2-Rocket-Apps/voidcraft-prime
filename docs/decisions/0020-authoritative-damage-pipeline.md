# ADR-0020: Authoritative weapon-to-physical-consequence pipeline

- **Status:** **Accepted** — ten named stages across P7 resolve and P8 atomic commit,
  data-driven material/penetration math, bounded ray and blast occupancy, a plan
  bounded in mutation units, server-configured limits and protection policy, typed
  versioned dirty regions on the existing coalescing invalidation queue, a
  Voidcraft-owned split observation with a safe deferral, aggregate-only
  disclosure, and a threat model. Proved by golden, geometry, causal, fan-out,
  burst, lifecycle, threat, ownership, replication, inspector, and benchmark tests
  on every `./gradlew build`, plus a fake-adapter integration test that drives the
  real Issue #10 migration engine. This record is the contract Issue #24
  implements against. Production weapons, per-cell persisted integrity, real
  shield charge, atmosphere, fire, repair, and a balanced material table are
  explicit non-goals.
- **Decision date:** 2026-08-16
- **Owner:** [Issue #23](https://github.com/CrazyMan28/voidcraft-prime/issues/23)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0013](0013-six-region-shield-classification.md)
- **Verification harness:** `PenetrationMathTest`, `GridTraversalGoldenTest`,
  `ExplosionVolumeTest`, `DamageValueTest`, `DamagePipelineGoldenTest`,
  `DamageFanOutTest`, `DamageCausalTest`, `DamageBudgetBurstTest`,
  `DamageLifecycleTest`, `DamageThreatTest`, `DamageOwnershipTransferTest`,
  `DamagePipelineBenchmarkTest`, `DamageReplicationTest`, `DamageInspectorTest`,
  and `DamageOwnershipMigrationIntegrationTest`, all on every `./gradlew build`
- **Evidence:** [`verification/issue-23-damage-pipeline`](../../verification/issue-23-damage-pipeline/README.md)

## Context

Weapons must cause shield, armor, block, component, explosion, topology, and
atmosphere consequences without unbounded world mutation or corrupting
Valkyrien Skies ship ownership. Issue #23 needs an approved pipeline, data
contracts, budgets, protection policy, and split/merge transaction behaviour
before Issue #24 builds the production damage engine.

ADR-0002 already froze structure in P3–P7, resolved interactions in P7, committed
atomic plans in P8, and required P7 to keep a **tick-local buffer** so a second
hit in one tick sees what the first already did. ADR-0003 already set
mutation-plan budgets and declared `damage-burst` a stress fixture. ADR-0005,
ADR-0008 and ADR-0010 measured that Valkyrien Skies 2.4.11 emits no
identity-level split; Issue #10 already owns `enqueueOwnershipMigration`,
`TopologyInvalidation`, and `BoundedInvalidationQueue`. ADR-0013 classifies a hit
into one of six ship-local shield regions. This record does not re-decide those
facts; it consumes them.

## Decision D1 — Ten named stages, P7 resolve / P8 commit

| Stage | Phase | Input | Output / failure |
|---|---|---|---|
| Weapon / projectile | P7 | `DamageHit` (world impact, optional incoming, integer energy, stand-in shield cap and bypass permille, ray or blast, cause ref, sequence) | `INVALID_HIT` if the bound frame is missing, the version mismatches, scale is not 1.0, or the radius is past the configured cap |
| Shield resolution | P7 | absorb cap | `EnergyAccount.shieldAbsorbed` |
| Bypass | P7 | bypass permille 0..1000 | `bypassed` is provenance inside residual, not a third addend |
| Material / armor | P7 | `MaterialCatalog` | profile for the occupied type, or `voidcraft:default` |
| Penetration | P7 | integer strike | `CellStrike` with exact conservation |
| Block / component | P7 | occupancy + occupants | `BlockMutation` and `ComponentStrike` lists, bounded by the tier's maximum single plan |
| Secondary explosion | P7 | destroyed volatile cells | `SecondaryProposal` list — never resolved in this plan, never recursive |
| Mutation commit | P8 | admitted `DamagePlan` | whole or not at all, with a bounded undo log |
| Topology invalidation | P8 | committed dirty cells | one versioned `TopologyInvalidation` carrying a `BlockRegion` and typed `InvalidationTopic`s |
| Causal feedback | P8 | committed plan | `WEAPON_HIT` then `DAMAGE_COMMIT`, both carrying the hit's own `causeRef` and dirty region |

Schema version is 1. Units are integer damage-energy (dimensionless prototype
units; Issue #24 may attach joules without changing identities). Tolerance is
exact integer equality — there is no floating-point term anywhere in the ledger.
Geometry is double-precision only inside the ray walk, whose cell membership rule
is `ModelPoint.containingCell()`'s floor and whose ties are broken by a total
order, so the walk is exactly reproducible without an epsilon.

A client origin is refused before any hull read.

## Decision D2 — Integer energy identities and the rounding rule

Two identities hold for every resolved hit, and the record refuses to exist if
either fails:

```
incoming == shieldAbsorbed + residual
residual == armorSpent + toughnessSpent + leftoverExit + stopped
```

`bypassed` is counted inside `residual`. Shield absorb and bypass permille are
Issue #21 / #22 stand-ins; charge is not reduced here. The bypass share is
`floor(incoming * permille / 1000)`: a hit too small to carry a whole unit past
the shield carries none. That floor is the only rounding rule in the model and it
is pinned by test.

`PenetrationMath.strike`: if incoming energy is at most armor class, the cell is
undamaged and every unit is booked as `armorSpent`. Otherwise armor is paid,
integrity removed is `min(profile.integrity, floor(work / toughness))`, leftover
continues only when the cell is destroyed, and an undestroyed remainder is folded
into `toughnessSpent` so the cell identity stays exact. `stopped` is reserved for
Issue #24 per-cell remaining hit points and is zero in this prototype.

`leftoverExit` means *energy that left the plan*: off the far end of the walk, or
at the plan's unit ceiling (D5). Both are the same accounting fact — energy this
plan did not spend on this ship — and neither is silently discarded from the
ledger.

## Decision D3 — Data-driven materials, with declared balance boundaries

`MaterialProfile` is integrity, toughness, armor class, a remnant `BlockTypeId`,
and a `SecondaryBlast`. Unknown types receive `voidcraft:default` (1/1/0/AIR,
inert). The Ship API still does not answer hardness: inventing one would make the
adapter decide a gameplay question, which ADR-0006 forbids.

Balancing every block is a non-goal, but the **range a balance number may occupy
is part of this contract**, because it is what keeps a resolve bounded and its
arithmetic exact:

| Field | Range |
|---|---|
| integrity | 1..1024 |
| toughness | 1..4096 |
| armor class | 0..16777215 |
| `destroyCost()` | at most 16777216, which is also the largest energy one hit may carry |

The armour endpoint is one below the energy boundary so that it is *reachable*:
the cheapest possible block still costs one point of toughness, so an armour
class equal to the boundary could never satisfy the destroy cost and the range
endpoint would be a number no profile could hold.

The destroy-cost row is the binding one: one cell can always in principle be
destroyed by one hit, and no plan-wide sum of per-cell spend can overflow an
`int`. Maximal armour and maximal integrity therefore cannot be combined. A
profile outside these ranges is refused at construction.

## Decision D4 — Named occupancy, never an all-block scan

A ray is an Amanatides–Woo walk in model space. Cell membership is
`ModelPoint.containingCell()` (floor). A direction whose squared length underflows
to zero visits only the origin cell. Equal-axis crossings advance X, then Y, then
Z, in the negative octants exactly as in the positive one. A blast is the integer
Euclidean ball `dx²+dy²+dz² ≤ r²`, ordered by distance-squared then x, y, z.
Chebyshev cubes were rejected: they over-include corners.

The ball is **selected**, not materialised: a bounded max-heap of `maxCells`
keeps the nearest candidates and evicts the rest during enumeration, so the
retained set is O(maxCells) rather than O((2r+1)³). The candidate sweep is still
`(2r+1)³` integer tests, which is why the radius is capped.

How many cells a hit may **sample** is `maxScanCellsPerHit`, a separate server
limit from the mutation budget. Using the budget as the cell cap made a
projectile's geometric reach a function of the victim's tier, and made a hollow
hull immune: the nearest 96 cells of a blast fired into an empty compartment are
all air, so the plan spent nothing and destroyed nothing while reporting a clean
resolve. Sampling a cell and committing a mutation are different costs and have
different limits.

A blast radius past the server's configured cap is `INVALID_HIT` **before any
cell is named**. Energy walks occupied cells in order; leftover continues through
air. A destroyed cell becomes its remnant (`RemoveBlock` for air). There is no
global hull health.

Any `REGION_NOT_RESIDENT` sample **taken to build the mutation list** defers the
whole interaction; chunk loading is never performed to finish a hit. The
read-only connectivity sweep of D7 is not part of that list: a neighbour it
cannot see makes the *observation* `INCONCLUSIVE`, which is precisely what that
verdict means, and does not throw away a hit whose own cells were all resident.

## Decision D5 — Two budgets, a bounded plan, and re-resolution

One mutation unit is one block mutation or one component health change.
ADR-0003's mutation row gives **two different numbers** per tier, and they are
enforced at different stages:

| Tier | Commit units per tick | Maximum single plan |
|---|---:|---:|
| S-Patrol | 64 | 96 |
| L-Capital | 192 | 384 |
| M-Mega | 320 | 640 |
| Fleet | 256 | 512 |

- **Maximum single plan** bounds one resolved plan. The walk stops when the next
  cell would not fit — *before* charging that cell's energy — and the plan is
  marked `truncated`. Counting cells instead of units would not achieve this: a
  cell may hold any number of occupants, and a 96-cell ray with one component per
  cell is 192 units.

  `truncated` means exactly *"the resolve stopped with energy still in hand and
  cells it was not allowed to look at"*, which covers both the unit ceiling and
  the scan cap. A ray that overpenetrates and leaves the hull is reported the
  same way, because this prototype cannot distinguish "left the ship" from "ran
  out of scan budget" — a weapon range belongs to Issue #24's projectile, not to
  the damage resolver.
- **Commit units per tick** bounds the sum admitted in one tick. ADR-0002's
  forward-progress guarantee admits the tick's first plan even when it alone
  exceeds this; later plans that would exceed it are `BUDGET_DEFERRED` and must
  be **re-resolved** against fresh state with a new sequence. A deferred plan is
  never replayed.
- **Server units per tick** is the total-work limit across all ships. Per-ship
  budgets say nothing about a hundred ships being shot at once, which is the
  shape of `damage-burst`. A plan past the total is `SERVER_BUDGET_DEFERRED`; a
  ship's first plan of the tick outranks it, so no ship is starved by ships that
  resolved earlier. It resets on the **tick stamp** every pipeline already
  passes to `beginTick`, idempotently, rather than on a separate server-level
  call: a total that silently never resets is not a per-tick budget, it is a
  one-shot that starves every ship after a dozen ticks.

Per-tick command rate is 8 resolves per ship. Overflow is `RATE_LIMITED`, and it
is charged **after** the replay watermark so a flood of replayed packets is
counted as replay rather than eating the rate legitimate hits need.

**Ordering.** Inside one tick, plans commit in admission order — the order they
were offered — and it is enforced, not merely stated: a plan offered while an
earlier admitted plan is still pending is `BUDGET_DEFERRED`. Without that, a
caller who committed the later plan first left the earlier one to fail its own
sequence check and vanish, after its budget had been charged and its removals
staged. Across ticks, ordering is the per-ship strictly increasing sequence.
There is no ordering guarantee between ships, and none is needed: a plan may only
touch the ship it resolved against.

**Coalescing** is not re-invented here. A commit produces one
`TopologyInvalidation`, and `BoundedInvalidationQueue` already collapses a
same-ship burst — which is exactly the shape of damage — into one obligation with
an exact `causeCount`.

Queue metrics are admitted / units used / deferred / server-deferred / truncated
/ rate-limited / first-plan flag. `damage-burst` remains a stress fixture:
backpressure is expected and is asserted, not merely permitted.

## Decision D6 — Configuration, protection, salvage, and interruption

Every limit the pipeline enforces is a field on `DamageConfig` — tier, blast
radius cap, partition visit budget, per-ship resolve rate, server total — with
validated ranges, not a constant in the resolver. An operator tightens a server
without a code change, and a test can prove which limit did the work.

Protection is **server configuration too**, and it is behaviour rather than a
number, so it is a `ProtectionPolicy` the pipeline holds for its lifetime. No
caller hands in a per-hit verdict: a caller that could supply the verdict would
be the thing deciding the policy. The adapter never evaluates it (ADR-0006 D6). A
deny is `PROTECTED` and consumes the sequence, so a retry cannot bypass the hook
by replaying. Salvage and rollback are the same hook — `SALVAGE` is a reason
token, not a second API.

A resolved plan that is not committed leaves occupancy unchanged, and the next
`beginTick` discards the staged view rather than leaking it forward (save
interruption). Inside the tick, P7's own decisions stay visible to P7 — that is
the staging buffer — until the plan dies.

P8 is whole or not at all. The commit records a **bounded undo log**, sized by
the plan's own mutation units rather than by the ship, and on any escape restores
occupancy, component health, the committed-sequence watermark, the published last
commit, the invalidation version, **and the plan's contribution to the tick-local
view**, before rethrowing. That last one is not a detail: a rolled-back commit
whose staging survived would have the rest of the tick resolve through cells that
still exist, which is the same failure the staging buffer was added to prevent,
inverted. A plan refused at P8 for any other reason is unstaged the same way.

Unload is `SHIP_NOT_LOADED`. A duplicate or reordered sequence is
`STALE_SEQUENCE`. A cross-ship plan is `CROSS_OWNER`, in resolve and in commit. A
stale epoch is `EPOCH_SUPERSEDED`, in resolve and in commit. A plan offered
outside the tick that admitted it is `BUDGET_DEFERRED`, and admission is keyed on
**plan identity** rather than the hit id, so a forged plan wearing an admitted
id commits nothing.

## Decision D7 — Split observation is not a VS identity event

After the planned removals, a bounded 6-connected BFS from the occupied
neighbours of the cut reports `CONNECTED`, `DISCONNECTED`, or `INCONCLUSIVE`
(default visit budget 256). It never mints a `ShipKey`.

Three properties make the verdict trustworthy:

1. **Only cells that actually become empty are part of the cut.** A destroyed
   cell whose remnant is a solid block still conducts; counting it as a cut
   reported a severed hull that was never severed.
2. **The walk is deterministic.** The cut is iterated in the caller's order, not
   through a `Set.copyOf` whose iteration order the JVM randomises per run —
   which made the verdict differ between runs on asymmetric hulls.
3. **A truncated walk is never a split.** Not reaching a seed is evidence of a
   severed hull only when the walk exhausted what it could see.
4. **The walk is multi-source.** Every seed advances together, one cell each per
   round, sharing the budget. A single-source walk made the answer depend on
   which seed came first: start in a small severed fragment and it exhausts and
   says `DISCONNECTED`; start in the enormous other half and the budget runs out
   and it says `INCONCLUSIVE`, for identical geometry. Round-robin removes that,
   and finds a small severed fragment however large the rest of the ship is.
   `DISCONNECTED` is concluded only when a whole *merged component* is exhausted,
   never when one source's own frontier happens to empty into another's.
5. **The seed sweep spends the same budget.** A large cut has `6·|cut|` candidate
   neighbours; leaving that sweep unbounded would let the observation cost far
   more than the configured ceiling. `SplitObservation` refuses to exist if it
   reports visiting more cells than its budget.

On a ship larger than the visit budget, a cut whose fragments both exceed the
budget reports `INCONCLUSIVE`. That is a deliberate, bounded answer, not a missed
one.

`INCONCLUSIVE`, and `DISCONNECTED` without caller-supplied successor evidence,
are the supported **safe deferral**: emit `DAMAGE_TOPOLOGY` and keep the existing
identity. `DamageOwnershipTransfer` queues Issue #10's
`enqueueOwnershipMigration` only when the caller already holds a successor, with
the plan's dirty region as the migration region. That is the policy VS 2.4.11
evidence supports; it does not assume engine split/merge semantics beyond it. A
merge — two pieces rejoined — is the same observation reporting `CONNECTED`, and
it migrates nothing.

## Decision D8 — Component targeting and topology fan-out

A component is named by its stable `ComponentKey` and ship-local cell. A
destroyed cell maps occupant health to zero; a partial integrity hit reduces
current health by `integrityRemoved`, capped at zero.

Because P7 resolves against a tick-local view, a component's `healthBefore` is
what this tick has already done to it, not what the last commit left. Without
that, two same-tick hits would each carry an absolute `healthAfter`, and
committing them in order would let the second *resurrect* a component the first
destroyed.

Fan-out is a versioned `TopologyInvalidation` carrying the plan's bounding
`BlockRegion` and typed topics, offered to the existing bounded queue after
commit — a region, not a bare topic set:

| Condition | Topics added |
|---|---|
| always | `DAMAGE_TOPOLOGY` |
| shield absorbed anything | `SHIELD_STATE` |
| any block mutation | `COMPONENT_DISCOVERY`, `COMPONENT_INDEX`, `POWER_TOPOLOGY`, `ATMOSPHERE_TOPOLOGY`, `SENSOR_TOPOLOGY`, `STATION_STATE` |
| any component strike | `COMPONENT_INDEX`, `POWER_TOPOLOGY`, `PROPULSION_STATE`, `SHIELD_STATE`, `SENSOR_TOPOLOGY`, `STATION_STATE` |

Crew tasks ride `STATION_STATE`: ADR-0018 binds a station to a ship-local cell,
so a removed cell or a struck occupant can retire the seat a task was standing
at. Presentation is deliberately **not** a topic — it is a journal consumer, so
effects derive from the committed `WEAPON_HIT` / `DAMAGE_COMMIT` record rather
than from a speculative client hit. Both entries declare `PRESENTATION` and
`TASK` alongside `DIAGNOSTIC` and `ALERT`.

Atmosphere, fire, and repair are not implemented; they receive a dirty topic so
Issue #24 can subscribe. Damage at tick T affects those systems at T+1
(ADR-0002).

## Decision D9 — Clients never submit outcomes

`DamageHit` names no cells and no component outcomes. `DamageCommands` refuses
every `CLIENT` origin before a hull sample, at the command surface and at the
pipeline behind it. `claimCells` exists so a spoofed block list has a named entry
point, and it is refused without reading the list. No caller — client or server —
can hand in a protection verdict.

Owners and allies receive aggregate-only projections (sequence, energy, mutation
units, partition). Unauthorized observers receive `omitted()`, not a redacted cell
list, and an omitted projection cannot be constructed carrying any field. The
inspector is bounded and does not list cells.

## Decision D10 — Threat model

| Abuse | Response |
|---|---|
| Client-origin resolve or commit | `UNAUTHORIZED_ORIGIN` before hull reads |
| Spoofed affected-block list | `claimCells` refused unread; hit record cannot carry cells |
| Replay / reordered sequence | `STALE_SEQUENCE`, charged before the rate budget |
| Forged plan on an admitted hit id | `BUDGET_DEFERRED`; admission is keyed on plan identity |
| Invalid projectile (negative or over-boundary energy, bad bypass, non-unit scale, ray with a radius, radius past the configured cap, an impact so far away its model point leaves the block index range) | construction refusal or `INVALID_HIT`, never an unchecked exception escaping P7 |
| Command flood | `RATE_LIMITED` (8 / tick per ship) |
| Unbounded blast | radius cap, bounded selection, plan unit cap, no recursive secondary |
| Fleet-wide flood | `SERVER_BUDGET_DEFERRED` against the server total |
| Grief / salvage | server-configured `ProtectionPolicy`; a denial consumes the sequence |
| Cross-owner mutation | `CROSS_OWNER` in resolve and in commit |
| Client information leak | unauthorized projection is empty; journal payloads name no cells |

## Measured behaviour

Resolve-only timings, hull built outside the clock, 200 warm-up and 2000 measured
iterations per fixture, on a 4-vCPU Linux x86-64 container running OpenJDK
17.0.19. These are one host, not the unregistered `ref-server` ADR-0003 D1
reserves absolute budgets for, so nothing in the suite fails on a timing.

| Fixture | Units | Dirty cells | Split visits | Truncated | min | p50 | p95 | max |
|---|---:|---:|---:|---|---:|---:|---:|---:|
| `ray-8` — 8 plates, 32 energy | 8 | 8 | 0 | yes | 46 µs | 78 µs | 144 µs | 7071 µs |
| `blast-r3` — radius 3 into a solid 7³ | 96 | 96 | 155 | yes | 77 µs | 137 µs | 196 µs | 6290 µs |
| `blast-r16-dense` — radius 16 into a solid 33³, the configured maximum | 96 | 96 | 246 | yes | 1601 µs | 1796 µs | 1973 µs | 9550 µs |
| `bar-cut-600` — cut a 600-cell bar | 1 | 1 | 256 | no | 83 µs | 94 µs | 190 µs | 3438 µs |

The pathological case is the point: a radius-16 blast into solid matter sweeps
35937 candidate cells, samples at most the configured 1024 of them, and still
produces exactly 96 mutation units and at most 256 split visits — and reports
`truncated`, so nobody mistakes a clipped blast for a complete one. `bar-cut-600`
is the control: it spends all its energy, so it is not truncated. The maxima are
JIT and GC noise on a shared container, which is why the assertions are on units,
visits and truncation rather than on microseconds.

## Rejected options

| Option | Reason rejected |
|---|---|
| Global hull health | Explicit non-goal; hides physical consequence |
| Destroy an unbounded volume | Explicit non-goal; radius cap, bounded selection, and plan unit cap exist |
| Cap the plan by cells walked | A cell may hold any number of occupants; the budget is denominated in units |
| Minecraft block hardness | Ship API must not decide a gameplay question |
| Materialise and sort the whole ball, then truncate | O((2r+1)³) retained where O(maxCells) suffices |
| Invent a VS split identity | Contradicts ADR-0005/0008/0010 evidence |
| Treat a solid remnant as a cut | Reports a severed hull that is still connected |
| Seed the split walk from a `Set.copyOf` | JVM-randomised iteration order made the verdict non-deterministic |
| Resolve against committed occupancy only | ADR-0002 requires a tick-local buffer; without it a second same-tick plan resurrects a destroyed component |
| Replay a deferred plan | ADR-0002: re-resolve, do not commit stale mutations |
| A single-source connectivity walk | Makes the verdict depend on which seed came first |
| Use the mutation budget as the cell-scan cap | Makes a projectile's reach a function of the victim's tier, and a hollow hull immune |
| Reset the server total on a separate server-level call | It silently never resets when nobody makes the call |
| Let the caller pass the protection verdict | The caller would be the policy; Issue #23 requires it server configured |
| Let the client name cells or outcomes | Authority leak |
| Recurse secondary explosions in one plan | Unbounded mutation in a single P8 commit |
| A bare topic set as the topology obligation | The invariant says typed dirty *regions*; `TopologyInvalidation` already exists |
| Implement atmosphere / fire / repair | Explicit non-goals; dirty topics only |

## Unresolved policy for Issue #24

1. Per-cell remaining integrity persistence, so `stopped` becomes non-zero and a
   partial hit survives a reload.
2. Real shield charge reduction and frequency bypass numbers (Issues #21, #22).
3. Whether a `DISCONNECTED` observation should quiesce the ship until a measured
   VS split arrives, or only dirty topology.
4. Production remnant types and the full material table, including which
   materials detonate and how hard.
5. Salvage inventory hooks beyond the protection reason token.
6. Who submits a `SecondaryProposal` as a real hit, and with what delay: this
   record fixes the shape and the no-recursion rule, not the scheduler.
7. Whether the server total-work limit should be tier-weighted or flat once the
   `ref-server` fixture exists to measure it against.
8. A weapon range on the projectile, so that a ray which leaves the hull is
   distinguishable from one that exhausted the scan cap.
9. Interest and sensor scoping of the damage projection. Issue #23's multiplayer
   clause asks for "interest/sensor-appropriate" results; `DamageProjector`
   gates on `ObserverRelation` alone, because the contact model is Issue #34's
   (`ObserverRelation`'s own record defers it there). The authority half — that a
   client never submits cells or outcomes, and an unauthorized observer receives
   nothing — is satisfied here; the interest half is deferred.

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew build
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode verifySelectedPins
./gradlew checkLifecycleEvidence checkForceEvidence
scripts/dedicated-server-smoke.sh
scripts/client-smoke.sh
scripts/gate-failure-experiments.sh
```
