# `voidcraft-domain`

| Field | Value |
|---|---|
| Package prefix | `dev.voidcraft.domain` |
| Owns | Simulation systems, derived graphs, and the Voidcraft ports. |
| May depend on | voidcraft-model |
| External policy | allowlist |

Approved by [ADR-0002](../../docs/decisions/0002-boundaries-authority-tick-thread-model.md)
Decision D1. The machine-readable form of this row is
[`module-rules.txt`](../../verification/issue-2-architecture/rules/module-rules.txt);
both architecture gates read that file, not this table.

Issue #4 created the structure and its enforcement. Issue #6 populated
`dev.voidcraft.domain.ship` with the Voidcraft Ship API, approved by
[ADR-0006](../../docs/decisions/0006-ship-api-coordinate-lifecycle-and-error-model.md):

| Port | Answers |
|---|---|
| `ShipDirectory` | which incarnation a persisted identity resolves to, and what state it is in |
| `ShipLifecyclePort` | when a ship moves through the lifecycle state machine |
| `ShipStatePort` | where a ship is, and how it is moving |
| `ShipLocatorPort` | which ship, if any, a world position belongs to |
| `ShipBlockPort` | what a ship's cells contain, and the one way they may change |
| `ShipPhysicsPort` | the two ends of the game-thread/physics-thread bridge |
| `ShipProximityPort` | whether an actor is near enough to a station to operate it |

Every port declares the threads it may be called from with `@CalledOn`, and every
phase-scoped operation declares its tick phases with `@CalledIn`.
`ShipApiSurfaceTest` asserts both, plus that no engine type and no client-only
coordinate space reaches a signature.

Issue #7 added two sibling packages, approved by
[ADR-0007](../../docs/decisions/0007-ship-api-adapters-bridge-and-conformance.md).
They are siblings rather than children of `dev.voidcraft.domain.ship` on purpose:
`ShipApiSurfaceTest` walks the port package and holds everything in it to the
Ship API's invariants, and neither of these is a port.

| Package | What it is |
|---|---|
| `dev.voidcraft.domain.bridge` | the concurrency primitives ADR-0002 D3 assigned to Issue #7 — a latest-wins `ActuatorMailbox`, a bounded `PhysicsResultRing`, and a `ShipPhysicsBridge` whose lifecycle fence is one atomic swap |
| `dev.voidcraft.domain.conformance` | the 45-check contract every adapter must satisfy, executable against any of them |

The conformance suite lives in the domain rather than in a test source set
because it has two callers: an ordinary unit test on every build, and a probe
running inside a real server. A contract that only one of them could reach would
not be the shared contract it exists to be.

Issue #9 populated `dev.voidcraft.domain.component` with the component registry,
approved by
[ADR-0009](../../docs/decisions/0009-component-registry.md):

| Type | Answers |
|---|---|
| `ComponentTypeCatalog` | which types this process can construct and persist |
| `ComponentRegistry` | live components, indexed by id, capability, and ship-local region |
| `ComponentCommands` | the origin gate in front of the registry; CLIENT never mutates |
| `ComponentSpatialIndex` | occupied 16-cell cubes, never a volume scan |
| `dev.voidcraft.domain.component.fixture` | the non-gameplay probe/marker that proves extension |

No gameplay component type lives here. Thrusters, conduits, emitters, and
weapons each register a type when their issue implements them.

Issue #10 adds the event-driven topology layer proposed by
[ADR-0010](../../docs/decisions/0010-incremental-component-discovery-causal-topology.md):

| Type | Answers |
|---|---|
| `ComponentDiscoveryCatalog` | which physical block rule authors a component and which downstream topics depend on it |
| `IncrementalComponentDiscovery` | bounded P2 discovery/revalidation and bounded P8 ownership migration |
| `BoundedInvalidationQueue` | typed dirty consequences with same-ship whole-extent overload fallback |
| `BoundedCausalJournal` | per-ship detail, eviction aggregates, global caps, and current-tick delivery facts |
| `ComponentTopologyView` | bounded provenance, dependencies, invalidations, ownership status, and explanations for diagnostics |

Structure/lifecycle listeners only queue and coalesce. They do not sample a
ship or rebuild another system synchronously. Registry veto listeners run
before commit observers, so a rolled-back mutation publishes neither causal
facts nor invalidations. Active discovery and whole-ship retry maps are both
bounded; ownership walks durable physical identities under its per-call budget.
Split/merge ownership walks all component origins; physical-only cursors are
reserved for discovery cleanup. Persistence exposes an independently bounded
identity cursor and durable retirement marker rather than copying a dirty ship
in one tick.

Issue #14 adds the power-graph prototypes proposed by
[ADR-0012](../../docs/decisions/0012-incremental-power-network-topology.md):

| Type | Answers |
|---|---|
| `PowerGraph` | authoritative per-ship nodes and undirected edges |
| `SpanningForestEngine` | production connectivity: fast adds/non-tree deletes, bounded rebuild otherwise |
| `AffectedNetworkEngine` | viable alternative that rebuilds only touched networks |
| `FullRebuildOracle` | test-only whole-graph reconstruction |
| `PowerTopologyScheduler` | P4 publication, immutable async snapshots, split/unload cancellation |
| `PowerGraphCodec` | versioned nodes-and-edges persistence; derived networks rebuild on load |

Issue #15 turns those prototypes into the authoritative conduit network:

| Type | Answers |
|---|---|
| `PowerTypes` | five power node types, one `voidcraft:power/connectable` capability, required extensions |
| `PowerLinkExtension` / `PowerLinkExtensionCodec` | declared node capacity, link rating, breaker switch position; schema 1 |
| `PowerDiscoveryRules` | the five physical block rules, routed to `POWER_TOPOLOGY` |
| `PowerNetworkSystem` | component events to graph mutations, face adjacency, breaker-to-edge mapping, admission, migration, dirty persistence surface |
| `PowerCommands` / `PowerSwitchAuthority` | origin gate, actor entitlement, strictly increasing sequences, per-tick rate cap |

Issue #16 implements allocation against `PowerAllocationContract`:

| Type | Answers |
|---|---|
| `PowerAllocator` | (in model) declared-capacity P5 solve, conservation, priority shed, storage, attached loads |
| `PowerAllocationSystem` | reads the published view only, writes actuator power fractions, dirty-only persist surface, journals transitions |
| `PowerAllocationCommands` / `PowerSwitchAuthority` | CLIENT priority needs engineering authority, sequence, and rate; transients are SERVER-only |

Heat, coolant, and overload remain Issue #17. Nothing here
scans Minecraft blocks or runs a flow solver; every graph mutation is caused by
one committed component event.

Issue #20 adds six-region shields proposed by
[ADR-0013](../../docs/decisions/0013-six-region-shield-classification.md):

| Type | Answers |
|---|---|
| `ShieldClassifier` | (in model) bounded local-space region from a versioned `ShipFrame` |
| `ShieldSystem` | P2/P6 `frameOf` bind, P7 plan bound to the ship, P8 commit, independent per-region state, lifecycle install/unbind/retire |
| `ShieldCommands` | CLIENT origin never classifies or mutates; spoofed region is ignored |
| `ShieldEmitterTypes` | `voidcraft:shield/emitter` capability for association through `ComponentKey` |

Issue #21 adds the per-quadrant power simulation proposed by
[ADR-0021](../../docs/decisions/0021-shield-power-overcharge-collapse.md):

| Type | Answers |
|---|---|
| `ShieldPowerSystem` | P3 demand reservation on emitters, P5 quadrant step, P8 batched bank commit and bounded damage intents |
| `ShieldFailureEffectHook` | committed trips, collapses, recoveries, and damage for the fires/sparks issues |

Frequency bypass remains Issue #22.

Issue #12 adds placement-aware propulsion proposed by
[ADR-0014](../../docs/decisions/0014-placement-aware-propulsion-and-control-allocation.md):

| Type | Answers |
|---|---|
| `ThrusterTypes` | two actuator types, one `voidcraft:propulsion/actuator` capability, required extensions |
| `ThrusterExtension` / `ThrusterExtensionCodec` | rating, control state, power fraction, committed demand, optional alignment cone; schema 1, stable codes |
| `PropulsionSystem` | dirty-driven actuator cache, P6 solve against the P1-fixed view, P8 demand write-back, P10 one-frame-per-ship publish, generation turnover, bounded journaling |
| `PropulsionCommands` | CLIENT origin never demands acceleration or mutates an actuator |

Issue #13 adds server-authoritative Helm proposed by
[ADR-0015](../../docs/decisions/0015-server-authoritative-helm-assists-and-replication.md):

| Type | Answers |
|---|---|
| `HelmCommands` | CLIENT may submit validated intent; grant/revoke/disconnect are SERVER-only |
| `HelmSystem` | token, sequence, same-tick coalesce, heading lock, P6 demand into the Issue #12 allocator, dirty authority, lifecycle fence |
| `PhysicsResultIngestor` | P1 R1–R7, including R6 against `PropulsionSystem.generationOf` (generation advances at the feasibility event) |

Power allocation is [ADR-0016](../../docs/decisions/0016-power-generation-storage-allocation.md).
The control token is an explicit placeholder for Issue #18.

Issue #19 adds five reactor station command handlers —
`ReactorScramHandler`/`ReactorShutdownHandler`/`ReactorRestartHandler`/
`ReactorFlushCoolantHandler`/`ReactorSetTargetHandler` — migrating
`ReactorCommands`' Engineering surface onto Issue #18's station protocol
alongside `PowerPriorityHandler`/`PowerBreakerHandler`, and
`dev.voidcraft.domain.bridge.BridgeAlertSystem`: a pure read over the
committed `ReactorThermalView` that derives ship-wide alert severity and
bounded individual alerts from real thermal, reactor-mode, and network-overload
state — never a fabricated condition. See
[ADR-0019](../../docs/decisions/0019-bridge-stations-alerts-and-external-view.md).

Issue #23 adds the authoritative damage-pipeline prototype accepted as
[ADR-0020](../../docs/decisions/0020-authoritative-damage-pipeline.md):

| Type | Answers |
|---|---|
| `DamageHull` | named-cell occupancy, residency, and key-indexed occupants for the offline prototype |
| `CellOccupancy` | the tick-local occupancy view a resolve and its split observation share |
| `DamagePipeline` | P7 resolve and P8 atomic commit on a bounded undo log, energy identities, the tick-local staging buffer, bounded walk/ball |
| `DamageAdmission` | the maximum-single-plan check, the tick commit budget with its first-plan exception, `BUDGET_DEFERRED`, and admission keyed on plan identity |
| `DamageWorkBudget` | the server-wide total-work limit shared by every ship |
| `StructuralPartition` | bounded, deterministic 6-connected observation; never mints a `ShipKey` |
| `DamageCommands` | CLIENT origin never resolves, commits, or names cells, and no caller supplies a protection verdict |
| `DamageFanOut` | typed dirty topics after commit, including `STATION_STATE` for crew tasks; atmosphere/fire/repair are not implemented |
| `DamageOwnershipTransfer` | the one path from a committed observation to Issue #10's `enqueueOwnershipMigration`, via `OwnershipMigrationSink` |

`DamagePipeline.invalidationFor` turns a commit into a versioned
`TopologyInvalidation` carrying the plan's `BlockRegion`, for the same
`BoundedInvalidationQueue` every other producer of derived-state obligations
already uses.
