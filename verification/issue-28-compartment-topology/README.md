# Issue #28 — Production compartment topology, seals, doors, bulkheads, breaches, and vacuum

Evidence for [Issue #28](https://github.com/CrazyMan28/voidcraft-prime/issues/28).
The decision record is
[ADR-0033](../../docs/decisions/0033-production-compartment-topology-wiring.md); the algorithm
and semantics it wires up are
[ADR-0032](../../docs/decisions/0032-incremental-compartment-topology.md).

## What runs, and when

Everything below runs on an ordinary build. There is no separate live Minecraft matrix for this
issue: the production path is sample, classify, write, publish, and it is exercised end to end
against the fake Ship API and two in-memory hull fixtures.

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
./gradlew :voidcraft-model:test --tests 'dev.voidcraft.model.atmosphere.*'
./gradlew :voidcraft-domain:test --tests 'dev.voidcraft.domain.atmosphere.*'
./gradlew :voidcraft-application:test --tests 'dev.voidcraft.application.atmosphere.*'
./gradlew :voidcraft-diagnostics:test --tests 'dev.voidcraft.diagnostics.atmosphere.*'
./gradlew :voidcraft-persistence:test --tests 'dev.voidcraft.persistence.atmosphere.*'
./gradlew test --tests 'dev.voidcraft.bootstrap.atmosphere.*'
./gradlew checkFormat checkArchitectureSources checkArchitectureBytecode
./gradlew build
```

Absolute ADR-0003 tick budgets are **not** asserted. The host is `harness-host-b` class
(4 vCPU KVM, Xeon @ 2.80GHz) — a different class from Issue #27's `harness-host-a`, so
wall-clock figures are not comparable between the two runs. Only `ref-server` may claim a phase
budget, and it remains unregistered.

## The correctness gate

Every settled production state is compared against `FullFloodOracle` — the same deliberately
independent offline flood fill Issue #27 judged its engines with — rebuilt from a snapshot of the
same mirror. The comparison is `CompartmentChecksum`, which is id-independent and covers member
partition, per-compartment boundary-face and breach aggregates, and connections by kind, state,
cells, and endpoint anchors.

That gate is applied after fourteen of the sixteen fixtures in `CompartmentTopologySystemTest` —
the two it does not follow, `idleShipsCostNothing` and `diagnosticsNameTheCause`, assert cost and
provenance rather than a partition — after every eight edits of a 240-edit randomized authored
storm, after a 24-burst damage storm, after asynchronous publication under a two-worker pool, and
after a region migration, on both ships.

The storms are the point: a classification bug anywhere in sample → classify → overlay → write
shows up as a divergence from an oracle that shares no code with it, rather than as a plausible
wrong answer.

## Acceptance criteria, and what covers each

| Criterion | Covered by |
|---|---|
| Physical hull/seal blocks produce correct compartments, volumes/boundaries, and vacuum connections | `CompartmentTopologySystemTest.hullPlatingSealsARoom`, `unknownBlocksSeal`, `permeableFittingsAreMembers`; `SealCatalogTest` |
| Doors, vents, bulkheads, and breaches create/remove explicit graph connections from real state | `ventsConnectRooms`, `doorsAreClosedUntilCommanded`, `doorToggleKeepsMembership`, `blastDoorsAreBulkheadGraded`, `damageMintsABreach`; `AtmosphereFakeShipIntegrationTest.doorsAreDiscoveredAndCommanded` |
| Localized add/remove/damage/repair edits split/merge only necessary regions and match the oracle | `CompartmentProductionBenchmarkTest.localizedEditsAreLocal` (p50 = max = 1 sample), `authoredStormMatchesTheOracle`, `repairHealsTheBreach` |
| Unload/reload/restart and supported ship split/merge reconstruct or reconcile deterministically | `CompartmentLifecycleTest` (all six), `CompartmentProductionStormTest.migrationSplitsBothShips`, `AtmospherePersistenceTest.breachesSurviveARestart` |
| Stale async jobs, overload, cancellation, and repeated edits converge without corrupting ids | `CompartmentProductionStormTest.asyncPublicationConverges` (two-worker pool, 60 interleaved edits), `damageBurstConverges`, `doorToggleKeepsMembership` (ids stable across cycles) |
| Diagnostics visualize/query compartment, boundary, connection, source version, dirty backlog, last cause | `CompartmentInspectorTest` (all seven) |
| Canonical/pathological tier benchmarks satisfy #27/#3 budgets | `CompartmentProductionBenchmarkTest.tierFixturesAreBoundedAndLocal` on Issue #27's own per-ship tier fixtures — patrol (30 compartments), capital (300), mega (1,200), which are ADR-0003's per-ship compartment counts — plus `catastrophicBreachAtCapitalScale`. Absolute wall-clock budgets stay blocked on `ref-server`; the sample counts are not, and are reported per tier below |

## Required tests and experiments, and what covers each

| Required | Covered by |
|---|---|
| Oracle comparison for deterministic and randomized topology edits | Every settled assertion (see above); `authoredStormMatchesTheOracle` runs 240 randomized edits over an eight-entry palette of six block types, with air twice so removals are as likely as placements |
| Door/vent/bulkhead/breach/vacuum integration on fake/live ships | `AtmosphereFakeShipIntegrationTest` against `FakeShipWorld`, with real `IncrementalComponentDiscovery` authoring the door component from the placed block |
| Damage/repair, rapid toggle, unload/restart, split/merge, stale async result | `damageMintsABreach`, `repairHealsTheBreach`, `doorCyclesReadNoBlocks` (31 cycles), `CompartmentLifecycleTest`, `migrationSplitsBothShips`, `asyncPublicationConverges` |
| Corrupt/old durable metadata reconstruction/migration | `AtmosphereCodecTest` (checksum, truncation, unknown schema both directions, implausible count, trailing bytes), `AtmospherePersistenceTest.unreadableFilesDegradeSafely` and `unsupportedSchemaIsReported` |
| Permissioned diagnostic query and no hidden enemy topology replication | `CompartmentInspectorTest.unauthorisedPrincipalsLearnNothing`, `authorisedPrincipalsAreRateLimited`, `oversizedVisualizationIsRefused`; no replication projection exists for compartments, by construction |
| Tier/pathological performance and convergence benchmarks | `CompartmentProductionBenchmarkTest`, `damageBurstConverges` |

## Committed instrument run (2026-08-23)

Host: Linux 4 vCPU KVM (Xeon @ 2.80GHz), 15 GiB, Ubuntu 24.04.4, Gradle toolchain JDK 17.0.19.
**Authoritative block samples are the comparable metric**: the production question Issue #28 owns
is how much of the world a mirror update has to read, not how fast one host walks it.

### Per-tier, on Issue #27's own fixtures

One ship of each class, at ADR-0003's per-ship compartment counts, so these figures sit beside
Issue #27's engine figures for the same fixtures rather than beside nothing.

| Tier | Compartments | Extent cells | Initial build | Passes | Idle, 100 ticks | Localized edit p50 / max |
|---|---:|---:|---:|---:|---:|---:|
| `ship-patrol` | 30 | 2,457 | **2,457** | 1 | **0** | **1 / 1** |
| `ship-capital` | 300 | 21,525 | **21,525** | 10 | **0** | **1 / 1** |
| `ship-mega` | 1,200 | 82,369 | **82,369** | 35 | **0** | **1 / 1** |

The build column equals the extent column on every tier: the whole-extent walk happens once, at
admission, and never twice. The edit column is the claim independent review falsified in the first
revision and this one measures per tier: one edited cell is one sampled cell, at every scale.

### Pathological and localized workloads

| Workload | Result |
|---|---|
| Catastrophic breach, 81 cells in one plan, capital tier | **81** samples, **1** pass, 81 durable breaches |
| Initial index build at a 512-cell budget, 2,197-cell ship | 2,197 samples over **5** passes |
| Idle ship, 1,000 ticks | **0** samples, **0** sync visits |
| 64 localized authored edits | sampled p50 = p95 = **max = 1** per edit |
| 31 door cycles | sampled p50 = p99 = **1** — the door's own cell, and no partition work |
| 16 damage bursts × 8 shots | **82** breaches minted, **56** durable after dormancy dissolution, settled in **29** passes |
| Two edits at opposite corners in one tick | **2** samples — the bounding box between them is not read |

See `evidence/harness-host-b.json` for the raw lines and the host record.

The numbers carry ADR-0032 D4's argument into production: an idle ship costs nothing, a localized
edit costs its own cell rather than its ship, a door cycle re-reads only the door, a damage plan
costs the cells it names rather than the volume they span, and the whole-extent walk happens at
admission and at the lifecycle events that force a rebuild — never on an ordinary edit.

## What the differential and the fixtures caught while writing it

Three behaviours exist because writing the test first made the alternative visibly wrong:

1. **A half-built mirror published a clean view.** The engine converges on whatever the mirror
   holds, so a ship whose initial index was still being sampled published a confident, wrong
   topology. `published()` now answers dirty while classification work is queued, and
   `nonResidentRegionsDefer` pins it with an unreadable chunk in the middle of the build.
2. **A dormant breach left a hole in a room.** Minting a breach for every damage-emptied sealing
   cell turned a destroyed conduit inside a room into a permanent non-member cell. Dormant
   clusters now dissolve back into air, pinned by `dormantBreachesDissolve` and by
   `partialPenetrationIsNotABreach` on a two-layer hull.
3. **A repaired hull would have been re-breached on reload.** Persisted breach cells are staged
   and only reinstated where the rebuilt mirror finds the cell empty, pinned by
   `repairedBreachesAreDroppedOnReload`.

## What independent review caught, and the gap that let it

Three reviewers with different briefs then attacked the first revision and reproduced eighteen
defects between them — five blocking, thirteen should-fix — **six of which silently lose state that
cannot be reconstructed**, with a seventh conditional on a full disk. Every one is fixed and
re-verified by execution, fourteen of them pinned by a named test in
`CompartmentReviewRegressionTest`, `CompartmentProductionBenchmarkTest`,
`CompartmentProductionStormTest`, or `AtmospherePersistenceTest`. The other four say so in their
own rows, and two of those — the bootstrap shutdown ordering and the damage-commit observer
dispatch — are covered by **no test at all** and are recorded as gaps in ADR-0033 rather than
described as covered. The full dispositions are in
[`review/review-disposition.md`](review/review-disposition.md).

Eleven of the eighteen share a shape, and naming it matters more than the individual bugs:
**each was a place where the mirror disagreed with the world**, and the original suite structurally
could not see any of them. Its correctness gate floods the *same mirror* the engine used, so a
mirror holding a phantom wall and an engine agreeing with it pass together; and every fixture
settled at a budget larger than its extent, so the multi-pass window where the mirror is behind the
world never opened. The
remediation therefore adds the missing gate — `assertMirrorMatchesWorld`, which classifies the
world afresh and compares cell by cell — and fixtures that deliberately settle at budgets of 1 and
4 cells against extents of hundreds.

## Scope this issue did not take

Per ADR-0032's consequences and Issue #28's own non-goals: no pressure, no gases, no life support,
no decompression forces, no automatic closing, no bulkhead-control policy, and no final UI.

Doors carry authoritative state and a server-origin mutation path, and **no station command
kind**. ADR-0032's "do not implement bulkhead control" covers blast policy and automatic closing,
which is why this issue did not build them — but independent review pointed out that a crew member
opening an airlock is not bulkhead control, and that Issue #29's scope (pressure, oxygen, flow,
life support) does not contain a command path either. So `setDoor` has no production caller today:
on a running server no door can be thrown by anyone. That gap is filed as
[Issue #100](https://github.com/CrazyMan28/voidcraft-prime/issues/100) rather than attributed to an
issue that does not scope it.

## Environment note

The root `test` task resolves `org.lwjgl:*:3.3.1` intermittently in the authoring container: it
failed on three attempts, including `--offline`, and failed identically on a clean checkout of the
parent commit — and it succeeded for an independent reviewer working in the same container. So it
is environmental and flaky rather than a property of this change, in both directions. All 75
`dev.voidcraft.bootstrap.*` tests, including this issue's three integration tests, were executed
and passed both ways: through the ordinary `test` task on the run where it resolved, and through
the JUnit Platform launcher against the compiled test classes and the module jars on the runs where
it did not. CI runs the ordinary `./gradlew build`.
