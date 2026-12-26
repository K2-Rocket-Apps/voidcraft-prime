# Performance Targets and Measurement Plan

Status: **approved for Phase 0**. Issue #3 accepted
[ADR-0003](decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md),
which sets the scale tiers, the numeric budgets, the fixtures, the replication
contract, and the profiling policy. **Where this document and ADR-0003 differ,
ADR-0003 is authoritative**, and the machine-readable form of every number is
[`verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt`](../verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt).
This document is the surrounding rationale and the phase-by-phase gate list.

**Engine note (2026-12-22).** Every number here that names Valkyrien Skies is about today's engine, 2.4.11. Its
replacement by Voidcraft's own ship engine ([ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md)) is approved
but not built, so the reserve will have to be measured again.

Two things must be read together with the numbers below.

**They are allocations to be tested, not measurements of Voidcraft.** They were set
before there was a Voidcraft implementation. A later issue asserts against these
budgets; none of them is a claim that any code currently meets one.

**Only one host may assert that a budget was met.** ADR-0003 declares five
hardware profiles and exactly one — `ref-server` — carries `absolute-budgets yes`.
A run on the shared CI runner may detect a change against its own recorded
baseline and nothing else, and both the specification checker and the report
validator refuse a run that claims otherwise. `ref-server` has been registered since
2026-10-06: the Dell R710 VM (ADR-0003 D1). No scheduled job runs on it yet (#234), so
the phase gates can be run there by hand and are not run automatically. Issue #14
recorded instrument-mode power-topology measurements on `harness-host-a` ([ADR-0012](decisions/0012-incremental-power-network-topology.md));
those numbers compare algorithms on this host and are not an absolute P4/P5
claim.

[ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md) fixes where
these budgets attach and the vocabulary they use, so ADR-0003 sets numbers rather
than inventing mechanisms: every tick phase has a budget id
(`voidcraft.tick.p0` through `voidcraft.tick.p10`) and one declared over-budget
policy; every queue declares a capacity and an overflow policy from `COALESCE`,
`DROP_OLDEST`, or `REJECT_NEW`; shedding may not discard an obligation, so a
refused topology rebuild returns its region to the dirty set, a deferred
interaction stays queued, and a superseded command is acknowledged; backpressure
may not starve, so the first mutation plan of a tick is admitted even when it
exceeds the budget; work scales with changed and active state, so an idle fleet
performs no solve and unchanged observers produce no payload; and every
asynchronous job declares its input region and version, size and wall bounds,
cancellation token, and staleness key.

## Service objective

The server sustains Minecraft's 20 TPS target under the workload declared for a
release tier: a nominal 50 ms tick, with enough headroom for Minecraft,
Valkyrien Skies, other mods, networking, saving, and operating-system variance.

**Voidcraft's total server-thread p95 budget may never exceed half of the 50 ms
tick, at any tier**, and a minimum of 25 ms is reserved for everything that is
not Voidcraft. Both are checked rather than requested.

Whole-server targets: **p50 ≤ 40 ms, p95 ≤ 50 ms, p99 ≤ 75 ms**, with no
sustained backlog. A p50 target is not decoration — a tier whose median already
sits close to its p95 has no headroom left for the ordinary variance a real
server has — and `tick-p50` carries its own regression threshold.

**The reserve is the largest untested assumption in the whole plan.** Issue #5 measured
Minecraft 1.20.1 plus Valkyrien Skies 2.4.11 at about 1 ms a tick on an idle server with
no ship and no player ([ADR-0005](decisions/0005-vs-runtime-lifecycle-and-backend-support-policy.md)).
That is not the cost at these ship sizes, and if the reserve is not there every Voidcraft
budget below shrinks.

[ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md) moves that ship work into Voidcraft's own engine. Its
server-thread time and its network traffic then count against Voidcraft's budgets. The totals here stay. The split
between tick phases has no line for the engine yet and has to be made again. Targets for 400 ships are in
[the engine rules](ship-engine-rules.md#11-server-time-and-network).

## Scale tiers

Ship classes are declared once and composed into tiers, so a fleet is a real mix
rather than a separately invented ship.

| Ship class | Authored blocks | Components | Compartments | Entities | Active system instances |
|---|---:|---:|---:|---:|---:|
| Patrol | 25,000 | 150 | 30 | 8 | 24 |
| Capital | 250,000 | 1,500 | 300 | 40 | 120 |
| Mega | 1,000,000 | 6,000 | 1,200 | 120 | 400 |

<!-- generated:tier-totals -->
| Tier | Ship mix | Active ships | Observers | Components | Compartments | Entities | Blocks | Active systems | Purpose |
|---|---|---:|---:|---:|---:|---:|---:|---:|---|
| **S-Patrol** | 4 patrol | 4 | 8 | 600 | 120 | 32 | 100,000 | 96 | Development and per-pull-request regression |
| **L-Capital** | 2 capital, 4 patrol | 6 | 32 | 3,600 | 720 | 112 | 600,000 | 336 | **Primary multiplayer gate** |
| **M-Mega** | 1 mega, 2 capital, 4 patrol | 7 | 48 | 9,600 | 1,920 | 232 | 1,600,000 | 736 | Stress and architecture validation |
| **Fleet** | 4 capital, 12 patrol | 16 | 64 | 7,800 | 1,560 | 256 | 1,300,000 | 768 | Interest management, AI, and network scaling |
<!-- /generated:tier-totals -->

An "active system instance" is a subsystem aggregate a solve phase may visit for
a ship in one tick. Each ship class declares the breakdown across power networks,
shield quadrants, thruster groups, weapon mounts, life-support units, sensor
arrays, reactors, coolant loops, and bulkhead controllers, and the breakdown must
sum to the declared total.

**The mega tier is a stress target, not a promise that a mega ship runs on
arbitrary hardware.** It exists to prove nothing in the design is proportional to
the wrong quantity.

**No budget is proportional to the authored block count.** That is why blocks are
listed separately, and it is measured rather than asserted: the same fixture at
sixteen times the block count produces identical measured work.

## Voidcraft tick allocation

Milliseconds, p95, per ADR-0002 phase.

<!-- generated:phase-budgets -->
| Budget id | Phase | Over-budget policy | S | L | M | Fleet |
|---|---|---|---:|---:|---:|---:|
| `voidcraft.tick.p0` | `RECONCILE_LIFECYCLE` | DEFER | 0.20 | 0.50 | 0.80 | 0.80 |
| `voidcraft.tick.p1` | `INGEST_PHYSICS_RESULTS` | bounded by the result ring | 0.15 | 0.40 | 0.60 | 0.70 |
| `voidcraft.tick.p2` | `APPLY_STRUCTURE_EVENTS` | DEFER | 0.30 | 0.90 | 1.30 | 1.10 |
| `voidcraft.tick.p3` | `INGEST_COMMANDS` | DEFER, then SHED | 0.30 | 0.90 | 1.20 | 1.40 |
| `voidcraft.tick.p4` | `PUBLISH_TOPOLOGY` | DEFER | 0.50 | 1.80 | 2.60 | 2.20 |
| `voidcraft.tick.p5` | `SOLVE_POWER` | DEGRADE | 0.80 | 2.60 | 3.60 | 3.00 |
| `voidcraft.tick.p6` | `SOLVE_SYSTEMS` | DEGRADE | 1.20 | 3.60 | 5.20 | 4.20 |
| `voidcraft.tick.p7` | `RESOLVE_INTERACTIONS` | DEFER | 0.70 | 2.00 | 2.60 | 2.40 |
| `voidcraft.tick.p8` | `COMMIT` | DEFER | 0.70 | 2.00 | 2.80 | 2.20 |
| `voidcraft.tick.p9` | `DERIVE_REPLICATION` | DEGRADE | 0.85 | 2.60 | 3.40 | 3.00 |
| `voidcraft.tick.p10` | `PERSIST_AND_PUBLISH` | DEFER | 0.30 | 0.70 | 0.90 | 1.00 |
| Voidcraft p50 total | | | 3.00 | 9.00 | 12.50 | 11.00 |
| **Voidcraft p95 total** | | | **6.00** | **18.00** | **25.00** | **22.00** |
| Voidcraft p99 total | | | 12.00 | 30.00 | 40.00 | 35.00 |
| Share of the 50 ms tick | | | 12% | 36% | 50% | 44% |
<!-- /generated:phase-budgets -->

Every figure in the two tables above is checked against
[`spec/voidcraft-budgets.txt`](../verification/issue-3-scale-and-budgets/spec/voidcraft-budgets.txt)
by the harness's `doc-consistency` scenario, so a number quoted here cannot
silently drift from the number a later issue asserts against.

The per-phase budgets sum exactly to the tier total. "It fits in the total on one
machine" remains insufficient: a subsystem that can monopolise the tick under
damage fails its own phase budget even when the total holds.

### Mutation, memory, and idle budgets

<!-- generated:tier-budgets -->
| Tier | Commit units per tick | Maximum single plan | Allocation per tick | Retained heap | GC p99 pause | Idle cost per ship |
|---|---:|---:|---:|---:|---:|---:|
| S-Patrol | 64 | 96 | 400 KiB | 64 MiB | 25 ms | 15 µs |
| L-Capital | 192 | 384 | 2,048 KiB | 384 MiB | 25 ms | 15 µs |
| M-Mega | 320 | 640 | 4,800 KiB | 1,280 MiB | 35 ms | 20 µs |
| Fleet | 256 | 512 | 4,000 KiB | 1,024 MiB | 35 ms | 15 µs |
<!-- /generated:tier-budgets -->

The maximum single plan is deliberately larger than a tick's commit budget:
ADR-0002's forward-progress guarantee admits the first plan of a tick even when
it alone exceeds the budget, and a specification where no plan could exceed the
budget would make that guarantee unreachable.

An idle ship performs **zero** solves and produces **zero** replication payloads;
a bounded cadence refresh runs every 100 ticks. The declared idle cost of a full
fleet must fit inside that tier's P0 lifecycle budget.

Issue #30's decompression path adds hard per-ship work bounds: **32 sources**, **64 spatial
candidates per source**, **128 final entity effects**, **32 bulkhead actions**, and **64
damage-control tasks** per tick. The entitled projection independently caps at **32 sources, 64
bulkheads, and 64 tasks** and reports every omission. Density and burst tests exercise 200 nearby
entities, 80 simultaneous breaches, and 80 projection rows; they assert retained work rather than
an absolute duration. [ADR-0035](decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md)
records why their host-local nanoseconds are instrument evidence only, and not a `ref-server` result.

## Network, save, and soak budgets

Per-observer Voidcraft traffic, late join, save, and soak budgets are in
[ADR-0003 D5, D7](decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md)
and summarised in the [Networking Plan](NETWORKING_PLAN.md). In short: 8 to 48
KiB/s mean by tier, a 3× burst allowance bounded by a hard per-tick ceiling,
aggregate egress under half the reference uplink, a late-join baseline chunked at
8 KiB per observer per tick that must complete inside its declared time **on a
5 Mbit/s constrained client**, and a resync path that abandons and restarts a
baseline rather than growing a buffer.

## Canonical fixtures

Fixtures are generated deterministically from the specification digest, the
fixture revision, the tier, the workload, and a declared seed — all five recorded
in the fixture body and in every profiling report. Fixture format revision
**1.0.0**.

A fixture describes active state — components with ship-local positions and
compartments, compartments with volume, doors and seal edges, a conduit graph
with capacities and alternate routes, observers with roles and interest sizes,
per-system-kind cadences — plus the authored block count as a declared number. It
does not enumerate blocks: doing so would make fixture generation itself
proportional to block count.

Pathological features are present in every fixture: long conduit loops,
bridge-heavy graphs, checkerboard seal patches, split/merge candidates, dense
component clusters, and door clusters.

| Workload | Length | Damage | Commands | Edits | Observer churn | Budgets absorb it |
|---|---:|---:|---:|---:|---:|---|
| `normal-operation` | 24,000 ticks | 0 | 2.0 | 20 | 0 | yes |
| `combat` | 24,000 ticks | 400 | 8.0 | 200 | 0 | yes |
| `damage-burst` | 2,000 ticks | 2,000 | 4.0 | 4,000 | 0 | stress fixture |
| `pathological-topology` | 6,000 ticks | 100 | 1.0 | 2,000 | 0 | stress fixture |
| `late-join` | 4,000 ticks | 200 | 4.0 | 200 | 100 | yes |
| `soak` | 288,000 ticks | 200 | 3.0 | 400 | 20 | yes |

Rates are per thousand ticks per active ship, except commands, which are per
observer per second. **Which fixtures a budget is meant to absorb is a declared
decision**: for an absorbed fixture the harness asserts zero returned topology
obligations and zero refused submissions at every tier; for a stress fixture it
asserts the opposite, that backpressure occurs and is bounded and reported.

## Mandatory scaling invariants

### Never every block every tick

- Component discovery is event-driven and indexed.
- Power operates on cached network graphs; topology recalculates only around
  relevant edits.
- Atmosphere integrates compartments and connections; block flood fill occurs
  only in bounded dirty reconstruction.
- Sensors use spatial and contact indexes and scheduled scan work.
- Replication visits dirty and relevant state, not every property on every ship.
- AI uses shared ship queries, task queues, and staggered planning.

### Bounded mutation and topology work

Weapons can request more block changes than safely fit in one tick. Mutation
plans carry the per-tick commit budget above, commit atomically or not at all,
and defer as whole interactions rather than as individual mutations. Derived
graph rebuilds carry source and version; stale results never overwrite newer
topology, and a refused rebuild returns its exact region to the dirty set.

### Safe asynchronous calculation

Only immutable or exclusively owned snapshots leave the server thread. Jobs
declare input version and affected region, maximum input and output size and
execution budget, cancellation or stale-result rejection, backpressure behaviour,
server-thread publication, and shutdown/unload/split/merge/exception behaviour.
Per-tier worker concurrency, wall bounds, and input and output maxima are in
ADR-0003 D4.

## Measurement dimensions

A profiling report carries **53 required fields** and is refused if it omits or
blanks any of them: host profile, OS, kernel, JDK, JVM flags,
Minecraft/Fabric/VS/Voidcraft versions, commit SHA, tier, workload, fixture id,
revision, checksum and seed, warm-up and measured tick counts, profiler, raw and
baseline artifacts, the five tick statistics, allocation with its named source,
retained heap, three GC figures, queue high-water/coalesced/dropped/rejected,
deferred work, returned obligations, degradation events, physics rejections,
dropped journal facts, per-observer bandwidth and packets, snapshot size and
time, resync count, save size and enqueue time, load time, the correctness
checksum, and the assertion mode.

`assertion-mode` is `absolute`, `relative`, or `instrument`. `unmeasured` is a
reserved value that an asserted report may not carry, an absolute report must
name the reference host, and a relative report must name its baseline.

**Percentiles are nearest rank**, `ceil(p/100 × n)`, so every reported value is a
tick time that actually occurred. Sample retention is bounded: at most 200,000
raw samples, a 4,096-bucket log-spaced histogram that answers percentiles at any
run length within 1%, and a 65,536-sample reservoir that is the archived raw
artifact. A truncated raw buffer refuses to answer an exact percentile rather
than answering it wrongly.

## Phase gates

| Gate | Required evidence |
|---|---|
| Phase 0 | **Done.** Reference hardware, scale tiers, fixtures, tick/memory/network/save budgets, replication contract, and profiling policy — ADR-0003 |
| Phase 1 | Fabric/VS clean boot, **the Minecraft-plus-VS tick reserve measured**, idle cost, backend/native matrix, save/reconnect baseline |
| Phase 3 | Component discovery and invalidation proportional to edits; indexed queries; `voidcraft.tick.p4` |
| Phase 4 | Thruster solver cost by actuator count; no hidden per-block control work; `voidcraft.tick.p6` |
| Phase 5 | Power stable-tick and split/merge topology benchmarks; `voidcraft.tick.p5` |
| Phase 7 | Shield hit and replication cost by combat rate and observer count; `voidcraft.tick.p9` |
| Phase 8 | Damage mutation budget and topology fan-out under scripted impacts; the `damage-burst` fixture |
| Phase 9 | Compartment build/split/merge/flow pathological benchmarks; the `pathological-topology` fixture; end-to-end cascade |
| Phase 11 | Contact/scan/EWAR cost by contacts and observers; disclosure checks against the sensor-knowledge projection |
| Phase 13/14 | Large-coordinate rendering, transition, save, and reconnect measurements |
| Phase 15/16 | AI planning and pathfinding cost by crew, damage tasks, and active ships |
| Phase 17 | Mega and fleet campaign on `ref-server`, optimisation evidence, network abuse tests, and the 24-hour soak |

## Regression policy

| Metric | Threshold | On breach |
|---|---:|---|
| tick p50 | 8% | fail the gate |
| tick p95 | 8% | fail the gate |
| tick p99 | 12% | fail the gate |
| allocation per tick | 10% | fail the gate |
| retained heap | 10% | fail the gate |
| per-observer mean bandwidth | 10% | fail the gate |
| save bytes | 10% | fail the gate |
| snapshot bytes | 10% | fail the gate |
| **correctness checksum** | **0%** | **fail as a correctness change** |
| approved absolute budget | 0% | fail the gate |

For timing metrics the effective threshold is the larger of the approved
percentage and the baseline's own measured run-to-run variation times 2.0, over
at least 3 repeat runs, so a noisy host cannot manufacture a regression.

**A benchmark change that improves speed but changes authoritative outcomes is a
correctness change and is reviewed as one.** Any movement in the correctness
checksum fails, however favourable the timings, and a comparison across different
fixture digests, fixture revisions, or hosts is refused rather than reported as a
percentage.

Optimise measured bottlenecks. Architectural invariants still prohibit obviously
unbounded designs before profiling. Phase 17 may optimise implementations; it
cannot retroactively excuse systems that ignored these budgets in earlier phases.

## Cadence and artifact retention

| Trigger | Tier | Warm-up | Measured | Host | Asserts | Artifacts |
|---|---|---:|---:|---|---|---|
| pull request | S | 400 | 2,000 | shared CI runner | relative only | 14 days |
| nightly | L | 600 | 24,000 | shared CI runner | relative only | 90 days |
| phase gate | L, M, Fleet | 600–1,200 | 24,000 | `ref-server` | absolute | permanent |
| release | Fleet | 1,200 | 1,728,000 | `ref-server` | absolute | permanent |

Self-hosted workflows reuse the `voidcraft-prime-shared-runner` concurrency group
until [`RUNNERS.md`](RUNNERS.md) records an approved capacity change.
