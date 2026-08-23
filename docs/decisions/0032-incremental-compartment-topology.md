# ADR-0032: Incremental compartment topology, connection identity, and thread policy

- **Status:** **Proposed** — two bounded incremental engines, an independent offline
  flood-fill oracle, randomized differential storms, async stale/cancel/unload/split
  behaviour, and instrument-mode benchmarks run on every
  `./gradlew :voidcraft-domain:test`. Absolute ADR-0003 tick budgets remain blocked
  on the unregistered `ref-server`. Issue #28 owns the production wiring, and delivered it in
  [ADR-0033](0033-production-compartment-topology-wiring.md).
- **Decision date:** 2026-08-23
- **Owner:** [Issue #27](https://github.com/CrazyMan28/voidcraft-prime/issues/27)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md),
  [ADR-0020](0020-authoritative-damage-pipeline.md),
  [ADR-0027](0027-authoritative-production-damage-engine.md)
- **Verification harness:**
  [`verification/issue-27-compartment-topology`](../../verification/issue-27-compartment-topology/README.md);
  `CompartmentValueTest`, `CompartmentSemanticsTest`, `CompartmentOracleEquivalenceTest`,
  `CompartmentEngineBehaviourTest`, `CompartmentSchedulerTest`, `CompartmentAsyncJobTest`,
  and `CompartmentBenchmarkTest` on every build

## Context

Sealed rooms and breaches need compartment topology, but a mega ship cannot flood-fill
every air block every tick, and damage can split compartments adversarially while
Valkyrien Skies' own air-pocket system is evolving and disabled by default. Issue #23/#24
commit block mutations and fan out `InvalidationTopic.ATMOSPHERE_TOPOLOGY`; Issue #10
provides localized structure events. This record chooses the cell semantics, the
compartment and connection identity rules, the incremental algorithm, and the
async/staleness contract that Issue #28 must implement against and Issue #29's pressure
simulation must consume.

The prototypes are synthetic grids in `voidcraft-domain` (`dev.voidcraft.domain.atmosphere`)
over value types in `voidcraft-model` (`dev.voidcraft.model.atmosphere`). No Minecraft,
Fabric, or Valkyrien Skies type appears. This issue does not implement production
compartments, pressure, oxygen, flow, decompression, or bulkhead control.

## Decision D1 — Cell semantics: members, seals, connectors, and the vacuum rule

A ship's atmosphere mirror is a grid of 8×8×8-cell regions (`RegionKey`, `RegionState`),
one byte per cell, stored only for regions containing at least one non-air cell. Cells
carry a `CellSubstance` plus a bulkhead flag (`CellState`):

| Substance | Member? | Seals? | Meaning |
|---|---|---|---|
| `AIR` | **yes** | no | The only substance compartments count. Air–air faces conduct freely. |
| `SOLID` | no | yes | Seals every face absolutely. |
| `DOOR_OPEN` / `DOOR_CLOSED` | no | as connection | A controllable aperture; both states name the same connection. |
| `VENT` | no | as connection | Sealed to movement, permanently conducting as a connection. |
| `BREACH` | no | as connection | A damage-minted hull opening, permanently conducting. |

- **Vacuum is derived, not authored.** Air connected to any face leaving the
  stored-region bounding box is exterior. Unstored regions inside the box are *implicit
  all-air space* that compartments may span — a hold larger than one region has interior
  regions no block ever touched — and unstored regions outside it are vacuum. The offline
  oracle floods from the box's one-cell shell; the engines detect box-exit faces.
- **A breach keeps the room.** Damage mints `BREACH` connector cells, so a breached
  compartment keeps its identity and vents through an identified connection whose area is
  the cluster size. Air that merges with the exterior through free faces — a deconstructed
  wall — simply is exterior, and the room dissolves. Both behaviours are pinned by tests.
- **Bulkhead grading has no topological effect** (verified): it exists so Issue #29's
  bulkhead controllers and blast policy can find their cells without a second store.

## Decision D2 — Compartment and connection identity

| Entity | Identity | Meaning |
|---|---|---|
| Compartment | `CompartmentId` | One maximal free-face-connected interior air region. Session-stable. |
| Connection | `ConnectionId` | One maximal face-connected cluster of same-kind connector cells. Session-stable. |

- **Continuity policy** (one shared implementation, `ContinuityPolicy`): after a split,
  the largest remnant by overlap volume keeps the id, ties to the earlier anchor cell;
  after a merge, the largest constituent's id survives, ties to the smaller id; new
  groups mint in anchor order; ids never cross ships.
- **A door cycle is connection state, not topology.** `DOOR_OPEN` and `DOOR_CLOSED` are
  the same cluster; toggling flips the connection's conductance and republishes, with a
  measured partition cost of **zero** and a total cost — republication included — of
  p99 = 5 visits on both engines. This is the single most consequential semantic choice:
  door-heavy ships pay nothing for crew movement.
- A connection publishes only while it has at least two sides (vacuum counts as a side);
  a doorway inside one room is dormant. `open` for a mixed cluster is true when any cell
  conducts. Correctness compares `CompartmentChecksum` — sorted member groups with their
  boundary-face and breach aggregates, plus connections by kind, state, cells, and
  endpoint anchors — which is id-independent and puts the whole Issue #29 contract inside
  the differential gate.
- **Ids survive asynchronous publication.** A worker job is seeded with the last
  published view and the live engine's mint watermark, so its rebuild votes every
  compartment toward the id its cells already carried and mints fresh ids above the
  shared watermark; a scheduler test pins that the id-to-room mapping is unchanged by an
  async publish and by the live republication after it.

## Decision D3 — Region-graph decomposition is the production algorithm

Three engines consume the same `CompartmentGrid` and must match the oracle fingerprint:

| Engine | Role |
|---|---|
| `RegionGraphEngine` | **Chosen for Issue #28.** Per-region air components with face bitmasks; compartments are connected components over the region-component graph, with implicit all-air nodes for unstored in-bounds regions. An edit recomputes one 512-cell region and re-walks only the compartments it touches. |
| `FrontierFloodEngine` | Viable alternative. Cell-level labels repaired by complete-floods around the edit. Correct and simpler, but costs scale with affected *cell* counts and retained labels are ~1.7× larger. |
| `FullFloodOracle` | Tests only. From-scratch shell flood, deliberately sharing no code with the engines it judges. Never a production per-tick behaviour. |

Measured on the canonical fixtures (visit counts, publication included; this host's
wall clock is not an ADR-0003 claim):

- One wall block in a 7,448-cell hall: region **594**, frontier 17,703, oracle 31,295.
- Worst-case corridor split: region **596**, frontier 10,036, oracle 19,268.
- 324-cell catastrophic breach: both engines **1,298** (connection work), oracle 42,868.
- Nested-cavity shell edit: region **1,234**, frontier 17,675; checkerboard toggles cost
  both engines about 1,200 visits each.
- Mega-tier rebuild (1,200 compartments): region 280,906 visits and an estimated 416 KB
  retained; frontier 1,049,407 and 710 KB; oracle 356,339.
- Idle mega lattice: **0** visits over 10,000 unconditional pumps, both engines.
- Sustained damage burst (2,000 edits): region 539,584 visits against frontier 1,453,304,
  both settling with zero extra pumps.

The trade-off is real and recorded in both directions: for a single-cell edit inside a
small room the frontier engine is the cheaper one (capital-lattice per-edit p50 1,424
visits and 0.36 MB allocated against the region engine's 4,162 and 1.58 MB), because
its repair is the room while the region engine's unit is a 512-cell region plus a graph
walk and republication. The region engine is chosen because everything scale-sensitive
inverts that: large rooms (30x on the hall), splits, nested cavities (14x), full
rebuilds (3.7x at mega), retained bytes (1.7x), and damage bursts (2.7x). Its
publication map copies are the named allocation headroom. The frontier engine remains
the fallback and the executable cross-check.

## Decision D4 — Dirty work is staged, bounded, and published in P4

Writes apply on the game thread (`CellWrite`; Issue #10 structure events and Issue
#23/#24 breach commits both reduce to it). Engines observe each applied write with its
previous state and stage repair; `view()` always answers the last committed topology, so
a budget-bounded tick never publishes half a split (verified by single-visit pumping).

`CompartmentTopologyScheduler.pumpP4` mirrors ADR-0012's P4 contract: drain completed
jobs — rejecting `STALE_SNAPSHOT`, `CANCELLED`, `EPOCH_MISMATCH`, `SHIP_UNLOADED`,
`INPUT_TOO_LARGE`, `OUTPUT_TOO_LARGE`, `BUDGET_EXHAUSTED`, and ownership-invalid
results, which leave the ship dirty for resubmission — then examine at most
`dirtyRegionsPerTick` dirty ships in a rotating order so a fleet beyond the per-tick
bound cannot starve its tail, pump the live engine under `syncVisitBudget`, and
otherwise hand an immutable `CompartmentSnapshot` to a worker seeded with the last
published view for id continuity. The staleness key is
`(ShipKey, ShipEpoch, topologyVersion)`; an edit on one ship never invalidates another.
A superseding edit cancels its in-flight job; the staleness check is defence in depth,
and both paths are tested. Workers never see the live grid. Ship admission is
`dirtyRegions + workers`; the bounded executor refuses beyond its queue and refusal
leaves the ship dirty.

Because regions are immutable values, a snapshot is a shallow map copy: p50 16 µs at
mega scale, independent of cell count. Job bounds are ADR-0003's topology-job table with
declared units — input is **occupied regions** (mega is 252 against a bound of 262,144),
output is **compartment plus connection records**:

| Tier | Workers | Wall | Max input | Max output | Dirty ships / tick |
|---|---:|---:|---:|---:|---:|
| S | 1 | 4 ms | 8,192 | 4,096 | 32 |
| L | 2 | 8 ms | 65,536 | 16,384 | 96 |
| M | 3 | 12 ms | 262,144 | 65,536 | 192 |
| Fleet | 3 | 8 ms | 65,536 | 16,384 | 160 |

Budgets are honoured at unit granularity, and a test pins it against a mega grid at
attach: an engine finishes the atomic unit it starts — one 512-cell region scan or
recompute, one connector-cluster repair batch, or one frontier repair — so a pump may
overshoot by at most that unit. Publication is incremental and charged to the same
visit counter: connection records, aggregates, and the frozen lookup tables persist
between publishes, and a commit re-derives only the connections whose regions (or
adjacent cells) changed and the compartments whose figures moved. The frontier engine's
repair unit is one affected compartment, which is another reason it is not the
production choice.

## Decision D5 — Split, merge, unload, reload, and the moving box

- **Ship split** is region migration: `migrate` detaches whole regions to a successor
  grid and both ships re-derive from their remaining structure under pump budgets.
  Compartment ids do not cross ships. Valkyrien Skies 2.4.11 still publishes no
  identity-level split event (ADR-0005 O5); this scheduler is the consumer of Issue
  #23/#24's split observations, not the inventor of an engine signal.
- **Ownership-invalid** (ADR-0010 `RECONCILING`) cancels in-flight jobs, marks the
  published view unsolvable, and blocks publication until validity returns.
- **Reload re-derives from authored blocks.** Nothing derived is persisted: the mirror
  and topology rebuild through the same staged pipeline, producing an identical
  fingerprint under fresh ids (verified). The durable rebinding contract for Issue #29's
  gas state is the compartment's **anchor cell plus volume**, not its id.
- **A moving stored-region box forces a full rebuild.** Extending the hull outward or
  removing a box-surface region changes which space is implicit, and the prototype
  re-derives everything rather than reasoning incrementally across a moving exterior
  boundary; identity still survives through overlap votes, and implicit assignments
  whose regions fall outside the new box are purged so no phantom compartment of pure
  vacuum can outlive it (a defect independent review found and two regression tests now
  pin). Bounded perimeter reseeding is named future work; the sparse storms cross
  implicit interior regions and move the box while running.

## Decision D6 — What pressure simulation gets, without air-block iteration

`CompartmentPublishedView` is the Issue #29 contract:

- `CompartmentAggregates`: volume in cells, boundary faces, and a breached flag, all
  maintained by the engines — a flow tick reads compartments and connections and never
  iterates members.
- `CompartmentConnection`: kind, open state, area in cells, endpoint compartments, and
  whether the aperture reaches vacuum. Flow rate policy per kind belongs to Issue #29.
- `CompartmentLookup`: one bounded probe from cell to compartment for entities and
  targeted queries, answered from immutable per-region tables.
- A dirty or ownership-invalid view is not solvable; the phase degrades rather than
  flowing gas across a topology known to be behind.

The retained mirror is one byte per cell of stored regions (129 KB at mega tier), and
the region engine's derived state is an estimated 416 KB at mega tier — counted from
the live structures' arrays and entries rather than measured from the JVM heap — and
proportional to occupied regions rather than to authored blocks. Per-edit allocation is
measured as thread-allocated bytes and recorded per tier in the evidence.

## Measurements (instrument mode, not `ref-server`)

Host: Linux 4 vCPU KVM (Xeon 2.10GHz), 15 GiB, Ubuntu 24.04.4, Gradle toolchain JDK
17.0.19. `assertion-mode instrument`, profile `harness-host-a`. The committed run and
its exact lines live in
[`verification/issue-27-compartment-topology`](../../verification/issue-27-compartment-topology/README.md);
the headline figures are quoted in D3, D4, and D6. First-run wall-clock comparisons pay
JIT (the patrol-tier rebuild is the recorded example); visit counts are the comparable
metric, exactly as ADR-0012 recorded for power.

## Rejected options

| Option | Reason rejected |
|---|---|
| Per-tick full flood fill | Explicit non-goal; the oracle costs 31,295 visits where the chosen engine costs 572 |
| Valkyrien Skies air-pocket state as atmosphere truth | Evolving, disabled by default, and outside Voidcraft's authority boundary |
| Union-find over cells without delete support | Damage removes conduction; splits are the hard case |
| Poly-log dynamic connectivity (Holm et al.) | Complexity with no measured consumer; the region graph's affected-walk already beats the alternatives at 1,200 compartments |
| Cell-level labels as the production algorithm | Measured 6–31× more visits on large rooms and 1.7× the retained bytes; kept as the fallback and cross-check |
| Door toggles as partition edits | Doors cycle constantly; measured connection-only cost is 3 visits against a room re-flood |
| Instant vacuum on any hull opening | Kills gradual decompression; a breach is an identified connection with an area for Issue #29 to flow through |
| A dissolution threshold on breach area | Game-feel policy that belongs to Issue #29's flow model, not to topology truth |
| Persist compartment ids | Reconstructible; authored blocks are the persisted truth, and anchor-plus-volume rebinding survives reload |
| 16-cell regions | A single edit's local recompute becomes 4,096 cells; 512 keeps the repair unit close to the edit |
| Enumerating connections by scanning blocks each publish | Clusters are maintained incrementally; a publish touches only changed clusters |
| A global structure version for staleness | ADR-0002 forbids it; the key is per-ship (key, epoch, version) |
| Oracle sharing the engines' building blocks | A shared bug would vanish from the differential; the oracle is deliberately independent code |
| Mutate the live grid on a worker | ADR-0002; snapshots only |

## Consequences for Issue #28

- Subscribe to `InvalidationTopic.ATMOSPHERE_TOPOLOGY` and reduce Issue #10 structure
  events and Issue #23/#24 breach commits to `CellWrite` batches; damage mints `BREACH`
  cells rather than air. Do not scan the ship.
- Map real block states onto `CellSubstance` (solid, door, vent, bulkhead grading) at
  the adapter boundary.
- Use `RegionGraphEngine` behind `CompartmentTopologyScheduler`; keep the oracle and the
  frontier engine in tests. Wire P4 through the tick driver; consumers read
  `CompartmentPublishedView` only.
- Persist nothing derived; rebuild on load through the same pipeline, and carry the
  anchor-plus-volume rebinding contract to Issue #29.
- Do not implement pressure, oxygen, flow, decompression, or bulkhead control.

## What is still not proven

| Claim | Status |
|---|---|
| Absolute ADR-0003 `voidcraft.tick.p4` budgets | blocked on `ref-server` |
| Live VS identity split as a topology trigger | documented absence (ADR-0005 O5) |
| Bounded incremental repair across a moving stored-region box | full rebuild today; perimeter reseeding is named future work |
| Minecraft block-state mapping and event wiring | done: [ADR-0033](0033-production-compartment-topology-wiring.md) |
| Pressure, oxygen, flow, and decompression | Issue #29 |
| Decompression forces on entities | Issue #30 |

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.atmosphere.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.atmosphere.*'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
```
