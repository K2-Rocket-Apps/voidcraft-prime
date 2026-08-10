# Performance Targets and Measurement Plan

Status: **provisional planning targets**. Issue #3 must calibrate them on named reference hardware and publish reproducible fixtures before they become release gates. They are budgets to test, not claims about code that does not exist.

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

| Work class | Provisional p95 server budget | Notes |
|---|---:|---|
| command validation and station orchestration | 1 ms | Rate and permission checks included |
| component indexing and dirty event ingestion | 1 ms | No whole-ship scan |
| power/reactor/heat/coolant | 3 ms | Stable graph; topology rebuild budget separate |
| atmosphere/life support | 3 ms | Compartment graph, not air blocks |
| shields/weapons/sensors/active damage | 4 ms | Normal combat cadence, not adversarial burst |
| topology job publication and bounded mutation | 4 ms | Excess work queues with observable backpressure |
| AI/task/path requests | 2 ms | Per-actor update schedules and shared queries |
| Voidcraft replication preparation | 3 ms | Relevant deltas/events only |
| total Voidcraft target | **≤ 20 ms** | Leaves at least 30 ms for Minecraft, VS, I/O, and other work |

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

