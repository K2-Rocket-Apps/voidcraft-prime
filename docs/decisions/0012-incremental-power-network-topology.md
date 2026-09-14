# ADR-0012: Incremental power-network topology, ownership, and thread policy

- **Status:** **Proposed** — two bounded algorithms, a full-rebuild oracle, randomized
  and fixture tests, async stale/cancel/unload behaviour, and instrument-mode
  benchmarks run on every `./gradlew :voidcraft-domain:test`. Absolute ADR-0003
  tick budgets remain blocked on the unregistered `ref-server`.
  **Issue #15 implemented the production consumer**: conduit/breaker/generator/
  storage/consumer component types with physical discovery rules, component
  events as the only graph mutation path, breaker-to-incident-edge mapping,
  validated engineering switch commands, P4 wiring, dirty-only persistence in
  `voidcraft-persistence`, aggregate-only replication, and a bounded power
  inspector; the system-level suites below prove it against the same oracle.
- **Decision date:** 2026-08-14
- **Owner:** [Issue #14](https://github.com/CrazyMan28/voidcraft-prime/issues/14)
- **Prerequisites:** [ADR-0002](0002-boundaries-authority-tick-thread-model.md),
  [ADR-0003](0003-scale-tiers-budgets-fixtures-replication-profiling.md),
  [ADR-0010](0010-incremental-component-discovery-causal-topology.md)
- **Verification harness:** `PowerConnectivityOracleTest`, `PowerFixtureTest`,
  `PowerTopologySchedulerTest`, `PowerAsyncJobTest`, `PowerPersistenceTest`,
  `PowerTopologyBenchmarkTest`, and `PowerValueTest` on every build; Issue #15
  adds `PowerNetworkSystemTest`, `PowerNetworkBurstTest`, `PowerCommandsTest`,
  `PowerLinkExtensionCodecTest`, `PowerTickDriverTest`,
  `PowerPersistenceStoreTest`, `PowerReplicationTest`, `PowerInspectorTest`,
  `PowerResultTest`, and the fake-adapter `PowerNetworkIntegrationTest`

## Context

Physical conduits must disconnect downstream systems when damaged, but a mega
ship cannot flood-fill every block or rebuild every network every tick. Issue #10
already emits `POWER_TOPOLOGY` invalidations. This record chooses the graph,
the incremental algorithm, the async/staleness contract, and the allocation
surface Issue #15 and #16 must implement against.

This issue does not place power blocks, run a flow solver, or integrate heat.
The prototypes are synthetic graphs in `voidcraft-domain`. They are the
production candidate's executable specification, not a placeholder registry.

## Decision D1 — Nodes, undirected edges, and conduction

A ship's power graph is owned by Voidcraft, per `ShipKey`, in ship-local block
cells. Valkyrien Skies types do not appear.

| Entity | Identity | Meaning |
|---|---|---|
| Node | `PowerNodeId` | One conduit, generator, storage, consumer, or breaker. Issue #15 mints this from `ComponentKey`. |
| Edge | `PowerEdgeId` | One undirected link. Endpoints are stored with the smaller node id first. |
| Network | `PowerNetworkId` | One connected conducting component. Session-stable, not a persistence key. |

A node conducts iff it is not damaged. An edge conducts iff it is enabled, not
damaged, and has positive capacity, and both endpoints conduct. Breakers and
switches are `enabled` flags on incident edges; Issue #15 maps a breaker
component onto those flags together. Declared node capacity is an abstract unit.
Issue #16 owns watts, allocation, and heat.

Self-loops are refused. Parallel edges are allowed and remain conducting
alternates until removed.

## Decision D2 — Spanning forest with rebuild fallback is the production algorithm

Three engines consume the same `PowerGraph` and must match a partition
fingerprint that ignores network ids:

| Engine | Role |
|---|---|
| `SpanningForestEngine` | **Chosen for Issue #15.** Adds and non-tree deletes update assignment in constant time. A tree-edge delete, node isolation, or mixed/in-flight batch falls back to a bounded component rebuild. |
| `AffectedNetworkEngine` | Viable alternative. Every conduction-changing edit rebuilds the closed seed set. Correct, simpler, and no cheaper than the forest on a whole-network split. |
| `FullRebuildOracle` | Tests only. Every mutation dirties every conducting node. Never a production per-tick behaviour. |

The rebuild is `BoundedComponentRebuild`: a visit-budgeted BFS that does not
mutate the live assignment until it finishes, so a tick that runs out of budget
cannot publish a half-split. Starting a job only enqueues seeds; conducting
neighbours are discovered inside `pump`, so a mutation cannot walk a network on
the game thread before the budget applies. A mutation that arrives while a
rebuild is pending **unions unfinished work (in-flight BFS plus claimed old
network members) with the new seeds** rather than replacing it; a narrower
restart was measured to drop in-flight splits.

On this host a localized bridge cut of two 16-node cliques beside an untouched
64-node chain cost **32 visits** for both incremental engines and **96 visits**
for the oracle. Visit count is the comparable metric. Wall-clock percentiles
are instrument-mode on a four-vCPU KVM guest and must not be cited as an
ADR-0003 budget result.

## Decision D3 — Network ids survive incremental split/merge, not reload

After a split, the larger remnant keeps the old `PowerNetworkId`. A tie keeps
the remnant that contains the smaller node id. After a merge, the larger
network's id survives; a tie keeps the smaller id. Reloading a persisted graph
rebuilds ids from scratch. Node and edge ids are the durable identity.

## Decision D4 — Dirty work is previewed, bounded, and published in P4

Mutations apply on the game thread in P2 or P8. `PowerMutationPreview` reads
endpoints **before** apply so a removed edge still names its networks.
`PowerTopologyScheduler.pumpP4` is the P4 consumer:

1. Drain completed async jobs. Reject `STALE_SNAPSHOT`, `CANCELLED`,
   `EPOCH_MISMATCH`, `SHIP_UNLOADED`, `INPUT_TOO_LARGE`, `OUTPUT_TOO_LARGE`,
   and `BUDGET_EXHAUSTED`. A rejected job **clears in-flight state** and leaves
   the ship dirty so a later tick can resubmit. An ownership-invalid ship does
   not adopt the worker's topology; it only keeps the existing view unsolvable.
2. Examine at most `dirtyRegionsPerTick` dirty ships.
3. If the live graph is larger than max-input, `DEFER` without copying a
   snapshot.
4. Pump the live engine with `syncVisitBudget` (the ADR-0003 max-input value).
5. Otherwise a worker may finish from an immutable `PowerGraphSnapshot`.

The staleness key is `(ShipKey, ShipEpoch, topologyVersion)`. An edit on one
ship does not invalidate another. Workers never receive the live graph.
P5 reads `PowerPublishedView` only. A **dirty or ownership-invalid** view is
not solvable; the phase `DEGRADE`s rather than inventing a path. `apply`
marks the published view dirty immediately.

Job bounds are ADR-0003's topology-job table, injected per tier:

| Tier | Workers | Wall | Max input | Max output | Dirty regions / tick |
|---|---:|---:|---:|---:|---:|
| S | 1 | 4 ms | 8,192 | 4,096 | 32 |
| L | 2 | 8 ms | 65,536 | 16,384 | 96 |
| M | 3 | 12 ms | 262,144 | 65,536 | 192 |
| Fleet | 3 | 8 ms | 65,536 | 16,384 | 160 |

Ship admission is `dirtyRegions + workers` so the completion side can always
hold in-flight work. A further ship is `QUEUE_OVERLOAD`. The worker pool's
work queue is also bounded (`workers` slots); `submit` returns false on
overload.

Idle ships have no pending rebuild. Pumping them visits nothing.

## Decision D5 — Split, merge, unload, and interruption

Entering ownership-invalid (ADR-0010's `RECONCILING`) cancels in-flight jobs,
marks the published view unsolvable, and **clears dirty work** so P4 will not
publish a worker result that rebuilt with `ownershipValid == true`. Nodes are
retained. `migrate` moves explicitly listed nodes to a successor and **drops
edges whose endpoints would sit on different ships**. Both graphs are attached
and dirtied. Unregister cancels jobs. Cooperative `cancel()` on a running job
prevents publication.

Valkyrien Skies 2.4.11 still emits no identity-level split event. This scheduler
is the consumer; it does not invent an engine signal.

## Decision D6 — Allocation is a declared-capacity contract, not a solver

`PowerAllocationContract` exposes per-network declared generation, storage, and
demand from the published view, **keyed by ship** because network ids are
session-local. Issue #16 must keep

```text
generation + storageDischarge == consumption + storageCharge + unused + isolated
```

Topology does not compute discharge, charge, unused, or isolated energy. A
solver must refuse `ownershipValid == false` or `dirty == true`.
`PowerIsolationCause` is the topology provenance for a node omitted from the
published assignment.

**Amended by [ADR-0038](0038-physical-repair-and-emergency-cabling.md) D3
(Issue #33), narrowly.** This decision still describes every link at or above
`PowerRating.STANDARD_LINK_CAPACITY`, which is every link ordinary
infrastructure builds. A link deliberately rated *below* a standard
installation — today only an emergency cable — is **metered**, and where such a
link is also a cut link, P4 publishes it in `PowerDeliveryLimits` and the
allocator delivers no more than its rating across it. This is not the flow
solver the rejected-options table below refuses: the published segments of one
network form a tree, so each link's flow is determined rather than searched
for, no min cut of parallel links is computed, and a ship with no under-rated
link is not decomposed at all and pays nothing. The conservation identity above
is unchanged; watts that cannot reach a load become `unused` rather than
`consumption`.

## Decision D7 — Persist nodes and edges; rebuild derived state

Schema version 1 (`VCPW`) writes ship key, topology version, mint counters,
nodes, and edges. It does not write network ids, spanning-forest edges, or
dirty cursors. Reload decodes a new `PowerGraph` and `attach`es an engine.
Foreign magic, unsupported version, and truncated bytes are refused.

Measured encoded size on this host: **29.5–29.7 bytes per node+edge** at 150 and
1,500-node rings. The cost is proportional to the graph, not to authored blocks.

## Measurements (instrument mode, not `ref-server`)

Host: Linux 4 vCPU KVM, 31 GiB, Ubuntu 24.04, Gradle toolchain **JDK 17**.
`assertion-mode instrument`. Profile `harness-host-a`. These numbers may be
compared to a later run on the same class of host; they must not be used to
assert ADR-0003 phase budgets.

| Workload | Forest visits | Affected visits | Oracle visits | Notes |
|---|---:|---:|---:|---|
| Localized bridge cut beside an untouched 64-node chain | 32 | 32 | 96 | Visit count is stable |
| Localized cut, 31 repeats, nearest-rank | p50=p95=p99=24 visits | — | — | ns p50 1.97 ms, p95 4.18 ms, p99 20.3 ms |
| Worst-case split of a 40-node damaged network | 40 | — | 104 | Spare chain is not visited |
| Idle 1,500-node ring, 10,000 pumps | 0 | — | — | 0.99 ms total |
| Persist 150-node ring | — | — | — | 8,898 bytes |
| Persist 1,500-node ring | — | — | — | 88,548 bytes |

A first-run wall-clock comparison between engines is not evidence: the forest
fixture is constructed first and pays JIT. Visit counts are.

## Rejected options

| Option | Reason rejected |
|---|---|
| Per-tick full flood fill | Explicit non-goal; idle cost would be the whole graph |
| Union-find without delete support | Cannot split a damaged conduit |
| Holm et al. poly-log dynamic connectivity | Complexity with no measured consumer at 6,000 components |
| Cube-only rebuild as the production algorithm | Checkerboard edits dirty every cube; still a useful fallback if Issue #15 measures one |
| Mutate the live graph on a worker | ADR-0002; snapshots only |
| Close the rebuild scope in `onMutations` | Unbounded game-thread walk before the visit budget |
| Cut the closing edge of a ring to force a split | That edge is the non-tree extra; the ring stays connected |
| Persist network ids | They are reconstructible; node ids are the durable key |
| Choose the algorithm from big-O alone | Both incremental engines were executed on the same fixtures |
| Claim an absolute P4/P5 budget on this host | No `ref-server`; ADR-0003 D1 forbids it |

## Consequences for Issue #15

- Register conduit/breaker/generator discovery rules with `POWER_TOPOLOGY`.
- Apply graph mutations from those component events; do not scan the ship.
- Use `SpanningForestEngine` behind `PowerTopologyScheduler`.
- Keep the oracle in tests.
- Wire P4 through the tick driver; P5 must read `PowerPublishedView`.
- Persist through `PowerGraphCodec`. The prototype codec lives in
  `voidcraft-domain`; Issue #15 wires the bytes into `voidcraft-persistence`.
- Do not implement allocation, heat, or UI.

## What is still not proven

| Claim | Status |
|---|---|
| Absolute ADR-0003 `voidcraft.tick.p4` / `p5` | blocked on `ref-server` |
| Live VS identity split as a topology trigger | documented absence (ADR-0005 O5) |
| Minecraft block conduction and discovery rules | Issue #15: rules registered, proved through the fake Ship API; in-game block/item content is a later content issue |
| Allocated flow and priorities | Issue #16, recorded as ADR-0016 |
| Heat, coolant, overload | Issue #17 |

## Verification

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests dev.voidcraft.model.power.* \
  :voidcraft-domain:test --tests dev.voidcraft.domain.power.* checkFormat
./gradlew checkArchitectureSources checkArchitectureBytecode
./gradlew build
```
