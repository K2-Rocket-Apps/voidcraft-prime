# Performance Targets and Measurement Plan

Status: **provisional planning targets**. Issue #3 must calibrate them on named reference hardware and publish reproducible fixtures before they become release gates. They are budgets to test, not claims about code that does not exist.

[ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md) fixes where these budgets attach and the vocabulary they use, so Issue #3 sets numbers rather than inventing mechanisms: every tick phase has a budget id (`voidcraft.tick.p0` through `voidcraft.tick.p10`) and one declared over-budget policy from `DEFER`, `SHED`, or `DEGRADE`; every queue declares a capacity and an overflow policy from `COALESCE`, `DROP_OLDEST`, or `REJECT_NEW`; shedding may not discard an obligation, so a refused topology rebuild returns its region to the dirty set, a deferred interaction stays queued, and a superseded command is acknowledged; backpressure may not starve, so the first mutation plan of a tick is admitted even when it exceeds the budget; work scales with changed and active state, so an idle fleet performs no solve and unchanged observers produce no payload; and every asynchronous job declares its input region and version, size and wall bounds, cancellation token, and staleness key.

## Service objective

The server should sustain Minecraft's 20 TPS target under the workload declared for a release tier. That means a nominal 50 ms tick budget, with enough headroom for Minecraft, Valkyrien Skies, other mods, networking, saving, and operating-system variance. Voidcraft cannot treat all 50 ms as its own allowance.

Initial targets for a single dedicated-server reference scenario:

- normal-operation p95 server tick: **≤ 50 ms**;
- normal-operation p99 server tick: **≤ 75 ms**, with no sustained backlog;
- post-damage topology spikes: processed through bounded queues without an unbounded one-tick stall;
- steady-state work: approximately proportional to active components/graph regions and relevant observers, not total hull blocks;
- idle intact ships: near-zero gameplay cost beyond lifecycle/interest checks and VS's own measured cost.

Issue #3 may change numeric targets after measurement, but must retain explicit percentiles, scenario definitions, and regression thresholds.

## Proposed scale tiers

Counts below define draft fixtures, not final ship-size limits.

| Tier | Hull/enclosed blocks | Components | Compartments | Crew/entities | Concurrent active ships | Purpose |
|---|---:|---:|---:|---:|---:|---|
| S — Patrol | 25,000 | 150 | 30 | 8 | 4 | Routine development and deterministic tests |
| L — Capital | 250,000 | 1,500 | 300 | 40 | Primary multiplayer performance gate |
| M — Mega | 1,000,000 | 6,000 | 1,200 | 120 | Long-term stress target and architecture validation |
| Fleet | Mixed S/L | Mixed | Mixed | 100+ total | 12+ | Interest management, AI, combat, and network scaling |

Each fixture needs a canonical block/component layout, topology characteristics, damage script, active-system schedule, observer placement, and checksum/version. Pathological fixtures must include long conduit loops, bridge-heavy graphs, checkerboard seal edits, repeated split/merge candidates, dense components, many doors, and adversarial damage bursts.

## Preliminary Voidcraft tick allocation

For the Tier L normal-operation fixture, a first planning envelope is:

| Work class | ADR-0002 phase | Provisional p95 server budget | Notes |
|---|---|---:|---|
| lifecycle reconciliation and fencing | P0 | 0.5 ms | Diffs an active-id index; proportional to loaded and active ships, never to blocks |
| physics result ingest and structure event application | P1, P2 | 1 ms | Bounded ring drain plus a bounded event budget |
| command validation and station orchestration | P3 | 1 ms | Rate, membership, permission, and lease checks included |
| topology job publication and scheduling | P4 | 2 ms | A refused or rejected rebuild returns its region to the dirty set |
| power/reactor/heat/coolant | P5 | 3 ms | Working set only; an idle ship is skipped until the cadence refresh |
| atmosphere, life support, shields, sensors, propulsion | P6 | 4 ms | Compartment and component graphs, not air blocks |
| interaction resolution and bounded mutation commit | P7, P8 | 4 ms | Atomic plans; excess interactions defer with observable backpressure |
| AI/task/path requests | P3, P6 | 2 ms | Per-actor update schedules and shared queries |
| Voidcraft replication preparation | P9 | 3 ms | Dirty aggregates and this tick's journal only; unchanged observers are skipped |
| persistence enqueue and physics publication | P10 | included above | Enqueued, never performed inline outside save and shutdown |
| total Voidcraft target | P0–P10 | **≤ 20 ms** | Leaves at least 30 ms for Minecraft, VS, I/O, and other work |

These are allocation hypotheses. Measurements may rebalance them, but “it fits in the total on one machine” is insufficient if a subsystem can monopolize the tick under damage.

## Mandatory scaling invariants

### Never every block every tick

- Component discovery is event-driven and indexed.
- Power operates on cached network graphs; topology recalculates only around relevant edits.
- Atmosphere integrates compartments/connections; block flood fill occurs only in bounded dirty reconstruction.
- Sensors use spatial/contact indexes and scheduled scan work.
- Replication visits dirty/relevant state, not every property on every ship.
- AI uses shared ship queries, task queues, and staggered planning rather than independent global scans.

### Bounded mutation and topology work

Weapons can request more block changes than safely fit in one tick. Mutation plans must have explicit per-tick work caps, ordering/atomicity rules, visible pending state where gameplay requires it, and abort/recovery behavior. Derived graph rebuilds carry source and version; stale results never overwrite newer topology.

### Safe asynchronous calculation

Only immutable or exclusively owned snapshots leave the server thread. Jobs must specify:

- input version and affected region;
- maximum input/output size and execution budget;
- cancellation or stale-result rejection;
- backpressure and overload behavior;
- server-thread publication/validation;
- shutdown, unload, split, merge, and exception behavior.

Asynchronous work is not a license to race Minecraft state or hide total CPU/memory cost.

## Measurement dimensions

Every scale-sensitive benchmark should capture, where applicable:

- mean, p50, p95, p99, and maximum server tick time;
- per-system wall/CPU time and queue depth;
- allocation rate, heap usage, retained graph/index size, and GC pauses;
- dirty regions/nodes/edges processed and deferred;
- physics backend time and cross-thread queue latency;
- block mutation count and chunk loads;
- bytes/packets per client, update frequency, compression, and resync size;
- save size/time, load time, migration time, and reconnect catch-up;
- number of contacts, components, compartments, conduits, entities, AI tasks, and observers;
- visible degradation, dropped/coalesced events, and correctness checksum.

Reports include hardware, OS, JDK, Minecraft/Fabric/VS versions, JVM flags, seed/world state, fixture revision, warm-up, run length, profiler, and raw result artifact. A before/after performance claim without comparable fixtures and percentiles is incomplete.

## Network planning targets

Issue #3 establishes measured values. Initial design objectives are:

- steady traffic scales with state visible/relevant to each client;
- idle distant ships produce no recurring full-state stream;
- high-frequency transform/presentation data is separated from reliable low-frequency domain state;
- per-client queues are bounded and coalesce superseded state;
- late join/resync uses chunked snapshots with versions, then resumes deltas;
- damage bursts cannot force unlimited packets or reveal undiscovered sensor data;
- degraded clients do not stall the authoritative simulation.

Do not set a universal byte-per-second cap before station/view distance and fixture measurements exist. Record tier-specific budgets in Issue #3 and enforce them in Issues #31, #47, and #49.

## Phase gates

| Gate | Required evidence |
|---|---|
| Phase 0 | Reference hardware, scale tiers, fixture format, tick/network/save budgets, profiler policy |
| Phase 1 | Fabric/VS clean boot, idle cost, backend/native matrix, save/reconnect baseline |
| Phase 3 | Component discovery/invalidation proportional to edits and indexed queries |
| Phase 4 | Thruster solver cost by actuator count; no hidden per-block control work |
| Phase 5 | Power stable-tick and split/merge topology benchmarks |
| Phase 7 | Shield hit/replication cost by combat rate and observer count |
| Phase 8 | Damage mutation budget and topology fan-out under scripted impacts |
| Phase 9 | Compartment build/split/merge/flow pathological benchmarks and end-to-end cascade |
| Phase 11 | Contact/scan/EWAR cost by contacts and observers; disclosure checks |
| Phase 13/14 | Large-coordinate rendering/transition/save/reconnect measurements |
| Phase 15/16 | AI planning/pathfinding cost by crew, damage tasks, and active ships |
| Phase 17 | Mega/fleet campaign, optimization evidence, network abuse tests, and long soak |

## Regression policy

- A benchmark change that improves speed but changes authoritative outcomes must be treated as a correctness change and reviewed explicitly.
- Deterministic or tolerance-based result checks accompany timings.
- A statistically meaningful regression beyond the approved threshold fails the gate or requires a documented budget decision.
- Optimize measured bottlenecks. Architectural invariants still prohibit obviously unbounded designs before profiling.
- Phase 17 may optimize implementations; it cannot retroactively excuse systems that ignored budgets in earlier phases.

