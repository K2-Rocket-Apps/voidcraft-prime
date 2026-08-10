# Architecture Plan

Status: planning baseline, not an implemented API. Consequential names and contracts must be validated by the Phase 0 issues before code treats them as stable.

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

## Responsibility boundary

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

Names below are conceptual; Issue #6 approves exact APIs.

- `VoidShipRef`: stable Voidcraft identity and lifecycle-safe reference, not a raw VS ship object.
- `ShipFrame`: explicitly typed transforms among world, ship/model, block, physics/body, and render spaces.
- `ShipKinematics`: immutable mass, center of mass, transform, linear/angular velocity, and timestamp/version snapshot.
- `ShipBlockView`: bounded, authoritative block/component queries and mutation requests.
- `ShipPhysicsPort`: submits force/torque or force-at-position commands using explicit space and units.
- `ShipLifecyclePort`: discovery, load/unload, assembly/disassembly, split/merge, and migration events.
- `ShipSpatialIndex`: Voidcraft component and compartment queries; never a disguised full block scan.

The boundary must define absence, unload, stale version, split/merge, cross-dimension, and thread errors. Returning a nullable live VS object and hoping it remains valid is not an acceptable contract.

## Coordinate and physics contract

Every position, vector, direction, velocity, and transform must state:

- coordinate space: world, ship/model, block, physics/body, or render;
- origin and handedness;
- units and scale;
- whether it is a point or direction;
- authoritative timestamp/version;
- thread on which it may be consumed.

Golden tests must cover translation, rotation, scale if applicable, inverse transforms, points versus directions, large coordinates, changing center of mass, off-axis force, and split/merge lifecycle. VS 2.4 distinguishes WORLD, MODEL, and BODY force spaces; the adapter owns that mapping.

Thruster allocation is Voidcraft gameplay. Each actuator contributes a feasible force vector and torque `r × F` about the current center of mass, limited by orientation, health, power, heat, and control. A bounded solver chooses commands for desired linear/angular acceleration. Damping and assists request forces through the same allocator, so destroyed hardware cannot be bypassed by a hidden generic handling modifier.

## Thread and tick ownership

VS physics listeners run separately from Minecraft's server thread. The planned bridge is snapshot-based:

1. The server thread validates player/AI commands and commits gameplay state.
2. It publishes immutable, versioned actuator/physics command snapshots.
3. The physics thread reads only those snapshots; it never stores or accesses a Minecraft `Level`.
4. Physics observations return as immutable, versioned results.
5. The server thread rejects stale/unloaded results and applies permitted gameplay consequences.

No mutable component, graph, world, inventory, or block entity is shared across the boundary. Issue #2 must specify tick phases and ordering; Issue #11 must prove force cadence and units experimentally.

## Authoritative simulation flow

A candidate server tick is phased, with measured budgets and deferral rules:

1. ingest and validate player/AI commands;
2. apply lifecycle/block mutation notifications and mark derived state dirty;
3. publish or consume completed bounded topology jobs;
4. solve power generation, routing, allocation, storage, heat, and coolant;
5. update propulsion, shields, weapons, life support, sensors, and other active systems;
6. resolve weapon hits and queue bounded world/component mutations;
7. commit damage, topology invalidation, failure provenance, tasks, and alerts;
8. derive relevant replication deltas and presentation events;
9. persist dirty state according to policy and publish physics snapshots.

The approved order may differ, but it must be explicit, deterministic where required, and tested for one-tick causal expectations.

## Components and derived topology

### Component registry

Components need stable IDs, ship ID, type/capabilities, local position/orientation, health/operating state, persistence version, and optional system-specific state. The registry maintains spatial and capability indexes. Discovery occurs on assembly and relevant block changes; it does not rescan the ship each tick.

### Power network

Conduits and connection-capable components form a graph with edge/node capacity, enabled/isolated state, damage, and ownership. Topology edits enqueue localized split/merge/reachability work. Normal ticks solve aggregate production, storage, demand, priority, and overload on stable graph regions.

### Atmosphere network

Blocks define seals; compartments are aggregate nodes with volume and atmosphere state. Doors, vents, breaches, and vacuum boundaries are connections. Seal-affecting edits trigger localized topology reconstruction. Normal ticks integrate bounded flows among compartments rather than visiting air blocks.

### Damage and repair

Damage produces authoritative block/component mutation intents subject to rate, chunk, protection, and consistency rules. Committed mutations invalidate component, power, atmosphere, navigation, and rendering state through typed events. Repair uses the inverse authoritative paths; it cannot patch aggregate state without changing the physical cause where the design calls for physical repair.

## Causal journal and presentation

Material state changes carry compact provenance such as:

- originating command/projectile/hazard;
- impact position/direction and selected shield region;
- absorption, bypass, armor, penetration, and mutation results;
- component/network/compartment invalidations;
- power or pressure failure chain;
- alert/task/presentation event IDs.

This is not an unbounded replay log. Retention and aggregation are budgeted. It exists to support player-facing explanations, engineering diagnostics, deterministic tests, and meaningful VFX/audio. A bridge spark may vary cosmetically, but the system/region/severity it represents must be real.

## Persistence and lifecycle

All persisted domain state is versioned. Stable identity and migration must be defined for:

- assembly and disassembly;
- chunk unload/reload and server save/restart;
- client disconnect/reconnect;
- VS ship split and merge;
- dimension/orbit/surface/warp transitions;
- partial failure during a transition;
- removed or changed component definitions after an update.

Cross-structure operations need transactional or recoverable staging. Saves should prefer compact domain state plus reconstructible derived indexes; never persist live engine objects or thread-owned references.

## Multiplayer command surface

Stations, humans, NPCs, automation, and enemies submit the same typed commands with actor, ship/station, sequence, target, requested action, and context. The server checks identity, permission/control lease, range/station context, current state, rate, and resource availability. AI does not receive privileged mutation methods that humans cannot conceptually invoke.

See [Networking Plan](NETWORKING_PLAN.md) for replication and abuse controls.

## Test architecture

- Pure unit tests: coordinate math, force/torque allocation, graphs, flows, balance curves, serializers.
- Contract tests: fake and VS adapters must meet the same lifecycle/coordinate/error expectations.
- Game/integration tests: assembly, block change, damage, persistence, split/merge, station commands, topology effects.
- Dedicated-server/two-client tests: classloading, native physics, authority, reconnect, late join, desync/resync.
- End-to-end causal scenario: torpedo → shield → penetration → breach/conduit loss → power/thruster/atmosphere failure → bridge alert → repair.
- Benchmarks and soak tests: agreed ship tiers, pathological topology, multi-ship combat, network relevance, save/reload.
- Architecture tests: gameplay modules must not import forbidden VS packages or internal APIs.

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

