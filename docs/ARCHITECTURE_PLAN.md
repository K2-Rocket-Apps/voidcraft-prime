# Architecture Plan

Status: the rationale behind the running code. It began as a planning baseline; the modules it names are built, and the accepted decision records linked below are the contracts.

> **Engine note (2026-12-22).** Valkyrien Skies 2.4.11 still moves every ship today, and players still need it installed. [ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md) replaces it with Voidcraft's own ship engine in ten phases. Phase 1 changes no gameplay and puts the Valkyrien Skies code behind Voidcraft's own ship interface. Valkyrien Skies leaves the build only in Phase 8. Read the layers, the responsibility table and the thread rules below as a description of today's engine.

The [cluster and platform architecture proposal](architecture/VOIDCRAFT_ARCHITECTURE_PROPOSAL.md) and [filed cross-repository issue graph](architecture/ISSUE_GRAPH.md) describe the staged multi-backend direction. [ADR-0102](decisions/0102-cluster-topology-and-repository-authority.md) accepts its repository/authority boundary and initial single-gateway experiment while keeping #335's single-server Public Alpha first and #333's topology comparison open. [ADR-0103](decisions/0103-universe-address-shard-fencing-and-tick-boundaries.md) through [ADR-0105](decisions/0105-cluster-ship-identity-and-conditional-handoff.md) remain Proposed. None of these records supersedes accepted single-backend contracts or proves VS cross-process ship relocation.

Issue #2 accepted [ADR-0002](decisions/0002-boundaries-authority-tick-thread-model.md) at revision 7, which turns the module boundaries, dependency rule, server tick phases, thread ownership, ship lifecycle, command surface, and causal journal described below into approved contracts with executable verification. Six earlier revisions were rejected across nine independent reviews; the accepted text is the one that survived them. Where this plan and ADR-0002 differ, **ADR-0002 is authoritative**; the sections here are kept as the surrounding rationale.

Issue #3 then accepted [ADR-0003](decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md), which sets the numbers those contracts attach to: reference hardware and what may be asserted on it, the S/L/M/Fleet scale tiers, per-phase tick budgets, memory, queue, journal, network, save and soak budgets, the canonical benchmark fixtures, the six-class replication contract, and the profiling and regression policy. See [Performance Targets](PERFORMANCE_TARGETS.md) and the [Networking Plan](NETWORKING_PLAN.md).

## Architectural objective

Voidcraft Prime needs a block-built ship to behave as one interconnected, authoritative simulation without turning every gameplay system into Valkyrien Skies integration code or performing work proportional to every block every tick.

The architecture therefore separates:

1. Minecraft-authored physical structure;
2. Voidcraft domain state and commands;
3. derived indexes and topology graphs;
4. a Voidcraft-owned ship/physics boundary;
5. one Valkyrien Skies adapter;
6. server-authoritative replication and client presentation.

## Planned layers

```text
┌──────────────────────────────── Client presentation ────────────────────────────────┐
│ consoles · HUD · viewscreen · windows · particles · audio · interpolation · alerts │
└───────────────────────────────────────▲──────────────────────────────────────────────┘
                                        │ relevant snapshots / deltas / events
┌──────────────────────────────── Server application ─────────────────────────────────┐
│ validated station commands · orchestration · tick budgets · causal journal          │
└───────────┬───────────────────────────┬───────────────────────────────┬────────────────┘
            │                           │                               │
┌───────────▼──────────┐   ┌────────────▼────────────┐   ┌─────────────▼──────────────┐
│ Gameplay simulations │   │ Derived ship structure │   │ Persistence / replication │
│ power, shields, etc. │   │ components and graphs  │   │ schemas, interest, deltas │
└───────────┬──────────┘   └────────────┬────────────┘   └────────────────────────────┘
            └───────────────────────────▼───────────────────────────────────────────────
                        Voidcraft Ship API (ports and value types)
            ┌───────────────────────────┬───────────────────────────────────────────────
            │ live adapter              │ fake/deterministic adapter
┌───────────▼─────────────────┐   ┌─────▼──────────────────────────────────────────────┐
│ Valkyrien Skies integration │   │ unit, contract, simulation, and benchmark fixtures │
└───────────┬─────────────────┘   └────────────────────────────────────────────────────┘
            ▼
  VS transforms / ships / physics / collision / moving blocks
```

Dependencies point inward: domain systems may depend on Voidcraft interfaces and value types, never on VS implementation types. The adapter may depend on both.

The composition root names the live adapter in one package only, `dev.voidcraft.bootstrap.engine.vs`, and every hook
and runtime there takes an engine-neutral interface from `dev.voidcraft.bootstrap.engine` instead. `confine` rules in
both architecture gates hold it, in types, strings and resources, so another ship engine is a second binding rather
than an edit to each hook. [The module's README](../modules/voidcraft-bootstrap/README.md) lists the few messages that
still assume today's engine.

Issue #494's [ADR-0127](decisions/0127-canonical-vs-active-chunk-serialization.md) adds a narrow
`voidcraft-adapter-vs` mapper hook to keep VS active-column delta baselines canonical. It does not
expose VS types to gameplay or change ship authority, coordinates, interest or block ownership.

[ADR-0002 Decision D1](decisions/0002-boundaries-authority-tick-thread-model.md#decision-d1--module-boundaries-and-the-dependency-rule) names the fourteen modules that realise this picture — `voidcraft-model`, `-contract`, `-domain`, `-application`, `-persistence`, `-replication`, `-diagnostics`, `-adapter-fake`, `-adapter-vs`, `-adapter-vs-client`, `-adapter-fabric`, `-adapter-fabric-client`, `-client`, and `-bootstrap` — together with the permitted dependency edges, the packages each module may name, and an executable rule that fails the build when the boundary is crossed. Five consequences are worth restating here: the tick driver, the persistence codecs, and the replication projections name no Minecraft type; the transport modules that decode client bytes cannot reach the domain at all; the composition root that can reach the domain may not touch the network layer; no module outside the two VS adapters may name a Valkyrien Skies package, and no module anywhere may expose one in a public signature; and the client presentation module cannot reach a domain, persistence, replication, or server adapter module.

## Responsibility boundary

This table describes the game until Phase 8 of [ADR-0183](decisions/0183-voidcraft-owns-its-ship-engine.md). After that
Voidcraft's own ship engine, behind the same Ship API, owns the whole Valkyrien Skies column.

| Concern | Valkyrien Skies | Voidcraft Prime |
|---|---|---|
| Moving block structure and rigid body | Own | Observe through adapter |
| World/ship transforms and physics state | Provide | Wrap, name, validate, and consume |
| Collision and base mass/center of mass | Provide where reliable | Verify, expose, and augment only where required |
| Force/torque integration | Execute | Calculate actuator commands and submit through adapter |
| Ship discovery/load lifecycle | Provide callbacks/state | Convert to stable Voidcraft lifecycle and identity |
| Block access on moving ships | Provide mechanism | Define safe authoritative access semantics |
| Starship components | No gameplay ownership | Own identity, health, capability, persistence, and index |
| Power/heat/coolant | No | Own |
| Shields/frequency | No | Own |
| Weapons/damage | Collision foundation only | Own gameplay pipeline and safe block mutations |
| Atmosphere | Do not rely on evolving VS air pockets | Own compartments, pressure, flow, and decompression |
| Sensors/navigation/warp | No | Own |
| Bridge/crew/AI | No | Own |
| Networking | VS handles its physics needs | Own Voidcraft commands and simulation replication |

## Voidcraft Ship API boundary

Issue #6 accepted [ADR-0006](decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md), which turns the conceptual names below into an approved signature set. Unlike ADR-0002, that record's class and method names **are** the names in the code, so changing one is a change to the record. Where this section and ADR-0006 differ, ADR-0006 is authoritative.

**It was accepted on two independent reviews**, which between them ran eleven mutations, returned six blocking findings, and re-verified every fix by execution. Neither reviewer found what the other did. The cross-model review ADR-0002 Decision D8 asks for did not happen; the repository owner's standing bar is that independent review by a separate context is sufficient, same model family included, with cross-model review on request. ADR-0006's Review section records that, and notes that D8's own text still says otherwise and would need a superseding record to change.

| Planned name | Approved surface | Note |
|---|---|---|
| `VoidShipRef` | `ShipKey` + `ShipEpoch` = `ShipHandle`, resolved through `ShipDirectory` | Every call takes a handle, so a stale reference is refused with `EPOCH_SUPERSEDED` rather than silently addressing its replacement |
| `ShipFrame` | `ShipFrame`, anchored rather than translated, plus `Rotation` and the typed point/vector families | Render space is declared and deliberately has no server-side value type |
| `ShipKinematics` | `ShipKinematics` + `MassProperties`, read through `ShipStatePort` | The inertia tensor lives on `PhysicsForceSnapshot` ([ADR-0011](decisions/0011-force-torque-cadence-and-backend-policy.md)); its allocation convention is Issue #12's |
| `ShipBlockView` | `ShipBlockPort` — `extentOf`, bounded `sample`/`sampleRegion`, and `commit` of one atomic `BlockMutationPlan` in phase P8 | There is no single-block mutation method; ADR-0002 deleted that shape. `extentOf` is where an index build starts, since a rehydrated ship has no events to accumulate from |
| `ShipPhysicsPort` | `ShipPhysicsPort` — one net `Wrench` per ship per tick on ship axes | Per-actuator submission would be an unbounded cross-thread payload |
| `ShipLifecyclePort` | `ShipLifecyclePort` + `ShipLifecycleTransition` | Observation only: ADR-0001 found no supported create, assemble, or teleport API to expose |
| `ShipSpatialIndex` | Split. `ShipLocatorPort` answers "which ship is this world position on"; the component and compartment index is Issue #9's, not the ship boundary's | A ship-boundary port cannot own an index over gameplay concepts it is forbidden to know about |
| *(added by ADR-0002)* | `ShipProximityPort` | So command validation stage 7 needs no Minecraft position |

The boundary defines absence, unload, stale version, split/merge, cross-dimension, and thread errors as first-class results: `ShipResult<T>` with a fault taxonomy in which every code declares one of ADR-0002's three error classes. Returning a nullable live VS object and hoping it remains valid is not an acceptable contract — and neither is a bare null, which is the same contract with the object removed.

ADR-0006 also records two deliberate narrowings of ADR-0002's inherited-work list, both flagged for review rather than quietly taken: stage 8 command freshness is **specified but not switched on** until Issue #8 persists the token and Issue #49 replicates it, and the operator command-kind surface is **delegated** to Issue #18 and the individual gameplay issues, because ADR-0002's own rule forbids declaring a kind without its handler and this issue's non-goals forbid implementing one.

## Coordinate and physics contract

Every position, vector, direction, velocity, and transform must state:

- coordinate space: world, ship/model, block, physics/body, or render;
- origin and handedness;
- units and scale;
- whether it is a point or direction;
- authoritative timestamp/version;
- thread on which it may be consumed.

Golden tests must cover translation, rotation, scale if applicable, inverse transforms, points versus directions, large coordinates, changing center of mass, off-axis force, and split/merge lifecycle. VS 2.4 distinguishes WORLD, MODEL, and BODY force spaces; the adapter owns that mapping.

[ADR-0006](decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md) settles the vocabulary and the numbers. It uses **point** and **vector** rather than point and direction, because the same rule governs headings, velocities, forces, and torques: a point transforms with translation, rotation, and scale; a free vector transforms by rotation alone. MODEL and BODY share axes and differ only in origin, so there is one ship-axes vector type rather than two. The body origin is the transform's model anchor and is **not** assumed to be the center of mass, which is reported separately and moves as the ship is damaged — taking a torque arm from a body offset would be silently wrong on any damaged ship. Published round-trip tolerances are 1e-9 m at ship scale and 1e-6 m at the world coordinate limit, and a ship whose scale is not exactly 1.0 is quarantined rather than approximated. Off-axis force and changing center of mass were measured by [ADR-0011](decisions/0011-force-torque-cadence-and-backend-policy.md); ADR-0006 declared the units and ADR-0011 confirmed them.

Thruster allocation is Voidcraft gameplay. Each actuator contributes a feasible force vector and torque `r × F` about the current center of mass, limited by orientation, health, power, heat, and control. A bounded solver chooses commands for desired linear/angular acceleration. Damping and assists request forces through the same allocator, so destroyed hardware cannot be bypassed by a hidden generic handling modifier. [ADR-0014](decisions/0014-placement-aware-propulsion-and-control-allocation.md) implements exactly this shape and decides the inertia tensor's consumption — about the centre of mass on model axes, on the physics view.

## Thread and tick ownership

VS physics listeners run separately from Minecraft's server thread. The bridge is snapshot-based:

1. The server thread validates player/AI commands and commits gameplay state.
2. It publishes immutable, versioned actuator/physics command snapshots.
3. The physics thread reads only those snapshots; it never stores or accesses a Minecraft `Level`.
4. Physics observations return as immutable, versioned results.
5. The server thread rejects stale/unloaded results and applies permitted gameplay consequences.

No mutable component, graph, world, inventory, or block entity is shared across the boundary. [ADR-0002 Decision D3](decisions/0002-boundaries-authority-tick-thread-model.md#decision-d3--thread-ownership-and-the-physics-bridge) specifies the concrete bridge: a single latest-wins actuator command slot per ship published in phase P10, a bounded result ring per ship drained in phase P1, an immutability gate that refuses any payload that is not an immutable record — including an unmodifiable *view* over a collection the sender still owns — seven named result-rejection rules with the ordering watermark scoped to a ship incarnation, and a quiesce protocol that never attempts to join the physics thread because Valkyrien Skies owns it and publishes no server unload event. The decision record also names the concurrency primitives a real bridge must use; the executable model is single threaded and proves ordering and staleness, not the Java memory model. Issue #7 owns the concurrency tests. [ADR-0011](decisions/0011-force-torque-cadence-and-backend-policy.md) measured force cadence and units on a dedicated server.

## Authoritative simulation flow

[ADR-0002 Decision D2](decisions/0002-boundaries-authority-tick-thread-model.md#decision-d2--server-tick-phases) specifies eleven server tick phases, each running once per tick, in order, on the server thread, from a single `END_SERVER_TICK` hook. The build runs P0 to P3 from `START_SERVER_TICK` and P4 to P10 from `END_SERVER_TICK`:

| # | Phase | Role |
|---|---|---|
| P0 | `RECONCILE_LIFECYCLE` | reconcile the VS loaded set, apply transitions and deadlines, run the lifecycle fence |
| P1 | `INGEST_PHYSICS_RESULTS` | drain the result mailbox, reject stale frames, fix the tick's physics view |
| P2 | `APPLY_STRUCTURE_EVENTS` | apply block and dimension notifications; mark derived regions dirty |
| P3 | `INGEST_COMMANDS` | validate player, automation, NPC, and enemy commands against settled state |
| P4 | `PUBLISH_TOPOLOGY` | publish completed bounded topology jobs, then schedule work for dirty regions |
| P5 | `SOLVE_POWER` | generation, storage, routing, allocation, heat, coolant |
| P6 | `SOLVE_SYSTEMS` | propulsion, shields, life support, sensors, navigation, weapon readiness |
| P7 | `RESOLVE_INTERACTIONS` | resolve hits and hazards into atomic mutation plans; commit nothing |
| P8 | `COMMIT` | commit admitted plans, invalidate topology, append causal journal entries, move lifecycle |
| P9 | `DERIVE_REPLICATION` | build per-observer deltas and events from committed state only |
| P10 | `PERSIST_AND_PUBLISH` | enqueue persistence, publish the physics command frame, publish metrics |

Lifecycle is reconciled first on purpose: reconciling later leaves a whole tick in which a ship that has already disappeared can still have a physics frame applied and a command accepted against it. The ordering guarantees, the freeze of structural state from P3 through P7, the atomic-plan rule, the derived-state latency table, the one-tick causal expectations, and the command rejection taxonomy are all in ADR-0002 and are exercised by the scenario walkthroughs archived under [`verification/issue-2-architecture`](../verification/issue-2-architecture/README.md).

## Components and derived topology

### Component registry

Issue #9 accepted [ADR-0009](decisions/0009-component-registry.md). Components have a
Voidcraft-owned `ComponentKey`, a namespaced type and capability set, ship-local
placement and orientation transformed through `ShipFrame`, per-component health
and operating state, a revision, and optional typed extension state. The
registry indexes by identity, capability, and 16-cell spatial cubes; it does
not scan the ship each tick. Persistence is a versioned per-ship byte file
written only for dirty ships, plus a catalog file written only when the minting
counter changes.

Issue #10 proposes
[ADR-0010](decisions/0010-incremental-component-discovery-causal-topology.md).
Physical discovery rules are explicit and initially empty. Assembly, reload,
and localized structure events coalesce one bounded cursor per ship; P2 samples
only within its caller-supplied cell budget, and an idle ship has no cursor to
scan. Registry events emit versioned downstream topics through a bounded queue
and a five-bound causal journal. Split/merge ownership remains invalid until an
explicit P8 migration plan assigns stable keys to successor ships, with a named
local-frame placement mapper when their grids differ. Developer inspection is
permissioned and rate-limited before per-principal allocation. Physical origin
is durable through damage and migration. P10 captures persistence in bounded
immutable chunks for one serialized writer, and retirement deletes both live
registry records and the old per-ship file.

### Power network

Issue #14 proposed [ADR-0012](decisions/0012-incremental-power-network-topology.md).
Conduits and connection-capable components form a graph with node/edge capacity, enabled/isolated
state, damage, and per-ship ownership. Topology edits enqueue localized split/merge work under a
visit budget. `SpanningForestEngine` is the production candidate: adds and non-tree deletes are
constant-time, and anything that might split falls back to a bounded BFS that does not publish
until it finishes. P5 reads a cached `PowerPublishedView`; it does not walk the live graph.
Issue #16 proposed [ADR-0016](decisions/0016-power-generation-storage-allocation.md):
allocation is a declared-capacity pool per published network. Generators produce
declared watts; storage charges xor discharges watt-ticks; consumers and
attached actuators shed by priority; a dirty or ownership-invalid view degrades.
Heat, coolant, and overload are Issue #17's
([ADR-0017](decisions/0017-reactor-heat-coolant-overload.md)). A full reconstruction oracle
exists in tests and is forbidden as production per-tick behaviour.

### Shields

Issue #20 proposed [ADR-0013](decisions/0013-six-region-shield-classification.md).
Six regions are model-space faces (`+Z` forward, `+X` port, `+Y` dorsal; ADR-0062).
Classification is bounded arithmetic against a configurable model-space box and a
versioned `ShipFrame`: no block scan, no mesh. Resolve is P7; commit is P8.
Each region persists independent capacity, charge, enabled, collapsed, a
frequency placeholder, and emitter `ComponentKey`s. Clients cannot name a
region. Debug faces are derived from the same geometry and frame.

Issue #21 proposed [ADR-0021](decisions/0021-shield-power-overcharge-collapse.md).
Each region is an independent power-backed simulation: recharge demand rides the
ADR-0016 allocator as same-tick transient reservations on the region's
operational emitters (attached loads by adjacency), delivered watts split into
base charge and commanded overcharge under exact integer identities, and heat
plus a deterministic overcharge-stress stock drive trips, collapse, recovery,
and bounded emitter/relay/console damage intents committed in P8. Engineering
and Tactical command the allocation band and overcharge ceiling through the
ADR-0018 station pipeline. Frequency bypass is Issue #22's
([ADR-0022](decisions/0022-shield-frequency-warfare-and-impact-feedback.md)) and weapon
damage Issue #25's
([ADR-0028](decisions/0028-beam-spinal-weapon-power-heat-and-fire-resolution.md)).

### Propulsion and control allocation

Issue #12 proposed [ADR-0014](decisions/0014-placement-aware-propulsion-and-control-allocation.md).
Maneuvering thrusters and main engines are two component types with one
`propulsion/actuator` capability: the occupied cell is the application point,
the placement's forward axis is the thrust direction, and a required extension
carries the rating, control state, power fraction, committed demand, and an
optional data-driven alignment cone. Health, power, and alignment reduce the
feasible set before solving, each removal named. The allocator is
box-constrained least squares by cyclic projected coordinate descent —
`O(sweeps × actuators)`, deterministic, nonnegative throttles — with an exact
`requested = achieved + residual` account and a named
`ACHIEVED`/`SATURATED`/`INFEASIBLE` outcome. The physics view now carries the
inertia tensor about the centre of mass on model axes, so a demanded
acceleration becomes `F = m·a`, `τ = I·α`. One actuator frame per active ship
publishes in P10, zero wrench included. Issue #13 proposed
[ADR-0015](decisions/0015-server-authoritative-helm-assists-and-replication.md):
validated Helm intent and assists become one `AccelerationRequest` that the
same allocator meets; control is held through a station lease
([ADR-0018](decisions/0018-station-sessions-leases-and-the-shared-command-surface.md));
P1 ingest consumes actuator generation (R6); kinematics
replicate on `high-rate-presentation` and authority on `durable-delta`. Issue #16
proposed [ADR-0016](decisions/0016-power-generation-storage-allocation.md): P5
writes actuator power fractions from served watts before the P6 solve.

### Atmosphere network

Blocks define seals; compartments are aggregate nodes with volume and atmosphere state. Doors, vents, breaches, and vacuum boundaries are connections. Seal-affecting edits trigger localized topology reconstruction. Normal ticks integrate bounded flows among compartments rather than visiting air blocks.

Issue #30 proposes
[ADR-0035](decisions/0035-decompression-effects-and-powered-automatic-bulkheads.md).
Exact connector cells and matching pressure/topology versions produce bounded ship-local
decompression sources in P6. The Ship API adapter owns the spatial entity query, obstruction
raycast, world/model transforms, and final server velocity mutation; gameplay code sees no
Minecraft or Valkyrien Skies entity type. Powered door motors reserve transient demand in P3,
read P5 allocation, decide pressure/damage/obstruction in P6, and commit durable position plus
manual/automatic policy through the topology-owned registry path in P8. Alarms, tasks,
replication, and diagnostics all derive from that retained outcome.
P9 resolves role entitlement from open Damage Control station sessions and sends change-only
bounded state through Fabric; entitlement loss clears the client, and client state accepts only a
newer authoritative version.

### Damage and repair

Issue #23 accepted [ADR-0020](decisions/0020-authoritative-damage-pipeline.md):
an authoritative P7/P8 pipeline from weapon hit through shield stand-in, data-driven
material/armor/penetration with declared balance boundaries, bounded ray or
Euclidean-ball occupancy, block and component mutations, a non-recursive secondary
blast proposed for a later tick, atomic commit on a bounded undo log, typed topology
fan-out, and causal journal entries carrying the hit's own cause.

P7 resolves against a tick-local view of the plans already admitted this tick, so a
second hit sees what the first did. Mutation units reuse ADR-0003's per-tier
row, and its two numbers are enforced separately: the maximum single plan bounds one
plan in units and stops the walk rather than overrunning, the per-tick commit budget
bounds the sum with ADR-0002's forward-progress exception for the tick's first plan,
and a server-wide total bounds the fleet. Deferred plans re-resolve; they are never
replayed. A non-resident cell in the mutation list defers the whole interaction.

Every limit, and the grief/ownership/salvage policy, is server configuration the
pipeline holds — no caller supplies a protection verdict. Committed changes oblige
downstream systems with a versioned `TopologyInvalidation` carrying the plan's
ship-local `BlockRegion`, offered to the same bounded, coalescing queue Issue #10
built. Split observation is a deterministic, Voidcraft-owned 6-connected walk that
counts only cells becoming air as a cut and never reports a budget-truncated walk as
a split; `INCONCLUSIVE`, and `DISCONNECTED` without caller-held successor evidence,
are the supported safe deferral — it does not mint a `ShipKey` and does not assume a
Valkyrien Skies identity event. Clients never submit cells or outcomes. Repair
is the inverse path and has its own record
([ADR-0038](decisions/0038-physical-repair-and-emergency-cabling.md)).

Issue #24 accepted [ADR-0027](decisions/0027-authoritative-production-damage-engine.md)
and composes that prototype into the live tick. A server-only `DamageRequest` is
captured in ship-local space under durable per-ship/server queue caps; P7
reprojects it through the current fixed frame, classifies and plans a drain
against the real shield bank, and resolves a fresh bounded plan. P8 applies
reversible unpublished shield state, one notification-suppressed Ship API block
transaction, revision-checked component health, and sparse per-cell integrity;
any later failure restores every resource. Only a successful composite commit
publishes shield feedback, queues non-recursive internal secondaries for a
later tick, and offers one exact dirty region. Transient unload, chunk residency,
epoch, frame, or budget changes retain the request for re-resolution;
retirement deletes it rather than guessing a successor.

Partial integrity, replay watermarks, attempt counters, and the FIFO queue use a
bounded checksummed schema under `voidcraft/damage`; admission refuses a final
sparse footprint above the configured, codec-bounded per-ship cap. The production material
table is intentionally small and independent of Minecraft hardness; unknown
content uses a bounded structural profile and only declared TNT proposes a
secondary. Diagnostics retain all ten stages with energy, material, blocked or
deferred result, component count, invalidation outcome, and queue state. Owner
and ally projection remains aggregate and change-coalesced; sensor/contact
interest is Issue #34's ([ADR-0031](decisions/0031-per-observer-sensor-knowledge-and-disclosure.md))
rather than a damage-system discovery oracle. Every hit is judged by the server's
[claim policy](damage-protection.md): a ship no claim names is open to attributed attackers
by default, and refused under `-Dvoidcraft.damage.unclaimed=protected`.

Issue #663 adds [ADR-0177](decisions/0177-contact-damage-ingress.md). Server collision phases can offer an ordered
B2 contact slice to the same damage pipeline. CONTACT uses its own request contract and shares admission,
atomic block and component commit, integrity and topology fan-out. The caller owns defensive interactions and
episode settlement. [ADR-0178](decisions/0178-collision-protection-and-ramming-attribution.md) decides which ships a
collision may damage, by who drove the contact.

P10 persistence capture is incremental: at most 256 immutable sorted records
are copied on the game thread, generation change restarts a partial capture,
and one serialized worker writes atomic per-ship files. Only an exact completed
generation is acknowledged on the game thread; shutdown queues a final immutable
snapshot behind any in-flight write. Damage resolution itself remains entirely
server-thread-owned and is never delegated to that worker.

## Causal journal and presentation

Material state changes carry compact provenance such as:

- originating command/projectile/hazard;
- impact position/direction and selected shield region;
- absorption, bypass, armor, penetration, and mutation results;
- component/network/compartment invalidations;
- power or pressure failure chain;
- alert/task/presentation event IDs.

This is not an unbounded replay log. Retention and aggregation are budgeted. It exists to support player-facing explanations, engineering diagnostics, deterministic tests, and meaningful VFX/audio. A bridge spark may vary cosmetically, but the system/region/severity it represents must be real.

[ADR-0002 Decision D6](decisions/0002-boundaries-authority-tick-thread-model.md#decision-d6--causal-journal-and-presentation-derivation) fixes the entry schema, the parent-chain link that makes "why did this fail?" answerable, the declared consumer set, and a bounded per-ship retention ring that coalesces by cause, system, and region on overflow so the fact survives even when its detail does not. [ADR-0003](decisions/0003-scale-tiers-budgets-fixtures-replication-profiling.md) sets the numeric retention budget: a per-ship detail ring and aggregate table, global caps over both that a per-ship sum can actually reach, and a per-tick append bound, all four numbers per scale tier.

On the client, how committed outcomes become pixels is [ADR-0060](decisions/0060-client-presentation-pipeline.md)'s (Proposed): one Voidcraft-owned pipeline of ordered passes over Fabric's world-render events, one frame context shared by the main and viewscreen passes, ship render transforms resolved once per ship per frame, materials with a guaranteed vanilla fallback, and budgets that rank effects by importance using only data already on the wire. [`RENDERING_PLAN.md`](RENDERING_PLAN.md) is the audit and the staged migration behind it.

## Planet, orbit and surface transitions

Issue #39's [ADR-0163](decisions/0163-planet-orbit-and-surface-transitions.md) is the contract #40 and #41 build on.
A planet is its celestial identity plus a frozen `PlanetBinding` (surface dimension, drawn half-extent, atmosphere,
six face charts; Earth's surface is the Overworld). Positions name their frame (space, body frame at a tick, face
chart, surface world, ship-local), converted by `PlanetTransforms`; upper orbit, low orbit, atmosphere and surface are
height bands of one approach (`PlanetApproach`), not dimensions. A hull crosses at capture and at release by one
journalled, engine-neutral transfer (`PlanetTransferCoordinator` over `PlanetTransferPorts`, composed by
`bootstrap.planet.PlanetRuntime`): fence, verification digests, durable intent, one native move behind
`ShipTransferPort` (the VS adapter's `VsShipTransfer`), a scoped save in the move's tick, an independent census of
both worlds, crew placement, a terminal receipt; any doubt is a quarantine that keeps the world closed. The crossing is
staged. Issue #41 made it a request a pilot sends from the Helm
([ADR-0170](decisions/0170-production-planet-handoff.md)).

## Persistence and lifecycle

Issue #491's [shield persistence policy](shield-persistence.md) isolates recoverable
file I/O failures by ship, retains dirty state until a revision-matched write succeeds,
and caps tick retry attempts with a fair cursor. Unique, forced and closed staging files
are replaced atomically; an unsupported or denied replacement retains committed bytes.
This preserves the existing schema and game-thread ownership. Its synchronous capture
and disk-I/O limitations are explicit in that policy.

All persisted domain state is versioned. Stable identity and migration must be defined for:

- assembly and disassembly;
- chunk unload/reload and server save/restart;
- client disconnect/reconnect;
- VS ship split and merge;
- dimension/orbit/surface/warp transitions;
- partial failure during a transition;
- removed or changed component definitions after an update.

Cross-structure operations need transactional or recoverable staging. Saves should prefer compact domain state plus reconstructible derived indexes; never persist live engine objects or thread-owned references.

[ADR-0002 Decision D4](decisions/0002-boundaries-authority-tick-thread-model.md#decision-d4--ship-lifecycle-and-error-semantics) specifies the eight Voidcraft lifecycle states — `UNTRACKED`, `DISCOVERED`, `ACTIVE`, `QUIESCING`, `SUSPENDED`, `RECONCILING`, `MISSING`, `RETIRED` — their legal transitions, the epoch bump that accompanies each, the single lifecycle fence that runs on every departure from `ACTIVE`, and the `TRANSIENT` / `DEGRADED` / `FATAL_FOR_SHIP` error classes. `DISCOVERED` is gated on a real index build, `RECONCILING` has an enforced deadline, and `QUIESCING` holds a ship's final snapshot until persistence acknowledges the write, so the tick never blocks on I/O and an unload cannot lose state. Because ADR-0001 found no public VS server unload event, unload is derived from a loaded-set reconciliation in phase P0 that diffs an active-id index and is therefore proportional to loaded and active ships rather than blocks. Because ADR-0001 found that public split and merge events describe connectivity components rather than ship identity, ADR-0002 fixes only the containment — fence, reconcile, bump the epoch, reject commands, cancel jobs, retain orphaned components — and leaves the reconciliation policy itself to Issue #8 with the Issue #5 spike as its evidence.

## Multiplayer command surface

Stations, humans, NPCs, automation, and enemies submit the same typed commands with actor, ship/station, sequence, target, requested action, and context. The server checks identity, permission/control lease, range/station context, current state, rate, and resource availability. AI does not receive privileged mutation methods that humans cannot conceptually invoke.

[ADR-0002 Decision D5](decisions/0002-boundaries-authority-tick-thread-model.md#decision-d5--the-authoritative-command-surface) specifies the envelope, the ten validation stages in order, and the rejection taxonomy. Two rules are worth restating: the first four stages run with authoritative state closed to reads so a rejection cannot be used to probe what exists, and "no such target" and "you have not discovered that target" deliberately return the same reason because two distinguishable reasons are a sensor oracle. Commands name requests and never outcomes, and that is enforced structurally rather than by convention.

See [Networking Plan](NETWORKING_PLAN.md) for replication and abuse controls.

## Per-observer knowledge and disclosure

What a client is allowed to know about a ship it does not own is its own boundary, and [ADR-0031](decisions/0031-per-observer-sensor-knowledge-and-disclosure.md) fixes it. Server truth lives in `voidcraft-domain`; a one-way reduction turns it into per-observer belief at the precision the observer's earned scan tier grants, and the ledger stores only the reduced values, so even the server's own per-observer store holds nothing the observer has not earned.

A field-level matrix governs every planned datum: the tier that discloses it, the precision at that tier, the station domain the observer's role must also hold, and how many entries one contact may carry. Exact shield frequency, subsystem inventory, health and cells, cargo, crew, power topology, structural weakness, and internal layout are deep-scan *and* role-gated, and no internal component coordinate is disclosed below a deep scan at any precision.

The projection type validates itself against that matrix, and the wire codec sits in `voidcraft-contract`, which the module graph gives no edge to `voidcraft-domain` — so the serializer cannot reach a truth object at all. Contacts have a state machine with named causes, decay that sheds scan depth before it loses the track, deadline-indexed ageing rather than a per-tick sweep, per-tier contact and byte budgets measured against the real payload format, and an electronic-warfare hook whose whole surface takes an observation and returns an observation, so a jammer can rewrite a belief and cannot touch truth.

The sensors themselves are Issue #35's, accepted as [ADR-0039](decisions/0039-physical-sensors-scan-progression-and-subsystem-targeting.md), and they implement against this contract rather than restating it: physical arrays whose power, damage, heat, and mode decide what a ship can see; depth bought with both signal and time; and discovery read from the live component registry and shield bank, so a mount that was destroyed stops appearing because the registry says so.

Two additions to the boundary came with them. A disclosed subsystem is an index, and the join from that index to a real `ComponentKey` and the revision it was discovered at stays server-side, so a client never holds another ship's component identity and a repaired component makes a solution report itself stale rather than silently re-aim. And the target solution weapons consume lives in `voidcraft-domain` for exactly the reason the truth object does — it names the target and its components, so the module graph, not a review, is what keeps it off the wire. Guidance now derives from that solution rather than from raw distance, which means a ship nobody aboard has detected cannot be locked at any range.

## Test architecture

- Pure unit tests: coordinate math, force/torque allocation, graphs, flows, balance curves, serializers.
- Contract tests: fake and VS adapters must meet the same lifecycle/coordinate/error expectations.
- Game/integration tests: assembly, block change, damage, persistence, split/merge, station commands, topology effects.
- Dedicated-server/two-client tests: classloading, native physics, authority, reconnect, late join, desync/resync.
- End-to-end causal scenario: torpedo → shield → penetration → breach/conduit loss → power/thruster/atmosphere failure → bridge alert → repair.
- Benchmarks and soak tests: agreed ship tiers, pathological topology, multi-ship combat, network relevance, save/reload.
- Architecture tests: gameplay modules must not import forbidden VS packages or internal APIs. ADR-0002 specifies an executable dependency rule for this; Issue #4 wired it as two failing build tasks — `checkArchitectureSources` over source and `checkArchitectureBytecode` over compiled classes — both reading the same committed rules file. Seeded-defect experiments in [`scripts/gate-failure-experiments.sh`](../scripts/gate-failure-experiments.sh) keep them honest.

## Cross-cutting risk register

| Risk | Required mitigation |
|---|---|
| VS public/beta/internal API churn | Inventory symbols, isolate adapter, pin versions, contract tests, upgrade issue |
| Physics-thread/world-thread races | Immutable snapshots, versions, stale rejection, unload tests, no `Level` on physics thread |
| VS split/merge semantics | Dedicated lifecycle spike and identity/topology migration policy |
| Large-coordinate precision | Typed frames, golden tests, origin/space architecture decision |
| Topology spikes after combat damage | Dirty regions, bounded queues, budgets, backpressure, safe async snapshots |
| Client information leaks | Per-observer projections; never serialize undiscovered state |
| Feedback diverges from simulation | Derive events from committed causal journal |
| AI shortcuts fork the rules | Shared commands/capabilities and contract tests |
| Content work outruns core simulation | Gate space expansion on the Phase 9 end-to-end vertical slice |
